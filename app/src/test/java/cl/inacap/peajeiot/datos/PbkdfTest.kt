package cl.inacap.peajeiot.datos

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

// Comprueba que nuestro PBKDF2 (hecho con HMAC-SHA256 para soportar Android 7)
// da exactamente lo mismo que el "PBKDF2WithHmacSHA256" que trae Java.
class PbkdfTest {

    private fun pbkdf2DeJava(contrasena: String, sal: ByteArray, iteraciones: Int): ByteArray {
        val especificacion = PBEKeySpec(contrasena.toCharArray(), sal, iteraciones, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(especificacion).encoded
    }

    @Test
    fun coincideConJavaConUnaIteracion() {
        val sal = "salt".toByteArray()
        assertArrayEquals(pbkdf2DeJava("passwd", sal, 1), Seguridad.pbkdf2("passwd", sal, 1))
    }

    @Test
    fun coincideConJavaConLas10000IteracionesDeLaApp() {
        val sal = ByteArray(16) { it.toByte() }
        assertArrayEquals(
            pbkdf2DeJava("Portero2026", sal, Seguridad.ITERACIONES),
            Seguridad.pbkdf2("Portero2026", sal, Seguridad.ITERACIONES)
        )
    }

    @Test
    fun vectorConocidoDelRfc7914() {
        // RFC 7914, seccion 11: PBKDF2-HMAC-SHA256("passwd", "salt", 1), primeros 32 bytes
        val esperado = "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc"
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertArrayEquals(esperado, Seguridad.pbkdf2("passwd", "salt".toByteArray(), 1))
    }
}
