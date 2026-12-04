# Peaje IoT

App Android para controlar y monitorear un peaje con Arduino UNO a través de Bluetooth (módulo HC-05).
Evaluación Sumativa 3 — Aplicaciones Móviles para IoT (TI3V42), INACAP.

Autores: Samuel Chodiman y Pedro Barrientos

## Qué hace

- Login con usuarios guardados en SQLite (contraseñas con hash PBKDF2 + sal) y dos roles: administrador y portero.
- Conexión por Bluetooth (SPP) con el HC-05 y autenticación por reto-respuesta: la clave del peaje no viaja por el aire.
- Control de la barrera: abrir, cerrar, dejar fija, bloquear el peaje y enviar mensajes a la pantalla LCD.
- Eventos en vivo (tarjeta aceptada o rechazada, llamada a portería, barrera abierta o cerrada) y lectura del sensor ultrasónico.
- Historial guardado en el teléfono. Al reconectar, recupera los eventos que el Arduino guardó mientras no había conexión.
- Reconexión automática y cola de comandos cuando no hay conexión. ABRIR caduca a los 60 s.

## Estructura

- `app/` proyecto Android (Kotlin + Jetpack Compose).
- `arduino/PeajeBT/` firmware del Arduino. Antes de cargarlo, copiar `secreto.h.ejemplo` como `secreto.h` y poner la clave del peaje (la misma que se ingresa en la app).

## Compilar

- App: abrir la carpeta en Android Studio y ejecutar, o `./gradlew assembleRelease` (R8 activado para reducir el tamaño del APK).
- Arduino: Arduino IDE con las librerías MFRC522 y LiquidCrystal I2C, placa Arduino UNO.
