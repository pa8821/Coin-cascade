package com.coincascade.game

import android.content.Context
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sqrt

data class Generator(
    val name: String,
    val emoji: String,
    val baseCost: Double,
    val baseRate: Double,
)

object Catalog {
    val generators = listOf(
        Generator("Copper Pickaxe", "⛏️", 15.0, 0.1),
        Generator("Mine Cart", "🛒", 100.0, 1.0),
        Generator("Dwarf Crew", "🧔", 1_100.0, 8.0),
        Generator("Drill Rig", "🛠️", 12_000.0, 47.0),
        Generator("Dynamite Lab", "🧨", 130_000.0, 260.0),
        Generator("Gold River", "🏞️", 1.4e6, 1_400.0),
        Generator("Crystal Cave", "💎", 2.0e7, 7_800.0),
        Generator("Dragon Hoard", "🐉", 3.3e8, 44_000.0),
        Generator("Moon Mine", "🌙", 5.1e9, 260_000.0),
        Generator("Coin Galaxy", "🌌", 7.5e10, 1.6e6),
    )

    /** Owning this many of a generator doubles its output (each step). */
    val milestones = listOf(10, 25, 50, 100, 150, 200, 300, 400, 500)

    const val COST_GROWTH = 1.15
    const val TAP_BASE_COST = 50.0
    const val TAP_COST_GROWTH = 1.55
}

class GameState(context: Context) {

    private val prefs = context.getSharedPreferences("save", Context.MODE_PRIVATE)

    var coins = 0.0
    var runEarned = 0.0          // earned since last prestige
    var lifetimeEarned = 0.0
    var tapLevel = 0
    val owned = IntArray(Catalog.generators.size)
    var gems = 0                 // prestige currency, +10% income each
    var boostUntil = 0L          // wall-clock ms
    var boostMult = 1.0
    var lastSeen = 0L
    var dailyStreak = 0
    var lastDailyDay = -1L
    var nextFreeSpinAt = 0L
    var totalTaps = 0L

    init { load() }

    // ---- Economy ---------------------------------------------------------

    fun prestigeMult() = 1.0 + gems * 0.10

    fun boostActive(now: Long = System.currentTimeMillis()) = now < boostUntil

    fun activeBoost(now: Long = System.currentTimeMillis()) = if (boostActive(now)) boostMult else 1.0

    fun milestoneMult(i: Int): Double {
        val reached = Catalog.milestones.count { owned[i] >= it }
        return 2.0.pow(reached)
    }

    fun nextMilestone(i: Int): Int? = Catalog.milestones.firstOrNull { owned[i] < it }

    fun generatorRate(i: Int) =
        Catalog.generators[i].baseRate * milestoneMult(i) * prestigeMult()

    /** Coins per second, without temporary boosts. */
    fun baseCps(): Double =
        Catalog.generators.indices.sumOf { owned[it] * generatorRate(it) }

    fun cps(now: Long = System.currentTimeMillis()) = baseCps() * activeBoost(now)

    fun tapValue(): Double =
        ((1.0 + tapLevel) * 1.25.pow(tapLevel / 5) * prestigeMult() + baseCps() * 0.03) * activeBoost()

    fun generatorCost(i: Int): Double =
        Catalog.generators[i].baseCost * Catalog.COST_GROWTH.pow(owned[i])

    fun tapCost(): Double = Catalog.TAP_BASE_COST * Catalog.TAP_COST_GROWTH.pow(tapLevel)

    fun earn(amount: Double) {
        coins += amount
        runEarned += amount
        lifetimeEarned += amount
    }

    fun buyGenerator(i: Int): Boolean {
        val cost = generatorCost(i)
        if (coins < cost) return false
        coins -= cost
        owned[i]++
        return true
    }

    fun buyTap(): Boolean {
        val cost = tapCost()
        if (coins < cost) return false
        coins -= cost
        tapLevel++
        return true
    }

    fun startBoost(mult: Double, durationMs: Long) {
        val now = System.currentTimeMillis()
        boostMult = if (boostActive(now)) maxOf(boostMult, mult) else mult
        boostUntil = maxOf(boostUntil, now) + durationMs
    }

    // ---- Prestige --------------------------------------------------------

    fun gemsOnPrestige(): Int = floor(sqrt(runEarned / 1e6)).toInt()

