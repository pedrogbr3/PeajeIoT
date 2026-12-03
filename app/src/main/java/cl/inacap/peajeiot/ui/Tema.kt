package cl.inacap.peajeiot.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// ============================================================
// COLORES DE LA APP (Material 3)
// ============================================================

// Colores de la barrera: los mismos que los LEDs del prototipo
val VerdeAbierta = Color(0xFF2E7D32)
val RojoCerrada = Color(0xFFC62828)
val AmarilloLlamando = Color(0xFFF9A825)
val GrisSinDatos = Color(0xFF607D8B)
val GrisBloqueado = Color(0xFF37474F)

private val AzulPeaje = Color(0xFF1E3A5F)

private val ColoresClaros = lightColorScheme(
    primary = AzulPeaje,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E3FD),
    onPrimaryContainer = Color(0xFF0A1F36),
    secondary = Color(0xFF00796B),
    background = Color(0xFFF5F7FA),
    surface = Color.White,
    error = RojoCerrada
)

private val ColoresOscuros = darkColorScheme(
    primary = Color(0xFF9CC3F5),
    onPrimary = Color(0xFF0A1F36),
    primaryContainer = Color(0xFF1E3A5F),
    onPrimaryContainer = Color(0xFFD3E3FD),
    secondary = Color(0xFF80CBC4),
    error = Color(0xFFEF9A9A)
)

@Composable
fun TemaPeaje(contenido: @Composable () -> Unit) {
    val colores = if (isSystemInDarkTheme()) ColoresOscuros else ColoresClaros
    MaterialTheme(colorScheme = colores, content = contenido)
}
