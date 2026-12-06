package bg.autorec

import android.accessibilityservice.AccessibilityService
import android.media.AudioManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class AutoRecordService : AccessibilityService() {

    private var done = false
    private var attempts = 0
    private var lastTry = 0L
    private var menuOpenedByUs = false

    private val recordLabels = setOf(
        "record", "record call", "start recording",
        "запис", "запис на разговор", "запис на обаждане", "записване"
    )
    private val activeLabels = setOf(
        "stop recording", "recording", "спиране на записа",
        "спри записа", "записва се"
    )
    private val moreLabels = setOf(
        "more", "more options", "още", "още опции",
        "допълнителни опции", "повече опции"
    )

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        if (audio.mode == AudioManager.MODE_NORMAL) {
            done = false
            attempts = 0
            menuOpenedByUs = false
            return
        }
        if (done) return

        // Събираме възлите от всички прозорци на набирача (включително изскачащото меню)
        val nodes = ArrayList<Pair<AccessibilityNodeInfo, String>>()
        for (w in windows) {
            val r = w.root ?: continue
            val pkg = r.packageName?.toString()
            if (pkg == "com.google.android.dialer" || pkg == "com.android.dialer") {
                collect(r, nodes)
            }
        }
        if (nodes.isEmpty()) return

        // Записът вече тече
        if (nodes.any { it.second in activeLabels }) {
            done = true
            if (menuOpenedByUs) {
                performGlobalAction(GLOBAL_ACTION_BACK) // затваря менюто
                menuOpenedByUs = false
            }
            return
        }

        val now = System.currentTimeMillis()
        if (now - lastTry < 1200 || attempts >= 10) return

        // 1) Бутонът "Запис" е видим (на екрана или в отвореното меню)
        val record = nodes.firstOrNull { it.second in recordLabels }
        if (record != null) {
            lastTry = now
            attempts++
            if (clickNode(record.first)) {
                done = true
                menuOpenedByUs = false
            }
            return
        }

        // 2) Не се вижда - отваряме менюто "Още"
        val more = nodes.firstOrNull { it.second in moreLabels }
        if (more != null) {
            lastTry = now
            attempts++
            if (clickNode(more.first)) menuOpenedByUs = true
        }
    }

    private fun collect(
        node: AccessibilityNodeInfo?,
        out: MutableList<Pair<AccessibilityNodeInfo, String>>
    ) {
        if (node == null) return
        val label = (node.text ?: node.contentDescription)
            ?.toString()?.trim()?.lowercase()
        if (!label.isNullOrEmpty()) out.add(node to label)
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

    override fun onInterrupt() {}
}
