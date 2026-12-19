package cl.inacap.peajeiot.bluetooth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Tests del protocolo. Los valores esperados del checksum se obtuvieron
// compilando con gcc la MISMA funcion en C de PeajeBT.ino (calcularChecksum).
// EVA4: los del HMAC son los vectores oficiales del RFC 4231 y uno propio
// que tambien se verifico en el PC con gcc (calcularRespuesta del .ino +
// libreria Crypto) y con "openssl dgst -sha256 -hmac".
// Si estos tests pasan, la app y el Arduino calculan exactamente lo mismo.
class ProtocoloTest {

    // ---------------- Checksum XOR ----------------

    @Test
    fun checksumCoincideConElArduino() {
        assertEquals(0x10, Protocolo.checksum("PING"))
        assertEquals(0x16, Protocolo.checksum("PONG"))
        assertEquals(0x0A, Protocolo.checksum("HOLA"))
        assertEquals(0x36, Protocolo.checksum("AUTH:OK"))
        assertEquals(0x07, Protocolo.checksum("RETO:12345"))
        assertEquals(0x67, Protocolo.checksum("ESTADO:ESPERANDO,0,0"))
        assertEquals(0x14, Protocolo.checksum("EVENTO:1,5,ACCESO_OK,39:EF:3D:02"))
        assertEquals(0x3F, Protocolo.checksum("LOG:FIN"))
        assertEquals(0x00, Protocolo.checksum(""))
    }

    @Test
    fun armarTramaAgregaChecksumYSaltoDeLinea() {
        assertEquals("PING*10\n", Protocolo.armarTrama("PING"))
        assertEquals("HOLA*0A\n", Protocolo.armarTrama("HOLA"))   // con cero a la izquierda
    }

    @Test
    fun validarTramaAceptaLasCorrectas() {
        assertEquals("PONG", Protocolo.validarTrama("PONG*16"))
        assertEquals("AUTH:OK", Protocolo.validarTrama("AUTH:OK*36"))
    }

    @Test
    fun validarTramaDescartaLasMalas() {
        assertNull(Protocolo.validarTrama("PONG*17"))            // checksum distinto
        assertNull(Protocolo.validarTrama("PANG*16"))            // un byte cambiado por ruido
        assertNull(Protocolo.validarTrama("PONG"))               // sin checksum
        assertNull(Protocolo.validarTrama("PONG*1"))             // checksum incompleto
        assertNull(Protocolo.validarTrama("PONG*ZZ"))            // no es hex
        assertNull(Protocolo.validarTrama("PO\u0001NG*16"))      // caracter no imprimible
        assertNull(Protocolo.validarTrama("A".repeat(70) + "*00"))  // mas de 64
    }

    // ---------------- HMAC-SHA256 y reto-respuesta ----------------

    private fun hex(texto: String): ByteArray =
        texto.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun hmacVectorRfc4231Caso1() {
        // Clave: 20 bytes 0x0b, mensaje "Hi There"
        val resultado = Protocolo.hmacSha256(ByteArray(20) { 0x0b }, "Hi There".toByteArray())
        assertEquals(
            "B0344C61D8DB38535CA8AFCEAF0BF12B881DC200C9833DA726E9376C2E32CFF7",
            Protocolo.aHex(resultado)
        )
    }

    @Test
    fun hmacVectorRfc4231Caso2() {
        // Clave "Jefe", mensaje "what do ya want for nothing?"
        val resultado = Protocolo.hmacSha256(hex("4a656665"), "what do ya want for nothing?".toByteArray())
        assertEquals(
            "5BDCC146BF60754E6A042426089575C75A003F089D2739839DEC58B964EC3843",
            Protocolo.aHex(resultado)
        )
    }

    @Test
    fun respuestaRetoCoincideConElArduino() {
        // Vector propio: el mismo valor dio calcularRespuesta() del .ino en gcc
        assertEquals("7A96D540EFD11B4B417047A35F16FCCF", Protocolo.respuestaReto("1A2B3C4D", "Peaje2026"))
    }

    @Test
    fun respuestaRetoTiene32DigitosYDependeDeLaClave() {
        val r = Protocolo.respuestaReto("1A2B3C4D", "Peaje2026")
        assertEquals(32, r.length)
        assertTrue(("AUTH:" + r).length <= 40)                      // cabe en el protocolo
        assertTrue(Protocolo.respuestaReto("1A2B3C4D", "OtraClave") != r)   // sin la clave no se puede
        assertTrue(Protocolo.respuestaReto("1A2B3C4E", "Peaje2026") != r)   // otro reto, otra respuesta
    }

