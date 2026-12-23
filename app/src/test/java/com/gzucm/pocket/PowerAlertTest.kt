package com.gzucm.pocket

import com.gzucm.pocket.core.PowerAlert
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 电费不足提醒的判定逻辑。
 *
 * 关键取舍：巡检**不联网**，只读上次同步算好的可用天数。
 * 所以这里重点测「什么时候不该提醒」—— 误报比漏报更烦人。
 */
class PowerAlertTest {

    private val now = 1_760_000_000_000L
    private val fresh = now - 3_600_000L      // 1 小时前
    private val stale = now - 72 * 3_600_000L // 3 天前（超过 48h 阈值）
    private val today = "2026-10-28"

    @Test
    fun `不足3天且数据新鲜要提醒`() {
        assertTrue(PowerAlert.shouldNotify(1.5f, fresh, null, today, now))
        assertTrue(PowerAlert.shouldNotify(2.9f, fresh, null, today, now))
    }

    @Test
    fun `够3天不提醒`() {
        assertFalse(PowerAlert.shouldNotify(3f, fresh, null, today, now))
        assertFalse(PowerAlert.shouldNotify(10f, fresh, null, today, now))
    }

    @Test
    fun `今天已经提醒过就不再提醒`() {
        assertFalse(PowerAlert.shouldNotify(1f, fresh, today, today, now))
    }

    @Test
    fun `昨天提醒过今天可以再提醒`() {
        assertTrue(PowerAlert.shouldNotify(1f, fresh, "2026-10-27", today, now))
    }

    @Test
    fun `数据太旧不提醒`() {
        // 超过 48 小时的旧数据，宁可不说也别误报
        assertFalse(PowerAlert.shouldNotify(1f, stale, null, today, now))
    }

    @Test
    fun `没有数据不提醒`() {
        assertFalse(PowerAlert.shouldNotify(-1f, fresh, null, today, now))
        assertFalse(PowerAlert.shouldNotify(0f, fresh, null, today, now))
        assertFalse(PowerAlert.shouldNotify(1f, 0L, null, today, now))
    }

    @Test
    fun `阈值可调`() {
        assertFalse(PowerAlert.shouldNotify(4f, fresh, null, today, now, threshold = 3f))
        assertTrue(PowerAlert.shouldNotify(4f, fresh, null, today, now, threshold = 7f))
    }

    // ── 进电费页是否自动弹窗同步 ─────────────────────────────────

    private val hour = 60 * 60_000L

    @Test
    fun `从没同步过要自动弹`() {
        assertTrue(PowerAlert.needsAutoSync(0L, 0L, now))
    }

    @Test
    fun `十分钟前刚同步过不弹`() {
        assertFalse(PowerAlert.needsAutoSync(now - 10 * 60_000L, 0L, now))
    }

    @Test
    fun `超过两小时要弹`() {
        assertTrue(PowerAlert.needsAutoSync(now - 3 * hour, 0L, now))
    }

    @Test
    fun `刚好两小时要弹`() {
        assertTrue(PowerAlert.needsAutoSync(now - 2 * hour, 0L, now))
    }

    @Test
    fun `刚失败过先别弹 免得反复打断`() {
        // 5 分钟前试过、上次成功是 3 小时前 → 冷却期内不弹
        val attempted = now - 5 * 60_000L
        assertFalse(PowerAlert.needsAutoSync(now - 3 * hour, attempted, now))
    }

    @Test
    fun `冷却过后可以再弹`() {
        val attempted = now - 30 * 60_000L
        assertTrue(PowerAlert.needsAutoSync(now - 3 * hour, attempted, now))
    }

    @Test
    fun `失败但已成功同步过就不受失败冷却影响`() {
        // 上次尝试早于上次成功（说明之后成功过），照常按 staleness 判断
        val checked = now - 3 * hour
        val attempted = checked - 60_000L
        assertTrue(PowerAlert.needsAutoSync(checked, attempted, now))
    }

    // ── 进电费页是否自动弹窗：今日成功过就不同步（2026-12-23 口径） ──────

    private val zone = java.time.ZoneId.of("Asia/Shanghai")

    /** 按东八区本地时间造时间戳，免得测试跟着运行机器的时区飘 */
    private fun ts(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0): Long =
        java.time.LocalDateTime.of(y, mo, d, h, mi, s).atZone(zone).toInstant().toEpochMilli()

    private val todayNoon = ts(2026, 12, 23, 12, 0)

    @Test
    fun `今天成功同步过就不自动弹`() {
        val checked = ts(2026, 12, 23, 9, 30)
        assertFalse(PowerAlert.shouldAutoSyncOnEnter(checked, 0L, todayNoon, zone))
    }

