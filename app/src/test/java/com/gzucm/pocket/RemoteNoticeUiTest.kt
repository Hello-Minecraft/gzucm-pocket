package com.gzucm.pocket

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.gzucm.pocket.core.Campus
import com.gzucm.pocket.core.ClassicExam
import com.gzucm.pocket.core.ClassicExamSession
import com.gzucm.pocket.core.NoticeAction
import com.gzucm.pocket.core.NoticeItem
import com.gzucm.pocket.core.NoticePage
import com.gzucm.pocket.core.NoticeParser
import com.gzucm.pocket.core.NoticePlacement
import com.gzucm.pocket.core.NoticeSeverity
import com.gzucm.pocket.core.NoticeTarget
import com.gzucm.pocket.ui.components.RemoteNoticeDialog
import com.gzucm.pocket.ui.grades.GradesScreen
import com.gzucm.pocket.ui.theme.GzucmTheme
import com.gzucm.pocket.ui.today.TodayScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.OffsetDateTime

/**
 * 云端通用通知的 Compose 冒烟：
 * - 通用弹窗 RemoteNoticeDialog 渲染标题 / 正文 / 按钮，点击回调动作
 * - 无动作 → 「知道了」；dismissible=false（解析层已丢 DISMISS）→ 没有「不再提醒」
 * - 今日页顶部通用横幅：传了 noticeBanner 才出现（默认 null 不影响老调用）
 * - 成绩页：进入时 examSession 还是 null、之后远端期次到达 → 补弹考级提醒
 *   （2026-12-23 云端化后的时序，GradesScreen 弹窗按 examSession.id 重置）
 *
 * 横幅是无限跑马灯（infinite animation），相关用例关掉 autoAdvance 手动推时钟
 * （同 ClassicExamUiTest）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class RemoteNoticeUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val start = OffsetDateTime.parse("2026-12-30T09:00:00+08:00").toInstant().toEpochMilli()
    private val end = OffsetDateTime.parse("2027-01-05T21:00:00+08:00").toInstant().toEpochMilli()

    private fun notice(
        title: String = "寒假离校登记已开放",
        body: String = "第一行\n第二行",
        placement: NoticePlacement = NoticePlacement.DIALOG,
        severity: NoticeSeverity = NoticeSeverity.INFO,
        actions: List<NoticeAction> = listOf(
            NoticeAction("去查看", NoticeTarget.OpenPage(NoticePage.GRADES)),
            NoticeAction("不再提醒", NoticeTarget.Dismiss),
        ),
    ) = NoticeItem(
        id = "winter-checkin-2027",
        revision = 1,
        title = title,
        body = body,
        placement = placement,
        severity = severity,
        startMs = start,
        endMs = end,
        priority = 50,
        campus = setOf(Campus.UNDERGRAD, Campus.GRADUATE),
        actions = actions,
    )

    private fun set(autoAdvance: Boolean = true, block: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = autoAdvance
        rule.setContent {
            GzucmTheme(darkTheme = true) {
                Surface(Modifier.fillMaxSize()) { block() }
            }
        }
        if (!autoAdvance) rule.mainClock.advanceTimeBy(500)
    }

    @Test
    fun `通用弹窗渲染标题正文与按钮并回调动作`() {
        val actions = mutableListOf<NoticeAction>()
        var dismissed = 0
        set {
            RemoteNoticeDialog(
                notice = notice(),
                onAction = { actions += it },
                onDismiss = { dismissed++ },
            )
        }

        rule.onNodeWithText("寒假离校登记已开放").assertIsDisplayed()
        rule.onNodeWithText("第一行\n第二行").assertIsDisplayed()

        rule.onNodeWithText("去查看").performClick()
        assertEquals("点主按钮应回调该动作", 1, actions.size)
        assertEquals(NoticeTarget.OpenPage(NoticePage.GRADES), actions[0].target)

        rule.onNodeWithText("不再提醒").performClick()
        assertEquals("点次按钮应回调该动作", 2, actions.size)
        assertEquals(NoticeTarget.Dismiss, actions[1].target)
        assertEquals("按钮回调不直接触发 onDismiss（由状态层决定关不关）", 0, dismissed)
    }

    @Test
    fun `没有配置动作时给知道了按钮_点它只回调关闭`() {
        var dismissed = 0
        set {
            RemoteNoticeDialog(
                notice = notice(actions = emptyList()),
                onAction = {},
                onDismiss = { dismissed++ },
            )
        }
        rule.onNodeWithText("知道了").assertIsDisplayed()
        rule.onNodeWithText("知道了").performClick()
        assertEquals(1, dismissed)
        rule.onNodeWithText("去查看").assertDoesNotExist()
        rule.onNodeWithText("不再提醒").assertDoesNotExist()
    }

    @Test
    fun `dismissible为false的通知不显示不再提醒`() {
        // 走真实解析：DISMISS 动作在解析层就被丢掉了
        val raw = """
            {"schema":1,"revision":1,"notices":[
              {"id":"n1","revision":1,"title":"重要提醒","body":"不能永久关闭",
               "placement":"dialog","dismissible":false,
               "startAt":1798592400000,"endAt":1799154000000,
               "actions":[
                 {"label":"去看看","type":"OPEN_PAGE","target":"today"},
                 {"label":"不再提醒","type":"DISMISS"}
               ]}
            ]}
        """.trimIndent()
        val parsed = NoticeParser.parseConfig(raw)!!.notices.single()
        var count = 0
        set {
            RemoteNoticeDialog(notice = parsed, onAction = { count++ }, onDismiss = {})
        }
        rule.onNodeWithText("重要提醒").assertIsDisplayed()
        rule.onNodeWithText("去看看").performClick()
        assertEquals(1, count)
        rule.onNodeWithText("不再提醒").assertDoesNotExist()
    }

    @Test
    fun `今日页顶部显示通用通知横幅_默认不传则没有`() {
        val banner = notice(
            title = "图书馆期末开放时间调整",
            body = "1月1日—1月3日 8:30—17:00",
            placement = NoticePlacement.BANNER,
        )
        set(autoAdvance = false) {
            TodayScreen(
                semester = null,
                currentWeek = 1,
                sessions = emptyList(),
                power = null,
                powerDaily = emptyList(),
                onCourseClick = {},
                onOpenPower = {},
                onOpenSettings = {},
                onRefresh = {},
                syncing = false,
                noticeBanner = banner,
                onNoticeBannerClick = {},
            )
        }
        rule.onNodeWithText(banner.bannerText).assertExists()
        assertTrue(banner.bannerText.contains("图书馆期末开放时间调整"))
        assertTrue(banner.bannerText.contains("8:30—17:00"))
    }

    @Test
    fun `今日页不传 noticeBanner 时行为零变化`() {
        set(autoAdvance = false) {
            TodayScreen(
                semester = null,
                currentWeek = 1,
                sessions = emptyList(),
                power = null,
                powerDaily = emptyList(),
                onCourseClick = {},
                onOpenPower = {},
                onOpenSettings = {},
                onRefresh = {},
                syncing = false,
            )
        }
        rule.onNodeWithText("图书馆期末开放时间调整").assertDoesNotExist()
        rule.onNodeWithText("今日课程").assertExists()
    }

    @Test
    fun `进成绩页时远端期次还没回来_之后到达会补弹考级提醒`() {
        val remote: ClassicExamSession = ClassicExam.localSessions.last()
        var holder: MutableState<ClassicExamSession?>? = null
        rule.setContent {
            GzucmTheme(darkTheme = true) {
                Surface(Modifier.fillMaxSize()) {
                    val session = remember { mutableStateOf<ClassicExamSession?>(null) }
                    holder = session
                    GradesScreen(
                        grades = emptyList(),
                        levels = emptyList(),
                        fitness = emptyList(),
                        loading = false,
                        onRefresh = {},
                        examSession = session.value,
                        examDismissed = false,
                    )
                }
            }
        }
        // 进入时远端期次还没回来：不弹
        rule.onNodeWithText(remote.title).assertDoesNotExist()
        rule.onNodeWithText("去查询").assertDoesNotExist()

        // 远端配置到达 → examSession 从 null 变成当期 → 补弹一次
        rule.runOnIdle { holder!!.value = remote }
        rule.onNodeWithText(remote.title).assertIsDisplayed()
        rule.onNodeWithText("去查询").assertIsDisplayed()

        // 点掉之后同一期次内不会再自己冒出来
        rule.onNodeWithText("去查询").performClick()
        rule.onNodeWithText(remote.title).assertDoesNotExist()
    }
}
