package com.example.motonav

import java.util.Calendar
import kotlin.math.roundToInt

/**
 * 版本：跟随 App 版本，见 MainActivity.kt 里的 APP_VERSION（v8.5.7 从 MainActivity 抽出，供统计页 / 结束小结 / 骑行报告共用）
 *
 * 成就系统的定义和计算：全部从本地轨迹摘要（TrackStore.listSummaries）算出来，不单独存状态
 */
object Achievements {
    class Ach(val icon: String, val title: String, val desc: String, val unlocked: Boolean, val progress: String)

    /** 根据骑行记录列表算成就（列表按任意顺序传都行） */
    fun compute(list: List<TrackSummary>): List<Ach> {
        val count = list.size
        val totalM = list.sumOf { it.meters }
        val totalSec = list.sumOf { it.durationSec }.toLong()
        val maxSingle = list.maxOfOrNull { it.meters } ?: 0.0
        val maxKmh = list.maxOfOrNull { it.maxKmh.toDouble() } ?: 0.0
        val cal = Calendar.getInstance()
        val monthCnt = HashMap<Int, Int>()
        val dayCnt = HashMap<Int, Int>()
        for (s in list) {
            cal.timeInMillis = s.start
            val mk = cal.get(Calendar.YEAR) * 12 + cal.get(Calendar.MONTH)
            monthCnt[mk] = (monthCnt[mk] ?: 0) + 1
            cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
            val dk = (cal.timeInMillis / 86400000L).toInt()
            dayCnt[dk] = (dayCnt[dk] ?: 0) + 1
        }
        val maxMonth = monthCnt.values.maxOrNull() ?: 0
        var streak = 0
        var run = 0
        var prev = Int.MIN_VALUE
        for (d in dayCnt.keys.sorted()) {
            run = if (d == prev + 1) run + 1 else 1
            prev = d
            if (run > streak) streak = run
        }
        fun km(m: Double) = "%.1f".format(m / 1000.0)
        return listOf(
            Ach("🚀", "初次出发", "完成第 1 次骑行", count >= 1, "$count/1 次"),
            Ach("🌱", "短途热身", "累计 50 公里", totalM >= 50000, "${km(totalM)}/50"),
            Ach("🏅", "百公里", "累计 100 公里", totalM >= 100000, "${km(totalM)}/100"),
            Ach("🎖️", "五百公里", "累计 500 公里", totalM >= 500000, "${km(totalM)}/500"),
            Ach("🏆", "千里马", "累计 1000 公里", totalM >= 1000000, "${km(totalM)}/1000"),
            Ach("🏔️", "五千公里", "累计 5000 公里", totalM >= 5000000, "${km(totalM)}/5000"),
            Ach("🌏", "万里长征", "累计 10000 公里", totalM >= 10000000, "${km(totalM)}/10000"),
            Ach("💎", "两万公里", "累计 20000 公里", totalM >= 20000000, "${km(totalM)}/20000"),
            Ach("👑", "五万公里", "累计 50000 公里", totalM >= 50000000, "${km(totalM)}/50000"),
            Ach("🛵", "短途兜风", "单次骑行 10 公里", maxSingle >= 10000, "${km(maxSingle)}/10"),
            Ach("🧭", "城际穿梭", "单次骑行 20 公里", maxSingle >= 20000, "${km(maxSingle)}/20"),
            Ach("🗺️", "半日远征", "单次骑行 50 公里", maxSingle >= 50000, "${km(maxSingle)}/50"),
            Ach("🛣️", "长途挑战", "单次骑行 100 公里", maxSingle >= 100000, "${km(maxSingle)}/100"),
            Ach("🏍️", "小试速度", "最高时速 40 km/h", maxKmh >= 40, "${maxKmh.roundToInt()}/40"),
            Ach("⚡", "破风", "最高时速 80 km/h", maxKmh >= 80, "${maxKmh.roundToInt()}/80"),
            Ach("🔥", "极速", "最高时速 120 km/h", maxKmh >= 120, "${maxKmh.roundToInt()}/120"),
            Ach("📅", "月度全勤", "单月骑行 30 次", maxMonth >= 30, "$maxMonth/30 次"),
            Ach("📆", "一周不断", "连续 7 天骑行", streak >= 7, "$streak/7 天"),
            Ach("⏱️", "十小时", "累计骑行 10 小时", totalSec >= 36000, "${totalSec / 60}/600 分"),
            Ach("⏳", "百小时", "累计骑行 100 小时", totalSec >= 360000, "${totalSec / 3600}/100 时")
        )
    }
}