    @Test
    fun `今天零点刚成功过 晚上进电费页也不弹`() {
        assertFalse(
            PowerAlert.shouldAutoSyncOnEnter(
                ts(2026, 12, 23, 0, 0, 0),
                0L,
                ts(2026, 12, 23, 23, 59, 59),
                zone,
            )
        )
    }

    @Test
    fun `昨天成功过 今天要自动弹`() {
        val checked = ts(2026, 12, 22, 21, 0)
        assertTrue(PowerAlert.shouldAutoSyncOnEnter(checked, 0L, todayNoon, zone))
    }

    @Test
    fun `从未成功同步过要自动弹`() {
        assertTrue(PowerAlert.shouldAutoSyncOnEnter(0L, 0L, todayNoon, zone))
    }

    @Test
    fun `跨午夜边界 昨天2359成功 今天0000要弹`() {
        // 只差一分钟，但已经是新的一天
        val checked = ts(2026, 12, 22, 23, 59, 0)
        val now = ts(2026, 12, 23, 0, 0, 0)
        assertTrue(PowerAlert.shouldAutoSyncOnEnter(checked, 0L, now, zone))
    }

    @Test
    fun `跨午夜边界 今天0000成功 今天2359不弹`() {
        val checked = ts(2026, 12, 23, 0, 0, 0)
        val now = ts(2026, 12, 23, 23, 59, 0)
        assertFalse(PowerAlert.shouldAutoSyncOnEnter(checked, 0L, now, zone))
    }

    @Test
    fun `今天成功过 之后又失败过一次 仍然不弹`() {
        // 今日已成功优先于失败冷却
        val checked = ts(2026, 12, 23, 8, 0)
        val attempted = ts(2026, 12, 23, 11, 58)
        assertFalse(PowerAlert.shouldAutoSyncOnEnter(checked, attempted, todayNoon, zone))
    }

    @Test
    fun `从未成功过 刚失败5分钟 冷却期内不弹`() {
        val attempted = todayNoon - 5 * 60_000L
        assertFalse(PowerAlert.shouldAutoSyncOnEnter(0L, attempted, todayNoon, zone))
    }

    @Test
    fun `昨天成功过 刚失败5分钟 冷却期内也不弹`() {
        val checked = ts(2026, 12, 22, 20, 0)
        val attempted = todayNoon - 5 * 60_000L
        assertFalse(PowerAlert.shouldAutoSyncOnEnter(checked, attempted, todayNoon, zone))
    }

    @Test
    fun `失败满10分钟冷却结束 可以再弹`() {
        val attempted = todayNoon - 10 * 60_000L
        assertTrue(PowerAlert.shouldAutoSyncOnEnter(0L, attempted, todayNoon, zone))
    }

    @Test
    fun `跨午夜失败冷却仍生效 昨天2355失败 今天0003不弹`() {
        val attempted = ts(2026, 12, 22, 23, 55, 0)
        val now = ts(2026, 12, 23, 0, 3, 0)
        assertFalse(PowerAlert.shouldAutoSyncOnEnter(0L, attempted, now, zone))
    }

    @Test
    fun `跨午夜失败冷却过后 今天0006可以弹`() {
        val attempted = ts(2026, 12, 22, 23, 55, 0)
        val now = ts(2026, 12, 23, 0, 6, 0)
        assertTrue(PowerAlert.shouldAutoSyncOnEnter(0L, attempted, now, zone))
    }

    @Test
    fun `同一天判定 按本地时区的自然日`() {
        assertTrue(PowerAlert.isSameLocalDay(ts(2026, 12, 23, 0, 0), ts(2026, 12, 23, 23, 59), zone))
        assertFalse(PowerAlert.isSameLocalDay(ts(2026, 12, 22, 23, 59), ts(2026, 12, 23, 0, 0), zone))
        // 东八区 23:30 与 00:30 是同一天；同一对时间戳在 UTC 下分别是 15:30 和前一天 16:30，不同天
        val a = ts(2026, 12, 23, 23, 30)
        val b = ts(2026, 12, 23, 0, 30)
        assertTrue(PowerAlert.isSameLocalDay(a, b, zone))
        assertFalse(PowerAlert.isSameLocalDay(a, b, java.time.ZoneOffset.UTC))
        // 没记录过（0）不算同一天
        assertFalse(PowerAlert.isSameLocalDay(0L, todayNoon, zone))
        assertFalse(PowerAlert.isSameLocalDay(todayNoon, 0L, zone))
    }
}
