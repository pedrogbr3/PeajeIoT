package cl.inacap.peajeiot.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cl.inacap.peajeiot.EstadoConexion
import cl.inacap.peajeiot.datos.BaseDatos
import cl.inacap.peajeiot.datos.EventoGuardado
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ============================================================
// PIEZAS DE INTERFAZ QUE SE REPITEN EN VARIAS PANTALLAS
// ============================================================

// Barra de arriba: titulo y botones de texto a la derecha
@Composable
fun BarraSuperior(
    titulo: String,
    alVolver: (() -> Unit)? = null,
    acciones: @Composable () -> Unit = {}
) {
    Surface(color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()      // no quedar debajo de la barra de estado
                .height(56.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (alVolver != null) {
                TextButton(onClick = alVolver) {
                    Text("< Volver", color = MaterialTheme.colorScheme.onPrimary)
                }
            } else {
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = titulo,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            acciones()
        }
    }
}

// Boton de texto blanco para poner dentro de la BarraSuperior
@Composable
fun AccionBarra(texto: String, alTocar: () -> Unit) {
    TextButton(onClick = alTocar) {
        Text(texto, color = MaterialTheme.colorScheme.onPrimary)
    }
}

// "Chip" con un punto de color que indica el estado de la conexion
@Composable
fun ChipConexion(estado: EstadoConexion, texto: String) {
    val color = when (estado) {
        EstadoConexion.CONECTADO -> VerdeAbierta
        EstadoConexion.CONECTANDO, EstadoConexion.AUTENTICANDO, EstadoConexion.RECONECTANDO -> AmarilloLlamando
        EstadoConexion.DESCONECTADO -> RojoCerrada
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.15f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(10.dp)
                    .background(color, CircleShape)
            )
            Spacer(Modifier.width(8.dp))
            Text(texto, style = MaterialTheme.typography.labelLarge)
        }
    }
}

// Etiqueta con el rol del usuario (ADMIN / PORTERO)
@Composable
fun InsigniaRol(rol: String) {
    val color = if (rol == BaseDatos.ROL_ADMIN) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
    Surface(shape = RoundedCornerShape(6.dp), color = color) {
        Text(
            text = rol,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

// Texto que entiende cualquier persona para cada tipo de evento
fun textoTipoEvento(tipo: String): String {
    return when (tipo) {
        "ACCESO_OK" -> "Acceso autorizado"
        "DENEGADO" -> "Acceso denegado"
        "LLAMANDO" -> "Llamado a portería"
        "ABIERTA" -> "Barrera abierta"
        "CERRADA" -> "Barrera cerrada"
        "MANUAL" -> "Apertura manual (botón)"
        "BLOQUEADO" -> "Peaje bloqueado"
        "DESBLOQUEADO" -> "Peaje desbloqueado"
        "APP_BLOQUEADA" -> "Control por app bloqueado"
        "APP_DESBLOQUEADA" -> "Control por app desbloqueado"
        else -> tipo
    }
}

fun colorTipoEvento(tipo: String): Color {
    return when (tipo) {
        "ACCESO_OK", "ABIERTA", "DESBLOQUEADO", "APP_DESBLOQUEADA" -> VerdeAbierta
        "DENEGADO", "BLOQUEADO", "APP_BLOQUEADA" -> RojoCerrada
        "LLAMANDO", "MANUAL" -> AmarilloLlamando
        else -> GrisSinDatos
    }
}

// Una fila de la lista de eventos
@Composable
fun FilaEvento(evento: EventoGuardado) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(12.dp)
                .background(colorTipoEvento(evento.tipo), CircleShape)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(textoTipoEvento(evento.tipo), fontWeight = FontWeight.SemiBold)
            // La tarjeta llega y se guarda enmascarada (**:**:3D:02)
            if (evento.uid != null) {
                Text("Tarjeta ${evento.uid}", style = MaterialTheme.typography.bodySmall)
            }
            Text(
                "#${evento.idArduino} - ${evento.segundo} s desde el encendido",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            formatearFecha(evento.recibido),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// Fecha y hora del telefono en que llego el evento, ej: "03-12 18:40:12"
fun formatearFecha(milisegundos: Long): String {
    return SimpleDateFormat("dd-MM HH:mm:ss", Locale.getDefault()).format(Date(milisegundos))
}

// Titulo de una seccion dentro de una pantalla
@Composable
fun TituloSeccion(texto: String) {
    Text(
        text = texto,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
    )
}

// Espacio vertical estandar entre elementos
@Composable
fun Separacion() {
    Spacer(Modifier.height(12.dp))
}

// Para alinear filas de botones del mismo ancho
val espacioBotones = Arrangement.spacedBy(12.dp)

// EVA4: muestra el codigo de recuperacion del administrador UNA sola vez.
// En la BD queda solo su hash, asi que si se pierde no se puede volver a ver.
@Composable
fun DialogoCodigoRecuperacion(codigo: String, alCerrar: () -> Unit) {
    AlertDialog(
        onDismissRequest = { },       // no se cierra tocando afuera: hay que leerlo
        title = { Text("Código de recuperación") },
        text = {
            Column {
                Text("Anótelo y guárdelo en un lugar seguro. Se muestra una sola vez.")
                Separacion()
                Text(
                    codigo,
                    style = MaterialTheme.typography.headlineSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Separacion()
                Text(
                    "Sirve para desbloquear la cuenta de administrador y cambiar la contraseña " +
                            "desde \"¿Olvidó su contraseña?\". Al usarlo se genera uno nuevo.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            TextButton(onClick = alCerrar) { Text("Ya lo anoté") }
        }
    )
}
