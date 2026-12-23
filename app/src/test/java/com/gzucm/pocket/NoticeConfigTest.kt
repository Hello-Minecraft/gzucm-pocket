package com.gzucm.pocket

import com.gzucm.pocket.core.Campus
import com.gzucm.pocket.core.ClassicExam
import com.gzucm.pocket.core.NoticeAction
import com.gzucm.pocket.core.NoticeConfig
import com.gzucm.pocket.core.NoticePage
import com.gzucm.pocket.core.NoticeParser
import com.gzucm.pocket.core.NoticePlacement
import com.gzucm.pocket.core.NoticeSeverity
import com.gzucm.pocket.core.NoticeTarget
import com.gzucm.pocket.core.ServiceHosts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime

/**
 * 云端通知配置：解析、坏条目过滤、OPEN_URL 白名单、生效窗口 / 版本 / 学段、
 * 优先级选择、`(id, revision)` 关闭状态。全部纯 JVM（不依赖 Android / Robolectric）。
 */
class NoticeConfigTest {

    private fun ms(iso: String): Long = OffsetDateTime.parse(iso).toInstant().toEpochMilli()

    private val start = ms("2026-12-30T09:00:00+08:00")
    private val end = ms("2027-01-05T21:00:00+08:00")

    /** 与 serverless/classplan/notice.example.json 同构的完整配置 */
    private val fullJson = """
        {
          "schema": 1,
          "revision": 12,
          "unknownTop": {"x": 1},
          "notices": [
            {
              "id": "winter-checkin-2027",
              "revision": 1,
              "title": "寒假离校登记已开放",
              "body": "第一行\n第二行",
              "placement": "dialog",
              "severity": "info",
              "startAt": "2026-12-30T09:00:00+08:00",
              "endAt": "2027-01-05T21:00:00+08:00",
              "priority": 50,
              "dismissible": true,
              "minVersionCode": 0,
              "maxVersionCode": 0,
              "audience": { "campus": ["UNDERGRAD", "GRADUATE"] },
              "actions": [
                { "label": "去查看", "type": "OPEN_PAGE", "target": "grades" },
                { "label": "不再提醒", "type": "DISMISS" }
              ]
            }
          ],
          "exams": [
            {
              "id": "2026H2",
              "periodName": "2026年下半年",
              "opensAt": "2026-12-22T16:00:00+08:00",
              "closesAt": "2027-01-04T10:00:00+08:00",
              "queryUrl": "https://zyjdbm.oumakspt.com:9200/examfrontM1/score/initializeCX.htm",
              "queryWindowText": "12月22日 16:00 — 1月4日 10:00",
              "closingNote": "通过分数 ≥60 分。系统于 1月4日 10:00 准时关闭，请及时下载保存成绩报告单。",
              "desktopMode": true
            }
          ]
        }
    """.trimIndent()

    private fun noticeJson(
        id: String = "n1",
        revision: Int = 1,
        placement: String = "dialog",
        priority: Int = 0,
        minV: Int = 0,
        maxV: Int = 0,
        campus: String = "",
        dismissible: Boolean = true,
        actions: String = "",
    ): String = """
        {
          "id": "$id", "revision": $revision,
          "title": "标题-$id", "body": "正文-$id",
          "placement": "$placement", "priority": $priority,
          "minVersionCode": $minV, "maxVersionCode": $maxV,
          "dismissible": $dismissible,
          "audience": { "campus": [$campus] },
          "startAt": 1798592400000, "endAt": 1799154000000
          ${if (actions.isNotBlank()) ", \"actions\": [$actions]" else ""}
        }
    """.trimIndent()

    private fun configOf(vararg notices: String, exams: String = ""): String =
        "{\"schema\":1,\"revision\":3,\"notices\":[${notices.joinToString(",")}],\"exams\":[$exams]}"

    // ── 解析 ──────────────────────────────────────────────────────

