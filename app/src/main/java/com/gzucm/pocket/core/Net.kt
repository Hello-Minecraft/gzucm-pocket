package com.gzucm.pocket.core

import android.content.Context
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 会话持久化：cookie、学期代码、电费房间号等零碎状态。 */
class SessionStore(context: Context) {

    private val sp = context.getSharedPreferences("gzucm_pocket", Context.MODE_PRIVATE)

    /**
     * 写一个 host 的 cookie。
     *
     * 这是「读全部 → 改一个 host → 写回全部」，两个 host 同时写会互相覆盖
     * （课表 5 路并发 + 一卡通同时在跑时就会发生），所以整段加类级锁。
     * SessionStore 在多处被 new 出来，锁必须挂在 companion 上，不能挂在实例上。
     */
    fun saveCookies(host: String, cookies: Map<String, String>) = synchronized(COOKIE_LOCK) {
        val all: MutableMap<String, Map<String, String>> = loadCookiesUnlocked().toMutableMap()
        if (cookies.isEmpty()) all.remove(host) else all[host] = cookies.toMap()
        val encoded = Json.encodeToString(
            MapSerializer(String.serializer(), MapSerializer(String.serializer(), String.serializer())),
            all,
        )
        sp.edit().putString(KEY_COOKIES, encoded).apply()
    }

    fun loadCookies(): Map<String, Map<String, String>> = synchronized(COOKIE_LOCK) { loadCookiesUnlocked() }

    private fun loadCookiesUnlocked(): Map<String, Map<String, String>> = runCatching {
        val raw = sp.getString(KEY_COOKIES, null) ?: return emptyMap()
        Json.decodeFromString(
            MapSerializer(String.serializer(), MapSerializer(String.serializer(), String.serializer())),
            raw,
        )
    }.getOrDefault(emptyMap())

    fun clearCookies() = synchronized(COOKIE_LOCK) { sp.edit().remove(KEY_COOKIES).apply() }

    var semesterCode: String?
        get() = sp.getString(KEY_SEMESTER, null)
        set(v) = sp.edit().putString(KEY_SEMESTER, v).apply()

    /**
     * 学籍卡片（班级/年级/专业/院系）的 JSON 缓存。
     *
     * 学籍一学期才变一次，不必每次同步都拉 —— 同步成功后顺手刷一遍就够。
     * 存整段 JSON 而不是拆成五个字段：以后要取「培养层次」「学制」时，
     * 不用再动 SharedPreferences 的键，也不用写迁移。
     */
    /**
     * 工作台默认直接打开成绩页。
     *
     * 成绩原来是一级 Tab，收进工作台之后有些用户（尤其天天看绩点的）会嫌多一次点击。
     * 开关放在成绩页顶部，选了就每次切到工作台直接落在成绩上，
     * 「← 工作台」照样能退回。
     */
    var workbenchOpenGrades: Boolean
        get() = sp.getBoolean(KEY_WORKBENCH_GRADES, false)
        set(v) = sp.edit().putBoolean(KEY_WORKBENCH_GRADES, v).apply()

    var studentCardJson: String?
        get() = sp.getString(KEY_STUDENT_CARD, null)
        set(v) = sp.edit().putString(KEY_STUDENT_CARD, v).apply()

    /**
     * 学校服务的打开次数（appId → 次数）。
     *
     * 工作台的「常用」按它排序：真实使用频率比我们拍脑袋定的顺序准。
     * 存一整段 JSON 而不是每个应用一个键 —— 目录会增减，
     * 拆成键之后加减一条要写迁移，没必要。
     */
    var campusOpenCounts: Map<String, Int>
        get() {
            val raw = sp.getString(KEY_CAMPUS_COUNTS, null) ?: return emptyMap()
            return runCatching {
                Json.decodeFromString(
                    MapSerializer(String.serializer(), Int.serializer()),
                    raw,
                )
            }.getOrDefault(emptyMap())
        }
        set(v) = sp.edit().putString(
            KEY_CAMPUS_COUNTS,
            Json.encodeToString(MapSerializer(String.serializer(), Int.serializer()), v),
        ).apply()

    /** 记一次打开。工作台点卡片时调，返回累计次数方便调用方直接用 */
    fun recordCampusOpen(id: String): Int {
        val cur = campusOpenCounts.toMutableMap()
        val next = (cur[id] ?: 0) + 1
        cur[id] = next
        campusOpenCounts = cur
        return next
    }

    /**
     * 当前学段（本科 / 研究生）。
     *
     * 决定用哪套接口：课表、成绩、学期码格式全都不一样。
     * 默认 UNDERGRAD —— 老用户和首次安装的用户都是本科。
     */
    var campus: Campus
        get() = Campus.parse(sp.getString(KEY_CAMPUS, null))
        set(v) = sp.edit().putString(KEY_CAMPUS, v.name).apply()

    /**
     * 研究生学期码（如 "48"）。
     *
     * 格式和本科的 "202601" 完全不同，单独存一个键，
     * 切换学段时不用互相清空。
     */
    var graduateTermCode: String?
        get() = sp.getString(KEY_GRAD_TERM, null)
        set(v) = sp.edit().putString(KEY_GRAD_TERM, v).apply()

    /** 研究生学分统计（json，缓存用） */
    var graduateCreditStat: String?
        get() = sp.getString(KEY_GRAD_CREDIT, null)
        set(v) = sp.edit().putString(KEY_GRAD_CREDIT, v).apply()

