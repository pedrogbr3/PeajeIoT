package cl.inacap.peajeiot.bluetooth

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// ============================================================
// PROTOCOLO DE COMUNICACION CON EL ARDUINO
// ============================================================
// Todo lo que viaja por Bluetooth es texto, una linea por mensaje:
//     CUERPO*CS\n
// CS = XOR de todos los bytes del cuerpo en 2 digitos hex (como NMEA).
// Las mismas funciones estan escritas en C en PeajeBT.ino; los tests
// (ProtocoloTest) comprueban que las dos versiones den lo mismo.

// Un evento que informa el Arduino: EVENTO:<id>,<seg>,<TIPO>[,<uid>] (o LOG:...)
data class EventoPeaje(
    val idArduino: Int,     // correlativo desde que se encendio el Arduino
    val segundo: Long,      // segundos desde que se encendio el Arduino
    val tipo: String,       // ACCESO_OK, DENEGADO, ABIERTA, ...
    val uid: String?        // tarjeta YA enmascarada (**:**:3D:02) o null
)

// Respuesta a ESTADO: ESTADO:<estado>,<bloqueado 0/1>,<fija 0/1>
data class EstadoPeaje(
    val estado: String,     // ESPERANDO, DENEGADO, LLAMANDO o ABIERTA
    val bloqueado: Boolean,
    val fija: Boolean
)

object Protocolo {

    const val LARGO_MAXIMO_LINEA = 64   // la app descarta lineas mas largas

    // Tipos de evento validos (si llega otro, la linea se ignora)
    val TIPOS_EVENTO = listOf(
        "ACCESO_OK", "DENEGADO", "LLAMANDO", "ABIERTA",
        "CERRADA", "MANUAL", "BLOQUEADO", "DESBLOQUEADO",
        "APP_BLOQUEADA", "APP_DESBLOQUEADA"      // EVA4: bloqueo del control por app
    )

    // Comandos que solo puede mandar un ADMIN
    val COMANDOS_ADMIN = listOf("FIJA", "BLOQUEAR", "DESBLOQUEAR")

    // ---------------- Checksum ----------------

    // XOR de todos los bytes del texto (resultado entre 0 y 255)
    fun checksum(texto: String): Int {
        var resultado = 0
        for (b in texto.toByteArray(Charsets.US_ASCII)) {
            resultado = resultado xor (b.toInt() and 0xFF)
        }
        return resultado
    }

    // "PING" -> "PING*10\n"
    fun armarTrama(cuerpo: String): String {
        return cuerpo + "*" + "%02X".format(checksum(cuerpo)) + "\n"
    }

    // Revisa una linea recibida (sin el \n). Devuelve el cuerpo si esta bien,
    // o null si hay que descartarla: muy larga, con caracteres raros,
    // sin "*CS" o con el checksum malo.
    fun validarTrama(linea: String): String? {
        if (linea.length > LARGO_MAXIMO_LINEA) return null
        for (c in linea) {
            if (c.code < 32 || c.code > 126) return null   // solo ASCII imprimible
        }
        val asterisco = linea.lastIndexOf('*')
        if (asterisco < 0 || linea.length - asterisco != 3) return null

        val cuerpo = linea.substring(0, asterisco)
        val csRecibido = linea.substring(asterisco + 1).toIntOrNull(16) ?: return null
        return if (csRecibido == checksum(cuerpo)) cuerpo else null
    }

    // ---------------- Autenticacion ----------------

    // EVA4: HMAC-SHA256 en vez de djb2 (djb2 no es criptografico: con un
    // par reto/respuesta capturado se podia probar claves muy rapido).
    // HMAC = hash con clave (RFC 2104). Se usa el de Java, igual al de la
    // libreria Crypto del Arduino (lo comprueban los tests con el RFC 4231).
    const val LARGO_RESPUESTA = 32      // digitos hex que se envian (128 bits)

