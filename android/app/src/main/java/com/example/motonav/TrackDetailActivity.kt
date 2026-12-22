package com.example.motonav

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.MapView
import com.amap.api.maps.model.BitmapDescriptor
import com.amap.api.maps.model.BitmapDescriptorFactory
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.LatLngBounds
import com.amap.api.maps.model.Marker
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.Polyline
import com.amap.api.maps.model.PolylineOptions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 版本：跟随 App 版本，见 MainActivity.kt 里的 APP_VERSION（v8.4 新增）
 *
 * 单条骑行轨迹详情：高德地图画轨迹 + 起点/终点/当前位置标记 + 进度条回放 + 分享 GPX
 * 存储的点是 WGS-84，只有在这页画到高德地图上时才转 GCJ-02（MapGeo.wgsToGcj）
 */
class TrackDetailActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_ID = "id"
    }

    private val S = NavStyle
    private fun dp(v: Int) = S.dpi(this, v)
    private fun dpF(v: Float) = S.dp(this, v)
    private val handler = Handler(Looper.getMainLooper())

    private var trackId = ""
    private var summary: TrackSummary? = null
    private var points: List<TrackPoint> = emptyList()
    private var flatLatLng: List<LatLng> = emptyList()
    private var segRanges: List<IntRange> = emptyList()
    private var cumDist: DoubleArray = DoubleArray(0)

    private var mapView: MapView? = null
    private var aMap: AMap? = null
    private val playedLines = ArrayList<Polyline>()
    private var moveMarker: Marker? = null

    private var playIndex = 0
    private var playing = false
    private var ready = false
    private var stepPerTick = 1
    private var seekDragging = false

    private lateinit var playBtn: TextView
    private lateinit var seek: SeekBar
    private lateinit var statMain: TextView
    private lateinit var statSub: TextView
    private lateinit var chartCard: LinearLayout            // v8.5.6 速度曲线卡片
    private lateinit var chartTitle: TextView
    private lateinit var speedChart: SpeedChartView

    private val playTick = object : Runnable {
        override fun run() {
            if (!playing || !ready) return
            val maxIdx = points.size - 1
            val next = (playIndex + stepPerTick).coerceAtMost(maxIdx)
            updatePlayback(next)
            if (next < maxIdx) handler.postDelayed(this, 100L)
            else {
                playing = false
                paintPlay()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        trackId = intent.getStringExtra(EXTRA_ID).orEmpty()
        if (trackId.isEmpty()) { finish(); return }
        val sum = TrackStore.listSummaries(this).firstOrNull { it.id == trackId }
        if (sum == null) {
            Toast.makeText(this, "轨迹不存在或已删除", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        summary = sum
        NaviBridge.initPrivacy(this)

        window.statusBarColor = S.BG
        window.navigationBarColor = S.BG

        val root = FrameLayout(this).apply { setBackgroundColor(S.BG) }

        if (Keys.hasAmap(this)) {
            val mv = MapView(this)
            mv.onCreate(savedInstanceState)
            mapView = mv
            root.addView(mv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            setupMap()
        } else {
            root.addView(TextView(this).apply {
                text = "地图不可用：请先在 App 里填写高德 Key\n统计和分享 GPX 仍然可用"
                textSize = 14f
                setTextColor(S.SUB)
                gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        // 顶部：返回 + 日期 + 统计
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), 0)
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply {
            text = "‹"; textSize = 30f; setTextColor(S.TEXT); gravity = Gravity.CENTER
            setPadding(dp(4), 0, dp(12), dp(4))
            setOnClickListener { finish() }
        })
        val dateTxt = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(sum.start)) + " 骑行"
        head.addView(TextView(this).apply {
            text = dateTxt; textSize = 18f; setTextColor(S.TEXT); typeface = Typeface.DEFAULT_BOLD
        })
        top.addView(head)
        val stats = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = S.round(this@TrackDetailActivity, S.CARD, 16f, S.STROKE)
        }
        statMain = TextView(this).apply {
            text = TrackStore.summaryLine(sum) + (if (sum.recovered) " · 已恢复" else "")
            textSize = 14f
            setTextColor(S.TEXT)
            typeface = Typeface.DEFAULT_BOLD
        }
        statSub = TextView(this).apply {
            text = "加载轨迹中…"
            textSize = 12f
            setTextColor(S.SUB)
            setPadding(0, dp(4), 0, 0)
        }
        stats.addView(statMain)
        stats.addView(statSub)
        top.addView(stats, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })
        root.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        // 底部：回放 + 进度条 + 分享 GPX
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = S.round(this@TrackDetailActivity, S.CARD, 18f, S.STROKE)
        }
        playBtn = TextView(this).apply {
            text = "回放"; textSize = 14f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER; includeFontPadding = false
            background = S.gradient(this@TrackDetailActivity, 12f)
            setOnClickListener { togglePlay() }
        }
        bar.addView(playBtn, LinearLayout.LayoutParams(dp(72), dp(40)))
        seek = SeekBar(this).apply {
            max = 1
            progressTintList = ColorStateList.valueOf(S.PINK)
            thumbTintList = ColorStateList.valueOf(S.CYAN)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && ready) {
                        playing = false
                        handler.removeCallbacks(playTick)
                        updatePlayback(progress)
                        paintPlay()
                    }
                }
                override fun onStartTrackingTouch(bar: SeekBar?) { seekDragging = true }
                override fun onStopTrackingTouch(bar: SeekBar?) {
                    seekDragging = false
                    if (ready) seek.progress = playIndex
                }
            })
        }
        bar.addView(seek, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(6); rightMargin = dp(6)
        })
        val shareBtn = TextView(this).apply {
            text = "分享 GPX"; textSize = 13f; setTextColor(S.TEXT); gravity = Gravity.CENTER; includeFontPadding = false
            setPadding(dp(10), 0, dp(10), 0)
            background = S.round(this@TrackDetailActivity, S.CARD2, 12f, S.STROKE)
            setOnClickListener { shareGpx() }
        }
        bar.addView(shareBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
        root.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(10), 0, dp(10), dp(10))
        })

        // v8.5.6 速度曲线：浮在回放条上方的小卡片（已回放部分变粉）
        chartCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = S.round(this@TrackDetailActivity, S.CARD, 16f, S.STROKE)
            visibility = View.GONE
        }
        chartTitle = TextView(this).apply { textSize = 11f; setTextColor(S.SUB) }
        chartCard.addView(chartTitle)
        speedChart = SpeedChartView(this)
        chartCard.addView(speedChart, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(4) })
        root.addView(chartCard, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(10), 0, dp(10), dp(70))
        })

        root.setOnApplyWindowInsetsListener { v, ins ->
            val t: Int
            val b: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val sb = ins.getInsets(WindowInsets.Type.systemBars())
                t = sb.top; b = sb.bottom
            } else {
                @Suppress("DEPRECATION")
                t = ins.systemWindowInsetTop
                @Suppress("DEPRECATION")
                b = ins.systemWindowInsetBottom
            }
            v.setPadding(0, t, 0, b)
            ins
        }
        setContentView(root)

        val id = trackId
        Thread {
            val pts = TrackStore.loadPoints(applicationContext, id)
            runOnUiThread { if (!isFinishing && !isDestroyed) onLoaded(pts) }
        }.start()
    }

    private fun setupMap() {
        val m = mapView?.map ?: return
        aMap = m
        m.setMapType(if (MapFeeder.nightNow) AMap.MAP_TYPE_NIGHT else AMap.MAP_TYPE_NORMAL)
        m.uiSettings.setZoomControlsEnabled(false)
        m.uiSettings.setMyLocationButtonEnabled(false)
        m.uiSettings.setTiltGesturesEnabled(false)
        m.uiSettings.setRotateGesturesEnabled(false)
    }

    private fun onLoaded(pts: List<TrackPoint>) {
        points = pts
        if (pts.size < 2) {
            statSub.text = "轨迹点太少，无法回放"
            return
        }
        val ll = ArrayList<LatLng>(pts.size)
        for (p in pts) {
            val g = MapGeo.wgsToGcj(p.lat, p.lng)
            // 第一次定位在手机上时只有 4~5 位小数，这里保留 6 位足够回放
            ll.add(LatLng(g[0], g[1]))
        }
        flatLatLng = ll
        // 按时间间隔切段（信号中断处不连线）
        val ranges = ArrayList<IntRange>()
        var segStart = 0
        for (i in 1 until pts.size) {
            if (pts[i].t - pts[i - 1].t > TrackStore.SEGMENT_GAP_MS) {
                ranges.add(segStart..(i - 1))
                segStart = i
            }
        }
        ranges.add(segStart..(pts.size - 1))
        segRanges = ranges
        // 累计里程（用于回放时显示已走距离）
        val cum = DoubleArray(pts.size)
        for (i in 1 until pts.size) {
            val a = pts[i - 1]
            val b = pts[i]
            var add = 0.0
            if (b.t - a.t in 0..TrackStore.SEGMENT_GAP_MS) {
                val r = FloatArray(1)
                android.location.Location.distanceBetween(a.lat, a.lng, b.lat, b.lng, r)
                if (r[0] in 3f..300f) add = r[0].toDouble()
            }
            cum[i] = cum[i - 1] + add
        }
        cumDist = cum
        // v8.5.6 速度曲线：抽稀到 ≤400 个采样点
        var topKmh = 0f
        val cstep = max(1, pts.size / 400)
        val samples = ArrayList<Float>((pts.size / cstep) + 2)
        for (i in pts.indices) {
            val v = pts[i].kmh
            if (i % cstep == 0 || i == pts.size - 1) samples.add(if (v < 0f) 0f else v)
            if (v > topKmh && v < 250f) topKmh = v
        }
        speedChart.setData(samples.toFloatArray())
        chartTitle.text = "速度曲线 · 最高 ${topKmh.roundToInt()} km/h"
        chartCard.visibility = View.VISIBLE
        ready = true
        stepPerTick = max(1, pts.size / 600)     // 最长大约 1 分钟放完
        seek.max = pts.size - 1
        setupMapOverlays()
        statSub.text = "回放 0 / ${NavStyle.distText(cum.last().roundToInt())}" +
            (if (summary?.recovered == true) " · 已恢复" else "")
        updatePlayback(0)
        paintPlay()
    }

    private fun setupMapOverlays() {
        val m = aMap ?: return
        for (r in segRanges) {
            if (r.last <= r.first) continue
            try {
                m.addPolyline(
                    PolylineOptions()
                        .addAll(flatLatLng.subList(r.first, r.last + 1))
                        .width(dpF(5f))
                        .color(Color.parseColor("#8043E1F0"))
                )
            } catch (_: Exception) { }
        }
        try {
            m.addMarker(MarkerOptions().position(flatLatLng.first()).anchor(0.5f, 0.5f).icon(dot(S.GREEN, 18)))
            m.addMarker(MarkerOptions().position(flatLatLng.last()).anchor(0.5f, 0.5f).icon(dot(S.PINK, 18)))
            moveMarker = m.addMarker(MarkerOptions().position(flatLatLng.first()).anchor(0.5f, 0.5f).icon(dot(S.CYAN, 22)))
        } catch (_: Exception) { }
        try {
            if (flatLatLng.size == 1) {
                m.moveCamera(CameraUpdateFactory.newLatLngZoom(flatLatLng[0], 16f))
            } else {
                val b = LatLngBounds.Builder()
                for (p in flatLatLng) b.include(p)
                val bounds = b.build()
                try {
                    m.moveCamera(CameraUpdateFactory.newLatLngBoundsRect(bounds, dp(36), dp(36), dp(140), dp(130)))
                } catch (_: Exception) {
                    m.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, dp(48)))
                }
            }
        } catch (_: Exception) { }
    }

    private fun dot(color: Int, sizeDp: Int): BitmapDescriptor {
        val s = dp(sizeDp)
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.parseColor("#990E0A14"); c.drawCircle(s / 2f, s / 2f, s / 2f, p)
        p.color = Color.WHITE; c.drawCircle(s / 2f, s / 2f, s * 0.34f, p)
        p.color = color; c.drawCircle(s / 2f, s / 2f, s * 0.24f, p)
        return BitmapDescriptorFactory.fromBitmap(b)
    }

    private fun togglePlay() {
        if (!ready) { Toast.makeText(this, "轨迹还在加载", Toast.LENGTH_SHORT).show(); return }
        if (playing) {
            playing = false
            handler.removeCallbacks(playTick)
            paintPlay()
            return
        }
        if (playIndex >= points.size - 1) updatePlayback(0)
        playing = true
        handler.removeCallbacks(playTick)
        handler.post(playTick)
        paintPlay()
    }

    private fun paintPlay() {
        playBtn.text = when {
            playing -> "暂停"
            ready && playIndex >= points.size - 1 -> "重播"
            else -> "回放"
        }
    }

    private fun updatePlayback(idx: Int) {
        if (!ready) return
        val maxIdx = points.size - 1
        val i = idx.coerceIn(0, maxIdx)
        playIndex = i
        try { speedChart.setProgress(if (maxIdx > 0) i.toFloat() / maxIdx else 0f) } catch (_: Exception) { }   // v8.5.6 速度曲线进度
        if (!seekDragging) seek.progress = i
        val m = aMap
        if (m != null) {
            for (l in playedLines) try { l.remove() } catch (_: Exception) { }
            playedLines.clear()
            for (r in segRanges) {
                if (i < r.first) break
                val end = minOf(r.last, i)
                if (end > r.first) {
                    try {
                        playedLines.add(
                            m.addPolyline(
                                PolylineOptions()
                                    .addAll(flatLatLng.subList(r.first, end + 1))
                                    .width(dpF(6f))
                                    .color(S.PINK)
                            )
                        )
                    } catch (_: Exception) { }
                }
            }
            try { moveMarker?.position = flatLatLng[i] } catch (_: Exception) { }
        }
        val total = if (cumDist.isNotEmpty()) cumDist[cumDist.size - 1] else 0.0
        val cur = if (i < cumDist.size) cumDist[i] else total
        statSub.text = "回放 ${NavStyle.distText(cur.roundToInt())} / ${NavStyle.distText(total.roundToInt())}" +
            (if (summary?.recovered == true) " · 已恢复" else "")
        if (i >= maxIdx && playing) {
            playing = false
            paintPlay()
        }
    }

    private fun shareGpx() {
        val i = TrackStore.shareIntent(this, trackId)
        if (i == null) {
            Toast.makeText(this, "导出 GPX 失败", Toast.LENGTH_SHORT).show()
            return
        }
        try { startActivity(i) } catch (_: Exception) {
            Toast.makeText(this, "没有可以分享的应用", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        mapView?.onResume()
    }

    override fun onPause() {
        super.onPause()
        mapView?.onPause()
        if (playing) {
            playing = false
            handler.removeCallbacks(playTick)
            paintPlay()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView?.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        playedLines.clear()
        mapView?.onDestroy()
        super.onDestroy()
    }
}
