package com.example.motonav

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 版本：跟随 App 版本，见 MainActivity.kt 里的 APP_VERSION（v8.4 新增）
 *
 * 骑行轨迹历史列表：日期时间、里程、时长、均速、最高速；点进去看地图回放，可删除
 */
class TrackHistoryActivity : AppCompatActivity() {
    private val S = NavStyle
    private fun dp(v: Int) = S.dpi(this, v)
    private lateinit var listBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        window.statusBarColor = S.BG
        window.navigationBarColor = S.BG

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(S.BG)
            setPadding(dp(16), dp(14), dp(16), dp(24))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val back = TextView(this).apply {
            text = "‹"; textSize = 30f; setTextColor(S.TEXT); gravity = Gravity.CENTER
            setPadding(dp(4), 0, dp(14), dp(4))
            setOnClickListener { finish() }
        }
        head.addView(back)
        head.addView(TextView(this).apply {
            text = "骑行轨迹"; textSize = 22f; setTextColor(S.TEXT); typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(head)
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, 0) }
        root.addView(listBox)
        setContentView(ScrollView(this).apply {
            setBackgroundColor(S.BG)
            isFillViewport = true
            addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        listBox.removeAllViews()
        val list = TrackStore.listSummaries(this)
        if (list.isEmpty()) {
            listBox.addView(TextView(this).apply {
                text = "还没有骑行记录\n连上圆屏后骑车出发会自动开始记录"
                textSize = 14f
                setTextColor(S.SUB)
                gravity = Gravity.CENTER
                setPadding(0, dp(60), 0, 0)
                setLineSpacing(dp(6).toFloat(), 1f)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return
        }
        val df = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA)
        for (s in list) listBox.addView(card(s, df.format(Date(s.start))))
    }

    private fun card(s: TrackSummary, whenText: String): FrameLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(6))
            background = S.round(this@TrackHistoryActivity, S.CARD_SOLID, 18f, S.STROKE)
        }
        val title = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        title.addView(TextView(this).apply {
            text = whenText
            textSize = 16f
            setTextColor(S.TEXT)
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (s.recovered) {
            title.addView(TextView(this).apply {
                text = "已恢复"
                textSize = 11f
                setTextColor(S.AMBER)
                setPadding(dp(8), dp(2), dp(8), dp(2))
                background = S.round(this@TrackHistoryActivity, S.CARD2, 8f)
            })
        }
        box.addView(title)
        box.addView(TextView(this).apply {
            text = TrackStore.summaryLine(s)
            textSize = 13f
            setTextColor(S.SUB)
            setPadding(0, dp(6), 0, 0)
        })
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(2), 0, 0)
        }
        actions.addView(TextView(this).apply {
            text = "删除"
            textSize = 13f
            setTextColor(S.RED)
            setPadding(dp(12), dp(8), dp(4), dp(6))
            setOnClickListener { confirmDelete(s) }
        })
        box.addView(actions)
        val wrap = FrameLayout(this).apply {
            setPadding(0, 0, 0, dp(12))
            addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        box.setOnClickListener {
            startActivity(
                Intent(this@TrackHistoryActivity, TrackDetailActivity::class.java)
                    .putExtra(TrackDetailActivity.EXTRA_ID, s.id)
            )
        }
        return wrap
    }

    private fun confirmDelete(s: TrackSummary) {
        android.app.AlertDialog.Builder(this, android.app.AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle("删除这条骑行轨迹？")
            .setMessage(TrackStore.summaryLine(s))
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                TrackStore.delete(this, s.id)
                Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show()
                reload()
            }
            .show()
    }
}