    var lastSyncAt: Long
        get() = sp.getLong(KEY_SYNC_AT, 0L)
        set(v) = sp.edit().putLong(KEY_SYNC_AT, v).apply()

    /** 课表本地缓存（json 字符串，离线可读） */
    var cachedSemester: String?
        get() = sp.getString(KEY_CACHE_SEM, null)
        set(v) = sp.edit().putString(KEY_CACHE_SEM, v).apply()

    var cachedSessions: String?
        get() = sp.getString(KEY_CACHE_SESSIONS, null)
        set(v) = sp.edit().putString(KEY_CACHE_SESSIONS, v).apply()

    /**
     * 考试安排缓存（json 字符串）。
     *
     * 单独一个 key，不跟课表混：考试条数是零散的（一学期几场到十几场），
     * 而且解析字段完全不同。混进去会让 `sessions_data_version` 的失效逻辑
     * 同时影响两边 —— 改课表解析算法不该顺手把考试缓存也清掉。
     */
    var cachedExams: String?
        get() = sp.getString(KEY_CACHE_EXAMS, null)
        set(v) = sp.edit().putString(KEY_CACHE_EXAMS, v).apply()

    /**
     * 课表缓存的数据版本。算法改了（比如修了周次错位）就 +1，
     * 旧的缓存会被判定失效并清掉，强制重新同步。
     *
     * 为什么需要这个：周次错位的修复只改了「怎么算周」，
     * 已经缓存下来的旧数据仍然是错位的。用户升级后不重新同步的话，
     * 看到的还是错的，会以为没修好。
     *
     * 版本历史：
     *   1 = 初始
     *   2 = 修正「教务周从周日起、App 从周一起」导致的周日课错位
     */
    var sessionsDataVersion: Int
        get() = sp.getInt(KEY_SESSIONS_VERSION, 1)
        set(v) = sp.edit().putInt(KEY_SESSIONS_VERSION, v).apply()

    /**
     * 当前代码期望的数据版本。
     *
     * 版本历史：
     *   1 = 初始
     *   2 = 修正「教务周从周日起、App 从周一起」导致的周日课错位
     *   3 = CourseSession 新增 campus 字段；且支持研究生数据源
     *   4 = 研究生课表合并连续节次（之前一门 4 节的课会存成 4 条）
     *   5 = 研究生一格多门课的错误数据能正确切分
     *       （之前把同一格里第二门课的周次算到第一门头上，
     *        英语整门课会消失、制图课连上十几周）
     *   6 = 研究生课表改为逐周抓取；教师/教室不再参与合并分组
     *
     * 每次改解析算法都要 +1，否则升级后读到的还是旧算法写进去的缓存，
     * 用户会以为没修。
     */
    val sessionsDataVersionExpected: Int get() = 6

    /**
     * 缓存是否因算法升级而失效。
     *
     * 失效时调用方应当清掉 [cachedSessions] 并重新同步。
     */
    fun dropStaleSessionCache() {
        if (sessionsDataVersion >= sessionsDataVersionExpected) return
        sp.edit()
            .remove(KEY_CACHE_SESSIONS)
            .putInt(KEY_SESSIONS_VERSION, sessionsDataVersionExpected)
            .apply()
    }

    var gradesDataVersion: Int
        get() = sp.getInt(KEY_GRADES_VERSION, 1)
        set(v) = sp.edit().putInt(KEY_GRADES_VERSION, v).apply()

    /** 当前代码期望的成绩数据版本。解析新增字段时同步 +1。 */
    val gradesDataVersionExpected: Int get() = 2

    /**
     * 成绩缓存是否过期。
     *
     * v2 起多解析了 `kcflmc`（美育类 / 科学技术与文明类 …），老缓存里这个字段是空的，
     * 切到「公选学分」会整片「未分类」。版本不符就丢掉，让下次同步重新拉。
     */
    fun dropStaleGradeCache() {
        if (gradesDataVersion >= gradesDataVersionExpected) return
        sp.edit()
            .remove(KEY_CACHE_GRADES)
            .putInt(KEY_GRADES_VERSION, gradesDataVersionExpected)
            .apply()
    }

    var cachedPower: String?
        get() = sp.getString(KEY_CACHE_POWER, null)
        set(v) = sp.edit().putString(KEY_CACHE_POWER, v).apply()

    /**
     * 电费可用天数（余额 ÷ 近 7 天日均）。同步时算好存下来，
     * 每日巡检的 Worker 直接读，不需要联网也不需要一卡通会话。
     */
    var powerDaysLeft: Float
        get() = sp.getFloat(KEY_POWER_DAYS, -1f)
        set(v) = sp.edit().putFloat(KEY_POWER_DAYS, v).apply()

    /** 上次电费同步的时间戳，用来判断数据是不是太旧 */
    var powerCheckedAt: Long
        get() = sp.getLong(KEY_POWER_AT, 0L)
        set(v) = sp.edit().putLong(KEY_POWER_AT, v).apply()

    /** 上次发提醒的日期（yyyy-MM-dd），同一天只提醒一次 */
    var powerAlertDate: String?
        get() = sp.getString(KEY_POWER_ALERT, null)
        set(v) = sp.edit().putString(KEY_POWER_ALERT, v).apply()

    /** 课表自定义背景图的绝对路径；空表示用默认背景 */
    var courseBgPath: String?
        get() = sp.getString(KEY_BG_PATH, null)
        set(v) = sp.edit().putString(KEY_BG_PATH, v).apply()

    /** 背景不透明度 0.15~1.0 */
    var courseBgAlpha: Float
        get() = sp.getFloat(KEY_BG_ALPHA, 0.45f)
        set(v) = sp.edit().putFloat(KEY_BG_ALPHA, v).apply()

