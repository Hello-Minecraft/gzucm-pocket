package com.gzucm.pocket

import com.gzucm.pocket.core.CourseSession
import com.gzucm.pocket.core.NoCoursesInWindowText
import com.gzucm.pocket.core.Semester
import com.gzucm.pocket.core.TodayCourses
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 今日课程解析规则（2026-12-23 致辉定稿）。
 *
 * 基准：2026-09-07 是周一，作为第 1 周周一；2026-09-12 是周六、09-13 是周日。
 * 所有时间都显式传入，不依赖测试运行时的系统时钟。
 */
class TodayCoursesTest {

    private val firstMonday: LocalDate = LocalDate.of(2026, 9, 7)
    private val semester = Semester.of("2026-2027-1", "测试学期", firstMonday, totalWeeks = 20)

    private fun s(
        name: String,
        week: Int,
        weekday: Int,
        startUnit: Int = 1,
        endUnit: Int = 2,
        startTime: String = "08:30",
        endTime: String = "10:00",
    ) = CourseSession(
        name = name,
        code = "",
        teachers = "",
        week = week,
        weekday = weekday,
        startUnit = startUnit,
        endUnit = endUnit,
        startTime = startTime,
        endTime = endTime,
        room = "综教楼101",
        category = "",
    )

    private fun resolve(
        sessions: List<CourseSession>,
        today: LocalDate,
        nowMinute: Int,
        sem: Semester? = semester,
        windowDays: Int = 7,
    ): TodayCourses = TodayCourses.resolve(sessions, sem, today, nowMinute, windowDays)

    private val d = firstMonday // 第 1 周周一

    // ── 1. 今天还有课没上完 → Today ──────────────────────────────────

    @Test
    fun `今天有课且还没开始或没上完时展示今天`() {
        val sessions = listOf(
            s("中药学", week = 1, weekday = 1, startUnit = 1, endUnit = 2, startTime = "08:30", endTime = "10:00"),
            s("中医诊断学", week = 1, weekday = 1, startUnit = 3, endUnit = 4, startTime = "10:20", endTime = "11:50"),
        )
        // 早上 7 点：两节都没上
        val morning = resolve(sessions, d, nowMinute = 7 * 60)
        assertTrue(morning is TodayCourses.Today)
        assertEquals(d, (morning as TodayCourses.Today).day)
        assertEquals(listOf("中药学", "中医诊断学"), morning.sessions.map { it.name })

        // 10:40：第二节正在上，仍算今天（今天已上完的第一节也保留）
        val ongoing = resolve(sessions, d, nowMinute = 10 * 60 + 40)
        assertTrue(ongoing is TodayCourses.Today)
        assertEquals(listOf("中药学", "中医诊断学"), (ongoing as TodayCourses.Today).sessions.map { it.name })
    }

    @Test
    fun `正在上的课即使前一节已上完也仍算 Today`() {
        val sessions = listOf(
            s("中药学", week = 1, weekday = 1, startTime = "08:30", endTime = "10:00"),
            s("中医诊断学", week = 1, weekday = 1, startUnit = 3, endUnit = 4, startTime = "10:20", endTime = "11:50"),
        )
        // 10:20 恰好是上课第一分钟（含开始不含结束）→ ONGOING → Today
        assertTrue(resolve(sessions, d, nowMinute = 10 * 60 + 20) is TodayCourses.Today)
    }

    @Test
    fun `上课中那一分钟到下课那一分钟边界`() {
        val sessions = listOf(
            s("中医诊断学", week = 1, weekday = 1, startUnit = 3, endUnit = 4, startTime = "10:20", endTime = "11:50"),
            // 明天也有一节，用来验证「已上完」会切走
            s("明天课", week = 1, weekday = 2, startUnit = 1, endUnit = 2, startTime = "08:30", endTime = "10:00"),
        )
        // 11:49 仍在课上 → Today
        assertTrue(resolve(sessions, d, nowMinute = 11 * 60 + 49) is TodayCourses.Today)
        // 11:50 下课那一刻起 = 已全部上完（含开始不含结束）→ 切到明天
        val after = resolve(sessions, d, nowMinute = 11 * 60 + 50)
        assertTrue(after is TodayCourses.NextDay)
        assertEquals(d.plusDays(1), (after as TodayCourses.NextDay).day)
    }

