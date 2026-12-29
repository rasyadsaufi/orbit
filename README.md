# Orbit

**A local-first Android app for personal finance, notes, and fitness.**

Orbit brings three everyday routines into one dashboard. Check how much you’ve spent this month, find a document you annotated, or pick up your next workout. The core trackers work offline without an account.

[Features](#features) · [Ask Orbit](#ask-orbit) · [Architecture](#architecture) · [Tech stack](#tech-stack) · [Getting started](#getting-started) · [Self-host AI](#self-host-ask-orbit) · [Privacy](#privacy)

## Features

### Home

The home screen combines a recent balance chart, monthly spending, and shortcuts to log a workout or capture a note. Ask Orbit is available directly from the dashboard. Shared Compose components, card layouts, and bundled Manrope typography give each workspace a consistent feel.

### Money

- **Accounts and transactions** — Manage multiple accounts, record income and expenses, transfer funds, and review activity by account.
- **Budgets and savings** — Set spending limits or savings goals, assign transactions to budgets, and feature a budget on the overview.
- **Monthly commitments** — See what’s due, record a payment, pay ahead, undo a payment, and review outstanding debt and payment history.
- **Spending summaries** — Review category totals and balance trends. Choose which accounts contribute to the overview.
- **Balance privacy** — Hide amounts and reveal them with a six-digit PIN or supported biometrics. Orbit hides them again when the app goes into the background.

### Notes

- **Quick Capture** — Write formatted notes, create checklists and packing lists, or attach a photo with a caption.
- **Channels** — Organize notes in nested channels, search across entries, and reply to an earlier note while keeping the original in context.
- **Planner** — Create events and review upcoming dates alongside your notes.
- **Media and files** — Preview attachments, play videos, share original files, or save a copy through Android’s file picker.
- **PDF workspace** — Draw, select annotations, and use ruler and shape tools. Export an annotated copy while keeping the original document available.
- **Access controls** — Protect private notes with a PIN and review a second confirmation before deleting a folder tree.

### Gym

- **Training** — Build programs from an editable exercise library, log sets, time rest periods, and review completed sessions.
- **Progress** — Follow weekly training volume and inspect individual exercise history to see how performance changes over time.
- **Running** — Set a target, record a GPS route, and review distance, duration, pace, and past runs. Street maps are optional.
- **Nutrition** — Search the bundled food catalog, add custom foods, log portions, and track calorie, protein, carbohydrate, and fat goals.
- **Nightfall** — A game-inspired profile turns daily training and nutrition goals into quests. Earn XP, advance from rank E to S, and view your stats on a radar chart. Rest days never cost XP.

## Ask Orbit

Ask Orbit uses the current workspace to interpret questions and proposed entries in English or Malay. Local **Quick Ask** shortcuts cover common questions such as today’s spending, recent transactions, and upcoming events.

| Example | What Orbit does |
| --- | --- |
| How much did I spend this month? | Calculates the total from the local ledger. |
| What events are coming up? | Looks up scheduled events in Notes. |
| Catat RM12 untuk makan tengah hari. | Prepares an expense for review. |
| Make a packing list for the gym with shoes, a towel, and water. | Drafts a list in Notes. |

For changes, Orbit shows a **preview before saving**. Review the amount, category, or note content and confirm the entry. You can also dismiss the proposal.

The repository includes a hosted AI client and an optional on-device inference module. **The public build uses placeholder hosted endpoints.** Full hosted conversations require a compatible backend. Local Quick Ask shortcuts do not require that service.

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

## Getting started

Install Android Studio, JDK 17, and Android SDK Platform 35. Use a device or emulator running Android 8.0 (API 26) or later.

1. Open the repository root containing `settings.gradle.kts` in Android Studio.
2. Set the Gradle JDK to 17 and let Gradle sync.
3. Select the `app` configuration and run it on your device or emulator.

To build the debug APK and run the JVM unit tests from the repository root, use the Gradle wrapper.

**Windows PowerShell**

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

**macOS or Linux**

```bash
sh gradlew :app:assembleDebug :app:testDebugUnitTest
```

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
- **Location** — Recording a run requires location permission. Enabling street maps sends tile requests to OpenStreetMap, which can reveal your approximate viewing area and IP address.
- **Hosted AI** — With consent, the hosted client sends requests and relevant context to the configured service. You can revoke consent in the app.

