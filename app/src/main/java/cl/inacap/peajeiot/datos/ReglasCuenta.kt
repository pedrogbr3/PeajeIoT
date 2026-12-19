package cl.inacap.peajeiot.datos

import java.security.SecureRandom

// ============================================================
// REGLAS DE LAS CUENTAS (EVA4)
// ============================================================
// Logica "pura" (sin Android ni base de datos) del bloqueo definitivo y
// del codigo de recuperacion. Al no depender de Android se puede probar
// con tests JVM normales (ver ReglasCuentaTest).

// Que paso en un intento de login
enum class ResultadoLogin { OK, INCORRECTO, RECIEN_BLOQUEADA, YA_BLOQUEADA }

object ReglasCuenta {

    const val MAX_INTENTOS = 3

    // Letras y numeros SIN los que se confunden al leer o dictar:
    // 0/O, 1/I/L. Quedan 31 simbolos.
    const val ALFABETO_CODIGO = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    const val LARGO_CODIGO = 12      // 31^12 = unos 7,9 x 10^17 combinaciones (59 bits)

    // Decide el resultado de un login de un usuario que SI existe.
    // intentosPrevios = intentos fallidos seguidos guardados en la BD.
    fun evaluarLogin(bloqueado: Boolean, contrasenaCorrecta: Boolean, intentosPrevios: Int): ResultadoLogin {
        if (bloqueado) return ResultadoLogin.YA_BLOQUEADA      // ni se revisa la contrasena
        if (contrasenaCorrecta) return ResultadoLogin.OK
        return if (intentosPrevios + 1 >= MAX_INTENTOS) ResultadoLogin.RECIEN_BLOQUEADA else ResultadoLogin.INCORRECTO
    }

    // Mensaje que ve la persona en el login
    fun mensajeLogin(resultado: ResultadoLogin, intento: Int): String {
        return when (resultado) {
            ResultadoLogin.OK -> ""
            ResultadoLogin.INCORRECTO -> "Usuario o contraseña incorrectos (intento $intento de $MAX_INTENTOS)"
            ResultadoLogin.RECIEN_BLOQUEADA,
            ResultadoLogin.YA_BLOQUEADA -> "Cuenta bloqueada: pida al administrador que la desbloquee"
        }
    }

    // Mismas reglas para crear, restablecer o recuperar una contrasena.
    // Devuelve null si esta bien, o el mensaje de error.
    fun validarContrasena(contrasena: String, repetir: String): String? {
        if (contrasena.length < 6) return "La contraseña debe tener al menos 6 caracteres"
        if (contrasena != repetir) return "Las contraseñas no coinciden"
        return null
    }

    // Codigo de recuperacion al azar con SecureRandom (generador criptografico,
    // no Random comun que se puede predecir).
    fun generarCodigo(azar: SecureRandom = SecureRandom()): String {
        val codigo = StringBuilder()
        repeat(LARGO_CODIGO) {
            codigo.append(ALFABETO_CODIGO[azar.nextInt(ALFABETO_CODIGO.length)])
        }
        return codigo.toString()
    }

    // Para mostrarlo mas facil de copiar: "ABCD-EFGH-JKMN"
    fun formatearCodigo(codigo: String): String = codigo.chunked(4).joinToString("-")

    // Lo que escribe la persona: se aceptan guiones, espacios y minusculas
    fun normalizarCodigo(texto: String): String {
        return texto.uppercase().filter { it != '-' && it != ' ' }
    }
}
