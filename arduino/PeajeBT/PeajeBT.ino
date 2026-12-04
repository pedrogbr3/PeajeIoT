// ============================================================
// PEAJE AUTOMATICO CON TARJETA NFC + APP ANDROID POR BLUETOOTH
// ============================================================
//
// EVA3 - TI3V42 Aplicaciones Moviles para IoT (INACAP)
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
//
// Autenticacion por reto-respuesta (la clave NO viaja por el aire):
//   App -> HOLA              Peaje -> RETO:<numero al azar>
//   App -> AUTH:<hash>       Peaje -> AUTH:OK / AUTH:ERROR / AUTH:BLOQUEADO
//   hash = djb2( numero + clave ) en 8 digitos hex
//   3 errores seguidos -> no acepta HOLA durante 30 s.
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
//         BLOQUEADO, DESBLOQUEADO
//
// MONITOR SERIE (USB, 9600, "Newline"): acepta los comandos SIN checksum
// y sin sesion (quien tiene el cable tiene acceso fisico). Ademas:
//   TARJETA:XX XX XX XX -> simula que se acerco esa tarjeta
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

// Codigos de las tarjetas que pueden pasar (se ven en el Monitor Serie)
const String TARJETAS_AUTORIZADAS[] = {
  "39 EF 3D 02",   // tarjeta registrada en clase
  "56 EC B3 F8",   // tarjeta de Pedro
};
const int CANTIDAD_TARJETAS = sizeof(TARJETAS_AUTORIZADAS) / sizeof(TARJETAS_AUTORIZADAS[0]);

const int DISTANCIA_AUTO = 10;          // cm: mas cerca que esto = el auto esta pasando
const int ANGULO_ABAJO   = 0;           // grados del servo con la barrera cerrada
const int ANGULO_ARRIBA  = 90;          // grados del servo con la barrera abierta

const unsigned long ESPERA_CIERRE   = 1000;   // ms despues de que el auto paso
const unsigned long MAXIMO_ABIERTA  = 20000;  // si nunca pasa un auto, cierra igual
const unsigned long MAXIMO_DENEGADO = 30000;  // si nadie hace nada, vuelve al inicio

// Seguridad del canal Bluetooth
const int LARGO_MAXIMO              = 40;     // caracteres de cuerpo por comando
const int MAX_INTENTOS_AUTH         = 3;      // errores seguidos antes de bloquear
const unsigned long TIEMPO_BLOQUEO  = 30000;  // 30 s sin aceptar HOLA
const unsigned long TIEMPO_SESION   = 20000;  // 20 s sin mensajes = sesion cerrada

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
long retoActual = 0;                // numero enviado en RETO (0 = no hay reto)
int intentosFallidos = 0;
bool authBloqueado = false;
unsigned long inicioBloqueo = 0;
unsigned long ultimoMensajeValido = 0;
bool semillaLista = false;          // randomSeed ya se inicio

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
    String tarjeta = leerTarjeta();
    if (tarjeta != "") procesarTarjeta(tarjeta);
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

// Devuelve el codigo de la tarjeta (ej: "4A 1F 9C 2B") o "" si no hay
String leerTarjeta() {
  if (!lectorNFC.PICC_IsNewCardPresent()) return "";
  if (!lectorNFC.PICC_ReadCardSerial()) return "";

  String codigo = "";
  for (byte i = 0; i < lectorNFC.uid.size; i++) {
    if (lectorNFC.uid.uidByte[i] < 0x10) codigo += "0";
    codigo += String(lectorNFC.uid.uidByte[i], HEX);
    if (i < lectorNFC.uid.size - 1) codigo += " ";
  }
  codigo.toUpperCase();
  lectorNFC.PICC_HaltA();

  Serial.print(F("Tarjeta leida: "));
  Serial.println(codigo);
  return codigo;
}

