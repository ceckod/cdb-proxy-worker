package bg.autorec

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

/**
 * Трие аудио файлове, по-стари от N дни, в избрана от потребителя папка (само първо ниво).
 * ВАЖНО: Google Phone пази записите в собствено частно хранилище - то НЕ е достъпно оттук.
 * Това работи за папки в споделеното хранилище (други набирачи, рекордери, ръчно копирани записи).
 */
object Cleanup {
    private val ext = listOf(".m4a", ".mp3", ".wav", ".amr", ".aac", ".ogg", ".3gp", ".opus", ".flac")

    fun run(c: Context): String? {
        val p = Cfg.prefs(c)
        val tree = p.getString("tree_uri", null) ?: return null
        val days = p.getInt("days", 30)
        if (days <= 0) return null
        val now = System.currentTimeMillis()
        if (now - p.getLong("last_cleanup", 0L) < 12 * 3600_000L) return null
        p.edit().putLong("last_cleanup", now).apply()
        val treeUri = Uri.parse(tree)
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_MIME_TYPE)
        val limit = now - days * 86_400_000L
        var deleted = 0; var scanned = 0
        try {
            c.contentResolver.query(children, cols, null, null, null)?.use { cur ->
                val victims = ArrayList<String>()
                while (cur.moveToNext()) {
                    val id = cur.getString(0); val name = cur.getString(1).lowercase()
                    val mod = cur.getLong(2); val mime = cur.getString(3) ?: ""
                    scanned++
                    val audio = mime.startsWith("audio/") || ext.any { name.endsWith(it) }
                    if (audio && mod in 1 until limit) victims.add(id)
                }
                for (id in victims) {
                    try {
                        if (DocumentsContract.deleteDocument(c.contentResolver, DocumentsContract.buildDocumentUriUsingTree(treeUri, id))) deleted++
                    } catch (_: Throwable) {}
                }
            }
        } catch (t: Throwable) { return "Чистене: грешка ${t.javaClass.simpleName}" }
        return "Чистене: изтрити $deleted от $scanned файла (над $days дни)"
    }
}
