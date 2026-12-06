package bg.autorec

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** История на обажданията: id (старт), name, sub, rec (кога тръгна записът), end, alert. */
object CallStore {
    private const val K = "calls"
    private const val MAX = 300
    private fun p(c: Context) = c.getSharedPreferences("history", Context.MODE_PRIVATE)

    @Synchronized private fun load(c: Context): JSONArray =
        try { JSONArray(p(c).getString(K, "[]")) } catch (_: Throwable) { JSONArray() }

    @Synchronized private fun save(c: Context, a: JSONArray) { p(c).edit().putString(K, a.toString()).apply() }

    @Synchronized fun add(c: Context, id: Long, dir: String = "") {
        val a = load(c)
        a.put(JSONObject().put("id", id).put("dir", dir))
        while (a.length() > MAX) a.remove(0)
        save(c, a)
    }

    @Synchronized fun update(c: Context, id: Long, f: (JSONObject) -> Unit) {
        val a = load(c)
        for (i in a.length() - 1 downTo 0) {
            val o = a.getJSONObject(i)
            if (o.optLong("id") == id) { f(o); save(c, a); return }
        }
    }

    /** най-новите първи */
    @Synchronized fun all(c: Context): List<JSONObject> {
        val a = load(c)
        return (a.length() - 1 downTo 0).map { a.getJSONObject(it) }
    }

    @Synchronized fun clear(c: Context) { save(c, JSONArray()) }
}