    fun prestige() {
        gems += gemsOnPrestige()
        coins = 0.0
        runEarned = 0.0
        tapLevel = 0
        owned.fill(0)
        boostUntil = 0L
    }

    // ---- Daily -----------------------------------------------------------

    fun today() = System.currentTimeMillis() / 86_400_000L

    fun dailyAvailable() = lastDailyDay != today()

    /** Streak the user will be on if they claim now. */
    fun pendingStreak() = if (lastDailyDay == today() - 1) dailyStreak + 1 else 1

    fun dailyReward(): Double {
        val streak = pendingStreak().coerceAtMost(30)
        return maxOf(100.0 * streak, baseCps() * 300 * streak)
    }

    fun claimDaily(multiplier: Double) {
        val reward = dailyReward() * multiplier
        dailyStreak = pendingStreak()
        lastDailyDay = today()
        earn(reward)
    }

    // ---- Offline ---------------------------------------------------------

    /** Coins earned while away (half rate, capped at 8 hours). */
    fun offlineEarnings(now: Long = System.currentTimeMillis()): Double {
        if (lastSeen == 0L) return 0.0
        val secs = ((now - lastSeen) / 1000.0).coerceIn(0.0, 8 * 3600.0)
        if (secs < 60) return 0.0
        return baseCps() * secs * 0.5
    }

    // ---- Persistence -----------------------------------------------------

    private fun putD(e: android.content.SharedPreferences.Editor, k: String, v: Double) =
        e.putLong(k, java.lang.Double.doubleToRawLongBits(v))

    private fun getD(k: String) =
        java.lang.Double.longBitsToDouble(prefs.getLong(k, java.lang.Double.doubleToRawLongBits(0.0)))

    fun save() {
        val e = prefs.edit()
        putD(e, "coins", coins)
        putD(e, "runEarned", runEarned)
        putD(e, "lifetimeEarned", lifetimeEarned)
        putD(e, "boostMult", boostMult)
        e.putInt("tapLevel", tapLevel)
        e.putInt("gems", gems)
        e.putLong("boostUntil", boostUntil)
        e.putLong("lastSeen", System.currentTimeMillis())
        e.putInt("dailyStreak", dailyStreak)
        e.putLong("lastDailyDay", lastDailyDay)
        e.putLong("nextFreeSpinAt", nextFreeSpinAt)
        e.putLong("totalTaps", totalTaps)
        e.putString("owned", owned.joinToString(","))
        e.apply()
    }

    private fun load() {
        coins = getD("coins")
        runEarned = getD("runEarned")
        lifetimeEarned = getD("lifetimeEarned")
        boostMult = getD("boostMult").takeIf { it > 0 } ?: 1.0
        tapLevel = prefs.getInt("tapLevel", 0)
        gems = prefs.getInt("gems", 0)
        boostUntil = prefs.getLong("boostUntil", 0L)
        lastSeen = prefs.getLong("lastSeen", 0L)
        dailyStreak = prefs.getInt("dailyStreak", 0)
        lastDailyDay = prefs.getLong("lastDailyDay", -1L)
        nextFreeSpinAt = prefs.getLong("nextFreeSpinAt", 0L)
        totalTaps = prefs.getLong("totalTaps", 0L)
        prefs.getString("owned", null)?.split(",")?.forEachIndexed { i, s ->
            if (i < owned.size) owned[i] = s.toIntOrNull() ?: 0
        }
    }
}

object Fmt {
    private val suffixes = listOf("", "K", "M", "B", "T", "Qa", "Qi", "Sx", "Sp", "Oc", "No", "Dc")

    fun num(v: Double): String {
        if (v < 1000) return if (v < 10 && v % 1.0 != 0.0) "%.1f".format(v) else "%.0f".format(floor(v))
        var x = v
        var i = 0
        while (x >= 1000 && i < suffixes.size - 1) { x /= 1000; i++ }
        if (x >= 1000) return "%.2e".format(v)
        return "%.2f%s".format(x, suffixes[i])
    }

    fun duration(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return when {
            s >= 3600 -> "%dh %02dm".format(s / 3600, (s % 3600) / 60)
            s >= 60 -> "%dm %02ds".format(s / 60, s % 60)
            else -> "${s}s"
        }
    }
}
