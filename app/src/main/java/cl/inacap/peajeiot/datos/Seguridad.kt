package cl.inacap.peajeiot.datos

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// ============================================================
// SEGURIDAD: CONTRASENAS Y CLAVE DEL PEAJE
// ============================================================
//
// 1) Contrasenas de los usuarios: NUNCA se guardan en texto plano.
//    Se guarda hash = PBKDF2(contrasena, sal) y la sal.
//    - La sal (16 bytes al azar, distinta por usuario) hace que dos personas
//      con la misma contrasena tengan hashes distintos.
//    - Las 10.000 iteraciones hacen lento probar millones de contrasenas.
//
// 2) Clave del peaje (la misma de secreto.h en el Arduino): se necesita
//    "en claro" para responder el reto, asi que no puede ser un hash.
//    Se cifra con AES-GCM usando una llave que vive en el Android Keystore:
//    esa llave nunca sale del hardware seguro del telefono.

object Seguridad {

    const val ITERACIONES = 10_000
    private const val ALIAS_LLAVE = "llave_clave_peaje"
    private const val PREFERENCIAS = "peaje_prefs"
    private const val CAMPO_CLAVE = "clave_peaje_cifrada"

    // ---------------- Contrasenas ----------------

    fun generarSal(): String {
        val sal = ByteArray(16)
        SecureRandom().nextBytes(sal)
        return Base64.encodeToString(sal, Base64.NO_WRAP)
    }

    fun calcularHash(contrasena: String, salBase64: String): String {
        val sal = Base64.decode(salBase64, Base64.NO_WRAP)
        val hash = pbkdf2(contrasena, sal, ITERACIONES)
        return Base64.encodeToString(hash, Base64.NO_WRAP)
    }

    // PBKDF2 con HMAC-SHA256 (RFC 8018), para una salida de 32 bytes.
    // Android trae "PBKDF2WithHmacSHA256" recien desde Android 8 (API 26) y la
    // app soporta desde Android 7 (API 24), por eso se arma con HMAC-SHA256,
    // que existe en todas las versiones. El test PbkdfTest comprueba que da
    // lo mismo que la version de Java.
    //   U1 = HMAC(contrasena, sal + 00 00 00 01)
    //   U2 = HMAC(contrasena, U1) ... hasta U10000
    //   resultado = U1 xor U2 xor ... xor U10000
    fun pbkdf2(contrasena: String, sal: ByteArray, iteraciones: Int): ByteArray {
        val hmac = Mac.getInstance("HmacSHA256")
        hmac.init(SecretKeySpec(contrasena.toByteArray(Charsets.UTF_8), "HmacSHA256"))

        var u = hmac.doFinal(sal + byteArrayOf(0, 0, 0, 1))
        val resultado = u.copyOf()
        for (i in 2..iteraciones) {
            u = hmac.doFinal(u)
            for (j in resultado.indices) {
                resultado[j] = (resultado[j].toInt() xor u[j].toInt()).toByte()
            }
        }
        return resultado
    }

    // Compara el hash guardado con el de la contrasena escrita.
    // MessageDigest.isEqual tarda lo mismo aunque difieran al principio
    // (asi no se puede adivinar por el tiempo de respuesta).
    fun verificarContrasena(contrasena: String, usuario: Usuario): Boolean {
        return verificarHash(contrasena, usuario.hash, usuario.sal)
    }

    // EVA4: lo mismo sirve para el codigo de recuperacion (se guarda igual
    // que una contrasena: hash PBKDF2 + sal propia)
    fun verificarHash(texto: String, hashGuardado: String, salBase64: String): Boolean {
        val calculado = calcularHash(texto, salBase64)
        return MessageDigest.isEqual(calculado.toByteArray(), hashGuardado.toByteArray())
    }

    // ---------------- Clave del peaje (Keystore) ----------------

    // Busca la llave AES en el Keystore; si no existe, la crea
    private fun obtenerLlave(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore")
        keyStore.load(null)
        val existente = keyStore.getKey(ALIAS_LLAVE, null)
        if (existente is SecretKey) return existente

        val generador = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generador.init(
            KeyGenParameterSpec.Builder(
                ALIAS_LLAVE,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generador.generateKey()
    }

    // Cifra la clave y la guarda como "iv:cifrado" (Base64) en SharedPreferences
    fun guardarClavePeaje(context: Context, clave: String) {
        val cifrador = Cipher.getInstance("AES/GCM/NoPadding")
        cifrador.init(Cipher.ENCRYPT_MODE, obtenerLlave())   // el Keystore genera el IV
        val cifrado = cifrador.doFinal(clave.toByteArray(Charsets.UTF_8))
        val texto = Base64.encodeToString(cifrador.iv, Base64.NO_WRAP) + ":" +
                Base64.encodeToString(cifrado, Base64.NO_WRAP)
        context.getSharedPreferences(PREFERENCIAS, Context.MODE_PRIVATE).edit {
            putString(CAMPO_CLAVE, texto)
        }
    }

    // Devuelve la clave descifrada, o null si todavia no se configuro
    fun leerClavePeaje(context: Context): String? {
        val texto = context.getSharedPreferences(PREFERENCIAS, Context.MODE_PRIVATE)
            .getString(CAMPO_CLAVE, null) ?: return null
        val partes = texto.split(":")
        if (partes.size != 2) return null
        return try {
            val iv = Base64.decode(partes[0], Base64.NO_WRAP)
            val cifrado = Base64.decode(partes[1], Base64.NO_WRAP)
            val cifrador = Cipher.getInstance("AES/GCM/NoPadding")
            cifrador.init(Cipher.DECRYPT_MODE, obtenerLlave(), GCMParameterSpec(128, iv))
            String(cifrador.doFinal(cifrado), Charsets.UTF_8)
        } catch (e: Exception) {
            null    // la llave cambio o el dato esta danado: hay que configurarla de nuevo
        }
    }
}
