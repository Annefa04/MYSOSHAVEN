# CHAPTER 4: IMPLEMENTATION

## 4.1 Introduction

This chapter describes the implementation of **MySOS Haven**, an Android-based personal safety application that provides manual and AI-assisted emergency (SOS) alerting, real-time location sharing within trusted "circles," geofenced safe-zone and saved-place check-ins, and biometric-based anomaly detection. It explains the development environment, the system architecture, the database design, and the implementation of each functional module, supported by code excerpts drawn directly from the project source.

The system was implemented natively for Android using Kotlin, following the Model-View-ViewModel (MVVM) architectural pattern with a Repository layer mediating access to a Supabase (PostgreSQL) backend. Real-time delivery of emergency alerts is achieved through Supabase Realtime broadcast channels, reinforced with a WhatsApp Business API (GREEN API) gateway and Firebase Cloud Messaging (FCM) as redundant delivery paths.

## 4.2 Development Environment and Tools

| Category | Tool / Technology | Version |
|---|---|---|
| IDE | Android Studio | — |
| Language | Kotlin | 2.3.20 |
| Build system | Gradle (Android Gradle Plugin) | AGP 8.13.2 |
| Minimum SDK / Target SDK | Android 9.0 (API 28) / API 36 | — |
| Backend-as-a-Service | Supabase (PostgreSQL, Realtime, Storage) | supabase-kt 3.5.0 |
| Push notifications | Firebase Cloud Messaging | Firebase BOM 33.1.2 |
| HTTP client | Ktor Client (Android engine) | 3.0.0 |
| Concurrency | Kotlin Coroutines | 1.7.3 / 1.9.0 |
| Serialization | Kotlinx Serialization (JSON) | 1.7.3 |
| Maps | osmdroid (OpenStreetMap) | 6.1.14 |
| Location services | Google Play Services Location (FusedLocationProviderClient, ActivityRecognition) | 21.0.1 |
| Wearable/health data | AndroidX Health Connect | 1.1.0-rc01 |
| Background scheduling | WorkManager | 2.9.0 |
| Charting | MPAndroidChart | 3.1.0 |
| Image loading | Coil | 2.7.0 |
| Email delivery | JavaMail (com.sun.mail:android-mail) via Gmail SMTP | 1.6.7 |
| Third-party messaging | GREEN API (WhatsApp Business gateway) | REST/HTTP |
| Serverless functions | Supabase Edge Functions (Deno/TypeScript) | — |
| Static web hosting | Firebase Hosting, Vercel | — |

The choice of Supabase over Firebase Firestore was made to obtain a relational (PostgreSQL) data model — necessary for the join-heavy queries between `users`, `groups`, `group_members`, `user_location`, and `sos_alerts` — while retaining a managed real-time channel comparable to Firebase's.

## 4.3 System Architecture Implementation

The application follows an **MVVM (Model-View-ViewModel)** pattern with an explicit Repository layer:

```
UI (Activity / Fragment)
      │  observes StateFlow / LiveData
      ▼
ViewModel  (AuthViewModel, LiveLocationViewModel, SafeZoneViewModel)
      │  calls suspend functions
      ▼
Repository (AuthRepository, GroupRepository, LiveLocationRepository,
            CheckInRepository, BiometricRepository, OverpassRepository)
      │  wraps calls in Result<T>, executes on Dispatchers.IO
      ▼
SupabaseClient (Postgrest / Realtime / Storage)  ──▶  PostgreSQL (Supabase)
```

The source is organised into the following packages under `com.example.mysoshaven`:

| Package | Responsibility |
|---|---|
| `ui.auth`, `ui.home`, `ui.alert`, `ui.splash` | Activities and Fragments (Views) |
| `viewmodel` | `AuthViewModel`, `LiveLocationViewModel`, `SafeZoneViewModel`, `ViewModelFactory` |
| `repository` | Data-access layer wrapping Supabase queries |
| `data.model` | `@Serializable` DTOs mapped to database columns |
| `network` | `SupabaseClient` (backend client singleton), `NotificationService` (WhatsApp/FCM) |
| `service` | `LiveLocationService` (foreground service), `SmartAlertEngine`, `MyFirebaseMessagingService`, `HealthConnectManager`/`Worker`, `SmartWatchDataManager`, `SensorDataReplayer` |
| `receiver` | `BootReceiver`, `ActivityTransitionReceiver`, `SmartWatchReceiver` |
| `utils` | `SessionManager`, `PrivacyManager`, `EmailService`, `OtpManager`, `MetricsLogger` |

