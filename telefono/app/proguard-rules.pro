# LiteRT-LM: JNI + Gson + reflexión de Kotlin. Se conserva entero.
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-keep class com.google.gson.** { *; }
-keepattributes Signature, *Annotation*, InnerClasses, EnclosingMethod
-keep class kotlin.Metadata { *; }
-dontwarn com.google.ai.edge.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