    /**
     * 课表是否显示虚线网格。
     *
     * 平板端课程会并排分列，一格挨着一格，肉眼很难判断「这块属于星期几」。
     * 画上横竖虚线（行 = 第几节，列 = 星期几）之后边界就清楚了。
     *
     * 默认关闭：手机上列本来就窄，加网格线只会显得脏。
     */
    var courseGridLines: Boolean
        get() = sp.getBoolean(KEY_GRID_LINES, false)
        set(v) = sp.edit().putBoolean(KEY_GRID_LINES, v).apply()

    /**
     * 课表用日视图还是周视图。
     *
     * 默认周视图（false）—— 老用户的习惯，而且打开就能看到整周排布。
     * 切过一次就记住，下次进来还是那个视图。
     */
    var courseDayView: Boolean
        get() = sp.getBoolean(KEY_DAY_VIEW, false)
        set(v) = sp.edit().putBoolean(KEY_DAY_VIEW, v).apply()

    /**
     * 用户在**登录页主动选过**的学段。没选过是 null。
     *
     * 和 `campus`（当前正在用哪个学段）是两件事：
     *   · `campus` 随登录/同步结果变，反映「现在的数据是谁的」
     *   · 这个只在用户手动点过学段按钮时才写，反映「他习惯用哪个」
     *
     * 存 null 而不是 UNDERGRAD，是为了区分「没选过」和「主动选了本科」——
     * 虽然目前两者行为一致（都默认本科），但将来若要给首次用户加引导，
     * 这个区别用得上。
     */
    var pickedCampus: Campus?
        get() = sp.getString(KEY_PICKED_CAMPUS, null)?.let { name ->
            runCatching { Campus.valueOf(name) }.getOrNull()
        }
        set(v) = sp.edit().putString(KEY_PICKED_CAMPUS, v?.name).apply()

    /** 缓存的当月每日明细（JSON）。余额缓存了明细没缓存，导致重启后折线图和明细是空的 */
    var cachedPowerDaily: String?
        get() = sp.getString(KEY_CACHE_POWER_DAILY, null)
        set(v) = sp.edit().putString(KEY_CACHE_POWER_DAILY, v).apply()

    /** 上次静默同步电费的**尝试**时间。失败也会写，用于 30 分钟冷却 */
    var lastPowerAttemptAt: Long
        get() = sp.getLong(KEY_POWER_ATTEMPT_AT, 0L)
        set(v) = sp.edit().putLong(KEY_POWER_ATTEMPT_AT, v).apply()

    /** 上次静默同步电费的日期（yyyy-MM-dd），用来实现「每天只同步一次」 */
    var lastPowerSyncDate: String?
        get() = sp.getString(KEY_POWER_SYNC_DATE, null)
        set(v) = sp.edit().putString(KEY_POWER_SYNC_DATE, v).apply()

    /** 「登录已过期」提示过的日期。同一天只提示一次，别每次开 App 都弹 */
    var loginExpiredNotifiedDate: String?
        get() = sp.getString(KEY_LOGIN_EXPIRED_DATE, null)
        set(v) = sp.edit().putString(KEY_LOGIN_EXPIRED_DATE, v).apply()

    /** 上次静默检查更新的日期（yyyy-MM-dd），每天只查一次 */
    var lastUpdateCheckDate: String?
        get() = sp.getString(KEY_UPDATE_CHECK_DATE, null)
        set(v) = sp.edit().putString(KEY_UPDATE_CHECK_DATE, v).apply()

    /** 最近一次查到的新版本号；非空表示有更新 */
    var latestVersion: String?
        get() = sp.getString(KEY_LATEST_VERSION, null)
        set(v) = sp.edit().putString(KEY_LATEST_VERSION, v).apply()

    /*
     * 新版本的完整信息，供「关于软件」页直接展示。
     *
     * 为什么要把整条存下来（致辉 2026-11-02 报的）：
     * 后台静默检查只写了版本号，关于页进去时手上没有包大小、
     * 下载地址、更新说明，于是只能显示「检查更新」按钮让用户再点一次。
     * 用户明明刚在设置页看到「检测到新版本」，进去却什么都没有，
     * 还得手动点一下才出结果。
     *
     * 现在静默检查就把整条信息落盘，关于页进来直接渲染。
     * 用 JSON 存而不是拆成 5 个字段：以后更新信息要加字段不用改存储结构。
     */
    var cachedUpdateInfo: String?
        get() = sp.getString(KEY_UPDATE_INFO, null)
        set(v) = sp.edit().putString(KEY_UPDATE_INFO, v).apply()

    /** 缓存的成绩（课程 / 等级 / 体测）。之前没缓存，退出重进一旦网络抖就白屏 */
    var cachedGrades: String?
        get() = sp.getString(KEY_CACHE_GRADES, null)
        set(v) = sp.edit().putString(KEY_CACHE_GRADES, v).apply()
    var cachedLevels: String?
        get() = sp.getString(KEY_CACHE_LEVELS, null)
        set(v) = sp.edit().putString(KEY_CACHE_LEVELS, v).apply()
    var cachedFitness: String?
        get() = sp.getString(KEY_CACHE_FITNESS, null)
        set(v) = sp.edit().putString(KEY_CACHE_FITNESS, v).apply()

    /** 成绩上次成功抓取的时间 */
    var gradesCheckedAt: Long
        get() = sp.getLong(KEY_GRADES_AT, 0L)
        set(v) = sp.edit().putLong(KEY_GRADES_AT, v).apply()