    @Test
    fun retoValidoSolo8DigitosHex() {
        assertTrue(Protocolo.retoValido("1A2B3C4D"))
        assertTrue(Protocolo.retoValido("00000000"))
        assertFalse(Protocolo.retoValido("12345"))        // formato antiguo (EVA3)
        assertFalse(Protocolo.retoValido("1a2b3c4d"))     // el Arduino manda mayusculas
        assertFalse(Protocolo.retoValido("1A2B3C4G"))
    }

    // ---------------- Parseo de mensajes ----------------

    @Test
    fun parsearEventoConTarjetaLaEnmascara() {
        val e = Protocolo.parsearEvento("EVENTO:3,125,ACCESO_OK,39:EF:3D:02")
        assertEquals(EventoPeaje(3, 125, "ACCESO_OK", "**:**:3D:02"), e)
    }

    @Test
    fun parsearEventoSinTarjetaYLog() {
        assertEquals(EventoPeaje(7, 300, "CERRADA", null), Protocolo.parsearEvento("EVENTO:7,300,CERRADA"))
        assertEquals(EventoPeaje(1, 2, "MANUAL", null), Protocolo.parsearEvento("LOG:1,2,MANUAL"))
        // EVA4: eventos del bloqueo del control por app
        assertEquals(EventoPeaje(4, 90, "APP_BLOQUEADA", null), Protocolo.parsearEvento("LOG:4,90,APP_BLOQUEADA"))
        assertEquals(EventoPeaje(5, 95, "APP_DESBLOQUEADA", null), Protocolo.parsearEvento("EVENTO:5,95,APP_DESBLOQUEADA"))
    }

    @Test
    fun parsearEventoRechazaBasura() {
        assertNull(Protocolo.parsearEvento("EVENTO:x,125,ABIERTA"))
        assertNull(Protocolo.parsearEvento("EVENTO:1,125,EXPLOTO"))
        assertNull(Protocolo.parsearEvento("EVENTO:1,125"))
        assertNull(Protocolo.parsearEvento("PONG"))
    }

    @Test
    fun parsearEstado() {
        assertEquals(EstadoPeaje("ABIERTA", false, true), Protocolo.parsearEstado("ESTADO:ABIERTA,0,1"))
        assertEquals(EstadoPeaje("ESPERANDO", true, false), Protocolo.parsearEstado("ESTADO:ESPERANDO,1,0"))
        assertNull(Protocolo.parsearEstado("ESTADO:VOLANDO,0,0"))
        assertNull(Protocolo.parsearEstado("ESTADO:ABIERTA"))
    }

    @Test
    fun parsearSensor() {
        assertEquals(25, Protocolo.parsearSensor("SENSOR:DIST=25"))
        assertEquals(0, Protocolo.parsearSensor("SENSOR:DIST=0"))
        assertNull(Protocolo.parsearSensor("SENSOR:DIST=abc"))
    }

    @Test
    fun enmascararUid() {
        assertEquals("**:**:3D:02", Protocolo.enmascararUid("39:EF:3D:02"))
        assertEquals("**:**:3D:02", Protocolo.enmascararUid("39 EF 3D 02"))
        assertEquals("**:**:**:**:**:A1:B2", Protocolo.enmascararUid("01:02:03:04:05:A1:B2"))
    }

    // ---------------- Caducidad de la cola offline ----------------

    @Test
    fun abrirYFijaCaducanA60Segundos() {
        val creado = 1_000_000L
        assertFalse(Protocolo.comandoVencido("ABRIR", creado, creado + 59_000))
        assertTrue(Protocolo.comandoVencido("ABRIR", creado, creado + 61_000))
        assertTrue(Protocolo.comandoVencido("FIJA", creado, creado + 61_000))
    }

    @Test
    fun elRestoCaducaA10Minutos() {
        val creado = 1_000_000L
        assertFalse(Protocolo.comandoVencido("CERRAR", creado, creado + 61_000))
        assertFalse(Protocolo.comandoVencido("BLOQUEAR", creado, creado + 9 * 60_000))
        assertTrue(Protocolo.comandoVencido("BLOQUEAR", creado, creado + 11 * 60_000))
        assertTrue(Protocolo.comandoVencido("MSG:Hola|Mundo", creado, creado + 11 * 60_000))
    }
}
