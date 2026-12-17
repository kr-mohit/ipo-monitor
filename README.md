# IPO Monitor

A personal-use native Android application written in Kotlin with Jetpack Compose and Material Design 3 for monitoring Indian IPOs, Grey Market Premium (GMP), subscription figures, and closing-day alerts at **₹0 monthly operating cost**.

## Architecture & Tech Stack

- **Language:** 100% Kotlin
- **UI:** Jetpack Compose + Material Design 3 (`PullToRefreshBox` on all scrollable screens, Light default + Dark mode, subtle green highlights)
- **Architecture:** MVVM with clean separation across `data/`, `domain/`, `workers/`, `notifications/`, `ui/`, and `utils/`
- **Local Storage:** Room (`AppDatabase`) with foreign keys, indexes, and non-destructive schema preservation
- **Preferences:** Jetpack DataStore (`SettingsRepository`)
- **Background Monitoring:** WorkManager (`DailyMonitoringWorker`, `IpoRetryWorker`, `BootRecoveryReceiver`)
- **Networking & Parsing:** OkHttp (HTTPS-only) + Jsoup + `kotlinx.serialization`

## Features Implemented

1. **Home Screen** (`Closing Today`, `Upcoming`, `Recent` tabs)
   - Green card/pill highlights strictly when `GMP > threshold` (default `20%`), neutral when `<= 20%`, and `"GMP Unavailable"` when missing (never converted to `0%`).
   - No broker shortcuts or share buttons on listing cards.
2. **IPO Detail Screen**
   - Full IPO metadata (issue price/band, open/close/listing dates, lot size, issue size, exchange, allotment date).
   - Current GMP in `₹` and calculated `%` (`(GMP / Issue Price) × 100`), 6-hour freshness check, and strict `Source:` + `Last updated:` display.
   - Interactive `GmpTrendChart` (switch between `₹` and `%`, tap points to inspect date and values).
   - Subscription breakdown (`QIB`, `NII`, `Retail`, `Overall`) or `"Subscription data unavailable"`.
   - **Apply Using** broker shortcuts (`Zerodha`, `Groww`, `Upstox`, plus 3-dot menu for `Angel One`, `Dhan`, `5paisa`, `Kotak Neo`, `ICICI Direct`) opening the official broker IPO section or installed app.
   - **Check GMP on other websites** fallback section whenever GMP is unavailable (uses verified direct IPO URL when stored, else the website's IPO/GMP section).
   - **Manual GMP Entry** (create, edit, delete manual records labeled `"Manually entered"` without modifying automated records).
   - **Share IPO** via native Android Sharesheet (WhatsApp, Telegram, Email, etc.) with disclaimer.
3. **History Screen**: Closed/listed IPOs with last recorded GMP estimates, GMP chart, and actual exchange listing price & gain/loss when available.
4. **Notification History Screen**: Local log of above-threshold and 3-cycle failure alerts with delivery status and deep-link tap to IPO detail.
5. **Settings & GMP Source Manager**: Configurable threshold (default `20%`), notification toggle & Android 13+ permission request, theme mode, daily noon monitoring toggle, and full 10-source manager (enable/disable, priority reorder, add/remove, connectivity status, open website).

## Candidate GMP Sources (Verified Status)

Each source uses a dedicated adapter implementing `GmpSourceAdapter`:

| Priority | Source | URL | Verification Status |
|---|---|---|---|
| 1 | **InvestorGain** | `https://www.investorgain.com/report/ipo-gmp-live/331/` | **Verified working** (embedded listing JSON + `/gmp/<slug>/<id>/` detail page for current ₹ GMP & trend) |
| 2 | **IPOWatch** | `https://ipowatch.in/ipo-grey-market-premium-latest-ipo-gmp/` | **Verified working** (IPO listings, actual listing gains table, Schema.org JSON-LD & day-wise GMP table on detail page) |
| 3 | **Chanakya Ni Pothi** | `https://chanakyanipothi.com/ipo-gmp/` | **Subscription verified** (QIB/HNI/Retail/Total tables + IPO dates; does not reliably publish numeric rupee GMP) |
| 4 | **IPO Ji** | `https://www.ipoji.com/ipo` | **No GMP published** (discontinued GMP following SEBI advisory) |
| 5 | **IPO Index** | `https://ipoindex.in/` | **No structured GMP table** on landing page |
| 6 | **Finowings** | `https://www.finowings.com/IPO/` | **IPO listings only** (open/close/status tables, no GMP column) |
| 7 | **NiftyTrader** | `https://www.niftytrader.in/ipo` (redirects to `https://www.fnoscan.com/ipo`) | **Verified working** (HTML table with live ₹ GMP, dates, price band, lot size, subscription) |
| 8 | **GMPwala** | `https://gmpwala.com/` | **Unreachable** (DNS resolution failed during verification) |
| 9 | **IPOView** | `https://ipoview.in/` | **Verified working** (HTML rows with `data-d` JSON containing ₹ GMP, %, dates, lot, QIB/HNI/Retail) |
| 10 | **ipoTree** | `https://ipotree.com/` | **Unreachable** (TLS connection failed during verification) |

*Note: Arbitrary custom websites added by the user require a dedicated parser adapter and do not automatically become working scrapers.*

## Android Background Monitoring & Known Limitations

- **WorkManager Timing:** Android `WorkManager` does **not** guarantee exact-minute execution at 12:00 PM IST or exactly every 5 minutes. Doze mode, App Standby Buckets, OEM battery optimizations, and network constraints can defer background work.
- **Persistent Retry Logic:** Each closing-today IPO runs through enabled sources in priority order. If all enabled sources fail, `RetryStateEntity` persists the cycle count and schedules a `OneTimeWorkRequest` (minimum 5-minute delay, respecting `Retry-After` on HTTP 429). After 3 complete failed cycles, one `GMP Unavailable` notification is sent for that IPO for that day while retries continue until GMP succeeds or the IPO is no longer closing today.
- **No Paid APIs / ₹0 Cost:** All parsing runs directly on-device over HTTPS against publicly accessible pages without paid APIs, cloud backends, or CAPTCHA bypassing. HTML structure changes on third-party websites may require updating the corresponding source adapter.

## Setup & Building APKs

### Prerequisites
- Android SDK Platform 35 & Build-Tools 35+
- JDK 17 or JDK 21 (configured via `JAVA_HOME`)
- `local.properties` pointing `sdk.dir` to your Android SDK path

### Build Debug APK
```powershell
.\gradlew.bat assembleDebug
```
Output APK: `app/build/outputs/apk/debug/app-debug.apk`

### Run Automated Unit & UI Tests
```powershell
.\gradlew.bat testDebugUnitTest
```

### Build a Signed Release APK
1. Generate a signing keystore (keep it private and outside version control):
   ```powershell
   keytool -genkey -v -keystore ipo-monitor-release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias ipo-monitor
   ```
2. Configure `signingConfigs` in `app/build.gradle.kts` reading credentials from environment variables or a gitignored `keystore.properties` file.
3. Run:
   ```powershell
   .\gradlew.bat assembleRelease
   ```
