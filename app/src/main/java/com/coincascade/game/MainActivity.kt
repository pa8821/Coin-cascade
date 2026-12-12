package com.coincascade.game

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import kotlin.random.Random

class MainActivity : Activity() {

    private lateinit var state: GameState
    private lateinit var ads: AdManager

    private lateinit var coinsText: TextView
    private lateinit var cpsText: TextView
    private lateinit var boostText: TextView
    private lateinit var comboText: TextView
    private lateinit var tapCoin: TextView
    private lateinit var fxLayer: FrameLayout
    private lateinit var btnSpin: Button
    private lateinit var btnDaily: Button
    private lateinit var btnPrestige: Button
    private lateinit var btnBoost: Button

    private val handler = Handler(Looper.getMainLooper())
    private var lastTick = 0L
    private var lastSave = 0L

    // Combo: rapid taps build a multiplier
    private var combo = 0
    private var lastTapAt = 0L

    // Golden coin
    private var goldenView: View? = null
    private var nextGoldenAt = 0L

    private var stoppedAt = 0L
    private var dialogOpen = false

    private data class Row(val cost: Button, val info: TextView)
    private val rows = mutableListOf<Row>()
    private lateinit var tapRow: Row

    // ------------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        state = GameState(this)
        ads = AdManager(this).also { it.init() }

        coinsText = findViewById(R.id.coinsText)
        cpsText = findViewById(R.id.cpsText)
        boostText = findViewById(R.id.boostText)
        comboText = findViewById(R.id.comboText)
        tapCoin = findViewById(R.id.tapCoin)
        fxLayer = findViewById(R.id.fxLayer)
        btnSpin = findViewById(R.id.btnSpin)
        btnDaily = findViewById(R.id.btnDaily)
        btnPrestige = findViewById(R.id.btnPrestige)
        btnBoost = findViewById(R.id.btnBoost)

        setupTap()
        buildUpgradeRows()
        setupBanner()

        btnDaily.setOnClickListener { showDaily() }
        btnSpin.setOnClickListener { showSpin() }
        btnBoost.setOnClickListener { offerBoost() }
        btnPrestige.setOnClickListener { showPrestige() }

