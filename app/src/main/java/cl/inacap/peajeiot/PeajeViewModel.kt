package cl.inacap.peajeiot

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cl.inacap.peajeiot.bluetooth.ConexionBluetooth
import cl.inacap.peajeiot.bluetooth.EventoPeaje
import cl.inacap.peajeiot.bluetooth.Protocolo
import cl.inacap.peajeiot.datos.BaseDatos
import cl.inacap.peajeiot.datos.EventoGuardado
import cl.inacap.peajeiot.datos.Seguridad
import cl.inacap.peajeiot.datos.Usuario
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

// ============================================================
// VIEWMODEL DE LA APP
// ============================================================
// Guarda el estado que muestran las pantallas (usuario, conexion, barrera,
// sensor, eventos) y tiene la logica: login, registro, conexion segura,
// heartbeat, reconexion y cola de comandos sin conexion.
// Sobrevive a la rotacion de pantalla (por eso la conexion vive aqui y no
// en una pantalla).

enum class EstadoConexion { DESCONECTADO, CONECTANDO, AUTENTICANDO, CONECTADO, RECONECTANDO }

// Resultado de un intento de conexion
enum class ResultadoConexion { OK, SIN_RESPUESTA, CLAVE_INCORRECTA, BLOQUEADO, SIN_CLAVE }

data class DispositivoBt(val nombre: String, val direccion: String)

class PeajeViewModel(application: Application) : AndroidViewModel(application) {

    private val contexto = application
    private val baseDatos = BaseDatos(application)
    private val conexion = ConexionBluetooth(viewModelScope, ::procesarLinea, ::alPerderConexion)

    // ---------------- Estado que observa la interfaz ----------------
    // mutableStateOf: cuando cambia el valor, Compose redibuja la pantalla sola

    var usuarioActual by mutableStateOf<Usuario?>(null)
        private set
    var hayUsuarios by mutableStateOf(baseDatos.contarUsuarios() > 0)
        private set
    var mensajeLogin by mutableStateOf("")
        private set

    var bluetoothActivo by mutableStateOf(false)
        private set
    val dispositivos = mutableStateListOf<DispositivoBt>()

    var estadoConexion by mutableStateOf(EstadoConexion.DESCONECTADO)
        private set
    var textoConexion by mutableStateOf("Desconectado")
        private set
    var nombreDispositivo by mutableStateOf("")
        private set

    var estadoBarrera by mutableStateOf("")        // "" = todavia no se sabe
        private set
    var bloqueado by mutableStateOf(false)
        private set
    var fija by mutableStateOf(false)
        private set
    var distancia by mutableStateOf<Int?>(null)    // null = sin lectura
        private set

    var pendientes by mutableIntStateOf(baseDatos.contarPendientes())
        private set
    val eventosRecientes = mutableStateListOf<EventoGuardado>()

    var aviso by mutableStateOf("")                // mensaje corto (Snackbar)
        private set

    // ---------------- Variables internas ----------------

    private var intentosLogin = 0
    private var bloqueoLoginHasta = 0L

    private var direccionActual: String? = null    // HC-05 elegido
    private var ultimaRespuesta = 0L               // hora del ultimo mensaje valido
    private var reconectarAlVolver = false

    private var trabajoConexion: Job? = null       // conectar o reconectar
    private var trabajoLatido: Job? = null         // PING cada 5 s
    private var trabajoSensor: Job? = null         // SENSOR cada 3 s (solo Panel)

    // El HC-05 con SoftwareSerial no puede recibir mientras transmite, asi que
    // se manda UN comando a la vez y se espera su respuesta antes del siguiente.
    private val turno = Mutex()
    private var respuestaEsperada: CompletableDeferred<String>? = null
    private var prefijosEsperados: List<String> = emptyList()

    init {
        recargarEventos()
    }

    // ============================================================
    // LOGIN Y USUARIOS
    // ============================================================

    fun iniciarSesion(usuario: String, contrasena: String): Boolean {
        val ahora = System.currentTimeMillis()
        if (ahora < bloqueoLoginHasta) {
            val faltan = (bloqueoLoginHasta - ahora) / 1000 + 1
            mensajeLogin = "Demasiados intentos. Espere $faltan s"
            return false
        }

        val encontrado = baseDatos.buscarUsuario(usuario.trim())
        val correcto = encontrado != null && contrasena.isNotEmpty() &&
                Seguridad.verificarContrasena(contrasena, encontrado)

        if (correcto) {
            intentosLogin = 0
            mensajeLogin = ""
            usuarioActual = encontrado
            return true
        }

        // No se dice si fallo el usuario o la contrasena (no dar pistas)
        intentosLogin++
        if (intentosLogin >= 3) {
            intentosLogin = 0
            bloqueoLoginHasta = ahora + 30_000
            mensajeLogin = "3 intentos fallidos: login bloqueado por 30 s"
        } else {
            mensajeLogin = "Usuario o contraseña incorrectos (intento $intentosLogin de 3)"
        }
        return false
    }

