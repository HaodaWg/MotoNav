package com.example.motonav

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService
import kotlin.math.roundToInt

/**
 * 版本：跟随 App 版本，见 MainActivity.kt 里的 APP_VERSION（v8.4 新增）
 *
 * 自动记录骑行轨迹（挂在 NavService 里）：
 * - 只在“圆屏蓝牙已连接并验证 + 自动记录开关打开 + 有定位权限”时才注册 GPS 监听；
 *   断开圆屏 / 关开关 / 退出服务：立刻注销定位并结束保存当前轨迹，未连圆屏时完全不碰 GPS
 * - 不用开导航/巡航：空闲时 2 秒一次定位；速度 >= 15km/h 持续 20 秒且净位移 >= 60 米自动开始记录
 *   （用起步时的缓冲点做轨迹开头），记录中 1 秒一次定位
 * - 停稳（速度 < 3km/h 且位移在精度死区里）满 5 分钟自动结束保存，静止尾巴不算进时长/GPX；
 *   无定位 10 分钟或 GPS 被关 60 秒也会结束保存
 * - 通过蓝牙告诉圆屏：“#REC,on,秒,米”（状态，重连自动补发）、“#RECEND,秒,米,最高”（一次性摘要）
 * - 坐标用 GPS_PROVIDER 原生 WGS-84，直接存/导出 GPX；只有地图显示时才转 GCJ-02
 */
object TrackRecorder {
    enum class State { IDLE, ARMING, RECORDING }

    // ---- 参数集中在这里，方便调 ----
    private const val AUTO_START_KMH = 15f
    private const val AUTO_START_HOLD_MS = 20_000L
    private const val AUTO_START_MIN_DISP_M = 60.0
    private const val MAX_ACC_M = 50f
    private const val STATIONARY_KMH = 3f
    private const val STATIONARY_MS = 5 * 60_000L
    private const val MAX_SPEED_KMH = 250f
    private const val JUMP_M = 300.0
    private const val MIN_STEP_M = 3.0
    private const val MAX_GAP_CONNECT_MS = 30_000L
    private const val NO_FIX_END_MS = 10 * 60_000L
    private const val PROVIDER_OFF_END_MS = 60_000L
    private const val MIN_SAVE_M = 200.0
    private const val MIN_SAVE_MS = 45_000L
    private const val MIN_POINTS = 5
    private const val BLE_UPDATE_MS = 2_000L
    private const val IDLE_INTERVAL_MS = 2_000L
    private const val REC_INTERVAL_MS = 1_000L
    private const val TICK_MS = 500L
    private const val RING_MAX = 40

    // ---- 给界面看的实时状态 ----
    @Volatile var inited = false; private set
    @Volatile var enabled = true
    @Volatile var state = State.IDLE; private set
    @Volatile var gpsListening = false; private set
    @Volatile var linkOk = false; private set
    @Volatile var providerOn = false; private set
    @Volatile var elapsedSec = 0L; private set
    @Volatile var meters = 0.0; private set
    @Volatile var hasPermission = false; private set
    // v8.5.6 最近一次保存成功的轨迹（MainActivity 据此弹「本次骑行小结」）
    @Volatile var lastSavedId = ""; private set
    @Volatile var lastSavedAt = 0L; private set

    val isRecording: Boolean get() = state == State.RECORDING
    val isArming: Boolean get() = state == State.ARMING

    private var appCtx: Context? = null
    private val main = Handler(Looper.getMainLooper())
    private var io: ExecutorService? = null
    private var listener: LocationListener? = null
    private var requestedInterval = -1L

    private class Fix(val elapsed: Long, val nowMs: Long, val point: TrackPoint, val kmh: Float)

    // 自动开始前的候选点缓冲
    private val ring = ArrayDeque<Fix>()
    private var armAnchor: Fix? = null
    private var armStartElapsed = 0L
    private var armLastElapsed = 0L
    private var suppressUntilStopped = false

