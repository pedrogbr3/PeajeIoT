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
import cl.inacap.peajeiot.datos.ReglasCuenta
import cl.inacap.peajeiot.datos.ResultadoLogin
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
    // Codigo de recuperacion recien generado. La interfaz lo muestra UNA vez
    // en un dialogo y despues llama a codigoVisto() para borrarlo.
    var codigoParaMostrar by mutableStateOf<String?>(null)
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

    // Intentos con nombres que NO existen: se cuentan solo en memoria para
    // responder igual que con un usuario real (asi no se descubre que
    // usuarios existen probando nombres).
    private val intentosDesconocidos = mutableMapOf<String, Int>()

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

    // EVA4: bloqueo DEFINITIVO. 3 contrasenas malas seguidas -> la cuenta
    // queda bloqueada en la BD hasta que el admin la desbloquee (Ajustes)
    // o, si es admin, use su codigo de recuperacion.
    fun iniciarSesion(usuario: String, contrasena: String): Boolean {
        val nombre = usuario.trim()
        val encontrado = baseDatos.buscarUsuario(nombre)
        if (encontrado == null) {
            loginUsuarioDesconocido(nombre)
            return false
        }

        val correcta = !encontrado.bloqueado && contrasena.isNotEmpty() &&
                Seguridad.verificarContrasena(contrasena, encontrado)
        val resultado = ReglasCuenta.evaluarLogin(encontrado.bloqueado, correcta, encontrado.intentosFallidos)

        when (resultado) {
            ResultadoLogin.OK -> {
                baseDatos.reiniciarIntentos(nombre)
                mensajeLogin = ""
                usuarioActual = baseDatos.buscarUsuario(nombre)
                // Admin que venia de la EVA3 (BD version 1): todavia no tiene codigo
                if (encontrado.esAdmin && encontrado.hashRecuperacion == null) {
                    nuevoCodigoRecuperacion(nombre)
                }
                return true
            }
            ResultadoLogin.INCORRECTO -> {
                val intentos = baseDatos.sumarIntentoFallido(nombre)
                mensajeLogin = ReglasCuenta.mensajeLogin(resultado, intentos)
            }
            ResultadoLogin.RECIEN_BLOQUEADA -> {
                baseDatos.sumarIntentoFallido(nombre)
                baseDatos.bloquearUsuario(nombre)
                mensajeLogin = ReglasCuenta.mensajeLogin(resultado, ReglasCuenta.MAX_INTENTOS)
            }
            ResultadoLogin.YA_BLOQUEADA -> mensajeLogin = ReglasCuenta.mensajeLogin(resultado, 0)
        }
        return false
    }

    // Mismos mensajes que con un usuario real (no se dice si el usuario existe)
    private fun loginUsuarioDesconocido(nombre: String) {
        val previos = intentosDesconocidos[nombre] ?: 0
        val resultado = ReglasCuenta.evaluarLogin(previos >= ReglasCuenta.MAX_INTENTOS, false, previos)
        if (resultado != ResultadoLogin.YA_BLOQUEADA) intentosDesconocidos[nombre] = previos + 1
        mensajeLogin = ReglasCuenta.mensajeLogin(resultado, previos + 1)
    }

    // Genera un codigo nuevo, guarda SOLO su hash y lo deja listo para mostrar una vez
    private fun nuevoCodigoRecuperacion(nombre: String) {
        val codigo = ReglasCuenta.generarCodigo()
        val sal = Seguridad.generarSal()
        baseDatos.guardarCodigoRecuperacion(nombre, Seguridad.calcularHash(codigo, sal), sal)
        codigoParaMostrar = ReglasCuenta.formatearCodigo(codigo)
    }

    fun codigoVisto() {
        codigoParaMostrar = null
    }

    // "¿Olvidó su contraseña?" (solo administradores, que son los que tienen
    // codigo). Si el codigo es correcto: nueva contrasena, cuenta desbloqueada
    // y codigo NUEVO (el usado ya no sirve). Un codigo malo suma intentos.
    // Devuelve null si salio bien, o el mensaje de error.
    fun recuperarContrasena(usuario: String, codigo: String, nueva: String, repetir: String): String? {
        val errorContrasena = ReglasCuenta.validarContrasena(nueva, repetir)
        if (errorContrasena != null) return errorContrasena

        val nombre = usuario.trim()
        val encontrado = baseDatos.buscarUsuario(nombre)
        val hashCodigo = encontrado?.hashRecuperacion
        val salCodigo = encontrado?.salRecuperacion
        val correcto = hashCodigo != null && salCodigo != null &&
                Seguridad.verificarHash(ReglasCuenta.normalizarCodigo(codigo), hashCodigo, salCodigo)
        if (!correcto) {
            if (encontrado != null) {
                val intentos = baseDatos.sumarIntentoFallido(nombre)
                if (intentos >= ReglasCuenta.MAX_INTENTOS) baseDatos.bloquearUsuario(nombre)
            }
            return "Usuario o código de recuperación incorrectos"
        }

        val sal = Seguridad.generarSal()
        baseDatos.cambiarContrasena(nombre, Seguridad.calcularHash(nueva, sal), sal)
        nuevoCodigoRecuperacion(nombre)
        mensajeLogin = "Contraseña cambiada. Ya puede iniciar sesión"
        return null
    }

    // ---------------- Gestion de cuentas (solo ADMIN, en Ajustes) ----------------

    fun desbloquearUsuario(nombre: String): String? {
        if (usuarioActual?.esAdmin != true) return "Solo un administrador puede desbloquear cuentas"
        return if (baseDatos.desbloquearUsuario(nombre)) null else "No se encontró el usuario"
    }

    // Nueva contrasena con hash y sal nuevos; tambien desbloquea la cuenta
    fun restablecerContrasena(nombre: String, nueva: String, repetir: String): String? {
        if (usuarioActual?.esAdmin != true) return "Solo un administrador puede restablecer contraseñas"
        val error = ReglasCuenta.validarContrasena(nueva, repetir)
        if (error != null) return error
        val sal = Seguridad.generarSal()
        return if (baseDatos.cambiarContrasena(nombre, Seguridad.calcularHash(nueva, sal), sal)) null
        else "No se encontró el usuario"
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
        val errorContrasena = ReglasCuenta.validarContrasena(contrasena, repetir)
        if (errorContrasena != null) return errorContrasena
        if (esPrimero) {
            val error = validarClavePeaje(clavePeaje)
            if (error != null) return error
        }

        val sal = Seguridad.generarSal()
        val hash = Seguridad.calcularHash(contrasena, sal)
        val rol = if (esPrimero) BaseDatos.ROL_ADMIN else BaseDatos.ROL_PORTERO
        if (!baseDatos.crearUsuario(nombre, hash, sal, rol)) return "Ese usuario ya existe"

        if (esPrimero) {
            Seguridad.guardarClavePeaje(contexto, clavePeaje)
            nuevoCodigoRecuperacion(nombre)       // EVA4: se muestra una sola vez
        }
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

    // La clave es la llave del HMAC-SHA256 (en el Arduino esta en secreto.h).
    // Se mantiene el limite de 20 caracteres ASCII imprimibles de la EVA3
    // para que se pueda escribir igual en el telefono y en el Arduino.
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

        // 2) Responder el reto con HMAC-SHA256(clave, reto). La clave no se envia.
        val reto = respuestaHola.removePrefix("RETO:")
        if (!Protocolo.retoValido(reto)) {           // EVA4: 8 digitos hex
            conexion.cerrar()
            return ResultadoConexion.SIN_RESPUESTA
        }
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
            ResultadoConexion.BLOQUEADO -> "Control por app bloqueado en el peaje (3 claves erróneas). El administrador debe desbloquearlo por USB"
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
