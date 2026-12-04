package cl.inacap.peajeiot.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.util.UUID

// ============================================================
// CONEXION BLUETOOTH CLASICO (perfil SPP sobre RFCOMM)
// ============================================================
// Esta clase solo sabe abrir el "cable virtual" con el HC-05, mandar
// lineas y recibir lineas. No sabe nada de barreras ni de usuarios:
// eso lo decide el PeajeViewModel.
//
// Todo lo que bloquea (conectar, leer, escribir) se hace en
// Dispatchers.IO para no congelar la pantalla. Las lineas recibidas
// se entregan en el hilo principal (Dispatchers.Main).
//
// Los permisos (BLUETOOTH_CONNECT) se revisan en PantallaConexion antes
// de llegar aqui; por eso se usa @SuppressLint("MissingPermission").

class ConexionBluetooth(
    private val alcance: CoroutineScope,               // viewModelScope
    private val alRecibirLinea: (String) -> Unit,      // cuerpo ya validado
    private val alPerderConexion: () -> Unit           // se corto la lectura
) {

    companion object {
        // UUID estandar del perfil SPP (Serial Port Profile): el HC-05 lo usa
        val UUID_SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        const val TIMEOUT_CONEXION = 8_000L
    }

    @Volatile private var socket: BluetoothSocket? = null   // se usa desde dos hilos
    private var salida: OutputStream? = null
    private var trabajoLectura: Job? = null

    val estaConectado: Boolean
        get() = socket?.isConnected == true

    // Abre la conexion. Devuelve true si se conecto antes de 8 segundos.
    @SuppressLint("MissingPermission")
    suspend fun conectar(dispositivo: BluetoothDevice): Boolean = withContext(Dispatchers.IO) {
        cerrar()
        // Primero el socket seguro (usa el emparejamiento). Algunos HC-05
        // clones lo rechazan, asi que si falla se prueba el socket inseguro.
        if (intentar { dispositivo.createRfcommSocketToServiceRecord(UUID_SPP) }) return@withContext true
        intentar { dispositivo.createInsecureRfcommSocketToServiceRecord(UUID_SPP) }
    }

    // Crea el socket con la funcion recibida y trata de conectarlo
    @SuppressLint("MissingPermission")
    private suspend fun intentar(crearSocket: () -> BluetoothSocket): Boolean = withContext(Dispatchers.IO) {
        val nuevo = try {
            crearSocket()
        } catch (e: Exception) {          // IOException o SecurityException (sin permiso)
            return@withContext false
        }

        // socket.connect() se queda esperando y no tiene timeout propio.
        // Truco: un temporizador cierra el socket a los 8 s y eso hace
        // que connect() termine con una IOException.
        val temporizador = alcance.launch(Dispatchers.IO) {
            delay(TIMEOUT_CONEXION)
            try { nuevo.close() } catch (e: IOException) { }
        }

        try {
            nuevo.connect()
            temporizador.cancel()
            socket = nuevo
            salida = nuevo.outputStream
            empezarLectura(nuevo)
            true
        } catch (e: Exception) {          // no respondio, timeout o sin permiso
            temporizador.cancel()
            try { nuevo.close() } catch (e2: IOException) { }
            false
        }
    }

    // Manda un comando con su checksum. Devuelve false si fallo.
    suspend fun enviar(cuerpo: String): Boolean = withContext(Dispatchers.IO) {
        val flujo = salida ?: return@withContext false
        try {
            flujo.write(Protocolo.armarTrama(cuerpo).toByteArray(Charsets.US_ASCII))
            flujo.flush()
            true
        } catch (e: IOException) {
            false
        }
    }

    // Lee byte por byte y arma lineas. Cada linea completa se valida con
    // el Protocolo; si no sirve (checksum malo, muy larga, etc.) se descarta.
    private fun empezarLectura(propio: BluetoothSocket) {
        trabajoLectura = alcance.launch(Dispatchers.IO) {
            val entrada = propio.inputStream
            val linea = StringBuilder()
            var demasiadoLarga = false
            try {
                while (isActive) {
                    val dato = entrada.read()          // espera hasta que llegue algo
                    if (dato == -1) break              // el otro lado cerro
                    val c = dato.toChar()
                    if (c == '\n' || c == '\r') {
                        if (linea.isNotEmpty() && !demasiadoLarga) {
                            val cuerpo = Protocolo.validarTrama(linea.toString())
                            if (cuerpo != null) {
                                withContext(Dispatchers.Main) { alRecibirLinea(cuerpo) }
                            }
                        }
                        linea.clear()
                        demasiadoLarga = false
                    } else if (linea.length < Protocolo.LARGO_MAXIMO_LINEA) {
                        linea.append(c)
                    } else {
                        demasiadoLarga = true          // se descarta hasta el proximo \n
                    }
                }
            } catch (e: IOException) {
                // Se corto la conexion (fuera de alcance, Arduino apagado, etc.)
            }
            // Si nadie llamo a cerrar() (el socket sigue siendo este),
            // la conexion se perdio sola
            if (socket === propio) {
                withContext(Dispatchers.Main) { alPerderConexion() }
            }
        }
    }

    // Cierra todo. Se puede llamar varias veces sin problema.
    fun cerrar() {
        val anterior = socket
        socket = null
        salida = null
        trabajoLectura?.cancel()
        trabajoLectura = null
        try { anterior?.close() } catch (e: IOException) { }
    }
}
