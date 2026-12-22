package com.example.motonav

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 版本：跟随 App 版本，见 MainActivity.kt 里的 APP_VERSION（v8.5.7 新增）
 *
 * 月度 / 年度骑行报告：核心数据、环比/同比、每日或每月柱状图、亮点（单次最长带缩略图 / 最快瞬间 / 最活跃月份）、
 * 骑行习惯（最常骑的星期 / 时段 / 最长连续）、周期内新解锁的成就；底部一键生成竖版海报分享。
 * 数据全部来自 TrackStore.listSummaries（TrackSummary），不改存储、不加依赖。
 */
class RideReportActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_YEAR = "year"
        const val EXTRA_MONTH = "month"   // 0..11；-1 = 年度报告
    }

    private val S = NavStyle
    private fun dp(v: Int) = S.dpi(this, v)
    private fun dpf(v: Float) = S.dp(this, v)

    private var year = Calendar.getInstance().get(Calendar.YEAR)
    private var month = Calendar.getInstance().get(Calendar.MONTH)
    private var all: List<TrackSummary> = emptyList()
    private lateinit var content: LinearLayout
    private lateinit var periodLabel: TextView
    private lateinit var prevBtn: TextView
    private lateinit var nextBtn: TextView
    private lateinit var tabMonth: TextView
    private lateinit var tabYear: TextView
    private var shareBusy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        window.statusBarColor = S.BG
        window.navigationBarColor = S.BG
        year = intent.getIntExtra(EXTRA_YEAR, year)
        month = intent.getIntExtra(EXTRA_MONTH, month)
        all = TrackStore.listSummaries(this)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(S.BG) }

        // 顶栏：返回 + 标题
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(14), dp(16), 0) }
        head.addView(TextView(this).apply {
            text = "‹"; textSize = 30f; setTextColor(S.TEXT); gravity = Gravity.CENTER
            setPadding(dp(4), 0, dp(14), dp(4))
            setOnClickListener { finish() }
        })
        head.addView(TextView(this).apply { text = "骑行报告"; textSize = 22f; setTextColor(S.TEXT); typeface = Typeface.DEFAULT_BOLD })
        root.addView(head)

        // 周期控件：月度 | 年度     ‹ 2026年12月 ›
        val ctl = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(10), dp(10), dp(6)) }
        val modeBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = S.round(this@RideReportActivity, S.BG, 14f, S.STROKE)
        }
        tabMonth = TextView(this).apply { text = "月度"; textSize = 13f; gravity = Gravity.CENTER; setPadding(dp(14), dp(6), dp(14), dp(6)); setOnClickListener { setMonthMode(true) } }
        tabYear = TextView(this).apply { text = "年度"; textSize = 13f; gravity = Gravity.CENTER; setPadding(dp(14), dp(6), dp(14), dp(6)); setOnClickListener { setMonthMode(false) } }
        modeBox.addView(tabMonth)
        modeBox.addView(tabYear)
        ctl.addView(modeBox)
        ctl.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        prevBtn = TextView(this).apply {
            text = "‹"; textSize = 24f; setTextColor(S.TEXT); gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), dp(4))
            setOnClickListener { step(-1) }
        }
        periodLabel = TextView(this).apply { textSize = 16f; setTextColor(S.TEXT); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER }
        nextBtn = TextView(this).apply {
            text = "›"; textSize = 24f; setTextColor(S.TEXT); gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), dp(4))
            setOnClickListener { step(1) }
        }
        ctl.addView(prevBtn)
        ctl.addView(periodLabel)
        ctl.addView(nextBtn)
        root.addView(ctl)

        // 内容滚动区
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(16)) }
        root.addView(ScrollView(this).apply {
            setBackgroundColor(S.BG)
            isFillViewport = true
            addView(content)
            clipToPadding = true
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // 底部：分享海报
        val bottom = LinearLayout(this).apply { setPadding(dp(16), dp(6), dp(16), dp(10)) }
        bottom.addView(TextView(this).apply {
            text = "分享海报"; textSize = 15f; setTextColor(android.graphics.Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER; includeFontPadding = false
            background = S.gradient(this@RideReportActivity, 14f)
            setOnClickListener { sharePoster() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))
        root.addView(bottom)

        root.setOnApplyWindowInsetsListener { v, ins ->
            val top: Int
            val bottomIn: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val sb = ins.getInsets(WindowInsets.Type.systemBars())
                top = sb.top; bottomIn = sb.bottom
            } else {
                @Suppress("DEPRECATION")
                top = ins.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottomIn = ins.systemWindowInsetBottom
            }
            v.setPadding(0, top, 0, bottomIn)
            ins
        }
        setContentView(root)
        rebuild()
    }

    // ---------------- 周期切换 ----------------

    private fun paintMode() {
        val mSel = month >= 0
        for ((tv, sel) in listOf(tabMonth to mSel, tabYear to !mSel)) {
            tv.setTextColor(if (sel) android.graphics.Color.WHITE else S.SUB)
            tv.typeface = if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            tv.background = if (sel) GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(S.PINK, S.PURPLE)).apply {
                cornerRadius = dpf(11f)
            } else null
        }
    }

    private fun setMonthMode(isMonth: Boolean) {
        if (isMonth && month < 0) {
            val c = Calendar.getInstance()
            month = if (year == c.get(Calendar.YEAR)) c.get(Calendar.MONTH) else (lastMonthWithData(year) ?: 11)
        } else if (!isMonth && month >= 0) {
            month = -1
        }
        rebuild()
    }

    private fun lastMonthWithData(y: Int): Int? {
        val cal = Calendar.getInstance()
        var best: Int? = null
        for (s in all) {
            cal.timeInMillis = s.start
            if (cal.get(Calendar.YEAR) == y) {
                val m = cal.get(Calendar.MONTH)
                if (best == null || m > best) best = m
            }
        }
        return best
    }

    private fun step(delta: Int) {
        val now = Calendar.getInstance()
        if (month >= 0) {
            val c = Calendar.getInstance()
            c.clear(); c.set(year, month, 1)
            c.add(Calendar.MONTH, delta)
            val ny = c.get(Calendar.YEAR); val nm = c.get(Calendar.MONTH)
            if (ny > now.get(Calendar.YEAR) || (ny == now.get(Calendar.YEAR) && nm > now.get(Calendar.MONTH))) return
            year = ny; month = nm
        } else {
            val ny = year + delta
            if (ny > now.get(Calendar.YEAR)) return
            year = ny
        }
        rebuild()
    }

    // ---------------- 报告内容 ----------------

    private fun rebuild() {
        paintMode()
        val isMonthView = month >= 0
        val now = Calendar.getInstance()
        val curY = now.get(Calendar.YEAR); val curM = now.get(Calendar.MONTH)
        periodLabel.text = if (isMonthView) "${year}年${month + 1}月" else "${year}年"
        val atEnd = if (isMonthView) (year > curY || (year == curY && month >= curM)) else year >= curY
        nextBtn.isEnabled = !atEnd
        nextBtn.setTextColor(if (atEnd) S.STROKE else S.TEXT)
        content.removeAllViews()

        val cal = Calendar.getInstance()
        fun yOf(ms: Long): Int { cal.timeInMillis = ms; return cal.get(Calendar.YEAR) }
        fun mOf(ms: Long): Int { cal.timeInMillis = ms; return cal.get(Calendar.MONTH) }

        val rides = all.filter { if (isMonthView) (yOf(it.start) == year && mOf(it.start) == month) else yOf(it.start) == year }.sortedBy { it.start }

        // 本期起止（用来算期间内新解锁的成就）
        cal.clear(); cal.set(year, if (isMonthView) month else 0, 1, 0, 0, 0)
        val periodStart = cal.timeInMillis
        cal.clear(); cal.set(year, if (isMonthView) month else 0, 1, 0, 0, 0)
        if (isMonthView) cal.add(Calendar.MONTH, 1) else cal.add(Calendar.YEAR, 1)
        val periodNext = cal.timeInMillis

        val isCurrent = if (isMonthView) (year == curY && month == curM) else year == curY
        if (rides.isEmpty()) {
            content.addView(TextView(this).apply {
                text = if (isMonthView) "这个月还没有骑行记录" else "这一年还没有骑行记录"
                textSize = 14f; setTextColor(S.SUB); gravity = Gravity.CENTER
                setPadding(0, dp(60), 0, 0)
            })
            return
        }

        // ---- 基础数据 ----
        val count = rides.size
        val totalM = rides.sumOf { it.meters }
        val totalSec = rides.sumOf { it.durationSec }
        val avgKmh = if (totalSec > 0) totalM / totalSec * 3.6 else 0.0
        val best = rides.maxByOrNull { it.meters }
        val fastest = rides.maxByOrNull { it.maxKmh }
        val fastestOk = fastest != null && fastest.maxKmh > 0f

        // 骑行天数 / 最长连续天数
        val dayCount = HashMap<Int, Int>()
        for (s in rides) {
            cal.timeInMillis = s.start
            cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
            val dk = (cal.timeInMillis / 86400000L).toInt()
            dayCount[dk] = (dayCount[dk] ?: 0) + 1
        }
        val daysRidden = dayCount.size
        var streak = 0; var run = 0; var prev = Int.MIN_VALUE
        for (d in dayCount.keys.sorted()) { run = if (d == prev + 1) run + 1 else 1; prev = d; if (run > streak) streak = run }

        // 最常骑的星期 / 时段
        val wdName = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")
        val slotName = arrayOf("凌晨 (0-6点)", "早上 (6-10点)", "白天 (10-16点)", "傍晚 (16-20点)", "夜晚 (20-24点)")
        val wdCnt = IntArray(7)
        val slotCnt = IntArray(5)
        for (s in rides) {
            cal.timeInMillis = s.start
            wdCnt[cal.get(Calendar.DAY_OF_WEEK) - 1]++
            val h = cal.get(Calendar.HOUR_OF_DAY)
            slotCnt[when { h < 6 -> 0; h < 10 -> 1; h < 16 -> 2; h < 20 -> 3; else -> 4 }]++
        }
        val topWd = wdCnt.indices.maxByOrNull { wdCnt[it] } ?: 0
        val topSlot = slotCnt.indices.maxByOrNull { slotCnt[it] } ?: 0

        // 上一期（上月 / 去年）
        val prevRides: List<TrackSummary>
        if (isMonthView) {
            val pm = if (month == 0) 11 else month - 1
            val py = if (month == 0) year - 1 else year
            prevRides = all.filter { yOf(it.start) == py && mOf(it.start) == pm }
        } else {
            prevRides = all.filter { yOf(it.start) == year - 1 }
        }
        val prevM = prevRides.sumOf { it.meters }
        val prevN = prevRides.size
        val prevSec = prevRides.sumOf { it.durationSec }

        // 每日 / 每月 柱状图数据
        val bars: List<Pair<String, Double>>
        val monthMeters = DoubleArray(12)
        val monthCounts = IntArray(12)
        if (isMonthView) {
            val dim = Calendar.getInstance().apply { clear(); set(year, month, 1) }.getActualMaximum(Calendar.DAY_OF_MONTH)
            val arr = DoubleArray(dim + 1)
            for (s in rides) { cal.timeInMillis = s.start; arr[cal.get(Calendar.DAY_OF_MONTH)] += s.meters }
            bars = (1..dim).map { d -> (if (d == 1 || d % 5 == 0) "$d" else "") to arr[d] }
        } else {
            for (s in rides) {
                cal.timeInMillis = s.start
                val m = cal.get(Calendar.MONTH)
                monthMeters[m] += s.meters
                monthCounts[m]++
            }
            bars = (0..11).map { m -> "${m + 1}" to monthMeters[m] }
        }

        // 本期新解锁的成就
        val newAch: List<Achievements.Ach> = try {
            val nowA = Achievements.compute(all.filter { it.start < periodNext })
            val oldA = Achievements.compute(all.filter { it.start < periodStart })
            nowA.filterIndexed { i, a -> a.unlocked && i < oldA.size && !oldA[i].unlocked }
        } catch (_: Exception) { emptyList() }

        // ---- 1. 标题 + 核心数字 ----
        val headCard = card()
        headCard.addView(label(if (isMonthView) "${year}年${month + 1}月 · 骑行报告" else "${year} 年度骑行报告", 18f, S.TEXT, bold = true))
        if (isCurrent) headCard.addView(label("进行中 · 截至 ${curM + 1}月${now.get(Calendar.DAY_OF_MONTH)}日", 12f, S.AMBER).apply { setPadding(0, dp(4), 0, 0) })
        val cells: List<Pair<String, String>> = if (isMonthView)
            listOf("骑行次数" to "$count 次", "总里程" to NavStyle.distText(totalM.roundToInt()), "总时长" to NavStyle.durText(totalSec), "总均速" to "%.1f km/h".format(avgKmh))
        else
            listOf("骑行次数" to "$count 次", "总里程" to NavStyle.distText(totalM.roundToInt()), "总时长" to NavStyle.durText(totalSec), "骑行天数" to "$daysRidden 天")
        headCard.addView(statGrid(cells))
        content.addView(wrapMargin(headCard))

        // ---- 2. 环比 / 同比 ----
        val cmp = card()
        cmp.addView(label(if (isMonthView) "与上月对比" else "与去年对比", 14f, S.TEXT, bold = true))
        if (prevN == 0 && prevM <= 0.0) {
            cmp.addView(note(if (isMonthView) "上月没有骑行记录" else "去年没有骑行记录"))
        } else {
            fun row(name: String, cur: Double, prv: Double): View {
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, 0) }
                r.addView(label(name, 13f, S.SUB), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val pct = if (prv <= 0.0) Double.NaN else (cur - prv) / prv * 100.0
                val txt: String
                val col: Int
                if (pct.isNaN()) { txt = "—"; col = S.SUB }
                else { txt = (if (pct >= 0) "+" else "") + "%.0f%%".format(pct); col = if (pct >= 0) S.GREEN else S.RED }
                r.addView(label(txt, 14f, col, bold = true))
                return r
            }
            cmp.addView(row("里程", totalM, prevM))
            cmp.addView(row("次数", count.toDouble(), prevN.toDouble()))
            cmp.addView(row("时长", totalSec.toDouble(), prevSec.toDouble()))
        }
        content.addView(wrapMargin(cmp))

        // ---- 3. 分布柱状图 ----
        val distCard = card()
        distCard.addView(label(if (isMonthView) "每日里程（公里）" else "每月里程（公里）", 14f, S.TEXT, bold = true))
        val maxV = bars.maxOfOrNull { it.second } ?: 0.0
        val chartH = dp(96)
        val chart = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM; setPadding(0, dp(8), 0, 0) }
        for ((lab, v) in bars) {
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            if (!isMonthView) col.addView(label(if (v > 0) "%.1f".format(v / 1000.0) else "", 9f, S.TEXT))
            val bh = if (maxV <= 0.0 || v <= 0.0) dp(2) else max(dp(4), (v / maxV * chartH).toInt())
            val bar = View(this).apply { background = S.round(this@RideReportActivity, if (v > 0.0) S.PINK else S.STROKE, 4f) }
            col.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, bh).apply {
                leftMargin = dp(1); rightMargin = dp(1); topMargin = dp(2)
            })
            col.addView(label(lab, 9f, S.SUB).apply { gravity = Gravity.CENTER })
            chart.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        distCard.addView(chart, lpMatch(top = 10))
        if (isMonthView) {
            val bestDay = bars.withIndex().maxByOrNull { it.value.second }
            if (bestDay != null && bestDay.value.second > 0.0) {
                distCard.addView(note("最高一天：${month + 1}月${bestDay.index + 1}日 · ${NavStyle.distText(bestDay.value.second.roundToInt())}"))
            }
        }
        content.addView(wrapMargin(distCard))

        // ---- 4. 亮点 ----
        val dfDay = SimpleDateFormat("M月d日", Locale.CHINA)
        val hl = card()
        hl.addView(label("亮点", 14f, S.TEXT, bold = true))
        if (!isMonthView) {
            val topM = monthMeters.indices.maxByOrNull { monthMeters[it] } ?: 0
            hl.addView(kvRow("最活跃月份", "${topM + 1}月（${monthCounts[topM]} 次 · ${NavStyle.distText(monthMeters[topM].roundToInt())}）"))
        }
        if (best != null) {
            hl.addView(label("单次最长", 12f, S.SUB).apply { setPadding(0, dp(10), 0, 0) })
            val rowB = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, 0) }
            val th = TrackThumbView(this)
            rowB.addView(th, LinearLayout.LayoutParams(dp(68), dp(68)))
            th.load(this, best.id)
            val bc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
            bc.addView(label(dfDay.format(Date(best.start)) + " · " + NavStyle.distText(best.meters.roundToInt()), 15f, S.TEXT, bold = true))
            bc.addView(label("时长 ${NavStyle.durText(best.durationSec)} · 均速 %.1f km/h · 最高 ${best.maxKmh.roundToInt()} km/h".format(best.avgKmh), 12f, S.SUB).apply { setPadding(0, dp(2), 0, 0) })
            rowB.addView(bc, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            hl.addView(rowB)
        }
        if (fastestOk && fastest != null) {
            hl.addView(kvRow("最快瞬间", "${fastest.maxKmh.roundToInt()} km/h · ${dfDay.format(Date(fastest.start))}"))
        }
        content.addView(wrapMargin(hl))

        // ---- 5. 骑行习惯 ----
        val hb = card()
        hb.addView(label("骑行习惯", 14f, S.TEXT, bold = true))
        hb.addView(kvRow("最常骑的日子", "${wdName[topWd]}（${wdCnt[topWd]} 次）"))
        hb.addView(kvRow("常用出发时段", "${slotName[topSlot]}· ${slotCnt[topSlot]} 次"))
        hb.addView(kvRow("最长连续骑行", "$streak 天"))
        if (isMonthView) hb.addView(kvRow("骑行天数", "$daysRidden 天"))
        content.addView(wrapMargin(hb))

        // ---- 6. 本期新解锁成就 ----
        if (newAch.isNotEmpty()) {
            val ac = card()
            ac.addView(label(if (isMonthView) "本月新解锁成就" else "今年新解锁成就", 14f, S.TEXT, bold = true))
            for (a in newAch) {
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, 0) }
                r.addView(BadgeView(this@RideReportActivity).apply { icon = a.icon; unlocked = true }, LinearLayout.LayoutParams(dp(40), dp(40)))
                val c2 = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
                c2.addView(label(a.title, 14f, S.TEXT, bold = true))
                c2.addView(label(a.desc, 11f, S.SUB))
                r.addView(c2, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                ac.addView(r)
            }
            content.addView(wrapMargin(ac))
        }

        // ---- 7. 年度：里程趣味换算 + 成就累计 ----
        if (!isMonthView) {
            val fc = card()
            fc.addView(label("今年里程换算", 14f, S.TEXT, bold = true))
            val km = totalM / 1000.0
            fc.addView(label("🚗 约等于北京到上海 %.1f 趟（1214 公里）".format(km / 1214.0), 13f, S.CYAN).apply { setPadding(0, dp(8), 0, 0) })
            fc.addView(label("🛣️ 约等于绕北京六环 %.1f 圈（187.6 公里）".format(km / 187.6), 13f, S.CYAN).apply { setPadding(0, dp(4), 0, 0) })
            val totalAch = try { Achievements.compute(all.filter { it.start < periodNext }).count { it.unlocked } } catch (_: Exception) { 0 }
            fc.addView(label("🏅 累计解锁成就 $totalAch / 20", 13f, S.PINK, bold = true).apply { setPadding(0, dp(8), 0, 0) })
            content.addView(wrapMargin(fc))
        }
    }

    // ---------------- 分享海报 ----------------

    private fun sharePoster() {
        if (shareBusy) return
        shareBusy = true
        val y = year
        val m = month
        val data = all
        Thread {
            val bmp = try { ReportPoster.render(this, y, m, data) } catch (_: Exception) { null }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                shareBusy = false
                if (bmp == null) { toast("生成海报失败"); return@runOnUiThread }
                if (!ReportPoster.share(this, bmp, y, m)) toast("分享失败：没有可以接收图片的应用")
            }
        }.start()
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    // ---------------- 小组件 ----------------

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = S.round(this@RideReportActivity, S.CARD_SOLID, 18f, S.STROKE)
    }

    private fun wrapMargin(v: View): View = FrameLayout(this).apply {
        setPadding(0, 0, 0, dp(12))
        addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun lpMatch(top: Int = 0) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(top)
    }

    private fun label(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = t
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun note(t: String) = label(t, 11f, S.SUB).apply { setPadding(0, dp(6), 0, 0); setLineSpacing(dpf(2f), 1f) }

    private fun kvRow(name: String, value: String): View {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, 0) }
        r.addView(label(name, 13f, S.SUB), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        r.addView(label(value, 13f, S.TEXT, bold = true))
        return r
    }

    private fun statGrid(cells: List<Pair<String, String>>): View {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var i = 0
        while (i < cells.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
            for (j in i until minOf(i + 2, cells.size)) {
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                col.addView(label(cells[j].second, 19f, S.CYAN, bold = true))
                col.addView(label(cells[j].first, 11f, S.SUB))
                row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            if (row.childCount == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            wrap.addView(row)
            i += 2
        }
        return wrap
    }
}
