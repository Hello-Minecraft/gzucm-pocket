package com.gzucm.pocket.core

import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 国家「中医药经典能力等级考试」某一期的成绩查询窗口。
 *
 * ## 为什么单独一个文件、数据做成列表
 *
 * 这是**国家考试**，和教务系统没有关系：成绩不在教务里，App 也不去爬它
 * （用户 2026-12-23 明确要求：「仅提供查询功能，因超出教务系统范围，故不获取数据」）。
 * App 能做的只有两件事：窗口期内提醒、把用户送到官方查询页。
 *
 * 这类考试一年两期（上 / 下半年），每期的查询窗口只有十来天。所以把
 * 「哪一期、几点开、几点关、去哪查」全部收在这个文件里 —— 以后换期
 * 只需要往 [sessions] 里加一条，界面和提醒逻辑一个字都不用动。
 *
 * ## 时间一律按北京时间算
 *
 * 官方通知写的是「12月22日16:00 起、1月4日10:00 关闭」。用户手机可能
 * 在别的时区（留学生、出差），直接用 `System.currentTimeMillis()` 比大小
 * 的话，必须先把窗口时间落到同一个时区 —— 这里固定用 `Asia/Shanghai`，
 * 和手机系统时区无关（有单测覆盖）。
 *
 * ## 口径
 *
 * [isOpen] 是**含起不含止**：`start <= now < end`。官方原话是「系统于
 * 1月4日 10:00 准时关闭」，10:00 整那一刻已经查不了了。
 *
 * @property id 期次 id（如 `"2026H2"`）。「不再提醒」按它记 —— 本期关掉提醒，
 *   下一期换了 id 自然又会弹
 * @property periodName 显示名，如「2026年下半年」；标题和横幅都用它拼
 * @property opensAt 查询开始时间（北京时间，本地时间字面值）
 * @property closesAt 查询结束时间（北京时间，**不含**）
 * @property queryUrl 成绩查询登录页（用户名 / 密码 / 验证码）
 * @property queryWindowText 给人看的查询时间说明，如「12月22日 16:00 — 1月4日 10:00」
 * @property closingNote 弹窗里补充的官方提醒（通过分数、关闭时间、保存报告单）
 * @property desktopMode 内置浏览器是否按桌面宽度渲染再整体缩放。
 *   查询页没有 viewport meta、是 PC 端 Bootstrap 布局，不开的话右侧会落到视口外
 */
data class ClassicExamSession(
    val id: String,
    val periodName: String,
    val opensAt: LocalDateTime,
    val closesAt: LocalDateTime,
    val queryUrl: String,
    val queryWindowText: String,
    val closingNote: String = "",
    val desktopMode: Boolean = true,
) {
    /** 开始时刻的 Unix 毫秒（按北京时间换算，和手机时区无关） */
    val startMs: Long get() = opensAt.atZone(ClassicExam.ZONE).toInstant().toEpochMilli()

    /** 结束时刻的 Unix 毫秒（不含这一刻） */
    val endMs: Long get() = closesAt.atZone(ClassicExam.ZONE).toInstant().toEpochMilli()

    /** 窗口是否开着：含起不含止 */
    fun isOpen(nowMs: Long): Boolean = nowMs >= startMs && nowMs < endMs

    /** 成绩页弹窗标题：「2026年下半年经典等级考成绩已出！」 */
    val title: String get() = "${periodName}经典等级考成绩已出！"

    /** 弹窗里的查询时间说明：「查询时间：12月22日 16:00 — 1月4日 10:00」 */
    val timeText: String get() = "查询时间：$queryWindowText"

    /** 考级页顶部滚动横幅的文案（跑马灯，一行放不下会自动滚） */
    val bannerText: String
        get() = "${periodName}经典等级考成绩已出，查询时间 $queryWindowText，点击前往查询"
}

/**
 * 中医药经典能力等级考试的成绩查询提醒（数据 + 窗口判定，纯函数可测）。
 *
 * ## 事实来源（2026-12-23 核实）
 *
 * - 官网：中国中医药考试认证网 <https://www.tcmtest.org.cn/>，
 *   栏目「中医药经典能力等级考试」<https://www.tcmtest.org.cn/category/111>。
 *   通知「2026年下半年中医药经典能力等级考试试点成绩查询」日期 2026-12-22。
 * - 官方公众号原文：成绩查询时间 **12月22日16:00 - 1月4日10:00**，
 *   系统于 1 月 4 日 10:00 准时关闭；通过分数 ≥60；请及时下载保存成绩报告单。
 * - 考生服务平台导航页 `…/examfrontM1/login/link.htm` 里「成绩查询与下载」
 *   指向 [QUERY_URL]（实测 200，标题「欢迎使用报名及考试服务系统——成绩查询」，
 *   表单含用户名 / 密码 / 验证码）。直达它省掉在导航页再点一次。
 */
object ClassicExam {

    /** 官方时间全部按北京时间理解，不跟手机系统时区走 */
    val ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

