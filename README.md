# Peaje IoT

App Android para controlar y monitorear un peaje con Arduino UNO a través de Bluetooth (módulo HC-05).
Evaluaciones Sumativas 3 y 4 — Aplicaciones Móviles para IoT (TI3V42), INACAP.

Autores: Samuel Chodiman y Pedro Barrientos

## Qué hace

- Login con usuarios guardados en SQLite (contraseñas con hash PBKDF2 + sal) y dos roles: administrador y portero.
- Bloqueo definitivo de la cuenta tras 3 contraseñas incorrectas. Lo quita el administrador desde Ajustes (desbloquear o restablecer contraseña); el administrador puede recuperar su cuenta con un código de recuperación que se muestra una sola vez.
- Conexión por Bluetooth (SPP) con el HC-05 y autenticación por reto-respuesta con HMAC-SHA256: la clave del peaje no viaja por el aire.
- En el Arduino, 3 autenticaciones fallidas bloquean el control por app de forma persistente (EEPROM). Solo se desbloquea con `DESBLOQUEAR_APP` desde el Monitor Serie (cable USB). Las tarjetas y el botón siguen funcionando.
- Control de la barrera: abrir, cerrar, dejar fija, bloquear el peaje y enviar mensajes a la pantalla LCD.
- Eventos en vivo (tarjeta aceptada o rechazada, llamada a portería, barrera abierta o cerrada) y lectura del sensor ultrasónico.
- Historial guardado en el teléfono. Al reconectar, recupera los eventos que el Arduino guardó mientras no había conexión.
- Reconexión automática y cola de comandos cuando no hay conexión. ABRIR caduca a los 60 s.

## Estructura

- `app/` proyecto Android (Kotlin + Jetpack Compose).
- `arduino/PeajeBT/` firmware del Arduino. Antes de cargarlo, copiar `secreto.h.ejemplo` como `secreto.h` y poner la clave del peaje (la misma que se ingresa en la app).

## Compilar

- App: abrir la carpeta en Android Studio y ejecutar, o `./gradlew assembleRelease` (R8 activado para reducir el tamaño del APK).
- Tests: `./gradlew testDebugUnitTest` (protocolo, HMAC-SHA256 con los vectores del RFC 4231, PBKDF2 y reglas de bloqueo).
- Arduino: Arduino IDE con las librerías MFRC522, LiquidCrystal I2C y Crypto (Rhys Weatherley), placa Arduino UNO.

## Limitaciones conocidas

- El Arduino UNO no tiene generador de números aleatorios criptográfico: el reto usa `random()` sembrado con `micros()`.
- Alguien cerca con un teléfono podría provocar el bloqueo del control por app con 3 intentos fallidos (denegación de servicio). El peaje sigue funcionando con tarjetas y botón; se recomienda cambiar el nombre y el PIN del HC-05.
