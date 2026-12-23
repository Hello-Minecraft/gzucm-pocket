package com.gzucm.pocket.core

import java.net.URI

/**
 * 内置浏览器 / 通知外链共用的域名白名单。
 *
 * 2026-12-23 从 `ui/workbench/CampusWebSheet.kt` 抽到 core：云函数下发的
 * `OPEN_URL` 通知动作要在解析层（core，可单测）就过滤掉不合规的链接，
 * 白名单只能有一份 —— 两边各写一份迟早会漂移（一处放行了另一处没放行）。
 * `CampusWebSheet.kt` 里原来的同名函数保留为薄转发，调用方和旧测试不用动。
 *
 * 两条规则都必须**带点的后缀匹配**：直接 `endsWith("gzucm.edu.cn")` 会连
 * `notgzucm.edu.cn`、`evil-gzucm.edu.cn` 一起放行，仿冒一个统一身份认证页 /
 * 成绩查询登录页就能把学号密码或考生账号骗走。
 */
object ServiceHosts {

    /** 是不是校内域名 */
    fun isCampusHost(host: String): Boolean =
        host == "gzucm.edu.cn" || host.endsWith(".gzucm.edu.cn")

    /**
     * 是不是国家中医药考试认证相关域名：
     * - 考生服务平台：`zyjdbm.oumakspt.com:9200`（成绩查询登录页所在）
     * - 官网中国中医药考试认证网：`www.tcmtest.org.cn`
     *
     * 大小写先归一：Uri.host 不保证全小写。
     */
    fun isExamHost(host: String): Boolean {
        val h = host.lowercase()
        return h == "tcmtest.org.cn" || h.endsWith(".tcmtest.org.cn") ||
            h == "oumakspt.com" || h.endsWith(".oumakspt.com")
    }

    /** 内置浏览器允许访问的域名：校内 + 国家考试认证相关。其它域名一律不放 */
    fun isAllowedServiceHost(host: String): Boolean {
        val h = host.lowercase()
        return isCampusHost(h) || isExamHost(h)
    }

    /**
     * 通知动作 `OPEN_URL` 的链接校验：**http/https + 有 host + host 在白名单内**。
     *
     * 额外拦掉带空白字符的串（URI 解析会失败或藏换行）和没有 host 的畸形地址；
     * `https://evil.com@gzucm.edu.cn` 的 host 仍是 gzucm.edu.cn（放行，访问的确实是校内），
     * `https://gzucm.edu.cn@evil.com` 的 host 是 evil.com（拦下）。
     */
    fun isAllowedServiceUrl(raw: String): Boolean {
        val s = raw.trim()
        if (s.isEmpty() || s.any { it.isWhitespace() }) return false
        val uri = runCatching { URI(s) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host ?: return false
        return isAllowedServiceHost(host)
    }
}
