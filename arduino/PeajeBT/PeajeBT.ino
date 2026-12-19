// ============================================================
// PEAJE AUTOMATICO CON TARJETA NFC + APP ANDROID POR BLUETOOTH
// ============================================================
//
// EVA3 - TI3V42 Aplicaciones Moviles para IoT (INACAP)
// EVA4 - correcciones: HMAC-SHA256, bloqueo definitivo en EEPROM y estabilidad
// Samuel Chodiman y Pedro Barrientos
//
// Parte del firmware de EVA1 (Peaje.ino) y conserva TODO su
// funcionamiento fisico. Lo nuevo es el canal Bluetooth seguro
// para que la app "Peaje IoT" controle y monitoree el peaje.
//
// FUNCIONAMIENTO (igual que EVA1):
//   CASO 1 - Tarjeta autorizada
//     -> sonido OK, "BIENVENIDO", LED VERDE, sube la barrera
//     -> el sensor ultrasonico ve pasar el auto y la barrera baja
//   CASO 2 - Tarjeta NO autorizada
//     -> sonido de error, "ACCESO DENEGADO", LED ROJO
//     -> tecla A del teclado = "llamar a porteria" (LED AMARILLO)
//     -> porteria aprieta el BOTON AMARILLO = abre manualmente
//
// ------------------------------------------------------------
// PROTOCOLO BLUETOOTH (HC-05, 9600)
// ------------------------------------------------------------
// Cada mensaje es una linea:  CUERPO*CS\n
//   CS = XOR de todos los bytes del CUERPO, en 2 digitos hex
//   (igual que las tramas NMEA de un GPS). Ej: PING*10
//   Si el checksum no coincide se responde ERROR:CHECKSUM.
//   (El checksum solo detecta ruido; la seguridad la da el HMAC.)
//
// Autenticacion por reto-respuesta (la clave NO viaja por el aire):
//   App -> HOLA              Peaje -> RETO:<8 digitos hex al azar>
//   App -> AUTH:<h>          Peaje -> AUTH:OK / AUTH:ERROR / AUTH:BLOQUEADO
//   h = primeros 32 digitos hex (128 bits) de HMAC-SHA256(clave, reto)
//   3 errores seguidos -> BLOQUEO DEFINITIVO del control por app:
//   queda guardado en la EEPROM (sobrevive a cortes de luz) y solo se
//   quita con DESBLOQUEAR_APP por el Monitor Serie (cable USB).
//   Si en 20 s no llega ningun mensaje valido se cierra la sesion.
//
// Comandos (lista blanca, todos piden sesion menos HOLA y AUTH):
//   PING -> PONG                ESTADO -> ESTADO:<estado>,<bloq>,<fija>
//   SENSOR -> SENSOR:DIST=<cm>  HISTORIAL -> LOG:... y LOG:FIN
//   ABRIR, CERRAR, FIJA, BLOQUEAR, DESBLOQUEAR, MSG:l1|l2 -> OK:<comando>
//   CHAO -> OK:CHAO (cierra la sesion)
// Errores: ERROR:NO_AUTH, ERROR:COMANDO, ERROR:LARGO (mas de 40), ERROR:CHECKSUM
//
// Eventos que se avisan a la app (si hay sesion) y se guardan siempre
// en un buffer de los ultimos 10:
//   EVENTO:<id>,<seg>,<TIPO>[,<uid>]
//   TIPO: ACCESO_OK, DENEGADO, LLAMANDO, ABIERTA, CERRADA, MANUAL,
//         BLOQUEADO, DESBLOQUEADO, APP_BLOQUEADA, APP_DESBLOQUEADA
//
// MONITOR SERIE (USB, 9600, "Newline"): acepta los comandos SIN checksum
// y sin sesion (quien tiene el cable tiene acceso fisico). Ademas:
//   TARJETA:XX XX XX XX -> simula que se acerco esa tarjeta
//   DESBLOQUEAR_APP     -> quita el bloqueo del control por app
//                          (solo por USB, nunca por Bluetooth)
//
// ESTABILIDAD (EVA4, el peaje "se dormia"):
//   - La barrera baja sola a los 20 s aunque el sensor siga viendo algo
//     (salvo con FIJA).
//   - Cada 30 s en espera se revisa que el lector NFC responda; si no,
//     se reinicia (PCD_Init) y se avisa por el Monitor Serie.
//   - No se usa String: todo es arreglos de char (sin fragmentar la RAM).
//
// ============================================================
// CONEXIONES DEL CIRCUITO (sin cambios desde EVA1)
// ============================================================
//
// LECTOR NFC RC522        (OJO: va a 3.3V, NO a 5V)
//   SDA  ------> Pin 10      SCK  ------> Pin 13
//   MOSI ------> Pin 11      MISO ------> Pin 12
//   RST  ------> Pin 9       3.3V ------> 3.3V
//   GND  ------> GND         IRQ  ------> (sin conectar)
//
// PANTALLA LCD 16x2 CON MODULO I2C
//   GND ------> GND    VCC ------> 5V
//   SDA ------> A4     SCL ------> A5
//
// SENSOR ULTRASONICO HC-SR04
//   VCC ------> 5V     Trig ------> Pin 8
//   GND ------> GND    Echo ------> A0
//
// SERVO SG90 (barrera)
//   Cafe ------> GND   Rojo ------> 5V   Naranjo ------> Pin 3
//
// TECLADO 4x4 (solo se usa la tecla A = "llamar a porteria")
//   Cable 1 del teclado ------> A1
//   Cable 8 del teclado ------> GND (columna azul de la protoboard)
//
// BLUETOOTH HC-05
//   VCC ------> 5V            GND ------> GND
//   TXD ------> A2
//   RXD <------ A3, a traves de un divisor: A3 -> 1 kohm -> RXD -> 2 kohm -> GND
//               (el HC-05 recibe 3.3V; sin divisor se puede danar)
//
// BOTON AMARILLO (apertura manual)  ------> Pin 2 y GND (en diagonal)
// BOCINA  + ------> Pin 4  |  - ------> resistencia 220 ohm ------> GND
//
// LEDS (+ resistencia 220 ohm hacia GND)
//   Pin 5 ------> LED ROJO
//   Pin 6 ------> LED AMARILLO
//   Pin 7 ------> LED VERDE
//
// ============================================================

