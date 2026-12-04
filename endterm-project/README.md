# ReleaseFlow — Endterm Project

Mobile Programming (KBTU, Fall 2026) · Android · Kotlin, Jetpack Compose, Room, Retrofit, WorkManager,
DataStore, Firebase Authentication. Continues the midterm project in [`../midterm-project`](../midterm-project),
the Room edition submitted as Homework 3 ([`../hw3-mvvm-room`](../hw3-mvvm-room)) and the networking /
background edition submitted as Homework 4 ([`../hw4-retrofit-workmanager`](../hw4-retrofit-workmanager)).
The endterm adds accounts and roles, the integration with a **real GitLab CI pipeline**, and removes every
piece of demonstration data: what the app shows comes from the user and from the APIs.

## 1. Application name, purpose and description

**ReleaseFlow** is a release tracker for mobile teams. A mobile release is not one event: each version goes
through CI, a test channel (TestFlight / Internal testing), the store review, a staged rollout, and only
then is live — separately on iOS and on Android. Teams keep this in chats and spreadsheets. ReleaseFlow
keeps it in one place:

- **where each version of each app is**, per platform, with the full history of stage changes — who moved
  it, when, and why (the CI pipeline id, the deploy job, the store's release date, the reviewer's reason);
- **what still blocks a submission** — a checklist per release whose "reviewer" items decide the outcome
  of the store review;
- **what needs a decision today** — rejected reviews, reviews waiting too long, halted rollouts, store
  versions newer than anything tracked;
- **how long reviews take** and how often they fail, per store, from the recorded history.

It is built around the author's own pipeline (ProsperPay's `prosper-business/mobile-application` on a
self-hosted GitLab): builds are started and followed on the actual CI, and the versions that went through
the `production` branch are imported with their real timestamps.

## 2. Features

| Area | What the app does |
| --- | --- |
| **Accounts** | Sign up / sign in with e-mail and password (Firebase Authentication), sessions survive restarts, password reset by e-mail, e-mail verification. **Profile** screen with the account as the server reports it (name, e-mail, verification, provider, user id, created / last sign-in) — reloaded from the server on demand; the display name is editable. Sign out keeps the local data and continues as a guest. |
| **Two roles** | See §3. Guests read everything and use the public APIs; signed-in users manage releases, run the workflow, use the CI integration and the background sync. Restricted actions are hidden for guests, and every write is re-checked in the ViewModels (a guest always gets "Sign in to …", never a change). |
| **Apps** | Create / edit / delete apps (bundle id, package name, GitHub repository, GitLab project) with validation; the **App Store lookup** fills the name and shows the listing before saving; the App Store card (version, rating, notes, icon, seller) is cached in Room and refreshed manually or by the background worker, with a pill comparing the store version to what is tracked. |
| **Releases** | Create / edit / delete releases; one track per platform with the stages `Draft → Building → Testing → Submitted → In review → Approved / Rejected → Rolling out → Live` (`Build failed`, `Halted`); the domain decides which actions a stage allows; Android supports staged rollout with a slider; every change is a row in the stage history with its **actor**. |
| **Submission checklist** | Generated per release; items bound to a store guideline decide the simulated review — an unchecked one ends in `Rejected` citing the guideline. |
| **Real CI (GitLab)** | For an app linked to a GitLab project: **Start build** lists the recently changed branches and starts a pipeline (trigger token) or attaches to the branch's latest one; **Check CI status** maps the pipeline's jobs onto the workflow (`deploy:mobile:<platform>` green → Testing, a red job → Build failed with its name); the **Pipeline** screen polls status, jobs and the live job log, and can run manual jobs. **Shipped versions**: the versions that went through `production` are discovered from the pipelines and `pubspec.yaml` at each commit and imported with their real history (pipeline id, build-job start, deploy-job finish, build number from the job log, App Store release date from iTunes); the import runs when the app screen opens and in the background worker. |
| **GitHub** | Releases of a linked public repository (tag, date, author, assets, notes), pull-to-refresh, one-tap import as a tracked release. |
| **Live build log** | For apps without a CI project, a WebSocket streams the (simulated) build log; a line can be pushed by hand. |
| **Overview / Statistics** | Attention list, upcoming releases, recent activity; average review time per store, approval rate, rejections by guideline, releases per month — all computed from the stored history. |
| **Settings** | Account card; background sync on/off and interval with the live WorkManager status; App Store storefront; notifications (runtime permission); GitLab host and tokens (password fields, "Test connection"); delete all local data. |

