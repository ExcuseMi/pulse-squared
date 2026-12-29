# Every release keeps the app's own classes whole: Gson reads stored settings by field name, Room and WorkManager create
# classes by name (queued jobs of installed apps), Hilt generates classes in the app package. Also in
# proguard-test-rules.pro; this copy keeps a release working if that file is dropped from the release block.
-keep class io.github.excusemi.pulsesquared.** { *; }

# The app log names a failure by its exception's class ("TimeoutCancellationException", not "hk2").
-keepnames class * extends java.lang.Throwable

# Preserve names for reflection-based logic in Scratchpad and Actions
-keep class * implements io.github.excusemi.pulsesquared.scratchpad.ScratchpadClient { *; }
-keep class io.github.excusemi.pulsesquared.ActionContainer$Action { *; }
-keep class * extends io.github.excusemi.pulsesquared.ActionContainer$Action { *; }

# Preserve classes and method names for Utils.AppHashCode() (stack trace analysis)
# and for event subscription IDs (canonicalName / simpleName).
-keep class * extends androidx.lifecycle.ViewModel { *; }
-keep class io.github.excusemi.pulsesquared.MainEventHandler { *; }
-keep class io.github.excusemi.pulsesquared.pairing.CompanionDevicePresenceMonitor { *; }
-keep class io.github.excusemi.pulsesquared.services.DeviceManager { *; }
-keep class io.github.excusemi.pulsesquared.ActionContainer { *; }
-keep class io.github.excusemi.pulsesquared.ActionContainer$* { *; }
-keep class io.github.excusemi.pulsesquared.ui.actions.ActionRunner { *; }
-keep class io.github.excusemi.pulsesquared.ui.others.PreConnectionViewModel { *; }
-keep class io.github.excusemi.pulsesquared.ui.common.WatchFeatureManager { *; }
-keep class io.github.excusemi.pulsesquared.ui.actions.PhoneFinder { *; }
-keep class io.github.excusemi.pulsesquared.data.repository.GShockRepository { *; }
-keep class io.github.excusemi.pulsesquared.utils.Utils { *; }
-keep class io.github.excusemi.pulsesquared.utils.Utils$* { *; }

-keep class io.github.excusemi.pulsesquared.ui.others.ActionNameHandler { *; }

# Keep all Enums as they are often used in 'when' expressions and for serialization
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

-keepclassmembernames class * {
    *** onCreate(...);
    *** onResume(...);
    *** onPause(...);
    *** onCleared(...);
    *** setupEventSubscription(...);
    *** listenForUpdateRequest(...);
    *** createSubscription(...);
    *** initializeEventListener(...);
    *** subscribeToEvents(...);
    *** setupActionSubscriptions(...);
    *** setupDisconnectListener(...);
    *** PopupMessageReceiver(...);
}

# Preserve the GShockAPI library itself to avoid internal reflection issues
-keep class org.avmedia.gshockapi.** { *; }

# Gson rules to preserve model field names used in JSON serialization
-keepattributes Signature
-keepattributes *Annotation*
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken
-keep class com.google.gson.annotations.SerializedName { *; }

# Keep data models that are serialized/deserialized
-keep class org.avmedia.gshockapi.model.** { *; }
-keep class io.github.excusemi.pulsesquared.ui.actions.Action** { *; }
-keep class io.github.excusemi.pulsesquared.voice.VoiceCommand** { *; }

# Timber rules (Optional: keep logs but allow obfuscation if needed, or strip)
# -assumenosideeffects class timber.log.Timber {
#     public static *** d(...);
#     public static *** v(...);
#     public static *** i(...);
# }

# Standard Hilt/Dagger rules (usually provided by library, but for safety):
-keepattributes *Annotation*, InnerClasses, EnclosingMethod, Signature

# Email (providers/builtin/email) keeps its accounts and per-folder UIDs with Gson: the field names stay the same across versions.
-keepclassmembers class io.github.excusemi.pulsesquared.providers.builtin.email.EmailAccount, io.github.excusemi.pulsesquared.providers.builtin.email.EmailRule, io.github.excusemi.pulsesquared.providers.builtin.email.EmailState, io.github.excusemi.pulsesquared.providers.builtin.email.FolderState { <fields>; }