    // 当前正在记的轨迹
    private var writer: TrackStore.Writer? = null
    private var trackId = ""
    private var startTimeMs = 0L
    private var startElapsed = 0L
    private var lastAccepted: Fix? = null
    private var lastFixElapsed = 0L
    private var stationarySince = -1L
    private var lastMovingElapsed = 0L
    private var lastMovingT = 0L
    private var moveAnchorLat = Double.NaN
    private var moveAnchorLng = Double.NaN
    private var moveAnchorAcc = 0f
    private var metersAcc = 0.0
    private var maxKmhAcc = 0f
    private var pointCount = 0
    private var movingPointCount = 0
    private var lastStampNanos = 0L
    private var lastBleAt = 0L
    private var providerOffSince = 0L

    // ================= 生命周期 =================

    fun init(context: Context) {
        val c = context.applicationContext
        appCtx = c
        enabled = TrackStore.autoEnabled(c)
        hasPermission = checkPermission(c)
        resetAll()
        resetArm()
        suppressUntilStopped = false
        state = State.IDLE
        inited = true
        val ex = Executors.newSingleThreadExecutor()
        io = ex
        ex.execute {
            try { TrackStore.recoverOrphans(c) } catch (_: Exception) { }
        }
        // 服务刚启动：把圆屏上可能残留的录制标记清掉
        BleLink.send("#REC,0,0,0")
        main.removeCallbacks(tick)
        main.post(tick)
    }

    /** NavService.onDestroy 调用：保存当前轨迹、注销定位、停掉定时器 */
    fun shutdown() {
        if (!inited) return
        main.removeCallbacks(tick)
        if (state == State.RECORDING) finalizeTrack()
        unregisterLocation()
        resetArm()
        resetAll()
        state = State.IDLE
        inited = false
        try { BleLink.send("#REC,0,0,0") } catch (_: Exception) { }
        val ex = io
        io = null
        try { ex?.shutdownNow() } catch (_: Exception) { }
    }

    fun setEnabled(c: Context, on: Boolean) {
        enabled = on
        TrackStore.setAutoEnabled(c.applicationContext, on)
    }

    /** 手动“结束并保存”：在真正停下之前不再马上重新触发自动开始 */
    fun stopNow() {
        if (state == State.RECORDING) {
            finalizeTrack()
            suppressUntilStopped = true
        }
        resetArm()
        delayStateIdle()
    }

    private fun delayStateIdle() {
        if (state != State.RECORDING) state = State.IDLE
    }

    // ================= 定时门控 / 看门狗 =================

    private val tick = object : Runnable {
        override fun run() {
            if (!inited) return
            appCtx?.let { tickOnce(it) }
            if (inited) main.postDelayed(this, TICK_MS)
        }
    }

    private fun tickOnce(c: Context) {
        hasPermission = checkPermission(c)
        val linked = BleLink.isConnected && BleLink.verified
        linkOk = linked
        val want = enabled && linked && hasPermission
        if (want && !gpsListening) {
            resetAll()
            resetArm()
            suppressUntilStopped = false
            state = State.IDLE
            registerLocation()
        } else if (!want && gpsListening) {
            unregisterLocation()
            if (state == State.RECORDING) finalizeTrack()
            resetArm()
            resetAll()
            state = State.IDLE
            BleLink.send("#REC,0,0,0")
        }

        val lm = c.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        providerOn = try { lm?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true } catch (_: Exception) { false }
        val now = SystemClock.elapsedRealtime()

        when (state) {
            State.ARMING -> {
                if (now - armLastElapsed > 10_000L) {
                    resetArm()
                    state = State.IDLE
                }
            }
            State.RECORDING -> {
                if (!providerOn) {
                    if (providerOffSince == 0L) providerOffSince = now
                    if (now - providerOffSince >= PROVIDER_OFF_END_MS) {
                        finalizeTrack()
                        resetArm()
                        state = State.IDLE
                        return
                    }
                } else {
                    providerOffSince = 0L
                }
                if (now - lastFixElapsed > NO_FIX_END_MS) {
                    finalizeTrack()
                    resetArm()
                    state = State.IDLE
                    return
                }
                if (stationarySince >= 0 &&
                    now - lastFixElapsed <= MAX_GAP_CONNECT_MS &&
                    now - stationarySince >= STATIONARY_MS
                ) {
                    finalizeTrack()
                    resetArm()
                    state = State.IDLE
                    return
                }
                updateIntervalIfNeeded(REC_INTERVAL_MS)
                elapsedSec = ((lastMovingElapsed - startElapsed) / 1000L).coerceAtLeast(0L)
                meters = metersAcc
                if (now - lastBleAt >= BLE_UPDATE_MS) {
                    lastBleAt = now
                    BleLink.send("#REC,1,$elapsedSec,${metersAcc.roundToInt()}")
                }
            }
            State.IDLE -> {
                elapsedSec = 0L
                meters = 0.0
            }
        }
    }

