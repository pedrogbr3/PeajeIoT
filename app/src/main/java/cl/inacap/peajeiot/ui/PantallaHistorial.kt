package cl.inacap.peajeiot.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cl.inacap.peajeiot.PeajeViewModel

// Pantalla 4: eventos guardados en SQLite. Funciona tambien sin conexion.
@Composable
fun PantallaHistorial(viewModel: PeajeViewModel, alVolver: () -> Unit) {
    // "" = todos los tipos
    var filtro by remember { mutableStateOf("") }
    // Se vuelve a consultar la base cuando cambia el filtro o llega un evento nuevo
    val eventos = remember(filtro, viewModel.eventosRecientes.toList()) {
        viewModel.eventosHistorial(filtro)
    }
    val opciones = listOf("", "ACCESO_OK", "DENEGADO", "MANUAL", "ABIERTA", "CERRADA", "LLAMANDO", "BLOQUEADO", "DESBLOQUEADO", "APP_BLOQUEADA", "APP_DESBLOQUEADA")

    Scaffold(topBar = { BarraSuperior("Historial", alVolver = alVolver) }) { relleno ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(relleno)
                .padding(horizontal = 16.dp)
        ) {
            // Filtro simple por tipo de evento
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (opcion in opciones) {
                    FilterChip(
                        selected = filtro == opcion,
                        onClick = { filtro = opcion },
                        label = { Text(if (opcion.isEmpty()) "Todos" else textoTipoEvento(opcion)) }
                    )
                }
            }
            Text(
                "${eventos.size} evento(s). Las tarjetas se guardan enmascaradas por privacidad.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (eventos.isEmpty()) {
                Separacion()
                TarjetaMensaje("No hay eventos guardados con este filtro.")
            }
            LazyColumn {
                items(eventos) { evento ->
                    FilaEvento(evento)
                    HorizontalDivider()
                }
            }
        }
    }
}
