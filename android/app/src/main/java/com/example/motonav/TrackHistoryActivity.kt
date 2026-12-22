package com.example.motonav

import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * 版本：跟随 App 版本，见 MainActivity.kt 里的 APP_VERSION（v8.4 新增，v8.5 修复状态栏重叠、加缩略图）
 *
 * 骑行轨迹历史列表：日期时间、里程、时长、均速、最高速 + 缩略图；点进去看地图回放，可删除
 * v8.5 起 App 底栏「骑行记录」页直接显示同一个列表（TrackListUi），这个页面保留备用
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
            // v8.5 修复「骑行轨迹」标题和状态栏重合：新版安卓页面会画到状态栏下面，按系统栏高度留出空白
            clipToPadding = true
            setOnApplyWindowInsetsListener { v, ins ->
                val top: Int
                val bottom: Int
                if (Build.VERSION.SDK_INT >= 30) {
                    val sb = ins.getInsets(WindowInsets.Type.systemBars())
                    top = sb.top; bottom = sb.bottom
                } else {
                    @Suppress("DEPRECATION")
                    top = ins.systemWindowInsetTop
                    @Suppress("DEPRECATION")
                    bottom = ins.systemWindowInsetBottom
                }
                v.setPadding(0, top, 0, bottom)
                ins
            }
        })
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        TrackListUi.render(this, listBox) { reload() }
    }
}
