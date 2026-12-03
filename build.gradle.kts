// Archivo de compilacion de nivel superior: solo declara los plugins que usan los modulos.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
