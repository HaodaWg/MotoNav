package com.example.motonav

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.location.Location
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * 版本：跟随 App 版本，见 MainActivity.kt 里的 APP_VERSION（v8.4 新增）
 *
 * 骑行轨迹本地存储：
 * - 每条轨迹一个文件 filesDir/tracks/<id>.jsonl：第一行是 header（版本、id、开始时间），
 *   之后每行一个定位点 [t,lat,lng,ele,kmh,bearing,acc]，坐标是 WGS-84（手机 GPS 原生，GPX 也用这个）
 * - 摘要索引存在 SharedPreferences("tracks") 的 index 里（JSON 数组），列表页直接读它
 * - 漏网的 active / 孤儿文件在 TrackRecorder 启动时由 recoverOrphans() 恢复成“已恢复”轨迹
 */
class TrackPoint(
    val t: Long,        // 墙钟时间（毫秒），GPX 用
    val lat: Double,    // WGS-84
    val lng: Double,
    val ele: Double,
    val kmh: Float,
    val bearing: Float,
    val acc: Float
)

class TrackSummary(
    val id: String,
    val start: Long,
    val end: Long,
    val meters: Double,
    val maxKmh: Float,
    val points: Int,
    val recovered: Boolean
) {
    val durationMs: Long get() = (end - start).coerceAtLeast(0L)
    val durationSec: Int get() = (durationMs / 1000L).toInt()
    val avgKmh: Double get() = if (durationMs > 0) meters / (durationMs / 1000.0) * 3.6 else 0.0

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("start", start)
        put("end", end)
        put("meters", meters)
        put("maxKmh", maxKmh.toDouble())
        put("points", points)
        put("recovered", recovered)
    }

    companion object {
        fun fromJson(o: JSONObject) = TrackSummary(
            o.optString("id"), o.optLong("start"), o.optLong("end"),
            o.optDouble("meters", 0.0), o.optDouble("maxKmh", 0.0).toFloat(),
            o.optInt("points", 0), o.optBoolean("recovered", false)
        )
    }
}

object TrackStore {
    private const val DIR_NAME = "tracks"
    private const val PREFS = "tracks"
    private const val K_INDEX = "index"
    private const val K_AUTO = "auto"
    private const val K_ACTIVE = "active"
    private const val K_TOMB = "tombstones"       // v8.5.3 本地删除过的 id（云端不删，同步不会把它拉回来）
    const val MAX_TRACKS = 200
    const val MAX_BYTES = 30L * 1024 * 1024
    const val SEGMENT_GAP_MS = 30_000L

    // 丢弃无效轨迹的门槛（与 TrackRecorder 的保存门槛一致）
    const val MIN_SAVE_M = 200.0
    const val MIN_SAVE_SEC = 45
    const val MIN_SAVE_POINTS = 5

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun autoEnabled(c: Context): Boolean = prefs(c).getBoolean(K_AUTO, true)
    fun setAutoEnabled(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean(K_AUTO, on).apply()
    }

    fun activeId(c: Context): String = prefs(c).getString(K_ACTIVE, "").orEmpty()
    fun setActive(c: Context, id: String) {
        prefs(c).edit().putString(K_ACTIVE, id).commit()
    }

    fun dir(c: Context): File = File(c.filesDir, DIR_NAME).apply { mkdirs() }
    private fun trackFile(c: Context, id: String) = File(dir(c), "$id.jsonl")

