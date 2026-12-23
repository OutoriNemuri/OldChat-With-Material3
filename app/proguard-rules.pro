# OldChat Material Next — R8 规则
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, RuntimeVisibleAnnotations

# kotlinx.serialization
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class ** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.oldchat.material.core.model.**$$serializer { *; }
-keepclassmembers class com.oldchat.material.core.model.** { *** Companion; }
-keepclasseswithmembers class com.oldchat.material.core.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# 保留行号便于崩溃定位（不保留 SourceFile 以外的敏感信息）
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Tink / security-crypto 编译期注解（运行时不需要）
-dontwarn com.google.errorprone.annotations.**
