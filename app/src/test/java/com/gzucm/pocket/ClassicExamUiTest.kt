package com.gzucm.pocket

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.gzucm.pocket.core.ClassicExam
import com.gzucm.pocket.core.ClassicExamSession
import com.gzucm.pocket.ui.grades.GradesScreen
import com.gzucm.pocket.ui.theme.GzucmTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 经典等级考在成绩页上的两种提醒（Compose 冒烟）：
 *
 * - 弹窗：窗口内且本期没点过「不再提醒」时进入成绩页弹一次；
 *   点「去查询」只回调、不写任何标记；点「不再提醒」只回调、关弹窗；
 *   已经点过「不再提醒」（examDismissed = true）就不再弹。
 * - 考级页顶部横幅：只要在窗口内（examSession 非空）就有 ——
 *   **考级成绩为空、且已经点过「不再提醒」时也照样在**；窗口外两者都没有。
 *
 * 横幅是无限循环跑马灯（infinite animation），`mainClock.autoAdvance` 开着的话
 * waitForIdle 会一直等动画。所以横幅相关用例用 `initialTabIndex = 1` 直接落在
 * 考级页、关掉自动推时钟、不注入点击（autoAdvance=false 时点击事件推不动）；
 * 弹窗按钮的点击放在课程成绩页（没有跑马灯）用默认的自动推时钟来点。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class ClassicExamUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val session: ClassicExamSession = ClassicExam.current

    private fun set(autoAdvance: Boolean = true, block: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = autoAdvance
        rule.setContent {
            GzucmTheme(darkTheme = true) {
                Surface(Modifier.fillMaxSize()) { block() }
            }
        }
        if (!autoAdvance) rule.mainClock.advanceTimeBy(500)
    }

    private fun grades(
        examSession: ClassicExamSession?,
        examDismissed: Boolean,
        initialTabIndex: Int = 0,
        onQuery: () -> Unit = {},
        onNever: () -> Unit = {},
    ): @Composable () -> Unit = {
        GradesScreen(
            grades = emptyList(),
            levels = emptyList(),
            fitness = emptyList(),
            loading = false,
            onRefresh = {},
            initialTabIndex = initialTabIndex,
            examSession = examSession,
            examDismissed = examDismissed,
            onOpenExamQuery = onQuery,
            onExamNeverRemind = onNever,
        )
    }

    @Test
    fun `窗口内首次进入弹出提醒且正文含用户原话_点去查询只回调不写标记`() {
        var queries = 0
        var never = 0
        set(block = grades(session, false, onQuery = { queries++ }, onNever = { never++ }))

        // 标题 + 查询时间 + 用户原话提醒
        rule.onNodeWithText("2026年下半年经典等级考成绩已出！").assertIsDisplayed()
        rule.onNodeWithText("查询时间：12月22日 16:00 — 1月4日 10:00").assertIsDisplayed()
        rule.onNodeWithText("仅提供查询功能，因超出教务系统范围，故不获取数据，请自行截图保存。")
            .assertIsDisplayed()

        rule.onNodeWithText("去查询").performClick()
        assertEquals("点去查询应打开查询页", 1, queries)
        assertEquals("点去查询不算不再提醒", 0, never)
        rule.onNodeWithText("2026年下半年经典等级考成绩已出！").assertDoesNotExist()
    }

    @Test
    fun `点不再提醒只回调并关闭弹窗`() {
        var never = 0
        var queries = 0
        set(block = grades(session, false, onQuery = { queries++ }, onNever = { never++ }))

        rule.onNodeWithText("不再提醒").performClick()
        assertEquals("点不再提醒应回调一次", 1, never)
        assertEquals(0, queries)
        rule.onNodeWithText("2026年下半年经典等级考成绩已出！").assertDoesNotExist()
        rule.onNodeWithText("不再提醒").assertDoesNotExist()
    }

    @Test
    fun `已点过不再提醒不弹窗_考级页横幅照常显示（考级成绩为空）`() {
        // 考级页 + 无限跑马灯：手动推时钟，不注入点击
        set(autoAdvance = false, block = grades(session, examDismissed = true, initialTabIndex = 1))

        rule.onNodeWithText("2026年下半年经典等级考成绩已出！").assertDoesNotExist()
        rule.onNodeWithText("去查询").assertDoesNotExist()
        rule.onNodeWithText(session.bannerText).assertExists()
        rule.onNodeWithText("暂无考级成绩").assertExists()
    }

    @Test
    fun `窗口内未点不再提醒_考级页也在弹窗之上显示横幅`() {
        set(autoAdvance = false, block = grades(session, examDismissed = false, initialTabIndex = 1))

        rule.onNodeWithText("2026年下半年经典等级考成绩已出！").assertExists()
        rule.onNodeWithText(session.bannerText).assertExists()
    }

    @Test
    fun `窗口外既没有弹窗也没有横幅`() {
        set(autoAdvance = false, block = grades(examSession = null, examDismissed = false, initialTabIndex = 1))

        rule.onNodeWithText("去查询").assertDoesNotExist()
        rule.onNodeWithText(session.bannerText).assertDoesNotExist()
        rule.onNodeWithText("暂无考级成绩").assertExists()
    }
}
