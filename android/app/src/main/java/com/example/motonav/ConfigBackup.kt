package com.example.motonav

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 版本：跟随 App 版本，见 MainActivity.kt 里的 APP_VERSION（v8.5.6 新增）
 *
 * 设置导出 / 导入（换手机搬家）：
 * - 白名单 SharedPreferences：motonav（地图风格/语音/圆屏/亮度/来电/开机品牌等）、keys（高德/天地图 key）、
 *   qweather（和风）、ui、ble，以及 track_sync 的仓库/分支/自动同步（**不含 token**）
 * - 不导 tracks（轨迹有自己的云同步「云端备份」）
 * - JSON：{"app":"MotoNav","format":1,"version":…,"time":…,"prefs":{文件名:{key:{"t":"b/i/l/f/s/ss","v":…}}}}
 */
object ConfigBackup {
    private const val MARK = "MotoNav"
    private val FILES = listOf("motonav", "keys", "qweather", "ui", "ble")
    private val SYNC_KEYS = listOf("repo", "branch", "default_branch", "auto")   // track_sync 只导这些，token 绝不导出

    fun exportJson(c: Context): String {
        val root = JSONObject()
        root.put("app", MARK)
        root.put("format", 1)
        root.put("version", APP_VERSION)
        root.put("time", System.currentTimeMillis())
        val prefsObj = JSONObject()
        for (name in FILES) prefsObj.put(name, dumpPrefs(c.getSharedPreferences(name, Context.MODE_PRIVATE), null))
        prefsObj.put("track_sync", dumpPrefs(c.getSharedPreferences("track_sync", Context.MODE_PRIVATE), SYNC_KEYS))
        root.put("prefs", prefsObj)
        return root.toString(2)
    }

    private fun dumpPrefs(sp: SharedPreferences, only: List<String>?): JSONObject {
        val o = JSONObject()
        for ((k, v) in sp.all) {
            if (only != null && !only.contains(k)) continue
            val e = JSONObject()
            when (v) {
                null -> continue
                is Boolean -> { e.put("t", "b"); e.put("v", v) }
                is Int -> { e.put("t", "i"); e.put("v", v) }
                is Long -> { e.put("t", "l"); e.put("v", v) }
                is Float -> { e.put("t", "f"); e.put("v", v.toDouble()) }
                is Set<*> -> { e.put("t", "ss"); e.put("v", JSONArray(v.toList())) }
                else -> { e.put("t", "s"); e.put("v", v.toString()) }
            }
            o.put(k, e)
        }
        return o
    }

    /** 导出到 cacheDir/exports/ 并返回文件（给分享用） */
    fun exportToFile(c: Context): File? = try {
        val dir = File(c.cacheDir, "exports").apply { mkdirs() }
        val f = File(dir, "MotoNav-config-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())}.json")
        f.writeText(exportJson(c), Charsets.UTF_8)
        f
    } catch (_: Exception) { null }

    /** 导入：校验标记后按类型写回各 prefs，返回导入条数；格式不对抛 IllegalArgumentException */
    fun importJson(c: Context, text: String): Int {
        val root = try { JSONObject(text) } catch (_: Exception) { throw IllegalArgumentException("文件不是 MotoNav 的配置文件") }
        if (root.optString("app") != MARK) throw IllegalArgumentException("文件不是 MotoNav 的配置文件")
        val prefsObj = root.optJSONObject("prefs") ?: return 0
        var n = 0
        for (name in FILES + "track_sync") {
            val obj = prefsObj.optJSONObject(name) ?: continue
            val ed = c.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            val it = obj.keys()
            while (it.hasNext()) {
                val k = it.next()
                if (name == "track_sync" && !SYNC_KEYS.contains(k)) continue   // 绝不导入 token
                val e = obj.optJSONObject(k) ?: continue
                when (e.optString("t")) {
                    "b" -> ed.putBoolean(k, e.optBoolean("v"))
                    "i" -> ed.putInt(k, e.optInt("v"))
                    "l" -> ed.putLong(k, e.optLong("v"))
                    "f" -> ed.putFloat(k, e.optDouble("v", 0.0).toFloat())
                    "ss" -> {
                        val a = e.optJSONArray("v") ?: JSONArray()
                        val s = HashSet<String>()
                        for (j in 0 until a.length()) s.add(a.optString(j))
                        ed.putStringSet(k, s)
                    }
                    else -> ed.putString(k, e.optString("v"))
                }
                n++
            }
            ed.apply()
        }
        return n
    }
}
