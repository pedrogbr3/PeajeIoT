package cl.inacap.peajeiot

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import cl.inacap.peajeiot.ui.TemaPeaje

// Unica Activity de la app: todas las pantallas son funciones Compose
// y se cambian con Navigation Compose (ver NavegacionApp.kt).
class MainActivity : ComponentActivity() {

    // El ViewModel sobrevive a la rotacion de pantalla
    private val viewModel: PeajeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TemaPeaje {
                NavegacionApp(viewModel)
            }
        }
    }

    // La app vuelve a estar a la vista
    override fun onStart() {
        super.onStart()
        viewModel.alVolverPrimerPlano()
    }

    // La app paso a segundo plano: se detienen heartbeat, sensor y conexion
    // (energia). Si solo se esta girando la pantalla no se corta nada.
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            viewModel.alIrSegundoPlano()
        }
    }
}