This layering is applied pragmatically rather than strictly: performance-sensitive components such as `LiveLocationService` and simpler screens such as `CirclesFragment` call repositories directly rather than routing through a ViewModel, in order to reduce overhead in the background service and avoid unnecessary boilerplate on screens with trivial state.

## 4.4 Database Implementation

The backend is a Supabase-hosted PostgreSQL instance, accessed through the Supabase Kotlin SDK's Postgrest, Realtime and Storage modules, configured as a singleton:

```kotlin
object SupabaseClient {
    private const val SUPABASE_URL = "https://pvqtnfaglaobgeytudtj.supabase.co"
    private const val SUPABASE_KEY = "eyJhbGciOi..." // anon key

    val client: SupabaseClient by lazy {
        createSupabaseClient(supabaseUrl = SUPABASE_URL, supabaseKey = SUPABASE_KEY) {
            install(Postgrest)
            install(Realtime)
            install(Storage)
            defaultSerializer = KotlinXSerializer(Json {
                ignoreUnknownKeys = true
                isLenient = true
                coerceInputValues = true
            })
        }
    }
}
```

Rather than using Supabase's built-in Auth service, the system implements a **custom authentication table** (`users`) so that all profile, address, and emergency-contact data can live in a single row per user, simplifying the multi-step registration flow described in §4.5.1.

### 4.4.1 Core Tables

| Table | Purpose | Key columns |
|---|---|---|
| `users` | Account, profile, emergency-contact and verification data | `user_id` (PK), `email`, `password_hash`, `phone_number`, `emergency_contact_name/relationship/phone/email`, `is_verified`, `verification_token`, `fcm_token`, `profile_picture_url` |
| `groups` | Safety "circles" | `group_id` (PK), `group_name`, `created_by`, `invite_token` |
| `group_members` | Many-to-many membership with role | `group_id`, `user_id`, `role` (`Admin` / `Member`) |
| `user_location` | Latest known position per user (upserted, one row per user) | `user_id`, `latitude`, `longitude`, `battery_level`, `is_sos`, `distance`, `moving_time`, `activity_type`, `updated_at` |
| `sos_alerts` | History of triggered alerts | `user_id`, `group_id`, `alert_type`, `latitude`, `longitude`, `status` (`Active`/`Resolved`) |
| `saved_places` | User-defined geofenced places for check-in | referenced by `CheckInRepository` |
| `biometric_data` | Heart rate / step data ingested from Health Connect and smartwatch sources | referenced by `BiometricRepository` |
| `system_metrics` | Research-evaluation instrumentation (see §4.5.9) | `user_id`, `event_type`, `scenario_type`, `detection_time_ms`, `latency_ms`, `gps_accuracy_m`, `alert_delivered` |

The `User` model illustrates the mapping between Kotlin DTOs and PostgreSQL columns via `kotlinx.serialization`:

```kotlin
@Serializable
data class User(
    @SerialName("user_id") val userId: Int? = null,
    @SerialName("full_name") val fullName: String = "",
    @SerialName("email") val email: String = "",
    @SerialName("password_hash") val passwordHash: String = "",
    @SerialName("phone_number") val phoneNumber: String = "",
    @SerialName("emergency_contact_name") val emergencyContactName: String = "",
    @SerialName("emergency_phone") val emergencyPhone: String = "",
    @SerialName("is_verified") val isVerified: Boolean? = false,
    @SerialName("verification_token") val verificationToken: String? = null,
    @SerialName("fcm_token") val fcmToken: String? = null,
    @SerialName("profile_picture_url") val profilePictureUrl: String? = null
    // ...address and demographic fields omitted for brevity
)
```

### 4.4.2 Storage and Serverless Functions

Profile pictures are stored in a Supabase Storage bucket (`profile-pictures`); each upload is written under a timestamped path (`{userId}/profile_{timestamp}.jpg`) so every save is a fresh `INSERT` rather than an `UPDATE`, avoiding row-level-security complications on `storage.objects`.

