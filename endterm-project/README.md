# ReleaseFlow — Endterm Project (Part 2)

Mobile Programming (KBTU, Fall 2026) · Android application with Kotlin, Jetpack Compose, Room, Retrofit,
WorkManager and DataStore. Continues the midterm project in [`../midterm-project`](../midterm-project),
the Room edition submitted as Homework 3 in [`../hw3-mvvm-room`](../hw3-mvvm-room) and the networking /
background edition submitted as Homework 4 in [`../hw4-retrofit-workmanager`](../hw4-retrofit-workmanager);
the endterm adds the real GitLab CI integration on top of HW4.

**ReleaseFlow** is a release tracker for mobile teams: where each app version is on each platform (CI →
TestFlight / Internal testing → store review → staged rollout → live), what the reviewer rejected and why,
what still has to be done before submitting, and how long reviews take. Part 1 built the workflow, the
screens and the design system on in-memory data. Part 2 turns it into a complete application:

| Syllabus requirement | What Part 2 adds |
| --- | --- |
| **Persistent data** | A **Room** database (6 tables with foreign keys and `ON DELETE CASCADE`) is the single source of truth; every screen is a `Flow` from the DAO. **Preferences DataStore** stores the settings. Data survives restarts; a reset restores the demo set. |
| **External APIs** | **Retrofit + kotlinx.serialization** against two public REST APIs: the **iTunes Search API** (live App Store version, rating, release notes, icon — compared with what is tracked) and the **GitHub Releases API** (import a repository's releases as tracked releases). An **OkHttp WebSocket** streams a live build log. Every call has loading / success / error / empty states. |
| **Modern application architecture** | MVVM with a **Repository** layer behind interfaces, **manual DI** through an `AppContainer` owned by the `Application`, per-screen ViewModels created by a `viewModelFactory` with `SavedStateHandle` for route arguments, immutable domain models, `StateFlow` everywhere. |
| **Background processing** | **WorkManager**: a periodic store-sync worker (network + battery constraints, `ExistingPeriodicWorkPolicy.UPDATE`) and a one-time "Sync now" request; the worker posts a **notification** when a store version changes; its `WorkInfo` state is shown live on the Settings screen. |

## Features

| Feature | What the release manager can do |
| --- | --- |
| **Release workflow per platform** (Part 1) | Each release has an iOS and/or Android track with the stages `Draft → Building → Testing → Submitted → In review → Approved / Rejected → Rolling out → Live` (`Halted` for a paused rollout). The domain decides which actions are allowed; Android supports staged rollout. |
| **Submission checklist** (Part 1) | Generated per release; items mapped to a store guideline decide the outcome of the simulated review. |
| **App Store listing** (new) | For every app, the live App Store entry: version, release date, rating, "What's new", icon, seller. A pill compares the store version with the newest version shipped from ReleaseFlow (*matches / newer than tracked / older*). Cached in Room, refreshed by hand or by the background worker. |
| **Apps and releases CRUD** (new) | Create, edit and delete apps and releases through forms with validation (unique name / version, bundle-id and date formats); deletions ask for confirmation and cascade through the database. |
| **New app with lookup** (new) | Type a bundle id, tap **Look up**: the iTunes API fills the name and shows the listing before the app is saved. Unknown ids are a state, not an error ("Not on the App Store"). |
| **GitHub releases** (new) | Link a public repository to an app and browse its releases (tag, name, date, author, pre-release/draft, assets and downloads, notes) with pull-to-refresh. **Track 7.60.0** imports a release as a tracked release; already-tracked versions link to their release. |
| **Real CI: GitLab pipelines** (new) | An app can be linked to a GitLab project (`group/name` or id). **Start build** lists the project's recently changed branches (newest commit first, branches without build jobs dimmed) and starts a real pipeline on the chosen one (pipeline trigger token) or attaches the track to the branch's latest pipeline; **Check CI status** reads the pipeline and its jobs and maps them onto the workflow (*Building → Testing* when `deploy:mobile:<platform>:*` succeeded, *Build failed* when a job went red, with the reason). The **Pipeline** screen shows status, jobs (manual ones can be run) and the live job log, polled every 4 s while something runs; the background worker applies pipeline results and notifies. Apps without a project keep the deterministic simulation. |
| **Shipped on GitLab** (new) | For an app with a GitLab project, the versions that actually went through the `production` branch: the app reads the branch's pipelines, `pubspec.yaml` at each pipeline's commit (`GET /repository/files/pubspec.yaml/raw?ref=<sha>`) and the build/deploy jobs per platform. Opening the app screen (and every background sync) imports the versions that are not tracked yet, with their *real* history — Draft/Building at the pipeline's timestamps, Testing when the deploy job finished, the build number parsed from the build job's log, Live on iOS when the App Store is on that version (release date from iTunes), and Live marked *inferred* for a version that a newer one has since replaced on production. No invented history for the real app; **Track** / **Track all** do the same by hand. |
| **Live build log** (new) | While a simulated track is *Building*, a WebSocket connection streams the pipeline's log lines; a line can be pushed through the socket by hand. |
| **Settings** (new) | Background sync on/off and interval, App Store storefront (KZ/US/RU), notifications (asks for the Android 13 permission), **Sync now** with the live WorkManager status and the last sync summary, the **GitLab CI** connection (host, tokens as password fields, default branch, *Test connection*), reset of the demo data. |
| **Dashboard, statistics** (Part 1 + ) | The attention list now also shows store versions that are newer than anything tracked. |

## Screens and navigation

```
Overview ──────────── release/{id} ──┬── release/{id}/checklist
                                     ├── release/{id}/edit
                                     ├── release/{id}/pipeline/{platform} (REST: GitLab, polled)
Apps ──┬─ apps/new ──► app/{id}      └── release/{id}/log/{platform}   (WebSocket, simulation)
       └─ app/{id} ──┬── app/{id}/edit
                     ├── app/{id}/new ──► release/{id}
                     ├── app/{id}/github                              (REST: GitHub)
                     ├── app/{id}/gitlab                              (REST: GitLab, shipped versions)
                     └── release/{id}
Stats
Settings
```

Four top-level destinations in the floating tab bar; the detail routes carry typed arguments
(`Int` ids, the platform as a `String`) that the per-screen ViewModels read from their `SavedStateHandle`.

## Screenshots

The additional feature is the **release workflow** — status transitions with conditions, decided by the
domain and persisted in Room. Every badge, button and number below is derived from the stored stage history:

| Submission checklist decides the review | Staged rollout — a conditional transition | Overview — attention list driven by the workflow |
| --- | --- | --- |
| ![Checklist](screenshots/workflow-checklist.png) | ![Rollout](screenshots/workflow-rollout.png) | ![Overview](screenshots/dashboard.png) |

*Checklist (Dala Market 1.3.0):* items marked "Reviewer checks" are bound to store guidelines; while one of
them is unchecked, "Check review status" ends in `Rejected` citing that guideline. Ticking a box is a Room
update (`toggleChecklistItem`) and the progress bar, the release card and the overview recompute from the
Flow. *Rollout (Nomad Pay 3.5.0, Android):* `Rolling out 20 %` can only move up, in steps the slider
constrains, and only on Google Play — iOS has no staged rollout, so its track never shows this action.
*Overview:* a rejected iOS review and a review waiting for two days surface as "Needs attention"; the
Signal row comes from the App Store lookup (the store has 8.37, newer than the tracked 7.52.0).

| Apps — per-platform stage of every release | Statistics — review times, approval rate, rejections | Settings — WorkManager status, DataStore preferences | Build log — WebSocket stream |
| --- | --- | --- | --- |
| ![Apps](screenshots/apps.png) | ![Statistics](screenshots/stats.png) | ![Settings](screenshots/settings.png) | ![Build log](screenshots/log.png) |

*Apps:* `In review`, `Rolling out 20 %`, `Building`, `Draft`, `Live` are the current stages of each
platform track, i.e. the last row of its `stage_events`. *Statistics:* average review per store, 80 %
approval over 10 review cycles and the rejection log by guideline, computed from the same rows.
*Settings:* the periodic store-sync request is enqueued with its next run time; the last manual sync
checked 4 apps (3 are not on the App Store — the demo apps); interval and storefront are DataStore
preferences. *Build log:* the pipeline steps streamed back over an OkHttp WebSocket.

## How to run

1. Android Studio Ladybug (2024.2) or newer with **Android SDK Platform 35**.
2. `File → Open…` → this folder (`endterm-project`). Wait for the Gradle sync (Gradle 8.13, AGP 8.13).
3. Start an emulator (API 26+) with **internet access** or connect a device and press **Run ▶**.

```bash
./gradlew assembleDebug   # app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug
```

The first launch seeds the database: three fictional apps with six releases in different states, one
real open-source app (**Signal**, `org.whispersystems.signal`, `signalapp/Signal-Android`) so that the App
Store lookup and the GitHub list show live data, and **Prosper Business** — a real app whose builds run on
the team's GitLab (`prosper-business/mobile-application`); its shipped versions are imported from the
pipeline history rather than seeded (see *Connecting a real pipeline* below).

Suggested walk-through: **Apps → Signal → Refresh** (REST call, listing appears and is cached) →
**GitHub releases** (list from the API, pull to refresh, *Track* the newest tag) → the new release
opens from the app → **Start build → Live build log** (WebSocket) → **Settings → Sync now** (WorkManager
runs, status changes `ENQUEUED → RUNNING → SUCCEEDED`, a notification arrives) → kill the app and reopen:
everything is still there (Room). Then **Apps → New app**, type `ph.telegra.Telegraph`, **Look up**.

With a GitLab connection configured: **Apps → Prosper Business** — the GitLab row says "syncing with
production…" and the shipped versions (1.2.9, 1.3.0, …) appear by themselves with their real pipeline
history; **GitLab CI · shipped versions** shows where they came from. Then **1.3.1 → Start build** (iOS) → pick
one of the recent branches (or type any ref), **Run pipeline** → the track is *Building #id* → **Pipeline #id · jobs and log** (status, jobs,
log polled live; **Run** on the manual build job) → **Update release stage** / **Check CI status** → the
track moves to *Testing (TestFlight)* or *Build failed* with the job that went red.

