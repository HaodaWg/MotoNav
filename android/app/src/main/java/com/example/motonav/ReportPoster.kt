package com.example.motonav

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 版本：跟随 App 版本，见 MainActivity.kt 里的 APP_VERSION（v8.5.7 新增）
 *
 * 骑行报告海报：纯 Canvas 画一张竖版 1080×1440 的图片（标题、核心数字、分布柱状图、单次最长缩略图、新成就），
 * 存到 cacheDir/exports/ 后用 FileProvider + ACTION_SEND 分享（和 GPX / 配置备份同一套路）
 */
object ReportPoster {
    private const val W = 1080
    private const val H = 1440

    /** 渲染海报；该周期没有骑行记录时返回 null */
    fun render(c: Context, year: Int, month: Int, all: List<TrackSummary>): Bitmap? {
        val isMonth = month >= 0
        val cal = Calendar.getInstance()
        fun yOf(ms: Long): Int { cal.timeInMillis = ms; return cal.get(Calendar.YEAR) }
        fun mOf(ms: Long): Int { cal.timeInMillis = ms; return cal.get(Calendar.MONTH) }

        val rides = all.filter { if (isMonth) (yOf(it.start) == year && mOf(it.start) == month) else yOf(it.start) == year }.sortedBy { it.start }
        if (rides.isEmpty()) return null

        val count = rides.size
        val totalM = rides.sumOf { it.meters }
        val totalSec = rides.sumOf { it.durationSec }
        val avgKmh = if (totalSec > 0) totalM / totalSec * 3.6 else 0.0
        val best = rides.maxByOrNull { it.meters }

        // 柱状图数据
        val bars: DoubleArray
        val labels: Array<String>
        if (isMonth) {
            val dim = Calendar.getInstance().apply { clear(); set(year, month, 1) }.getActualMaximum(Calendar.DAY_OF_MONTH)
            bars = DoubleArray(dim)
            labels = Array(dim) { i -> if (i == 0 || (i + 1) % 5 == 0) "${i + 1}" else "" }
            for (s in rides) { cal.timeInMillis = s.start; bars[cal.get(Calendar.DAY_OF_MONTH) - 1] += s.meters }
        } else {
            bars = DoubleArray(12)
            labels = Array(12) { i -> "${i + 1}" }
            for (s in rides) { cal.timeInMillis = s.start; bars[cal.get(Calendar.MONTH)] += s.meters }
        }

        // 本期新解锁成就
        cal.clear(); cal.set(year, if (isMonth) month else 0, 1, 0, 0, 0)
        val pStart = cal.timeInMillis
        cal.clear(); cal.set(year, if (isMonth) month else 0, 1, 0, 0, 0)
        if (isMonth) cal.add(Calendar.MONTH, 1) else cal.add(Calendar.YEAR, 1)
        val pNext = cal.timeInMillis
        val newAch = try {
            val nowA = Achievements.compute(all.filter { it.start < pNext })
            val oldA = Achievements.compute(all.filter { it.start < pStart })
            nowA.filterIndexed { i, a -> a.unlocked && i < oldA.size && !oldA[i].unlocked }
        } catch (_: Exception) { emptyList() }

        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // 背景
        cv.drawColor(Color.parseColor("#0E0A14"))

        // 顶部：logo + 月报/年报
        p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
        p.textSize = 52f
        p.color = Color.parseColor("#FF4FB4")
        p.textAlign = Paint.Align.LEFT
        cv.drawText("MotoNav", 80f, 118f, p)
        p.typeface = Typeface.DEFAULT_BOLD
        p.textSize = 36f
        p.color = Color.parseColor("#A79DB6")
        p.textAlign = Paint.Align.RIGHT
        cv.drawText(if (isMonth) "骑行月报" else "骑行年报", W - 80f, 114f, p)
        p.textAlign = Paint.Align.LEFT

        // 周期大字
        p.textSize = 88f
        p.color = Color.parseColor("#F3EEF8")
        cv.drawText(if (isMonth) "${year}年${month + 1}月" else "${year} 年", 80f, 240f, p)
        p.color = Color.parseColor("#3A2E4C")
        cv.drawRect(80f, 278f, (W - 80).toFloat(), 282f, p)

        // 核心数字 4 个
        fun stat(x: Float, value: String, name: String) {
            p.textAlign = Paint.Align.LEFT
            p.typeface = Typeface.DEFAULT_BOLD
            p.textSize = 58f
            p.color = Color.parseColor("#43E1F0")
            cv.drawText(value, x, 384f, p)
            p.typeface = Typeface.DEFAULT
            p.textSize = 26f
            p.color = Color.parseColor("#A79DB6")
            cv.drawText(name, x, 424f, p)
        }
        stat(80f, "$count", "骑行次数")
        stat(320f, "%.1f".format(totalM / 1000.0), "总里程 (km)")
        stat(570f, "%.1f".format(totalSec / 3600.0), "总时长 (小时)")
        stat(820f, "%.1f".format(avgKmh), "均速 (km/h)")

        // 柱状图
        p.textAlign = Paint.Align.LEFT
        p.typeface = Typeface.DEFAULT
        p.textSize = 26f
        p.color = Color.parseColor("#A79DB6")
        cv.drawText(if (isMonth) "每日里程 (km)" else "每月里程 (km)", 80f, 500f, p)
        val bx0 = 80f
        val bw = (W - 160).toFloat()
        val by0 = 530f
        val bh = 300f
        val maxV = bars.maxOrNull() ?: 0.0
        val n = bars.size
        val cell = bw / n
        p.color = Color.parseColor("#3A2E4C")
        cv.drawRect(bx0, by0 + bh, bx0 + bw, by0 + bh + 2f, p)
        val rf = RectF()
        for (i in 0 until n) {
            if (bars[i] <= 0.0 || maxV <= 0.0) continue
            val h = (bars[i] / maxV * bh).toFloat()
            p.color = Color.parseColor("#FF4FB4")
            rf.set(bx0 + i * cell + cell * 0.18f, by0 + bh - h, bx0 + (i + 1) * cell - cell * 0.18f, by0 + bh)
            cv.drawRoundRect(rf, 6f, 6f, p)
        }
        p.textSize = 24f
        p.color = Color.parseColor("#A79DB6")
        p.textAlign = Paint.Align.CENTER
        for (i in 0 until n) if (labels[i].isNotEmpty()) cv.drawText(labels[i], bx0 + (i + 0.5f) * cell, by0 + bh + 34f, p)

        // 单次最长 + 缩略图
        if (best != null) {
            val ry = 900f
            p.textAlign = Paint.Align.LEFT
            p.color = Color.parseColor("#1A1424")
            rf.set(80f, ry, (W - 80).toFloat(), ry + 230f)
            cv.drawRoundRect(rf, 24f, 24f, p)
            val tx = 110f
            val ty = ry + 30f
            val ts = 170f
            p.color = Color.parseColor("#251C33")
            rf.set(tx, ty, tx + ts, ty + ts)
            cv.drawRoundRect(rf, 16f, 16f, p)
            drawThumb(c, cv, best.id, RectF(tx + 14f, ty + 14f, tx + ts - 14f, ty + ts - 14f))
            val sdf = SimpleDateFormat("M月d日", Locale.CHINA)
            p.typeface = Typeface.DEFAULT_BOLD
            p.textSize = 40f
            p.color = Color.parseColor("#F3EEF8")
            cv.drawText("单次最长 · ${sdf.format(Date(best.start))}", tx + ts + 40f, ry + 92f, p)
            p.typeface = Typeface.DEFAULT
            p.textSize = 46f
            p.color = Color.parseColor("#43E1F0")
            cv.drawText(NavStyle.distText(best.meters.roundToInt()), tx + ts + 40f, ry + 156f, p)
            p.typeface = Typeface.DEFAULT
            p.textSize = 28f
            p.color = Color.parseColor("#A79DB6")
            cv.drawText("均速 %.1f km/h · 最高 ${best.maxKmh.roundToInt()} km/h".format(best.avgKmh), tx + ts + 40f, ry + 200f, p)
        }

        // 新解锁成就
        if (newAch.isNotEmpty()) {
            val ay = 1195f
            p.textAlign = Paint.Align.LEFT
            p.typeface = Typeface.DEFAULT_BOLD
            p.textSize = 30f
            p.color = Color.parseColor("#FF4FB4")
            cv.drawText(if (isMonth) "本月新解锁成就" else "今年新解锁成就", 80f, ay, p)
            p.typeface = Typeface.DEFAULT
            p.textSize = 32f
            p.color = Color.parseColor("#F3EEF8")
            val names = newAch.take(4).joinToString("   ") { "${it.icon} ${it.title}" }
            cv.drawText(names, 80f, ay + 48f, p)
        }

        // 底部
        p.typeface = Typeface.DEFAULT
        p.textSize = 24f
        p.color = Color.parseColor("#5C5370")
        p.textAlign = Paint.Align.CENTER
        cv.drawText("MotoNav · 生成于 " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date()), W / 2f, (H - 48).toFloat(), p)
        return bmp
    }

    /** 轨迹缩略图：抽稀后归一化画折线（起点绿、终点粉），风格和 TrackThumbView 一致 */
    private fun drawThumb(c: Context, cv: Canvas, id: String, r: RectF) {
        val pts = try { TrackStore.loadPoints(c, id) } catch (_: Exception) { emptyList() }
        if (pts.size < 2) return
        val step = max(1, pts.size / 200)
        val sampled = ArrayList<TrackPoint>()
        for (i in pts.indices) if (i % step == 0 || i == pts.size - 1) sampled.add(pts[i])
        val kx = cos(Math.toRadians(pts[0].lat))
        var minX = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE
        var minY = Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        for (q in sampled) {
            val x = q.lng * kx; val y = q.lat
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
        }
        val spanX = max(1e-9, maxX - minX); val spanY = max(1e-9, maxY - minY)
        val sc = 1.0 / max(spanX, spanY)
        val ox = (1.0 - spanX * sc) / 2.0; val oy = (1.0 - spanY * sc) / 2.0
        fun px(q: TrackPoint) = r.left + (((q.lng * kx - minX) * sc + ox).toFloat()) * r.width()
        fun py(q: TrackPoint) = r.top + (((maxY - q.lat) * sc + oy).toFloat()) * r.height()
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 6f
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            color = Color.parseColor("#B043E1F0")
        }
        val path = Path()
        sampled.forEachIndexed { i, q -> if (i == 0) path.moveTo(px(q), py(q)) else path.lineTo(px(q), py(q)) }
        cv.drawPath(path, line)
        val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        dot.color = Color.parseColor("#3DDC84")
        cv.drawCircle(px(sampled.first()), py(sampled.first()), 9f, dot)
        dot.color = Color.parseColor("#FF4FB4")
        cv.drawCircle(px(sampled.last()), py(sampled.last()), 9f, dot)
    }

    /** 存 PNG 到 cacheDir/exports/ 并拉起系统分享；失败返回 false */
    fun share(c: Context, bmp: Bitmap, year: Int, month: Int): Boolean {
        return try {
            val dir = File(c.cacheDir, "exports").apply { mkdirs() }
            val name = if (month >= 0) "MotoNav-report-$year-${"%02d".format(month + 1)}.png" else "MotoNav-report-$year.png"
            val f = File(dir, name)
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val uri = FileProvider.getUriForFile(c, c.packageName + ".tracks", f)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(send, "分享骑行报告").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (c !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            c.startActivity(chooser)
            true
        } catch (_: Exception) { false }
    }
}