    /** 上课提醒：当前没课时的提前量（分钟） */
    var classLeadFree: Int
        get() = sp.getInt(KEY_CLASS_LEAD_FREE, 20)
        set(v) = sp.edit().putInt(KEY_CLASS_LEAD_FREE, v).apply()

    /** 上课提醒：课间（上一节还没下课）的提前量（分钟） */
    var classLeadBreak: Int
        get() = sp.getInt(KEY_CLASS_LEAD_BREAK, 10)
        set(v) = sp.edit().putInt(KEY_CLASS_LEAD_BREAK, v).apply()

    /** 电费不足提醒开关，默认打开 */
    var powerAlertEnabled: Boolean
        get() = sp.getBoolean(KEY_POWER_ALERT_ON, true)
        set(v) = sp.edit().putBoolean(KEY_POWER_ALERT_ON, v).apply()

    /** 上课提醒开关，默认打开 */
    var classReminderEnabled: Boolean
        get() = sp.getBoolean(KEY_CLASS_REMIND, true)
        set(v) = sp.edit().putBoolean(KEY_CLASS_REMIND, v).apply()

    /**
     * 增强提醒（用 setAlarmClock 排）。默认关。
     *
     * 默认关是因为它会在状态栏常驻一个闹钟图标、锁屏显示「下一个闹钟」，
     * 不是所有人都能接受 —— 让被省电策略坑过的人自己打开。
     */
    var classReminderEnhanced: Boolean
        get() = sp.getBoolean(KEY_CLASS_REMIND_ENHANCED, false)
        set(v) = sp.edit().putBoolean(KEY_CLASS_REMIND_ENHANCED, v).apply()

    /** 默认启动页：0=今日 1=课表 2=成绩 3=电费（与 Tab 顺序一致） */
    var startTab: Int
        get() = sp.getInt(KEY_START_TAB, 0)
        set(v) = sp.edit().putInt(KEY_START_TAB, v).apply()

    /**
     * 主题色种子色（Long 形式的 ARGB）。0 = 默认薄荷。
     *
     * 存 Long 而不是 Int：SharedPreferences 只有 putLong 能无损存下
     * Color(0xFF4ADE9B) 这种带 alpha 的完整值，putInt 也能但要来回转换。
     */
    var themeSeed: Long
        get() = sp.getLong(KEY_THEME_SEED, 0L)
        set(v) = sp.edit().putLong(KEY_THEME_SEED, v).apply()

    /**
     * 深浅色模式。0 = 跟随系统（默认），1 = 强制深色，2 = 强制浅色。
     *
     * 存 Int 而不是字符串：和 [startTab] 一类枚举型偏好保持一致，
     * 读出来直接当数组下标用。取值含义集中在 `ThemeState.DarkMode` 里，
     * 这里只管存。
     *
     * 默认 0 —— 老用户升级上来观感和以前完全一样，不会突然变白或变黑。
     */
    var darkMode: Int
        get() = sp.getInt(KEY_DARK_MODE, 0)
        set(v) = sp.edit().putInt(KEY_DARK_MODE, v).apply()

    /**
     * 课表格子底色不透明度（0.03~1.00），默认 0.40。
     *
     * 下限 2026-11-19 从 0.10 放到 0.03：致辉想在近乎纯磨砂的状态下看壁纸，
     * 10% 时课程色还剩一层薄灰，压不到底。
     *
     * 以前是写死的 0.16，配上自定义壁纸时太透 —— 壁纸的花纹会从字底下穿过去。
     * 现在配磨砂用。上限放到 100% 是致辉要的：壁纸太暗时，
     * 中间档位看不出"玻璃"，得能一路推到接近实心。
     */
    var courseCellOpacity: Float
        get() = sp.getFloat(KEY_CELL_OPACITY, 0.40f).coerceIn(0.03f, 1.00f)
        set(v) = sp.edit().putFloat(KEY_CELL_OPACITY, v.coerceIn(0.03f, 1.00f)).apply()

    /**
     * 课程格子背景是否做磨砂。
     *
     * 默认开 —— 这是磨砂效果的主体。关掉后格子只剩课程色，壁纸透出来是清晰的。
     */
    var courseCellFrost: Boolean
        get() = sp.getBoolean(KEY_CELL_FROST, true)
        set(v) = sp.edit().putBoolean(KEY_CELL_FROST, v).apply()

    /**
     * 整张背景是否糊掉。
     *
     * 默认关。开着的时候**格子磨砂不生效** —— 背景本来就糊了，
     * 再给每格采样一次既看不出来又白花性能，所以直接短路掉。
     * 两个开关的互斥在 UI 层做（开全屏模糊时把格子那个置灰）。
     */
    var courseBgBlur: Boolean
        get() = sp.getBoolean(KEY_BG_BLUR, false)
        set(v) = sp.edit().putBoolean(KEY_BG_BLUR, v).apply()

    /**
     * 时间冲突的课怎么排。
     *
     * true  = 错位叠压（默认）：两块保持接近整列宽、错开叠着，文字都读得出来
     * false = 并排分列：各占半列，字会变窄，但两块都完整可见
     */
    var overlapMode: Boolean
        get() = sp.getBoolean(KEY_OVERLAP_MODE, true)
        set(v) = sp.edit().putBoolean(KEY_OVERLAP_MODE, v).apply()

