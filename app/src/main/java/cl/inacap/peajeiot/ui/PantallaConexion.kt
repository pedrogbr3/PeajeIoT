package cl.inacap.peajeiot.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import cl.inacap.peajeiot.DispositivoBt
import cl.inacap.peajeiot.EstadoConexion
import cl.inacap.peajeiot.PeajeViewModel

// Pantalla 2: permisos, encender Bluetooth y elegir el HC-05 de la lista
// de dispositivos YA emparejados (no se escanea).
@Composable
fun PantallaConexion(
    viewModel: PeajeViewModel,
    alIrAlPanel: () -> Unit,
    alIrAlHistorial: () -> Unit,
    alCerrarSesion: () -> Unit
) {
    val contexto = LocalContext.current
    var tienePermiso by remember { mutableStateOf(permisoBluetoothConcedido(contexto)) }
    var esperandoConexion by remember { mutableStateOf(false) }
    val avisos = remember { SnackbarHostState() }

    // Ventana del sistema que pide el permiso BLUETOOTH_CONNECT (Android 12+)
    val pedirPermiso = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { concedido ->
        tienePermiso = concedido
        if (concedido) viewModel.cargarEmparejados()
    }
    // Ventana del sistema "¿Permitir que Peaje IoT active el Bluetooth?"
    val pedirEncender = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        viewModel.cargarEmparejados()
    }

    // Al abrir la pantalla: pedir el permiso si falta, o cargar la lista
    LaunchedEffect(Unit) {
        if (!tienePermiso && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            pedirPermiso.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else if (tienePermiso) {
            viewModel.cargarEmparejados()
        }
    }

    // Cuando la conexion que pidio el usuario queda lista, se pasa al Panel
    LaunchedEffect(viewModel.estadoConexion) {
        if (esperandoConexion && viewModel.estadoConexion == EstadoConexion.CONECTADO) {
            esperandoConexion = false
            alIrAlPanel()
        }
        if (viewModel.estadoConexion == EstadoConexion.DESCONECTADO) {
            esperandoConexion = false
        }
    }

    LaunchedEffect(viewModel.aviso) {
        if (viewModel.aviso.isNotEmpty()) {
            avisos.showSnackbar(viewModel.aviso)
            viewModel.limpiarAviso()
        }
    }

    Scaffold(
        topBar = {
            BarraSuperior("Conexión") {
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
            // Quien esta usando la app
            val usuario = viewModel.usuarioActual
            if (usuario != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Hola, ${usuario.usuario}", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.width(8.dp))
                    InsigniaRol(usuario.rol)
                }
                Separacion()
            }

            ChipConexion(viewModel.estadoConexion, viewModel.textoConexion)
            Separacion()

            when {
                !viewModel.tieneBluetooth() -> {
                    TarjetaMensaje("Este teléfono no tiene Bluetooth. La app no puede controlar el peaje, pero puede ver el historial guardado.")
                }
                !tienePermiso -> {
                    TarjetaMensaje("La app necesita el permiso \"Dispositivos cercanos\" para conectarse al peaje. No se usa la ubicación.")
                    Separacion()
                    Button(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                pedirPermiso.launch(Manifest.permission.BLUETOOTH_CONNECT)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Dar permiso") }
                }
                !viewModel.bluetoothActivo -> {
                    TarjetaMensaje("El Bluetooth está apagado.")
                    Separacion()
                    Button(
                        onClick = { pedirEncender.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Encender Bluetooth") }
                }
                else -> {
                    TituloSeccion("Dispositivos emparejados")
                    Text(
                        "Toque el módulo del peaje (normalmente \"HC-05\"). Si no aparece, emparéjelo primero en los ajustes de Bluetooth del teléfono con el PIN configurado en el módulo.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Separacion()
                    if (viewModel.dispositivos.isEmpty()) {
                        TarjetaMensaje("No hay dispositivos emparejados.")
                    }
                    for (dispositivo in viewModel.dispositivos) {
                        FilaDispositivo(dispositivo) {
                            esperandoConexion = true
                            viewModel.conectar(dispositivo)
                        }
                    }
                    Separacion()
                    OutlinedButton(onClick = { viewModel.cargarEmparejados() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Actualizar lista")
                    }
                }
            }

            Separacion()
            if (viewModel.estadoConexion != EstadoConexion.DESCONECTADO) {
                OutlinedButton(onClick = { viewModel.desconectar() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Desconectar")
                }
                Separacion()
            }
            // El panel tambien se puede abrir sin conexion: los comandos quedan en cola
            Button(onClick = alIrAlPanel, modifier = Modifier.fillMaxWidth()) {
                Text("Ir al panel")
            }
            Separacion()
            OutlinedButton(onClick = alIrAlHistorial, modifier = Modifier.fillMaxWidth()) {
                Text("Ver historial guardado")
            }
        }
    }
}

// En Android 12+ el permiso se pide al usuario; antes se daba al instalar
private fun permisoBluetoothConcedido(contexto: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
    return ContextCompat.checkSelfPermission(contexto, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
}

@Composable
private fun FilaDispositivo(dispositivo: DispositivoBt, alTocar: () -> Unit) {
    val esPeaje = dispositivo.nombre.contains("HC-05", ignoreCase = true)
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clickable { alTocar() },
        colors = if (esPeaje) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        else CardDefaults.cardColors()
    ) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(dispositivo.nombre, fontWeight = FontWeight.SemiBold)
                Text(dispositivo.direccion, style = MaterialTheme.typography.bodySmall)
            }
            if (esPeaje) Text("Peaje", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
fun TarjetaMensaje(texto: String) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Text(texto, modifier = Modifier.padding(16.dp))
    }
}
