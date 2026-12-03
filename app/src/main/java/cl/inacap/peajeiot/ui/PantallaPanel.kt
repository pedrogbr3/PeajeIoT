package cl.inacap.peajeiot.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import cl.inacap.peajeiot.EstadoConexion
import cl.inacap.peajeiot.PeajeViewModel

// Pantalla 3 (principal): estado de la barrera, sensor, botones y eventos en vivo
@Composable
fun PantallaPanel(
    viewModel: PeajeViewModel,
    alIrAConexion: () -> Unit,
    alIrAlHistorial: () -> Unit,
    alIrAAjustes: () -> Unit,
    alCerrarSesion: () -> Unit
) {
    val esAdmin = viewModel.usuarioActual?.esAdmin == true
    val conectado = viewModel.estadoConexion == EstadoConexion.CONECTADO
    val avisos = remember { SnackbarHostState() }
    var mostrarDialogoMensaje by remember { mutableStateOf(false) }

    // Energia: el sensor se pide cada 3 s SOLO mientras esta pantalla se ve.
    // Al salir del Panel o al pasar la app a segundo plano, se detiene.
    LifecycleStartEffect(Unit) {
        viewModel.iniciarSensor()
        onStopOrDispose { viewModel.detenerSensor() }
    }

    LaunchedEffect(viewModel.aviso) {
        if (viewModel.aviso.isNotEmpty()) {
            avisos.showSnackbar(viewModel.aviso)
            viewModel.limpiarAviso()
        }
    }

    Scaffold(
        topBar = {
            BarraSuperior("Panel") {
                AccionBarra("Historial", alIrAlHistorial)
                if (esAdmin) AccionBarra("Ajustes", alIrAAjustes)
                AccionBarra("Salir", alCerrarSesion)
            }
        },
        snackbarHost = { SnackbarHost(avisos) }
    ) { relleno ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(relleno)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            // ---- Conexion y usuario ----
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    ChipConexion(viewModel.estadoConexion, viewModel.textoConexion)
                }
                val usuario = viewModel.usuarioActual
                if (usuario != null) {
                    Spacer(Modifier.width(8.dp))
                    InsigniaRol(usuario.rol)
                }
            }
            if (viewModel.estadoConexion == EstadoConexion.DESCONECTADO) {
                TextButton(onClick = alIrAConexion) { Text("Conectar al peaje") }
            }
            Separacion()

            // ---- Tarjeta grande con el estado de la barrera ----
            TarjetaBarrera(viewModel.estadoBarrera, viewModel.bloqueado, viewModel.fija, conectado)
            Separacion()

            // ---- Sensor ultrasonico ----
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Sensor de paso", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    val distancia = viewModel.distancia
                    Text(
                        when {
                            !conectado || distancia == null -> "Sin lectura"
                            distancia == 0 -> "Nada al alcance"
                            else -> "$distancia cm"
                        },
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }

            // ---- Aviso de comandos en cola ----
            if (viewModel.pendientes > 0) {
                Separacion()
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = AmarilloLlamando.copy(alpha = 0.25f))
                ) {
                    Text(
                        "${viewModel.pendientes} comando(s) pendiente(s): se enviarán al reconectar. ABRIR y FIJA caducan en 60 s; el resto en 10 min.",
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
            Separacion()

            // ---- Botones para todos los roles ----
            TituloSeccion("Barrera")
            Row(horizontalArrangement = espacioBotones) {
                Button(
                    onClick = { viewModel.enviarComando("ABRIR") },
                    colors = ButtonDefaults.buttonColors(containerColor = VerdeAbierta),
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp)
                ) { Text("ABRIR", fontWeight = FontWeight.Bold) }
                Button(
                    onClick = { viewModel.enviarComando("CERRAR") },
                    colors = ButtonDefaults.buttonColors(containerColor = RojoCerrada),
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp)
                ) { Text("CERRAR", fontWeight = FontWeight.Bold) }
            }

            // ---- Botones solo para el administrador ----
            if (esAdmin) {
                Separacion()
                TituloSeccion("Administración")
                Row(horizontalArrangement = espacioBotones) {
                    OutlinedButton(
                        onClick = { viewModel.enviarComando(if (viewModel.bloqueado) "DESBLOQUEAR" else "BLOQUEAR") },
                        modifier = Modifier.weight(1f)
                    ) { Text(if (viewModel.bloqueado) "DESBLOQUEAR" else "BLOQUEAR") }
                    OutlinedButton(
                        onClick = { viewModel.enviarComando("FIJA") },
                        modifier = Modifier.weight(1f)
                    ) { Text("FIJA") }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { mostrarDialogoMensaje = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("MENSAJE AL LCD")
                }
            }

            // ---- Ultimos eventos ----
            Separacion()
            TituloSeccion("Últimos eventos")
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    if (viewModel.eventosRecientes.isEmpty()) {
                        Text("Todavía no hay eventos.", modifier = Modifier.padding(vertical = 8.dp))
                    }
                    viewModel.eventosRecientes.forEachIndexed { i, evento ->
                        if (i > 0) HorizontalDivider()
                        FilaEvento(evento)
                    }
                }
            }
        }
    }

    if (mostrarDialogoMensaje) {
        DialogoMensaje(
            alEnviar = { linea1, linea2 ->
                mostrarDialogoMensaje = false
                viewModel.enviarComando("MSG:$linea1|$linea2")
            },
            alCancelar = { mostrarDialogoMensaje = false }
        )
    }
}

