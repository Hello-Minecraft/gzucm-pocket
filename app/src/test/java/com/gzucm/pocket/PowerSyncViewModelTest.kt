package com.gzucm.pocket

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.gzucm.pocket.core.Net
import com.gzucm.pocket.core.PowerInfo
import com.gzucm.pocket.core.SessionStore
import com.gzucm.pocket.ui.AppViewModel
import com.gzucm.pocket.ui.power.PowerBindReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ViewModel 侧电费同步落库判定（2026-12-23）。
 *
 * 钉住三件事：
 *   · 真实欠费负数（-2.5）照常写进 state / 缓存，不被当未知、不触发绑定提示
 *   · balanceKnown = false 的「只拿到房间」只更新房间，余额保持原值；
 *     以前没有旧余额时会被填成 0.0 当成真实 0 度，现在保持未知
 *   · 0.0 度 / 未知 / 通道失败都递增 powerBindPromptSeq，正常正数不递增
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PowerSyncViewModelTest {

    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    private fun store() = SessionStore(app)

    private fun info(
        balance: Double = 12.3,
        roomLabel: String = "三元里6栋 213",
        roomNum: String = "5770",
        known: Boolean = true,
    ) = PowerInfo(
        balance = balance,
        unit = "度",
        roomLabel = roomLabel,
        token = "t",
        schoolAreaNo = "2",
        buildingNo = "5754",
        roomNum = roomNum,
        balanceKnown = known,
    )

    @Before
    fun resetCache() {
        Net.init(app)
        store().cachedPower = null
        store().cachedPowerDaily = null
        store().powerCheckedAt = 0L
        store().powerDaysLeft = -1f
    }

    @Test
    fun `真实欠费负数写入 state 与缓存 不被当未知`() {
        val vm = AppViewModel(app)
        vm.applyEcardSync(info(balance = -2.5), emptyList())

        val p = vm.state.power
        assertNotNull(p)
        assertEquals(-2.5, p!!.balance, 0.001)
        assertTrue("负数仍是余额已知", p.balanceKnown)
        assertEquals("正常负数不该触发绑定提示", 0, vm.state.powerBindPromptSeq)

        val cached = Net.json.decodeFromString(
            PowerInfo.serializer(),
            store().cachedPower ?: "",
        )
        assertEquals(-2.5, cached.balance, 0.001)
        assertTrue(cached.balanceKnown)
    }

    @Test
    fun `未知只更新房间 不动已有余额 并触发绑定提示`() {
        val vm = AppViewModel(app)
        vm.applyEcardSync(info(balance = 12.3, roomLabel = "三元里6栋 213", roomNum = "5770"), emptyList())
        assertEquals(0, vm.state.powerBindPromptSeq)

        val roomOnly = info(balance = -1.0, roomLabel = "三元里6栋 211", roomNum = "211", known = false)
        vm.applyEcardSync(roomOnly, emptyList())

        val p = vm.state.power!!
        assertEquals("余额保持旧值", 12.3, p.balance, 0.001)
        assertTrue(p.balanceKnown)
        assertEquals("房间要更新成新值", "三元里6栋 211", p.roomLabel)
        assertEquals("211", p.roomNum)
        assertEquals("未知结果要弹绑定提示", 1, vm.state.powerBindPromptSeq)
        assertEquals(PowerBindReason.UNKNOWN, vm.state.powerBindPromptReason)

        val cached = Net.json.decodeFromString(PowerInfo.serializer(), store().cachedPower ?: "")
        assertEquals(12.3, cached.balance, 0.001)
        assertEquals("三元里6栋 211", cached.roomLabel)
    }

    @Test
    fun `原本没有余额时未知不会伪装成真实0度`() {
        val vm = AppViewModel(app)
        vm.applyEcardSync(info(balance = -1.0, roomLabel = "三元里6栋 211", roomNum = "211", known = false), emptyList())

        val p = vm.state.power!!
        assertFalse("没有旧余额时保持未知", p.balanceKnown)
        assertEquals(0.0, p.balance, 0.001)
        assertEquals("三元里6栋 211", p.roomLabel)
        assertEquals(1, vm.state.powerBindPromptSeq)
        assertEquals(PowerBindReason.UNKNOWN, vm.state.powerBindPromptReason)
    }

    @Test
    fun `0度照常保存但触发绑定提示`() {
        val vm = AppViewModel(app)
        vm.applyEcardSync(info(balance = 0.0), emptyList())

        val p = vm.state.power!!
        assertTrue("0 是已知余额", p.balanceKnown)
        assertEquals(0.0, p.balance, 0.001)
        assertEquals(1, vm.state.powerBindPromptSeq)
        assertEquals(PowerBindReason.ZERO, vm.state.powerBindPromptReason)

        val cached = Net.json.decodeFromString(PowerInfo.serializer(), store().cachedPower ?: "")
        assertEquals(0.0, cached.balance, 0.001)
        assertTrue(cached.balanceKnown)
    }

    @Test
    fun `正常正数不触发绑定提示`() {
        val vm = AppViewModel(app)
        vm.applyEcardSync(info(balance = 12.3), emptyList())
        assertEquals(0, vm.state.powerBindPromptSeq)
    }

    @Test
    fun `同步通道失败时由调用方显式打提示信号`() {
        val vm = AppViewModel(app)
        vm.promptPowerBind(PowerBindReason.UNKNOWN)
        assertEquals(1, vm.state.powerBindPromptSeq)
        assertEquals(PowerBindReason.UNKNOWN, vm.state.powerBindPromptReason)
    }
}
