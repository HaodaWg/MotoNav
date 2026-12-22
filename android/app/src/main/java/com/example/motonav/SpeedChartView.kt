package com.example.motonav

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/**
 * 版本：跟随 App 版本，见 MainActivity.kt 里的 APP_VERSION（v8.5.6 新增）
 *
 * 轨迹详情页的速度曲线：按最大值归一化画折线 + 半透明面积；
 * 已回放的部分（progress 之前）用 PINK，和地图上的回放线一致
 */
class SpeedChartView(ctx: Context) : View(ctx) {
    private var data = FloatArray(0)
    private var progress = 1f
    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val cursor = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1f * density }
    private val path = Path()
    private val area = Path()
    private val played = Path()

    fun setData(kmh: FloatArray) { data = kmh; invalidate() }

    fun setProgress(frac: Float) {
        val f = frac.coerceIn(0f, 1f)
        if (f != progress) { progress = f; invalidate() }
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || data.size < 2) return
        var maxV = 1f
        for (v in data) if (v > maxV) maxV = v
        val pad = 2f * density
        val iw = w - pad * 2
        val ih = h - pad * 2
        path.rewind()
        for (i in data.indices) {
            val x = pad + iw * i / (data.size - 1)
            val y = pad + ih * (1f - data[i] / maxV)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        // 半透明面积
        area.rewind()
        area.set(path)
        area.lineTo(pad + iw, h - pad)
        area.lineTo(pad, h - pad)
        area.close()
        fill.color = Color.parseColor("#3343E1F0")
        c.drawPath(area, fill)
        line.color = Color.parseColor("#8043E1F0")
        c.drawPath(path, line)
        // 已回放部分：截到 progress
        val pIdx = ((data.size - 1) * progress).toInt().coerceIn(0, data.size - 1)
        if (pIdx >= 1) {
            played.rewind()
            for (i in 0..pIdx) {
                val x = pad + iw * i / (data.size - 1)
                val y = pad + ih * (1f - data[i] / maxV)
                if (i == 0) played.moveTo(x, y) else played.lineTo(x, y)
            }
            line.color = NavStyle.PINK
            c.drawPath(played, line)
        }
        // 播放位置竖线
        val cx = pad + iw * progress
        cursor.color = Color.parseColor("#66FFFFFF")
        c.drawLine(cx, 0f, cx, h, cursor)
    }
}
