package bg.autorec

import android.accessibilityservice.AccessibilityService
import android.app.NotificationChannel
import android.app.NotificationManager
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Натиска "Запис" в Google Phone по време на разговор.
 *
 * Разлики спрямо v1:
 *  - Не зависи само от UI събития: щом аудио режимът стане RINGTONE/IN_CALL, пуска цикъл
 *    (на ~400ms), който сам чете прозорците на набирача -> работи и когато няма нови събития.
 *  - Не "изгаря" опити: кликва само ако бутонът е активен (isEnabled). Така при изходящо
 *    обаждане, докато още звъни (бутонът е сив), не се губят опитите.
 *  - Не приема клика за успех: успех е само когато бутонът смени надписа си на "Спри/Stop/Записва се".
 *    Ако не го види - повтаря.
 *  - Ако екранът е изгаснал (сензор за близост / ухо) - събужда го за кратко, за да може
 *    прозорецът на набирача да е интерактивен, и кликва веднага.
 */
class AutoRecordService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private val logLines = ArrayList<String>()
    private val seen = LinkedHashSet<String>()
    private var events = 0

    private var polling = false
    private var sessionStart = 0L
    private var lastClick = 0L
    private var lastWake = 0L
    private var menuOpenedAt = 0L
    private var menuOpenedByUs = false
    private var clicks = 0
    private var connectedAt = 0L      // първо виждане на АКТИВЕН бутон за запис = разговорът е вдигнат
    private var inCallSince = 0L
    private var alerted = false
    private var callId = 0L
    private var callName: String? = null
    private var callIn = false
    private var debugLabels = false
    private var callRecorded = false   // записът вече тръгна в това обаждане - не стартирай нова сесия
    private var xRecord = emptyList<String>()
    private var xMore = emptyList<String>()
    private var xActive = emptyList<String>()

    private val markers = listOf("mute", "speaker", "keypad", "заглуш", "високоговор", "клавиат")
    private val dialerPkgs = setOf("com.google.android.dialer", "com.android.dialer")

    private lateinit var audio: AudioManager
    private lateinit var power: PowerManager

    private val modeListener = AudioManager.OnModeChangedListener { mode ->
        handler.post { onAudioMode(mode) }
    }

    override fun onServiceConnected() {
        audio = getSystemService(AUDIO_SERVICE) as AudioManager
        power = getSystemService(POWER_SERVICE) as PowerManager
        if (Build.VERSION.SDK_INT >= 31) {
            try { audio.addOnModeChangedListener(mainExecutor, modeListener) } catch (_: Throwable) {}
        }
        createChannels()
        WatchdogJob.schedule(this)
        statusNotification("AutoRecord е готов", "Чака обаждане", false)
        addLog("Услугата е свързана (v1.5.1)")
        runCleanup()
        save()
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 31) try { audio.removeOnModeChangedListener(modeListener) } catch (_: Throwable) {}
        handler.removeCallbacksAndMessages(null)
        try { getSystemService(NotificationManager::class.java).cancel(1) } catch (_: Throwable) {}
        super.onDestroy()
    }

    override fun onInterrupt() {}

    private fun onAudioMode(mode: Int) {
        if (mode == AudioManager.MODE_NORMAL) { resetCall(); endSession("Разговорът приключи") }
        else if (!callRecorded && (mode == AudioManager.MODE_RINGTONE || mode == AudioManager.MODE_IN_CALL)) startSession()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        events++
        if (polling) return   // по време на разговор работи цикълът, не прави излишна работа
        // резервен старт (SDK < 31 или пропуснат listener)
        val m = audio.mode
        if (m == AudioManager.MODE_NORMAL) resetCall()
        if (!polling && !callRecorded && (m == AudioManager.MODE_RINGTONE || m == AudioManager.MODE_IN_CALL)) startSession()
        if (events % 20 == 0) save()
    }

    private fun startSession() {
        if (polling) return
        polling = true
        sessionStart = System.currentTimeMillis()
        if (callId == 0L) { callId = sessionStart; callName = null; CallStore.add(this, callId, if (audio.mode == AudioManager.MODE_RINGTONE) "in" else "out"); callIn = audio.mode == AudioManager.MODE_RINGTONE }
        clicks = 0
        menuOpenedByUs = false
        connectedAt = 0L; inCallSince = 0L; alerted = false
        debugLabels = Cfg.prefs(this).getBoolean("debug_labels", false)
        xRecord = Cfg.words(this, "w_record"); xMore = Cfg.words(this, "w_more"); xActive = Cfg.words(this, "w_active")
        addLog("Старт на разговор, режим=${audio.mode}")
        save()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    private fun endSession(reason: String) {
        if (!polling) return
        polling = false
        handler.removeCallbacks(tick)
        addLog(reason)
        save()
        runCleanup()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!polling) return
            val now = System.currentTimeMillis()
            val mode = audio.mode
            if (mode == AudioManager.MODE_NORMAL) { resetCall(); endSession("Режим NORMAL - край"); return }
            if (mode == AudioManager.MODE_IN_CALL && inCallSince == 0L) inCallSince = now
            checkFailure(now)
            if (now - sessionStart > 180_000) { endSession("Отказвам се след 3 мин."); return }
            try { step(now, mode) } catch (t: Throwable) { addLog("Грешка: ${t.javaClass.simpleName}") }
            handler.postDelayed(this, if (now - sessionStart < 30_000) 400L else 1000L)
        }
    }

    private fun step(now: Long, mode: Int) {
        if (mode == AudioManager.MODE_RINGTONE && !callIn && callId != 0L) {
            callIn = true
            CallStore.update(this, callId) { o -> o.put("dir", "in") }
        }
        // 1. Екран изгасен (до ухото)? Събуди за кратко, но само докато разговорът е вече "в линия".
        if (mode == AudioManager.MODE_IN_CALL && !power.isInteractive && now - lastWake > 3_000) {
            lastWake = now
            @Suppress("DEPRECATION")
            val wl = power.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "autorec:wake")
            wl.acquire(3_000)
            addLog("Събуждам екрана")
        }

        // 2. Събери надписите от прозорците на набирача.
        val nodes = ArrayList<Pair<String, AccessibilityNodeInfo>>()
        val roots = ArrayList<AccessibilityNodeInfo>()
        for (w in windows) {
            val r = w.root ?: continue
            if (r.packageName?.toString() in dialerPkgs) roots.add(r)
        }
        if (roots.isEmpty()) rootInActiveWindow?.let { if (it.packageName?.toString() in dialerPkgs) roots.add(it) }
        if (roots.isEmpty()) return
        roots.forEach { collect(it, nodes) }

        if (debugLabels) for ((label, _) in nodes) if (seen.size < 150) seen.add(label)

        if (callId != 0L && callName == null) {
            extractCaller(nodes)?.let { (n, sub) ->
                callName = n
                CallStore.update(this, callId) { o -> o.put("name", n).put("sub", sub) }
            }
        }

        val inCall = nodes.any { (l, _) -> markers.any { l.contains(it) } }

        // 3. Записът вече тече?
        if (nodes.any { (l, _) -> isActive(l) }) {
            if (menuOpenedByUs) { performGlobalAction(GLOBAL_ACTION_BACK); menuOpenedByUs = false }
            callRecorded = true
            if (callId != 0L) CallStore.update(this, callId) { o -> if (!o.has("rec")) o.put("rec", now) }
            statusNotification("Записът тече ✓", "AutoRecord", true)
            vibrate(longArrayOf(0, 150))
            endSession("Записът тече (след $clicks клик/а)")
            return
        }

        // 4. Активен бутон "Запис"
        // кандидати: първо елементът с id "..button_record", после текстовете; пробва всички докато някой кликне
        val recs = nodes.filter { (l, n) -> isRecord(l) && n.isEnabled }.sortedBy { if (it.first.contains("button_record")) 0 else 1 }
        if (recs.isNotEmpty()) {
            if (now - lastClick >= 1_200 && clicks < 20) {
                lastClick = now; clicks++
                var okLabel: String? = null
                for (r in recs) { if (clickNode(r.second)) { okLabel = r.first; break } }
                if (okLabel != null) {
                    if (connectedAt == 0L) connectedAt = now   // алармата се брои от успешния клик
                    addLog("Клик запис: успех ($okLabel)")
                } else addLog("Клик запис: неуспех (${recs.size} кандидата)")
            }
            return
        }

        // 5. Бутонът е скрит в менюто "Още"
        if (inCall) {
            if (menuOpenedByUs && now - menuOpenedAt > 3_000) {
                // менюто не помогна - затвори и опитай пак
                performGlobalAction(GLOBAL_ACTION_BACK); menuOpenedByUs = false
            }
            if (!menuOpenedByUs && now - lastClick >= 1_200) {
                val more = nodes.firstOrNull { (l, n) -> isMore(l) && n.isEnabled }
                if (more != null) {
                    lastClick = now
                    val ok = clickNode(more.second)
                    addLog("Клик меню \"${more.first}\": $ok")
                    if (ok) { menuOpenedByUs = true; menuOpenedAt = now }
                }
            }
        }
        save()
    }

    private fun collect(n: AccessibilityNodeInfo?, out: MutableList<Pair<String, AccessibilityNodeInfo>>) {
        if (n == null) return
        val parts = listOfNotNull(n.text?.toString(), n.contentDescription?.toString(), n.viewIdResourceName)
        for (p in parts) {
            val s = p.trim().lowercase()
            if (s.isNotEmpty()) out.add(s to n)
        }
        for (i in 0 until n.childCount) collect(n.getChild(i), out)
    }

    private fun clickNode(node: AccessibilityNodeInfo?): Boolean {
        var n = node
        while (n != null) {
            if (n.isClickable && n.isEnabled) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            n = n.parent
        }
        return false
    }

    private fun isActive(l: String) =
        l.contains("stop") || l.contains("спир") || l.contains("спри") || l.contains("записва се") || l.contains("се записва") || l == "recording" ||
            xActive.any { l.contains(it) }

    private fun isRecord(l: String) =
        l.length < 60 && !isActive(l) &&
            (l.contains("record") || l.contains("запис") || l.contains("запиш") || xRecord.any { l.contains(it) })

    private fun isMore(l: String) =
        l == "още" || l.startsWith("още ") || l == "повече" || l.startsWith("повече опции") ||
            l == "more" || l.startsWith("more ") || l.contains("more options") || xMore.any { l == it || l.startsWith("$it ") }

    // ---------- известия, вибрация, чистене ----------
    private fun checkFailure(now: Long) {
        if (alerted) return
        val noButtonLong = inCallSince > 0 && now - inCallSince > 45_000
        val buttonButNoRecord = connectedAt > 0 && now - connectedAt > 8_000
        if (buttonButNoRecord || noButtonLong) {
            alerted = true
            val why = if (buttonButNoRecord) "бутонът е натиснат, но записът не тръгна" else "не виждам бутон за запис"
            addLog("ТРЕВОГА: $why")
            if (callId != 0L) CallStore.update(this, callId) { o -> o.put("alert", why) }
            alertNotification("Записът НЕ тръгна", why)
            vibrate(longArrayOf(0, 400, 200, 400))
        }
    }

    private fun resetCall() {
        callRecorded = false
        if (callId != 0L) {
            val id = callId; val t = System.currentTimeMillis()
            CallStore.update(this, id) { o -> o.put("end", t) }
            callId = 0L; callName = null
        }
    }

    /** Име и подредица на обаждащия се от екрана на набирача (contact_grid_*). */
    private fun extractCaller(nodes: List<Pair<String, AccessibilityNodeInfo>>): Pair<String, String>? {
        fun after(key: String): String? {
            val i = nodes.indexOfFirst { it.first == key }
            if (i < 0) return null
            for (j in i + 1 until nodes.size) {
                val l = nodes[j].first
                if (l.startsWith("contact_grid")) return null
                if (l.contains(":id/") || l.startsWith("снимка на контакта") || l.startsWith("com.google")) continue
                val n = nodes[j].second
                return (n.text ?: n.contentDescription)?.toString()?.trim()
            }
            return null
        }
        val name = after("contact_grid_middle_row") ?: return null
        return name to (after("contact_grid_bottom_row") ?: "")
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("status", "Състояние", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel("alert", "Тревоги", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun statusNotification(title: String, text: String, autoHide: Boolean) {
        try {
            val b = android.app.Notification.Builder(this, "status")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle(title).setContentText(text)
                .setOngoing(!autoHide)
            if (autoHide) b.setTimeoutAfter(6_000)
            getSystemService(NotificationManager::class.java).notify(1, b.build())
        } catch (_: Throwable) {}
    }

    private fun alertNotification(title: String, text: String) {
        try {
            val b = android.app.Notification.Builder(this, "alert")
                .setSmallIcon(android.R.drawable.ic_dialog_alert).setContentTitle(title).setContentText(text)
                .setAutoCancel(true)
            getSystemService(NotificationManager::class.java).notify(2, b.build())
        } catch (_: Throwable) {}
    }

    private fun vibrate(pattern: LongArray) {
        try {
            @Suppress("DEPRECATION")
            val v = getSystemService(Vibrator::class.java)
            v.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } catch (_: Throwable) {}
    }

    private fun runCleanup() {
        Thread {
            val r = try { Cleanup.run(this) } catch (_: Throwable) { null }
            if (r != null) handler.post { addLog(r); save() }
        }.start()
    }

    private fun addLog(s: String) {
        if (logLines.isNotEmpty() && logLines.last().substring(9) == s) return   // без повтарящи се редове
        logLines.add(java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date()) + " " + s)
        while (logLines.size > 60) logLines.removeAt(0)
    }

    private fun save() {
        getSharedPreferences("diag", MODE_PRIVATE).edit()
            .putInt("events", events)
            .putLong("time", System.currentTimeMillis())
            .putString("labels", if (debugLabels) seen.joinToString(" | ") else "")
            .putString("log", logLines.joinToString("\n"))
            .apply()
    }
}
