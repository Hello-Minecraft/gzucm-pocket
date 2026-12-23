package com.gzucm.pocket.core

import java.time.LocalDate

/** 未来 7 天内都没课时的统一空态文案（今日页与桌面 4x4 小部件共用） */
const val NoCoursesInWindowText = "七天内没课"

/**
 * 今日页 / 桌面「今日课程」小部件该展示哪一天的课。
 *
 * 2026-12-23 致辉定稿的新规则：
 *   1. 今天还有没上完的课（正在上或未开始）→ [Today]，显示今天的全部课程
 *      （今天已经上完的课仍然保留，交给时间轴画成灰色）。
 *   2. 今天没课、或今天的课已全部上完 → 往后找 `today+1 .. today+windowDays`
 *      （默认含第 7 天，共 7 个自然日）里**第一个有课的日子** → [NextDay]。
 *   3. 这 7 天里都没课 → [NoneInWindow]（提示「七天内没课」）。
 *   4. 根本没有可用课表（[resolve] 入参 sessions 为空 / semester 为空）→ [NoTimetable]，
 *      由调用方走「未同步」占位，不能误报「七天内没课」。
 *
 * 之前的行为是「今天上完就看明天，明天没课就显示今天没有课」——
 * 周六上完课只会去看周日，看不到周一的课；这个模型就是来修它的。
 *
 * 纯函数：时间由调用方传入，方便单测覆盖周末、跨周、学期边界等场景。
 */
sealed interface TodayCourses {

    /** 今天还有未结束的课：展示今天（[sessions] 为今天全部课程，按节次排好） */
    data class Today(val day: LocalDate, val sessions: List<CourseSession>) : TodayCourses

    /** 今天没课 / 已全部上完：展示未来窗口里第一个有课日 */
    data class NextDay(val day: LocalDate, val sessions: List<CourseSession>) : TodayCourses

    /** 未来窗口内（today+1 .. today+windowDays）一天课都没有 */
    data object NoneInWindow : TodayCourses

    /** 没有可用课表（sessions 为空或 semester 为空）—— 不是「没课」，是「还没同步」 */
    data object NoTimetable : TodayCourses

    companion object {

        /**
         * 某一天在课表里的全部课程，按 [CourseSession.startUnit] 升序。
         *
         * 周次用 [Semester.weekOf] 现算，并且卡死 `1..totalWeeks`：
         * 学期开始前 `weekOf` 返回 0、学期结束后会超过 totalWeeks，
         * 这两种情况都算没课（哪怕脏数据里真有 week=21 的课）。
         * 与今日页原来 `tomorrowSessions` 的写法同口径。
         */
        fun sessionsOn(
            sessions: List<CourseSession>,
            semester: Semester,
            date: LocalDate,
        ): List<CourseSession> {
            val week = semester.weekOf(date)
            if (week < 1 || week > semester.totalWeeks) return emptyList()
            val weekday = date.dayOfWeek.value
            return sessions
                .filter { it.week == week && it.weekday == weekday }
                .sortedBy { it.startUnit }
        }

        /**
         * 按新规则解析「现在该展示哪一天的课」。
         *
         * @param sessions 整学期课表（已按周展开）
         * @param semester 学期；null = 还不知道周次，按 [NoTimetable] 处理
         * @param today 今天
         * @param nowMinute 当天第几分钟（`hour * 60 + minute`）
         * @param windowDays 往后找几天，默认 7（today+1 .. today+7，共 7 个自然日）
         *
         * 「今天的课全部上完」= 今天至少有一节课，且**所有课都已结束**：
         * `endMinutesOf(session) <= nowMinute`（即 [phaseOf] 里全是 PAST；
         * 正在上 = `now < end`，不算上完）。
         */
        fun resolve(
            sessions: List<CourseSession>,
            semester: Semester?,
            today: LocalDate,
            nowMinute: Int,
            windowDays: Int = 7,
        ): TodayCourses {
            if (sessions.isEmpty() || semester == null) return NoTimetable

            val todaySessions = sessionsOn(sessions, semester, today)
            if (todaySessions.isNotEmpty()) {
                val stillGoing = todaySessions.any { endMinutesOf(it) > nowMinute }
                if (stillGoing) return Today(today, todaySessions)
                // 今天的课已经全部上完（或今天本来就没课）→ 往下找
            }

            for (offset in 1..windowDays) {
                val day = today.plusDays(offset.toLong())
                val list = sessionsOn(sessions, semester, day)
                if (list.isNotEmpty()) return NextDay(day, list)
            }
            return NoneInWindow
        }
    }
}
