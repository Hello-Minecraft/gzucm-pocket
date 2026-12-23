package com.gzucm.pocket

import com.gzucm.pocket.core.Net
import com.gzucm.pocket.core.PowerInfo
import com.gzucm.pocket.data.Ecard
import com.gzucm.pocket.ui.power.PowerBindPrompt
import com.gzucm.pocket.ui.power.PowerBindReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 2026-12-23 电费三项修复里的「负数 / 未知 / 0 度」数据层判定。
 *
 * 背景：
 *   · 欠费时余额是负数（-2.50 度），以前被 `-1` 未知哨兵和 `<= 0` 假 0 过滤
 *     误伤，界面显示不出来。
 *   · 现在用 `PowerInfo.balanceKnown` 显式区分「读到了（含 0 / 负数）」和「未知」，
 *     未知 / 有效一律不看符号。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PowerNegativeFixTest {

    // ── parseBalance ─────────────────────────────────────────────

    @Test
    fun `parseBalance 保留负号并标记余额已知`() {
        val withUnit = """
            {"ret":true,"obj":{"roomNum":"5770","formatPowerBalanceStr":"-2.50度","du":"度"}}
        """.trimIndent()
        val a = Ecard.parseBalance(withUnit, "")
        assertNotNull(a)
        assertEquals(-2.5, a!!.balance, 0.001)
        assertTrue("负数也是有效余额", a.balanceKnown)

        val plain = """
            {"ret":true,"obj":{"roomNum":"5770","powerBalance":"-2.50"}}
        """.trimIndent()
        val b = Ecard.parseBalance(plain, "")
        assertNotNull(b)
        assertEquals(-2.5, b!!.balance, 0.001)
        assertTrue(b.balanceKnown)
    }

    @Test
    fun `parseBalance 容忍 Unicode 负号与全角数字`() {
        val unicode = """
            {"ret":true,"obj":{"roomNum":"5770","formatPowerBalanceStr":"剩余电量：−2.50度"}}
        """.trimIndent()
        val a = Ecard.parseBalance(unicode, "")
        assertNotNull(a)
        assertEquals(-2.5, a!!.balance, 0.001)
        assertTrue(a.balanceKnown)

        val fullWidth = """
            {"ret":true,"obj":{"roomNum":"5770","powerBalance":"－２．５０"}}
        """.trimIndent()
        val b = Ecard.parseBalance(fullWidth, "")
        assertNotNull(b)
        assertEquals(-2.5, b!!.balance, 0.001)
        assertTrue(b.balanceKnown)
    }

    @Test
    fun `parseBalance 真 0 度是已知余额`() {
        val zero = """{"ret":true,"obj":{"formatPowerBalanceStr":"0.00","roomNum":"5770"}}"""
        val info = Ecard.parseBalance(zero, "")
        assertNotNull(info)
        assertEquals(0.0, info!!.balance, 0.001)
        assertTrue("真 0 不是未知", info.balanceKnown)
    }

    // ── parseBalanceFromHtml ─────────────────────────────────────

    private fun htmlWithTips(tips: String) = """
        <div id="powerTips">$tips</div>
        <input type="text" name="roomNum" value="5770">
        <input type="text" name="schoolAreaNo" value="2">
        <input type="text" name="buildingNo" value="5754">
        <script>var token = 'abc123';</script>
    """.trimIndent()

    @Test
    fun `parseBalanceFromHtml 负数与 Unicode 负号`() {
        for (tips in listOf(
            "剩余电量：-2.50度",
            "剩余电量：−2.50度",
            "剩余电量：－2.50度",
            "剩余电量：&minus;2.50度",
            "剩余电量：&#8722;2.50度",
        )) {
            val info = Ecard.parseBalanceFromHtml(htmlWithTips(tips))
            assertNotNull("应该解析出 PowerInfo: $tips", info)
            assertEquals("负号不能丢: $tips", -2.5, info!!.balance, 0.001)
            assertTrue("负数也是已知余额: $tips", info.balanceKnown)
        }
    }

    @Test
    fun `parseBalanceFromHtml 取不到数字标记为未知而不是 0`() {
        val info = Ecard.parseBalanceFromHtml(htmlWithTips("剩余电量：--度"))
        assertNotNull("房间/token 还在，应该返回房间信息", info)
        assertFalse("页面没数字不能伪装成真实的 0 度", info!!.balanceKnown)
        assertEquals(0.0, info.balance, 0.001)

        // 页面里完全没有 powerTips 文本，同理
        val blank = Ecard.parseBalanceFromHtml(htmlWithTips(""))
        assertNotNull(blank)
        assertFalse(blank!!.balanceKnown)
    }

    @Test
    fun `parseBalanceFromHtml 0 度是已知余额`() {
        val info = Ecard.parseBalanceFromHtml(htmlWithTips("剩余电量：0.00度"))
        assertNotNull(info)
        assertEquals(0.0, info!!.balance, 0.001)
        assertTrue(info.balanceKnown)
    }

    // ── parseRoomOnly ────────────────────────────────────────────

    @Test
    fun `parseRoomOnly 的未知用 balanceKnown=false 标记`() {
        val roomOnly = """
            {"ret":true,"obj":{"roomNum":"211","schoolAreaNo":"2","buildingNo":"5754",
             "roomLabel":"三元里6栋   211","token":"abc123"}}
        """.trimIndent()
        val info = Ecard.parseRoomOnly(roomOnly, "")
        assertNotNull(info)
        assertFalse("只拿到房间时余额必须是未知", info!!.balanceKnown)
    }

    // ── 明细里的负数 ──────────────────────────────────────────────

    @Test
    fun `parseDailyJson 明细剩余电量支持负数`() {
        val json = """
            {"ret":true,"obj":{"dailyDetailsInfos":[
              {"dateTime":"2026-12-20","dailyUsed":"2.88","leftUsed":"-2.50","totalUsed":"30.00"},
              {"dateTime":"2026-12-21","dailyUsed":"1.00","leftUsed":"−3.50","totalUsed":"31.00"}
            ]}}
        """.trimIndent()
        val list = Ecard.parseDailyJson(json)
        assertEquals(2, list.size)
        assertEquals(-2.50, list[0].remain, 0.001)
        assertEquals(-3.50, list[1].remain, 0.001)
    }

    @Test
    fun `parseDaily HTML 明细剩余电量支持 Unicode 负号`() {
        val html = """
            <li class="mui-table-view-cell">
            <div class="accountName">日用电量(度)</div><div class="text-right">1.00</div>
            <div class="accountName">剩余电量(度)</div><div class="text-right">−2.50</div>
            <div class="accountName">总用电量(度)</div><div class="text-right">30.00</div>
            <div class="accountTime">2026-12-20 </div></li>
        """.trimIndent()
        val list = Ecard.parseDaily(html)
        assertEquals(1, list.size)
        assertEquals(-2.50, list[0].remain, 0.001)
    }

    // ── 缓存 JSON 兼容 ────────────────────────────────────────────

    @Test
    fun `旧缓存 JSON 没有 balanceKnown 字段时默认按已知处理`() {
        val legacy = """
            {"balance":11.78,"unit":"度","roomLabel":"三元里6栋 213",
             "token":"t","schoolAreaNo":"2","buildingNo":"5754","roomNum":"5770"}
        """.trimIndent()
        val info = Net.json.decodeFromString(PowerInfo.serializer(), legacy)
        assertEquals(11.78, info.balance, 0.001)
        assertTrue("旧缓存按余额已知兼容", info.balanceKnown)
    }

    @Test
    fun `负数余额和未知标记都能往返序列化`() {
        val debt = PowerInfo(-2.5, "度", "三元里6栋 213", "t", "2", "5754", "5770")
        val back = Net.json.decodeFromString(
            PowerInfo.serializer(),
            Net.json.encodeToString(PowerInfo.serializer(), debt),
        )
        assertEquals(-2.5, back.balance, 0.001)
        assertTrue(back.balanceKnown)

        val unknown = debt.copy(balance = 0.0, balanceKnown = false)
        val back2 = Net.json.decodeFromString(
            PowerInfo.serializer(),
            Net.json.encodeToString(PowerInfo.serializer(), unknown),
        )
        assertFalse(back2.balanceKnown)
        assertEquals(0.0, back2.balance, 0.001)
    }

    // ── 绑定提示触发判定 ─────────────────────────────────────────

    @Test
    fun `绑定提示只在失败_未知_0度时触发`() {
        assertEquals(PowerBindReason.UNKNOWN, PowerBindPrompt.reasonFor(null))

        val base = PowerInfo(1.0, "度", "三元里6栋 213", "t", "2", "5754", "5770")
        assertEquals(
            PowerBindReason.UNKNOWN,
            PowerBindPrompt.reasonFor(base.copy(balanceKnown = false)),
        )
        assertEquals(
            PowerBindReason.ZERO,
            PowerBindPrompt.reasonFor(base.copy(balance = 0.0)),
        )
        assertNull("正常正数不提示", PowerBindPrompt.reasonFor(base))
        assertNull(
            "欠费负数不是异常，正常保存和显示，不弹绑定提示",
            PowerBindPrompt.reasonFor(base.copy(balance = -2.5)),
        )
    }
}