#include <SPI.h>
#include <MFRC522.h>
#include <Wire.h>
#include <LiquidCrystal_I2C.h>
#include <SoftwareSerial.h>
#include <Servo.h>
#include <EEPROM.h>       // memoria que no se borra al cortar la luz
#include <SHA256.h>       // libreria Crypto (rweather): SHA-256 y HMAC
#include "secreto.h"      // aqui esta CLAVE_PEAJE (no se sube a GitHub)


// ============================================================
// DEFINICION DE PINES
// ============================================================

const int PIN_BOTON    = 2;
const int PIN_SERVO    = 3;
const int PIN_BOCINA   = 4;
const int LED_ROJO     = 5;
const int LED_AMARILLO = 6;
const int LED_VERDE    = 7;
const int PIN_TRIG     = 8;
const int PIN_RST_NFC  = 9;
const int PIN_SDA_NFC  = 10;
const int PIN_ECHO     = A0;
const int PIN_LLAMAR   = A1;   // tecla A del teclado
const int PIN_BT_RX    = A2;   // aqui llega el TXD del HC-05
const int PIN_BT_TX    = A3;   // va al RXD del HC-05 (con divisor)


// ============================================================
// CONFIGURACION
// ============================================================

// Codigos de las tarjetas que pueden pasar (se ven en el Monitor Serie).
// EVA4: antes era un arreglo de String (vivia en la RAM). Ahora es un arreglo
// de char guardado en PROGMEM (memoria flash), asi no ocupa RAM.
// Cada codigo tiene 11 letras ("39 EF 3D 02") + el fin de texto = 12.
const char TARJETAS_AUTORIZADAS[][12] PROGMEM = {
  "39 EF 3D 02",   // tarjeta registrada en clase
  "56 EC B3 F8",   // tarjeta de Pedro
};
const int CANTIDAD_TARJETAS = sizeof(TARJETAS_AUTORIZADAS) / sizeof(TARJETAS_AUTORIZADAS[0]);

// Largo maximo del texto de una tarjeta: el RC522 lee UID de hasta 10 bytes
// -> 10 x "XX" + 9 espacios + fin de texto = 30
const int LARGO_TARJETA = 30;

const int DISTANCIA_AUTO = 10;          // cm: mas cerca que esto = el auto esta pasando
const int ANGULO_ABAJO   = 0;           // grados del servo con la barrera cerrada
const int ANGULO_ARRIBA  = 90;          // grados del servo con la barrera abierta

const unsigned long ESPERA_CIERRE   = 1000;   // ms despues de que el auto paso
const unsigned long MAXIMO_ABIERTA  = 20000;  // a los 20 s cierra igual (EVA4: aunque el sensor vea algo)
const unsigned long MAXIMO_DENEGADO = 30000;  // si nadie hace nada, vuelve al inicio

// Seguridad del canal Bluetooth
const int LARGO_MAXIMO              = 40;     // caracteres de cuerpo por comando
const int MAX_INTENTOS_AUTH         = 3;      // errores seguidos antes de bloquear
const unsigned long TIEMPO_SESION   = 20000;  // 20 s sin mensajes = sesion cerrada
const int LARGO_RESPUESTA           = 32;     // digitos hex del HMAC que se comparan (128 bits)

// EEPROM: en la posicion 0 se guarda si el control por app esta bloqueado.
// Se usa un valor "raro" (0xB1) y no un simple 1, porque una EEPROM nueva
// viene llena de 0xFF y asi no se confunde con basura.
const int DIR_BLOQUEO_APP     = 0;
const byte VALOR_APP_BLOQUEADA = 0xB1;

// Estabilidad: cada cuanto se revisa que el lector NFC siga respondiendo
const unsigned long REVISION_LECTOR = 30000;

// Energia: la luz del LCD se apaga si no pasa nada en 60 s
const unsigned long TIEMPO_LUZ_LCD  = 60000;


// ============================================================
// MODULOS
// ============================================================

MFRC522 lectorNFC(PIN_SDA_NFC, PIN_RST_NFC);
LiquidCrystal_I2C pantalla(0x27, 16, 2);   // si no se ve nada, probar 0x3F
Servo barrera;

// Puerto serie por software para el HC-05 (el pin 0/1 lo usa el USB)
SoftwareSerial bluetooth(PIN_BT_RX, PIN_BT_TX);


// ============================================================
// VARIABLES GLOBALES
// ============================================================

// Estados posibles del peaje
const int ESPERANDO_TARJETA = 0;  // barrera abajo, "Acerque su tarjeta"
const int ACCESO_DENEGADO   = 1;  // tarjeta rechazada, puede llamar con la tecla A
const int LLAMANDO_PORTERIA = 2;  // esperando que porteria abra con el boton
const int BARRERA_ARRIBA    = 3;  // el auto puede pasar
int estado = ESPERANDO_TARJETA;

unsigned long inicioEstado = 0;     // cuando se entro al estado actual
bool autoVisto = false;             // el sensor ya vio el auto pasando
unsigned long ultimoAutoVisto = 0;
unsigned long ultimaMedicion = 0;
unsigned long ultimoTonoLlamada = 0;
bool abiertaFija = false;           // barrera abierta hasta recibir CERRAR
bool bloqueado = false;             // peaje fuera de servicio

// Cada boton recuerda su ultima lectura para detectar el momento en que se aprieta
struct Boton {
  int pin;
  int ultimoEstado;
  unsigned long ultimoCambio;
};
// La tecla A une el cable 1 (fila 1) con el cable 8 (columna 4). Con el cable 8
// a GND, la tecla A funciona igual que un boton comun en el pin A1.
Boton botonPorteria = {PIN_BOTON, HIGH, 0};
Boton teclaLlamar   = {PIN_LLAMAR, HIGH, 0};

