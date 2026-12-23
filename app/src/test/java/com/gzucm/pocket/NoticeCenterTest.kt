package com.gzucm.pocket

import com.gzucm.pocket.core.Campus
import com.gzucm.pocket.core.NoticeCenter
import com.gzucm.pocket.core.NoticeConfig
import com.gzucm.pocket.core.NoticePlacement
import com.gzucm.pocket.core.SessionStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * 通知配置的落盘 + 每日门控 + 便车语义（Robolectric：真 SharedPreferences）。
 *
 * 时间全部固定成常量，不依赖跑测试的那一天；时区固定 Asia/Shanghai。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NoticeCenterTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun ts(iso: String): Long = OffsetDateTime.parse(iso).toInstant().toEpochMilli()

    private val day1Morning = ts("2026-12-23T10:00:00+08:00")
    private val day1LateNight = ts("2026-12-23T23:59:00+08:00")
    private val day2Midnight = ts("2026-12-24T00:00:01+08:00")
    private val MIN = 60_000L

    private fun store(): SessionStore = SessionStore(RuntimeEnvironment.getApplication())

    private fun configJson(id: String = "n1", revision: Int = 1, examId: String = "2026H2") = """
        {
          "schema": 1, "revision": $revision,
          "notices": [
            {"id":"$id","revision":$revision,"title":"标题","body":"正文",
             "placement":"dialog","startAt":1798592400000,"endAt":1799154000000,
             "actions":[{"label":"不再提醒","type":"DISMISS"}]}
          ],
          "exams": [
            {"id":"$examId","periodName":"2026年下半年",
             "opensAt":"2026-12-22T16:00:00+08:00","closesAt":"2027-01-04T10:00:00+08:00",
             "queryUrl":"https://zyjdbm.oumakspt.com:9200/examfrontM1/score/initializeCX.htm"}
          ]
        }
    """.trimIndent()

    // ── 每日门控 ──────────────────────────────────────────────────

    @Test
    fun `从没拉过要拉`() {
        assertTrue(NoticeCenter.shouldFetchNotice(0L, 0L, day1Morning, zone))
    }

    @Test
    fun `今天已成功拉过不再拉_昨天要拉_跨午夜要拉`() {
        val fetched = day1Morning
        assertFalse("同一天（哪怕到 23:59）不再拉", NoticeCenter.shouldFetchNotice(fetched, 0L, day1LateNight, zone))
        assertTrue("过了午夜就算新的一天", NoticeCenter.shouldFetchNotice(fetched, 0L, day2Midnight, zone))
        assertTrue("从没拉过（0）算不是同一天", NoticeCenter.shouldFetchNotice(0L, 0L, day1Morning, zone))
        // fetchedAt 恰好落在午夜那一刻 → 今天已拉过
        assertFalse(NoticeCenter.shouldFetchNotice(day2Midnight, 0L, day2Midnight + 60_000, zone))
    }

    @Test
    fun `失败不写fetchedAt且冷却十分钟`() {
        val s = store()
        assertTrue(NoticeCenter.shouldFetchNotice(s.noticeFetchedAt, s.noticeAttemptAt, day1Morning, zone))

        NoticeCenter.recordFetchFailure(s, day1Morning)
        assertEquals("失败不能写 fetchedAt", 0L, s.noticeFetchedAt)
        assertEquals(day1Morning, s.noticeAttemptAt)
        assertFalse("冷却内不重试", NoticeCenter.shouldFetchNotice(s.noticeFetchedAt, s.noticeAttemptAt, day1Morning + 5 * MIN, zone))
        assertFalse("差 1ms 还在冷却", NoticeCenter.shouldFetchNotice(s.noticeFetchedAt, s.noticeAttemptAt, day1Morning + 10 * MIN - 1, zone))
        assertTrue("满 10 分钟可以重试", NoticeCenter.shouldFetchNotice(s.noticeFetchedAt, s.noticeAttemptAt, day1Morning + 10 * MIN, zone))
        assertTrue(NoticeCenter.shouldFetchNotice(s.noticeFetchedAt, s.noticeAttemptAt, day1Morning + 11 * MIN, zone))
    }

    @Test
    fun `昨天拉过但今天失败过_冷却内不重试_冷却后重试_成功过则不看冷却`() {
        val yesterday = ts("2026-12-22T10:00:00+08:00")
        // 昨天成功、今天 10:00 失败 → 10:05 不重试，10:10 之后重试
        assertFalse(NoticeCenter.shouldFetchNotice(yesterday, day1Morning, day1Morning + 5 * MIN, zone))
        assertTrue(NoticeCenter.shouldFetchNotice(yesterday, day1Morning, day1Morning + 10 * MIN, zone))
        // 失败尝试早于最近一次成功（成功把 fetchedAt 抬到后面了）→ 冷却不生效
        assertTrue(NoticeCenter.shouldFetchNotice(day1LateNight, day1Morning, day2Midnight, zone))
        // 今天已成功：即使之前失败过也不拉
        assertFalse(NoticeCenter.shouldFetchNotice(day1Morning, day1Morning - 5 * MIN, day1LateNight, zone))
    }

    // ── 便车 / 落库 ───────────────────────────────────────────────

    @Test
    fun `便车写入缓存后当天不再单独拉_第二天恢复`() {
        val s = store()
        val cfg = NoticeCenter.storeFetchedConfig(s, configJson(), day1Morning)
        assertNotNull(cfg)
        assertEquals(day1Morning, s.noticeFetchedAt)
        assertEquals("便车走的就是这一条：fetchedAt 已记成今天", day1Morning, SessionStore(RuntimeEnvironment.getApplication()).noticeFetchedAt)
        // 当天任何时刻进工作台 / 成绩页再调 refreshNoticeIfDue，都会被门控挡住
        assertFalse(NoticeCenter.shouldFetchNotice(s.noticeFetchedAt, s.noticeAttemptAt, day1Morning + 30_000, zone))
        assertFalse(NoticeCenter.shouldFetchNotice(s.noticeFetchedAt, s.noticeAttemptAt, day1LateNight, zone))
        // 第二天才再单独拉
        assertTrue(NoticeCenter.shouldFetchNotice(s.noticeFetchedAt, s.noticeAttemptAt, day2Midnight, zone))
    }

    @Test
    fun `单独拉成功同样落库并挡住当天后续调用`() {
        val s = store()
        // 先失败一次
        NoticeCenter.recordFetchFailure(s, day1Morning - 20 * MIN)
        // 冷却过了，单独拉成功
        assertTrue(NoticeCenter.shouldFetchNotice(s.noticeFetchedAt, s.noticeAttemptAt, day1Morning, zone))
        val cfg = NoticeCenter.storeFetchedConfig(s, configJson(), day1Morning)
        assertEquals(1, cfg?.notices?.size)
        assertEquals(day1Morning, s.noticeFetchedAt)
        // 成功时间晚于失败尝试 → 不再受冷却影响；同一天直接挡住
        assertFalse(NoticeCenter.shouldFetchNotice(s.noticeFetchedAt, s.noticeAttemptAt, day1Morning + 60_000, zone))
    }

    @Test
    fun `坏配置不覆盖旧缓存也不更新fetchedAt`() {
        val s = store()
        val good = configJson()
        NoticeCenter.storeFetchedConfig(s, good, day1Morning)

        for (bad in listOf("not json", "[]", "\"x\"", "")) {
            assertNull("坏配置应解析失败：$bad", NoticeCenter.storeFetchedConfig(s, bad, day1Morning + 3600_000))
            assertEquals("旧缓存不能被冲掉", good, s.noticeConfigJson)
            assertEquals("fetchedAt 不能动", day1Morning, s.noticeFetchedAt)
        }
    }

    @Test
    fun `缓存可离线恢复_没有缓存或缓存坏了退回空配置`() {
        val s = store()
        assertEquals(NoticeConfig.Empty, NoticeCenter.loadCachedConfig(s))

        NoticeCenter.storeFetchedConfig(s, configJson(), day1Morning)
        val restored = NoticeCenter.loadCachedConfig(store())
        assertEquals(1, restored.notices.size)
        assertEquals(NoticePlacement.DIALOG, restored.notices[0].placement)
        assertEquals(1, restored.exams.size)
        assertEquals("2026H2", restored.exams[0].id)

        s.noticeConfigJson = "{broken"
        assertEquals(NoticeConfig.Empty, NoticeCenter.loadCachedConfig(s))
    }

    @Test
    fun `远端新期次落库后可被合并与 activeAt 命中`() {
        val s = store()
        val cfg = NoticeCenter.storeFetchedConfig(s, configJson(examId = "2027H1"), day1Morning)!!
        val merged = com.gzucm.pocket.core.ClassicExam.mergedSessions(cfg.exams)
        assertTrue(merged.any { it.id == "2026H2" })
        assertTrue(merged.any { it.id == "2027H1" })
    }

    // ── 不再提醒：id + revision ───────────────────────────────────

    @Test
    fun `不再提醒按 id 和 revision 记并持久化`() {
        val s = store()
        assertFalse(s.isNoticeDismissed("winter-checkin-2027", 1))

        s.dismissNotice("winter-checkin-2027", 1)
        assertTrue(s.isNoticeDismissed("winter-checkin-2027", 1))
        assertTrue("应已落盘", store().isNoticeDismissed("winter-checkin-2027", 1))
        // 同 id 新 revision 重新提醒
        assertFalse("revision 变了要重新提醒", s.isNoticeDismissed("winter-checkin-2027", 2))
        // 别的 id 不受影响
        assertFalse(s.isNoticeDismissed("other", 1))

        s.dismissNotice("other", 1)
        assertTrue(s.isNoticeDismissed("winter-checkin-2027", 1))
        assertTrue(s.isNoticeDismissed("other", 1))
        // 幂等：重复点不会存出两条
        s.dismissNotice("other", 1)
        assertEquals(setOf("winter-checkin-2027:1", "other:1"), store().noticeDismissed)

        // 清空恢复默认
        s.noticeDismissed = emptySet()
        assertFalse(store().isNoticeDismissed("winter-checkin-2027", 1))
    }

    @Test
    fun `旧考级不再提醒键不受通用通知影响`() {
        val s = store()
        s.examReminderDismissedIds = emptySet()
        s.noticeDismissed = emptySet()

        s.dismissExamReminder("2026H2")
        s.dismissNotice("exam-notice", 1)
        // 两个键各写各的
        assertEquals(setOf("2026H2"), store().examReminderDismissedIds)
        assertEquals(setOf("exam-notice:1"), store().noticeDismissed)
        assertTrue(store().isExamReminderDismissed("2026H2"))
        assertFalse("通用通知的 dismiss 不会误伤考级键", store().isExamReminderDismissed("exam-notice"))
        assertTrue(store().isNoticeDismissed("exam-notice", 1))
        assertFalse(store().isNoticeDismissed("2026H2", 1))

        // 反向：考级 dismiss 不影响通用通知
        s.dismissExamReminder("2027H1")
        assertFalse(store().isNoticeDismissed("2027H1", 1))
        s.examReminderDismissedIds = emptySet()
        s.noticeDismissed = emptySet()
    }

    @Test
    fun `dismissed 与 pickDialog 协作_revision 升级后重新弹出`() {
        val s = store()
        val cfg1 = NoticeCenter.storeFetchedConfig(s, configJson(id = "n1", revision = 1), day1Morning)!!
        val now = ts("2026-12-30T12:00:00+08:00")
        assertEquals("n1", cfg1.pickDialog(now, 10504, Campus.UNDERGRAD, s.noticeDismissed)?.id)

        s.dismissNotice("n1", 1)
        assertNull(cfg1.pickDialog(now, 10504, Campus.UNDERGRAD, s.noticeDismissed))

        // 云端把 revision 升到 2 → 新的 key，重新提醒
        val cfg2 = NoticeCenter.storeFetchedConfig(s, configJson(id = "n1", revision = 2), day1Morning + 1000)!!
        assertEquals("n1", cfg2.pickDialog(now, 10504, Campus.UNDERGRAD, s.noticeDismissed)?.id)
        assertEquals("n1:2", cfg2.pickDialog(now, 10504, Campus.UNDERGRAD, s.noticeDismissed)?.key)
    }
}