    /**
     * 成绩查询登录页（直达）。
     *
     * 来自考生服务平台导航页 `…/examfrontM1/login/link.htm` 的「成绩查询与下载」链接。
     * 站点是 https + 非标端口 9200，WebView 允许访问的域名白名单见
     * `ui/workbench/CampusWebSheet.kt` 的 `isExamHost`。
     */
    const val QUERY_URL = "https://zyjdbm.oumakspt.com:9200/examfrontM1/score/initializeCX.htm"

    /** 内置浏览器顶栏标题 / 加载遮罩上的「正在加载 …」 */
    const val QUERY_TITLE = "经典等级考成绩查询"

    /** 官网（栏目页），只用于注释和以后可能的「查看通知」入口 */
    const val OFFICIAL_URL = "https://www.tcmtest.org.cn/category/111"

    /**
     * 用户 2026-12-23 定的原话提醒，弹窗正文必须原样带上。
     *
     * 别改写：这句话是在解释「为什么成绩页查不到这个成绩、为什么也不帮你抓」。
     */
    const val NOTICE_TEXT = "仅提供查询功能，因超出教务系统范围，故不获取数据，请自行截图保存。"

    /**
     * 内置的各期考试（按时间先后）—— **离线 / 首次启动的兜底**。
     *
     * 2026-12-23 起期次改为云端下发（`notice/v1/config.json` 的 `exams` 数组，
     * 见 [NoticeCenter]）：客户端拿到远端配置后用 [mergedSessions] 与这里合并，
     * 同 id 远端覆盖本地、新 id 追加。没有远端配置（未联网 / 没配云函数 / 云函数还没更新）
     * 时行为与以前完全一致。
     *
     * 以后换期：云端加一条即可；这里保留已经发布过的事实来源，改它只影响离线兜底。
     */
    val localSessions: List<ClassicExamSession> = listOf(
        ClassicExamSession(
            id = "2026H2",
            periodName = "2026年下半年",
            // 官方通知：2026年12月22日 16:00 起 — 2027年1月4日 10:00 止（跨年）
            opensAt = LocalDateTime.of(2026, 12, 22, 16, 0),
            closesAt = LocalDateTime.of(2027, 1, 4, 10, 0),
            queryUrl = QUERY_URL,
            queryWindowText = "12月22日 16:00 — 1月4日 10:00",
            closingNote = "通过分数 ≥60 分。系统于 1月4日 10:00 准时关闭，" +
                "请及时下载保存成绩报告单。",
        ),
    )

    /**
     * [localSessions] 的旧名字，只为兼容已有调用 / 测试保留。
     * 新代码请用 [localSessions]（明确它是「内置兜底」而不是全部期次）。
     */
    val sessions: List<ClassicExamSession> get() = localSessions

    /** 最新一期内置期次（列表最后一条）。当前窗口是否开着请用 [activeAt] / [isOpen] */
    val current: ClassicExamSession get() = localSessions.last()

    /**
     * 把远端下发的期次与内置兜底合并：**同 id 远端覆盖本地，远端独有的期次追加**。
     *
     * - `remote` 为空 → 原样返回 [local]（行为与云端化之前完全一致）
     * - 本地顺序保留（同 id 位置被远端条目替换），远端新增的按远端顺序接在后面
     * - 远端重复 id 以最后一条为准
     */
    fun mergedSessions(
        remote: List<ClassicExamSession>,
        local: List<ClassicExamSession> = localSessions,
    ): List<ClassicExamSession> {
        if (remote.isEmpty()) return local
        val remoteById = LinkedHashMap<String, ClassicExamSession>()
        for (s in remote) remoteById[s.id] = s
        val out = ArrayList<ClassicExamSession>(local.size + remoteById.size)
        val seen = HashSet<String>()
        for (s in local) {
            if (!seen.add(s.id)) continue
            out += remoteById[s.id] ?: s
        }
        for (id in remoteById.keys) {
            if (seen.add(id)) out += remoteById.getValue(id)
        }
        return out
    }

    /**
     * 此刻正在查询窗口内的那一期；不在任何窗口内返回 null。
     *
     * 界面只认这个函数：返回非空才显示横幅、才有资格弹提醒。
     * 窗口一过（哪怕手机时间只过了一毫秒）就返回 null，提示自然消失。
     *
     * @param sessions 合并后的期次列表（见 [mergedSessions]）。缺省只用内置兜底，
     *   和云端化之前一致；RootScreen 会传 `mergedSessions(远端配置.exams)`
     */
    fun activeAt(
        nowMs: Long,
        sessions: List<ClassicExamSession> = localSessions,
    ): ClassicExamSession? = sessions.firstOrNull { it.isOpen(nowMs) }

    /** 此刻是否有任何一期在查询窗口内（含起不含止） */
    fun isOpen(
        nowMs: Long,
        sessions: List<ClassicExamSession> = localSessions,
    ): Boolean = activeAt(nowMs, sessions) != null
}