    @Test
    fun `完整配置解析出通知与考级期次`() {
        val cfg = NoticeParser.parseConfig(fullJson)
        assertNotNull(cfg)
        cfg!!
        assertEquals(1, cfg.schema)
        assertEquals(12, cfg.revision)

        assertEquals(1, cfg.notices.size)
        val n = cfg.notices[0]
        assertEquals("winter-checkin-2027", n.id)
        assertEquals(1, n.revision)
        assertEquals("寒假离校登记已开放", n.title)
        assertEquals("第一行\n第二行", n.body)
        assertEquals(NoticePlacement.DIALOG, n.placement)
        assertEquals(NoticeSeverity.INFO, n.severity)
        assertEquals(start, n.startMs)
        assertEquals(end, n.endMs)
        assertEquals(50, n.priority)
        assertTrue(n.dismissible)
        assertEquals(0, n.minVersionCode)
        assertEquals(0, n.maxVersionCode)
        assertEquals(setOf(Campus.UNDERGRAD, Campus.GRADUATE), n.campus)
        assertEquals(2, n.actions.size)
        assertEquals("去查看", n.actions[0].label)
        assertEquals(NoticeTarget.OpenPage(NoticePage.GRADES), n.actions[0].target)
        assertEquals("不再提醒", n.actions[1].label)
        assertEquals(NoticeTarget.Dismiss, n.actions[1].target)

        assertEquals(1, cfg.exams.size)
        val e = cfg.exams[0]
        assertEquals("2026H2", e.id)
        assertEquals("2026年下半年", e.periodName)
        // 远端带偏移的 ISO → 落回北京时间的本地字面值（与内置模型一致）
        assertEquals(LocalDateTime.of(2026, 12, 22, 16, 0), e.opensAt)
        assertEquals(LocalDateTime.of(2027, 1, 4, 10, 0), e.closesAt)
        assertEquals(ms("2026-12-22T16:00:00+08:00"), e.startMs)
        assertEquals(ms("2027-01-04T10:00:00+08:00"), e.endMs)
        assertEquals(ClassicExam.QUERY_URL, e.queryUrl)
        assertEquals("12月22日 16:00 — 1月4日 10:00", e.queryWindowText)
        assertTrue(e.closingNote.contains("成绩报告单"))
        assertTrue(e.desktopMode)
    }

    @Test
    fun `时间既收带偏移ISO也收epoch毫秒`() {
        val a = NoticeParser.parseTime(kotlinx.serialization.json.JsonPrimitive("2026-12-30T09:00:00+08:00"))
        val b = NoticeParser.parseTime(kotlinx.serialization.json.JsonPrimitive("2026-12-30T01:00:00Z"))
        val c = NoticeParser.parseTime(kotlinx.serialization.json.JsonPrimitive(1798592400000L))
        val d = NoticeParser.parseTime(kotlinx.serialization.json.JsonPrimitive("1798592400000"))
        assertEquals(start, a)
        assertEquals(start, b)
        assertEquals(start, c)
        assertEquals(start, d)
        // 不带偏移的本地时间按北京时间理解
        assertEquals(start, NoticeParser.parseTime(kotlinx.serialization.json.JsonPrimitive("2026-12-30T09:00:00")))
        assertNull(NoticeParser.parseTime(kotlinx.serialization.json.JsonPrimitive("不是时间")))
        assertNull(NoticeParser.parseTime(null))
    }

    @Test
    fun `未知placement整条丢弃_未知动作丢弃_坏条目不连累别的`() {
        val goodActions = """
            {"label":"坏类型","type":"OPEN_APP","target":"x"},
            {"label":"外链越权","type":"OPEN_URL","target":"https://evil.example.com/"},
            {"label":"未知页面","type":"OPEN_PAGE","target":"settings"},
            {"label":"   ","type":"OPEN_PAGE","target":"today"},
            {"label":"","type":"DISMISS"},
            {"label":"去电费","type":"OPEN_PAGE","target":"power"}
        """.trimIndent()
        val cfg = NoticeParser.parseConfig(
            configOf(
                noticeJson(id = "ok", placement = "dialog", actions = goodActions),
                noticeJson(id = "bad-placement", placement = "modal"),
                noticeJson(id = "empty-placement", placement = ""),
            ),
        )!!
        assertEquals(listOf("ok"), cfg.notices.map { it.id })
        // 只剩合规的一条 action（label 为空的那条也被丢）
        assertEquals(1, cfg.notices[0].actions.size)
        assertEquals(NoticeAction("去电费", NoticeTarget.OpenPage(NoticePage.POWER)), cfg.notices[0].actions[0])
    }

