package cl.inacap.peajeiot.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cl.inacap.peajeiot.PeajeViewModel

// Pantalla 1: usuario y contraseña. Si todavia no hay usuarios en el
// telefono, ofrece crear el administrador.
@Composable
fun PantallaLogin(
    viewModel: PeajeViewModel,
    alEntrar: () -> Unit,
    alCrearAdministrador: () -> Unit,
    alOlvidarContrasena: () -> Unit
) {
    var usuario by remember { mutableStateOf("") }
    var contrasena by remember { mutableStateOf("") }

    Scaffold { relleno ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(relleno)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                "Peaje IoT",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                "Control de la barrera por Bluetooth",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Separacion()
            Separacion()

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text("Iniciar sesión", style = MaterialTheme.typography.titleLarge)
                    Separacion()
                    OutlinedTextField(
                        value = usuario,
                        onValueChange = { usuario = it },
                        label = { Text("Usuario") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Separacion()
                    OutlinedTextField(
                        value = contrasena,
                        onValueChange = { contrasena = it },
                        label = { Text("Contraseña") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),   // muestra puntos
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (viewModel.mensajeLogin.isNotEmpty()) {
                        Separacion()
                        Text(viewModel.mensajeLogin, color = MaterialTheme.colorScheme.error)
                    }
                    Separacion()
                    Button(
                        onClick = {
                            if (viewModel.iniciarSesion(usuario, contrasena)) {
                                contrasena = ""
                                alEntrar()
                            }
                        },
                        enabled = viewModel.hayUsuarios,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Entrar")
                    }
                    // EVA4: recuperacion con el codigo del administrador
                    if (viewModel.hayUsuarios) {
                        TextButton(onClick = alOlvidarContrasena, modifier = Modifier.fillMaxWidth()) {
                            Text("¿Olvidó su contraseña?")
                        }
                    }
                }
            }

            // Primer uso: no hay nadie registrado en este telefono
            if (!viewModel.hayUsuarios) {
                Separacion()
                Text(
                    "Todavía no hay usuarios en este teléfono.\nEl primero que se registra es el administrador.",
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium
                )
                Separacion()
                OutlinedButton(onClick = alCrearAdministrador, modifier = Modifier.fillMaxWidth()) {
                    Text("Crear administrador")
                }
            }
        }
    }
}
