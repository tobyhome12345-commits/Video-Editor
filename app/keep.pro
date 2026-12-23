# Real names in crash reports. The app is open source, so there's nothing to hide.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# The device tests run against this exact build, and look inside the app.
-keep class com.skygrade.app.** { *; }
