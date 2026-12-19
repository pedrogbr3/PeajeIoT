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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import cl.inacap.peajeiot.PeajeViewModel

// EVA4 - "¿Olvidó su contraseña?"
// El administrador escribe su usuario, el codigo de recuperacion que se le
// mostro al crear la cuenta y una contrasena nueva. Si el codigo es correcto
// la cuenta se desbloquea y se muestra un codigo NUEVO (el usado ya no sirve).
// Los porteros no tienen codigo: se lo piden al administrador (Ajustes).
@Composable
fun PantallaRecuperar(viewModel: PeajeViewModel, alTerminar: () -> Unit) {
    var usuario by remember { mutableStateOf("") }
    var codigo by remember { mutableStateOf("") }
    var nueva by remember { mutableStateOf("") }
    var repetir by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    Scaffold(topBar = { BarraSuperior("Recuperar contraseña", alVolver = alTerminar) }) { relleno ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(relleno)
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            Text(
                "Solo para el administrador, con el código de recuperación que se mostró al crear la cuenta. " +
                        "Si es portero, pida al administrador que restablezca su contraseña desde Ajustes.",
                style = MaterialTheme.typography.bodyMedium
            )
            Separacion()

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(20.dp)) {
                    OutlinedTextField(
                        value = usuario,
                        onValueChange = { usuario = it },
                        label = { Text("Usuario") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Separacion()
                    OutlinedTextField(
                        value = codigo,
                        onValueChange = { codigo = it },
                        label = { Text("Código de recuperación (XXXX-XXXX-XXXX)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Separacion()
                    OutlinedTextField(
                        value = nueva,
                        onValueChange = { nueva = it },
                        label = { Text("Contraseña nueva (mínimo 6)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Separacion()
                    OutlinedTextField(
                        value = repetir,
                        onValueChange = { repetir = it },
                        label = { Text("Repetir contraseña nueva") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (error.isNotEmpty()) {
                        Separacion()
                        Text(error, color = MaterialTheme.colorScheme.error)
                    }
                    Separacion()
                    Button(
                        onClick = {
                            val resultado = viewModel.recuperarContrasena(usuario, codigo, nueva, repetir)
                            if (resultado == null) {
                                alTerminar()      // vuelve al login; encima aparece el codigo nuevo
                            } else {
                                error = resultado
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Cambiar contraseña")
                    }
                }
            }
        }
    }
}
