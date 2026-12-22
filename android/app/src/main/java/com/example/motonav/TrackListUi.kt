package com.example.motonav

import android.content.Intent
import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 版本：跟随 App 版本，见 MainActivity.kt 里的 APP_VERSION（v8.5 新增）
 *
 * 骑行轨迹列表（卡片 + 缩略图）：App 底栏「骑行记录」页和 TrackHistoryActivity 共用
 */
object TrackListUi {
    private val S = NavStyle

    /** 把轨迹卡片填进 box；onChanged 在删除后调用，让调用方自己刷新 */
    fun render(activity: AppCompatActivity, box: LinearLayout, onChanged: () -> Unit) {
        box.removeAllViews()
        val list = TrackStore.listSummaries(activity)
        if (list.isEmpty()) {
            box.addView(TextView(activity).apply {
                text = "还没有骑行记录\n连上圆屏后骑车出发会自动开始记录"
                textSize = 14f
                setTextColor(S.SUB)
                gravity = Gravity.CENTER
                setPadding(0, S.dpi(activity, 60), 0, 0)
                setLineSpacing(S.dpi(activity, 6).toFloat(), 1f)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return
        }
        val df = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA)
        val mf = SimpleDateFormat("yyyy年M月", Locale.CHINA)
        // v8.5.6 按月分组：每组前加一行小标题（这个月骑了几次、共多少公里）
        val byMonth = LinkedHashMap<String, ArrayList<TrackSummary>>()
        for (s in list) byMonth.getOrPut(mf.format(Date(s.start))) { ArrayList() }.add(s)
        for ((month, items) in byMonth) {
            val totalM = items.sumOf { it.meters }
            box.addView(TextView(activity).apply {
                text = "$month · ${items.size} 次 · ${NavStyle.distText(Math.round(totalM).toInt())}"
                textSize = 12f
                setTextColor(S.PINK)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(S.dpi(activity, 2), S.dpi(activity, 10), 0, S.dpi(activity, 6))
            })
            for (s in items) box.addView(card(activity, s, df.format(Date(s.start)), onChanged))
        }
    }

    private fun card(activity: AppCompatActivity, s: TrackSummary, whenText: String, onChanged: () -> Unit): FrameLayout {
        val dp = { v: Int -> S.dpi(activity, v) }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(12), dp(12), dp(8))
            background = S.round(activity, S.CARD_SOLID, 18f, S.STROKE)
        }
        val thumb = TrackThumbView(activity)
        box.addView(thumb, LinearLayout.LayoutParams(dp(76), dp(76)))
        thumb.load(activity, s.id)

        val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        val title = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        title.addView(TextView(activity).apply {
            text = whenText
            textSize = 16f
            setTextColor(S.TEXT)
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (s.recovered) {
            title.addView(TextView(activity).apply {
                text = "已恢复"
                textSize = 11f
                setTextColor(S.AMBER)
                setPadding(dp(8), dp(2), dp(8), dp(2))
                background = S.round(activity, S.CARD2, 8f)
            })
        }
        col.addView(title)
        col.addView(TextView(activity).apply {
            text = TrackStore.summaryLine(s)
            textSize = 13f
            setTextColor(S.SUB)
            setPadding(0, dp(4), 0, 0)
        })
        val actions = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        actions.addView(TextView(activity).apply {
            text = "删除"
            textSize = 13f
            setTextColor(S.RED)
            setPadding(dp(12), dp(6), dp(4), dp(4))
            setOnClickListener { confirmDelete(activity, s, onChanged) }
        })
        col.addView(actions)
        box.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val wrap = FrameLayout(activity).apply {
            setPadding(0, 0, 0, dp(12))
            addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        box.setOnClickListener {
            activity.startActivity(
                Intent(activity, TrackDetailActivity::class.java).putExtra(TrackDetailActivity.EXTRA_ID, s.id)
            )
        }
        return wrap
    }

    private fun confirmDelete(activity: AppCompatActivity, s: TrackSummary, onChanged: () -> Unit) {
        android.app.AlertDialog.Builder(activity, android.app.AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle("删除这条骑行轨迹？")
            .setMessage(TrackStore.summaryLine(s))
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                TrackStore.delete(activity, s.id)
                Toast.makeText(activity, "已删除", Toast.LENGTH_SHORT).show()
                onChanged()
            }
            .show()
    }
}
