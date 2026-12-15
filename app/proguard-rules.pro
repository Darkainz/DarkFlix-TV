# R8 rules for the release build. Room, kotlinx.serialization, Coil, OkHttp and Media3 ship their own
# consumer rules; only what they cannot know about goes here.

# Keep line numbers in crash reports.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Jsoup optionally references re2j, which is not bundled.
-dontwarn com.google.re2j.**

# OkHttp optional TLS providers.
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
