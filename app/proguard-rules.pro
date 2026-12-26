# ═════════════════════════════════════════════════════════════════════════════
# BetterTrack App — R8 keep rules (Step 19)
#
# Deliberately MINIMAL. Every major library here ships its own consumer R8 rules
# inside its AAR/JAR (META-INF/proguard or *.pro), so we do NOT re-declare them:
#   • kotlinx.serialization 1.9  → generic @Serializable serializer rules
#   • Retrofit 2.11 / OkHttp 4.12 → interface + platform rules
#   • Room 2.8, WorkManager 2.11 → generated-code + worker rules
#   • Firebase Messaging 34 / Compose / Navigation → their own rules
# We add ONLY what OUR code needs on top of those, plus a couple of well-known
# safety nets. Verified on-device against prod (login, tx incl. uncovered sell,
# cash, chat/WS, alerts, notifications, settings) with logcat clean of
# ClassNotFoundException / MissingFieldException / SerializationException.
# ═════════════════════════════════════════════════════════════════════════════

# ── kotlinx.serialization (belt-and-suspenders over the bundled rules) ────────
# A decode crash in a release build is the single highest-risk R8 failure for
# this app, so we explicitly protect OUR OWN serialized model set. It is small
# (API DTOs, sync-queue payloads AND the type-safe navigation routes — Navigation
# Compose serializes those; stripping them silently breaks navigation), and it
# is decoded from the network, so keeping it whole is the safe, cheap call.
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,AnnotationDefault,InnerClasses

# Keep every @Serializable type's fields + its generated companion/serializer.
-keepclassmembers @kotlinx.serialization.Serializable class at.bettertrack.app.** {
    <fields>;
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
# Keep the synthetic $$serializer classes (and the descriptor classes they name).
-keep,includedescriptorclasses class at.bettertrack.app.**$$serializer { *; }
# Serializable objects expose a static INSTANCE the serializer reads.
-keepclassmembers @kotlinx.serialization.Serializable class at.bettertrack.app.** {
    public static ** INSTANCE;
}

# ── WorkManager ──────────────────────────────────────────────────────────────
# Workers are instantiated reflectively by the default WorkerFactory, from the
# class NAME persisted in WorkManager's own database. R8 renaming a worker is
# therefore not caught by the build — it breaks at runtime, and specifically for
# work that was enqueued by a PREVIOUS version of the app (the persisted name no
# longer resolves after the obfuscation map changes). So every worker class needs
# an explicit keep, and adding a worker without one is a silent release-only bug.
-keep class at.bettertrack.app.sync.SyncWorker { <init>(...); }
# V5 W4 — the coalescing Drive vault push. Same reasoning; and this one carries
# the user's only unsynced copy of a Drive-mode edit, so a worker that cannot be
# instantiated means data that never leaves the device.
-keep class at.bettertrack.app.vault.VaultSyncWorker { <init>(...); }
# The per-portfolio vault push and the widget refresh are workers too, and were
# missing here. Same rule; the first release APK replaces debug installs whose
# WorkManager rows name these classes un-obfuscated, so the names must survive.
-keep class at.bettertrack.app.vault.pv.sync.PvVaultSyncWorker { <init>(...); }
-keep class at.bettertrack.app.widget.BtWidgetRefreshWorker { <init>(...); }
# Notification tracking (github flavor): the outbox upload and the 15-min watchdog.
-keep class at.bettertrack.app.tracking.TrackingUploadWorker { <init>(...); }
-keep class at.bettertrack.app.tracking.TrackingWatchdogWorker { <init>(...); }

# ── Glance widget action callbacks ───────────────────────────────────────────
# actionRunCallback<T>() stores the callback's class NAME in the PendingIntent the
# launcher holds, and Glance re-instantiates it reflectively when the button is
# tapped. A renamed callback is a dead widget button until the widget re-renders.
-keep class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }

# ── Optional transitive deps we never ship (OkHttp/BouncyCastle probes) ───────
# These are compile-time optional in OkHttp; without them R8 emits missing-class
# warnings that would fail the build though the code paths are never reached.
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
