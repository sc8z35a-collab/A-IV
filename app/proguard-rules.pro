-keep class com.ontu.** { *; }
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep class org.lsposed.hiddenapibypass.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
-dontwarn android.bluetooth.**
-dontwarn android.media.**
-dontwarn android.app.**