    private fun checkPermission(c: Context): Boolean =
        c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    // ================= GPS 监听（只在连接圆屏时注册） =================

    @SuppressLint("MissingPermission")
    private fun registerLocation() {
        val c = appCtx ?: return
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val l = listener ?: object : LocationListener {
            override fun onLocationChanged(location: Location) { handleFix(location) }
            @Deprecated("") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {
                if (provider == LocationManager.GPS_PROVIDER) providerOn = true
            }
            override fun onProviderDisabled(provider: String) {
                if (provider == LocationManager.GPS_PROVIDER) {
                    providerOn = false
                    if (providerOffSince == 0L) providerOffSince = SystemClock.elapsedRealtime()
                }
            }
        }.also { listener = it }
        try {
            lm.removeUpdates(l)
            request(lm, l, IDLE_INTERVAL_MS)
            requestedInterval = IDLE_INTERVAL_MS
            gpsListening = true
        } catch (_: Exception) {
            gpsListening = false
            requestedInterval = -1L
        }
    }

    private fun unregisterLocation() {
        val c = appCtx
        val l = listener
        if (c != null && l != null) {
            try {
                (c.getSystemService(Context.LOCATION_SERVICE) as? LocationManager)?.removeUpdates(l)
            } catch (_: Exception) { }
        }
        gpsListening = false
        requestedInterval = -1L
    }