## 3. Guest and authenticated user

| | Guest | Authenticated user |
| --- | --- | --- |
| Browse apps, releases, stage history, checklist, statistics | yes | yes |
| App Store lookup / refresh, GitHub releases list (public APIs) | yes | yes |
| Pipeline screen of a tracked build, shipped-versions list (read) | yes (when the device has a GitLab token) | yes |
| Add / edit / delete apps and releases, link repositories | — | yes |
| Workflow actions (submit, check review, rollout, start build, check CI…) | — | yes, recorded with the user's name in the history |
| Import GitHub / GitLab versions | — | yes |
| GitLab tokens, background sync settings, "Sync now", delete local data | — | yes |
| Profile (server-side account data), name change, verification, sign out | — | yes |

The role is the `AuthState` in `ReleaseUiState` (`Guest` / `SignedIn(user)`); screens hide restricted
controls and show "Sign in" instead; `navigateSignedIn` in `ReleaseFlowApp` sends guests to the sign-in
screen instead of a form; `ReleaseViewModel.requireSignedIn` and the form ViewModels refuse writes from
guests; the worker skips the CI part when nobody is signed in (the tokens are the user's).

There is no demo account and no seeded data: everyone creates their own account in the app, and the
database starts empty.

## 4. Screens

```
Overview ──────────── release/{id} ──┬── release/{id}/checklist
                                     ├── release/{id}/edit                                 (account)
                                     ├── release/{id}/pipeline/{platform}  (REST: GitLab, polled)
Apps ──┬─ apps/new  (account)        └── release/{id}/log/{platform}       (WebSocket)
       └─ app/{id} ──┬── app/{id}/edit      (account)
                     ├── app/{id}/new ──► release/{id}   (account)
                     ├── app/{id}/github     (REST: GitHub)
                     ├── app/{id}/gitlab     (REST: GitLab, shipped versions)
                     └── release/{id}
Stats
Settings ──┬── auth/sign-in ──► auth/sign-up
           └── profile  (account)
```

| Overview | Apps | App — listing, links, releases | Release — tracks, actions, history |
| --- | --- | --- | --- |
| ![Overview](screenshots/dashboard.png) | ![Apps](screenshots/apps.png) | ![App](screenshots/app.png) | ![Release](screenshots/release.png) |

| Submission checklist | Staged rollout | Start build — branch picker | Pipeline — jobs and log |
| --- | --- | --- | --- |
| ![Checklist](screenshots/workflow-checklist.png) | ![Rollout](screenshots/workflow-rollout.png) | ![Start build](screenshots/start-build.png) | ![Pipeline](screenshots/pipeline.png) |

| Shipped versions (GitLab) | GitHub releases | New app — App Store lookup | Build log — WebSocket |
| --- | --- | --- | --- |
| ![Shipped](screenshots/shipped-versions.png) | ![GitHub](screenshots/github.png) | ![New app](screenshots/add-app.png) | ![Build log](screenshots/log.png) |

| Sign in | Create account | Profile | Settings | Statistics |
| --- | --- | --- | --- | --- |
| ![Sign in](screenshots/sign-in.png) | ![Sign up](screenshots/sign-up.png) | ![Profile](screenshots/profile.png) | ![Settings](screenshots/settings.png) | ![Statistics](screenshots/stats.png) |

## 5. Offline, network, notifications and background work

**Offline.** Room is the single source of truth: every screen is a `Flow` from the DAO, so the whole app —
apps, releases, history, checklists, statistics, the cached App Store listings — works without a network.
Writes that do not need a server (workflow steps, checklist, forms) work offline too. Screens that need a
server show a state, not a crash: *loading*, *error with Retry* (`IOException` → "No connection"), *empty*
("Not on the App Store", "No releases"), *success*. The App Store card shows the cached listing with its
`fetchedAt` while the refresh fails.

**Network.** Retrofit + kotlinx.serialization over one OkHttp client (timeouts, logging in debug builds):
iTunes Search API (`ItunesApi`), GitHub Releases (`GitHubApi`), GitLab API v4 (`GitLabApi`: projects,
branches, pipelines, jobs, job logs as `ResponseBody`, raw repository files, pipeline trigger with
`@FormUrlEncoded`, `POST /pipeline` with a JSON `@Body`). The GitLab client adds the token with an
interceptor; the token is read on every request from DataStore. `retryOnNetwork` retries transient
failures (no connection, timeout, 5xx, 429) three times with exponential back-off and lets 4xx through,
so a wrong token or a missing project is reported at once. Every repository call turns transport and HTTP
errors into one readable exception (`CiException`, `AuthException`) that the ViewModel shows as a state
or a snackbar. DTOs (`data/remote`) never leave the data layer: mappers turn them into domain models,
entities (`data/local`) are the Room side.

**Caching and refresh.** App Store listings are cached in `store_listings` and refreshed by the Refresh
button or by the periodic worker; GitLab's shipped versions become releases in Room (imported on the app
screen, by "Track all" and by the worker; `pubspec.yaml` lookups are cached per commit); GitHub releases
are fetched on demand with pull-to-refresh. Nothing is fetched twice for the same screen visit.

