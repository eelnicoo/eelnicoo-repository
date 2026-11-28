# Teléfono

App de llamadas para Android (pensada para un Pixel 10 con GrapheneOS), con una IA local y sin acceso a Internet.

## Qué hace

- **Sustituye a la app de teléfono**: teclado, recientes, contactos y pantalla de llamada propia (entrante, en curso, en espera, teclado DTMF, altavoz, Bluetooth, silencio). Todo en negro AMOLED.
- **Timbre propio**: la app declara `IN_CALL_SERVICE_RINGING`, así que el tono y la vibración los pone ella y no el sistema.
  - Vibración **«Clásica (estilo iPhone)»**: zumbidos largos al 100 % del motor. Hay más patrones (sincronizada con el tono, latido, rápida, S.O.S., staccato), con intensidad ajustable y botón «Probar».
  - Tono **«Marimba Teléfono»**: melodía original generada con `tools/marimba.py`. También se puede elegir un tono del sistema o cualquier archivo de audio propio.
  - Respeta el modo silencio y vibración, y No molestar. Se silencia al poner el móvil boca abajo.
- **Filtro de llamadas** (sin IA, tiene que ser instantáneo): silenciar desconocidos, dejar sonar las llamadas repetidas (el mismo número dos veces en 3 minutos) y rechazar números ocultos. El bloqueo usa la lista del sistema.
- **Al rechazar**: responder con un SMS rápido o pedir un «recuérdamelo» dentro de 15 min, 1 h o 3 h.
- **IA local (LiteRT-LM)**:
  - Asistente de chat sobre tus llamadas («¿quién me ha llamado hoy?», «¿a quién tengo que devolver la llamada?»), que propone botones para llamar o mandar un SMS. Las órdenes del tipo «llama a Pablo» se resuelven sin cargar la IA.
  - Notas después de llamar: al colgar sale una notificación para escribir una nota desde ella misma, y la IA la resume y saca la tarea pendiente.
  - Tarjeta «Pendiente de devolver» en Recientes, con un resumen que la IA prepara mientras el móvil carga.

## Cuándo se carga la IA

| Se carga | Se descarga |
|---|---|
| Al ir a escribir al asistente | Tras 1-10 min sin usarse (ajustable) |
| Para resumir notas (si hay más del 50 % de batería o el móvil está cargando) | Al salir de la app (30 s) |
| Cada 6 h, **solo con el móvil cargando**, para el resumen | Si Android pide memoria |
| | **En cuanto entra o sale una llamada**: durante una llamada la IA no ocupa nada |

Además no se usa con el móvil muy caliente, con el ahorro de batería activado (en segundo plano) ni con la batería por debajo del 5 %.

## Privacidad

El manifiesto **quita el permiso `INTERNET`**, incluso si alguna librería lo pide. La app no puede enviar nada fuera del móvil. El modelo, las notas y los ajustes no entran en las copias de seguridad (`allowBackup=false` + `dataExtractionRules`).

## Modelo

Desde el navegador del móvil, descarga un modelo `.litertlm` pequeño de [litert-community en Hugging Face](https://huggingface.co/litert-community) (por ejemplo Gemma 3 1B IT, o Qwen 3 0,6B / 1,7B). Luego impórtalo en Ajustes › IA local › Importar modelo.

## Compilar

```bash
cd telefono
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk
```

AGP 8.13.2, Gradle 8.14.3, Kotlin 2.4.21, Compose BOM 2025.12.01, LiteRT-LM 0.20.0, minSdk 34, solo arm64.

La firma usa `app/telefono.keystore`, que está en el repo a propósito. Así cualquier compilación se instala encima de la anterior sin desinstalar. Es una clave solo para esta app personal: si el repo fuera público, quien la tuviera podría firmar una «actualización» de la app.