// Linea que se va armando con los caracteres que llegan (Bluetooth o consola).
// Se usa un arreglo de char fijo en vez de String para no llenar la RAM
// (el UNO tiene solo 2 KB). 40 de cuerpo + "*CS" + fin de texto = 44.
struct Linea {
  char texto[44];
  byte largo;
  bool muyLarga;     // llegaron mas caracteres de los que caben
};
Linea lineaBluetooth = {"", 0, false};
Linea lineaConsola   = {"", 0, false};

// Sesion Bluetooth
bool autenticado = false;           // la app ya respondio bien el reto
char retoActual[9] = "";            // 8 digitos hex enviados en RETO ("" = no hay reto)
int intentosFallidos = 0;
bool authBloqueado = false;         // copia en RAM de lo que dice la EEPROM
unsigned long ultimoMensajeValido = 0;
bool semillaLista = false;          // randomSeed ya se inicio

// Ultima vez que se reviso el lector NFC
unsigned long ultimaRevisionLector = 0;

// Luz de fondo del LCD
bool luzEncendida = true;
unsigned long ultimaActividad = 0;


// ============================================================
// EVENTOS: BUFFER CIRCULAR DE LOS ULTIMOS 10
// ============================================================
// Se guardan siempre, haya o no app conectada. Cuando la app se conecta
// pide HISTORIAL y recupera lo que paso mientras no estaba.
// Ojo: esta en RAM, si se corta la luz se pierde.

const byte EV_ACCESO_OK    = 0;
const byte EV_DENEGADO     = 1;
const byte EV_LLAMANDO     = 2;
const byte EV_ABIERTA      = 3;
const byte EV_CERRADA      = 4;
const byte EV_MANUAL       = 5;
const byte EV_BLOQUEADO    = 6;
const byte EV_DESBLOQUEADO = 7;
const byte EV_APP_BLOQUEADA    = 8;   // EVA4: 3 AUTH fallidos
const byte EV_APP_DESBLOQUEADA = 9;   // EVA4: DESBLOQUEAR_APP por USB

// struct compacta: 2 + 4 + 1 + 4 = 11 bytes por evento
struct Evento {
  unsigned int id;          // correlativo desde el encendido
  unsigned long segundo;    // segundos desde el encendido
  byte tipo;                // EV_...
  byte uid[4];              // codigo de la tarjeta (solo ACCESO_OK y DENEGADO)
};

const int MAX_EVENTOS = 10;
Evento eventos[MAX_EVENTOS];
int siguienteEvento = 0;    // posicion donde se escribe el proximo
int cantidadEventos = 0;    // cuantos hay guardados (maximo 10)
unsigned int contadorEventos = 0;


// ============================================================
// SETUP - CONFIGURACION INICIAL
// ============================================================

void setup() {
  pinMode(LED_ROJO, OUTPUT);
  pinMode(LED_AMARILLO, OUTPUT);
  pinMode(LED_VERDE, OUTPUT);
  pinMode(PIN_BOCINA, OUTPUT);
  pinMode(PIN_TRIG, OUTPUT);
  pinMode(PIN_ECHO, INPUT);
  pinMode(PIN_BOTON, INPUT_PULLUP);
  pinMode(PIN_LLAMAR, INPUT_PULLUP);

  Serial.begin(9600);
  bluetooth.begin(9600);
  SPI.begin();
  lectorNFC.PCD_Init();
  // Diagnostico: 0x91 o 0x92 = lector OK; 0x00 o 0xFF = lector no conectado
  Serial.print(F("Lector NFC version: 0x"));
  Serial.println(lectorNFC.PCD_ReadRegister(MFRC522::VersionReg), HEX);
  pantalla.init();
  pantalla.backlight();
  barrera.attach(PIN_SERVO);

  Serial.println(F("=== PEAJE NFC + BLUETOOTH ==="));

  // El bloqueo del control por app sobrevive a los reinicios
  authBloqueado = (EEPROM.read(DIR_BLOQUEO_APP) == VALOR_APP_BLOQUEADA);
  if (authBloqueado) {
    Serial.println(F("Control por app BLOQUEADO. Escriba DESBLOQUEAR_APP para quitarlo"));
  }
  esperarTarjeta();
}


// ============================================================
// LOOP - CICLO PRINCIPAL
// ============================================================
// No se usa delay() largo: asi la tarjeta, el teclado, el boton,
// el sensor y el Bluetooth se revisan todo el tiempo.

void loop() {
  // Comandos que lleguen desde la app o escritos en el Monitor Serie
  revisarBluetooth();
  revisarConsola();
  revisarSesion();
  revisarLuzPantalla();

  // El boton amarillo de porteria abre en cualquier momento
  if (presionado(botonPorteria) && estado != BARRERA_ARRIBA) {
    Serial.println(F("Apertura MANUAL desde porteria"));
    registrarEvento(EV_MANUAL, "");
    abrirBarrera();
  }

  if (estado == ESPERANDO_TARJETA) {
    char tarjeta[LARGO_TARJETA];
    if (leerTarjeta(tarjeta)) procesarTarjeta(tarjeta);
    revisarLector();
  }
  else if (estado == ACCESO_DENEGADO) {
    if (presionado(teclaLlamar)) {
      llamarPorteria();
    }
    else if (millis() - inicioEstado > MAXIMO_DENEGADO) {
      esperarTarjeta();
    }
  }
  else if (estado == LLAMANDO_PORTERIA) {
    // "Ring... ring..." cada 1.5 s hasta que porteria abra
    if (millis() - ultimoTonoLlamada > 1500) {
      ultimoTonoLlamada = millis();
      tone(PIN_BOCINA, 880, 400);
    }
    if (millis() - inicioEstado > MAXIMO_DENEGADO) {
      esperarTarjeta();
    }
  }
  else if (estado == BARRERA_ARRIBA && !abiertaFija) {
    revisarPasoDelAuto();
  }
}