    fun newId(startMs: Long): String =
        SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date(startMs))

    fun listSummaries(c: Context): List<TrackSummary> {
        val out = ArrayList<TrackSummary>()
        try {
            val a = JSONArray(prefs(c).getString(K_INDEX, "[]"))
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { out.add(TrackSummary.fromJson(it)) }
        } catch (_: Exception) { }
        out.sortByDescending { it.start }
        return out
    }

    private fun saveIndex(c: Context, list: List<TrackSummary>) {
        val a = JSONArray()
        for (s in list) a.put(s.toJson())
        prefs(c).edit().putString(K_INDEX, a.toString()).commit()
    }

    fun addSummary(c: Context, s: TrackSummary) {
        val list = listSummaries(c).filter { it.id != s.id }.toMutableList()
        list.add(s)
        list.sortByDescending { it.start }
        saveIndex(c, list)
    }

    fun delete(c: Context, id: String, tombstone: Boolean = true) {
        try { trackFile(c, id).delete() } catch (_: Exception) { }
        saveIndex(c, listSummaries(c).filter { it.id != id })
        if (tombstone) TrackStore.tombstone(c, id)     // v8.5.3 本地删除只记一笔，云端不删
    }

    // ---------------- v8.5.3 云端同步配合 ----------------

    /** 本地删除过的轨迹 id（云端还在；自动同步不会把它们重新拉回来，「从云端恢复」时清空） */
    fun tombstones(c: Context): Set<String> {
        val out = HashSet<String>()
        try {
            val a = JSONArray(prefs(c).getString(K_TOMB, "[]"))
            for (i in 0 until a.length()) {
                val s = a.optString(i)
                if (s.isNotEmpty()) out.add(s)
            }
        } catch (_: Exception) { }
        return out
    }

    fun tombstone(c: Context, id: String) {
        if (id.isEmpty()) return
        val s = tombstones(c).toMutableSet()
        if (s.add(id)) prefs(c).edit().putString(K_TOMB, JSONArray(s.toList()).toString()).apply()
    }

    fun clearTombstones(c: Context) {
        prefs(c).edit().putString(K_TOMB, "[]").apply()
    }

    /** 把从云端下载的轨迹文件内容存成本地轨迹：写临时文件 → 校验解析 → 改名为正式文件 → 重算摘要入库 */
    fun importTrackFile(c: Context, id: String, bytes: ByteArray): TrackSummary? {
        if (id.isEmpty() || bytes.isEmpty()) return null
        val pts = ArrayList<TrackPoint>()
        try {
            String(bytes, Charsets.UTF_8).split('\n').forEach { line -> parsePoint(line)?.let { pts.add(it) } }
        } catch (_: Exception) { return null }
        if (pts.size < 2) return null
        val tmp = File(dir(c), "$id.jsonl.tmp")
        val f = trackFile(c, id)
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(f)) {
                try { f.delete() } catch (_: Exception) { }
                if (!tmp.renameTo(f)) { try { tmp.delete() } catch (_: Exception) { }; return null }
            }
        } catch (_: Exception) {
            try { tmp.delete() } catch (_: Exception) { }
            return null
        }
        val s = summarize(id, pts, recovered = false)
        addSummary(c, s)
        return s
    }

    /** 超过条数 / 总大小上限时删最旧的（不会删正在录的） */
    fun prune(c: Context) {
        val active = activeId(c)
        val list = listSummaries(c).toMutableList()
        var total = 0L
        for (s in list) total += trackFile(c, s.id).length()
        var changed = false
        while (list.size > MAX_TRACKS || (total > MAX_BYTES && list.size > 1)) {
            val victim = list.lastOrNull { it.id != active } ?: break
            val len = trackFile(c, victim.id).length()
            try { trackFile(c, victim.id).delete() } catch (_: Exception) { }
            tombstone(c, victim.id)                    // v8.5.3 清掉的旧轨迹别被同步再拉回来
            total -= len
            list.remove(victim)
            changed = true
        }
        if (changed) saveIndex(c, list)
    }

    // ---------------- 写入 ----------------

    class Writer(private val file: File) {
        private val out = file.bufferedWriter(Charsets.UTF_8)
        private var closed = false

        fun append(p: TrackPoint) {
            if (closed) return
            out.write("[${p.t},${p.lat},${p.lng},${p.ele},${p.kmh},${p.bearing},${p.acc}]")
            out.newLine()
            out.flush()
        }

        fun close() {
            if (closed) return
            closed = true
            try { out.close() } catch (_: Exception) { }
        }
    }

    fun openWriter(c: Context, id: String, startMs: Long): Writer {
        val f = trackFile(c, id)
        f.bufferedWriter(Charsets.UTF_8).use { w ->
            w.write(JSONObject().put("v", 1).put("id", id).put("start", startMs).toString())
            w.newLine()
        }
        return Writer(f)
    }

    /** 只保留前 keepLines 行（含 header），用来截掉轨迹末尾自动停车等待的尾巴 */
    fun keepLines(c: Context, id: String, keepLines: Int) {
        val f = trackFile(c, id)
        try {
            val lines = f.readLines(Charsets.UTF_8)
            if (lines.size <= keepLines) return
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.bufferedWriter(Charsets.UTF_8).use { w ->
                for (i in 0 until keepLines) {
                    w.write(lines[i])
                    w.newLine()
                }
            }
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
        } catch (_: Exception) { }
    }

    // ---------------- 读取 ----------------

    private fun parsePoint(line: String): TrackPoint? {
        val s = line.trim()
        if (!s.startsWith("[")) return null
        val end = s.lastIndexOf(']')
        if (end <= 1) return null
        val p = s.substring(1, end).split(',')
        if (p.size < 7) return null
        return try {
            TrackPoint(
                t = p[0].trim().toLong(),
                lat = p[1].trim().toDouble(),
                lng = p[2].trim().toDouble(),
                ele = p[3].trim().toDouble(),
                kmh = p[4].trim().toFloat(),
                bearing = p[5].trim().toFloat(),
                acc = p[6].trim().toFloat()
            )
        } catch (_: Exception) { null }
    }

    fun loadPoints(c: Context, id: String): List<TrackPoint> {
        val out = ArrayList<TrackPoint>()
        val f = trackFile(c, id)
        if (!f.exists()) return out
        try {
            f.forEachLine(Charsets.UTF_8) { line -> parsePoint(line)?.let { out.add(it) } }
        } catch (_: Exception) { }
        return out
    }

    private fun distM(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = FloatArray(1)
        Location.distanceBetween(lat1, lng1, lat2, lng2, r)
        return r[0].toDouble()
    }

    fun summarize(id: String, pts: List<TrackPoint>, recovered: Boolean): TrackSummary {
        var meters = 0.0
        var maxKmh = 0f
        for (i in 1 until pts.size) {
            val a = pts[i - 1]
            val b = pts[i]
            if (b.t - a.t in 0..SEGMENT_GAP_MS) {
                val d = distM(a.lat, a.lng, b.lat, b.lng)
                if (d in 3.0..300.0) meters += d
            }
        }
        for (p in pts) if (p.kmh in 1f..250f && p.kmh > maxKmh) maxKmh = p.kmh
        val start = pts.first().t
        val end = pts.last().t
        return TrackSummary(id, start, end.coerceAtLeast(start), meters, maxKmh, pts.size, recovered)
    }

    /** 启动时调用：上次没正常结束（崩溃/强杀）留下的文件，算出摘要并标成“已恢复” */
    fun recoverOrphans(c: Context) {
        val base = listSummaries(c).toMutableList()
        val known = base.map { it.id }.toHashSet()
        val files = try {
            dir(c).listFiles { f -> f.isFile && f.name.endsWith(".jsonl") } ?: emptyArray()
        } catch (_: Exception) { emptyArray() }
        var changed = false
        for (f in files) {
            val id = f.name.removeSuffix(".jsonl")
            if (known.contains(id)) continue
            val pts = ArrayList<TrackPoint>()
            try {
                f.forEachLine(Charsets.UTF_8) { line -> parsePoint(line)?.let { pts.add(it) } }
            } catch (_: Exception) { }
            if (pts.size < 2) {
                try { f.delete() } catch (_: Exception) { }
                changed = true
                continue
            }
            val s = summarize(id, pts, recovered = true)
            if (s.meters >= MIN_SAVE_M && s.durationSec >= MIN_SAVE_SEC && s.points >= MIN_SAVE_POINTS) {
                base.add(s)
            } else {
                try { f.delete() } catch (_: Exception) { }
            }
            changed = true
        }
        if (changed) {
            base.sortByDescending { it.start }
            saveIndex(c, base)
        }
        if (activeId(c).isNotEmpty()) prefs(c).edit().remove(K_ACTIVE).commit()
    }

    // ---------------- GPX 导出 / 分享 ----------------

    private fun isoUtc(ms: Long): String {
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return f.format(Date(ms))
    }

    fun buildGpx(s: TrackSummary, pts: List<TrackPoint>): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"MotoNav\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        val name = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(s.start))
        sb.append("  <trk>\n    <name>MotoNav 骑行 $name</name>\n    <type>cycling</type>\n")
        var prevT = Long.MIN_VALUE
        var open = false
        for (p in pts) {
            if (!open || prevT == Long.MIN_VALUE || p.t - prevT > SEGMENT_GAP_MS) {
                if (open) sb.append("    </trkseg>\n")
                sb.append("    <trkseg>\n")
                open = true
            }
            sb.append("      <trkpt lat=\"").append(String.format(Locale.US, "%.6f", p.lat))
            sb.append("\" lon=\"").append(String.format(Locale.US, "%.6f", p.lng)).append("\">")
            sb.append("<ele>").append(String.format(Locale.US, "%.1f", p.ele)).append("</ele>")
            sb.append("<time>").append(isoUtc(p.t)).append("</time>")
            sb.append("</trkpt>\n")
            prevT = p.t
        }
        if (open) sb.append("    </trkseg>\n")
        sb.append("  </trk>\n</gpx>\n")
        return sb.toString()
    }

    fun exportGpx(c: Context, id: String): File? {
        val s = listSummaries(c).firstOrNull { it.id == id } ?: return null
        val pts = loadPoints(c, id)
        if (pts.isEmpty()) return null
        return try {
            val outDir = File(c.cacheDir, "exports").apply { mkdirs() }
            val f = File(outDir, "MotoNav_$id.gpx")
            f.writeText(buildGpx(s, pts), Charsets.UTF_8)
            f
        } catch (_: Exception) { null }
    }

    fun shareIntent(c: Context, id: String): Intent? {
        val f = exportGpx(c, id) ?: return null
        val uri = try {
            FileProvider.getUriForFile(c, c.packageName + ".tracks", f)
        } catch (_: Exception) { return null }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/gpx+xml"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "MotoNav 骑行轨迹 $id")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "分享 GPX 轨迹").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (c !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return chooser
    }

    /** 摘要行文字：12.3 公里 · 25 分钟 · 均速 29.5 km/h · 最高 78 km/h */
    fun summaryLine(s: TrackSummary): String {
        val avg = String.format(Locale.US, "%.1f", s.avgKmh)
        return "${NavStyle.distText(s.meters.roundToInt())} · ${NavStyle.durText(s.durationSec)} · 均速 $avg km/h · 最高 ${s.maxKmh.roundToInt()} km/h"
    }
}