// Tarjeta grande con color: verde = abierta, rojo = cerrada/denegado,
// amarillo = llamando a porteria, gris = bloqueado o sin datos
@Composable
private fun TarjetaBarrera(estado: String, bloqueado: Boolean, fija: Boolean, conectado: Boolean) {
    val titulo: String
    val color: Color
    when {
        !conectado && estado.isEmpty() -> { titulo = "SIN DATOS"; color = GrisSinDatos }
        estado == "ABIERTA" -> { titulo = if (fija) "ABIERTA (FIJA)" else "BARRERA ABIERTA"; color = VerdeAbierta }
        estado == "DENEGADO" -> { titulo = "ACCESO DENEGADO"; color = RojoCerrada }
        estado == "LLAMANDO" -> { titulo = "LLAMANDO A PORTERÍA"; color = AmarilloLlamando }
        bloqueado -> { titulo = "FUERA DE SERVICIO"; color = GrisBloqueado }
        else -> { titulo = "BARRERA CERRADA"; color = RojoCerrada }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        // Sobre amarillo se lee mejor el texto negro
        colors = CardDefaults.cardColors(
            containerColor = color,
            contentColor = if (color == AmarilloLlamando) Color.Black else Color.White
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 28.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(titulo, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            if (bloqueado) Text("Peaje bloqueado: rechaza todas las tarjetas")
            if (!conectado) Text("Último estado conocido (sin conexión)")
        }
    }
}

// Dialogo para escribir el mensaje del LCD (2 lineas de 16 caracteres)
@Composable
private fun DialogoMensaje(alEnviar: (String, String) -> Unit, alCancelar: () -> Unit) {
    var linea1 by remember { mutableStateOf("") }
    var linea2 by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = alCancelar,
        title = { Text("Mensaje en la pantalla del peaje") },
        text = {
            Column {
                Text("Máximo 16 caracteres por línea, sin tildes (el LCD no las muestra).", style = MaterialTheme.typography.bodySmall)
                Separacion()
                OutlinedTextField(
                    value = linea1,
                    onValueChange = { linea1 = limpiarTextoLcd(it) },
                    label = { Text("Línea 1") },
                    singleLine = true
                )
                Separacion()
                OutlinedTextField(
                    value = linea2,
                    onValueChange = { linea2 = limpiarTextoLcd(it) },
                    label = { Text("Línea 2") },
                    singleLine = true
                )
            }
        },
        confirmButton = {
            Button(onClick = { alEnviar(linea1, linea2) }, enabled = linea1.isNotBlank() || linea2.isNotBlank()) {
                Text("Enviar")
            }
        },
        dismissButton = {
            TextButton(onClick = alCancelar) { Text("Cancelar") }
        }
    )
}

// Solo ASCII imprimible, sin '|' (separa las lineas) y maximo 16 caracteres
private fun limpiarTextoLcd(texto: String): String {
    return texto.filter { it.code in 32..126 && it != '|' }.take(16)
}