    // ── 2. 今天课全上完 → 未来第一个有课日 ────────────────────────────

    @Test
    fun `今天课刚全部上完切到明天`() {
        val sessions = listOf(
            s("中药学", week = 1, weekday = 1, startTime = "08:30", endTime = "10:00"),
            s("中医诊断学", week = 1, weekday = 1, startUnit = 3, endUnit = 4, startTime = "10:20", endTime = "11:50"),
            s("明天的课", week = 1, weekday = 2, startTime = "08:30", endTime = "10:00"),
        )
        val r = resolve(sessions, d, nowMinute = 21 * 60)
        assertTrue(r is TodayCourses.NextDay)
        assertEquals(d.plusDays(1), (r as TodayCourses.NextDay).day)
        assertEquals(listOf("明天的课"), r.sessions.map { it.name })
    }

    @Test
    fun `今天上完且明天没课后天有课时跳过后天`() {
        val sessions = listOf(
            s("今天的课", week = 1, weekday = 1, startTime = "08:30", endTime = "10:00"),
            s("后天的课", week = 1, weekday = 3, startUnit = 5, endUnit = 6, startTime = "13:10", endTime = "14:40"),
        )
        val r = resolve(sessions, d, nowMinute = 21 * 60)
        assertTrue(r is TodayCourses.NextDay)
        assertEquals(d.plusDays(2), (r as TodayCourses.NextDay).day)
        assertEquals(listOf("后天的课"), r.sessions.map { it.name })
    }

    @Test
    fun `今天本来就没课时直接去找下一个有课日`() {
        val sessions = listOf(
            s("明天的课", week = 1, weekday = 2, startTime = "08:30", endTime = "10:00"),
        )
        val r = resolve(sessions, d, nowMinute = 7 * 60)
        assertTrue(r is TodayCourses.NextDay)
        assertEquals(d.plusDays(1), (r as TodayCourses.NextDay).day)
    }

    // ── 3. 周末 → 周一 ─────────────────────────────────────────────

    @Test
    fun `周六没课时看下周一而不是周日`() {
        val saturday = d.plusDays(5) // 2026-09-12 周六
        val sessions = listOf(
            // 周日有课：新规则下「未来 7 天内第一天有课」是周日，这是符合口径的
            s("周日课", week = 1, weekday = 7, startTime = "08:30", endTime = "10:00"),
            // 下周一（第 2 周）有课
            s("下周一课", week = 2, weekday = 1, startTime = "08:30", endTime = "10:00"),
        )
        // 周六 10:00：窗口里第一天有课是周日
        val sunday = resolve(sessions, saturday, nowMinute = 10 * 60)
        assertEquals(saturday.plusDays(1), (sunday as TodayCourses.NextDay).day)

        // 没有周日课时 → 直接跳到下周一（跳过周日）
        val withoutSunday = sessions.filter { it.name != "周日课" }
        val monday = resolve(withoutSunday, saturday, nowMinute = 10 * 60)
        assertTrue(monday is TodayCourses.NextDay)
        assertEquals(saturday.plusDays(2), (monday as TodayCourses.NextDay).day)
        assertEquals(listOf("下周一课"), monday.sessions.map { it.name })
    }