// ============================================================
// LECTOR NFC
// ============================================================

// Escribe el codigo de la tarjeta en "codigo" (ej: "4A 1F 9C 2B").
// Devuelve false si no hay tarjeta nueva.
// EVA4: se arma con sprintf en un arreglo de char en vez de String.
bool leerTarjeta(char* codigo) {
  if (!lectorNFC.PICC_IsNewCardPresent()) return false;
  if (!lectorNFC.PICC_ReadCardSerial()) return false;

  codigo[0] = '\0';
  for (byte i = 0; i < lectorNFC.uid.size && i < 10; i++) {
    char parte[4];
    sprintf(parte, (i == 0) ? "%02X" : " %02X", lectorNFC.uid.uidByte[i]);
    strcat(codigo, parte);
  }
  lectorNFC.PICC_HaltA();

  Serial.print(F("Tarjeta leida: "));
  Serial.println(codigo);
  return true;
}

// Decide que hacer con una tarjeta (leida por el lector o escrita en la consola)
void procesarTarjeta(const char* tarjeta) {
  if (bloqueado) {
    // Peaje fuera de servicio: se rechaza igual que una tarjeta no autorizada
    registrarEvento(EV_DENEGADO, tarjeta);
    accesoDenegado();
  }
  else if (tarjetaAutorizada(tarjeta)) {
    registrarEvento(EV_ACCESO_OK, tarjeta);
    abrirBarrera();
  } else {
    registrarEvento(EV_DENEGADO, tarjeta);
    accesoDenegado();
  }
}

// strcmp_P compara un texto de la RAM con uno guardado en PROGMEM
bool tarjetaAutorizada(const char* codigo) {
  for (int i = 0; i < CANTIDAD_TARJETAS; i++) {
    if (strcmp_P(codigo, TARJETAS_AUTORIZADAS[i]) == 0) return true;
  }
  return false;
}

// EVA4 - estabilidad: si el RC522 se "cuelga" (por ruido del servo o un
// corte de tension) deja de leer tarjetas sin avisar. Cada 30 s en espera
// se lee su registro de version: 0x91 o 0x92 = OK. Si da otra cosa
// (0x00 o 0xFF = no responde) se reinicia con PCD_Init().
void revisarLector() {
  if (millis() - ultimaRevisionLector < REVISION_LECTOR) return;
  ultimaRevisionLector = millis();

  byte version = lectorNFC.PCD_ReadRegister(MFRC522::VersionReg);
  if (version != 0x91 && version != 0x92) {
    Serial.print(F("Lector NFC no responde (0x"));
    Serial.print(version, HEX);
    Serial.println(F("): se reinicia"));
    lectorNFC.PCD_Init();
  }
}


// ============================================================
// SENSOR ULTRASONICO
// ============================================================

// Devuelve la distancia en cm, o 0 si no hay nada al alcance
int medirDistancia() {
  digitalWrite(PIN_TRIG, LOW);
  delayMicroseconds(2);
  digitalWrite(PIN_TRIG, HIGH);       // pulso de 10 microsegundos = "dispara"
  delayMicroseconds(10);
  digitalWrite(PIN_TRIG, LOW);

  // Cuanto tarda el eco en volver (maximo 30 ms, unos 5 metros)
  long duracion = pulseIn(PIN_ECHO, HIGH, 30000);

  // El sonido recorre 0.034 cm por microsegundo, ida y vuelta
  return duracion * 0.034 / 2;
}

// Con la barrera arriba: espera que el auto pase frente al sensor
// y que se aleje, y recien ahi baja la barrera.
// (Energia: el sensor solo mide aqui, con la barrera arriba, o cuando
// la app lo pide con SENSOR)
void revisarPasoDelAuto() {
  if (millis() - ultimaMedicion < 100) return;   // medir cada 100 ms
  ultimaMedicion = millis();

  int distancia = medirDistancia();
  bool hayAuto = (distancia > 0 && distancia < DISTANCIA_AUTO);

  if (hayAuto) {
    if (!autoVisto) Serial.println(F("Auto pasando..."));
    autoVisto = true;
    ultimoAutoVisto = millis();
  }
  else if (autoVisto && millis() - ultimoAutoVisto > ESPERA_CIERRE) {
    Serial.println(F("El auto ya paso"));
    cerrarBarrera();
  }

  // Seguridad: a los 20 s se cierra igual. EVA4: tambien si el sensor
  // sigue viendo algo (antes solo cerraba si nunca habia visto un auto,
  // y un objeto frente al sensor dejaba la barrera arriba para siempre).
  if (estado == BARRERA_ARRIBA && millis() - inicioEstado > MAXIMO_ABIERTA) {
    Serial.println(F("20 s con la barrera arriba: se cierra"));
    cerrarBarrera();
  }
}


// ============================================================
// BOTONES (boton amarillo y tecla A)
// ============================================================

// true solo en el instante en que se aprieta (no mientras se mantiene)
bool presionado(Boton &b) {
  int lectura = digitalRead(b.pin);
  bool recien = false;
  if (lectura == LOW && b.ultimoEstado == HIGH && millis() - b.ultimoCambio > 50) {
    b.ultimoCambio = millis();
    recien = true;
  }
  b.ultimoEstado = lectura;
  return recien;
}


// ============================================================
// LECTURA DE LINEAS (Bluetooth y Monitor Serie)
// ============================================================

void revisarBluetooth() {
  while (bluetooth.available()) {
    if (juntarCaracter(bluetooth.read(), lineaBluetooth)) {
      procesarLineaBluetooth(lineaBluetooth);
      limpiarLinea(lineaBluetooth);
    }
  }
}

void revisarConsola() {
  while (Serial.available()) {
    if (juntarCaracter(Serial.read(), lineaConsola)) {
      // Consola USB: sin checksum ni sesion (acceso fisico = confiable)
      if (lineaConsola.muyLarga) {
        Serial.println(F("ERROR:LARGO"));
      } else {
        ejecutarComando(lineaConsola.texto, false);
      }
      limpiarLinea(lineaConsola);
    }
  }
}

