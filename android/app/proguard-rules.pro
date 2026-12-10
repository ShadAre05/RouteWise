# kotlinx.serialization keeps generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keep,includedescriptorclasses class com.routewise.app.**$$serializer { *; }
-keepclassmembers class com.routewise.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.routewise.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# security-crypto (EncryptedSharedPreferences) uses Tink, which reads protobuf fields by reflection. Without this rule
# R8 renames the fields and reading the stored tokens fails at runtime, but only in a minified build with a real server.
-keepclassmembers class * extends com.google.crypto.tink.shaded.protobuf.GeneratedMessageLite {
    <fields>;
}

# Annotation-only classes that Tink and OkHttp mention but that are not in the APK
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**

# osmdroid (map) mentions optional classes that are not in the APK
-dontwarn org.osmdroid.**
