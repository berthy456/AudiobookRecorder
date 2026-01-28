# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# Oboe
-keep class com.google.oboe.** { *; }
-dontwarn com.google.oboe.**

# Room
-keep class * extends androidx.room.RoomDatabase
-keep class * extends androidx.room.Entity

# Hilt
-keep class * extends dagger.hilt.android.internal.** { *; }
-keep class * extends dagger.hilt.** { *; }

# Timber
-keep class timber.log.** { *; }
-dontwarn timber.log.**

# Coroutines
-keep class kotlinx.coroutines.** { *; }
-dontwarn kotlinx.coroutines.**

# Vosk (future)
-keep class org.vosk.** { *; }
-dontwarn org.vosk.**

# Keep models
-keep class com.lali.audiobookrecorder.domain.model.** { *; }
-keep class com.lali.audiobookrecorder.data.local.entity.** { *; }