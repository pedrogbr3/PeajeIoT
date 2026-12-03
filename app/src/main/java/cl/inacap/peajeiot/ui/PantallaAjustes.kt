package cl.inacap.peajeiot.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
    // Se lee cada vez: asi aparece el portero recien creado al volver
    val usuarios = viewModel.listarUsuarios()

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
            TituloSeccion("Usuarios de este teléfono")
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    usuarios.forEachIndexed { i, usuario ->
                        if (i > 0) HorizontalDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(usuario.usuario, modifier = Modifier.weight(1f))
                            InsigniaRol(usuario.rol)
                        }
                    }
                }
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
}