**Notifications.** One channel (`store_updates`), created at start-up; the `POST_NOTIFICATIONS` runtime
permission is requested from the Settings switch on Android 13+. Notifications are posted by the worker
for actual events: a new store version of a tracked app, a build that reached its test channel or failed
on CI, and the summary of a manual sync.

**Background.** `StoreSyncWorker : CoroutineWorker` is scheduled by WorkManager as unique periodic work
(15 min – 24 h, `ExistingPeriodicWorkPolicy.UPDATE`) with constraints *network connected* and *battery not
low*, and as a one-time request for "Sync now". It refreshes every listing, asks GitLab about every
build in progress, imports new production versions, records a summary in DataStore and returns
`Result.retry()` when the network failed (exponential back-off). Its `WorkInfo` state is shown live on the
Settings screen (`ENQUEUED → RUNNING → SUCCEEDED`, next run time).

**Persistence and migrations.** Room schema version 7 with explicit `Migration`s (`1→2` adds
`apps.ciProject`, `6→7` adds `stage_events.actor`), so an update keeps the data. Settings live in
Preferences DataStore. The session is kept by Firebase Authentication across restarts.

## 6. Technologies and architecture

Kotlin 2.1, Jetpack Compose + Material 3 (BOM 2024.12), Navigation Compose, Lifecycle ViewModel +
`SavedStateHandle`, Room 2.7 (KSP), Preferences DataStore, WorkManager 2.10, Retrofit 2.11 +
kotlinx.serialization, OkHttp 4.12 (REST and WebSocket), Coil, Firebase Authentication (BOM 33.7) with
`kotlinx-coroutines-play-services`.

```
┌──────────────── UI ────────────────────┐   ┌──────────────── data ─────────────────┐   ┌──── domain ────┐
│ MainActivity                           │   │ AuthRepository ◄─ FirebaseAuth-       │   │ (pure Kotlin)  │
│  └ ReleaseFlowApp (Scaffold + NavHost) │   │   Repository ── Firebase Auth         │   │ AuthState,     │
│     screens/*  components/*            │◄──│ ReleaseRepository ◄─ OfflineRelease-  │◄──│   UserProfile  │
│ ReleaseViewModel (shared: data, auth)  │   │   Repository ── Room (migrations)     │   │ ReleaseStage   │
│ Auth / Profile / AddApp / AppDetails / │   │ StoreRepository ◄─ NetworkStore-      │   │ Release, Track │
│ GitHub / GitLab / Pipeline / BuildLog /│   │   Repository ── Retrofit: iTunes,     │   │ ReleaseService │
│ Settings ViewModels                    │   │   GitHub · BuildLogSocket (WebSocket) │   │ ReleaseStats   │
│ AppViewModelProvider (factory)         │   │ CiRepository ◄─ GitLabCiRepository    │   │ StoreGateway   │
│                                        │   │   ── Retrofit: GitLab API v4          │   │   ◄─ CiStore-  │
│                                        │   │ ShippedVersionImporter                │   │      Gateway   │
│                                        │   │ SettingsRepository ── DataStore       │   └────────────────┘
│                                        │   │ work/: StoreSyncWorker, SyncScheduler │
└────────────────────────────────────────┘   └───────────────────────────────────────┘
                 ▲                                            ▲
                 └──────── ReleaseFlowApplication.container (AppContainer, manual DI) ────────┘
```

