# Used by every release build (app/build.gradle, release block) and the test APK: shrink the libraries, keep the app's
# own classes whole. The release depends on the first keep: proguard-rules.pro has it too, so dropping this file from a
# release block does not break stored settings and queued jobs.
# Gson reads fields by name (stored settings, Home Assistant jobs), Room and WorkManager create classes by name, and
# Hilt generates classes in the app package: none of those may be renamed or removed.
-keep class io.github.excusemi.pulsesquared.** { *; }
-keep class org.avmedia.gshockapi.** { *; }
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*, RuntimeVisibleAnnotations
-keep class * extends androidx.work.ListenableWorker { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class timber.log.Timber { *; }
-dontwarn org.slf4j.**
-dontwarn javax.annotation.**
