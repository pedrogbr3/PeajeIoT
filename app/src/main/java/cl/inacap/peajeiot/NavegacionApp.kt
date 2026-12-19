package cl.inacap.peajeiot

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import cl.inacap.peajeiot.ui.DialogoCodigoRecuperacion
import cl.inacap.peajeiot.ui.PantallaAjustes
import cl.inacap.peajeiot.ui.PantallaConexion
import cl.inacap.peajeiot.ui.PantallaHistorial
import cl.inacap.peajeiot.ui.PantallaLogin
import cl.inacap.peajeiot.ui.PantallaPanel
import cl.inacap.peajeiot.ui.PantallaRecuperar
import cl.inacap.peajeiot.ui.PantallaRegistro

// Rutas de la app (recorrido del usuario):
//   login -> conexion -> panel -> historial / ajustes
//   login -> registro (crear el primer administrador)
//   login -> recuperar (codigo de recuperacion del administrador, EVA4)
object Rutas {
    const val LOGIN = "login"
    const val REGISTRO = "registro"
    const val CONEXION = "conexion"
    const val PANEL = "panel"
    const val HISTORIAL = "historial"
    const val AJUSTES = "ajustes"
    const val RECUPERAR = "recuperar"
}

@Composable
fun NavegacionApp(viewModel: PeajeViewModel) {
    val navController = rememberNavController()

    // EVA4: el codigo de recuperacion se muestra encima de cualquier pantalla
    // (despues de crear el admin, de recuperar la contrasena o, en un telefono
    // que venia de la EVA3, la primera vez que entra el admin)
    val codigo = viewModel.codigoParaMostrar
    if (codigo != null) {
        DialogoCodigoRecuperacion(codigo = codigo, alCerrar = { viewModel.codigoVisto() })
    }

    NavHost(navController = navController, startDestination = Rutas.LOGIN) {
        composable(Rutas.LOGIN) {
            PantallaLogin(
                viewModel = viewModel,
                alEntrar = {
                    // Se saca el login de la pila: "atras" no vuelve al login
                    navController.navigate(Rutas.CONEXION) {
                        popUpTo(Rutas.LOGIN) { inclusive = true }
                    }
                },
                alCrearAdministrador = { navController.navigate(Rutas.REGISTRO) },
                alOlvidarContrasena = { navController.navigate(Rutas.RECUPERAR) }
            )
        }
        composable(Rutas.RECUPERAR) {
            PantallaRecuperar(viewModel = viewModel, alTerminar = { navController.popBackStack() })
        }
        composable(Rutas.REGISTRO) {
            PantallaRegistro(viewModel = viewModel, alTerminar = { navController.popBackStack() })
        }
        composable(Rutas.CONEXION) {
            PantallaConexion(
                viewModel = viewModel,
                alIrAlPanel = { navController.navigate(Rutas.PANEL) { launchSingleTop = true } },
                alIrAlHistorial = { navController.navigate(Rutas.HISTORIAL) },
                alCerrarSesion = { cerrarSesion(viewModel, navController) }
            )
        }
        composable(Rutas.PANEL) {
            PantallaPanel(
                viewModel = viewModel,
                alIrAConexion = { navController.popBackStack(Rutas.CONEXION, inclusive = false) },
                alIrAlHistorial = { navController.navigate(Rutas.HISTORIAL) },
                alIrAAjustes = { navController.navigate(Rutas.AJUSTES) },
                alCerrarSesion = { cerrarSesion(viewModel, navController) }
            )
        }
        composable(Rutas.HISTORIAL) {
            PantallaHistorial(viewModel = viewModel, alVolver = { navController.popBackStack() })
        }
        composable(Rutas.AJUSTES) {
            PantallaAjustes(
                viewModel = viewModel,
                alVolver = { navController.popBackStack() },
                alCrearPortero = { navController.navigate(Rutas.REGISTRO) },
                alCerrarSesion = { cerrarSesion(viewModel, navController) }
            )
        }
    }
}

// Cierra la sesion y vuelve al login borrando toda la pila de pantallas
private fun cerrarSesion(viewModel: PeajeViewModel, navController: NavHostController) {
    viewModel.cerrarSesion()
    navController.navigate(Rutas.LOGIN) {
        popUpTo(0) { inclusive = true }
    }
}
