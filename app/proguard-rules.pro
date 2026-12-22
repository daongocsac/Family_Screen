# Keep Moshi DTOs and generated adapters if minifyEnabled is turned on later
-keepclassmembers class * {
    @com.squareup.moshi.* <methods>;
}
-keep @com.squareup.moshi.JsonClass class * { *; }
-keep class com.example.data.model.** { *; }

# Keep OkHttp optional platform warnings quiet
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Preserve Room entities
-keep class com.example.data.local.** { *; }