### Connecting a real pipeline (GitLab CI)

Nothing secret is in the repository. The app reads the GitLab connection from two places, in this order:

1. **Settings → GitLab CI** in the app (stored in DataStore on the device).
2. **`local.properties`** next to `settings.gradle.kts` (gitignored, so each developer has their own). The
   values become `BuildConfig.GITLAB_*` and are the defaults of the Settings form:

   ```properties
   gitlab.host=https://gitlab.example.com
   gitlab.token=glpat-…            # Personal access token, scope read_api (api to run manual jobs)
   gitlab.trigger_token=glptt-…    # Project → Settings → CI/CD → Pipeline trigger tokens (optional)
   gitlab.default_ref=feature/pb-123   # optional: pre-selects a branch in the dialog
   ```

What each token allows: `read_api` is enough to follow pipelines and read job logs; starting a pipeline
goes through the **trigger token** (`POST /projects/:id/trigger/pipeline`) so the personal token never
needs write scopes; **Run** on a manual job (`POST /jobs/:id/play`) needs the `api` scope and otherwise
fails with a clear message. The host must be reachable over HTTPS with a valid certificate from the
phone or emulator (a VPN, if the instance is internal).

How a pipeline maps onto the release workflow (the ProsperPay `.gitlab-ci.yml`: tests run automatically,
`build:mobile:<platform>:<flavor>` is a **manual** job, `deploy:mobile:<platform>:<flavor>` runs after it):