    /**
     * 今日页显示哪些块、按什么顺序。
     *
     * ## 存法是「全量顺序 + 隐藏集合」（2026-11-20 晚定）
     *
     * 第一版只存**显示中的**那一串 key，减掉 = 从串里删掉。结果致辉一试就发现
     * 「减掉项目再加回去没有回到原来的位置」—— 位置在删的那一刻就丢了。
     *
     * 现在分两个键：
     *   · `today_order`  —— 五块的全量顺序，**被减掉的也在里面**
     *   · `today_hidden` —— 被减掉的那些（逗号分隔）
     *
     * 减掉只是往 hidden 里加一个 key，顺序一个字不动；加回来删掉那个 key，
     * 它就回到原位。连续减几块再逐个加回来也不会乱。
     *
     * 四个更老的布尔键（`today_power` / …）**只读不写**，专门用来迁移：
     * 没有 `today_order` 就按它们拼一个「可见列表」，交给
     * [TodaySections.normalized] 把缺的块补进 allOrder 并标成 hidden。
     */
    var todaySections: TodaySections
        get() = TodaySections(
            allOrder = readTodayAllOrder(),
            hiddenSet = readTodayHidden(),
            upcomingDays = sp.getInt(KEY_TODAY_DAYS, TodaySections.DefaultDays)
                .coerceIn(TodaySections.MinDays, TodaySections.MaxDays),
        ).normalized()
        set(v) = sp.edit()
            .putString(KEY_TODAY_ORDER, v.allOrder.joinToString(",") { it.key })
            .putString(KEY_TODAY_HIDDEN, v.hiddenSet.joinToString(",") { it.key })
            .putInt(KEY_TODAY_DAYS, v.upcomingDays.coerceIn(TodaySections.MinDays, TodaySections.MaxDays))
            .apply()

    /**
     * 读出全量顺序。
     *
     * 三件事必须做：去掉认不出的 key（版本降级、手改）、去掉重复（存坏了不至于同一块出现两次）、
     * **缺的块留给 [TodaySections.normalized] 去补**（它知道该补到哪、也知道该标成隐藏）。
     *
     * 老版本存的这一串只有「显示中的块」，正好就是缺的那部分要标隐藏 —— 两边语义对得上。
     */
    private fun readTodayAllOrder(): List<TodayBlock> {
        val raw = sp.getString(KEY_TODAY_ORDER, null)
        if (raw != null) {
            val seen = HashSet<TodayBlock>(8)
            return raw.split(',')
                .mapNotNull { TodayBlock.fromKey(it.trim()) }
                .filter { seen.add(it) }
        }
        // ── 老配置迁移：四个布尔 → 可见列表 ──
        val legacy = listOf(
            TodayBlock.WEATHER to KEY_TODAY_WEATHER,
            TodayBlock.POWER to KEY_TODAY_POWER,
            TodayBlock.UPCOMING to KEY_TODAY_UPCOMING,
            TodayBlock.WEEK_OVERVIEW to KEY_TODAY_WEEK,
        ).filter { (_, key) -> sp.getBoolean(key, true) }.map { it.first }
        // 四个都是 false 也算合法（用户把能关的都关了），不能拿默认顺序兜底
        return legacy.ifEmpty {
            if (sp.contains(KEY_TODAY_POWER) || sp.contains(KEY_TODAY_WEATHER)) emptyList()
            else TodaySections.DefaultOrder
        }
    }

    /**
     * 读出被减掉的块。
     *
     * 没有这个键（1.4.2 之前存的，或者根本没配过）= 一个都没减，
     * 由 [TodaySections.normalized] 根据 allOrder 里缺谁反推。
     */
    private fun readTodayHidden(): Set<TodayBlock> {
        val raw = sp.getString(KEY_TODAY_HIDDEN, null) ?: return emptySet()
        return raw.split(',').mapNotNull { TodayBlock.fromKey(it.trim()) }.toSet()
    }

    /** 天气缓存（[Weather.Info] 的 JSON）。空串/未设置表示还没拉到过 */
    var weatherCache: String?
        get() = sp.getString(KEY_WEATHER_CACHE, null)
        set(v) = if (v == null) sp.edit().remove(KEY_WEATHER_CACHE).apply()
        else sp.edit().putString(KEY_WEATHER_CACHE, v).apply()

    /**
     * 已经点过「不再提醒」的经典等级考期次 id（如 `2026H2`）。
     *
     * 按**期次**记而不是记一个布尔：本期不想再弹，下一期（id 变了）要重新提醒。
     * 逗号分隔存一串，风格和 `today_hidden` 一致；以后期次多了也不用加键。
     *
     * 注意它只关**弹窗**：考级页顶部的滚动横幅只看窗口开没开，不受这里影响
     * （用户 2026-12-23 确认：两个按钮的语义就是「不再弹窗」而不是「不再提示」）。
     */
    var examReminderDismissedIds: Set<String>
        get() {
            val raw = sp.getString(KEY_EXAM_REMINDER_DISMISSED, null) ?: return emptySet()
            return raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        }
        set(v) = sp.edit()
            .putString(KEY_EXAM_REMINDER_DISMISSED, v.filter { it.isNotBlank() }.joinToString(","))
            .apply()

    /** 这一期是不是已经点了「不再提醒」 */
    fun isExamReminderDismissed(examId: String): Boolean = examId in examReminderDismissedIds

    /**
     * 记下「这一期不再提醒」。
     *
     * 只往集合里加、不清别的 id：两期都点过不再提醒时两条都要留着，
     * 否则改回旧期又会重新弹。
     */
    fun dismissExamReminder(examId: String) {
        if (examId.isBlank()) return
        examReminderDismissedIds = examReminderDismissedIds + examId
    }