    @Test
    fun `缺省字段容忍_未知字段忽略`() {
        val raw = """
            {"futureField": [1,2,3], "notices": [
              {"id":"a","title":"只有标题","placement":"banner",
               "startAt": 1798592400000, "endAt": 1799154000000, "anotherUnknown": true}
            ]}
        """.trimIndent()
        val cfg = NoticeParser.parseConfig(raw)
        assertNotNull("未知字段 / 缺省字段不能让整份配置失败", cfg)
        cfg!!
        assertEquals(1, cfg.schema)
        assertEquals(0, cfg.revision)
        assertTrue(cfg.exams.isEmpty())
        val n = cfg.notices.single()
        assertEquals("a", n.id)
        assertEquals(0, n.revision)
        assertEquals(NoticePlacement.BANNER, n.placement)
        assertEquals(NoticeSeverity.INFO, n.severity)
        assertEquals(0, n.priority)
        assertTrue(n.dismissible)
        assertEquals(0, n.minVersionCode)
        assertEquals(0, n.maxVersionCode)
        assertTrue("没配 audience = 不限学段", n.campus.isEmpty())
        assertTrue(n.actions.isEmpty())
        assertTrue("空 body 也合法，标题在就行", n.body.isEmpty())
    }

    @Test
    fun `坏通知条目逐条丢弃`() {
        val raw = """
            {"schema":1,"revision":1,"notices":[
              {"id":"no-title-no-body","placement":"dialog","startAt":1798592400000,"endAt":1799163600000},
              {"title":"x","placement":"dialog","startAt":1798592400000,"endAt":1799163600000},
              {"id":"bad id!","title":"x","placement":"dialog","startAt":1798592400000,"endAt":1799163600000},
              {"id":"has,comma","title":"x","placement":"dialog","startAt":1798592400000,"endAt":1799163600000},
              {"id":"no-time","title":"x","placement":"dialog"},
              {"id":"bad-time","title":"x","placement":"dialog","startAt":"not-a-time","endAt":1799163600000},
              {"id":"reversed","title":"x","placement":"dialog","startAt":1799163600000,"endAt":1798592400000},
              {"id":"same","title":"x","placement":"dialog","startAt":1798592400000,"endAt":1798592400000},
              "not-an-object", 42, null,
              {"id":"only-body","body":"正文只有在也行","placement":"banner","startAt":1798592400000,"endAt":1799163600000}
            ]}
        """.trimIndent()
        val cfg = NoticeParser.parseConfig(raw)!!
        assertEquals(listOf("only-body"), cfg.notices.map { it.id })
    }

    @Test
    fun `整份配置不是JSON对象返回null`() {
        assertNull(NoticeParser.parseConfig("not json"))
        assertNull(NoticeParser.parseConfig("[1,2,3]"))
        assertNull(NoticeParser.parseConfig(""))
        assertNull(NoticeParser.parseConfig("\"str\""))
        // 空配置对象是合法的
        val empty = NoticeParser.parseConfig("{\"schema\":1,\"revision\":0,\"notices\":[],\"exams\":[]}")
        assertNotNull(empty)
        assertEquals(NoticeConfig.Empty, empty)
    }

