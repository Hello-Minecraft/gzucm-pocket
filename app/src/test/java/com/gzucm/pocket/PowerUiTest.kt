package com.gzucm.pocket

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.gzucm.pocket.core.PowerInfo
import com.gzucm.pocket.ui.power.PowerBindDialog
import com.gzucm.pocket.ui.power.PowerBindReason
import com.gzucm.pocket.ui.power.PowerScreen
import com.gzucm.pocket.ui.theme.GzucmTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 电费页 / 绑定提示弹窗的 Compose 冒烟（2026-12-23）。
 *
 * 盯住用户可见的三件事：
 *   · 欠费负数正常显示负号，用「已欠费 X 度」说清楚
 *   · 未知 / 0 度不再装成可信的 0 度，改成「--」并给「查看绑定方法」入口
 *   · 绑定提示是居中弹窗，按钮「查看绑定方法」/「知道了」各自回调
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class PowerUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val base = PowerInfo(
        balance = 11.78,
        unit = "度",
        roomLabel = "三元里6栋 213",
        token = "t",
        schoolAreaNo = "2",
        buildingNo = "5754",
        roomNum = "5770",
    )

    private fun set(block: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent {
            GzucmTheme(darkTheme = true) {
                Surface(Modifier.fillMaxSize()) { block() }
            }
        }
    }

    @Test
    fun `欠费负数正常显示负号与欠费提示`() {
        set { PowerScreen(power = base.copy(balance = -2.5), daily = emptyList(), loading = false) }
        rule.onNodeWithText("-2.50").assertIsDisplayed()
        rule.onNodeWithText("已欠费 2.50 度，请及时充值").assertIsDisplayed()
    }

    @Test
    fun `余额未知显示占位与绑定入口 不进欠费分支`() {
        var opened = 0
        set {
            PowerScreen(
                power = base.copy(balance = 0.0, balanceKnown = false),
                daily = emptyList(),
                loading = false,
                onOpenRebindGuide = { opened++ },
            )
        }
        rule.onNodeWithText("--").assertIsDisplayed()
        rule.onNodeWithText("暂时没查到电费余额，可能宿舍还没在微信小程序里绑定").assertIsDisplayed()
        rule.onNodeWithText("查看绑定方法").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `0度不显示成可信的0度并给绑定入口`() {
        var opened = 0
        set {
            PowerScreen(
                power = base.copy(balance = 0.0),
                daily = emptyList(),
                loading = false,
                onOpenRebindGuide = { opened++ },
            )
        }
        rule.onNodeWithText("--").assertIsDisplayed()
        rule.onNodeWithText("余额显示为 0 度，可能宿舍还没绑定；若刚用完电可忽略").assertIsDisplayed()
        rule.onNodeWithText("查看绑定方法").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `空态保留同步入口并新增绑定方法入口`() {
        var sync = 0
        var guide = 0
        set {
            PowerScreen(
                power = null,
                daily = emptyList(),
                loading = false,
                onSync = { sync++ },
                onOpenRebindGuide = { guide++ },
            )
        }
        rule.onNodeWithText("同步校园卡").performClick()
        rule.onNodeWithText("查看小程序绑定方法").performClick()
        assertEquals(1, sync)
        assertEquals(1, guide)
    }

    @Test
    fun `没查到时弹居中对话框 两个按钮各自回调`() {
        var guide = 0
        var dismissed = 0
        set {
            PowerBindDialog(
                reason = PowerBindReason.UNKNOWN,
                onOpenGuide = { guide++ },
                onDismiss = { dismissed++ },
            )
        }
        rule.onNodeWithText("没查到电费").assertIsDisplayed()
        rule.onNodeWithText("查看绑定方法").performClick()
        assertEquals(1, guide)
        rule.onNodeWithText("知道了").performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun `0度弹窗文案提示刚用完电可忽略`() {
        set {
            PowerBindDialog(
                reason = PowerBindReason.ZERO,
                onOpenGuide = {},
                onDismiss = {},
            )
        }
        rule.onNodeWithText("电费显示为 0 度").assertIsDisplayed()
        rule.onNodeWithText("广州中医药大学一卡通", substring = true).assertIsDisplayed()
        rule.onNodeWithText("确实刚用完电", substring = true).assertIsDisplayed()
    }
}
