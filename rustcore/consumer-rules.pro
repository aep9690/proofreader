# R8 must not rename or remove JNA or the uniffi bindings: they are found by name at runtime.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class io.github.aep9690.proofreader.core.** { *; }
-dontwarn java.awt.**
