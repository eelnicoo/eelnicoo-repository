# Teléfono

App de llamadas para Android (pensada para un Pixel 10 con GrapheneOS), con una IA local que no envía nada fuera del móvil.

## Qué hace

- **Sustituye a la app de teléfono**: teclado, recientes, contactos y pantalla de llamada propia (entrante, en curso, en espera, teclado DTMF, altavoz, Bluetooth, silencio). Todo en negro AMOLED.
- **Timbre propio**: la app declara `IN_CALL_SERVICE_RINGING`, así que el tono y la vibración los pone ella y no el sistema.
  - **Dos vibraciones distintas**, una por modo, que se eligen por separado:
    - **Modo sonido → «Sincronizada con el tono»**: la app analiza el tono que tengas puesto (lo decodifica en el móvil y busca dónde empieza cada nota, `ring/ToneRhythm.kt`) y da un pulso por nota, más fuerte en los acentos. Cada pulso se lanza mirando la posición real de reproducción del audio (`MediaPlayer.getTimestamp`, que incluye el retraso de salida del altavoz), así que no se adelanta ni se descuadra con las vueltas. Funciona con cualquier tono: la marimba, uno del sistema o tu propio archivo.
    - **Modo vibración → «iPhone»**: aguda · 5 golpes rápidos y fuertes · aguda · 4 golpes · aguda · 4 golpes · aguda final que va a menos, con los golpes cada ~110 ms como en el vídeo. En Android 16, si el móvil lo admite («Agudos y graves» en Ajustes), usa `BasicEnvelopeBuilder` para que las agudas se noten agudas (sharpness 0,85) y los golpes graves (0,2). Si no, va la misma secuencia solo con fuerza. También está la primera versión, medida pulso a pulso sobre el audio del vídeo («iPhone (medida del vídeo)»).
    - Hay más patrones (clásica, latido, rápida, S.O.S., staccato), con intensidad ajustable, «Probar» y «Probar con tono».
  - Tono **«Marimba Teléfono»**: melodía original generada con `tools/marimba.py`. También se puede elegir un tono del sistema o cualquier archivo de audio propio.
  - Respeta el modo silencio y vibración, y No molestar. Se silencia al poner el móvil boca abajo.
- **Filtro de llamadas** (sin IA, tiene que ser instantáneo): silenciar desconocidos, dejar sonar las llamadas repetidas (el mismo número dos veces en 3 minutos) y rechazar números ocultos. El bloqueo usa la lista del sistema.
- **Al rechazar**: responder con un SMS rápido o pedir un «recuérdamelo» dentro de 15 min, 1 h o 3 h.
- **IA local (LiteRT-LM)**:
  - Asistente de chat sobre tus llamadas, que propone botones para llamar o mandar un SMS.
    - **Las preguntas de datos se contestan sin IA** (`ai/CallStats.kt`), calculando sobre todo el registro: con quién hablas o llamas más (hoy, ayer, semana, mes, año o siempre), quién te ha llamado, a quién tienes que devolver la llamada, cuánto has hablado con alguien y cuándo fue la última vez. También «llama a Pablo» y los saludos. Así es instantáneo y siempre acierta (un modelo pequeño no sabe contar cientos de llamadas).
    - El resto va a la IA, con las estadísticas ya calculadas y la pregunta en el mismo mensaje que los datos.
  - Notas después de llamar: al colgar sale una notificación para escribir una nota desde ella misma, y la IA la resume y saca la tarea pendiente.
  - Tarjeta «Pendiente de devolver» en Recientes, con un resumen que la IA prepara mientras el móvil carga.

## Grabación de llamadas