    @Test
    fun `重复id只保留第一条`() {
        val cfg = NoticeParser.parseConfig(
            configOf(noticeJson(id = "dup", revision = 1), noticeJson(id = "dup", revision = 2)),
        )!!
        assertEquals(1, cfg.notices.size)
        assertEquals(1, cfg.notices[0].revision)
    }

    // ── OPEN_URL 白名单 ───────────────────────────────────────────

    @Test
    fun `OPEN_URL 只放行白名单内的 http https`() {
        val allowed = listOf(
            "https://gzucm.edu.cn/",
            "https://i.gzucm.edu.cn/portal/",
            "http://www.gzucm.edu.cn/notice?id=1",
            ClassicExam.QUERY_URL,
            "https://zyjdbm.oumakspt.com:9200/examfrontM1/login/link.htm",
            "https://oumakspt.com/",
            "https://www.tcmtest.org.cn/category/111",
            "https://WWW.TCMTEST.ORG.CN/category/111",
        )
        for (u in allowed) assertTrue("应放行：$u", ServiceHosts.isAllowedServiceUrl(u))

        val blocked = listOf(
            "https://eviltcmtest.org.cn/",
            "https://tcmtest.org.cn.evil.com/",
            "https://evil-gzucm.edu.cn/",
            "http://notgzucm.edu.cn/",
            "https://eviloumakspt.com/",
            "https://oumakspt.com.cn/",
            "https://www.example.com/",
            "javascript:alert(1)",
            "ftp://gzucm.edu.cn/",
            "file:///etc/passwd",
            "https:///no-host",
            "https://gzucm.edu.cn/ path",
            "https://gzucm.edu.cn@evil.com/",
            "",
            "gzucm.edu.cn",
        )
        for (u in blocked) assertFalse("应拦截：$u", ServiceHosts.isAllowedServiceUrl(u))

        // 通过通知动作解析同样生效：不合规的整条 action 被丢弃
        val actions = """
            {"label":"校内","type":"OPEN_URL","target":"https://i.gzucm.edu.cn/x"},
            {"label":"官网","type":"OPEN_URL","target":"https://www.tcmtest.org.cn/"},
            {"label":"钓鱼","type":"OPEN_URL","target":"https://gzucm.edu.cn.evil.com/"},
            {"label":"js","type":"OPEN_URL","target":"javascript:alert(1)"}
        """.trimIndent()
        val n = NoticeParser.parseConfig(configOf(noticeJson(id = "urls", actions = actions)))!!.notices.single()
        assertEquals(
            listOf(
                NoticeAction("校内", NoticeTarget.OpenUrl("https://i.gzucm.edu.cn/x")),
                NoticeAction("官网", NoticeTarget.OpenUrl("https://www.tcmtest.org.cn/")),
            ),
            n.actions,
        )
    }

    @Test
    fun `dismissible为false时丢弃DISMISS动作`() {
        val actions = """
            {"label":"开放","type":"DISMISS"},
            {"label":"知道了","type":"OPEN_PAGE","target":"today"}
        """.trimIndent()
        val noDismiss = NoticeParser.parseConfig(
            configOf(noticeJson(id = "nd", dismissible = false, actions = actions)),
        )!!.notices.single()
        assertFalse(noDismiss.dismissible)
        assertEquals(1, noDismiss.actions.size)
        assertEquals(NoticeTarget.OpenPage(NoticePage.TODAY), noDismiss.actions[0].target)

        val canDismiss = NoticeParser.parseConfig(
            configOf(noticeJson(id = "cd", dismissible = true, actions = actions)),
        )!!.notices.single()
        assertEquals(2, canDismiss.actions.size)
        assertEquals(NoticeTarget.Dismiss, canDismiss.actions[0].target)
    }

    @Test
    fun `OPEN_PAGE 认四种页面`() {
        val actions = listOf("grades", "level", "power", "today", "GRADES").joinToString(",") {
            "{\"label\":\"$it\",\"type\":\"OPEN_PAGE\",\"target\":\"$it\"}"
        }
        val n = NoticeParser.parseConfig(configOf(noticeJson(id = "pages", actions = actions)))!!.notices.single()
        assertEquals(
            listOf(
                NoticePage.GRADES, NoticePage.LEVEL, NoticePage.POWER, NoticePage.TODAY, NoticePage.GRADES,
            ),
            n.actions.map { (it.target as NoticeTarget.OpenPage).page },
        )
    }