// Decide que hacer con una tarjeta (leida por el lector o escrita en la consola)
void procesarTarjeta(String tarjeta) {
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

bool tarjetaAutorizada(String codigo) {
  for (int i = 0; i < CANTIDAD_TARJETAS; i++) {
    if (codigo == TARJETAS_AUTORIZADAS[i]) return true;
  }
  return false;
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

  // Seguridad: si nunca paso un auto, cerrar igual
  if (!autoVisto && millis() - inicioEstado > MAXIMO_ABIERTA) {
    Serial.println(F("Nadie paso, se cierra"));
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
    enviarApp("ERROR:LARGO");
    return;
  }

  // Buscar el ultimo '*': lo que esta antes es el cuerpo
  char* asterisco = strrchr(linea.texto, '*');
  if (asterisco == NULL || strlen(asterisco) != 3) {
    enviarApp("ERROR:CHECKSUM");    // no trae "*CS" bien formado
    return;
  }

  int largoCuerpo = asterisco - linea.texto;
  if (largoCuerpo > LARGO_MAXIMO) {
    enviarApp("ERROR:LARGO");
    return;
  }

  int alto = valorHex(asterisco[1]);
  int bajo = valorHex(asterisco[2]);
  if (alto < 0 || bajo < 0 || calcularChecksum(linea.texto, largoCuerpo) != alto * 16 + bajo) {
    enviarApp("ERROR:CHECKSUM");    // byte alterado o perdido por ruido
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

// Responde por donde llego el comando: a la app (con checksum) o a la consola
void responder(const char* texto, bool desdeApp) {
  if (desdeApp) {
    enviarApp(texto);
  } else {
    Serial.println(texto);
  }
}


// ============================================================
// AUTENTICACION RETO-RESPUESTA
// ============================================================

// Hash djb2 de 32 bits: h = h * 33 + c, partiendo en 5381.
// El unsigned long del UNO es de 32 bits, asi que el "mod 2^32" es automatico.
unsigned long djb2(const char* texto) {
  unsigned long h = 5381;
  for (int i = 0; texto[i] != '\0'; i++) {
    h = h * 33 + (byte)texto[i];
  }
  return h;
}

// App -> HOLA. Se responde con un numero al azar distinto cada vez.
void enviarReto() {
  if (authBloqueado) {
    enviarApp("AUTH:BLOQUEADO");
    return;
  }
  // La primera vez se usa el tiempo en microsegundos como semilla:
  // depende de cuando la persona apreto "conectar", asi no se repite
  // la misma secuencia de retos en cada encendido.
  if (!semillaLista) {
    randomSeed(micros());
    semillaLista = true;
  }
  autenticado = false;
  retoActual = random(10000, 100000);    // 10000 a 99999
  char texto[16];
  sprintf(texto, "RETO:%ld", retoActual);
  enviarApp(texto);
}

// App -> AUTH:<hash>. Compara con lo que deberia dar hash(reto + clave).
void autenticar(const char* hashRecibido) {
  if (authBloqueado) {
    enviarApp("AUTH:BLOQUEADO");
    return;
  }
  if (retoActual == 0) {           // AUTH sin haber pedido HOLA antes
    enviarApp("AUTH:ERROR");
    return;
  }

  char texto[32];
  sprintf(texto, "%ld%s", retoActual, CLAVE_PEAJE);
  char esperado[9];
  sprintf(esperado, "%08lX", djb2(texto));
  retoActual = 0;                  // cada reto sirve para un solo intento

  if (strcmp(esperado, hashRecibido) == 0) {
    autenticado = true;
    intentosFallidos = 0;
    ultimoMensajeValido = millis();
    Serial.println(F("App autenticada"));
    enviarApp("AUTH:OK");
  } else {
    intentosFallidos++;
    if (intentosFallidos >= MAX_INTENTOS_AUTH) {
      authBloqueado = true;
      inicioBloqueo = millis();
      intentosFallidos = 0;
      Serial.println(F("3 claves erroneas: Bluetooth bloqueado 30 s"));
      enviarApp("AUTH:BLOQUEADO");
    } else {
      enviarApp("AUTH:ERROR");
    }
  }
}

// Se llama en cada vuelta del loop: vence el bloqueo y la sesion
void revisarSesion() {
  if (authBloqueado && millis() - inicioBloqueo > TIEMPO_BLOQUEO) {
    authBloqueado = false;
    Serial.println(F("Fin del bloqueo de Bluetooth"));
  }
  if (autenticado && millis() - ultimoMensajeValido > TIEMPO_SESION) {
    autenticado = false;
    Serial.println(F("Sesion cerrada: 20 s sin mensajes"));
  }
}


// ============================================================
// COMANDOS
// ============================================================

// Lista blanca: true si es uno de los comandos que piden sesion
bool comandoConocido(const char* c) {
  return strcmp(c, "PING") == 0 || strcmp(c, "ESTADO") == 0 ||
         strcmp(c, "SENSOR") == 0 || strcmp(c, "HISTORIAL") == 0 ||
         strcmp(c, "ABRIR") == 0 || strcmp(c, "CERRAR") == 0 ||
         strcmp(c, "FIJA") == 0 || strcmp(c, "BLOQUEAR") == 0 ||
         strcmp(c, "DESBLOQUEAR") == 0 || strcmp(c, "CHAO") == 0 ||
         strncmp(c, "MSG:", 4) == 0;
}

// desdeApp = true si llego por Bluetooth (ya con el checksum revisado)
void ejecutarComando(const char* comando, bool desdeApp) {
  Serial.print(F("Comando: "));
  Serial.println(comando);

  // 1) Comandos que no piden sesion (solo tienen sentido por Bluetooth)
  if (desdeApp && strcmp(comando, "HOLA") == 0) {
    enviarReto();
    return;
  }
  if (desdeApp && strncmp(comando, "AUTH:", 5) == 0) {
    autenticar(comando + 5);
    return;
  }

  // 2) TARJETA solo se acepta desde el Monitor Serie (para la demo)
  if (!desdeApp && strncmp(comando, "TARJETA:", 8) == 0) {
    String tarjeta = String(comando + 8);
    tarjeta.trim();
    tarjeta.toUpperCase();
    if (estado == ESPERANDO_TARJETA) procesarTarjeta(tarjeta);
    return;
  }

  // 3) Lista blanca: cualquier otra cosa se rechaza
  if (!comandoConocido(comando)) {
    responder("ERROR:COMANDO", desdeApp);
    return;
  }

  // 4) Por Bluetooth, sin sesion no se hace nada
  if (desdeApp && !autenticado) {
    enviarApp("ERROR:NO_AUTH");
    return;
  }

  // 5) Ejecutar
  if (strcmp(comando, "PING") == 0) {
    responder("PONG", desdeApp);
  }
  else if (strcmp(comando, "ESTADO") == 0) {
    enviarEstado(desdeApp);
  }
  else if (strcmp(comando, "SENSOR") == 0) {
    char texto[20];
    sprintf(texto, "SENSOR:DIST=%d", medirDistancia());
    responder(texto, desdeApp);
  }
  else if (strcmp(comando, "HISTORIAL") == 0) {
    enviarHistorial(desdeApp);
  }
  else if (strcmp(comando, "ABRIR") == 0) {
    if (estado != BARRERA_ARRIBA) abrirBarrera();
    responder("OK:ABRIR", desdeApp);
  }
  else if (strcmp(comando, "CERRAR") == 0) {
    if (estado == BARRERA_ARRIBA) cerrarBarrera();
    else esperarTarjeta();
    responder("OK:CERRAR", desdeApp);
  }
  else if (strcmp(comando, "FIJA") == 0) {
    if (estado != BARRERA_ARRIBA) abrirBarrera();
    abiertaFija = true;
    mostrar("BARRERA ABIERTA", "Paso libre");
    responder("OK:FIJA", desdeApp);
  }
  else if (strcmp(comando, "BLOQUEAR") == 0) {
    bloqueado = true;
    registrarEvento(EV_BLOQUEADO, "");
    if (estado != BARRERA_ARRIBA) esperarTarjeta();
    responder("OK:BLOQUEAR", desdeApp);
  }
  else if (strcmp(comando, "DESBLOQUEAR") == 0) {
    bloqueado = false;
    registrarEvento(EV_DESBLOQUEADO, "");
    if (estado != BARRERA_ARRIBA) esperarTarjeta();
    responder("OK:DESBLOQUEAR", desdeApp);
  }
  else if (strncmp(comando, "MSG:", 4) == 0) {
    mostrarMensaje(comando + 4);
    responder("OK:MSG", desdeApp);
  }
  else if (strcmp(comando, "CHAO") == 0) {
    // Desconexion ordenada: se responde y se cierra la sesion
    responder("OK:CHAO", desdeApp);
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
void registrarEvento(byte tipo, String tarjeta) {
  Evento &e = eventos[siguienteEvento];
  contadorEventos++;
  e.id = contadorEventos;
  e.segundo = millis() / 1000;
  e.tipo = tipo;

  // Pasar "39 EF 3D 02" a 4 bytes (strtoul lee un numero hex y salta los espacios)
  const char* p = tarjeta.c_str();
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
  responder("LOG:FIN", desdeApp);
}


// ============================================================
// ESTADOS DEL PEAJE
// ============================================================

void esperarTarjeta() {
  estado = ESPERANDO_TARJETA;
  inicioEstado = millis();
  luces(HIGH, LOW, LOW);
  if (bloqueado) {
    mostrar("PEAJE CERRADO", "Fuera servicio");
  } else {
    mostrar("PEAJE", "Acerque tarjeta");
  }
  Serial.println(F("Esperando tarjeta..."));
}

void abrirBarrera() {
  estado = BARRERA_ARRIBA;
  inicioEstado = millis();
  autoVisto = false;
  abiertaFija = false;
  luces(LOW, LOW, HIGH);
  mostrar("BIENVENIDO", "Puede pasar");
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
  mostrar("ACCESO DENEGADO", "A: llamar porter");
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
  mostrar("Llamando a", "porteria...");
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
