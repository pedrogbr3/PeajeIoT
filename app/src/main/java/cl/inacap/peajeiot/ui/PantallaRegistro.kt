package cl.inacap.peajeiot.ui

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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import cl.inacap.peajeiot.PeajeViewModel

// Pantalla de registro. Sirve para dos casos:
//  - Primer uso: crea el ADMINISTRADOR y se configura la clave del peaje.
//  - Desde Ajustes (ya hay admin): el admin crea un usuario PORTERO.
@Composable
fun PantallaRegistro(viewModel: PeajeViewModel, alTerminar: () -> Unit) {
    // Se decide una sola vez al abrir la pantalla
    val esAdministrador = remember { !viewModel.hayUsuarios }

    var usuario by remember { mutableStateOf("") }
    var contrasena by remember { mutableStateOf("") }
    var repetir by remember { mutableStateOf("") }
    var clavePeaje by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    val titulo = if (esAdministrador) "Crear administrador" else "Crear usuario portero"

    Scaffold(topBar = { BarraSuperior(titulo, alVolver = alTerminar) }) { relleno ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(relleno)
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            Text(
                if (esAdministrador)
                    "El administrador puede bloquear el peaje, dejar la barrera fija, enviar mensajes al LCD, crear porteros y cambiar la clave del peaje."
                else
                    "El portero puede conectarse, abrir y cerrar la barrera y ver el estado, el sensor y el historial.",
                style = MaterialTheme.typography.bodyMedium
            )
            Separacion()

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(20.dp)) {
                    OutlinedTextField(
                        value = usuario,
                        onValueChange = { usuario = it },
                        label = { Text("Usuario (3 a 20 letras o números)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Separacion()
                    OutlinedTextField(
                        value = contrasena,
                        onValueChange = { contrasena = it },
                        label = { Text("Contraseña (mínimo 6)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Separacion()
                    OutlinedTextField(
                        value = repetir,
                        onValueChange = { repetir = it },
                        label = { Text("Repetir contraseña") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Solo el primer usuario configura la clave compartida con el Arduino
                    if (esAdministrador) {
                        Separacion()
                        TituloSeccion("Clave del peaje")
                        Text(
                            "La misma que está en secreto.h del Arduino. Se guarda cifrada (Android Keystore) y nunca se envía por Bluetooth.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Separacion()
                        OutlinedTextField(
                            value = clavePeaje,
                            onValueChange = { clavePeaje = it },
                            label = { Text("Clave del peaje") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (error.isNotEmpty()) {
                        Separacion()
                        Text(error, color = MaterialTheme.colorScheme.error)
                    }
                    Separacion()
                    Button(
                        onClick = {
                            val resultado = viewModel.registrarUsuario(usuario, contrasena, repetir, clavePeaje)
                            if (resultado == null) {
                                alTerminar()
                            } else {
                                error = resultado
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(titulo)
                    }
                }
            }
        }
    }
}
