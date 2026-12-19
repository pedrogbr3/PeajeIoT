package cl.inacap.peajeiot.datos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

// EVA4: tests del bloqueo definitivo y del codigo de recuperacion
class ReglasCuentaTest {

    // ---------------- Bloqueo definitivo ----------------

    @Test
    fun loginCorrectoEntra() {
        assertEquals(ResultadoLogin.OK, ReglasCuenta.evaluarLogin(false, true, 0))
        assertEquals(ResultadoLogin.OK, ReglasCuenta.evaluarLogin(false, true, 2))   // aun con 2 fallos previos
    }

    @Test
    fun primerosDosErroresNoBloquean() {
        assertEquals(ResultadoLogin.INCORRECTO, ReglasCuenta.evaluarLogin(false, false, 0))
        assertEquals(ResultadoLogin.INCORRECTO, ReglasCuenta.evaluarLogin(false, false, 1))
    }

    @Test
    fun tercerErrorBloquea() {
        assertEquals(ResultadoLogin.RECIEN_BLOQUEADA, ReglasCuenta.evaluarLogin(false, false, 2))
    }

    @Test
    fun cuentaBloqueadaNoEntraNiConLaContrasenaCorrecta() {
        // El bloqueo es definitivo: no vence con el tiempo
        assertEquals(ResultadoLogin.YA_BLOQUEADA, ReglasCuenta.evaluarLogin(true, true, 0))
        assertEquals(ResultadoLogin.YA_BLOQUEADA, ReglasCuenta.evaluarLogin(true, false, 3))
    }

    @Test
    fun secuenciaCompletaDeTresErrores() {
        // Simula lo que hace el ViewModel con la BD: intentos y bloqueado guardados
        var intentos = 0
        var bloqueado = false
        repeat(3) {
            val r = ReglasCuenta.evaluarLogin(bloqueado, false, intentos)
            intentos++
            if (r == ResultadoLogin.RECIEN_BLOQUEADA) bloqueado = true
        }
        assertTrue(bloqueado)
        assertEquals(ResultadoLogin.YA_BLOQUEADA, ReglasCuenta.evaluarLogin(bloqueado, true, intentos))
    }

    @Test
    fun mensajesDelLogin() {
        assertEquals(
            "Usuario o contraseña incorrectos (intento 1 de 3)",
            ReglasCuenta.mensajeLogin(ResultadoLogin.INCORRECTO, 1)
        )
        assertEquals(
            "Cuenta bloqueada: pida al administrador que la desbloquee",
            ReglasCuenta.mensajeLogin(ResultadoLogin.YA_BLOQUEADA, 0)
        )
    }

    @Test
    fun validarContrasena() {
        assertNull(ReglasCuenta.validarContrasena("Portero2026", "Portero2026"))
        assertNotNull(ReglasCuenta.validarContrasena("abc", "abc"))              // muy corta
        assertNotNull(ReglasCuenta.validarContrasena("Portero2026", "Portero2027"))
    }

    // ---------------- Codigo de recuperacion ----------------

    @Test
    fun codigoTiene12CaracteresSinAmbiguos() {
        repeat(200) {
            val codigo = ReglasCuenta.generarCodigo()
            assertEquals(12, codigo.length)
            for (c in codigo) {
                assertTrue("caracter no permitido: $c", c in ReglasCuenta.ALFABETO_CODIGO)
            }
        }
        // Ninguno de los que se confunden al leer
        for (c in "0O1IL") assertTrue(c !in ReglasCuenta.ALFABETO_CODIGO)
    }

    @Test
    fun codigosDistintosCadaVez() {
        val azar = SecureRandom()
        val codigos = List(100) { ReglasCuenta.generarCodigo(azar) }.toSet()
        assertEquals(100, codigos.size)
    }

    @Test
    fun formatoYNormalizacionDelCodigo() {
        assertEquals("ABCD-EFGH-JKMN", ReglasCuenta.formatearCodigo("ABCDEFGHJKMN"))
        // Lo que escribe la persona (guiones, espacios, minusculas) vuelve al codigo original
        assertEquals("ABCDEFGHJKMN", ReglasCuenta.normalizarCodigo("abcd-efgh jkmn"))
        assertNotEquals("ABCDEFGHJKMN", ReglasCuenta.normalizarCodigo("ABCD-EFGH-JKMP"))
    }
}
