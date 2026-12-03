package cl.inacap.peajeiot.datos

import android.content.ContentValues
import android.content.Context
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

data class Usuario(
    val usuario: String,
    val hash: String,
    val sal: String,
    val rol: String          // "ADMIN" o "PORTERO"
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

class BaseDatos(context: Context) : SQLiteOpenHelper(context, "peaje.db", null, 1) {

    companion object {
        const val ROL_ADMIN = "ADMIN"
        const val ROL_PORTERO = "PORTERO"
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE usuarios (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                usuario TEXT NOT NULL UNIQUE,
                hash TEXT NOT NULL,
                sal TEXT NOT NULL,
                rol TEXT NOT NULL)"""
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

    override fun onUpgrade(db: SQLiteDatabase, versionAntigua: Int, versionNueva: Int) {
        // Version 1: todavia no hay cambios de estructura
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
            "SELECT usuario, hash, sal, rol FROM usuarios WHERE usuario = ?",
            arrayOf(usuario)
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return Usuario(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3))
        }
    }

    fun listarUsuarios(): List<Usuario> {
        val lista = mutableListOf<Usuario>()
        readableDatabase.rawQuery("SELECT usuario, hash, sal, rol FROM usuarios ORDER BY usuario", null).use { cursor ->
            while (cursor.moveToNext()) {
                lista.add(Usuario(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3)))
            }
        }
        return lista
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
