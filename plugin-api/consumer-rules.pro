# Plugins are found by ServiceLoader and call the interface by name.
-keep class io.github.excusemi.pulsesquared.plugin.api.** { *; }
-keep class * implements io.github.excusemi.pulsesquared.plugin.api.WatchPlugin { <init>(); *; }