| Pipeline | Track |
| --- | --- |
| a test / build / deploy job of this platform failed or was canceled | **Build failed** (job name) |
| build job is `manual` | *Building* — "waiting for the manual job … run it from the pipeline screen" |
| a job is running | *Building* — "running: unit_widget_tests" |
| `deploy:mobile:<platform>:*` succeeded | **Testing** (TestFlight / Internal testing) |
| pipeline on a branch without mobile jobs (`develop`) | *Building* — explains the branch rules |

Decision logic: `CiStoreGateway.interpret(...)` — pure, testable without the network. Everything else
of the integration: `data/remote/GitLabApi.kt` (Retrofit), `data/repository/CiRepository.kt`
(`GitLabCiRepository`), `CiStoreGateway` (the production `StoreGateway`; the simulation stays the
fallback), `ui/screens/PipelineScreen.kt` + `PipelineViewModel.kt`, the GitLab card in `SettingsScreen`.

## Architecture

```
┌──────────────── UI ────────────────────┐   ┌──────────────── data ─────────────────┐   ┌──── domain ────┐
│ MainActivity                           │   │ ReleaseRepository ◄─ OfflineRelease-  │   │ (pure Kotlin)  │
│  └ ReleaseFlowApp (Scaffold + NavHost) │   │   Repository ── Room: ReleaseDatabase │   │ ReleaseStage   │
│     screens/*  components/*            │◄──│ StoreRepository ◄─ NetworkStore-      │◄──│ Release, Track │
│ ReleaseViewModel (shared)              │   │   Repository ── Retrofit: iTunes,     │   │ ReleaseService │
│ AddApp / AppDetails / GitHubReleases / │   │   GitHub · BuildLogSocket (WebSocket) │   │ ReleaseStats   │
│ BuildLog / Pipeline / Settings VMs     │   │ CiRepository ◄─ GitLabCiRepository    │   │ StoreGateway   │
│                                        │   │   ── Retrofit: GitLab API v4          │   │   ◄─ CiStore-  │
│                                        │   │ SettingsRepository ── DataStore       │   │      Gateway   │
│ AppViewModelProvider (factory)         │   │ work/: StoreSyncWorker, SyncScheduler │   └────────────────┘
└────────────────────────────────────────┘   └───────────────────────────────────────┘
                 ▲                                            ▲
                 └──────── ReleaseFlowApplication.container (AppContainer, manual DI) ────────┘
```