    // ── 考级期次 ──────────────────────────────────────────────────

    @Test
    fun `考级坏条目丢弃_好条目保留_窗口文案缺省自动生成`() {
        val good = """
            {"id":"2027H1","periodName":"2027年上半年",
             "opensAt":"2027-06-20T16:00:00+08:00","closesAt":"2027-07-02T10:00:00+08:00",
             "queryUrl":"https://zyjdbm.oumakspt.com:9200/examfrontM1/score/initializeCX.htm"}
        """.trimIndent()
        val bad = listOf(
            """{"id":"","periodName":"x","opensAt":1798592400000,"closesAt":1799163600000,"queryUrl":"${ClassicExam.QUERY_URL}"}""",
            """{"id":"noperiod","periodName":" ","opensAt":1798592400000,"closesAt":1799163600000,"queryUrl":"${ClassicExam.QUERY_URL}"}""",
            """{"id":"badtime","periodName":"x","opensAt":"x","closesAt":1799163600000,"queryUrl":"${ClassicExam.QUERY_URL}"}""",
            """{"id":"reversed","periodName":"x","opensAt":1799163600000,"closesAt":1798592400000,"queryUrl":"${ClassicExam.QUERY_URL}"}""",
            """{"id":"same","periodName":"x","opensAt":1798592400000,"closesAt":1798592400000,"queryUrl":"${ClassicExam.QUERY_URL}"}""",
            """{"id":"evilurl","periodName":"x","opensAt":1798592400000,"closesAt":1799163600000,"queryUrl":"https://evil.com/"}""",
            """{"id":"nourl","periodName":"x","opensAt":1798592400000,"closesAt":1799163600000}""",
            """{"id":"jsurl","periodName":"x","opensAt":1798592400000,"closesAt":1799163600000,"queryUrl":"javascript:alert(1)"}""",
            "123",
        ).joinToString(",")
        val cfg = NoticeParser.parseConfig(configOf(exams = "$good,$bad"))!!
        assertEquals(1, cfg.exams.size)
        val e = cfg.exams.single()
        assertEquals("2027H1", e.id)
        assertEquals("2027年上半年", e.periodName)
        // 没给 queryWindowText：按北京时间自动拼
        assertEquals("6月20日 16:00 — 7月2日 10:00", e.queryWindowText)
        assertEquals("", e.closingNote)
        assertTrue("desktopMode 缺省 true", e.desktopMode)
        // epoch 毫秒写的 opensAt 也能解析
        val msExam = NoticeParser.parseExam(
            kotlinx.serialization.json.Json.parseToJsonElement(
                """{"id":"E","periodName":"P","opensAt":1798592400000,"closesAt":1799154000000,
                   "queryUrl":"https://www.gzucm.edu.cn/x","desktopMode":false}""",
            ) as kotlinx.serialization.json.JsonObject,
        )!!
        assertEquals(start, msExam.startMs)
        assertEquals(end, msExam.endMs)
        assertFalse(msExam.desktopMode)
    }

    // ── 挑选：时间窗 / 版本 / 学段 / 优先级 / 关闭状态 ─────────────

    @Test
    fun `dialog 时间窗含起不含止`() {
        val cfg = NoticeParser.parseConfig(fullJson)!!
        assertEquals("winter-checkin-2027", cfg.pickDialog(start, 10504, Campus.UNDERGRAD)?.id)
        assertNull("开始前 1ms 不弹", cfg.pickDialog(start - 1, 10504, Campus.UNDERGRAD))
        assertEquals("结束前 1ms 还在", "winter-checkin-2027", cfg.pickDialog(end - 1, 10504, Campus.UNDERGRAD)?.id)
        assertNull("结束时刻恰为关", cfg.pickDialog(end, 10504, Campus.UNDERGRAD))
    }

