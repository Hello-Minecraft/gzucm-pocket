package com.gzucm.pocket.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/*
 * 通用通知 + 经典等级考期次（云端下发，2026-12-23 定）。
 *
 * 云端是同一个 classplan 云函数：`GET /classplan/notice`（或班级日程同步
 * `/classplan/index` 带 `withNotice: true` 便车带回），配置整份放 OSS
 * `notice/v1/config.json`。格式见 `serverless/classplan/README.md` 第 6 节。
 *
 * 这个文件**没有 Android / 网络依赖**（只用到 kotlinx.serialization 与
 * java.time），解析、过滤、挑选、每日门控全是纯函数，能在普通 JVM 单测里跑。
 * 落盘在 SessionStore，网络在 NoticeApi，UI 在 RootScreen / TodayScreen。
 *
 * ## 解析口径：坏的丢一条，不坏一整块
 *
 * 服务端只做结构校验，条目字段由这里过滤：缺 id、缺时间、时间倒挂、
 * 未知 placement、未知 action 类型、外链不在白名单、id 含非法字符……一律
 * **丢弃那一条**（或那一个 action），其余照常生效。所有字段都有缺省值，
 * 未知字段忽略 —— 以后云端加字段，老版本 App 不会崩。
 */

// ── 校验后的领域模型 ──────────────────────────────────────────────

/** 展示形态：目前只做居中弹窗和今日页顶部滚动横幅两种 */
enum class NoticePlacement { DIALOG, BANNER }

/** 配色档位：info 普通 / warn 警示（只影响正文配色） */
enum class NoticeSeverity { INFO, WARN }

/** `OPEN_PAGE` 能跳的 App 内页面 */
enum class NoticePage { GRADES, LEVEL, POWER, TODAY }

/** 点一个通知按钮会发生什么 */
sealed class NoticeTarget {
    /** 内置浏览器打开一个白名单内的 http/https 链接 */
    data class OpenUrl(val url: String) : NoticeTarget()

    /** 跳到 App 内某个页面 */
    data class OpenPage(val page: NoticePage) : NoticeTarget()

    /** 「不再提醒」：记下 `id:revision`，同一条不再弹 */
    object Dismiss : NoticeTarget()
}

data class NoticeAction(val label: String, val target: NoticeTarget)

/**
 * 一条校验通过的通用通知。
 *
 * @property id 通知 id（字母数字 `._-`，≤64）
 * @property revision 同 id 下的修订号；「已关闭」按 `id:revision` 记，
 *   revision 变了会重新提醒
 * @property placement 弹窗 / 横幅
 * @property startMs 生效起点（含），epoch ms
 * @property endMs 生效终点（不含），epoch ms
 * @property priority 同时多条时取最大；同 priority 按 id 升序（稳定）
 * @property dismissible 是否允许「不再提醒」；false 时解析阶段就把 DISMISS 动作丢掉了
 * @property campus 空集合 = 不限学段
 * @property actions 已按白名单过滤过的动作
 */
data class NoticeItem(
    val id: String,
    val revision: Int,
    val title: String,
    val body: String,
    val placement: NoticePlacement,
    val severity: NoticeSeverity,
    val startMs: Long,
    val endMs: Long,
    val priority: Int = 0,
    val dismissible: Boolean = true,
    val minVersionCode: Int = 0,
    val maxVersionCode: Int = 0,
    val campus: Set<Campus> = emptySet(),
    val actions: List<NoticeAction> = emptyList(),
) {
    /** 「已关闭」集合里存的值：`id:revision` */
    val key: String get() = "$id:$revision"

    /** 生效窗口：含起不含止 */
    fun isActiveAt(nowMs: Long): Boolean = nowMs >= startMs && nowMs < endMs

    /** 版本范围：0 / 负数 = 不限 */
    fun matchesVersion(versionCode: Int): Boolean {
        if (minVersionCode > 0 && versionCode < minVersionCode) return false
        if (maxVersionCode > 0 && versionCode > maxVersionCode) return false
        return true
    }

    /** 学段是否命中：没配 = 所有学段 */
    fun matchesCampus(campus: Campus): Boolean = this.campus.isEmpty() || campus in this.campus

    /** 此刻是否该展示（时间窗 + 版本 + 学段） */
    fun isEligible(nowMs: Long, versionCode: Int, campus: Campus): Boolean =
        isActiveAt(nowMs) && matchesVersion(versionCode) && matchesCampus(campus)

    /** 非 DISMISS 的第一个动作：横幅点击 / 弹窗主按钮用 */
    val primaryAction: NoticeAction? get() = actions.firstOrNull { it.target !is NoticeTarget.Dismiss }

    /** 今日页横幅文案：标题 + 正文压成一行（换行换空格）；跑马灯自动滚动 */
    val bannerText: String
        get() {
            val oneLineBody = body.replace("\r\n", "\n").replace('\r', '\n').replace('\n', ' ').trim()
            return when {
                title.isNotBlank() && oneLineBody.isNotBlank() -> "$title：$oneLineBody"
                title.isNotBlank() -> title
                else -> oneLineBody
            }
        }
}

