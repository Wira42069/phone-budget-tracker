# SQLCipher: JNI looks up these classes by name.
-keep class net.zetetic.** { *; }
-keepclassmembers class net.zetetic.** { *; }

# Room entities are read reflectively by generated code only, but keep names stable for backups.
-keep class com.phonebudget.tracker.data.** { *; }

# ML Kit / play-services-tasks ship their own consumer rules.

# Strip verbose/debug/info logging from release builds so nothing sensitive reaches logcat.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

-dontwarn org.slf4j.**
-dontwarn javax.annotation.**