    // ── 云端通知配置（2026-12-23 加，见 core/NoticeCenter.kt） ──────────
    //
    // 和考级弹窗的旧键 exam_reminder_dismissed 完全分开：旧逻辑（考级提醒的
    // 「不再提醒」）仍走旧键，一个字都不动。

    /** 最后一次成功拿到的完整 config JSON 原文（启动时恢复，离线也能弹） */
    var noticeConfigJson: String?
        get() = sp.getString(KEY_NOTICE_CONFIG, null)
        set(v) = if (v == null) sp.edit().remove(KEY_NOTICE_CONFIG).apply()
        else sp.edit().putString(KEY_NOTICE_CONFIG, v).apply()

    /**
     * 最近一次**成功**拉取通知配置的时间（单独拉 `/notice` 或班级日程便车带回都算）。
     * 「每天最多一次」按它和本地自然日比较。
     */
    var noticeFetchedAt: Long
        get() = sp.getLong(KEY_NOTICE_FETCHED_AT, 0L)
        set(v) = sp.edit().putLong(KEY_NOTICE_FETCHED_AT, v).apply()

    /** 最近一次单独拉取**失败**的时间（只用于 10 分钟冷却，不算成功） */
    var noticeAttemptAt: Long
        get() = sp.getLong(KEY_NOTICE_ATTEMPT_AT, 0L)
        set(v) = sp.edit().putLong(KEY_NOTICE_ATTEMPT_AT, v).apply()

    /**
     * 已点过「不再提醒」的通用通知，存 `id:revision` 集合（逗号分隔，风格同
     * [examReminderDismissedIds]）。同 id 的 revision 变了 key 就变了，会自动重新提醒。
     */
    var noticeDismissed: Set<String>
        get() {
            val raw = sp.getString(KEY_NOTICE_DISMISSED, null) ?: return emptySet()
            return raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        }
        set(v) = sp.edit()
            .putString(KEY_NOTICE_DISMISSED, v.filter { it.isNotBlank() }.joinToString(","))
            .apply()

    /** 这条通知的这个修订版是不是已经点过「不再提醒」 */
    fun isNoticeDismissed(id: String, revision: Int): Boolean =
        noticeKey(id, revision) in noticeDismissed

    /** 记下这条通知的当前修订版已点「不再提醒」；只增不删，别的 id 不受影响 */
    fun dismissNotice(id: String, revision: Int) {
        if (id.isBlank()) return
        noticeDismissed = noticeDismissed + noticeKey(id, revision)
    }

    private fun noticeKey(id: String, revision: Int) = "$id:$revision"

    private companion object {
        const val KEY_COOKIES = "cookies"
        const val KEY_SEMESTER = "semester"
        const val KEY_STUDENT_CARD = "student_card"
        const val KEY_WORKBENCH_GRADES = "workbench_open_grades"
        const val KEY_CAMPUS_COUNTS = "campus_open_counts"
        const val KEY_SYNC_AT = "sync_at"
        const val KEY_CACHE_SEM = "cache_semester"
        const val KEY_CACHE_SESSIONS = "cache_sessions"
        const val KEY_CACHE_EXAMS = "cache_exams"
        const val KEY_SESSIONS_VERSION = "sessions_data_version"
        const val KEY_CAMPUS = "campus"
        const val KEY_GRAD_TERM = "graduate_term_code"
        const val KEY_GRAD_CREDIT = "graduate_credit_stat"
        const val KEY_CACHE_POWER = "cache_power"
        const val KEY_POWER_DAYS = "power_days"
        const val KEY_POWER_AT = "power_at"
        const val KEY_POWER_ALERT = "power_alert_date"
        const val KEY_BG_PATH = "course_bg_path"
        const val KEY_BG_ALPHA = "course_bg_alpha"
        const val KEY_GRID_LINES = "course_grid_lines"
        const val KEY_DAY_VIEW = "course_day_view"
        const val KEY_PICKED_CAMPUS = "picked_campus"
        const val KEY_START_TAB = "start_tab"
        const val KEY_THEME_SEED = "theme_seed"
        const val KEY_DARK_MODE = "dark_mode"
        const val KEY_CELL_OPACITY = "course_cell_opacity"
        const val KEY_CELL_FROST = "course_cell_frost"
        const val KEY_BG_BLUR = "course_bg_blur"
        const val KEY_OVERLAP_MODE = "overlap_mode"
        const val KEY_CLASS_REMIND = "class_remind"
        const val KEY_CLASS_REMIND_ENHANCED = "class_remind_enhanced"

        /** cookie 落盘的读改写锁（见 [saveCookies]） */
        private val COOKIE_LOCK = Any()
        const val KEY_POWER_ALERT_ON = "power_alert_on"
        const val KEY_CLASS_LEAD_FREE = "class_lead_free"
        const val KEY_CLASS_LEAD_BREAK = "class_lead_break"
        const val KEY_UPDATE_CHECK_DATE = "update_check_date"
        const val KEY_LATEST_VERSION = "latest_version"
        const val KEY_UPDATE_INFO = "update_info"
        const val KEY_CACHE_GRADES = "cache_grades"
        const val KEY_GRADES_VERSION = "grades_data_version"
        const val KEY_CACHE_LEVELS = "cache_levels"
        const val KEY_CACHE_FITNESS = "cache_fitness"
        const val KEY_GRADES_AT = "grades_at"
        const val KEY_LOGIN_EXPIRED_DATE = "login_expired_date"
        const val KEY_POWER_SYNC_DATE = "power_sync_date"
        const val KEY_POWER_ATTEMPT_AT = "power_attempt_at"
        const val KEY_CACHE_POWER_DAILY = "cache_power_daily"
        const val KEY_TODAY_POWER = "today_power"
        const val KEY_TODAY_WEATHER = "today_weather"
        const val KEY_TODAY_UPCOMING = "today_upcoming"
        const val KEY_TODAY_WEEK = "today_week_overview"
        const val KEY_TODAY_DAYS = "today_upcoming_days"
        const val KEY_TODAY_ORDER = "today_order"
        const val KEY_TODAY_HIDDEN = "today_hidden"
        const val KEY_WEATHER_CACHE = "weather_cache"
        const val KEY_EXAM_REMINDER_DISMISSED = "exam_reminder_dismissed"
        const val KEY_NOTICE_CONFIG = "notice_config_json"
        const val KEY_NOTICE_FETCHED_AT = "notice_fetched_at"
        const val KEY_NOTICE_ATTEMPT_AT = "notice_attempt_at"
        const val KEY_NOTICE_DISMISSED = "notice_dismissed"
    }
}