- **Con Shizuku (las dos voces):** si Shizuku está en marcha y le das permiso a la app, la grabación se hace dentro de un proceso de Shizuku con identidad de ADB (`shell`), que sí tiene `CAPTURE_AUDIO_OUTPUT`. Ese proceso graba la fuente `VOICE_CALL` (`rec/ShizukuRecorder.kt`, por AIDL) y escribe en el archivo que le pasa la app. Se arranca al entrar una llamada, para que esté listo al descolgar, y se cierra al colgar. Ajustes indica si en ese móvil Shizuku puede grabar llamadas (`Shizuku.checkRemotePermission`).
- **Sin Shizuku (reserva):** Android no deja a una app normal grabar el audio de la llamada en sí (`VOICE_CALL` / `VOICE_DOWNLINK` necesitan `CAPTURE_AUDIO_OUTPUT`, que solo tienen las apps del sistema). Lo que sí permite es grabar el **micrófono** durante la llamada si la app tiene un **servicio de accesibilidad** activo (`rec/CallRecorder.kt`, `RecorderAccessibilityService`, que no lee nada). Tu voz se graba siempre. La de la otra persona, solo con el altavoz puesto: hay una opción «Altavoz al grabar».
- **Cuándo:** a mano con el botón «Grabar» de la pantalla de llamada, o automáticamente (nunca / desconocidos / todas). Hay una lista de contactos que nunca se graban solos.
- **Dónde:** `Android/media/com.eelnicoo.telefono/Grabaciones`, en AAC/M4A de 16 kHz (Android no trae codificador MP3), con `.nomedia`. En Archivos sale como «Grabaciones de llamadas».
- **IA:** Gemma 4 E2B entiende audio. `rec/RecordingAnalyzer.kt` pasa la grabación a WAV de 16 kHz en trozos de 30 s, la transcribe, saca resumen, temas, acuerdos y tono, y contesta preguntas sobre ella. Se puede hacer a mano o solo con el móvil cargando. Analiza como mucho 20 minutos por grabación.

## Cuándo se carga la IA

| Se carga | Se descarga |
|---|---|
| Al ir a escribir al asistente | Tras 1-10 min sin usarse (ajustable) |
| Para resumir notas (si hay más del 50 % de batería o el móvil está cargando) | Al salir de la app (30 s) |
| Cada 6 h, **solo con el móvil cargando**, para el resumen | Si Android pide memoria |
| | **En cuanto entra o sale una llamada**: durante una llamada la IA no ocupa nada |

Además no se usa con el móvil muy caliente, con el ahorro de batería activado (en segundo plano) ni con la batería por debajo del 5 %.

## Privacidad

La app solo usa Internet en `ai/ModelDownload.kt`, para descargar el modelo de huggingface.co. Cuando el modelo está listo, una notificación avisa de que ya se le puede quitar el permiso «Red» en GrapheneOS, y la app sigue funcionando entera. Las llamadas, los contactos, las notas y las conversaciones con la IA nunca salen del móvil. El modelo, las notas y los ajustes no entran en las copias de seguridad (`allowBackup=false` + `dataExtractionRules`).

## Modelo

Se elige en Ajustes › IA local y la app lo descarga sola, en segundo plano y retomando si se corta. Se pueden tener varios y elegir cuál se usa. Se guardan en `Android/media/com.eelnicoo.telefono/modelos`. La app los publica en Archivos como una ubicación propia, «Modelos de IA» (`ai/ModelsProvider.kt`, un DocumentsProvider). Desde ahí se pueden ver y borrar, y en Ajustes hay un botón que la abre. Los modelos son de [litert-community](https://huggingface.co/litert-community) y no hace falta cuenta:

| Modelo | Tamaño | |
|---|---|---|
| Qwen 3 1,7B (`Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm`) | 977 MB | Recomendado |
| Qwen 3 0,6B (`Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm`) | 343 MB | El más ligero |
| Gemma 4 E2B (`gemma-4-E2B-it.litertlm`) | 2,6 GB | La mejor calidad |

También se puede importar un `.litertlm` que ya tengas.

## Compilar

```bash
cd telefono
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk
```

AGP 8.13.2, Gradle 8.14.3, Kotlin 2.4.21, Compose BOM 2025.12.01, LiteRT-LM 0.20.0, minSdk 34, solo arm64.

La firma usa `app/telefono.keystore`, que está en el repo a propósito. Así cualquier compilación se instala encima de la anterior sin desinstalar. Es una clave solo para esta app personal: si el repo fuera público, quien la tuviera podría firmar una «actualización» de la app.