- **Domain** (`domain/`): unchanged rules, but the models became immutable `data class`es — with a
  database as the source of truth every object the UI sees is a snapshot of rows, so `ReleaseService`
  now returns *decisions* (`Transition`) and the repository persists them.
- **Room** (`data/local/`): `AppEntity`, `ReleaseEntity`, `TrackEntity`, `StageEventEntity`,
  `ChecklistItemEntity`, `StoreListingEntity`; nested `@Relation`s (`ReleaseWithDetails` →
  `TrackWithEvents`) read in `@Transaction`; an abstract `ReleaseDao` with `Flow` queries, `suspend`
  writes and a transactional `insertReleaseGraph`. A track's stage is the last row of its history —
  the schema cannot disagree with the domain. `Mappers.kt` encodes the sealed `ReleaseStage` as
  `stage / detail / extra` columns.
- **Repositories** (`data/repository/`): `ReleaseRepository` (interface) ← `OfflineReleaseRepository`
  (Room); `StoreRepository` ← `NetworkStoreRepository` (Retrofit, caches listings in Room);
  `SettingsRepository` (DataStore). Network errors propagate as `IOException` / `HttpException` and
  are turned into UI states by the ViewModels.
- **Network** (`data/remote/`): one `OkHttpClient` (timeouts, logging in debug, User-Agent), Retrofit
  instances per base URL (iTunes, GitHub, and one per GitLab host with a `PRIVATE-TOKEN` interceptor
  that reads the token from Settings on every request), `@Serializable` DTOs with defaults and
  `ignoreUnknownKeys`, and `BuildLogSocket`, a WebSocket wrapped in a `callbackFlow` that closes the
  socket when the collector is cancelled.
- **CI gateway**: the domain's `StoreGateway` has two implementations — `SimulatedStoreGateway` and
  `CiStoreGateway` (GitLab for apps with a `ciProject`, simulation otherwise). The ViewModel calls
  `repository.startBuild(...)` / `applyExternalAction(CheckCi)` and never knows which one answered;
  swapping them was a one-line change in `DefaultAppContainer`.
- **Background** (`data/work/`): `StoreSyncWorker : CoroutineWorker` reads the container from the
  `Application`, refreshes every listing, records a summary in DataStore, notifies on new versions and
  returns `retry()` when the network failed; `SyncScheduler` owns the unique periodic and one-time
  requests and exposes their `WorkInfo` as `Flow`.