    @Test
    fun `周六上完课后看不到周日时展示下周一`() {
        val saturday = d.plusDays(5) // 第 1 周周六
        val sessions = listOf(
            s("周六课", week = 1, weekday = 6, startTime = "08:30", endTime = "10:00"),
            s("下周一课", week = 2, weekday = 1, startTime = "08:30", endTime = "10:00"),
        )
        // 周六 09:00：周六课还在上 → Today
        assertTrue(resolve(sessions, saturday, nowMinute = 9 * 60) is TodayCourses.Today)
        // 周六 10:00 上完 → 下周一（下周一 = 周六 + 2 天）
        val r = resolve(sessions, saturday, nowMinute = 10 * 60)
        assertTrue(r is TodayCourses.NextDay)
        assertEquals(saturday.plusDays(2), (r as TodayCourses.NextDay).day)
        assertEquals(1, r.day.dayOfWeek.value) // 周一（dayOfWeek.value：周一 = 1）
    }

    @Test
    fun `周日上完课后切到周一`() {
        val sunday = d.plusDays(6) // 2026-09-13 第 1 周周日
        val sessions = listOf(
            s("周日课", week = 1, weekday = 7, startTime = "08:30", endTime = "10:00"),
            s("周一课", week = 2, weekday = 1, startTime = "08:30", endTime = "10:00"),
        )
        val r = resolve(sessions, sunday, nowMinute = 12 * 60)
        assertTrue(r is TodayCourses.NextDay)
        assertEquals(sunday.plusDays(1), (r as TodayCourses.NextDay).day)
        assertEquals(listOf("周一课"), r.sessions.map { it.name })
    }

    // ── 4. 7 天窗口边界 ────────────────────────────────────────────

    @Test
    fun `第7天有课算命中第8天有课不算`() {
        val today = d // 周一
        val todayDone = s("今天的课", week = 1, weekday = 1, startTime = "08:30", endTime = "10:00")
        // 第 7 天 = 下周一（第 2 周周一）
        val onSeventh = s("第7天的课", week = 2, weekday = 1, startTime = "08:30", endTime = "10:00")
        val hit = resolve(listOf(todayDone, onSeventh), today, nowMinute = 21 * 60)
        assertTrue(hit is TodayCourses.NextDay)
        assertEquals(today.plusDays(7), (hit as TodayCourses.NextDay).day)
        assertEquals(listOf("第7天的课"), hit.sessions.map { it.name })

        // 第 8 天 = 下周二（第 2 周周二）：不在窗口内
        val onEighth = s("第8天的课", week = 2, weekday = 2, startTime = "08:30", endTime = "10:00")
        val miss = resolve(listOf(todayDone, onEighth), today, nowMinute = 21 * 60)
        assertEquals(TodayCourses.NoneInWindow, miss)
    }

    @Test
    fun `窗口从今天加一开始不含今天`() {
        // 今天没课、明天有课 → 命中明天；今天没有课不会被当成「今天有课」
        val sessions = listOf(s("明天课", week = 1, weekday = 2, startTime = "08:30", endTime = "10:00"))
        val r = resolve(sessions, d, nowMinute = 10 * 60)
        assertEquals(d.plusDays(1), (r as TodayCourses.NextDay).day)
    }

    @Test
    fun `windowDays参数可控`() {
        val sessions = listOf(s("第3天的课", week = 1, weekday = 4, startTime = "08:30", endTime = "10:00"))
        // d 是周一，weekday=4 是周四 = +3 天
        assertEquals(TodayCourses.NoneInWindow, resolve(sessions, d, nowMinute = 10 * 0, windowDays = 2))
        assertTrue(resolve(sessions, d, nowMinute = 10 * 0, windowDays = 3) is TodayCourses.NextDay)
    }

    // ── 5. 学期周次边界 ────────────────────────────────────────────

    @Test
    fun `超出totalWeeks的周不算有课`() {
        val oneWeek = Semester.of("2026-2027-1", "只有一周", firstMonday, totalWeeks = 1)
        val sunday = d.plusDays(6) // 第 1 周最后一天
        val sessions = listOf(
            // 脏数据：第 2 周已经超出 totalWeeks，不能算
            s("越界课", week = 2, weekday = 1, startTime = "08:30", endTime = "10:00"),
        )
        val r = resolve(sessions, sunday, nowMinute = 10 * 60, sem = oneWeek)
        assertEquals(TodayCourses.NoneInWindow, r)
    }