// Agrega un caracter a la linea. Devuelve true cuando la linea esta
// completa (llego el salto de linea) y hay algo que procesar.
bool juntarCaracter(char c, Linea &linea) {
  if (c == '\n' || c == '\r') {
    return (linea.largo > 0 || linea.muyLarga);
  }
  if (linea.largo < sizeof(linea.texto) - 1) {
    linea.texto[linea.largo] = c;
    linea.largo++;
    linea.texto[linea.largo] = '\0';
  } else {
    linea.muyLarga = true;     // se descarta el resto, despues se avisa
  }
  return false;
}

void limpiarLinea(Linea &linea) {
  linea.texto[0] = '\0';
  linea.largo = 0;
  linea.muyLarga = false;
}


// ============================================================
// TRAMAS CON CHECKSUM (solo Bluetooth)
// ============================================================

// XOR de todos los bytes del texto (de 0 a 255)
byte calcularChecksum(const char* texto, int largo) {
  byte resultado = 0;
  for (int i = 0; i < largo; i++) {
    resultado = resultado ^ texto[i];
  }
  return resultado;
}

// Convierte un caracter hex ('0'-'9', 'A'-'F') en su valor, o -1 si no es hex
int valorHex(char c) {
  if (c >= '0' && c <= '9') return c - '0';
  if (c >= 'A' && c <= 'F') return c - 'A' + 10;
  if (c >= 'a' && c <= 'f') return c - 'a' + 10;
  return -1;
}

// Revisa una linea "CUERPO*CS" que llego por Bluetooth
void procesarLineaBluetooth(Linea &linea) {
  Serial.print(F("BT< "));          // muestra lo que llego, para depurar
  Serial.println(linea.texto);
  if (linea.muyLarga) {
    enviarApp(F("ERROR:LARGO"));
    return;
  }

  // Buscar el ultimo '*': lo que esta antes es el cuerpo
  char* asterisco = strrchr(linea.texto, '*');
  if (asterisco == NULL || strlen(asterisco) != 3) {
    enviarApp(F("ERROR:CHECKSUM"));    // no trae "*CS" bien formado
    return;
  }

  int largoCuerpo = asterisco - linea.texto;
  if (largoCuerpo > LARGO_MAXIMO) {
    enviarApp(F("ERROR:LARGO"));
    return;
  }

  int alto = valorHex(asterisco[1]);
  int bajo = valorHex(asterisco[2]);
  if (alto < 0 || bajo < 0 || calcularChecksum(linea.texto, largoCuerpo) != alto * 16 + bajo) {
    enviarApp(F("ERROR:CHECKSUM"));    // byte alterado o perdido por ruido
    return;
  }

  *asterisco = '\0';                 // dejar solo el cuerpo
  if (autenticado) ultimoMensajeValido = millis();
  ejecutarComando(linea.texto, true);
}

// Envia una trama a la app: agrega "*CS" y el salto de linea.
// Tambien la muestra en el Monitor Serie para depurar.
void enviarApp(const char* cuerpo) {
  byte cs = calcularChecksum(cuerpo, strlen(cuerpo));
  char final[4];
  sprintf(final, "*%02X", cs);
  bluetooth.print(cuerpo);
  bluetooth.println(final);
  Serial.print(F("BT> "));
  Serial.print(cuerpo);
  Serial.println(final);
}

// EVA4: version para textos fijos escritos con F("...").
// F() deja el texto en la memoria flash y no en la RAM; aqui se copia a
// un arreglo local (en la pila) solo mientras se envia.
void enviarApp(const __FlashStringHelper* cuerpo) {
  char texto[LARGO_MAXIMO + 1];
  strncpy_P(texto, (const char*)cuerpo, LARGO_MAXIMO);
  texto[LARGO_MAXIMO] = '\0';
  enviarApp(texto);
}

// Responde por donde llego el comando: a la app (con checksum) o a la consola
void responder(const char* texto, bool desdeApp) {
  if (desdeApp) {
    enviarApp(texto);
  } else {
    Serial.println(texto);
  }
}

void responder(const __FlashStringHelper* texto, bool desdeApp) {
  if (desdeApp) {
    enviarApp(texto);
  } else {
    Serial.println(texto);
  }
}


// ============================================================
// AUTENTICACION RETO-RESPUESTA
// ============================================================

// HMAC-SHA256(clave, reto) con la libreria Crypto. Deja en "salida" los
// primeros 32 digitos hex (16 bytes = 128 bits) + fin de texto.
// Cortar el HMAC lo permite el RFC 2104 (minimo 80 bits) y asi la
// respuesta "AUTH:" + 32 cabe en los 40 caracteres del protocolo.
// El objeto SHA256 (unos 100 bytes) es una variable LOCAL: vive en la
// pila solo mientras corre esta funcion y no ocupa RAM global.
void calcularRespuesta(const char* reto, char* salida) {
  SHA256 sha;
  byte hmac[LARGO_RESPUESTA / 2];
  sha.resetHMAC(CLAVE_PEAJE, strlen(CLAVE_PEAJE));
  sha.update(reto, strlen(reto));
  sha.finalizeHMAC(CLAVE_PEAJE, strlen(CLAVE_PEAJE), hmac, sizeof(hmac));
  for (int i = 0; i < LARGO_RESPUESTA / 2; i++) {
    sprintf(salida + i * 2, "%02X", hmac[i]);
  }
}

// Compara dos textos tardando SIEMPRE lo mismo (no se corta en la primera
// diferencia), asi no se puede adivinar el HMAC midiendo el tiempo.
bool mismosTextos(const char* a, const char* b) {
  if (strlen(a) != strlen(b)) return false;
  byte diferencia = 0;
  for (int i = 0; a[i] != '\0'; i++) {
    diferencia = diferencia | (a[i] ^ b[i]);
  }
  return diferencia == 0;
}

