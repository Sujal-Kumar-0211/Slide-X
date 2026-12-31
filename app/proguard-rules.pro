# Keep Slide-X core models & reflection-free classes clean
-keepattributes *Annotation*
-dontwarn org.jetbrains.kotlinx.**
-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
