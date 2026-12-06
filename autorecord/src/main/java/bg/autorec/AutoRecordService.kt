package bg.autorec

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.media.AudioManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class AutoRecordService : AccessibilityService() {

    private var done = false
    private var attempts = 0
    private var lastTry = 0L
    private var lastEvent = 0L
    private var lastSave = 0L
    private var menuOpenedByUs = false
    private var events = 0
    private val seen = LinkedHashSet<String>()
    private val logLines = ArrayList<String>()

    private val callMarkers = listOf(
        "mute", "speaker", "keypad", "заглуш", "високоговор", "клавиат"
    )

    override fun onServiceConnected() {
        addLog("Услугата е свързана")
        save(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val now = System.currentTimeMillis()
        events++

        // Ако отдавна няма събития от набирача, това е нов разговор
        if (now - lastEvent > 8000) {
            done = false
            attempts = 0
            menuOpenedByUs = false
        }
        lastEvent = now

        val nodes = ArrayList<Pair<AccessibilityNodeInfo, String>>()
        try {
            for (w in windows) {
                val r = w.root ?: continue
                val pkg = r.packageName?.toString()
                if (pkg == "com.google.android.dialer" || pkg == "com.android.dialer") {
                    collect(r, nodes)
                }
            }
        } catch (e: Exception) {
            addLog("Грешка при четене: " + e.javaClass.simpleName)
        }
        if (nodes.isEmpty()) {
            save(false)
            return
        }
        for (n in nodes) {
            if (seen.size < 100) seen.add(n.second)
        }

        val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val inCall = audio.mode != AudioManager.MODE_NORMAL ||
            nodes.any { n -> callMarkers.any { n.second.contains(it) } }
        if (!inCall || done) {
            save(false)
            return
        }

        if (nodes.any { isActive(it.second) }) {
            done = true
            addLog("Записът тече")
            if (menuOpenedByUs) {
                performGlobalAction(GLOBAL_ACTION_BACK)
                menuOpenedByUs = false
            }
            save(true)
            return
        }

        if (now - lastTry < 1200 || attempts >= 10) {
            save(false)
            return
        }

        val record = nodes.firstOrNull { isRecord(it.second) }
        if (record != null) {
            lastTry = now
            attempts++
            val ok = clickNode(record.first)
            addLog("Натиснат запис \"" + record.second + "\": " + ok)
            if (ok) {
                done = true
                menuOpenedByUs = false
            }
            save(true)
            return
        }

        val more = nodes.firstOrNull { isMore(it.second) }
        if (more != null) {
            lastTry = now
            attempts++
            val ok = clickNode(more.first)
            addLog("Натиснато меню \"" + more.second + "\": " + ok)
            if (ok) menuOpenedByUs = true
            save(true)
            return
        }

        if (attempts == 0) addLog("Не намирам Запис или Още")
        save(false)
    }

    private fun isActive(l: String): Boolean =
        l.contains("stop") || l.contains("спир") || l.contains("спри") ||
            l.contains("записва се") || l == "recording"

    private fun isRecord(l: String): Boolean =
        l.length <= 40 && !isActive(l) &&
            (l.contains("record") || l.contains("запис") || l.contains("запиш"))

    private fun isMore(l: String): Boolean =
        l == "още" || l.startsWith("още ") || l == "повече" ||
            l.startsWith("повече опции") || l == "more" ||
            l.startsWith("more ") || l.contains("more options")

    private fun collect(
        node: AccessibilityNodeInfo?,
        out: MutableList<Pair<AccessibilityNodeInfo, String>>
    ) {
        if (node == null) return
        val t = node.text?.toString()?.trim()?.lowercase()
        val d = node.contentDescription?.toString()?.trim()?.lowercase()
        if (!t.isNullOrEmpty()) out.add(node to t)
        if (!d.isNullOrEmpty() && d != t) out.add(node to d)
        for (i in 0 until node.childCount) collect(node.getChild(i), out)
    }

    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = node
        while (n != null) {
            if (n.isClickable) {
                return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            n = n.parent
        }
        return false
    }

    private fun addLog(s: String) {
        logLines.add(s)
        while (logLines.size > 15) logLines.removeAt(0)
    }

    private fun save(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastSave < 1500) return
        lastSave = now
        getSharedPreferences("diag", Context.MODE_PRIVATE).edit()
            .putInt("events", events)
            .putLong("time", now)
            .putString("labels", seen.joinToString(" | "))
            .putString("log", logLines.joinToString("\n"))
            .apply()
    }

    override fun onInterrupt() {}
}
