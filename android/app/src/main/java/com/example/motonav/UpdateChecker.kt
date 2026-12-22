package com.example.motonav

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 版本：跟随 App 版本，见 MainActivity.kt 里的 APP_VERSION（v8.5 新增）
 *
 * App 自更新（OTA）：直接拉 GitHub Release（HaodaWg/MotoNav 的最新 release），
 * 找到里面的 .apk 下载到 cacheDir/updates/，再交给系统安装器覆盖安装。
 * 注意：所有网络方法都是阻塞的，必须在后台线程调用。
 */
object UpdateChecker {
    const val REPO = "HaodaWg/MotoNav"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases"
    private const val API_LATEST = "https://api.github.com/repos/$REPO/releases/latest"

    class Release(
        val version: String,      // 去掉 v 前缀，比如 "8.5.1"
        val tag: String,          // 原始 tag，比如 "v8.5.1"
        val notes: String,        // release 正文（更新说明）
        val apkUrl: String,
        val apkName: String,
        val size: Long,
        val publishedAt: String
    )

    /** 拉最新 release；还没有 release 或没挂 APK 返回 null；网络/解析错误抛异常 */
    fun latest(): Release? {
        val conn = (URL(API_LATEST).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "MotoNav")
        }
        try {
            val code = conn.responseCode
            if (code == 404) return null          // 仓库还没发过 release
            if (code == 403) throw IllegalStateException("GitHub 限流或拒绝访问（HTTP 403），过一会儿再试")
            if (code != 200) throw IllegalStateException("GitHub 返回 HTTP $code")
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val o = JSONObject(body)
            val tag = o.optString("tag_name").ifEmpty { o.optString("name") }
            val assets = o.optJSONArray("assets")
            var apkUrl = ""
            var apkName = ""
            var size = 0L
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val name = a.optString("name")
                    val url = a.optString("browser_download_url")
                    if (!name.endsWith(".apk", ignoreCase = true) || !isTrusted(url)) continue
                    val better = apkUrl.isEmpty() || name.contains("MotoNav", ignoreCase = true)
                    if (better) { apkUrl = url; apkName = name; size = a.optLong("size") }
                    if (name.contains("MotoNav", ignoreCase = true)) break
                }
            }
            if (apkUrl.isEmpty()) return null     // 有 release 但没挂 APK
            return Release(
                version = tag.removePrefix("v").removePrefix("V"),
                tag = tag,
                notes = o.optString("body"),
                apkUrl = apkUrl,
                apkName = apkName,
                size = size,
                publishedAt = o.optString("published_at").take(10)
            )
        } finally {
            conn.disconnect()
        }
    }

    /** 版本号比较：remote 比 current 新返回 true（形如 "8.5.1"，容忍 v 前缀和 -beta 之类后缀） */
    fun isNewer(remote: String, current: String): Boolean {
        val a = parse(remote)
        val b = parse(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun parse(v: String): List<Int> =
        v.trim().removePrefix("v").removePrefix("V").split(Regex("[.\\-+]")).mapNotNull { p ->
            p.takeWhile { it.isDigit() }.toIntOrNull()
        }

    /** 只信任 https 的 GitHub 域名（release 下载会 302 到 objects.githubusercontent.com） */
    private fun isTrusted(url: String): Boolean {
        if (!url.startsWith("https://")) return false
        val host = try { URL(url).host.lowercase() } catch (_: Exception) { return false }
        return host == "github.com" || host == "githubusercontent.com" || host.endsWith(".githubusercontent.com")
    }

    /** 下载 APK 到 dest；onProgress 回调 0~100（在调用线程回调） */
    fun download(url: String, dest: File, onProgress: (Int) -> Unit): Boolean {
        if (!isTrusted(url)) throw IllegalArgumentException("下载地址不是 GitHub 的")
        dest.parentFile?.mkdirs()
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "MotoNav")
        }
        try {
            if (conn.responseCode != 200) throw IllegalStateException("下载返回 HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong
            var got = 0L
            var lastPct = -1
            conn.inputStream.use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        got += n
                        if (total > 0) {
                            val pct = (got * 100 / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                        }
                    }
                }
            }
            onProgress(100)
            return true
        } finally {
            conn.disconnect()
        }
    }
}