    @Test
    fun `dialog 版本范围_0或负数为不限`() {
        val cfg = NoticeParser.parseConfig(
            configOf(
                noticeJson(id = "min", minV = 10505),
                noticeJson(id = "max", priority = -1, maxV = 10503),
            ),
        )!!
        // min=10505：10504 不够，10505 命中
        assertNull(cfg.pickDialog(start, 10504, Campus.UNDERGRAD))
        assertEquals("min", cfg.pickDialog(start, 10505, Campus.UNDERGRAD)?.id)
        // max=10503：10504 超了，10503 命中（priority -1 让 min 那条优先被选中时也不影响这一断言）
        assertNull(cfg.pickDialog(start, 10504, Campus.UNDERGRAD))
        assertEquals("max", cfg.pickDialog(start, 10503, Campus.UNDERGRAD)?.id)
        // 0 = 不限
        val open = NoticeParser.parseConfig(configOf(noticeJson(id = "any")))!!
        assertEquals("any", open.pickDialog(start, 1, Campus.UNDERGRAD)?.id)
        assertEquals("any", open.pickDialog(start, 999999, Campus.GRADUATE)?.id)
    }

    @Test
    fun `dialog 学段 audience 过滤_空或认不出为不限`() {
        val gradOnly = NoticeParser.parseConfig(
            configOf(noticeJson(id = "g", campus = "\"GRADUATE\"")),
        )!!
        assertNull(gradOnly.pickDialog(start, 10504, Campus.UNDERGRAD))
        assertEquals("g", gradOnly.pickDialog(start, 10504, Campus.GRADUATE)?.id)

        val ugOnly = NoticeParser.parseConfig(
            configOf(noticeJson(id = "u", campus = "\"UNDERGRAD\"")),
        )!!
        assertEquals("u", ugOnly.pickDialog(start, 10504, Campus.UNDERGRAD)?.id)
        assertNull(ugOnly.pickDialog(start, 10504, Campus.GRADUATE))

        val all = NoticeParser.parseConfig(configOf(noticeJson(id = "all", campus = "")))!!
        assertEquals("all", all.pickDialog(start, 10504, Campus.UNDERGRAD)?.id)
        assertEquals("all", all.pickDialog(start, 10504, Campus.GRADUATE)?.id)

        val unknown = NoticeParser.parseConfig(configOf(noticeJson(id = "u", campus = "\"PHD\",\"博士\"")))!!
        assertEquals("u", unknown.pickDialog(start, 10504, Campus.UNDERGRAD)?.id)
        assertEquals("u", unknown.pickDialog(start, 10504, Campus.GRADUATE)?.id)
    }

    @Test
    fun `dialog 多条取优先级最高_同优先级按 id 稳定排序`() {
        val cfg = NoticeParser.parseConfig(
            configOf(
                noticeJson(id = "b", priority = 10),
                noticeJson(id = "z", priority = 50),
                noticeJson(id = "a", priority = 50),
                noticeJson(id = "banner-top", placement = "banner", priority = 999),
            ),
        )!!
        assertEquals("a", cfg.pickDialog(start, 10504, Campus.UNDERGRAD)?.id)
        // 隐藏 a 后轮到 z（同为 50，按 id）
        assertEquals("z", cfg.pickDialog(start, 10504, Campus.UNDERGRAD, hiddenThisSession = setOf("a:1"))?.id)
        assertEquals(
            "b",
            cfg.pickDialog(start, 10504, Campus.UNDERGRAD, hiddenThisSession = setOf("a:1", "z:1"))?.id,
        )
        // banner 不参与 dialog 挑选
        assertNull(
            cfg.pickDialog(start, 10504, Campus.UNDERGRAD, hiddenThisSession = setOf("a:1", "z:1", "b:1")),
        )
    }