    // Crea un usuario. El primero del telefono es ADMIN (y configura la clave
    // del peaje); los siguientes los crea el ADMIN y son PORTERO.
    // Devuelve null si salio bien, o el mensaje de error.
    fun registrarUsuario(usuario: String, contrasena: String, repetir: String, clavePeaje: String): String? {
        val esPrimero = !hayUsuarios
        if (!esPrimero && usuarioActual?.esAdmin != true) return "Solo un administrador puede crear usuarios"

        val nombre = usuario.trim()
        if (nombre.length < 3 || nombre.length > 20 || !nombre.all { it.isLetterOrDigit() }) {
            return "El usuario debe tener de 3 a 20 letras o números"
        }
        if (contrasena.length < 6) return "La contraseña debe tener al menos 6 caracteres"
        if (contrasena != repetir) return "Las contraseñas no coinciden"
        if (esPrimero) {
            val error = validarClavePeaje(clavePeaje)
            if (error != null) return error
        }

        val sal = Seguridad.generarSal()
        val hash = Seguridad.calcularHash(contrasena, sal)
        val rol = if (esPrimero) BaseDatos.ROL_ADMIN else BaseDatos.ROL_PORTERO
        if (!baseDatos.crearUsuario(nombre, hash, sal, rol)) return "Ese usuario ya existe"

        if (esPrimero) Seguridad.guardarClavePeaje(contexto, clavePeaje)
        hayUsuarios = true
        return null
    }

    fun listarUsuarios(): List<Usuario> = baseDatos.listarUsuarios()

    // Solo ADMIN. Devuelve null si salio bien, o el mensaje de error.
    fun cambiarClavePeaje(clave: String): String? {
        if (usuarioActual?.esAdmin != true) return "Solo un administrador puede cambiar la clave"
        val error = validarClavePeaje(clave)
        if (error != null) return error
        Seguridad.guardarClavePeaje(contexto, clave)
        return null
    }

    // La clave se junta con el reto en un arreglo de 32 bytes en el Arduino:
    // por eso maximo 20 caracteres y solo ASCII imprimible.
    private fun validarClavePeaje(clave: String): String? {
        if (clave.length < 4 || clave.length > 20) return "La clave del peaje debe tener de 4 a 20 caracteres"
        if (!clave.all { it.code in 33..126 }) return "La clave del peaje solo puede tener letras, números y símbolos (sin espacios ni tildes)"
        return null
    }

    fun cerrarSesion() {
        desconectar()
        usuarioActual = null
    }

    // ============================================================
    // BLUETOOTH: ADAPTADOR Y DISPOSITIVOS EMPAREJADOS
    // ============================================================

    private fun adaptador(): BluetoothAdapter? {
        val manager = contexto.getSystemService(BluetoothManager::class.java)
        return manager?.adapter
    }

    fun tieneBluetooth(): Boolean = adaptador() != null

    fun actualizarBluetooth() {
        bluetoothActivo = adaptador()?.isEnabled == true
    }

    // Solo se usan los dispositivos YA emparejados: no hay escaneo,
    // asi no se necesita permiso de ubicacion y se ahorra bateria.
    @SuppressLint("MissingPermission")   // PantallaConexion pide el permiso antes
    fun cargarEmparejados() {
        actualizarBluetooth()
        dispositivos.clear()
        try {
            val emparejados = adaptador()?.bondedDevices ?: emptySet()
            for (d in emparejados) {
                dispositivos.add(DispositivoBt(d.name ?: "Sin nombre", d.address))
            }
        } catch (e: SecurityException) {
            mostrarAviso("Falta el permiso de Bluetooth")
        }
    }

    // ============================================================
    // CONEXION, AUTENTICACION Y RECONEXION
    // ============================================================

    fun conectar(dispositivo: DispositivoBt) {
        trabajoConexion?.cancel()
        detenerLatido()
        direccionActual = dispositivo.direccion
        nombreDispositivo = dispositivo.nombre
        trabajoConexion = viewModelScope.launch {
            val resultado = conectarYAutenticar()
            if (resultado != ResultadoConexion.OK) {
                cambiarEstado(EstadoConexion.DESCONECTADO, textoResultado(resultado))
            }
        }
    }