Email verification is completed server-side through a Supabase **Edge Function** (`supabase/functions/verify-email/index.ts`, Deno runtime). The function receives a `token` query parameter from the link emailed to the user, looks up the matching row in `users`, sets `is_verified = true`, and issues a 302 redirect to a static confirmation page (`verify.html`, hosted on Vercel) showing a success or error state.

## 4.5 Module Implementation

### 4.5.1 User Authentication Module

**Files:** `ui.auth.MainActivity`, `RegisterActivity`, `EmailVerificationActivity`, `ForgotPasswordActivity`, `ChangePasswordActivity`; `viewmodel.AuthViewModel`; `repository.AuthRepository`; `utils.EmailService`, `utils.OtpManager`.

Registration is implemented as a five-step `ViewFlipper` wizard (`layout_register_step1.xml` … `layout_register_step5.xml`) collecting personal details, home address, emergency-contact information, credentials, and finally an email-based verification step. Login queries the `users` table directly and requires `is_verified == true`:

```kotlin
suspend fun login(email: String, password: String): Result<User> {
    return withContext(Dispatchers.IO) {
        val users = client.from("users")
            .select {
                filter {
                    eq("email", email)
                    eq("password_hash", password)
                }
            }.decodeList<User>()

        if (users.isNotEmpty()) Result.success(users.first())
        else Result.failure(Exception("Invalid email or password"))
    }
}
```

Two independent recovery/verification flows are implemented:

- **Email link verification** (registration): `AuthRepository.updateVerificationToken()` writes a UUID-based token to the user's row; the Edge Function described in §4.4.2 flips `is_verified` when the emailed link is opened.
- **OTP-based password reset**: `OtpManager` generates an in-memory 6-digit code with a 5-minute expiry window, delivered through `EmailService` (Gmail SMTP via JavaMail) and verified locally in `ForgotPasswordActivity`'s three-step flow (email → OTP → new password) before `AuthRepository.updatePassword()` is called.

`AuthViewModel` exposes state through a sealed `AuthState` (`Idle`, `Loading`, `Success`, `Error`, `OtpSent`, `OtpVerified`, `PasswordResetSuccess`) consumed by the UI as a `StateFlow`.

### 4.5.2 SOS Emergency Alert Module

**Files:** `ui.home.HomepageFragment` (manual trigger button), `ui.alert.EmergencyCountdownActivity`, `repository.LiveLocationRepository`, `network.NotificationService`.

An SOS can be raised in two ways: manually, via the SOS button on the home dashboard, or automatically, via the `SmartAlertEngine` (§4.5.3). Both paths converge on `EmergencyCountdownActivity`, a full-screen activity that gives the user 15 seconds to cancel ("I AM SAFE") before the alert is dispatched, accompanied by an alarm-channel notification with sound and vibration.

`LiveLocationRepository.triggerSos()` is the core dispatch routine. It resolves the user's groups from an in-memory cache (5-minute TTL, warmed at service start so the SOS path never blocks on a database round-trip), then fans the alert out over three parallel channels — a Supabase Realtime broadcast to each group's channel, a database write marking `user_location.is_sos = true` and inserting a row into `sos_alerts`, and a fire-and-forget WhatsApp broadcast to the emergency contact and group members via GREEN API:

```kotlin
suspend fun triggerSos(userId: Int, lat: Double?, lng: Double?, ...): Result<Unit> {
    return withContext(Dispatchers.IO) {
        val groups = if (cache fresh) cachedGroups else getUserGroups(userId).getOrNull() ?: emptyList()
        if (groups.isEmpty()) throw Exception("User is not in any group")

        coroutineScope {
            // Phase 1 — realtime broadcast (fastest path to other members' devices)
            val broadcastJobs = groups.map { group ->
                async {
                    val channel = client.realtime.channel("sos_broadcast_${group.groupId}")
                    if (channel.status.value != RealtimeChannel.Status.SUBSCRIBED) channel.subscribe()
                    channel.broadcast("sos_alert", buildJsonObject {
                        put("user_id", userId); put("group_id", group.groupId)
                        put("latitude", currentLat); put("longitude", currentLng)
                        put("sender_name", senderName)
                    })
                }
            }
            // Phase 2 — persisted state, run in parallel with the broadcast
            val markSosJob     = async { client.from("user_location").upsert(...) { onConflict = "user_id" } }
            val insertAlertsJob = async { groups.forEach { client.from("sos_alerts").insert(...) } }

            backgroundScope.launch { sendWhatsAppAlerts(userId, currentLat, currentLng, groups) }

            (broadcastJobs + listOf(markSosJob, insertAlertsJob)).awaitAll()
        }
        Result.success(Unit)
    }
}
```

