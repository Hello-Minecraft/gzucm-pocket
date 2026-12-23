package com.gzucm.pocket.core

import com.gzucm.pocket.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * 通用通知配置的 HTTP 客户端：`GET {CLASSPLAN_BASE}/notice`。
 *
 * 完全照 [ClassSyncApi] 的写法：
 * - 读同一个 `BuildConfig.CLASSPLAN_BASE`（2026-12-23 起 `/notice` 就挂在这个云函数上）
 * - 带同一个 `X-App-Token`（`WEATHER_APP_TOKEN`）
 * - **独立 OkHttp、无 cookieJar**：不把学校 cookie 发给自己的 FC
 * - 短超时（连接 5s / 读 8s）：后台行为，卡住不如早点失败
 * - 失败一律返回 [Result.Failed]，不抛异常
 * - `CLASSPLAN_BASE` 为空（别人 clone 下来没配）时 [enabled] = false，安静禁用、只用本地兜底
 */
class NoticeApi(
    private val base: String = BuildConfig.CLASSPLAN_BASE,
    private val appToken: String = BuildConfig.WEATHER_APP_TOKEN,
    private val client: OkHttpClient = DefaultClient,
) {

    /** 没配 FC 地址时整块功能不出现，而不是每次都失败一次 */
    val enabled: Boolean get() = base.isNotBlank()

    sealed class Result<out T> {
        data class Ok<out T>(val value: T) : Result<T>()
        data class Failed(val message: String = "") : Result<Nothing>()
    }

    /**
     * 拉一次通知配置。成功返回 **config 对象的原始 JSON 文本**（不含外层 `ok` 包装），
     * 交给 [NoticeCenter.storeFetchedConfig] 解析落库。
     */
    suspend fun fetch(): Result<String> = withContext(Dispatchers.IO) {
        if (!enabled) return@withContext Result.Failed("通知服务还没配置")
        val request = Request.Builder()
            .url(base.trimEnd('/') + "/notice")
            .get()
            .apply {
                if (appToken.isNotBlank()) header("X-App-Token", appToken)
            }
            .build()

        val resp = try {
            client.newCall(request).execute()
        } catch (e: SocketTimeoutException) {
            return@withContext Result.Failed("连接通知服务超时")
        } catch (e: IOException) {
            return@withContext Result.Failed("网络不通")
        }

        resp.use { r ->
            val text = r.body?.string().orEmpty()
            val obj = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
                ?: return@withContext Result.Failed("服务返回的不是 JSON（HTTP ${r.code}）")
            if (!r.isSuccessful) {
                return@withContext Result.Failed(obj.strOrNull("message") ?: "服务器返回 ${r.code}")
            }
            val ok = runCatching { obj["ok"]?.jsonPrimitive?.booleanOrNull == true }.getOrDefault(false)
            if (!ok) {
                return@withContext Result.Failed(obj.strOrNull("message") ?: "服务端拒绝了这次请求")
            }
            val config = obj["config"] as? JsonObject
                ?: return@withContext Result.Failed("服务端没返回通知配置")
            Result.Ok(config.toString())
        }
    }

    private fun JsonObject.strOrNull(name: String): String? =
        runCatching { this[name]?.jsonPrimitive?.contentOrNull }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }

    private companion object {
        val DefaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .writeTimeout(8, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }
    }
}