    // Recorrido completo: socket -> HOLA -> RETO -> AUTH -> HISTORIAL -> ESTADO -> cola
    private suspend fun conectarYAutenticar(): ResultadoConexion {
        val clave = Seguridad.leerClavePeaje(contexto) ?: return ResultadoConexion.SIN_CLAVE
        val direccion = direccionActual ?: return ResultadoConexion.SIN_RESPUESTA
        val dispositivo = try {
            adaptador()?.getRemoteDevice(direccion)
        } catch (e: IllegalArgumentException) {
            null
        } ?: return ResultadoConexion.SIN_RESPUESTA

        val reconectando = estadoConexion == EstadoConexion.RECONECTANDO
        if (!reconectando) cambiarEstado(EstadoConexion.CONECTANDO, "Conectando con $nombreDispositivo...")
        if (!conexion.conectar(dispositivo)) return ResultadoConexion.SIN_RESPUESTA

        // 1) Pedir un reto. Si el Arduino esta bloqueado responde AUTH:BLOQUEADO
        if (!reconectando) cambiarEstado(EstadoConexion.AUTENTICANDO, "Autenticando...")
        val respuestaHola = pedir("HOLA", listOf("RETO:", "AUTH:"))
        if (respuestaHola == null || !respuestaHola.startsWith("RETO:")) {
            conexion.cerrar()
            return if (respuestaHola == "AUTH:BLOQUEADO") ResultadoConexion.BLOQUEADO else ResultadoConexion.SIN_RESPUESTA
        }

        // 2) Responder el reto con hash(reto + clave). La clave no se envia.
        val reto = respuestaHola.removePrefix("RETO:")
        val respuestaAuth = pedir("AUTH:" + Protocolo.respuestaReto(reto, clave), listOf("AUTH:"))
        if (respuestaAuth != "AUTH:OK") {
            conexion.cerrar()
            return when (respuestaAuth) {
                null -> ResultadoConexion.SIN_RESPUESTA
                "AUTH:BLOQUEADO" -> ResultadoConexion.BLOQUEADO
                else -> ResultadoConexion.CLAVE_INCORRECTA
            }
        }

        // 3) Sesion abierta
        ultimaRespuesta = System.currentTimeMillis()
        cambiarEstado(EstadoConexion.CONECTADO, "Conectado a $nombreDispositivo")
        iniciarLatido()

        // 4) Recuperar lo que paso mientras no habia conexion, el estado y la cola
        pedir("HISTORIAL", listOf("LOG:FIN"))
        pedir("ESTADO", listOf("ESTADO:"))
        enviarPendientes()
        return ResultadoConexion.OK
    }

    private fun textoResultado(resultado: ResultadoConexion): String {
        return when (resultado) {
            ResultadoConexion.OK -> "Conectado"
            ResultadoConexion.SIN_RESPUESTA -> "No se pudo conectar (fuera de alcance o apagado)"
            ResultadoConexion.CLAVE_INCORRECTA -> "Clave del peaje incorrecta"
            ResultadoConexion.BLOQUEADO -> "Peaje bloqueado 30 s por claves erróneas"
            ResultadoConexion.SIN_CLAVE -> "Falta configurar la clave del peaje (Ajustes)"
        }
    }

    // Se llama cuando el heartbeat no recibe respuesta en 12 s o se corta la lectura
    private fun alPerderConexion() {
        if (estadoConexion != EstadoConexion.CONECTADO) return   // ya se esta manejando
        detenerLatido()
        conexion.cerrar()
        iniciarReconexion()
    }

    // Hasta 5 intentos, esperando cada vez mas: 2, 4, 8, 16 y 30 segundos
    private fun iniciarReconexion() {
        trabajoConexion?.cancel()
        trabajoConexion = viewModelScope.launch {
            val esperas = listOf(2, 4, 8, 16, 30)
            for ((i, segundos) in esperas.withIndex()) {
                val intento = i + 1
                cambiarEstado(EstadoConexion.RECONECTANDO, "Reconectando $intento/5 (en $segundos s)...")
                delay(segundos * 1000L)
                cambiarEstado(EstadoConexion.RECONECTANDO, "Reconectando $intento/5...")

                val resultado = conectarYAutenticar()
                if (resultado == ResultadoConexion.OK) return@launch
                if (resultado != ResultadoConexion.SIN_RESPUESTA) {
                    // Clave mala o bloqueo: reintentar no sirve
                    cambiarEstado(EstadoConexion.DESCONECTADO, textoResultado(resultado))
                    return@launch
                }
            }
            cambiarEstado(EstadoConexion.DESCONECTADO, "Se perdió la conexión (5 intentos fallidos)")
        }
    }