// App -> HOLA. Se responde con 8 digitos hex al azar, distintos cada vez.
// LIMITACION: el UNO no tiene generador de numeros aleatorios criptografico.
// random() es pseudoaleatorio; se siembra con micros() (el momento exacto
// en que llega el primer HOLA) y a cada reto se le mezcla micros() otra vez.
// No hay un pin analogico libre (A0-A5 estan usados) para sumar ruido.
void enviarReto() {
  if (authBloqueado) {
    enviarApp(F("AUTH:BLOQUEADO"));
    return;
  }
  if (!semillaLista) {
    randomSeed(micros());
    semillaLista = true;
  }
  autenticado = false;
  // random() entrega hasta 31 bits: se juntan dos de 16 bits para tener 32
  unsigned long numero = ((unsigned long)random(0x10000) << 16) | random(0x10000);
  numero = numero ^ micros();
  sprintf(retoActual, "%08lX", numero);
  char texto[16];
  sprintf(texto, "RETO:%s", retoActual);
  enviarApp(texto);
}

// App -> AUTH:<h>. Compara con HMAC-SHA256(clave, reto).
void autenticar(const char* hashRecibido) {
  if (authBloqueado) {
    enviarApp(F("AUTH:BLOQUEADO"));
    return;
  }
  if (retoActual[0] == '\0') {     // AUTH sin haber pedido HOLA antes
    enviarApp(F("AUTH:ERROR"));
    return;
  }

  char esperado[LARGO_RESPUESTA + 1];
  calcularRespuesta(retoActual, esperado);
  retoActual[0] = '\0';           // cada reto sirve para un solo intento

  if (mismosTextos(esperado, hashRecibido)) {
    autenticado = true;
    intentosFallidos = 0;
    ultimoMensajeValido = millis();
    Serial.println(F("App autenticada"));
    enviarApp(F("AUTH:OK"));
  } else {
    intentosFallidos++;
    if (intentosFallidos >= MAX_INTENTOS_AUTH) {
      bloquearApp();
      enviarApp(F("AUTH:BLOQUEADO"));
    } else {
      enviarApp(F("AUTH:ERROR"));
    }
  }
}

// EVA4: bloqueo DEFINITIVO. Se guarda en la EEPROM para que un reinicio
// (o desenchufar el peaje) no lo quite. El peaje sigue funcionando con
// tarjetas y boton; solo deja de aceptar la app.
// EEPROM.update solo escribe si el valor cambia (la EEPROM aguanta
// unas 100.000 escrituras por posicion).
void bloquearApp() {
  authBloqueado = true;
  intentosFallidos = 0;
  autenticado = false;
  EEPROM.update(DIR_BLOQUEO_APP, VALOR_APP_BLOQUEADA);
  Serial.println(F("3 claves erroneas: control por app BLOQUEADO (EEPROM)"));
  Serial.println(F("Para quitarlo escriba DESBLOQUEAR_APP en el Monitor Serie"));
  registrarEvento(EV_APP_BLOQUEADA, "");
  if (estado == ESPERANDO_TARJETA) esperarTarjeta();    // actualiza el LCD
}

// Solo se llama desde el Monitor Serie (acceso fisico del administrador)
void desbloquearApp() {
  authBloqueado = false;
  intentosFallidos = 0;
  EEPROM.update(DIR_BLOQUEO_APP, 0);
  Serial.println(F("Control por app DESBLOQUEADO"));
  registrarEvento(EV_APP_DESBLOQUEADA, "");
  if (estado == ESPERANDO_TARJETA) esperarTarjeta();
}

// Se llama en cada vuelta del loop: vence la sesion
void revisarSesion() {
  if (autenticado && millis() - ultimoMensajeValido > TIEMPO_SESION) {
    autenticado = false;
    Serial.println(F("Sesion cerrada: 20 s sin mensajes"));
  }
}


// ============================================================
// COMANDOS
// ============================================================

// Lista blanca: true si es uno de los comandos que piden sesion
// EVA4: strcmp_P + PSTR() comparan contra textos guardados en la flash
bool comandoConocido(const char* c) {
  return strcmp_P(c, PSTR("PING")) == 0 || strcmp_P(c, PSTR("ESTADO")) == 0 ||
         strcmp_P(c, PSTR("SENSOR")) == 0 || strcmp_P(c, PSTR("HISTORIAL")) == 0 ||
         strcmp_P(c, PSTR("ABRIR")) == 0 || strcmp_P(c, PSTR("CERRAR")) == 0 ||
         strcmp_P(c, PSTR("FIJA")) == 0 || strcmp_P(c, PSTR("BLOQUEAR")) == 0 ||
         strcmp_P(c, PSTR("DESBLOQUEAR")) == 0 || strcmp_P(c, PSTR("CHAO")) == 0 ||
         strncmp_P(c, PSTR("MSG:"), 4) == 0;
}

// TARJETA:xx xx xx xx desde la consola -> "XX XX XX XX"
// (sin espacios al principio/final y en mayusculas, como lo entrega el lector)
void limpiarTarjeta(const char* texto, char* destino) {
  while (*texto == ' ') texto++;
  int largo = 0;
  while (texto[largo] != '\0' && largo < LARGO_TARJETA - 1) {
    destino[largo] = toupper(texto[largo]);
    largo++;
  }
  while (largo > 0 && destino[largo - 1] == ' ') largo--;
  destino[largo] = '\0';
}