/** 一整份校验后的云端配置（notices + 考级期次） */
data class NoticeConfig(
    val schema: Int = 1,
    val revision: Int = 0,
    val notices: List<NoticeItem> = emptyList(),
    val exams: List<ClassicExamSession> = emptyList(),
) {
    /**
     * 此刻该弹的 dialog（最多一条）：`placement == dialog`、在时间窗内、
     * 版本 / 学段命中、没被永久关闭（[dismissed]）、本运行期内也没被关过（[hiddenThisSession]）。
     * 多条候选时 priority 大者优先，同 priority 按 id 升序。
     */
    fun pickDialog(
        nowMs: Long,
        versionCode: Int,
        campus: Campus,
        dismissed: Set<String> = emptySet(),
        hiddenThisSession: Set<String> = emptySet(),
    ): NoticeItem? = notices
        .asSequence()
        .filter { it.placement == NoticePlacement.DIALOG }
        .filter { it.isEligible(nowMs, versionCode, campus) }
        .filter { it.key !in dismissed && it.key !in hiddenThisSession }
        .sortedWith(compareByDescending<NoticeItem> { it.priority }.thenBy { it.id })
        .firstOrNull()

    /**
     * 此刻该显示的 TodayScreen 横幅（最多一条）：最高优先级的有效 banner。
     * 「不再提醒」只针对弹窗，不影响横幅（窗口过期自然消失）。
     */
    fun pickBanner(
        nowMs: Long,
        versionCode: Int,
        campus: Campus,
    ): NoticeItem? = notices
        .asSequence()
        .filter { it.placement == NoticePlacement.BANNER }
        .filter { it.isEligible(nowMs, versionCode, campus) }
        .sortedWith(compareByDescending<NoticeItem> { it.priority }.thenBy { it.id })
        .firstOrNull()

    companion object {
        val Empty = NoticeConfig()
    }
}

// ── 解析 + 过滤 ───────────────────────────────────────────────────

object NoticeParser {

    /** 解析器只用来把文本读成 JsonElement；字段解析全部手写，坏一条不影响别的 */
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    /** 通知 id：字母数字和 `._-`，1~64 字符（要拼进逗号分隔的「已关闭」存储，不能含逗号冒号） */
    private val ID_RE = Regex("^[A-Za-z0-9._-]{1,64}$")

    /**
     * 解析整份 config 文本。不是 JSON 对象返回 null；对象里的坏条目被丢弃。
     * （`{"schema":1,"revision":0,"notices":[],"exams":[]}` 是合法配置，返回非空。）
     */
    fun parseConfig(raw: String): NoticeConfig? {
        val el = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return null
        return parseConfigElement(el)
    }

