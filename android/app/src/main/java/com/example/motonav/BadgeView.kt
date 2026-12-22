package com.example.motonav

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.SweepGradient
import android.view.View
import kotlin.math.min

/**
 * 版本：跟随 App 版本，见 MainActivity.kt 里的 APP_VERSION（v8.5.2 新增）
 *
 * 成就徽章（logo）：圆环 + 中间图标；解锁后是霓虹渐变环，没解锁是灰色环 + 图标变暗
 */
class BadgeView(ctx: Context) : View(ctx) {
    var icon = ""
        set(v) { if (field != v) { field = v; invalidate() } }
    var unlocked = false
        set(v) { if (field != v) { field = v; invalidate() } }

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val density = resources.displayMetrics.density

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        val lw = 3f * density
        val r = min(w, h) / 2f - lw / 2f - 1f * density
        // 底色
        disc.color = if (unlocked) NavStyle.CARD2 else NavStyle.BG
        c.drawCircle(cx, cy, r, disc)
        // 圆环：解锁 = 粉→紫→青 渐变，未解锁 = 灰
        ring.strokeWidth = lw
        if (unlocked) {
            ring.shader = SweepGradient(cx, cy, intArrayOf(NavStyle.PINK, NavStyle.PURPLE, NavStyle.CYAN, NavStyle.PINK), null)
        } else {
            ring.shader = null
            ring.color = NavStyle.STROKE
        }
        c.drawCircle(cx, cy, r - lw / 2f, ring)
        // 图标
        if (icon.isNotEmpty()) {
            glyph.textSize = r * 1.1f
            glyph.alpha = if (unlocked) 255 else 80
            val fm = glyph.fontMetrics
            val by = cy - (fm.ascent + fm.descent) / 2f
            c.drawText(icon, cx, by, glyph)
        }
    }
}
