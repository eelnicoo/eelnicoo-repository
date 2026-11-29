# LiteRT-LM: JNI + Gson + reflexión de Kotlin. Se conserva entero.
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-keep class com.google.gson.** { *; }
-keepattributes Signature, *Annotation*, InnerClasses, EnclosingMethod
-keep class kotlin.Metadata { *; }
-dontwarn com.google.ai.edge.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**

# Shizuku carga el servicio de grabación por su nombre en otro proceso.
-keep class com.eelnicoo.telefono.rec.ShizukuRecorderService { *; }
-keep class com.eelnicoo.telefono.rec.IRecorderService** { *; }
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
# Programa que Shizuku ejecuta con app_process para grabar la llamada.
-keep class com.eelnicoo.telefono.rec.ShellRecorderMain { public static void main(java.lang.String[]); }