        scheduleGolden()
        handler.postDelayed({ checkOffline() }, 600)
    }

    override fun onResume() {
        super.onResume()
        lastTick = SystemClock.elapsedRealtime()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
        state.save()
    }

    override fun onStart() {
        super.onStart()
        if (stoppedAt != 0L) {
            val away = SystemClock.elapsedRealtime() - stoppedAt
            if (away >= AdConfig.APP_OPEN_MIN_AWAY_MS) {
                ads.showAppOpen()
                handler.postDelayed({ checkOffline() }, 400)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!ads.showingFullScreen) stoppedAt = SystemClock.elapsedRealtime()
        state.lastSeen = System.currentTimeMillis()
        state.save()
    }

    // ---- Game loop -----------------------------------------------------

    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val dt = (now - lastTick) / 1000.0
            lastTick = now
            state.earn(state.cps() * dt)

            if (combo > 0 && now - lastTapAt > 900) { combo = 0; comboText.text = "" }
            if (goldenView == null && now >= nextGoldenAt && !dialogOpen) spawnGolden()
            if (now - lastSave > 5000) { state.save(); lastSave = now }

            refreshUi()
            handler.postDelayed(this, 100)
        }
    }

    private fun refreshUi() {
        val now = System.currentTimeMillis()
        coinsText.text = "🪙 ${Fmt.num(state.coins)}"
        cpsText.text = "${Fmt.num(state.cps(now))} / sec  ·  ${Fmt.num(state.tapValue())} / tap" +
            if (state.gems > 0) "  ·  💎 ${state.gems}" else ""

        if (state.boostActive(now)) {
            boostText.visibility = View.VISIBLE
            boostText.text = "🔥 ${"%.0f".format(state.boostMult)}x BOOST — ${Fmt.duration(state.boostUntil - now)}"
        } else boostText.visibility = View.GONE

        btnDaily.text = if (state.dailyAvailable()) "🎁\nDaily!" else "🎁\nDay ${state.dailyStreak}"
        btnDaily.alpha = if (state.dailyAvailable()) 1f else 0.6f
        val spinWait = state.nextFreeSpinAt - now
        btnSpin.text = if (spinWait <= 0) "🎡\nFree Spin!" else "🎡\n${Fmt.duration(spinWait)}"
        val gems = state.gemsOnPrestige()
        btnPrestige.text = if (gems > 0) "💎\n+$gems" else "💎\nPrestige"
        btnBoost.alpha = if (ads.rewardedReady()) 1f else 0.6f

        Catalog.generators.forEachIndexed { i, g ->
            val r = rows[i]
            val cost = state.generatorCost(i)
            r.cost.text = Fmt.num(cost)
            r.cost.isEnabled = state.coins >= cost
            val next = state.nextMilestone(i)
            r.info.text = "Owned ${state.owned[i]}  ·  +${Fmt.num(state.generatorRate(i))}/s each" +
                (next?.let { "\nx2 at $it" } ?: "")
            // Hide far-future generators to keep a sense of discovery
            val visible = i == 0 || state.owned[i - 1] > 0 || state.lifetimeEarned >= g.baseCost * 0.5
            (r.cost.parent as View).visibility = if (visible) View.VISIBLE else View.GONE
        }
        tapRow.cost.text = Fmt.num(state.tapCost())
        tapRow.cost.isEnabled = state.coins >= state.tapCost()
        tapRow.info.text = "Level ${state.tapLevel}  ·  more coins per tap"
    }

    // ---- Tapping -------------------------------------------------------

    private fun setupTap() {
        tapCoin.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    val idx = e.actionIndex
                    onTap(v, e.getX(idx), e.getY(idx))
                    true
                }
                MotionEvent.ACTION_UP -> { v.performClick(); true }
                else -> true
            }
        }
    }

    private fun onTap(v: View, x: Float, y: Float) {
        val now = SystemClock.elapsedRealtime()
        combo = if (now - lastTapAt < 400) (combo + 1).coerceAtMost(50) else 1
        lastTapAt = now
        val comboMult = 1.0 + (combo - 1) * 0.04
        val crit = Random.nextDouble() < 0.05
        val amount = state.tapValue() * comboMult * (if (crit) 10.0 else 1.0)
        state.earn(amount)
        state.totalTaps++

        if (combo >= 5) comboText.text = "COMBO x${"%.2f".format(comboMult)}"
        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        bounce(v)

        val loc = IntArray(2); v.getLocationInWindow(loc)
        val fxLoc = IntArray(2); fxLayer.getLocationInWindow(fxLoc)
        floatText(
            if (crit) "CRIT! +${Fmt.num(amount)}" else "+${Fmt.num(amount)}",
            loc[0] - fxLoc[0] + x, loc[1] - fxLoc[1] + y,
            if (crit) Color.parseColor("#FF4FA3") else Color.parseColor("#FFE27A"),
            if (crit) 26f else 20f,
        )
    }

    private fun bounce(v: View) {
        ObjectAnimator.ofPropertyValuesHolder(
            v,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.88f, 1f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.88f, 1f),
        ).setDuration(120).start()
    }

    private fun floatText(text: String, x: Float, y: Float, color: Int, size: Float) {
        val tv = TextView(this).apply {
            this.text = text
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            paint.isFakeBoldText = true
            setShadowLayer(6f, 0f, 2f, Color.BLACK)
        }
        fxLayer.addView(tv, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        tv.x = x - dp(30)
        tv.y = y - dp(20)
        tv.animate()
            .translationYBy(-dp(110))
            .translationXBy(Random.nextInt(-40, 40).toFloat())
            .alpha(0f)
            .setDuration(900)
            .withEndAction { fxLayer.removeView(tv) }
            .start()
    }

    // ---- Upgrades ------------------------------------------------------

    private fun buildUpgradeRows() {
        val list = findViewById<LinearLayout>(R.id.upgradeList)
        tapRow = addRow(list, "👆", "Stronger Fingers") {
            if (state.buyTap()) afterPurchase()
        }
        Catalog.generators.forEachIndexed { i, g ->
            rows += addRow(list, g.emoji, g.name) {
                val before = state.nextMilestone(i)
                if (state.buyGenerator(i)) {
                    if (before != null && state.owned[i] >= before) {
                        toast("${g.emoji} ${g.name} milestone! Output x2")
                    }
                    afterPurchase()
                }
            }
        }
    }

    private fun afterPurchase() {
        refreshUi()
        ads.countAction()
    }

    private fun addRow(parent: LinearLayout, emoji: String, name: String, onBuy: () -> Unit): Row {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.panel_bg)
            setPadding(dp(10).toInt(), dp(8).toInt(), dp(10).toInt(), dp(8).toInt())
        }
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(6).toInt()
        parent.addView(row, lp)

        row.addView(TextView(this).apply {
            text = emoji
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
        }, LinearLayout.LayoutParams(dp(48).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))

        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        texts.addView(TextView(this).apply {
            text = name
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            paint.isFakeBoldText = true
        })
        val info = TextView(this).apply {
            setTextColor(getColor(R.color.text_dim))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        texts.addView(info)

        val btn = Button(this).apply {
            setBackgroundResource(R.drawable.btn_gold)
            setTextColor(Color.parseColor("#3A2300"))
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            minWidth = dp(92).toInt()
            setOnClickListener { onBuy() }
        }
        row.addView(btn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(44).toInt()))
        return Row(btn, info)
    }

    // ---- Golden coin ---------------------------------------------------

    private fun scheduleGolden() {
        nextGoldenAt = SystemClock.elapsedRealtime() + Random.nextLong(25_000, 70_000)
    }

    private fun spawnGolden() {
        if (fxLayer.width == 0) return
        val size = dp(64)
        val gv = TextView(this).apply {
            text = "🌟"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
            x = Random.nextFloat() * (fxLayer.width - size)
            y = dp(140) + Random.nextFloat() * (fxLayer.height * 0.55f)
            alpha = 0f
        }
        fxLayer.addView(gv, FrameLayout.LayoutParams(size.toInt(), size.toInt()))
        goldenView = gv
        gv.animate().alpha(1f).setDuration(300).start()
        val pulse = ObjectAnimator.ofPropertyValuesHolder(
            gv,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.25f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.25f),
        ).apply {
            duration = 450
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            start()
        }
        val expire = Runnable { removeGolden(gv, pulse) }
        handler.postDelayed(expire, 9000)
        gv.setOnClickListener {
            handler.removeCallbacks(expire)
            removeGolden(gv, pulse)
            val bonus = maxOf(state.baseCps() * 90, state.tapValue() * 40)
            state.earn(bonus)
            floatText("🌟 +${Fmt.num(bonus)}", gv.x, gv.y, Color.parseColor("#FFD54A"), 28f)
            offerFrenzy()
        }
    }

    private fun removeGolden(gv: View, pulse: ObjectAnimator) {
        pulse.cancel()
        fxLayer.removeView(gv)
        if (goldenView === gv) goldenView = null
        scheduleGolden()
    }

    private fun offerFrenzy() {
        if (!ads.rewardedReady()) return
        dialog(
            "🌟 GOLDEN FRENZY!",
            "Watch a short ad to get 7x coins for 60 seconds!",
            "Watch ad (7x)", {
                ads.showRewarded({ state.startBoost(7.0, 60_000); toast("🔥 7x FRENZY!") }, ::adUnavailable)
            },
            "No thanks", { ads.countAction() },
        )
    }

    // ---- Boost ---------------------------------------------------------

    private fun offerBoost() {
        dialog(
            "🚀 3x Boost",
            "Watch an ad to earn 3x coins for 5 minutes. Stacks with time already left!",
            "Watch ad", {
                ads.showRewarded({ state.startBoost(3.0, 5 * 60_000); toast("🚀 3x boost active!") }, ::adUnavailable)
            },
            "Cancel", null,
        )
    }

    // ---- Daily ---------------------------------------------------------

    private fun showDaily() {
        if (!state.dailyAvailable()) {
            toast("Come back tomorrow for day ${state.dailyStreak + 1}! Don't break your streak 🔥")
            ads.countAction()
            return
        }
        val streak = state.pendingStreak()
        val reward = state.dailyReward()
        dialog(
            "🎁 Day $streak Reward",
            "Streak: ${"🔥".repeat(streak.coerceAtMost(7))}\n\nClaim 🪙 ${Fmt.num(reward)}\n" +
                "or watch an ad to TRIPLE it to 🪙 ${Fmt.num(reward * 3)}!",
            "Triple it (ad)", {
                ads.showRewarded({ state.claimDaily(3.0); toast("Claimed x3!") },
                    { state.claimDaily(1.0); toast("Ad unavailable — claimed x1") })
            },
            "Claim", { state.claimDaily(1.0); ads.countAction() },
        )
    }

    // ---- Spin ----------------------------------------------------------

    private data class Prize(val label: String, val weight: Int, val give: () -> String)

    private fun prizes() = listOf(
        Prize("🪙 Small Pouch", 35) { val v = maxOf(200.0, state.baseCps() * 120); state.earn(v); "+${Fmt.num(v)} coins" },
        Prize("💰 Big Sack", 25) { val v = maxOf(1000.0, state.baseCps() * 900); state.earn(v); "+${Fmt.num(v)} coins" },
        Prize("🚀 2x Boost", 20) { state.startBoost(2.0, 3 * 60_000); "2x boost for 3 minutes" },
        Prize("🔥 5x Boost", 12) { state.startBoost(5.0, 60_000); "5x boost for 1 minute" },
        Prize("🏆 JACKPOT", 7) { val v = maxOf(10_000.0, state.baseCps() * 3600); state.earn(v); "+${Fmt.num(v)} coins!!" },
        Prize("💎 Gem", 1) { state.gems++; "+1 permanent gem (+10% income)" },
    )

    private fun showSpin() {
        val now = System.currentTimeMillis()
        if (now >= state.nextFreeSpinAt) {
            state.nextFreeSpinAt = now + 4 * 3600_000L
            runSpin()
        } else {
            dialog(
                "🎡 Lucky Spin",
                "Next free spin in ${Fmt.duration(state.nextFreeSpinAt - now)}.\n\nWatch an ad to spin right now!",
                "Spin (ad)", { ads.showRewarded({ runSpin() }, ::adUnavailable) },
                "Later", null,
            )
        }
    }

    private fun runSpin() {
        val list = prizes()
        val total = list.sumOf { it.weight }
        var roll = Random.nextInt(total)
        val winner = list.first { roll -= it.weight; roll < 0 }

        val tv = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            setPadding(0, dp(30).toInt(), 0, dp(30).toInt())
        }
        dialogOpen = true
        val d = AlertDialog.Builder(this)
            .setTitle("🎡 Spinning...")
            .setView(tv)
            .setCancelable(false)
            .create()
        d.show()

        var step = 0
        val steps = 22
        val spinner = object : Runnable {
            override fun run() {
                if (step < steps) {
                    tv.text = list[step % list.size].label
                    step++
                    handler.postDelayed(this, (40 + step * step * 0.6).toLong())
                } else {
                    tv.text = winner.label
                    val desc = winner.give()
                    d.dismiss()
                    dialog("🎉 ${winner.label}!", desc, "Awesome", { ads.countAction() }, null, null)
                }
            }
        }
        handler.post(spinner)
    }

    // ---- Prestige ------------------------------------------------------

    private fun showPrestige() {
        val gems = state.gemsOnPrestige()
        if (gems < 1) {
            val needed = 1e6 // sqrt(runEarned / 1e6) reaches 1 at one million coins
            dialog(
                "💎 Prestige",
                "Reset your mine to earn Gems. Each gem permanently gives +10% income.\n\n" +
                    "Earn ${Fmt.num(needed - state.runEarned)} more coins this run to unlock your first gem.\n\n" +
                    "Current gems: ${state.gems}",
                "OK", null, null, null,
            )
            return
        }
        dialog(
            "💎 Prestige for $gems gems?",
            "Your coins, upgrades and generators reset, but you keep gems forever.\n\n" +
                "Income bonus: +${state.gems * 10}% → +${(state.gems + gems) * 10}%",
            "PRESTIGE", {
                state.prestige()
                state.save()
                toast("💎 +$gems gems! Income now x${"%.1f".format(state.prestigeMult())}")
                ads.showInterstitial()
            },
            "Not yet", null,
        )
    }

    // ---- Offline earnings ---------------------------------------------

    private fun checkOffline() {
        val earned = state.offlineEarnings()
        state.lastSeen = System.currentTimeMillis()
        if (earned <= 0) return
        dialog(
            "⛏️ Welcome back!",
            "Your miners dug up 🪙 ${Fmt.num(earned)} while you were away.\n\nWatch an ad to DOUBLE it!",
            "Double (ad)", {
                ads.showRewarded({ state.earn(earned * 2); toast("+${Fmt.num(earned * 2)}") },
                    { state.earn(earned) })
            },
            "Collect", { state.earn(earned); ads.countAction() },
        )
    }

    // ---- Banner --------------------------------------------------------

    private fun setupBanner() {
        val container = findViewById<FrameLayout>(R.id.bannerContainer)
        val widthDp = (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
        val adView = AdView(this)
        adView.adUnitId = AdIds.BANNER
        adView.setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(this, widthDp))
        container.addView(adView)
        adView.loadAd(AdRequest.Builder().build())
    }

    // ---- Helpers -------------------------------------------------------

    private fun dialog(
        title: String, message: String,
        positive: String, onPositive: (() -> Unit)?,
        negative: String?, onNegative: (() -> Unit)?,
    ) {
        dialogOpen = true
        val b = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton(positive) { _, _ -> onPositive?.invoke() }
        if (negative != null) b.setNegativeButton(negative) { _, _ -> onNegative?.invoke() }
        b.setOnDismissListener { dialogOpen = false }
        b.show()
    }

    private fun adUnavailable() = toast("No ad available right now — try again in a moment")

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun dp(v: Int): Float = v * resources.displayMetrics.density
}