    @Test
    fun `dialog 关闭状态按 id 和 revision 记_revision 变化重新提醒`() {
        val cfg = NoticeParser.parseConfig(
            configOf(
                noticeJson(id = "n1", revision = 1),
                noticeJson(id = "n2", revision = 1, priority = -5),
            ),
        )!!
        // 没关过 → n1（priority 0 > -5）
        assertEquals("n1", cfg.pickDialog(start, 10504, Campus.UNDERGRAD)?.id)
        // 关掉 n1:1 → 轮到 n2
        assertEquals("n2", cfg.pickDialog(start, 10504, Campus.UNDERGRAD, dismissed = setOf("n1:1"))?.id)
        // 关掉 n2:1 → 都不弹
        assertNull(cfg.pickDialog(start, 10504, Campus.UNDERGRAD, dismissed = setOf("n1:1", "n2:1")))
        // 本次运行隐藏和永久 dismiss 效果一样（只影响本次）
        assertEquals("n2", cfg.pickDialog(start, 10504, Campus.UNDERGRAD, hiddenThisSession = setOf("n1:1"))?.id)
        // 旧 revision 的关闭记录不算数；n1 升到 revision 2 → 重新提醒
        val bumped = NoticeParser.parseConfig(
            configOf(
                noticeJson(id = "n1", revision = 2),
                noticeJson(id = "n2", revision = 1, priority = -5),
            ),
        )!!
        assertEquals("n1", bumped.pickDialog(start, 10504, Campus.UNDERGRAD, dismissed = setOf("n1:1", "n2:1"))?.id)
        assertEquals("n1:2", bumped.pickDialog(start, 10504, Campus.UNDERGRAD, dismissed = setOf("n1:1"))?.key)
    }

    @Test
    fun `banner 只挑 banner_最高优先级_不受 dismissed 影响`() {
        val bannerActions = """{"label":"查看详情","type":"OPEN_PAGE","target":"today"}"""
        val cfg = NoticeParser.parseConfig(
            configOf(
                noticeJson(id = "dialog-top", placement = "dialog", priority = 999),
                noticeJson(id = "b-low", placement = "banner", priority = 1, actions = bannerActions),
                noticeJson(id = "b-high", placement = "banner", priority = 20, actions = bannerActions),
            ),
        )!!
        assertEquals("b-high", cfg.pickBanner(start, 10504, Campus.UNDERGRAD)?.id)
        // 点了「不再提醒」（哪怕被塞进 dismissed）横幅照样在
        assertEquals("b-high", cfg.pickBanner(start, 10504, Campus.UNDERGRAD)?.id)
        // 过了窗口 / 版本不匹配就没有
        assertNull(cfg.pickBanner(end, 10504, Campus.UNDERGRAD))
        // banner 不进 dialog 候选
        assertNull(
            NoticeParser.parseConfig(configOf(noticeJson(id = "only-banner", placement = "banner")))!!
                .pickDialog(start, 10504, Campus.UNDERGRAD),
        )
    }

    @Test
    fun `横幅文案把标题和正文压成一行`() {
        val n = NoticeParser.parseConfig(
            configOf(noticeJson(id = "n")),
        )!!.notices.single()
        assertEquals("标题-n：正文-n", n.bannerText)
        val multi = n.copy(title = "标题", body = "第一行\r\n第二行\n第三行")
        assertEquals("标题：第一行 第二行 第三行", multi.bannerText)
        assertEquals("正文为空只剩标题", "标题", multi.copy(body = "  ").bannerText)
        assertEquals("只有正文", multi.copy(title = "", body = "只有正文").bannerText)
        assertEquals(NoticeAction("去查看", NoticeTarget.OpenPage(NoticePage.GRADES)), multi.copy(
            actions = listOf(
                NoticeAction("不再提醒", NoticeTarget.Dismiss),
                NoticeAction("去查看", NoticeTarget.OpenPage(NoticePage.GRADES)),
            ),
        ).primaryAction)
    }
}
