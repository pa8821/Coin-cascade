package com.coincascade.game

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.appopen.AppOpenAd
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback

/**
 * Ad unit IDs. These are Google's public TEST ids — they always serve test ads
 * and never pay out. Swap them for your own AdMob ids before releasing.
 */
object AdIds {
    const val BANNER = "ca-app-pub-3940256099942544/9214589741"
    const val INTERSTITIAL = "ca-app-pub-3940256099942544/1033173712"
    const val REWARDED = "ca-app-pub-3940256099942544/5224354917"
    const val APP_OPEN = "ca-app-pub-3940256099942544/9257395921"
}

/** Knobs for how aggressive the ads are. */
object AdConfig {
    /** Show an interstitial after this many "actions" (purchases, dialog closes, ...). */
    const val ACTIONS_PER_INTERSTITIAL = 4
    /** Never show two full-screen ads closer together than this. */
    const val INTERSTITIAL_COOLDOWN_MS = 45_000L
    /** Show an app-open ad when the user comes back after being away this long. */
    const val APP_OPEN_MIN_AWAY_MS = 30_000L
    /** Wait before retrying a failed ad load. */
    const val RETRY = 20_000L
}

class AdManager(private val activity: Activity) {

    private val handler = Handler(Looper.getMainLooper())
    private var interstitial: InterstitialAd? = null
    private var rewarded: RewardedAd? = null
    private var appOpen: AppOpenAd? = null
    private var lastFullScreenAt = 0L
    private var actionCount = 0

    var showingFullScreen = false
        private set

    fun init() {
        MobileAds.initialize(activity) {
            loadInterstitial()
            loadRewarded()
            loadAppOpen()
        }
    }

    private fun request() = AdRequest.Builder().build()

    private fun loadInterstitial() {
        InterstitialAd.load(activity, AdIds.INTERSTITIAL, request(),
            object : InterstitialAdLoadCallback() {
                override fun onAdLoaded(ad: InterstitialAd) { interstitial = ad }
                override fun onAdFailedToLoad(error: LoadAdError) {
                    interstitial = null
                    handler.postDelayed({ loadInterstitial() }, AdConfig.RETRY)
                }
            })
    }

    private fun loadRewarded() {
        RewardedAd.load(activity, AdIds.REWARDED, request(),
            object : RewardedAdLoadCallback() {
                override fun onAdLoaded(ad: RewardedAd) { rewarded = ad }
                override fun onAdFailedToLoad(error: LoadAdError) {
                    rewarded = null
                    handler.postDelayed({ loadRewarded() }, AdConfig.RETRY)
                }
            })
    }

    private fun loadAppOpen() {
        AppOpenAd.load(activity, AdIds.APP_OPEN, request(),
            object : AppOpenAd.AppOpenAdLoadCallback() {
                override fun onAdLoaded(ad: AppOpenAd) { appOpen = ad }
                override fun onAdFailedToLoad(error: LoadAdError) {
                    appOpen = null
                    handler.postDelayed({ loadAppOpen() }, AdConfig.RETRY)
                }
            })
    }

    private fun cooledDown() =
        SystemClock.elapsedRealtime() - lastFullScreenAt >= AdConfig.INTERSTITIAL_COOLDOWN_MS

    /** Count a user action; every N actions an interstitial is shown. */
    fun countAction() {
        actionCount++
        if (actionCount >= AdConfig.ACTIONS_PER_INTERSTITIAL) showInterstitial()
    }

    fun showInterstitial(onDone: () -> Unit = {}) {
        val ad = interstitial
        if (ad == null || showingFullScreen || !cooledDown()) { onDone(); return }
        actionCount = 0
        interstitial = null
        showingFullScreen = true
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                showingFullScreen = false
                lastFullScreenAt = SystemClock.elapsedRealtime()
                loadInterstitial()
                onDone()
            }
            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                showingFullScreen = false
                loadInterstitial()
                onDone()
            }
        }
        ad.show(activity)
    }

    fun rewardedReady() = rewarded != null

    /** Shows a rewarded ad. [onReward] only runs if the user watched it through. */
    fun showRewarded(onReward: () -> Unit, onUnavailable: () -> Unit) {
        val ad = rewarded
        if (ad == null || showingFullScreen) {
            onUnavailable()
            if (ad == null) loadRewarded()
            return
        }
        rewarded = null
        showingFullScreen = true
        var earned = false
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                showingFullScreen = false
                lastFullScreenAt = SystemClock.elapsedRealtime()
                actionCount = 0
                loadRewarded()
                if (earned) onReward()
            }
            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                showingFullScreen = false
                loadRewarded()
                onUnavailable()
            }
        }
        ad.show(activity) { earned = true }
    }

    fun showAppOpen() {
        val ad = appOpen
        if (ad == null || showingFullScreen || !cooledDown()) return
        appOpen = null
        showingFullScreen = true
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                showingFullScreen = false
                lastFullScreenAt = SystemClock.elapsedRealtime()
                loadAppOpen()
            }
            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                showingFullScreen = false
                loadAppOpen()
            }
        }
        ad.show(activity)
    }
}