// desdeApp = true si llego por Bluetooth (ya con el checksum revisado)
void ejecutarComando(const char* comando, bool desdeApp) {
  Serial.print(F("Comando: "));
  Serial.println(comando);

  // 1) Comandos que no piden sesion (solo tienen sentido por Bluetooth)
  if (desdeApp && strcmp_P(comando, PSTR("HOLA")) == 0) {
    enviarReto();
    return;
  }
  if (desdeApp && strncmp_P(comando, PSTR("AUTH:"), 5) == 0) {
    autenticar(comando + 5);
    return;
  }

  // 2) TARJETA solo se acepta desde el Monitor Serie (para la demo)
  if (!desdeApp && strncmp_P(comando, PSTR("TARJETA:"), 8) == 0) {
    char tarjeta[LARGO_TARJETA];
    limpiarTarjeta(comando + 8, tarjeta);
    if (estado == ESPERANDO_TARJETA) procesarTarjeta(tarjeta);
    return;
  }

  // EVA4: DESBLOQUEAR_APP solo por USB. Si llega por Bluetooth no esta en
  // la lista blanca y se responde ERROR:COMANDO.
  if (!desdeApp && strcmp_P(comando, PSTR("DESBLOQUEAR_APP")) == 0) {
    desbloquearApp();
    return;
  }

  // 3) Lista blanca: cualquier otra cosa se rechaza
  if (!comandoConocido(comando)) {
    responder(F("ERROR:COMANDO"), desdeApp);
    return;
  }

  // 4) Por Bluetooth, sin sesion no se hace nada
  if (desdeApp && !autenticado) {
    enviarApp(F("ERROR:NO_AUTH"));
    return;
  }

  // 5) Ejecutar
  if (strcmp_P(comando, PSTR("PING")) == 0) {
    responder(F("PONG"), desdeApp);
  }
  else if (strcmp_P(comando, PSTR("ESTADO")) == 0) {
    enviarEstado(desdeApp);
  }
  else if (strcmp_P(comando, PSTR("SENSOR")) == 0) {
    char texto[20];
    sprintf(texto, "SENSOR:DIST=%d", medirDistancia());
    responder(texto, desdeApp);
  }
  else if (strcmp_P(comando, PSTR("HISTORIAL")) == 0) {
    enviarHistorial(desdeApp);
  }
  else if (strcmp_P(comando, PSTR("ABRIR")) == 0) {
    if (estado != BARRERA_ARRIBA) abrirBarrera();
    responder(F("OK:ABRIR"), desdeApp);
  }
  else if (strcmp_P(comando, PSTR("CERRAR")) == 0) {
    if (estado == BARRERA_ARRIBA) cerrarBarrera();
    else esperarTarjeta();
    responder(F("OK:CERRAR"), desdeApp);
  }
  else if (strcmp_P(comando, PSTR("FIJA")) == 0) {
    if (estado != BARRERA_ARRIBA) abrirBarrera();
    abiertaFija = true;
    mostrar(F("BARRERA ABIERTA"), F("Paso libre"));
    responder(F("OK:FIJA"), desdeApp);
  }
  else if (strcmp_P(comando, PSTR("BLOQUEAR")) == 0) {
    bloqueado = true;
    registrarEvento(EV_BLOQUEADO, "");
    if (estado != BARRERA_ARRIBA) esperarTarjeta();
    responder(F("OK:BLOQUEAR"), desdeApp);
  }
  else if (strcmp_P(comando, PSTR("DESBLOQUEAR")) == 0) {
    bloqueado = false;
    registrarEvento(EV_DESBLOQUEADO, "");
    if (estado != BARRERA_ARRIBA) esperarTarjeta();
    responder(F("OK:DESBLOQUEAR"), desdeApp);
  }
  else if (strncmp_P(comando, PSTR("MSG:"), 4) == 0) {
    mostrarMensaje(comando + 4);
    responder(F("OK:MSG"), desdeApp);
  }
  else if (strcmp_P(comando, PSTR("CHAO")) == 0) {
    // Desconexion ordenada: se responde y se cierra la sesion
    responder(F("OK:CHAO"), desdeApp);
    if (desdeApp) {
      autenticado = false;
      Serial.println(F("Sesion cerrada por la app"));
    }
  }
}

// ESTADO:<ESPERANDO|DENEGADO|LLAMANDO|ABIERTA>,<bloqueado 0/1>,<fija 0/1>
void enviarEstado(bool desdeApp) {
  const char* nombres[] = {"ESPERANDO", "DENEGADO", "LLAMANDO", "ABIERTA"};
  char texto[32];
  sprintf(texto, "ESTADO:%s,%d,%d", nombres[estado], bloqueado ? 1 : 0, abiertaFija ? 1 : 0);
  responder(texto, desdeApp);
}

// MSG:linea1|linea2 -> muestra el texto en el LCD (maximo 16 por linea)
void mostrarMensaje(const char* texto) {
  char linea1[17] = "";
  char linea2[17] = "";
  const char* separador = strchr(texto, '|');
  if (separador != NULL) {
    int largo1 = separador - texto;
    if (largo1 > 16) largo1 = 16;
    strncpy(linea1, texto, largo1);
    linea1[largo1] = '\0';
    strncpy(linea2, separador + 1, 16);
  } else {
    strncpy(linea1, texto, 16);
  }
  mostrar(linea1, linea2);
}


// ============================================================
// REGISTRO DE EVENTOS
// ============================================================

// Guarda el evento en el buffer circular y lo avisa a la app si hay sesion.
// tarjeta: "39 EF 3D 02" o "" si el evento no tiene tarjeta.
void registrarEvento(byte tipo, const char* tarjeta) {
  Evento &e = eventos[siguienteEvento];
  contadorEventos++;
  e.id = contadorEventos;
  e.segundo = millis() / 1000;
  e.tipo = tipo;

  // Pasar "39 EF 3D 02" a 4 bytes (strtoul lee un numero hex y salta los espacios)
  const char* p = tarjeta;
  for (int i = 0; i < 4; i++) {
    char* fin;
    e.uid[i] = strtoul(p, &fin, 16);
    p = fin;
  }

  // Avanzar en el circulo: despues de la posicion 9 vuelve a la 0
  // y se sobreescribe el evento mas antiguo
  siguienteEvento = (siguienteEvento + 1) % MAX_EVENTOS;
  if (cantidadEventos < MAX_EVENTOS) cantidadEventos++;

  char texto[48];
  armarEvento(texto, "EVENTO:", e);
  if (autenticado) {
    enviarApp(texto);
  } else {
    Serial.println(texto);       // sin app conectada queda solo en el buffer
  }
  encenderLuzPantalla();
}

