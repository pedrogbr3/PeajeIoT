# Reglas de R8 (ProGuard) para el build release.
#
# La app no usa reflexion, serializacion ni librerias que la necesiten
# (SQLite se usa directo con SQLiteOpenHelper y las rutas de navegacion
# son texto), asi que bastan las reglas por defecto de Android
# (proguard-android-optimize.txt) mas las que traen las librerias AndroidX.
#
# Para que los errores del release se puedan leer en Logcat se conservan
# los numeros de linea; el nombre del archivo original se oculta.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