    fun parseConfigElement(el: JsonElement): NoticeConfig? {
        val obj = el as? JsonObject ?: return null
        val notices = (obj["notices"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.let { o -> parseNotice(o) } }
            .distinctBy { it.id }
        val exams = (obj["exams"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.let { o -> parseExam(o) } }
        return NoticeConfig(
            schema = obj.intOr("schema", 1),
            revision = obj.intOr("revision", 0),
            notices = notices,
            exams = exams,
        )
    }

    /** 解析一条通知；任何一项硬要求不满足都返回 null（调用方丢弃） */
    fun parseNotice(obj: JsonObject): NoticeItem? {
        val id = obj.str("id").trim()
        if (!ID_RE.matches(id)) return null
        val revision = obj.intOr("revision", 0)
        val title = obj.str("title").trim()
        val body = obj.str("body").trim()
        if (title.isEmpty() && body.isEmpty()) return null
        val placement = when (obj.str("placement").trim().lowercase()) {
            "dialog" -> NoticePlacement.DIALOG
            "banner" -> NoticePlacement.BANNER
            else -> return null
        }
        val startMs = parseTime(obj["startAt"]) ?: return null
        val endMs = parseTime(obj["endAt"]) ?: return null
        if (endMs <= startMs) return null
        val severity = if (obj.str("severity").trim().equals("warn", ignoreCase = true)) {
            NoticeSeverity.WARN
        } else {
            NoticeSeverity.INFO
        }
        val dismissible = obj.bool("dismissible", true)
        val actions = (obj["actions"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.let { a -> parseAction(a, dismissible) } }
        return NoticeItem(
            id = id,
            revision = revision,
            title = title,
            body = body,
            placement = placement,
            severity = severity,
            startMs = startMs,
            endMs = endMs,
            priority = obj.intOr("priority", 0),
            dismissible = dismissible,
            minVersionCode = obj.intOr("minVersionCode", 0).coerceAtLeast(0),
            maxVersionCode = obj.intOr("maxVersionCode", 0).coerceAtLeast(0),
            campus = parseAudience(obj["audience"]),
            actions = actions,
        )
    }

    /**
     * 解析一条考级期次。缺 id / periodName、时间解析失败、结束不晚于开始、
     * queryUrl 不在白名单 → null（丢弃）。
     */
    fun parseExam(obj: JsonObject): ClassicExamSession? {
        val id = obj.str("id").trim()
        if (id.isEmpty()) return null
        val periodName = obj.str("periodName").trim()
        if (periodName.isEmpty()) return null
        val opensMs = parseTime(obj["opensAt"]) ?: return null
        val closesMs = parseTime(obj["closesAt"]) ?: return null
        if (closesMs <= opensMs) return null
        val url = obj.str("queryUrl").trim()
        if (!ServiceHosts.isAllowedServiceUrl(url)) return null
        // 落回内置模型：ClassicExamSession 的时间是「北京时间的本地字面值」，
        // 所以先把 epoch ms 换算成北京时区的 LocalDateTime，startMs / endMs 才和远端完全一致
        val opensAt = Instant.ofEpochMilli(opensMs).atZone(ClassicExam.ZONE).toLocalDateTime()
        val closesAt = Instant.ofEpochMilli(closesMs).atZone(ClassicExam.ZONE).toLocalDateTime()
        val windowText = obj.str("queryWindowText").trim()
            .ifEmpty { defaultWindowText(opensAt, closesAt) }
        return ClassicExamSession(
            id = id,
            periodName = periodName,
            opensAt = opensAt,
            closesAt = closesAt,
            queryUrl = url,
            queryWindowText = windowText,
            closingNote = obj.str("closingNote").trim(),
            desktopMode = obj.bool("desktopMode", true),
        )
    }

    /**
     * 解析时间：带时区偏移的 ISO-8601（`2026-12-30T09:00:00+08:00` / `...Z`）或 epoch 毫秒。
     * 不带偏移的本地时间按北京时间理解（和 [ClassicExam] 内置期次口径一致）。解析失败 null。
     */
    fun parseTime(el: JsonElement?): Long? {
        val p = el as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        val raw = p.content.trim()
        if (raw.isEmpty()) return null
        // 数字（或纯数字字符串）当 epoch ms
        p.longOrNull?.let { return it }
        p.doubleOrNull?.let { return it.toLong() }
        runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()?.let { return it }
        runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()?.let { return it }
        runCatching {
            LocalDateTime.parse(raw).atZone(ClassicExam.ZONE).toInstant().toEpochMilli()
        }.getOrNull()?.let { return it }
        return null
    }

    private fun parseAction(obj: JsonObject, dismissible: Boolean): NoticeAction? {
        val label = obj.str("label").trim()
        if (label.isEmpty()) return null
        val type = obj.str("type").trim().uppercase()
        val target = obj.str("target").trim()
        val dest: NoticeTarget = when (type) {
            "OPEN_URL" ->
                if (ServiceHosts.isAllowedServiceUrl(target)) NoticeTarget.OpenUrl(target) else return null
            "OPEN_PAGE" -> when (target.lowercase()) {
                "grades" -> NoticeTarget.OpenPage(NoticePage.GRADES)
                "level" -> NoticeTarget.OpenPage(NoticePage.LEVEL)
                "power" -> NoticeTarget.OpenPage(NoticePage.POWER)
                "today" -> NoticeTarget.OpenPage(NoticePage.TODAY)
                else -> return null
            }
            // dismissible=false 的通知：不允许「不再提醒」，配置里写了也丢掉
            "DISMISS" -> if (dismissible) NoticeTarget.Dismiss else return null
            else -> return null
        }
        return NoticeAction(label, dest)
    }

    /** `audience.campus`：认 UNDERGRAD / GRADUATE（不区分大小写）；认不出的值忽略，全空 = 不限 */
    private fun parseAudience(el: JsonElement?): Set<Campus> {
        val list = ((el as? JsonObject)?.get("campus") as? JsonArray) ?: return emptySet()
        val out = LinkedHashSet<Campus>()
        for (e in list) {
            val p = e as? JsonPrimitive ?: continue
            if (p is JsonNull) continue
            when (p.contentOrNull?.trim()?.uppercase()) {
                "UNDERGRAD" -> out += Campus.UNDERGRAD
                "GRADUATE" -> out += Campus.GRADUATE
            }
        }
        return out
    }

    /** `queryWindowText` 缺省时按北京时间自动拼，如「12月22日 16:00 — 1月4日 10:00」 */
    internal fun defaultWindowText(opensAt: LocalDateTime, closesAt: LocalDateTime): String {
        fun fmt(t: LocalDateTime) =
            "${t.monthValue}月${t.dayOfMonth}日 ${"%02d:%02d".format(t.hour, t.minute)}"
        return "${fmt(opensAt)} — ${fmt(closesAt)}"
    }

    private fun JsonObject.str(name: String): String {
        val p = this[name] as? JsonPrimitive ?: return ""
        if (p is JsonNull) return ""
        return p.contentOrNull ?: ""
    }

    private fun JsonObject.intOr(name: String, default: Int): Int {
        val p = this[name] as? JsonPrimitive ?: return default
        if (p is JsonNull) return default
        p.intOrNull?.let { return it }
        return p.contentOrNull?.trim()?.toIntOrNull() ?: default
    }

    private fun JsonObject.bool(name: String, default: Boolean): Boolean {
        val p = this[name] as? JsonPrimitive ?: return default
        if (p is JsonNull) return default
        p.booleanOrNull?.let { return it }
        return when (p.contentOrNull?.trim()?.lowercase()) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> default
        }
    }

    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
}

// ── 存储 + 每日门控（纯函数，可单测） ─────────────────────────────

/**
 * 通知配置的落盘与「每天最多拉一次」门控。
 *
 * 存储键都在 [SessionStore]：`noticeConfigJson`（最后一次成功的 config 原文）、
 * `noticeFetchedAt`（最近一次成功时间，单独拉和便车都会写）、`noticeAttemptAt`
 * （最近一次单独拉失败的时间，用于冷却）、`noticeDismissed`（已点「不再提醒」的
 * `id:revision` 集合）。
 */
object NoticeCenter {

    /** 单独拉 `/notice` 失败后的冷却：10 分钟内不再重试，免得每次进页面都打一次 */
    const val RETRY_COOLDOWN_MS: Long = 10 * 60_000L

    /**
     * 现在要不要单独调 `/notice`。
     *
     * 1. 今天（[zone] 本地自然日）已经成功拉过 → **不要**（无论成功来自单独拉还是
     *    班级日程便车，都会写 [SessionStore.noticeFetchedAt]）
     * 2. 上次成功之后有过一次失败的单独拉取，且距那次还不到 [cooldownMs] → 不要
     * 3. 其他（从没成功 / 上次是昨天或更早 / 跨了午夜 / 冷却已过）→ 要
     *
     * 失败不写 `noticeFetchedAt`，所以失败后的下一轮（冷却外）还会重试。
     */
    fun shouldFetchNotice(
        lastFetchedAt: Long,
        lastAttemptAt: Long,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
        cooldownMs: Long = RETRY_COOLDOWN_MS,
    ): Boolean {
        if (PowerAlert.isSameLocalDay(lastFetchedAt, now, zone)) return false
        if (lastAttemptAt > lastFetchedAt && now >= lastAttemptAt && now - lastAttemptAt < cooldownMs) {
            return false
        }
        return true
    }

    /**
     * 解析并落库一份**成功**拿到的配置（`/notice` 单独拉和 `index` 便车共用）。
     *
     * 解析失败返回 null 且**一个字节都不改**（不覆盖旧缓存、不更新 fetchedAt）——
     * 脏配置不能把上一份好配置和「今天已拉过」的标记冲掉。
     */
    fun storeFetchedConfig(store: SessionStore, rawConfigJson: String, now: Long): NoticeConfig? {
        val cfg = NoticeParser.parseConfig(rawConfigJson) ?: return null
        store.noticeConfigJson = rawConfigJson
        store.noticeFetchedAt = now
        return cfg
    }

    /** 启动时从缓存恢复；没有缓存或缓存坏了返回空配置（离线也能用上次的） */
    fun loadCachedConfig(store: SessionStore): NoticeConfig {
        val raw = store.noticeConfigJson ?: return NoticeConfig.Empty
        return NoticeParser.parseConfig(raw) ?: NoticeConfig.Empty
    }

    /** 记一次单独拉取失败：只写 `noticeAttemptAt` 用于冷却，不动 `noticeFetchedAt` */
    fun recordFetchFailure(store: SessionStore, now: Long) {
        store.noticeAttemptAt = now
    }
}
