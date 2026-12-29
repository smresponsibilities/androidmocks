# JNI names used by pinned Filament 1.81.1. Keep the upstream annotation
# contract, not every application/dependency class.
# Source: https://github.com/google/filament/blob/v1.81.1/android/proguard-rules.pro
# Original upstream project is Apache-2.0.
-keep class com.google.android.filament.proguard.UsedBy*
-keep @com.google.android.filament.proguard.UsedBy* class * {
    <init>();
}
-keepclassmembers class * {
    @com.google.android.filament.proguard.UsedBy* *;
}