/**
 * 内存 + 磁盘双层 CookieJar。
 *
 * ⚠️ 关键：**必须以 (name, path) 为键**，不能只按 name。
 * 广中医一卡通在同一个域名下有两个同名 JSESSIONID：
 *   - `Path=/user`  ← 业务接口（powerfee 等）用这个
 *   - `Path=/sso`   ← SSO 跳转用这个
 * 只按 name 存会让后者覆盖前者，导致发往 /user 下的请求带着错 Session →
 * 服务端返回登录页 HTML → 电费解析失败。这是「电费读不到」的根因。
 *
 * 发送时按 RFC 6265 的路径匹配（prefix 匹配 + 更长的 path 优先）。
 */
class PersistentCookieJar(private val store: SessionStore) : CookieJar {

    /**
     * host -> (name|path -> value)
     *
     * ⚠️ 所有读写都要持 [lock]。OkHttp 会在多个线程上**同时**调
     * saveFromResponse / loadForRequest（课表是 Semaphore(5) 五路并发），
     * 普通 HashMap 并发改 + 遍历会抛 ConcurrentModificationException，
     * 被上层 runCatching 吞掉后表现为「某一周的课静默丢了」。
     */
    private val mem: MutableMap<String, MutableMap<String, String>> =
        store.loadCookies().mapValues { it.value.toMutableMap() }.toMutableMap()

    private val lock = Any()

    private fun key(name: String, path: String) = "$name|$path"

