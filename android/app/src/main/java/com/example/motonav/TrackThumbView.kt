package com.example.motonav

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import java.util.concurrent.Executors
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * 版本：跟随 App 版本，见 MainActivity.kt 里的 APP_VERSION（v8.5 新增）
 *
 * 骑行轨迹缩略图：不用高德地图，直接把轨迹点按比例画成圆角小图（起点绿点、终点粉点）
 */
class TrackThumbView(ctx: Context) : View(ctx) {
    private var norm = FloatArray(0)          // 归一化到 0..1 方框的坐标：x0,y0,x1,y1……
    private var gen = 0

    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.parseColor("#B043E1F0")       // 和详情页未播放的线一致（半透明青色）
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val density = resources.displayMetrics.density

    /** 从轨迹文件异步读点并画出来（结果按 id 缓存在内存里，列表重新渲染时不用再读文件） */
    fun load(c: Context, id: String) {
        val cached = synchronized(cache) { cache[id] }
        if (cached != null) { norm = cached; invalidate(); return }
        val g = ++gen
        io.execute {
            val n = normalize(TrackStore.loadPoints(c.applicationContext, id))
            synchronized(cache) { if (cache.size > 400) cache.clear(); cache[id] = n }
            post { if (g == gen) { norm = n; invalidate() } }
        }
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        rect.set(0f, 0f, w, h)
        val corner = 12f * density
        bg.color = NavStyle.CARD2
        c.drawRoundRect(rect, corner, corner, bg)
        border.strokeWidth = max(1f, density)
        border.color = NavStyle.STROKE
        c.drawRoundRect(rect, corner, corner, border)
        if (norm.size < 4) return
        val pad = min(w, h) * 0.16f
        val iw = w - pad * 2f
        val ih = h - pad * 2f
        val path = Path()
        path.moveTo(pad + norm[0] * iw, pad + norm[1] * ih)
        var i = 2
        while (i + 1 < norm.size) {
            path.lineTo(pad + norm[i] * iw, pad + norm[i + 1] * ih)
            i += 2
        }
        line.strokeWidth = max(2f * density, min(w, h) * 0.03f)
        c.drawPath(path, line)
        val r = max(2.5f * density, min(w, h) * 0.05f)
        dot.color = NavStyle.GREEN
        c.drawCircle(pad + norm[0] * iw, pad + norm[1] * ih, r, dot)
        dot.color = NavStyle.PINK
        c.drawCircle(pad + norm[norm.size - 2] * iw, pad + norm[norm.size - 1] * ih, r, dot)
    }

    /** 轨迹点 → 0..1 方框坐标（经度按纬度修正、北在上、保持长宽比、居中）；超过约 400 点抽稀 */
    private fun normalize(pts: List<TrackPoint>): FloatArray {
        if (pts.size < 2) return FloatArray(0)
        val step = max(1, pts.size / 400)
        val sampled = ArrayList<TrackPoint>((pts.size / step) + 1)
        for (i in pts.indices) if (i % step == 0 || i == pts.size - 1) sampled.add(pts[i])
        val kx = cos(Math.toRadians(pts[0].lat))
        var minX = Double.MAX_VALUE; var maxX = -Double.MAX_VALUE
        var minY = Double.MAX_VALUE; var maxY = -Double.MAX_VALUE
        for (p in sampled) {
            val x = p.lng * kx
            val y = p.lat
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        val spanX = max(1e-9, maxX - minX)
        val spanY = max(1e-9, maxY - minY)
        val scale = 1.0 / max(spanX, spanY)
        val ox = (1.0 - spanX * scale) / 2.0
        val oy = (1.0 - spanY * scale) / 2.0
        val out = FloatArray(sampled.size * 2)
        for ((i, p) in sampled.withIndex()) {
            out[2 * i] = ((p.lng * kx - minX) * scale + ox).toFloat()
            out[2 * i + 1] = ((maxY - p.lat) * scale + oy).toFloat()   // 北在上：纬度越高 y 越小
        }
        return out
    }

    companion object {
        private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "track-thumb").apply { isDaemon = true } }
        private val cache = HashMap<String, FloatArray>()
    }
}
