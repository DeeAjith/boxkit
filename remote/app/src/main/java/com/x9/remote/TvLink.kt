package com.x9.remote

import android.content.SharedPreferences
import android.util.Base64
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * One connection to the BoxKit receiver in the TV's launcher (RemoteServer there): a line per command over TCP.
 * The first time, the TV shows a 4-digit code; after that the phone logs in with the token it got for it.
 * No adb and no debugging on the phone.
 */
class TvLink(
    private val prefs: SharedPreferences,
    private val onState: (String) -> Unit,
    private val needCode: () -> Unit,
) {
    private val io = Executors.newSingleThreadExecutor()   // every write in order, off the UI thread
    private var sock: Socket? = null
    private var input: InputStream? = null
    private var out: OutputStream? = null
    var host = ""
        private set

    /** [onFail], if given, runs instead of the error message, so the caller can look for the TV. */
    fun connect(host: String, onFail: (() -> Unit)? = null) = io.execute {
        drop()
        this.host = host
        try {
            onState("Connecting…")
            val s = Socket().apply { connect(InetSocketAddress(host, PORT), 4000); tcpNoDelay = true }
            sock = s; input = BufferedInputStream(s.getInputStream()); out = s.getOutputStream()
            write("HELLO " + prefs.getString("token", "none"))
            val r = readLine()
            when {
                r == null -> throw java.io.IOException("closed")
                r.startsWith("OK ") -> onState("Connected to " + r.removePrefix("OK "))
                else -> { write("PAIRREQ"); readLine(); onState("Enter the code shown on your TV"); needCode() }
            }
        } catch (e: Exception) {
            drop()
            if (onFail != null) onFail() else onState("Can't reach the TV")
        }
    }

    fun pair(code: String) = io.execute {
        try {
            write("PAIR $code")
            val r = readLine() ?: throw java.io.IOException("closed")
            if (r.startsWith("TOKEN ")) {
                val p = r.split(" ", limit = 3)
                prefs.edit().putString("token", p[1]).apply()
                onState("Connected to " + p.getOrElse(2) { "TV" })
            } else { onState("Wrong code, try again"); needCode() }
        } catch (e: Exception) { lost() }
    }

    /** Fire-and-forget command. */
    fun send(line: String) = io.execute { try { write(line) } catch (e: Exception) { lost() } }

    /** A command whose answer is lines up to END (the apps lists); null when the TV can't be reached. */
    fun request(line: String, done: (List<String>?) -> Unit) = io.execute {
        done(try {
            write(line)
            generateSequence { readLine() }.takeWhile { it != "END" }.toList()
        } catch (e: Exception) { lost(); null })
    }

    fun key(code: Int, down: Boolean) = send("KEY $code ${if (down) 1 else 0}")
    fun move(dx: Int, dy: Int) = send("MOVE $dx $dy")
    fun scroll(steps: Int) = send("WHEEL $steps")
    fun center() = send("CENTER")

    // Air mouse: the gyro adds motion at its own rate (200 Hz); a fixed ~120 Hz tick sends what built up as one
    // event, so the TV gets a steady stream instead of a burst per sensor sample. Fractions carry over.
    private val ticker = Executors.newSingleThreadScheduledExecutor()
    private var pendX = 0f
    private var pendY = 0f
    @Synchronized fun addMotion(dx: Float, dy: Float) { pendX += dx; pendY += dy }
    @Synchronized private fun takeMotion(): Pair<Int, Int> {
        val x = pendX.toInt(); val y = pendY.toInt()
        pendX -= x; pendY -= y
        return x to y
    }
    init {
        ticker.scheduleAtFixedRate({
            val (x, y) = takeMotion()
            if (x != 0 || y != 0) move(x, y)
        }, 8, 8, TimeUnit.MILLISECONDS)
    }

    /**
     * Copies a file into the TV's Download folder. Runs in line with key presses, so the remote waits while a big
     * file goes over. ponytail: one queue; give uploads their own connection if waiting on long copies gets annoying.
     */
    fun push(name: String, size: Long, open: () -> InputStream, done: (Boolean) -> Unit) = io.execute {
        try {
            val o = out ?: return@execute done(false)
            write("FILE $size " + Base64.encodeToString(name.toByteArray(), Base64.NO_WRAP))
            var left = size
            open().use { src ->
                val buf = ByteArray(64 * 1024)
                while (left > 0) {
                    val n = src.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) break
                    o.write(buf, 0, n); left -= n
                }
            }
            while (left > 0) { val pad = minOf(left, 65536L).toInt(); o.write(ByteArray(pad)); left -= pad }   // file shrank: keep the stream in step
            o.flush()
            done(readLine() == "OK")
        } catch (e: Exception) { lost(); done(false) }
    }

    fun close() = io.execute { drop() }

    private fun lost() { drop(); onState("Disconnected. Tap Reconnect.") }

    private fun drop() {
        try { sock?.close() } catch (_: Exception) {}
        sock = null; input = null; out = null
    }

    private fun write(line: String) {
        val o = out ?: throw java.io.IOException("not connected")
        o.write((line + "\n").toByteArray()); o.flush()
    }

    private fun readLine(): String? {
        val i = input ?: return null
        val b = java.io.ByteArrayOutputStream()
        while (true) {
            val c = i.read()
            if (c < 0) return if (b.size() == 0) null else b.toString("UTF-8")
            if (c == '\n'.code) return b.toString("UTF-8").trim()
            b.write(c)
        }
    }

    companion object {
        const val PORT = 7777
        const val KEY_UP = 103; const val KEY_DOWN = 108; const val KEY_LEFT = 105; const val KEY_RIGHT = 106
        const val KEY_SELECT = 353; const val KEY_BACK = 158; const val KEY_HOME = 172
        const val KEY_VOLDOWN = 114; const val KEY_VOLUP = 115; const val KEY_POWER = 116
        const val BTN_LEFT = 272; const val BTN_RIGHT = 273
    }
}