    /**
     * 落盘合并。
     *
     * 原来每收到一个带 Set-Cookie 的响应就把该 host 全部 cookie 序列化成 JSON
     * 写一次 SharedPreferences —— 课表同步 20 多个请求，每个都写一遍整表。
     * 现在内存立即生效，磁盘只记「哪些 host 脏了」，由单线程在 300ms 后合并写一次。
     * 进程被杀最多丢最后 300ms 的 cookie，下次请求服务端会再下发。
     */
    private val dirty = HashSet<String>()
    private val flusher = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "cookie-flush").apply { isDaemon = true }
    }
    private var flushScheduled = false

    private fun markDirty(host: String) {
        // 调用方已持有 lock
        dirty += host
        if (flushScheduled) return
        flushScheduled = true
        flusher.schedule({ flushNow() }, 300, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    /** 立即把脏 host 写盘。登出、测试里需要确定性时直接调 */
    fun flushNow() {
        val snapshot: Map<String, Map<String, String>> = synchronized(lock) {
            flushScheduled = false
            val out = dirty.associateWith { mem[it]?.toMap().orEmpty() }
            dirty.clear()
            out
        }
        for ((host, cookies) in snapshot) store.saveCookies(host, cookies)
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        synchronized(lock) {
            val bucket = mem.getOrPut(url.host) { mutableMapOf() }
            val now = System.currentTimeMillis()
            cookies.forEach {
                val k = key(it.name, it.path)
                /*
                 * 尊重删除语义：服务端用 Max-Age=0 或过去的 Expires 删 cookie 时，
                 * OkHttp 给的 expiresAt 已经在过去。原来不管三七二十一都存下来，
                 * 结果「被删掉的旧会话」一直被带着发出去。
                 */
                if (it.persistent && it.expiresAt <= now) bucket.remove(k) else bucket[k] = it.value
            }
            // 磁盘合并写（见 markDirty）；落盘时取的是快照，不会把可变引用交出去
            markDirty(url.host)
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val entries = synchronized(lock) { mem[url.host]?.toList() } ?: return emptyList()
        val reqPath = url.encodedPath.ifEmpty { "/" }
        return entries.mapNotNull { (k, v) ->
            val sep = k.lastIndexOf('|')
            if (sep <= 0) return@mapNotNull null
            val name = k.substring(0, sep)
            val path = k.substring(sep + 1).ifEmpty { "/" }
            // RFC 6265 §5.1.4 path-match
            val matches = reqPath == path ||
                (reqPath.startsWith(path) && (path.endsWith("/") || reqPath[path.length] == '/'))
            if (!matches) return@mapNotNull null
            path to Cookie.Builder().domain(url.host).path(path).name(name).value(v).build()
        }
            // RFC 6265 §5.4：更长的 path 排前面。同名不同 path 时服务端通常取第一个，
            // 不排序就是按插入顺序发，可能把旧的 "/" 那条排在 "/user" 前面
            .sortedByDescending { it.first.length }
            .map { it.second }
    }

    /** 从 WebView 灌入。WebView 的 getCookie 丢掉了 path，这里按业务常识归位。 */
    fun seed(host: String, cookies: Map<String, String>) {
        if (cookies.isEmpty()) return
        val snapshot = synchronized(lock) {
            val bucket = mem.getOrPut(host) { mutableMapOf() }
            for ((name, value) in cookies) {
                val path = if (name == "JSESSIONID" && host.contains("ecard")) {
                    // 一卡通拿得到的 JSESSIONID 一定是 /user 那条（业务会话）
                    "/user"
                } else {
                    "/"
                }
                bucket[key(name, path)] = value
            }
            bucket.toMap()
        }
        store.saveCookies(host, snapshot)
    }

    /** 调试/兜底用：直接塞一条指定 path 的 cookie */
    fun put(host: String, name: String, value: String, path: String = "/") {
        val snapshot = synchronized(lock) {
            val bucket = mem.getOrPut(host) { mutableMapOf() }
            bucket[key(name, path)] = value
            bucket.toMap()
        }
        store.saveCookies(host, snapshot)
    }

    fun snapshot(host: String): Map<String, String> = synchronized(lock) { mem[host]?.toMap().orEmpty() }

    fun has(host: String): Boolean = synchronized(lock) { !mem[host].isNullOrEmpty() }

    fun clear() {
        synchronized(lock) {
            mem.clear()
            // 待写盘的也要丢掉，否则 300ms 后又把刚清掉的 cookie 写回磁盘
            dirty.clear()
        }
        store.clearCookies()
    }
}

object Net {

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        encodeDefaults = true
    }

    private val FORM = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()

    lateinit var cookies: PersistentCookieJar
        private set

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(cookies)
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun init(context: Context) {
        cookies = PersistentCookieJar(SessionStore(context))
    }

    /** 表单 POST，返回文本。所有教务/一卡通接口统一走这里。 */
    fun postForm(url: String, params: Map<String, String>, referer: String? = null): String =
        send(Request.Builder().url(url).post(params.toFormBody()).apply {
            header("X-Requested-With", "XMLHttpRequest")
            header("User-Agent", UA)
            referer?.let { header("Referer", it) }
        }.build())

    fun get(url: String, referer: String? = null): String =
        send(Request.Builder().url(url).get().apply {
            header("User-Agent", UA)
            referer?.let { header("Referer", it) }
        }.build())

    private fun send(request: Request): String {
        val resp = try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            throw NetError.Unreachable(e)
        }
        resp.use {
            val text = it.body?.string().orEmpty()
            if (it.isSuccessful) {
                /**
                 * 会话过期时学校**不返 401**：302 跳到 CAS，最后 200 返回登录页 HTML。
                 * 如果原样返回，上层会拿登录页去解析，报出「数据格式不对」——
                 * 用户看到莫名其妙的话，实际只要重新登录。
                 * 所以在这里统一识别成 Unauthorized。
                 */
                if (looksLikeLoginPage(text)) throw NetError.Unauthorized(200)
                return text
            }
            if (it.code == 401 || it.code == 403) throw NetError.Unauthorized(it.code)
            throw NetError.Http(it.code, text.take(120))
        }
    }

    /**
     * 这段文本是不是统一身份认证的登录页。
     *
     * 判据：**必须是 HTML**（JSON 一律不算），且带 CAS 登录页的特征。
     * 先按首字符排除 JSON，成本为零，也不会误伤正常接口。
     */
    internal fun looksLikeLoginPage(text: String): Boolean {
        if (text.isEmpty()) return false
        val trimmed = text.trimStart()

        // ① HTML 形式的登录页（页面级请求会遇到）
        if (trimmed.startsWith("<")) {
            return trimmed.contains("统一身份认证") ||
                (trimmed.contains("authserver.gzucm.edu.cn") && trimmed.contains("execution"))
        }

        // ② JSON 形式的「没登录」（接口级请求会遇到）：
        //    {"code":-401,"message":"尚未登录，请先登录"}
        //    {"code":-401,"message":"对不起，您的帐号[x]已在别处登录，您已被迫退出。"}
        // 这类响应 HTTP 是 200，结构上也像正常的 JSON，
        // 不特意识别就会被上层当成「数据格式变了」。
        if (trimmed.startsWith("{") && trimmed.length < 4000) {
            if (trimmed.contains("\"-401\"") || trimmed.contains(":-401")) return true
            if (trimmed.contains("尚未登录") || trimmed.contains("已在别处登录")) return true
        }
        return false
    }

    const val UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private fun Map<String, String>.toFormBody(): RequestBody {
        val sb = StringBuilder()
        for ((k, v) in this) {
            if (sb.isNotEmpty()) sb.append('&')
            sb.append(java.net.URLEncoder.encode(k, "UTF-8"))
            sb.append('=')
            sb.append(java.net.URLEncoder.encode(v, "UTF-8"))
        }
        return sb.toString().toRequestBody(FORM)
    }
}

sealed class NetError(message: String) : Exception(message) {
    class Unreachable(cause: Throwable) : NetError("网络不可达：${cause.javaClass.simpleName}")
    class Unauthorized(code: Int) : NetError("登录已失效（HTTP $code）")
    /** code 要暴露出去了：界面按状态码区分「登录失效」和「服务器故障」 */
    class Http(val code: Int, body: String) : NetError("服务器返回 $code：$body")
    class Parse(what: String) : NetError("数据解析失败：$what")
}