// Arma "<prefijo><id>,<seg>,<TIPO>[,<uid>]" en destino
void armarEvento(char* destino, const char* prefijo, Evento &e) {
  sprintf(destino, "%s%u,%lu,%s", prefijo, e.id, e.segundo, nombreEvento(e.tipo));
  if (e.tipo == EV_ACCESO_OK || e.tipo == EV_DENEGADO) {
    char uid[13];
    sprintf(uid, ",%02X:%02X:%02X:%02X", e.uid[0], e.uid[1], e.uid[2], e.uid[3]);
    strcat(destino, uid);
  }
}

const char* nombreEvento(byte tipo) {
  switch (tipo) {
    case EV_ACCESO_OK:    return "ACCESO_OK";
    case EV_DENEGADO:     return "DENEGADO";
    case EV_LLAMANDO:     return "LLAMANDO";
    case EV_ABIERTA:      return "ABIERTA";
    case EV_CERRADA:      return "CERRADA";
    case EV_MANUAL:       return "MANUAL";
    case EV_BLOQUEADO:    return "BLOQUEADO";
    case EV_APP_BLOQUEADA:    return "APP_BLOQUEADA";
    case EV_APP_DESBLOQUEADA: return "APP_DESBLOQUEADA";
    default:              return "DESBLOQUEADO";
  }
}

// HISTORIAL -> un LOG por cada evento guardado (del mas antiguo al mas nuevo)
// y LOG:FIN al final, para que la app sepa que termino
void enviarHistorial(bool desdeApp) {
  int primero = (siguienteEvento - cantidadEventos + MAX_EVENTOS) % MAX_EVENTOS;
  char texto[48];
  for (int i = 0; i < cantidadEventos; i++) {
    armarEvento(texto, "LOG:", eventos[(primero + i) % MAX_EVENTOS]);
    responder(texto, desdeApp);
  }
  responder(F("LOG:FIN"), desdeApp);
}


// ============================================================
// ESTADOS DEL PEAJE
// ============================================================

void esperarTarjeta() {
  estado = ESPERANDO_TARJETA;
  inicioEstado = millis();
  luces(HIGH, LOW, LOW);
  if (bloqueado) {
    mostrar(F("PEAJE CERRADO"), F("Fuera servicio"));
  } else if (authBloqueado) {
    // EVA4: las tarjetas siguen funcionando, pero se avisa del bloqueo
    mostrar(F("Acerque tarjeta"), F("App BT bloqueada"));
  } else {
    mostrar(F("PEAJE"), F("Acerque tarjeta"));
  }
  Serial.println(F("Esperando tarjeta..."));
}

void abrirBarrera() {
  estado = BARRERA_ARRIBA;
  inicioEstado = millis();
  autoVisto = false;
  abiertaFija = false;
  luces(LOW, LOW, HIGH);
  mostrar(F("BIENVENIDO"), F("Puede pasar"));
  // Sonido OK: dos tonos que suben
  tone(PIN_BOCINA, 1500, 150);
  delay(170);
  tone(PIN_BOCINA, 2200, 250);
  barrera.write(ANGULO_ARRIBA);
  Serial.println(F("Barrera ARRIBA"));
  registrarEvento(EV_ABIERTA, "");
}

void cerrarBarrera() {
  abiertaFija = false;
  barrera.write(ANGULO_ABAJO);
  tone(PIN_BOCINA, 600, 200);         // tono grave corto: se cierra
  Serial.println(F("Barrera ABAJO"));
  registrarEvento(EV_CERRADA, "");
  esperarTarjeta();
}

void accesoDenegado() {
  estado = ACCESO_DENEGADO;
  inicioEstado = millis();
  luces(HIGH, LOW, LOW);
  mostrar(F("ACCESO DENEGADO"), F("A: llamar porter"));
  // Sonido de error: tres tonos graves
  for (int i = 0; i < 3; i++) {
    tone(PIN_BOCINA, 250, 200);
    delay(260);
  }
  Serial.println(F("Tarjeta NO autorizada. Tecla A para llamar a porteria"));
}

void llamarPorteria() {
  estado = LLAMANDO_PORTERIA;
  inicioEstado = millis();
  ultimoTonoLlamada = 0;
  luces(LOW, HIGH, LOW);
  mostrar(F("Llamando a"), F("porteria..."));
  Serial.println(F("Llamando a porteria. Boton amarillo para abrir"));
  registrarEvento(EV_LLAMANDO, "");
}


// ============================================================
// AYUDANTES
// ============================================================

void luces(int rojo, int amarillo, int verde) {
  digitalWrite(LED_ROJO, rojo);
  digitalWrite(LED_AMARILLO, amarillo);
  digitalWrite(LED_VERDE, verde);
}

void mostrar(const char* linea1, const char* linea2) {
  encenderLuzPantalla();
  pantalla.clear();
  pantalla.setCursor(0, 0);
  pantalla.print(linea1);
  pantalla.setCursor(0, 1);
  pantalla.print(linea2);
}

// Igual, para textos fijos con F("...") que quedan en la flash
void mostrar(const __FlashStringHelper* linea1, const __FlashStringHelper* linea2) {
  encenderLuzPantalla();
  pantalla.clear();
  pantalla.setCursor(0, 0);
  pantalla.print(linea1);
  pantalla.setCursor(0, 1);
  pantalla.print(linea2);
}

// Energia: cualquier cosa que pase en el peaje enciende la luz del LCD...
void encenderLuzPantalla() {
  ultimaActividad = millis();
  if (!luzEncendida) {
    pantalla.backlight();
    luzEncendida = true;
  }
}

// ...y si pasan 60 s sin actividad se apaga
void revisarLuzPantalla() {
  if (luzEncendida && millis() - ultimaActividad > TIEMPO_LUZ_LCD) {
    pantalla.noBacklight();
    luzEncendida = false;
  }
}