    @SuppressLint("MissingPermission")
    private fun request(lm: LocationManager, l: LocationListener, intervalMs: Long) {
        if (Build.VERSION.SDK_INT >= 31) {
            val req = android.location.LocationRequest.Builder(intervalMs)
                .setQuality(android.location.LocationRequest.QUALITY_HIGH_ACCURACY)
                .setMinUpdateIntervalMillis(intervalMs)
                .setMinUpdateDistanceMeters(0f)
                .build()
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, req, java.util.concurrent.Executor { r -> main.post(r) }, l)
        } else {
            @Suppress("DEPRECATION")
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, intervalMs, 0f, l, Looper.getMainLooper())
        }
    }

    @SuppressLint("MissingPermission")
    private fun updateIntervalIfNeeded(intervalMs: Long) {
        if (!gpsListening || requestedInterval == intervalMs) return
        val c = appCtx ?: return
        val l = listener ?: return
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        try {
            lm.removeUpdates(l)
            request(lm, l, intervalMs)
            requestedInterval = intervalMs
        } catch (_: Exception) { }
    }

    // ================= 定位点处理 =================

    private fun handleFix(loc: Location) {
        if (!inited || !gpsListening) return
        val lat = loc.latitude
        val lng = loc.longitude
        if (!lat.isFinite() || !lng.isFinite() || Math.abs(lat) > 90.0 || Math.abs(lng) > 180.0) return
        val acc = if (loc.hasAccuracy()) loc.accuracy else 40f
        if (!acc.isFinite() || acc < 0f || acc > MAX_ACC_M) return
        val now = SystemClock.elapsedRealtime()
        val stamp = if (loc.elapsedRealtimeNanos > 0L) loc.elapsedRealtimeNanos else now * 1_000_000L
        if (stamp <= lastStampNanos && lastStampNanos > 0L) return
        lastStampNanos = stamp

        val sysNow = System.currentTimeMillis()
        val wall = if (loc.time > 0 && Math.abs(loc.time - sysNow) < 24L * 3600_000L) loc.time else sysNow

        val hasSpeed = loc.hasSpeed() && loc.speed.isFinite() && loc.speed >= 0f
        var kmh = if (hasSpeed) loc.speed * 3.6f else -1f
        if (kmh < 0f) {
            val prev = lastAccepted ?: armAnchor
            if (prev != null) {
                val dt = (now - prev.elapsed) / 1000.0
                val d = distM(prev.point.lat, prev.point.lng, lat, lng)
                kmh = if (dt >= 0.3) (d / dt * 3.6).toFloat() else 0f
            } else {
                kmh = 0f
            }
        }
        if (kmh > MAX_SPEED_KMH) return

        val bearing = if (loc.hasBearing()) loc.bearing else (lastAccepted?.point?.bearing ?: 0f)
        val ele = if (loc.hasAltitude()) loc.altitude else 0.0
        val fix = Fix(now, wall, TrackPoint(wall, lat, lng, ele, kmh, bearing, acc), kmh)
        when (state) {
            State.IDLE -> handleIdleFix(fix)
            State.ARMING -> handleArmingFix(fix)
            State.RECORDING -> handleRecordingFix(fix)
        }
    }

    private fun handleIdleFix(fix: Fix) {
        if (suppressUntilStopped) {
            if (fix.kmh < STATIONARY_KMH) suppressUntilStopped = false
            return
        }
        if (fix.kmh >= AUTO_START_KMH) {
            ring.clear()
            ring.addLast(fix)
            armAnchor = fix
            armStartElapsed = fix.elapsed
            armLastElapsed = fix.elapsed
            state = State.ARMING
            elapsedSec = 0L
            meters = 0.0
        }
    }

    private fun handleArmingFix(fix: Fix) {
        val anchor = armAnchor
        if (anchor == null) {
            resetArm()
            state = State.IDLE
            handleIdleFix(fix)
            return
        }
        if (fix.elapsed - armLastElapsed > 10_000L) {
            resetArm()
            state = State.IDLE
            handleIdleFix(fix)
            return
        }
        if (fix.kmh < AUTO_START_KMH) {
            resetArm()
            state = State.IDLE
            return
        }
        val disp = distM(anchor.point.lat, anchor.point.lng, fix.point.lat, fix.point.lng)
        val dtSec = (fix.elapsed - armStartElapsed) / 1000.0
        if (dtSec > 0.5 && disp / dtSec * 3.6 > MAX_SPEED_KMH) {
            // 跳点：用这个点重新开始候选
            ring.clear()
            ring.addLast(fix)
            armAnchor = fix
            armStartElapsed = fix.elapsed
            armLastElapsed = fix.elapsed
            return
        }
        if (ring.size >= RING_MAX) ring.removeFirst()
        ring.addLast(fix)
        armLastElapsed = fix.elapsed
        if (fix.elapsed - armStartElapsed >= AUTO_START_HOLD_MS && disp >= AUTO_START_MIN_DISP_M) {
            beginRecording()
        }
    }

    private fun handleRecordingFix(fix: Fix) {
        val now = fix.elapsed
        val prev = lastAccepted
        var addDist = 0.0
        if (prev != null) {
            val gap = now - prev.elapsed
            val d = distM(prev.point.lat, prev.point.lng, fix.point.lat, fix.point.lng)
            if (gap <= MAX_GAP_CONNECT_MS) {
                val implied = if (gap > 0) d / (gap / 1000.0) * 3.6 else Double.MAX_VALUE
                if (d > JUMP_M || implied > MAX_SPEED_KMH) {
                    // 跳点：丢掉，不更新锚点，等下一个正常点
                    lastFixElapsed = now
                    return
                }
                if (d >= MIN_STEP_M) addDist = d
            }
        }
        lastFixElapsed = now
        writer?.append(fix.point)
        pointCount++
        if (addDist > 0) metersAcc += addDist
        if (fix.kmh in 1f..MAX_SPEED_KMH && fix.kmh > maxKmhAcc) maxKmhAcc = fix.kmh

        // 移动 / 静止判断（死区思路同 CruiseIdleTimer）
        val movedByDeadband = moveAnchorLat.isNaN() ||
            distM(moveAnchorLat, moveAnchorLng, fix.point.lat, fix.point.lng) >=
            Math.max(25.0, 2.0 * Math.max(moveAnchorAcc, fix.point.acc))
        if (fix.kmh >= STATIONARY_KMH || movedByDeadband) {
            stationarySince = -1L
            lastMovingElapsed = now
            lastMovingT = fix.point.t
            movingPointCount = pointCount
            moveAnchorLat = fix.point.lat
            moveAnchorLng = fix.point.lng
            moveAnchorAcc = fix.point.acc
        } else if (stationarySince < 0L) {
            stationarySince = now
        }
        lastAccepted = fix
    }

    private fun beginRecording() {
        val c = appCtx ?: return
        val first = ring.firstOrNull() ?: return
        val id = TrackStore.newId(first.nowMs)
        writer = try { TrackStore.openWriter(c, id, first.nowMs) } catch (_: Exception) { null }
        if (writer == null) {
            resetArm()
            state = State.IDLE
            return
        }
        trackId = id
        startTimeMs = first.nowMs
        startElapsed = first.elapsed
        lastAccepted = null
        metersAcc = 0.0
        maxKmhAcc = 0f
        pointCount = 0
        movingPointCount = 0
        stationarySince = -1L
        moveAnchorLat = Double.NaN
        moveAnchorLng = Double.NaN
        moveAnchorAcc = 0f
        lastMovingElapsed = first.elapsed
        lastMovingT = first.nowMs
        lastFixElapsed = first.elapsed
        providerOffSince = 0L
        TrackStore.setActive(c, id)
        state = State.RECORDING
        for (f in ring) handleRecordingFix(f)
        resetArm()
        updateIntervalIfNeeded(REC_INTERVAL_MS)
        lastBleAt = SystemClock.elapsedRealtime()
        elapsedSec = ((lastMovingElapsed - startElapsed) / 1000L).coerceAtLeast(0L)
        meters = metersAcc
        BleLink.send("#REC,1,$elapsedSec,${metersAcc.roundToInt()}")
    }

    /** 结束当前轨迹：够门槛就保存并通知圆屏，不够就删掉 */
    private fun finalizeTrack() {
        val c = appCtx
        val w = writer
        writer = null
        try { w?.close() } catch (_: Exception) { }
        if (c == null || trackId.isEmpty()) {
            resetTrack()
            return
        }
        val id = trackId
        val durMs = (lastMovingElapsed - startElapsed).coerceAtLeast(0L)
        val totalPoints = pointCount
        val usePoints = if (movingPointCount in 1..totalPoints) movingPointCount else totalPoints
        if (totalPoints > usePoints) TrackStore.keepLines(c, id, usePoints + 1)
        val metersFinal = metersAcc
        val maxFinal = maxKmhAcc
        val valid = metersFinal >= MIN_SAVE_M && durMs >= MIN_SAVE_MS && usePoints >= MIN_POINTS

        BleLink.send("#REC,0,0,0")
        if (valid) {
            val s = TrackSummary(id, startTimeMs, startTimeMs + durMs, metersFinal, maxFinal, usePoints, false)
            try { TrackStore.addSummary(c, s) } catch (_: Exception) { }
            TrackSync.requestUpload()                      // v8.5.3 存完自动传到云端（异步入队）
            lastSavedId = id                               // v8.5.6 结束小结弹窗用
            lastSavedAt = System.currentTimeMillis()
            if (BleLink.isConnected) {
                BleLink.sendEvent("#RECEND,${durMs / 1000L},${metersFinal.roundToInt()},${maxFinal.roundToInt()}")
            }
            val ex = io
            if (ex != null) {
                try { ex.execute { try { TrackStore.prune(c) } catch (_: Exception) { } } } catch (_: Exception) { }
            }
        } else {
            try { TrackStore.delete(c, id, tombstone = false) } catch (_: Exception) { }   // v8.5.3 无效轨迹不记删除记录
        }
        TrackStore.setActive(c, "")
        resetTrack()
    }

    private fun resetArm() {
        ring.clear()
        armAnchor = null
        armStartElapsed = 0L
        armLastElapsed = 0L
        if (state == State.ARMING) state = State.IDLE
    }

    private fun resetTrack() {
        trackId = ""
        lastAccepted = null
        lastFixElapsed = 0L
        stationarySince = -1L
        lastMovingElapsed = 0L
        lastMovingT = 0L
        moveAnchorLat = Double.NaN
        moveAnchorLng = Double.NaN
        moveAnchorAcc = 0f
        metersAcc = 0.0
        maxKmhAcc = 0f
        pointCount = 0
        movingPointCount = 0
        providerOffSince = 0L
        elapsedSec = 0L
        meters = 0.0
    }

    private fun resetAll() {
        resetTrack()
        lastStampNanos = 0L
        lastBleAt = 0L
    }

    private fun distM(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = FloatArray(1)
        Location.distanceBetween(lat1, lng1, lat2, lng2, r)
        return r[0].toDouble()
    }
}
