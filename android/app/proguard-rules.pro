# Keep kotlinx.serialization serializers & model classes
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.nb3.studio.model.**$$serializer { *; }
-keepclassmembers class com.nb3.studio.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.nb3.studio.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers enum com.nb3.studio.model.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# AndroidViewModel reflection constructor & WorkManager workers
-keepclassmembers class * extends androidx.lifecycle.AndroidViewModel {
    public <init>(android.app.Application);
}
-keep class com.nb3.studio.worker.** { *; }

# OkHttp 5 reflection safety
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn okhttp3.internal.platform.**