    // Desconexion ordenada: CHAO al Arduino y cerrar el socket
    fun desconectar(texto: String = "Desconectado") {
        val estabaConectado = estadoConexion == EstadoConexion.CONECTADO
        trabajoConexion?.cancel()
        detenerLatido()
        cambiarEstado(EstadoConexion.DESCONECTADO, texto)
        viewModelScope.launch {
            if (estabaConectado && conexion.estaConectado) {
                conexion.enviar("CHAO")
                delay(200)               // dar tiempo a que salga antes de cerrar
            }
            conexion.cerrar()
        }
    }

    private fun cambiarEstado(nuevo: EstadoConexion, texto: String) {
        estadoConexion = nuevo
        textoConexion = texto
    }

    // ============================================================
    // ENVIO DE COMANDOS
    // ============================================================

    // Manda un comando y espera la respuesta que empiece con alguno de los
    // prefijos (maximo "espera" ms). Devuelve la respuesta o null.
    private suspend fun pedir(comando: String, prefijos: List<String>, espera: Long = 5_000): String? {
        return turno.withLock {
            val promesa = CompletableDeferred<String>()
            prefijosEsperados = prefijos
            respuestaEsperada = promesa
            val respuesta = if (conexion.enviar(comando)) {
                withTimeoutOrNull(espera) { promesa.await() }
            } else {
                null
            }
            respuestaEsperada = null
            respuesta
        }
    }

    // Boton de la pantalla (ABRIR, CERRAR, FIJA, BLOQUEAR, DESBLOQUEAR, MSG:...)
    fun enviarComando(comando: String) {
        val esComandoAdmin = comando in Protocolo.COMANDOS_ADMIN || comando.startsWith("MSG:")
        if (esComandoAdmin && usuarioActual?.esAdmin != true) {
            mostrarAviso("Solo un administrador puede usar $comando")
            return
        }

        if (estadoConexion != EstadoConexion.CONECTADO) {
            // Sin conexion: queda en la cola y se envia al reconectar
            baseDatos.agregarPendiente(comando)
            pendientes = baseDatos.contarPendientes()
            mostrarAviso("Sin conexión: $comando quedó en cola")
            return
        }

        viewModelScope.launch {
            val respuesta = pedir(comando, listOf("OK:", "ERROR:"))
            when {
                respuesta == null -> mostrarAviso("El peaje no respondió a $comando")
                respuesta.startsWith("OK:") -> {
                    mostrarAviso("${nombreCorto(comando)} confirmado")
                    pedir("ESTADO", listOf("ESTADO:"))     // refrescar la tarjeta de la barrera
                }
                else -> mostrarAviso("El peaje respondió $respuesta")
            }
        }
    }

    private fun nombreCorto(comando: String): String = if (comando.startsWith("MSG:")) "Mensaje" else comando

    // Al reconectar: manda los comandos guardados, salvo los que caducaron
    private suspend fun enviarPendientes() {
        val lista = baseDatos.listarPendientes()
        if (lista.isEmpty()) return
        var enviados = 0
        var caducados = 0
        val ahora = System.currentTimeMillis()
        for (p in lista) {
            baseDatos.borrarPendiente(p.id)
            if (Protocolo.comandoVencido(p.comando, p.creado, ahora)) {
                caducados++         // ej: un ABRIR de hace mas de 60 s ya no se ejecuta
            } else {
                val respuesta = pedir(p.comando, listOf("OK:", "ERROR:"))
                if (respuesta != null && respuesta.startsWith("OK:")) enviados++
            }
        }
        pendientes = baseDatos.contarPendientes()
        mostrarAviso("Cola: $enviados enviados, $caducados caducados")
        if (enviados > 0) pedir("ESTADO", listOf("ESTADO:"))
    }

    // ============================================================
    // HEARTBEAT Y SENSOR
    // ============================================================

    // PING cada 5 s. Si pasan 12 s sin NINGUNA respuesta valida, se declara
    // la conexion perdida y empieza la reconexion.
    private fun iniciarLatido() {
        detenerLatido()
        trabajoLatido = viewModelScope.launch {
            var segundos = 0
            while (isActive) {
                delay(1_000)
                segundos++
                if (System.currentTimeMillis() - ultimaRespuesta > 12_000) {
                    alPerderConexion()
                    return@launch
                }
                if (segundos % 5 == 0) {
                    launch { pedir("PING", listOf("PONG"), 4_000) }
                }
            }
        }
    }

