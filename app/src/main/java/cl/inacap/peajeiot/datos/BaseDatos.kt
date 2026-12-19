package cl.inacap.peajeiot.datos

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import cl.inacap.peajeiot.bluetooth.EventoPeaje

// ============================================================
// BASE DE DATOS LOCAL (SQLite)
// ============================================================
// Tres tablas:
//   usuarios   -> quien puede entrar a la app (contrasena solo como hash + sal)
//   eventos    -> lo que informo el Arduino (se puede ver sin conexion)
//   pendientes -> comandos que se apretaron sin conexion (cola offline)
// Todo queda dentro del telefono: no se necesita internet.
//
// EVA4 (version 2 de la BD): la tabla usuarios suma el bloqueo definitivo
// (intentos_fallidos, bloqueado) y el codigo de recuperacion del
// administrador (solo su hash PBKDF2 + sal, igual que las contrasenas).

data class Usuario(
    val usuario: String,
    val hash: String,
    val sal: String,
    val rol: String,                        // "ADMIN" o "PORTERO"
    val intentosFallidos: Int = 0,          // errores seguidos de contrasena
    val bloqueado: Boolean = false,         // bloqueo definitivo (hasta que lo quite el admin)
    val hashRecuperacion: String? = null,   // null = no tiene codigo (porteros)
    val salRecuperacion: String? = null
) {
    val esAdmin: Boolean
        get() = rol == BaseDatos.ROL_ADMIN
}

data class EventoGuardado(
    val idArduino: Int,
    val segundo: Long,
    val tipo: String,
    val uid: String?,        // ya enmascarado
    val recibido: Long       // fecha/hora del telefono en que llego (milisegundos)
)

data class ComandoPendiente(
    val id: Long,
    val comando: String,
    val creado: Long         // milisegundos
)

class BaseDatos(context: Context) : SQLiteOpenHelper(context, "peaje.db", null, VERSION) {

