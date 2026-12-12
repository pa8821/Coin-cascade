# Coin Cascade 🪙

An idle tapper game for Android: tap the coin, buy miners, watch the numbers explode.

## Hooks that keep players coming back
- **Tap combos & 5% crit taps** (10x) — variable rewards on every tap
- **10 generators** with x2 output milestones at 10/25/50/100… owned
- **Golden stars** that pop up at random and pay out a burst of coins
- **Daily reward streak** that grows each consecutive day
- **Lucky spin** every 4 hours with a rare 💎 jackpot
- **Offline earnings** (up to 8h) waiting when you return
- **Prestige** for permanent gems (+10% income each)

## Ads (Google AdMob)
| Format | Where |
|---|---|
| Adaptive banner | Always on screen |
| Interstitial | Every 4 actions (purchases, dialog closes), 45s cooldown — tune in `AdConfig` |
| Rewarded | 3x boost, 7x golden frenzy, triple daily reward, double offline earnings, extra spins |
| App open | When the player returns after 30s+ away |

**The app ships with Google's public test ad IDs**, which never pay out. To earn money:
1. Create an app and ad units at https://admob.google.com
2. Put your app ID in `app/src/main/AndroidManifest.xml`
3. Put your ad unit IDs in `AdIds` in `app/src/main/java/com/coincascade/game/AdManager.kt`

Before turning interstitial frequency up further, read Google Play's
[disruptive ads policy](https://support.google.com/googleplay/android-developer/answer/9857753)
and AdMob's interstitial guidance — apps that show ads too often or unexpectedly get
ad serving limited or the app removed.

## Build
Every push to `main` builds the APK and publishes it to the **latest** GitHub Release —
open Releases → latest → `coin-cascade.apk` on your phone to install. Locally: `./gradlew assembleDebug`.

The release build is signed with the debug key so it installs anywhere; use your own
keystore before publishing to the Play Store.
