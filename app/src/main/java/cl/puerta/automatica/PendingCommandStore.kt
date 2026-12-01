package cl.puerta.automatica

import android.content.Context
import org.json.JSONArray

/**
 * Cola persistente de comandos pendientes.
 *
 * Se guarda como JSON en SharedPreferences para sobrevivir al cierre de la app y poder
 * sincronizarse con el ESP32 cuando se restablezca la conexión. El tamaño se limita para
 * mantener el almacenamiento acotado y evitar crecer sin control si el equipo está lejos.
 */
class PendingCommandStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): MutableList<String> {
        val raw = prefs.getString(KEY_QUEUE, null) ?: return mutableListOf()
        return runCatching {
            val array = JSONArray(raw)
            MutableList(array.length()) { index -> array.getString(index) }
        }.getOrElse { mutableListOf() }
    }

    fun save(commands: List<String>) {
        val array = JSONArray()
        commands.take(MAX_COMMANDS).forEach { array.put(it) }
        // commit() garantiza que la cola quede en disco antes de que la app pueda cerrarse.
        prefs.edit().putString(KEY_QUEUE, array.toString()).commit()
    }

    companion object {
        /** Capacidad máxima de la cola local (aprox. 50 * 8 bytes + overhead JSON). */
        const val MAX_COMMANDS = 50
        private const val PREFS_NAME = "puerta_pending"
        private const val KEY_QUEUE = "queue"
    }
}