    @Test
    fun `学期开始前weekOf为0的那几天不算有课但开学第一天能命中`() {
        // 开学前一周的周日：today+1 就是第 1 周周一，应该命中
        val dayBefore = firstMonday.minusDays(1)
        val sessions = listOf(
            s("开学第一课", week = 1, weekday = 1, startTime = "08:30", endTime = "10:00"),
        )
        val r = resolve(sessions, dayBefore, nowMinute = 10 * 60)
        assertTrue(r is TodayCourses.NextDay)
        assertEquals(firstMonday, (r as TodayCourses.NextDay).day)

        // 再往前推一周：today+1..today+7 全都是开学前（weekOf=0）
        val earlier = firstMonday.minusDays(8)
        assertEquals(TodayCourses.NoneInWindow, resolve(sessions, earlier, nowMinute = 10 * 60))
    }

    // ── 6. 空课表 / 空学期 ───────────────────────────────────────────

    @Test
    fun `sessions为空返回NoTimetable而不是七天内没课`() {
        assertEquals(TodayCourses.NoTimetable, resolve(emptyList(), d, nowMinute = 10 * 60))
        // 即使有一堆日期也不该误报
        assertEquals(
            TodayCourses.NoTimetable,
            resolve(emptyList(), firstMonday.plusDays(30), nowMinute = 10 * 60),
        )
        assertFalse(TodayCourses.NoneInWindow == TodayCourses.NoTimetable)
    }

    @Test
    fun `semester为空返回NoTimetable`() {
        val sessions = listOf(s("课", week = 1, weekday = 1, startTime = "08:30", endTime = "10:00"))
        assertEquals(TodayCourses.NoTimetable, resolve(sessions, d, nowMinute = 10 * 60, sem = null))
    }

    // ── 7. 同一天多门课排序 ───────────────────────────────────────────

    @Test
    fun `窗口内某天有多门课时按startUnit排序`() {
        val sessions = listOf(
            s("下午课", week = 1, weekday = 3, startUnit = 7, endUnit = 8, startTime = "14:50", endTime = "16:20"),
            s("上午课", week = 1, weekday = 3, startUnit = 1, endUnit = 2, startTime = "08:30", endTime = "10:00"),
            s("中午课", week = 1, weekday = 3, startUnit = 5, endUnit = 6, startTime = "13:10", endTime = "14:40"),
        )
        val r = resolve(sessions, d, nowMinute = 7 * 60)
        assertTrue(r is TodayCourses.NextDay)
        r as TodayCourses.NextDay
        assertEquals(d.plusDays(2), r.day)
        assertEquals(listOf("上午课", "中午课", "下午课"), r.sessions.map { it.name })
    }

    @Test
    fun `今天多门课也按startUnit排序`() {
        val sessions = listOf(
            s("晚上的课", week = 1, weekday = 1, startUnit = 11, endUnit = 12, startTime = "18:10", endTime = "19:40"),
            s("早八", week = 1, weekday = 1, startUnit = 1, endUnit = 2, startTime = "08:30", endTime = "10:00"),
            s("上午课", week = 1, weekday = 1, startUnit = 3, endUnit = 4, startTime = "10:20", endTime = "11:50"),
        )
        val r = resolve(sessions, d, nowMinute = 7 * 60) as TodayCourses.Today
        assertEquals(listOf("早八", "上午课", "晚上的课"), r.sessions.map { it.name })
    }

    @Test
    fun `七天内都没课返回NoneInWindow且文案是七天内没课`() {
        val sessions = listOf(s("只在本周周一", week = 1, weekday = 1, startTime = "08:30", endTime = "10:00"))
        val r = resolve(sessions, d, nowMinute = 21 * 60)
        assertEquals(TodayCourses.NoneInWindow, r)
        assertEquals("七天内没课", NoCoursesInWindowText)
    }
}