Alert reception is deliberately redundant: group members receive the SOS through the Realtime broadcast channel *and* a `postgresChangeFlow` subscription on `INSERT` into `sos_alerts` (so a client that missed the broadcast still picks it up on the next poll/reconnect), *and* a WhatsApp text message containing a Google Maps link built from the reported coordinates, *and* an FCM push handled by `MyFirebaseMessagingService` that raises a high-priority, full-screen alarm notification.

### 4.5.3 Smart Alert Detection Engine (AI-Assisted Auto-SOS)

**Files:** `service.SmartAlertEngine`, `service.LiveLocationService` (sensor/telemetry loop), `service.SensorDataReplayer`, `receiver.SmartWatchReceiver`.

To support automatic emergency detection without a manual trigger, `SmartAlertEngine.processTelemetry()` evaluates each telemetry sample (heart rate, linear-acceleration magnitude, motion status, fall flag) against thresholds derived from published references and datasets:

- **Fall detection** — thresholded against the SisFall dataset (forward falls average 27.4 m/s², std 4.2), with a two-reading confirmation gate in the service to reject brief stumbles (6–14 m/s²).
- **Vehicle-crash detection** — thresholded against MobiAct's `CON_TRAFFIC` scenario (mean peak 20.5 m/s², std 8.3), and gated on `motionStatus == "IN_VEHICLE"` so that sports or sudden phone movement cannot trigger the crash branch.
- **Heart-rate anomalies** — panic-level tachycardia at ≥180 BPM (AHA guideline for non-maximal exertion), resting tachycardia at ≥100 BPM, and symptomatic bradycardia at ≤45 BPM (ESC guideline). During detected workouts (`RUNNING`, `WALKING`, `ON_BICYCLE`) only the panic threshold is evaluated, since a hard run can legitimately reach 140–170 BPM.
- **Prolonged inactivity** — a rolling counter of consecutive near-zero-acceleration cycles (each cycle ≈5 s), escalating after 5 minutes by day or 2 minutes at night (`Calendar.HOUR_OF_DAY` between 22:00–06:00).

```kotlin
if (motionStatus == "STILL" && acceleration != null && acceleration < 0.5) {
    val cycles    = consecutiveStillCycles.incrementAndGet()
    val threshold = if (isNightTime) STILL_CYCLES_NIGHT else STILL_CYCLES_DAY
    if (cycles >= threshold) {
        consecutiveStillCycles.set(0)
        triggerEmergencyCountdown(context, userId, reasonText, MetricsLogger.SCENARIO_INACTIVITY)
        return true
    }
} else {
    consecutiveStillCycles.set(0)
}
```

Note: for live demonstration purposes the fall/crash acceleration thresholds in the current build (`FALL_THRESHOLD_MS2 = 4.0`, `CRASH_THRESHOLD_MS2 = 3.0`) are intentionally set far more sensitively than the dataset-derived values documented in the source comments (25–35 m/s²), so that the detection pipeline can be exercised reliably without needing an actual fall or collision.

When an anomaly is isolated, `triggerEmergencyCountdown()` performs several actions simultaneously: it logs the detection timestamp (**T1**) to `system_metrics` via `MetricsLogger`, freezes the last known location for the demo, starts a **service-side** 15-second countdown (so the SOS still fires automatically even if the countdown Activity fails to render, e.g. because the screen is off), builds an alarm-priority notification channel with a full-screen intent, and — where the "draw over other apps" permission has been granted — launches `EmergencyCountdownActivity` directly on top of whatever is currently on screen.