- **MVVM + Repository.** Screens are composables that receive state and callbacks. The shared
  `ReleaseViewModel` (Activity scope) collects `ReleaseRepository.data` — a `combine` of three Room
  `Flow`s — and `AuthRepository.state`, and exposes one immutable `ReleaseUiState` as a `StateFlow`
  collected with `collectAsStateWithLifecycle()`. Screens with network state of their own have a
  ViewModel scoped to their back-stack entry and read route arguments from `SavedStateHandle`.
  ViewModels depend on repository **interfaces**; the implementations (Room, Retrofit, Firebase) are
  wired in `DefaultAppContainer` (manual DI, created in `Application`) and handed to ViewModels by
  `AppViewModelProvider`'s `viewModelFactory`.
- **Three kinds of models.** DTOs with `@Serializable` (`data/remote`) ↔ domain `data class`es
  (`domain/model`) ↔ Room entities (`data/local`); `Mappers.kt` and the DTO mappers convert between
  them. The sealed `ReleaseStage` is stored as `stage / detail / extra` columns.
- **Domain rules without Android.** `allowedActions(platform, stage)` says what a track can do;
  `ReleaseService` returns decisions (`Transition`) that the repository persists; `StoreGateway` is
  the outside world with two implementations — `SimulatedStoreGateway` (store review, apps without CI)
  and `CiStoreGateway` (GitLab); `CiStoreGateway.interpret` and `ShippedVersionImporter.history` are
  pure functions, tested on the JVM.
- **One-shot events.** Snackbar messages and post-create navigation are `UiMessage` / `NavigationEvent`
  values in the state, acknowledged by id, so a rotation never repeats them.
- **Secrets stay out of git.** GitLab tokens come from `local.properties` → `BuildConfig` or from the
  Settings screen (DataStore, password fields); the HTTP logger runs at `BASIC` and never prints
  headers; `google-services.json` (the Firebase project config) is gitignored and supplied per developer.

## 7. Installation and configuration

1. **Android Studio** Ladybug (2024.2) or newer, Android SDK Platform 35, an emulator or device with API 26+
   and internet access.