    companion object {
        const val ROL_ADMIN = "ADMIN"
        const val ROL_PORTERO = "PORTERO"
        const val VERSION = 2     // 1 = EVA3, 2 = EVA4 (bloqueo y recuperacion)

        // Columnas que se leen siempre para armar un Usuario
        private const val COLUMNAS_USUARIO =
            "usuario, hash, sal, rol, intentos_fallidos, bloqueado, hash_recuperacion, sal_recuperacion"
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE usuarios (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                usuario TEXT NOT NULL UNIQUE,
                hash TEXT NOT NULL,
                sal TEXT NOT NULL,
                rol TEXT NOT NULL,
                intentos_fallidos INTEGER NOT NULL DEFAULT 0,
                bloqueado INTEGER NOT NULL DEFAULT 0,
                hash_recuperacion TEXT,
                sal_recuperacion TEXT)"""
        )
        // UNIQUE evita guardar dos veces el mismo evento
        // (llega en vivo como EVENTO y despues otra vez en el HISTORIAL)
        db.execSQL(
            """CREATE TABLE eventos (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                id_arduino INTEGER NOT NULL,
                seg INTEGER NOT NULL,
                tipo TEXT NOT NULL,
                uid TEXT,
                recibido INTEGER NOT NULL,
                UNIQUE(id_arduino, seg, tipo))"""
        )
        db.execSQL(
            """CREATE TABLE pendientes (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                comando TEXT NOT NULL,
                creado INTEGER NOT NULL)"""
        )
    }

    // Telefono que ya tenia la app de la EVA3 (version 1): se agregan las
    // columnas nuevas con ALTER TABLE, sin borrar los usuarios ni los eventos.
    // El admin antiguo no tiene codigo de recuperacion: se le genera uno la
    // proxima vez que entre (ver PeajeViewModel.iniciarSesion).
    override fun onUpgrade(db: SQLiteDatabase, versionAntigua: Int, versionNueva: Int) {
        if (versionAntigua < 2) {
            db.execSQL("ALTER TABLE usuarios ADD COLUMN intentos_fallidos INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE usuarios ADD COLUMN bloqueado INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE usuarios ADD COLUMN hash_recuperacion TEXT")
            db.execSQL("ALTER TABLE usuarios ADD COLUMN sal_recuperacion TEXT")
        }
    }

    // ---------------- Usuarios ----------------

    fun contarUsuarios(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM usuarios", null).use { cursor ->
            cursor.moveToFirst()
            return cursor.getInt(0)
        }
    }

    // Devuelve false si el nombre de usuario ya existe
    fun crearUsuario(usuario: String, hash: String, sal: String, rol: String): Boolean {
        val valores = ContentValues()
        valores.put("usuario", usuario)
        valores.put("hash", hash)
        valores.put("sal", sal)
        valores.put("rol", rol)
        return writableDatabase.insert("usuarios", null, valores) != -1L
    }

    fun buscarUsuario(usuario: String): Usuario? {
        // Se usa "?" (parametro) y no se pega el texto en el SQL: evita inyeccion SQL
        readableDatabase.rawQuery(
            "SELECT $COLUMNAS_USUARIO FROM usuarios WHERE usuario = ?",
            arrayOf(usuario)
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return leerUsuario(cursor)
        }
    }

    fun listarUsuarios(): List<Usuario> {
        val lista = mutableListOf<Usuario>()
        readableDatabase.rawQuery("SELECT $COLUMNAS_USUARIO FROM usuarios ORDER BY usuario", null).use { cursor ->
            while (cursor.moveToNext()) {
                lista.add(leerUsuario(cursor))
            }
        }
        return lista
    }

    // Arma un Usuario con la fila actual (mismo orden que COLUMNAS_USUARIO)
    private fun leerUsuario(cursor: Cursor): Usuario {
        return Usuario(
            usuario = cursor.getString(0),
            hash = cursor.getString(1),
            sal = cursor.getString(2),
            rol = cursor.getString(3),
            intentosFallidos = cursor.getInt(4),
            bloqueado = cursor.getInt(5) == 1,
            hashRecuperacion = if (cursor.isNull(6)) null else cursor.getString(6),
            salRecuperacion = if (cursor.isNull(7)) null else cursor.getString(7)
        )
    }

    // ---------------- Bloqueo definitivo (EVA4) ----------------

    // Suma un intento fallido y devuelve cuantos lleva seguidos
    fun sumarIntentoFallido(usuario: String): Int {
        writableDatabase.execSQL(
            "UPDATE usuarios SET intentos_fallidos = intentos_fallidos + 1 WHERE usuario = ?",
            arrayOf(usuario)
        )
        return buscarUsuario(usuario)?.intentosFallidos ?: 0
    }

    // Login correcto: los intentos vuelven a 0
    fun reiniciarIntentos(usuario: String) {
        val valores = ContentValues()
        valores.put("intentos_fallidos", 0)
        writableDatabase.update("usuarios", valores, "usuario = ?", arrayOf(usuario))
    }

    // Queda guardado en la BD: sobrevive a cerrar la app y a reiniciar el telefono
    fun bloquearUsuario(usuario: String) {
        val valores = ContentValues()
        valores.put("bloqueado", 1)
        writableDatabase.update("usuarios", valores, "usuario = ?", arrayOf(usuario))
    }

    fun desbloquearUsuario(usuario: String): Boolean {
        val valores = ContentValues()
        valores.put("bloqueado", 0)
        valores.put("intentos_fallidos", 0)
        return writableDatabase.update("usuarios", valores, "usuario = ?", arrayOf(usuario)) == 1
    }

    // Nueva contrasena (hash y sal NUEVOS). Tambien desbloquea la cuenta.
    fun cambiarContrasena(usuario: String, hash: String, sal: String): Boolean {
        val valores = ContentValues()
        valores.put("hash", hash)
        valores.put("sal", sal)
        valores.put("bloqueado", 0)
        valores.put("intentos_fallidos", 0)
        return writableDatabase.update("usuarios", valores, "usuario = ?", arrayOf(usuario)) == 1
    }

    // Se guarda solo el hash del codigo de recuperacion, nunca el codigo
    fun guardarCodigoRecuperacion(usuario: String, hash: String, sal: String) {
        val valores = ContentValues()
        valores.put("hash_recuperacion", hash)
        valores.put("sal_recuperacion", sal)
        writableDatabase.update("usuarios", valores, "usuario = ?", arrayOf(usuario))
    }

    // ---------------- Eventos ----------------

    // Devuelve true si el evento era nuevo (false si ya estaba guardado)
    fun guardarEvento(evento: EventoPeaje): Boolean {
        val valores = ContentValues()
        valores.put("id_arduino", evento.idArduino)
        valores.put("seg", evento.segundo)
        valores.put("tipo", evento.tipo)
        valores.put("uid", evento.uid)
        valores.put("recibido", System.currentTimeMillis())
        val id = writableDatabase.insertWithOnConflict("eventos", null, valores, SQLiteDatabase.CONFLICT_IGNORE)
        return id != -1L
    }

    // Eventos del mas nuevo al mas antiguo. filtroTipo = "" trae todos.
    fun listarEventos(filtroTipo: String, limite: Int): List<EventoGuardado> {
        val lista = mutableListOf<EventoGuardado>()
        val sql: String
        val argumentos: Array<String>
        if (filtroTipo.isEmpty()) {
            sql = "SELECT id_arduino, seg, tipo, uid, recibido FROM eventos ORDER BY id DESC LIMIT ?"
            argumentos = arrayOf(limite.toString())
        } else {
            sql = "SELECT id_arduino, seg, tipo, uid, recibido FROM eventos WHERE tipo = ? ORDER BY id DESC LIMIT ?"
            argumentos = arrayOf(filtroTipo, limite.toString())
        }
        readableDatabase.rawQuery(sql, argumentos).use { cursor ->
            while (cursor.moveToNext()) {
                lista.add(
                    EventoGuardado(
                        idArduino = cursor.getInt(0),
                        segundo = cursor.getLong(1),
                        tipo = cursor.getString(2),
                        uid = if (cursor.isNull(3)) null else cursor.getString(3),
                        recibido = cursor.getLong(4)
                    )
                )
            }
        }
        return lista
    }

    // ---------------- Cola de comandos pendientes ----------------

    fun agregarPendiente(comando: String) {
        val valores = ContentValues()
        valores.put("comando", comando)
        valores.put("creado", System.currentTimeMillis())
        writableDatabase.insert("pendientes", null, valores)
    }

    // Del mas antiguo al mas nuevo (se envian en el orden en que se apretaron)
    fun listarPendientes(): List<ComandoPendiente> {
        val lista = mutableListOf<ComandoPendiente>()
        readableDatabase.rawQuery("SELECT id, comando, creado FROM pendientes ORDER BY id", null).use { cursor ->
            while (cursor.moveToNext()) {
                lista.add(ComandoPendiente(cursor.getLong(0), cursor.getString(1), cursor.getLong(2)))
            }
        }
        return lista
    }

    fun borrarPendiente(id: Long) {
        writableDatabase.delete("pendientes", "id = ?", arrayOf(id.toString()))
    }

    fun contarPendientes(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM pendientes", null).use { cursor ->
            cursor.moveToFirst()
            return cursor.getInt(0)
        }
    }
}