    private fun detenerLatido() {
        trabajoLatido?.cancel()
        trabajoLatido = null
    }

    // Solo mientras el Panel esta a la vista (ver PantallaPanel): SENSOR cada 3 s
    // y ESTADO cada 6 s. Fuera del Panel no se gasta bateria en esto.
    fun iniciarSensor() {
        trabajoSensor?.cancel()
        trabajoSensor = viewModelScope.launch {
            var vuelta = 0
            while (isActive) {
                if (estadoConexion == EstadoConexion.CONECTADO) {
                    pedir("SENSOR", listOf("SENSOR:"), 2_000)
                    vuelta++
                    if (vuelta % 2 == 0) pedir("ESTADO", listOf("ESTADO:"), 2_000)
                }
                delay(3_000)
            }
        }
    }

    fun detenerSensor() {
        trabajoSensor?.cancel()
        trabajoSensor = null
    }

    // ============================================================
    // MENSAJES QUE LLEGAN DEL ARDUINO
    // ============================================================

    // Se llama en el hilo principal con el cuerpo ya validado (checksum OK)
    private fun procesarLinea(cuerpo: String) {
        ultimaRespuesta = System.currentTimeMillis()

        when {
            cuerpo == "LOG:FIN" -> recargarEventos()
            cuerpo.startsWith("EVENTO:") || cuerpo.startsWith("LOG:") -> {
                val evento = Protocolo.parsearEvento(cuerpo)
                if (evento != null) {
                    baseDatos.guardarEvento(evento)        // si ya estaba, se ignora
                    if (cuerpo.startsWith("EVENTO:")) {
                        aplicarEvento(evento)
                        recargarEventos()
                    }
                }
            }
            cuerpo.startsWith("ESTADO:") -> {
                val estado = Protocolo.parsearEstado(cuerpo)
                if (estado != null) {
                    estadoBarrera = estado.estado
                    bloqueado = estado.bloqueado
                    fija = estado.fija
                }
            }
            cuerpo.startsWith("SENSOR:") -> distancia = Protocolo.parsearSensor(cuerpo)
            cuerpo == "ERROR:NO_AUTH" -> alPerderConexion()   // el Arduino cerro la sesion
        }

        // Si alguien esta esperando esta respuesta (ver pedir), se la entregamos
        val promesa = respuestaEsperada
        if (promesa != null && prefijosEsperados.any { cuerpo.startsWith(it) }) {
            promesa.complete(cuerpo)
        }
    }

    // Un evento en vivo tambien cambia la tarjeta de la barrera
    private fun aplicarEvento(evento: EventoPeaje) {
        when (evento.tipo) {
            "ABIERTA" -> estadoBarrera = "ABIERTA"
            "CERRADA" -> {
                estadoBarrera = "ESPERANDO"
                fija = false
            }
            "DENEGADO" -> estadoBarrera = "DENEGADO"
            "LLAMANDO" -> estadoBarrera = "LLAMANDO"
            "BLOQUEADO" -> bloqueado = true
            "DESBLOQUEADO" -> bloqueado = false
        }
    }

    // ============================================================
    // HISTORIAL Y AVISOS
    // ============================================================

    private fun recargarEventos() {
        eventosRecientes.clear()
        eventosRecientes.addAll(baseDatos.listarEventos("", 10))
    }

    fun eventosHistorial(filtroTipo: String): List<EventoGuardado> {
        return baseDatos.listarEventos(filtroTipo, 200)
    }

    private fun mostrarAviso(texto: String) {
        aviso = texto
    }

    fun limpiarAviso() {
        aviso = ""
    }

    // ============================================================
    // CICLO DE VIDA (lo llama MainActivity)
    // ============================================================

    // App en segundo plano: se corta todo (heartbeat, sensor y conexion).
    // Asi no gasta bateria y el HC-05 queda libre para el otro telefono.
    fun alIrSegundoPlano() {
        detenerSensor()
        if (estadoConexion != EstadoConexion.DESCONECTADO) {
            reconectarAlVolver = true
            desconectar("Desconectado (app en segundo plano)")
        }
    }

    // Al volver, se reconecta solo si estaba conectado al salir
    fun alVolverPrimerPlano() {
        val direccion = direccionActual
        if (reconectarAlVolver && direccion != null) {
            reconectarAlVolver = false
            conectar(DispositivoBt(nombreDispositivo, direccion))
        }
    }

    override fun onCleared() {
        conexion.cerrar()
        baseDatos.close()
    }
}
