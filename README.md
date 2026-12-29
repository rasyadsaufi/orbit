# Orbit

**Personal finance, notes, and fitness in one Android app.** The core trackers work offline without an account.

<a href="#money"><img width="24%" src="docs/readme/money.svg" alt="money"></a> <a href="#notes"><img width="24%" src="docs/readme/notes.svg" alt="notes"></a> <a href="#gym"><img width="24%" src="docs/readme/gym.svg" alt="gym"></a> <a href="#ask-orbit"><img width="24%" src="docs/readme/ask-orbit.svg" alt="ask orbit"></a>

[Run Orbit](#getting-started) · [Architecture](#architecture) · [Tech stack](#tech-stack) · [Self-host AI](#self-host-ask-orbit) · [Privacy](#privacy)

## Features

### Home

The home screen combines a recent balance chart, monthly spending, and shortcuts to log a workout or capture a note. Ask Orbit is available directly from the dashboard. Shared Compose components, card layouts, and bundled Manrope typography give each workspace a consistent feel.

### Money

<details>
<summary><strong>Explore accounts, budgets, and balance privacy</strong></summary>

- **Accounts and transactions** — Manage multiple accounts, record income and expenses, transfer funds, and review activity by account.
- **Budgets and savings** — Set spending limits or savings goals, assign transactions to budgets, and feature a budget on the overview.
- **Monthly commitments** — See what’s due, record a payment, pay ahead, undo a payment, and review outstanding debt and payment history.
- **Spending summaries** — Review category totals and balance trends. Choose which accounts contribute to the overview.
- **Balance privacy** — Hide amounts and reveal them with a six-digit PIN or supported biometrics. Orbit hides them again when the app goes into the background.

</details>

### Notes

<details>
<summary><strong>Explore channels, attachments, and PDF tools</strong></summary>

- **Quick Capture** — Write formatted notes, create checklists and packing lists, or attach a photo with a caption.
- **Channels** — Organize notes in nested channels, search across entries, and reply to an earlier note while keeping the original in context.
- **Planner** — Create events and review upcoming dates alongside your notes.
- **Media and files** — Preview attachments, play videos, share original files, or save a copy through Android’s file picker.
- **PDF workspace** — Draw, select annotations, and use ruler and shape tools. Export an annotated copy while keeping the original document available.
- **Access controls** — Protect private notes with a PIN and review a second confirmation before deleting a folder tree.

</details>

### Gym

<details>
<summary><strong>Explore training, progress, and nutrition</strong></summary>

- **Training** — Build programs from an editable exercise library, log working sets, time rest periods, and review completed sessions.
- **Progress** — Track weekly training volume and individual exercise history. Open your Hunter profile from the Progress screen to check your level, rank, and XP.
- **Nutrition** — Search the bundled food catalog, add custom foods, log portions, and track calorie, protein, carbohydrate, and fat goals.

</details>

#### Nightfall

Nightfall turns your workout and meal logs into daily quests. The Hunter dashboard shows your training streak, session count, and sets completed today.

| Daily quest | XP |
| --- | ---: |
| Save a working set or a GPS run | 60 |
| Reach three sets | 20 |
| Log a meal | 20 |

Each reward counts once per day. Complete all three to earn 100 XP and gain one level. Every five levels, your rank advances from E toward S. Rest days never cost XP.

**Frost Gate** is a daily challenge against Veyr, the Frost Warden. Each working set removes 25 of Veyr’s 100 HP. A saved GPS run counts as one set, and logging a meal removes another 25 HP once per day. Warm-ups, practice sessions, and demo runs don’t count.

**Can you clear the gate?** You’ve logged two working sets and a meal. Veyr has 25 HP left. Pick a move to reveal the outcome.

<details>
<summary><strong>Save a GPS run</strong></summary>

**Gate cleared · 0 HP.** The run counts as your third set. You earn the final 20 XP for today and unlock the Frost Sigil.

</details>

<details>
<summary><strong>Log another meal</strong></summary>

**25 HP left.** Only your first meal counts toward the gate each day.

</details>

<details>
<summary><strong>Finish a warm-up set</strong></summary>

**25 HP left.** Warm-ups don’t count. A working set would clear the gate.

</details>

The Frost Sigil is cosmetic. Editing today’s records updates the result, and the gate resets each day.

#### GPS running

Set a distance goal and expand the map to follow your route. With street maps enabled, Orbit can show an approximate location while waiting for GPS. That estimate stays off the saved track.

During a run, check live and average pace, moving time, elapsed time, speed, and elevation gain when available. Recording continues with the screen locked. Auto-pause uses 10 seconds without GPS movement. After a run, review the route and kilometer splits in your history.

[↑ Back to top](#orbit)

## Ask Orbit

Ask Orbit uses the current workspace to interpret questions and proposed entries in English or Malay. Local **Quick Ask** shortcuts cover common questions such as today’s spending, recent transactions, and upcoming events.

Select a sample prompt to see how Orbit handles it.

<details>
<summary><strong>How much did I spend this month?</strong></summary>

Calculates the total from the local ledger.

</details>

<details>
<summary><strong>What events are coming up?</strong></summary>

Looks up scheduled events in Notes.

</details>

<details>
<summary><strong>Catat RM12 untuk makan tengah hari.</strong></summary>

Prepares an expense for review.

</details>

<details>
<summary><strong>Make a packing list for the gym with shoes, a towel, and water.</strong></summary>

Drafts a list in Notes.

</details>

For changes, Orbit shows a **preview before saving**. Review the amount, category, or note content and confirm the entry. You can also dismiss the proposal.

The repository includes a hosted AI client and an optional on-device inference module. **The public build uses placeholder hosted endpoints.** Full hosted conversations require a compatible backend. Local Quick Ask shortcuts do not require that service.

[↑ Back to top](#orbit)

## Architecture

Orbit uses a single Android activity with Compose navigation. Each feature owns its screens, ViewModels, repositories, and data access. Room stores the Money, Notes, and Gym records in separate databases. Money stores amounts as integer cents to avoid floating-point rounding errors.

| Source | Responsibility |
| --- | --- |
| [Home](app/src/main/java/com/squid/orbit/feature/home) | Dashboard and workspace entry points |
| [Money](app/src/main/java/com/squid/orbit/feature/money) | Ledger, budgets, commitments, and summaries |
| [Notes](app/src/main/java/com/squid/orbit/feature/notes) | Channels, planner, attachments, and PDF tools |
| [Gym](app/src/main/java/com/squid/orbit/feature/gym) | Training, running, nutrition, and Nightfall |
| [Ask Orbit](app/src/main/java/com/squid/orbit/ask) | Assistant interface, request routing, and confirmation flow |
| [AI](app/src/main/java/com/squid/orbit/feature/ai) | Model management and inference |
| [Backup](app/src/main/java/com/squid/orbit/feature/backup) | Archive creation, Drive transfers, scheduling, and restore |
| [Native module](llama) | Kotlin-to-C++ bridge for llama.cpp |

## Tech stack

| Area | Technologies |
| --- | --- |
| Android | Kotlin 2.0.21, Java 17, Android SDK 35, minimum API 26 |
| Interface | Jetpack Compose, Material 3, Navigation Compose, AndroidX ViewModel |
| Data | Room 2.6.1, SQLite, KSP, Kotlin coroutines and Flow |
| Background work | WorkManager, Android foreground services |
| Hosted AI | Cloudflare Workers, JavaScript ES modules, Gemini API, Node.js test runner |
| Networking and identity | OkHttp, Credential Manager, Google Identity, Google Drive REST API |
| Documents and media | PDFBox Android, Media3 ExoPlayer |
| Location | Android location services, optional OpenStreetMap tiles |
| On-device AI | llama.cpp, GGUF, JNI, C++, Android NDK, CMake |
| Build and testing | Gradle 8.11.1, Kotlin DSL, Android Gradle Plugin 8.7.3, JUnit 4 |

See the [version catalog](gradle/libs.versions.toml) and [app build script](app/build.gradle.kts) for dependency details.

[↑ Back to top](#orbit)

## Getting started

Install Android Studio, JDK 17, and Android SDK Platform 35. Use a device or emulator running Android 8.0 (API 26) or later.

1. Open the repository root containing `settings.gradle.kts` in Android Studio.
2. Set the Gradle JDK to 17 and let Gradle sync.
3. Select the `app` configuration and run it on your device or emulator.

To build the debug APK and run the JVM unit tests from the repository root, use the Gradle wrapper.

<details>
<summary><strong>Windows PowerShell</strong></summary>

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

</details>

<details>
<summary><strong>macOS or Linux</strong></summary>

```bash
sh gradlew :app:assembleDebug :app:testDebugUnitTest
```

</details>

The debug APK is written to `app/build/outputs/apk/debug/`.

### Optional integrations

Keep machine-specific settings in the ignored root `local.properties` file. Add only the properties you need and preserve Android Studio’s existing SDK path.

| Integration | Setup |
| --- | --- |
| Google Drive | Enable the Drive API in your Google Cloud project. Register your Android application and signing certificate, then set `orbit.googleWebClientId` to your web OAuth client ID. |
| Local inference | Set `orbit.llamaCppDir` to a compatible llama.cpp source checkout. The [native build](llama/build.gradle.kts) specifies NDK 29.0.13113456 and CMake 3.31.6. Model weights are downloaded separately. |
| Hosted AI | Follow the [Cloudflare Worker setup guide](backend/cloudflare-worker/README.md) to connect your own Gemini project. |

## Self-host Ask Orbit

**Orbit does not include a shared AI service or API credentials.** Cloud AI is optional. You control your own Cloudflare Worker, Gemini quota, and any usage charges.

1. Create your own Gemini API key and a separate Orbit token.
2. Deploy the included Worker and store both values as Cloudflare secrets.
3. Replace the placeholder URLs in Android and rebuild the app.
4. Enter only your Orbit token in **Settings → Ask Orbit AI** and test the connection.

[Follow the step-by-step tutorial](backend/cloudflare-worker/README.md) for commands, file links, and troubleshooting. Cloud requests for Money and Notes go directly to your Cloudflare Worker, which calls Gemini. Gym cloud routing is disabled.

## Privacy

- **Local storage** — Core records stay on the device during offline use. Screen locks limit what someone can see in the app. They do not encrypt the underlying databases or exported archives.
- **Backup and restore** — Optional Google Drive backups support manual and scheduled uploads, resumable transfers, and restoration of records and attachments. Treat backup ZIP files as sensitive because Orbit does not encrypt them.
- **Location** — Recording a run requires location permission. Gym backups include saved GPS routes. Enabling street maps sends tile requests to OpenStreetMap, which can reveal your approximate viewing area and IP address.
- **Hosted AI** — With consent, the hosted client sends requests and relevant context to the configured service. You can revoke consent in the app.

[↑ Back to top](#orbit)