- **UI** (`ui/`): the shared `ReleaseViewModel` collects `ReleaseRepository.data` once; screens with
  network state of their own have a ViewModel scoped to their back-stack entry
  (`viewModel(factory = AppViewModelProvider.Factory)`) and read arguments from `SavedStateHandle`.
  Navigation after a "create" is a one-shot `NavigationEvent` in the state, emitted once Room has
  delivered the new row.

## Endterm — where the requirements are demonstrated

| Requirement | Where |
| --- | --- |
| Room: entities, DAO, database, relations | `data/local/Entities.kt`, `ReleaseDao.kt`, `ReleaseDatabase.kt` |
| CRUD | **C** `insertApp`, `insertReleaseGraph`, `insertChecklistItem`; **R** `observe*` Flows, `app(id)`, `release(id)`; **U** `updateApp` (Edit app), `updateRelease` (Edit release), `toggleChecklistItem`, `updateGithubRepo`, `upsertListing`; **D** `deleteApp`, `deleteRelease`, `deleteAllApps` (Reset demo data) — all reachable from the UI |
| Room `Flow` → ViewModel → Compose | `OfflineReleaseRepository.data` = `combine(observeApps, observeReleases, observeListings)` → `ReleaseViewModel.uiState` → `collectAsStateWithLifecycle()` |
| Repository pattern, MVVM | `data/repository/*` interfaces + implementations; ViewModels never see Room or Retrofit types |
| Retrofit + data classes + coroutines | `data/remote/ItunesApi.kt`, `GitHubApi.kt`, `GitLabApi.kt` (`suspend` endpoints, `@Serializable` DTOs, `@Path`/`@Query`/`@FormUrlEncoded`/`@Body`, `ResponseBody` for the plain-text job log and raw files), `Network.kt`; parallel requests with `coroutineScope { async }` in `GitLabCiRepository.shippedVersions` |
| Loading / success / error states in LazyColumn | `GitHubReleasesScreen` (`GitHubListState`), `GitLabReleasesScreen` (`GitLabListState`), `AddAppScreen` (`LookupState`), `AppDetailsScreen` (`StoreRefreshState`), `PipelineScreen` (`loading` / `error` / jobs / trace) |
| API behind Repository and ViewModel, not called from the UI | `NetworkStoreRepository` → `AddAppViewModel`, `AppDetailsViewModel`, `GitHubReleasesViewModel`, `StoreSyncWorker`; `GitLabCiRepository` → `CiStoreGateway`, `PipelineViewModel`, `SettingsViewModel` |
| Authentication, secrets outside git | `PRIVATE-TOKEN` interceptor in `Network.gitLabApi`; tokens from `local.properties` → `BuildConfig` or typed in Settings (DataStore), password fields in the UI |
| Polling vs push | `PipelineViewModel` polls the REST API (4 s while running, 20 s when finished); `BuildLogSocket` is the push model over a WebSocket |
| WorkManager with constraints, one-time and periodic | `data/work/SyncScheduler.kt` (`NetworkType.CONNECTED`, `setRequiresBatteryNotLow`, `PeriodicWorkRequest` 15 min–24 h, `OneTimeWorkRequest` "Sync now"), `StoreSyncWorker.kt` (store listings + verdicts of running GitLab pipelines) |
| Notifications | `data/work/Notifications.kt` (channel, `POST_NOTIFICATIONS` runtime request in `SettingsScreen`) |
| WebSockets | `data/remote/BuildLogSocket.kt`, `BuildLogViewModel`, `BuildLogScreen` |
| DataStore | `data/repository/SettingsRepository.kt`, `SettingsScreen` |
| Dependency injection | `di/AppContainer.kt`, `ReleaseFlowApplication`, `ui/AppViewModelProvider.kt` |
| Configuration changes | ViewModels keep network results and socket connections; `SavedStateHandle` keeps route arguments; `rememberSaveable` keeps dialogs and drafts |

## Design system

Unchanged from Part 1 (`ui/theme`, `ui/components`): semantic palette in a `CompositionLocal`, flat
cards, pills, Inter / Roboto Mono, floating tab bar. New reusable components: `StoreListingCard`,
`StoreEmptyCard`, `StoreArtwork` (Coil), `AppSwitch`, `ConfirmDialog`.