`SensorDataReplayer` supports controlled, repeatable demonstrations of each scenario (fall, crash, panic heart rate, low heart rate, night-inactivity/"chased") by replaying canned telemetry sequences derived from SisFall, MobiAct, MIT-BIH, and GeoLife datasets, dispatched through debug `Intent` actions (`REPLAY_FALL`, `REPLAY_CRASH`, `REPLAY_PANIC_HR`, etc.) handled in `LiveLocationService`.

### 4.5.4 Live Location Tracking Module

**Files:** `service.LiveLocationService`, `ui.home.LiveLocationFragment`, `PeopleLocationAdapter`, `PersonDetailBottomSheetFragment`.

Continuous tracking is implemented as a foreground service (`foregroundServiceType="location"`) built on `FusedLocationProviderClient`. The polling interval adapts to context — 5 seconds under normal operation, tightened to 2 seconds while an SOS is active — and each update is upserted into `user_location` with a three-tier fallback (full payload → core fields only → minimal lat/lng/timestamp) so that a partial schema drift on the backend does not stop location updates from being written at all:

```kotlin
suspend fun updateLocation(userId: Int, lat: Double, lng: Double, batteryLevel: Int, ...): Result<Unit> {
    // Attempt 1: full upsert (lat/lng/battery/is_sos/distance/moving_time/activity_type)
    // Attempt 2: core upsert (lat/lng/battery/is_sos) — falls back on Attempt 1 failure
    // Attempt 3: minimal upsert (lat/lng only) — falls back on Attempt 2 failure
}
```

The same service also: registers a `SensorEventListener` on `TYPE_LINEAR_ACCELERATION` for fall/crash pre-screening; reverse-geocodes coordinates for the foreground-notification text (async `Geocoder` API on Android 13+, synchronous fallback below); manages three wake locks to keep tracking alive; subscribes to each group's Realtime broadcast channel at startup to avoid a subscription delay at the moment of an SOS; and restarts itself via `AlarmManager` in `onTaskRemoved()` if the user swipes the app away, so tracking is not silently lost.

`LiveLocationFragment` renders group members' positions on an osmdroid map (chosen specifically to avoid requiring a billable Google Maps API key), backed by `PeopleLocationAdapter` for the member list and `PersonDetailBottomSheetFragment` for per-member detail.

`ActivityTransitionReceiver` consumes Google's Activity Recognition transition events (`STILL`, `WALKING`, `RUNNING`, `IN_VEHICLE`, `ON_BICYCLE`) and feeds `motionStatus` back into both the foreground notification and the Smart Alert Engine's workout-aware suppression logic.

### 4.5.5 Group / Circle Management Module

**Files:** `repository.GroupRepository`, `ui.home.CirclesFragment`, `CreateGroupDialogFragment`, `CircleMembersBottomSheetFragment`, `ui.home.JoinGroupActivity`.

Groups ("circles") are created with a randomly generated 16-character invite token and the creator is inserted as an `Admin` member in the same operation:

```kotlin
suspend fun createGroup(name: String, userId: Int): Result<Group> = withContext(Dispatchers.IO) {
    val token = UUID.randomUUID().toString().replace("-", "").take(16)
    val group = client.from("groups").insert(
        buildJsonObject { put("group_name", name); put("created_by", userId); put("invite_token", token) }
    ) { select() }.decodeSingle<Group>()

    client.from("group_members").insert(
        buildJsonObject { put("group_id", group.groupId!!); put("user_id", userId); put("role", "Admin") }
    )
    Result.success(group)
}
```

