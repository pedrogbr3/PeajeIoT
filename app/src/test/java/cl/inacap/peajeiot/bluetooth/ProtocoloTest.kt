package cl.inacap.peajeiot.bluetooth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Tests del protocolo. Los valores esperados de checksum y djb2 se
// obtuvieron compilando con gcc las MISMAS funciones en C de PeajeBT.ino
// (calcularChecksum y djb2). Si estos tests pasan, la app y el Arduino
// calculan exactamente lo mismo.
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

    // ---------------- djb2 y reto-respuesta ----------------

    @Test
    fun djb2CoincideConElArduino() {
        assertEquals("00001505", Protocolo.djb2(""))       // 5381 en hex
        assertEquals("0002B606", Protocolo.djb2("a"))      // 5381 * 33 + 97
        assertEquals("B84C9834", Protocolo.djb2("Peaje2026"))
        assertEquals("57F161B3", Protocolo.djb2("12345Peaje2026"))
        assertEquals("C8CCAC33", Protocolo.djb2("54321Peaje2026"))
        assertEquals("2E3A7051", Protocolo.djb2("99999Peaje2026"))
        assertEquals("FCB18BE5", Protocolo.djb2("10000Peaje2026"))
    }

    @Test
    fun respuestaRetoJuntaRetoYClave() {
        assertEquals("57F161B3", Protocolo.respuestaReto("12345", "Peaje2026"))
        // Otra clave da otra respuesta: sin la clave no se puede responder
        assertTrue(Protocolo.respuestaReto("12345", "OtraClave") != "57F161B3")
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
