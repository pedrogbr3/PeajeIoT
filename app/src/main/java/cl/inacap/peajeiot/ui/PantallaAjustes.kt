package cl.inacap.peajeiot.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import cl.inacap.peajeiot.PeajeViewModel
import cl.inacap.peajeiot.datos.Usuario

// Pantalla 5 (solo ADMIN): usuarios, clave del peaje y cerrar sesion
@Composable
fun PantallaAjustes(
    viewModel: PeajeViewModel,
    alVolver: () -> Unit,
    alCrearPortero: () -> Unit,
    alCerrarSesion: () -> Unit
) {
    var nuevaClave by remember { mutableStateOf("") }
    var mensajeClave by remember { mutableStateOf("") }
    // Se lee al abrir la pantalla (asi aparece el portero recien creado al
    // volver) y otra vez despues de desbloquear o restablecer
    var usuarios by remember { mutableStateOf(viewModel.listarUsuarios()) }
    var mensajeUsuarios by remember { mutableStateOf("") }
    // Usuario al que se le esta restableciendo la contrasena (null = dialogo cerrado)
    var restableciendo by remember { mutableStateOf<String?>(null) }

    Scaffold(topBar = { BarraSuperior("Ajustes", alVolver = alVolver) }) { relleno ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(relleno)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            // Minimo privilegio: un portero no deberia llegar aqui, pero se revisa igual
            if (viewModel.usuarioActual?.esAdmin != true) {
                TarjetaMensaje("Solo un administrador puede ver los ajustes.")
                return@Column
            }

            // ---- Usuarios ----
            // EVA4: estado de cada cuenta y desbloqueo por el administrador
            TituloSeccion("Usuarios de este teléfono")
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    usuarios.forEachIndexed { i, usuario ->
                        if (i > 0) HorizontalDivider()
                        FilaUsuario(
                            usuario = usuario,
                            alDesbloquear = {
                                val error = viewModel.desbloquearUsuario(usuario.usuario)
                                mensajeUsuarios = error ?: "${usuario.usuario} desbloqueado"
                                usuarios = viewModel.listarUsuarios()
                            },
                            alRestablecer = { restableciendo = usuario.usuario }
                        )
                    }
                }
            }
            if (mensajeUsuarios.isNotEmpty()) {
                Text(mensajeUsuarios, modifier = Modifier.padding(top = 4.dp))
            }
            Separacion()
            Button(onClick = alCrearPortero, modifier = Modifier.fillMaxWidth()) {
                Text("Crear usuario portero")
            }

            // ---- Clave del peaje ----
            Separacion()
            TituloSeccion("Clave del peaje")
            Text(
                "Debe ser igual a CLAVE_PEAJE en secreto.h del Arduino. Se guarda cifrada con el Android Keystore.",
                style = MaterialTheme.typography.bodySmall
            )
            Separacion()
            OutlinedTextField(
                value = nuevaClave,
                onValueChange = { nuevaClave = it },
                label = { Text("Nueva clave del peaje") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
            )
            if (mensajeClave.isNotEmpty()) {
                Text(mensajeClave, modifier = Modifier.padding(top = 4.dp))
            }
            Separacion()
            OutlinedButton(
                onClick = {
                    val error = viewModel.cambiarClavePeaje(nuevaClave)
                    mensajeClave = error ?: "Clave guardada"
                    if (error == null) nuevaClave = ""
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Guardar clave")
            }

            // ---- Sesion ----
            Separacion()
            TituloSeccion("Sesión")
            OutlinedButton(onClick = alCerrarSesion, modifier = Modifier.fillMaxWidth()) {
                Text("Cerrar sesión")
            }
        }
    }

    val nombre = restableciendo
    if (nombre != null) {
        DialogoRestablecer(
            nombre = nombre,
            alGuardar = { nueva, repetir ->
                val error = viewModel.restablecerContrasena(nombre, nueva, repetir)
                if (error == null) {
                    mensajeUsuarios = "Contraseña de $nombre restablecida"
                    usuarios = viewModel.listarUsuarios()
                    restableciendo = null
                }
                error
            },
            alCancelar = { restableciendo = null }
        )
    }
}

// Una fila de la lista: nombre, rol, estado y botones del administrador
@Composable
private fun FilaUsuario(usuario: Usuario, alDesbloquear: () -> Unit, alRestablecer: () -> Unit) {
    Column(modifier = Modifier.padding(vertical = 10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(usuario.usuario, modifier = Modifier.weight(1f))
            InsigniaRol(usuario.rol)
        }
        val estado = when {
            usuario.bloqueado -> "Bloqueado (3 intentos fallidos)"
            usuario.intentosFallidos > 0 -> "Activo (${usuario.intentosFallidos} intento(s) fallido(s))"
            else -> "Activo"
        }
        Text(
            estado,
            style = MaterialTheme.typography.bodySmall,
            color = if (usuario.bloqueado) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = espacioBotones) {
            TextButton(onClick = alDesbloquear, enabled = usuario.bloqueado) {
                Text("Desbloquear")
            }
            TextButton(onClick = alRestablecer) {
                Text("Restablecer contraseña")
            }
        }
    }
}

// Dialogo para escribir la contrasena nueva de otro usuario.
// alGuardar devuelve null si salio bien o el mensaje de error.
@Composable
private fun DialogoRestablecer(nombre: String, alGuardar: (String, String) -> String?, alCancelar: () -> Unit) {
    var nueva by remember { mutableStateOf("") }
    var repetir by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = alCancelar,
        title = { Text("Restablecer contraseña de $nombre") },
        text = {
            Column {
                OutlinedTextField(
                    value = nueva,
                    onValueChange = { nueva = it },
                    label = { Text("Contraseña nueva (mínimo 6)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
                Separacion()
                OutlinedTextField(
                    value = repetir,
                    onValueChange = { repetir = it },
                    label = { Text("Repetir contraseña") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
                if (error.isNotEmpty()) {
                    Separacion()
                    Text(error, color = MaterialTheme.colorScheme.error)
                }
                Separacion()
                Text("También desbloquea la cuenta.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = { error = alGuardar(nueva, repetir) ?: "" }) { Text("Guardar") }
        },
        dismissButton = {
            TextButton(onClick = alCancelar) { Text("Cancelar") }
        }
    )
}