Joining is supported through two entry points: manual entry of the invite code, and a deep link of the form `mysoshaven://join?token=...`, handled by `JoinGroupActivity` and reachable from outside the app via the static redirect page `web/join.html` (hosted on Firebase Hosting) — used when an invite link is shared through a channel that cannot open a custom URI scheme directly (e.g. certain messaging apps' link previews).

### 4.5.6 Safe Zone Module

**Files:** `ui.home.SafeZoneFragment`, `viewmodel.SafeZoneViewModel`, `repository.OverpassRepository`.

This feature is intentionally **not** backed by the Supabase database — it queries the public **Overpass API** (OpenStreetMap) directly for points of interest (hospitals, police stations, clinics, fire stations, pharmacies, 24-hour convenience stores, and shelters) within a configurable radius of the user's current position, so the safe-zone data stays current without requiring a maintained POI dataset of our own. `SafeZoneViewModel` exposes results via `LiveData` to `SafeZoneFragment`, rendered through `SafeZoneAdapter`.

### 4.5.7 Saved Places and Automated Check-in Module

**Files:** `repository.CheckInRepository`, `ui.home.SavedPlacesFragment`, `AddPlaceDialogFragment`.

Users can save named, geofenced locations (e.g. home, school, workplace). `LiveLocationService.checkNearbyPlaces()` runs on every location cycle and evaluates proximity to each saved place with a 100-metre hysteresis band, so a user oscillating near the boundary does not generate repeated enter/exit events. Detected enter/exit transitions are broadcast to the user's group in real time via the same Realtime channel infrastructure used for SOS alerts, giving circle members passive visibility of routine movement (e.g. "arrived at School") without a manual check-in action.

### 4.5.8 Notification Module (FCM + WhatsApp)

**Files:** `service.MyFirebaseMessagingService`, `network.NotificationService`, `ui.home.NotificationSettingsActivity`, `NotificationsBottomSheetFragment`.

Two independent push channels are integrated to reduce the risk of a single point of failure during an emergency:

- **Firebase Cloud Messaging** — `MyFirebaseMessagingService` handles incoming `SOS_ALERT` data messages and constructs a high-priority notification on a dedicated alarm channel, with a full-screen intent and a repeating 60-second vibration pattern so the alert is noticed even on a locked or silenced device.
- **WhatsApp (GREEN API)** — `NotificationService` sends a formatted SOS message (sender name, Google Maps link, timestamp) to the emergency contact and all group members, with phone numbers normalised to the Malaysian `60` country-code prefix. Messages are sent sequentially with a 1-second delay between recipients to stay within the gateway's rate limit, and the whole operation runs fire-and-forget on a background `CoroutineScope` so it can never delay the primary SOS dispatch.

Recipient-level opt-outs are respected per user through `PrivacyManager` (SharedPreferences-backed toggles for location sharing, circle visibility, SOS alerts, WhatsApp alerts, push notifications, sound/vibration, and auto-SOS) — configurable from `PrivacySettingsActivity` and `NotificationSettingsActivity`.

### 4.5.9 Biometric / Smartwatch Integration Module

**Files:** `service.HealthConnectManager`, `HealthConnectWorker`, `SmartWatchDataManager`, `receiver.SmartWatchReceiver`, `repository.BiometricRepository`.

Heart-rate and step data feed the Smart Alert Engine through two ingestion paths:

1. **Health Connect** — `HealthConnectWorker`, a `CoroutineWorker` scheduled through WorkManager to run every 15 minutes, reads the latest heart-rate sample and a 5-minute step count from Android Health Connect (populated by a paired smartwatch app such as Mi Fitness), derives a coarse motion status, and forwards it to `SmartWatchDataManager`.
2. **Direct broadcast ingestion** — `SmartWatchReceiver` listens for a custom, exported broadcast action (`com.example.mysoshaven.BIOMETRIC_UPDATE`) carrying heart rate, acceleration, motion, and fall-flag extras. Because the receiver is exported, this path can also be driven directly via `adb shell am broadcast` for controlled testing and demonstration, independent of Health Connect's 15-minute polling cadence.

`BiometricRepository` persists ingested samples to the `biometric_data` table, and `HomepageFragment` visualises recent heart-rate history using MPAndroidChart.

### 4.5.10 Research Evaluation Instrumentation

**File:** `utils.MetricsLogger`.

To support the quantitative evaluation required for the project's testing/results chapter, every stage of the detection-and-alert pipeline is timestamped and written to a dedicated `system_metrics` table:

```kotlin
object MetricsLogger {
    const val EVENT_DETECTION_TRIGGER = "DETECTION_TRIGGER"  // T1: anomaly first detected
    const val EVENT_SOS_CONFIRMED     = "SOS_CONFIRMED"       // countdown completed → True Positive
    const val EVENT_SOS_CANCELLED     = "SOS_CANCELLED"       // user cancelled       → False Positive
    const val EVENT_ALERT_DISPATCHED  = "ALERT_DISPATCHED"    // T2: triggerSos() sent
    const val EVENT_ALERT_RECEIVED    = "ALERT_RECEIVED"      // T4: received on another device
    const val EVENT_GPS_SAMPLE        = "GPS_SAMPLE"          // periodic accuracy reading
    // write() is fire-and-forget on a dedicated IO CoroutineScope
}
```

This yields, without any manual timing during testing, the raw data needed to compute: detection-to-dispatch latency (T2−T1), end-to-end alert-delivery latency (T4−T1), true/false-positive rates per scenario type (`FALL`, `VEHICLE_CRASH`, `HIGH_HR_PANIC`, `HIGH_HR`, `LOW_HR`, `INACTIVITY`), and GPS accuracy distribution — the core metrics referenced in Chapter 5 (Testing and Results).

## 4.6 User Interface Implementation

The UI is implemented with the traditional Android View system (XML layouts + `ViewBinding`/`findViewById`, RecyclerView adapters), organised into 39 layout files across the following groups: authentication and multi-step registration (10 layouts), the bottom-navigation home shell and its seven tab fragments (`Homepage`, `LiveLocation`, `Circles`, `SafeZone`, `SavedPlaces`, `Profile`, `Chat`), group/circle dialogs and bottom sheets (4), settings screens (2), the full-screen SOS countdown (1), miscellaneous dialogs and bottom sheets (3), and reusable RecyclerView item layouts (7, e.g. `item_circle_member`, `item_person_location`, `item_safe_zone`).

`HomeActivity` hosts the seven feature fragments behind a bottom navigation bar, with the SOS trigger surfaced prominently on `HomepageFragment` alongside the live heart-rate chart described in §4.5.9.

## 4.7 Deep Linking and Web Integration

Two lightweight static web pages complement the Android app:

- **`web/join.html`** (Firebase Hosting) — reads a `?token=` query parameter from a shared circle-invite URL, constructs the `mysoshaven://join?token=...` deep link, and auto-redirects the browser into the app (with a manual "Open in App" fallback button) — necessary because some messaging apps strip or preview custom URI schemes before the user can tap them directly.
- **`supabase/web/verify.html`** (Vercel) — the landing page the email-verification Edge Function redirects to after processing a token, displaying a success or error state.

## 4.8 Known Implementation Limitations

For completeness (and as material for the report's limitations/future-work discussion), the following simplifications were made in the current build and are flagged here rather than presented as production-grade practice:

- **Password storage**: `AuthRepository.login()` compares `password_hash` as a plaintext value rather than a hashed-and-salted digest (source comment: *"Unhashed match based on previous schema constraint assumption"*). A production deployment would hash credentials (e.g. bcrypt/argon2) before storage and comparison.
- **Credential placement**: the Supabase anon key, Gmail SMTP app password, and GREEN API WhatsApp token are embedded directly in source (`SupabaseClient.kt`, `EmailService.kt`, `NotificationService.kt`) rather than injected via `BuildConfig`/secure configuration. The Supabase key is a public anon key by design, but no Row-Level-Security policy files were found in the repository, so access control currently relies on application logic rather than database-enforced policy.
- **Chat module**: `ChatFragment`/`ChatAdapter` is UI-only — messages are hardcoded (`loadDummyMessages()`) and `sendMessage()` appends locally with a placeholder Toast; it is not wired to a backend table.
- **Detection thresholds tuned for demonstration**: as noted in §4.5.3, the fall/crash acceleration thresholds are set well below the values derived from the SisFall/MobiAct datasets so that the auto-SOS pipeline can be reliably demonstrated; a production tuning pass against the literature-derived thresholds would be required before real-world deployment.

## 4.9 Summary

This chapter presented the implementation of MySOS Haven across its authentication, emergency-alert, live-location, AI-assisted detection, group-management, safe-zone, check-in, notification, and biometric-integration modules, grounded in the actual MVVM/Repository architecture, Supabase schema, and code used in the project. The design consistently favours **redundant, fire-and-forget delivery paths** for safety-critical operations (SOS dispatch is broadcast over Realtime, persisted to the database, and relayed over WhatsApp and FCM in parallel rather than sequentially) and embeds **research instrumentation** (`MetricsLogger`) directly into the production code path so that detection latency, delivery latency, and false-positive/true-positive rates can be measured empirically, forming the basis for the evaluation presented in Chapter 5.