    fun hmacSha256(clave: ByteArray, mensaje: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(clave, "HmacSHA256"))
        return mac.doFinal(mensaje)
    }

    // Bytes -> texto hex en mayusculas (como el "%02X" del Arduino)
    fun aHex(bytes: ByteArray): String {
        return bytes.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
    }

    // Respuesta al reto: primeros 32 digitos hex de HMAC-SHA256(clave, reto).
    // La clave nunca se envia. Cortar a 128 bits lo permite el RFC 2104
    // (minimo 80) y asi "AUTH:" + 32 cabe en los 40 caracteres del protocolo.
    fun respuestaReto(reto: String, clave: String): String {
        val hmac = hmacSha256(clave.toByteArray(Charsets.US_ASCII), reto.toByteArray(Charsets.US_ASCII))
        return aHex(hmac).substring(0, LARGO_RESPUESTA)
    }

    // El reto del Arduino son 8 digitos hex. Si llega otra cosa no se responde.
    fun retoValido(reto: String): Boolean {
        return reto.length == 8 && reto.all { it in '0'..'9' || it in 'A'..'F' }
    }

    // ---------------- Lectura de mensajes ----------------

    // "EVENTO:3,125,ACCESO_OK,39:EF:3D:02" o "LOG:..." -> EventoPeaje (o null si no se entiende)
    fun parsearEvento(cuerpo: String): EventoPeaje? {
        val datos = when {
            cuerpo.startsWith("EVENTO:") -> cuerpo.removePrefix("EVENTO:")
            cuerpo.startsWith("LOG:") -> cuerpo.removePrefix("LOG:")
            else -> return null
        }
        val partes = datos.split(",")
        if (partes.size < 3) return null

        val id = partes[0].toIntOrNull() ?: return null
        val segundo = partes[1].toLongOrNull() ?: return null
        val tipo = partes[2]
        if (tipo !in TIPOS_EVENTO) return null

        // La tarjeta se enmascara apenas llega: nunca se guarda completa
        val uid = if (partes.size >= 4) enmascararUid(partes[3]) else null
        return EventoPeaje(id, segundo, tipo, uid)
    }

    // "ESTADO:ABIERTA,0,1" -> EstadoPeaje
    fun parsearEstado(cuerpo: String): EstadoPeaje? {
        if (!cuerpo.startsWith("ESTADO:")) return null
        val partes = cuerpo.removePrefix("ESTADO:").split(",")
        if (partes.size != 3) return null
        if (partes[0] !in listOf("ESPERANDO", "DENEGADO", "LLAMANDO", "ABIERTA")) return null
        return EstadoPeaje(partes[0], partes[1] == "1", partes[2] == "1")
    }

    // "SENSOR:DIST=25" -> 25
    fun parsearSensor(cuerpo: String): Int? {
        if (!cuerpo.startsWith("SENSOR:DIST=")) return null
        return cuerpo.removePrefix("SENSOR:DIST=").toIntOrNull()
    }

    // Privacidad: "39:EF:3D:02" -> "**:**:3D:02" (solo se ven los 2 ultimos bytes)
    fun enmascararUid(uid: String): String {
        val partes = uid.trim().split(":", " ").filter { it.isNotEmpty() }
        if (partes.size <= 2) return "**:**"
        val ocultos = List(partes.size - 2) { "**" }
        return (ocultos + partes.takeLast(2)).joinToString(":")
    }

    // ---------------- Cola de comandos sin conexion ----------------

    const val VIDA_COMANDO_CRITICO = 60_000L        // ABRIR y FIJA: 60 s
    const val VIDA_COMANDO_NORMAL = 10 * 60_000L    // el resto: 10 minutos

    // Regla de seguridad: no se debe abrir una barrera 10 minutos despues
    // de haber apretado el boton, por eso ABRIR y FIJA caducan antes.
    fun tiempoDeVida(comando: String): Long {
        return if (comando == "ABRIR" || comando == "FIJA") VIDA_COMANDO_CRITICO else VIDA_COMANDO_NORMAL
    }

    fun comandoVencido(comando: String, creadoMs: Long, ahoraMs: Long): Boolean {
        return ahoraMs - creadoMs > tiempoDeVida(comando)
    }
}
