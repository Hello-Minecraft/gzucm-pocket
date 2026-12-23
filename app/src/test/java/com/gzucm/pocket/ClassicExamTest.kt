package com.gzucm.pocket

import com.gzucm.pocket.core.ClassicExam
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
import java.time.Instant
import java.util.TimeZone

/**
 * 中医药经典能力等级考试：查询窗口判定 + 「不再提醒」持久化。
 *
 * 窗口数字来自官方通知（2026-12-23 核实）：
 * 北京时间 2026-12-22 16:00 起 — 2027-01-04 10:00 止，**含起不含止**。
 * 下面统一换算成 UTC 来断言，顺便证明判定不依赖手机时区。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClassicExamTest {

    private val session = ClassicExam.current

    /** 北京时间 2026-12-22 16:00 = UTC 08:00 */
    private val startMs = Instant.parse("2026-12-22T08:00:00Z").toEpochMilli()

    /** 北京时间 2027-01-04 10:00 = UTC 02:00（跨年） */
    private val endMs = Instant.parse("2027-01-04T02:00:00Z").toEpochMilli()

    @Test
    fun `当期是 2026 年下半年`() {
        assertEquals("2026H2", session.id)
        assertEquals("2026年下半年", session.periodName)
        assertEquals(session, ClassicExam.sessions.last())
    }

    @Test
    fun `窗口边界含起不含止`() {
        assertEquals("开始时刻", startMs, session.startMs)
        assertEquals("结束时刻", endMs, session.endMs)

        assertFalse("开始前 1 毫秒还不能查", session.isOpen(startMs - 1))
        assertTrue("开始时刻这一刻就能查", session.isOpen(startMs))
        assertTrue("结束前 1 毫秒还能查", session.isOpen(endMs - 1))
        assertFalse("结束时刻恰为关，已经查不了", session.isOpen(endMs))
    }

    @Test
    fun `窗口跨年且总时长正确`() {
        // 12-22 16:00 → 01-04 10:00：12 天 18 小时 = 306 小时
        assertEquals(306L * 3600_000L, endMs - startMs)
        // 北京时间 2027-01-01 00:00（UTC 2026-12-31 16:00）在窗口中间，必须算开着
        assertTrue(session.isOpen(Instant.parse("2026-12-31T16:00:00Z").toEpochMilli()))
        // 再往后一秒（北京时间 01-01 00:00:01）仍开着
        assertTrue(session.isOpen(Instant.parse("2026-12-31T16:00:01Z").toEpochMilli()))
        // 结束后的第二天已经关了
        assertFalse(session.isOpen(Instant.parse("2027-01-04T02:00:01Z").toEpochMilli()))
    }

    @Test
    fun `换手机时区不影响窗口判定`() {
        val old = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            assertEquals(startMs, session.startMs)
            assertEquals(endMs, session.endMs)
            assertTrue(session.isOpen(startMs))
            assertFalse(session.isOpen(startMs - 1))
            assertFalse(session.isOpen(endMs))

            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            assertEquals(startMs, session.startMs)
            assertEquals(endMs, session.endMs)
            assertTrue(session.isOpen(startMs))
            assertFalse(session.isOpen(endMs))
        } finally {
            TimeZone.setDefault(old)
        }
    }

    @Test
    fun `activeAt 只在窗口内返回当期`() {
        assertNull(ClassicExam.activeAt(startMs - 1))
        assertEquals("2026H2", ClassicExam.activeAt(startMs)?.id)
        assertEquals("2026H2", ClassicExam.activeAt(endMs - 1)?.id)
        assertNull(ClassicExam.activeAt(endMs))

        assertFalse(ClassicExam.isOpen(startMs - 1))
        assertTrue(ClassicExam.isOpen(startMs))
        assertTrue(ClassicExam.isOpen(endMs - 1))
        assertFalse(ClassicExam.isOpen(endMs))
    }

    @Test
    fun `标题与查询时间文案`() {
        assertEquals("2026年下半年经典等级考成绩已出！", session.title)
        assertEquals("查询时间：12月22日 16:00 — 1月4日 10:00", session.timeText)
        assertTrue(session.bannerText.contains("2026年下半年经典等级考成绩已出"))
        assertTrue(session.bannerText.contains("12月22日 16:00 — 1月4日 10:00"))
        assertTrue(session.bannerText.contains("点击前往查询"))
        // 直达成绩查询登录页，不是导航页
        assertEquals(
            "https://zyjdbm.oumakspt.com:9200/examfrontM1/score/initializeCX.htm",
            session.queryUrl,
        )
        assertEquals(session.queryUrl, ClassicExam.QUERY_URL)
        assertEquals("经典等级考成绩查询", ClassicExam.QUERY_TITLE)
    }

    @Test
    fun `弹窗正文保留用户原话提醒`() {
        assertEquals(
            "仅提供查询功能，因超出教务系统范围，故不获取数据，请自行截图保存。",
            ClassicExam.NOTICE_TEXT,
        )
        assertTrue(session.closingNote.contains("60"))
        assertTrue(session.closingNote.contains("成绩报告单"))
    }

    @Test
    fun `不再提醒按考试 id 隔离且持久化`() {
        val ctx = RuntimeEnvironment.getApplication()
        val store = SessionStore(ctx)
        store.examReminderDismissedIds = emptySet()
        assertFalse("默认没点过", store.isExamReminderDismissed("2026H2"))

        store.dismissExamReminder("2026H2")
        assertTrue(store.isExamReminderDismissed("2026H2"))
        // 换一个 SessionStore 实例读：确实写进了 SharedPreferences，不是只改了内存
        assertTrue("应已落盘", SessionStore(ctx).isExamReminderDismissed("2026H2"))
        // 下一期 id 不受影响（本期关掉，下期要重新提醒）
        assertFalse(store.isExamReminderDismissed("2027H1"))

        store.dismissExamReminder("2027H1")
        assertTrue(store.isExamReminderDismissed("2026H2"))
        assertTrue(store.isExamReminderDismissed("2027H1"))

        // 重复点同一期是幂等的，不会存出两条
        store.dismissExamReminder("2026H2")
        assertEquals(setOf("2026H2", "2027H1"), SessionStore(ctx).examReminderDismissedIds)

        // 清空后恢复默认
        store.examReminderDismissedIds = emptySet()
        assertFalse(SessionStore(ctx).isExamReminderDismissed("2026H2"))
        assertNotNull(ctx)
    }
}