2. **Firebase Authentication** (needed for sign-up / sign-in; without it the app builds and runs as a
   guest and says so on the sign-in screen). `app/google-services.json` is **not in the repository**
   (gitignored) — add your own: in the [Firebase console](https://console.firebase.google.com) create a
   project → *Add app* → Android, package name `kz.kbtu.releaseflow` → download `google-services.json`
   into `endterm-project/app/` → *Authentication → Sign-in method → Email/Password → Enable*. The Gradle
   plugin is applied only when the file exists (`app/build.gradle.kts`). Reviewers can also ask the author
   for the file of the project used at the defense.
3. **GitLab CI** (optional, for apps linked to a GitLab project): either type host, personal access token
   (`read_api`), pipeline trigger token and default branch in **Settings → GitLab CI**, or put them into
   `endterm-project/local.properties` (gitignored):

   ```properties
   gitlab.host=https://gitlab.example.com
   gitlab.token=glpat-…            # personal access token, scope read_api (api to run manual jobs)
   gitlab.trigger_token=glptt-…    # project → Settings → CI/CD → Pipeline trigger tokens (optional)
   gitlab.default_ref=feature/…    # optional
   ```

   `read_api` follows pipelines and reads logs; starting a pipeline uses the trigger token so the personal
   token never needs write scopes; **Run** on a manual job needs `api` and otherwise fails with a clear
   message. The host must be reachable over HTTPS from the device.
4. `File → Open…` → `endterm-project`, let Gradle sync (Gradle 8.13, AGP 8.13), **Run ▶**.

```bash
./gradlew assembleDebug   # app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug
```

**First run.** The database is empty. *Settings → Create account*, then *Apps → New app*: type a bundle id
(for example the one of your own app), **Look up**, save. Link a GitLab project on the edit screen and the
versions that went through `production` are imported with their history; link a GitHub repository to import
its releases. Guests can do everything except change data.

### How a pipeline maps onto the workflow

`CiStoreGateway.interpret(platform, stage, pipeline, jobs)` (ProsperPay's `.gitlab-ci.yml`: tests run
automatically, `build:mobile:<platform>:<flavor>` is a manual job, `deploy:…` runs after it):

| Pipeline | Track |
| --- | --- |
| a test job (test stages) or this platform's build / deploy job failed or was canceled | **Build failed** (job name) |
| `deploy:mobile:<platform>:*` succeeded | **Testing** (TestFlight / Internal testing) |
| build job is `manual` / a job is running / queued | *Building* with the reason in the history note |
| pipeline on a branch without mobile jobs (`develop`) | *Building* — explains the branch rules |

The other platform's jobs and red report jobs (`allure_report`, `pages`) do not affect a track.

## 8. Where the endterm requirements are demonstrated

| Requirement | Where |
| --- | --- |
| Midterm requirements (navigation, reusable composables, state hoisting, ViewModel + StateFlow, configuration changes) | `ui/ReleaseFlowApp.kt`, `ui/components/*`, `ui/ReleaseViewModel.kt`; forms keep drafts in ViewModels / `rememberSaveable` |
| Loading / empty / success / error states, validation, feedback | `GitHubReleasesScreen`, `GitLabReleasesScreen`, `PipelineScreen`, `AddAppScreen` (`LookupState`), `AuthScreens` (`AuthUiState` validation), snackbars via `UiMessage` |
| Sign-up, sign-in, logout; session across restarts | `data/auth/AuthRepository.kt` (`FirebaseAuthRepository`), `AuthViewModel`, `AuthScreens.kt`, `ProfileViewModel.signOut`; the session is Firebase's |
| Profile with remotely retrieved user information | `ProfileScreen` / `ProfileViewModel.refresh` → `AuthRepository.reload()` (server), `UserProfile` |
| Guest and authenticated roles, protected functionality, auth errors | §3; `ReleaseUiState.auth`, `ReleaseFlowApp.navigateSignedIn`, `ReleaseViewModel.requireSignedIn`, `Add/EditApp/EditRelease/AppDetails/GitLabReleases` ViewModels; `AuthException` mapping |
| Remote data with Retrofit + coroutines; loading, errors, responses, retries | `data/remote/*Api.kt`, `Retry.kt` (`retryOnNetwork`), `NetworkStoreRepository`, `GitLabCiRepository` |
| Cache in Room, manual / automatic refresh | `store_listings` (Refresh button, worker), imported releases (`ShippedVersionImporter`, app screen + worker) |
| Room: entities, DAOs, relationships, UI-driven CRUD; Flow → UI | `data/local/Entities.kt` (6 tables, FKs, `@Relation`), `ReleaseDao.kt`, `OfflineReleaseRepository.data` → `ReleaseViewModel` |
| Offline feature, data across restarts, migrations | §5; `ReleaseDatabase.kt` (`MIGRATION_1_2`, `MIGRATION_6_7`) |
| Notifications, permission, channel | `data/work/Notifications.kt`, `SettingsScreen` (`POST_NOTIFICATIONS`) |
| WorkManager with constraints and failures | `data/work/SyncScheduler.kt`, `StoreSyncWorker.kt` (`Result.retry()`) |
| WebSocket (optional) | `data/remote/BuildLogSocket.kt`, `BuildLogViewModel` |
| MVVM, Repository, DTO / entity / domain separation, DI | §6 |
| No hardcoded demo data, no demo users, no secrets in git | no seed (`ReleaseRepository.open()`), accounts created in the app, `local.properties` ignored |

## Design system

Unchanged from the midterm (`ui/theme`, `ui/components`): semantic palette in a `CompositionLocal`, flat
cards, pills, Inter / Roboto Mono, floating tab bar. Reusable components added since: `StoreListingCard`,
`StoreEmptyCard`, `StoreArtwork` (Coil), `AppSwitch`, `ConfirmDialog`, `StartBuildDialog`, `AppMonogram`.
