package com.x9.remote

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt
import com.x9.remote.TvLink.Companion as K

/** An Android TV box remote on the phone (BoxKit), plus an air mouse that points with the phone's gyroscope. */
class MainActivity : Activity(), SensorEventListener {
    private lateinit var link: TvLink
    private lateinit var status: TextView
    private lateinit var dot: View
    private lateinit var tvName: TextView
    private lateinit var airBtn: ImageButton
    private lateinit var dpad: View
    private lateinit var airPad: View
    private val finder by lazy { TvFinder(this) }
    private val prefs by lazy { getSharedPreferences("remote", MODE_PRIVATE) }
    private val sensors by lazy { getSystemService(SENSOR_SERVICE) as SensorManager }
    private var airOn = false
    @Volatile private var pointing = false   // thumb on the pad: only then does motion move the cursor
    private var gain = 1f

    private val dp get() = resources.displayMetrics.density
    private val fg = 0xFFECECF2.toInt()
    private val muted = 0xFF8C8C99.toInt()
    private val violet = 0xFF7C4DFF.toInt()
    private val violetLight = 0xFFA78BFF.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        link = TvLink(prefs, { msg -> runOnUiThread { showState(msg) } }, { runOnUiThread { askCode() } })
        gain = prefs.getFloat("gain", 1f)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(px(22), px(30), px(22), px(26))
        }

        // Header: TV glyph, title + connection state, settings
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply { text = "TV Remote"; textSize = 20f; setTextColor(fg); typeface = Typeface.DEFAULT_BOLD })
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                dot = View(context).apply { background = circle(muted) }
                addView(dot, LinearLayout.LayoutParams(px(7), px(7)).apply { marginEnd = px(7) })
                status = TextView(context).apply { setTextColor(muted); textSize = 13f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
                addView(status)
            })
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(context).apply { setImageDrawable(icon(R.drawable.ic_tv, fg, 34)) },
                LinearLayout.LayoutParams(px(40), px(40)).apply { marginEnd = px(14) })
            addView(titles, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(roundBtn(R.drawable.ic_apps, 22, px(48)).apply {
                setOnClickListener { haptic(this); AppsSheet(this@MainActivity, link, ::launch).show() }
                (layoutParams as LinearLayout.LayoutParams).marginEnd = px(10)
            })
            addView(roundBtn(R.drawable.ic_settings, 22, px(48)).apply { setOnClickListener { haptic(this); settings() } })
        }
        col.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = px(26) })

        // Power .......... Air Mouse
        val power = roundBtn(R.drawable.ic_power, 28, px(66), tint = 0xFFFF4D5E.toInt(),
            bg = surface(GradientDrawable.OVAL, 0xFF3A1720.toInt(), 0xFF24101A.toInt(), 0x33FF4D5E))
        airBtn = roundBtn(R.drawable.ic_mouse, 26, px(66)).apply { setOnClickListener { haptic(this); setAir(!airOn) } }
        col.addView(LinearLayout(this).apply {
            addView(keyBtn(power, K.KEY_POWER)); addView(View(context), LinearLayout.LayoutParams(0, 1, 1f)); addView(airBtn)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // D-pad, or the pointing pad while Air Mouse is on (same place, same size)
        val pads = FrameLayout(this)
        dpad = DpadView(this); airPad = AirPadView(this).apply { visibility = View.GONE }
        pads.addView(dpad, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        pads.addView(airPad, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        col.addView(pads, LinearLayout.LayoutParams(px(268), px(268)).apply { topMargin = -px(22) })

        // Back .......... Home
        col.addView(LinearLayout(this).apply {
            setPadding(px(10), 0, px(10), 0)
            addView(keyBtn(roundBtn(R.drawable.ic_back, 26, px(58)), K.KEY_BACK))
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(keyBtn(roundBtn(R.drawable.ic_home, 26, px(58)), K.KEY_HOME))
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = -px(8) })

        // Vol- [keyboard] Vol+ (the keyboard sits where the remote has Assistant: the box has no mic)
        val kb = pill(R.drawable.ic_keyboard, surface(GradientDrawable.RECTANGLE, 0xFF2A1F55.toInt(), 0xFF1A1433.toInt(), violetLight))
            .apply { setOnClickListener { haptic(this); typeText() } }
        col.addView(LinearLayout(this).apply {
            addView(keyBtn(pill(R.drawable.ic_vol_down), K.KEY_VOLDOWN), LinearLayout.LayoutParams(0, px(52), 1.6f))
            addView(kb, LinearLayout.LayoutParams(0, px(52), 1f).apply { setMargins(px(12), 0, px(12), 0) })
            addView(keyBtn(pill(R.drawable.ic_vol_up), K.KEY_VOLUP), LinearLayout.LayoutParams(0, px(52), 1.6f))
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(22) })

        // App buttons as on the remote. YouTube opens SmartTube (ad-free); the remote's "TV App" opens JioHotstar.
        col.addView(LinearLayout(this).apply {
            addView(app("YouTube", R.drawable.ic_play_badge, null, plainCard(), "org.smarttube.stable"), cell(0))
            addView(app("NETFLIX", 0, "N", plainCard(), "com.netflix.mediaclient"), cell(1))
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(24) })
        col.addView(LinearLayout(this).apply {
            addView(app("Disney+", 0, null, surface(GradientDrawable.RECTANGLE, 0xFF173058.toInt(), 0xFF141A33.toInt(), 0x664F7BFF),
                "com.disney.disneyplus", serif = true), cell(0))
            addView(app("JioHotstar", R.drawable.ic_star_burst, null,
                surface(GradientDrawable.RECTANGLE, 0xFF3A2470.toInt(), 0xFF1E1638.toInt(), 0x88A78BFF.toInt()), "in.startv.hotstar"), cell(1))
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(12) })

        // Phone → TV: screen mirroring (the box's Miracast receiver + Samsung Smart View) and file copy
        col.addView(LinearLayout(this).apply {
            addView(action("Mirror phone", R.drawable.ic_cast) { mirror() }, cell(0))
            addView(action("Send files", R.drawable.ic_upload) { pickFiles() }, cell(1))
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(12) })

        // Connection bar
        tvName = TextView(this).apply {
            text = prefs.getString("name", "Your TV"); setTextColor(fg); textSize = 16f; maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val connect = Button(this).apply {
            text = "Reconnect"; textSize = 15f; isAllCaps = false; setTextColor(Color.WHITE)
            stateListAnimator = null; minHeight = 0; minimumHeight = 0
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFF6A3BF0.toInt(), 0xFF8A5CFF.toInt())).apply { cornerRadius = 40 * dp }
            setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, icon(R.drawable.ic_chevron_right, Color.WHITE, 18), null)
            compoundDrawablePadding = px(4); setPadding(px(20), 0, px(12), 0)
            setOnClickListener {
                haptic(this)
                connectAuto(host())
            }
        }
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = surface(GradientDrawable.RECTANGLE, 0xFF191922.toInt(), 0xFF121218.toInt(), 0x1FFFFFFF).apply { cornerRadius = 30 * dp }
            setPadding(px(20), px(7), px(7), px(7))
            addView(ImageView(context).apply { setImageDrawable(icon(R.drawable.ic_wifi, 0xFF34D399.toInt(), 22)) })
            addView(tvName, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = px(12) })
            setOnLongClickListener { typeAddress(); true }   // hidden fallback for a network that blocks discovery
            addView(View(context).apply { setBackgroundColor(0x22FFFFFF) }, LinearLayout.LayoutParams(px(1), px(26)).apply { marginEnd = px(12) })
            addView(connect, LinearLayout.LayoutParams(WRAP_CONTENT, px(46)))
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(30) })
        col.isFocusableInTouchMode = true; col.requestFocus()   // keep the keyboard down at start

        setContentView(ScrollView(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF0E0D18.toInt(), 0xFF08080D.toInt()))
            isVerticalScrollBarEnabled = false
            addView(col)
        })
        window.statusBarColor = 0xFF0E0D18.toInt(); window.navigationBarColor = 0xFF08080D.toInt()
    }

    /** The address typed or last used; if there is none, or it stops answering (the router gave the box a new IP), look the TV up on the Wi-Fi. */
    private fun connectAuto(host: String) {
        prefs.edit().putString("host", host).apply()
        if (host.isEmpty()) findTv() else link.connect(host) { runOnUiThread { findTv() } }
    }

    private fun findTv() {
        showState("Looking for your TV…")
        finder.find { ip ->
            if (ip == null) showState("No TV found. Same Wi-Fi? Network debugging on?")
            else { prefs.edit().putString("host", ip).apply(); link.connect(ip) }
        }
    }

    private fun host() = prefs.getString("host", "")!!

    /** Hold the bottom bar: type the TV's address by hand, for a network where the phone can't find it. */
    private fun typeAddress() {
        val f = EditText(this).apply { setText(host()); inputType = InputType.TYPE_CLASS_PHONE; hint = "e.g. 192.168.1.50" }
        AlertDialog.Builder(this).setTitle("TV address").setView(f)
            .setPositiveButton("Connect") { _, _ -> connectAuto(f.text.toString().trim()) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun showState(msg: String) {
        if (msg.startsWith("Connected to ")) msg.removePrefix("Connected to ").let { n ->
            tvName.text = n; prefs.edit().putString("name", n).apply()
        }
        val (text, c) = when {
            msg.startsWith("Connected to ") -> "Connected" to 0xFF34D399.toInt()
            msg.startsWith("Connecting") || msg.startsWith("Looking") -> msg to 0xFFFBBF24.toInt()
            else -> msg to 0xFFFF4D5E.toInt()
        }
        status.text = text; dot.background = circle(c)
    }

    override fun onStart() {
        super.onStart()
        connectAuto(host())
        if (airOn) startSensors()
    }

    override fun onStop() {
        super.onStop()
        sensors.unregisterListener(this)
        finder.stop()
        link.close()   // removes the virtual remote from the box; it comes back on return
    }

    // The phone's own volume keys turn the TV's volume.
    override fun onKeyDown(code: Int, e: KeyEvent): Boolean = volKey(code, true) || super.onKeyDown(code, e)
    override fun onKeyUp(code: Int, e: KeyEvent): Boolean = volKey(code, false) || super.onKeyUp(code, e)
    private fun volKey(code: Int, down: Boolean): Boolean {
        val k = when (code) { KeyEvent.KEYCODE_VOLUME_UP -> K.KEY_VOLUP; KeyEvent.KEYCODE_VOLUME_DOWN -> K.KEY_VOLDOWN; else -> return false }
        link.key(k, down); return true
    }

    // ---- air mouse ----------------------------------------------------------------------------

    private fun setAir(on: Boolean) {
        airOn = on
        airBtn.background = if (on) surface(GradientDrawable.OVAL, 0xFF6A3BF0.toInt(), 0xFF4A25C0.toInt(), violetLight) else roundBg()
        dpad.visibility = if (on) View.GONE else View.VISIBLE
        airPad.visibility = if (on) View.VISIBLE else View.GONE
        if (on) { startSensors(); link.center() } else { sensors.unregisterListener(this); pointing = false }
    }

    private fun startSensors() {
        val g = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE) ?: run { showState("This phone has no gyroscope"); return }
        lastT = 0L; sx = 0f; sy = 0f
        sensors.registerListener(this, g, 5000)   // 200 Hz
        sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)?.let { sensors.registerListener(this, it, 20000) }
    }

    private val up = floatArrayOf(0f, 0f, 1f)   // "up" in phone coordinates, from the gravity sensor
    private var lastT = 0L
    private var sx = 0f   // smoothed angular speeds, rad/s
    private var sy = 0f

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type == Sensor.TYPE_GRAVITY) {
            val n = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
            if (n > 1f) for (i in 0..2) up[i] = e.values[i] / n
            return
        }
        val t = e.timestamp
        if (lastT == 0L || !pointing) { lastT = t; sx = 0f; sy = 0f; return }
        val dt = ((t - lastT) / 1e9f).coerceAtMost(0.05f)
        lastT = t
        // Left/right = turning around the room's vertical axis (gyro projected on "up"), so it works however the
        // phone is held. Up/down = tipping the phone's top (gyro x).
        val yaw = e.values[0] * up[0] + e.values[1] * up[1] + e.values[2] * up[2]
        val pitch = e.values[0]
        // Light low-pass against hand tremor, then a dead zone and an acceleration curve:
        // slow turns are precise, quick flicks cross the screen.
        sx += (yaw - sx) * SMOOTH; sy += (pitch - sy) * SMOOTH
        link.addMotion(-curve(sx) * dt * PX_PER_RAD * gain, -curve(sy) * dt * PX_PER_RAD * gain)
    }

    private fun curve(w: Float): Float {
        val a = abs(w)
        if (a < DEAD) return 0f
        val v = a - DEAD
        return Math.copySign(v * (1f + ACCEL * v), w)
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    // ---- actions ------------------------------------------------------------------------------

    private fun settings() {
        val bar = SeekBar(this).apply {
            max = 30; progress = (gain * 10).toInt()   // 0.3x .. 3x
            progressTintList = ColorStateList.valueOf(violet); thumbTintList = ColorStateList.valueOf(violet)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    gain = p.coerceAtLeast(3) / 10f; prefs.edit().putFloat("gain", gain).apply()
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
            setPadding(px(24), px(16), px(24), px(8))
        }
        AlertDialog.Builder(this).setTitle("Air mouse speed").setView(bar).setPositiveButton("Done", null).show()
    }

    private fun typeText() {
        val field = EditText(this).apply { hint = "Text to type on the TV" }
        AlertDialog.Builder(this).setTitle("Type on TV").setView(field)
            .setPositiveButton("Send") { _, _ ->
                val t = field.text.toString()
                if (t.isNotEmpty()) link.send("TEXT " + android.util.Base64.encodeToString(t.toByteArray(), android.util.Base64.NO_WRAP))
            }
            .setNeutralButton("Delete") { _, _ -> link.send("DEL") }
            .setNegativeButton("Cancel", null).show()
        field.requestFocus()
    }

    private fun mirror() {
        // The box waits under its own name; then the phone's cast screen lists it.
        link.send("MIRROR")
        val tries = listOf(
            android.content.Intent().setClassName("com.samsung.android.smartmirroring", "com.samsung.android.smartmirroring.CastingActivity"),
            android.content.Intent(android.provider.Settings.ACTION_CAST_SETTINGS))
        for (i in tries) try { startActivity(i); return } catch (_: Exception) {}
        showState("Open Smart View from quick settings and pick " + prefs.getString("name", "your TV"))
    }

    private fun pickFiles() = startActivityForResult(
        android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
            .addCategory(android.content.Intent.CATEGORY_OPENABLE).putExtra(android.content.Intent.EXTRA_ALLOW_MULTIPLE, true), PICK)

    @Deprecated("Activity result API is overkill for one picker")
    override fun onActivityResult(req: Int, res: Int, data: android.content.Intent?) {
        super.onActivityResult(req, res, data)
        if (req != PICK || res != RESULT_OK || data == null) return
        val clip = data.clipData
        send(if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri } else listOfNotNull(data.data))
    }

    // Shared from another app ("Share → BoxKit Remote"). Handled after onStart's connect, so it queues behind it.
    override fun onNewIntent(i: android.content.Intent) { super.onNewIntent(i); setIntent(i) }
    override fun onResume() {
        super.onResume()
        val i = intent ?: return
        @Suppress("DEPRECATION") val uris = when (i.action) {
            android.content.Intent.ACTION_SEND -> listOfNotNull(i.getParcelableExtra<android.net.Uri>(android.content.Intent.EXTRA_STREAM))
            android.content.Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<android.net.Uri>(android.content.Intent.EXTRA_STREAM).orEmpty()
            else -> return
        }
        setIntent(android.content.Intent(android.content.Intent.ACTION_MAIN))   // don't send again on the next resume
        send(uris)
    }

    private fun send(uris: List<android.net.Uri>) {
        if (uris.isEmpty()) return
        var ok = 0; var left = uris.size
        uris.forEachIndexed { n, u ->
            val cols = arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE)
            val (name, size) = contentResolver.query(u, cols, null, null, null)?.use { c ->
                if (c.moveToFirst()) (c.getString(0) to (if (c.isNull(1)) -1L else c.getLong(1))) else null
            } ?: (null to -1L)
            val fileName = name ?: "file-${System.currentTimeMillis()}-$n"
            // Size unknown (rare): read it once to count. ponytail: holds the file in memory; fine for photos.
            val bytes = if (size < 0) runCatching { contentResolver.openInputStream(u)!!.use { it.readBytes() } }.getOrNull() else null
            val len = bytes?.size?.toLong() ?: size
            link.push(fileName, len, { bytes?.inputStream() ?: contentResolver.openInputStream(u)!! }) { good ->
                runOnUiThread {
                    if (good) ok++; left--
                    showState(if (left > 0) "Sending to TV… ${uris.size - left}/${uris.size}"
                        else if (ok == uris.size) "Connected to ${tvName.text}" else "Sent $ok of ${uris.size}. Check the connection.")
                    if (left == 0 && ok > 0) android.widget.Toast.makeText(this, "$ok file(s) in the TV's Download folder", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
        showState("Sending to TV… 0/${uris.size}")
    }

    private fun action(label: String, res: Int, go: () -> Unit) = app(label, res, null, plainCard(), "").apply {
        setOnClickListener { haptic(this); go() }
    }

    private fun launch(pkg: String) = link.send("LAUNCH $pkg")

    /** The TV is showing a 4-digit code: ask for it once; the phone remembers the pairing after that. */
    private fun askCode() {
        val f = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; hint = "4-digit code on the TV"; textSize = 22f }
        AlertDialog.Builder(this).setTitle("Pair with your TV").setMessage("Enter the code shown on the TV.").setView(f)
            .setPositiveButton("Pair") { _, _ -> link.pair(f.text.toString().trim()) }
            .setNegativeButton("Cancel", null).setCancelable(false).show()
        f.requestFocus()
    }

    // ---- views --------------------------------------------------------------------------------

    private fun px(v: Int) = (v * dp).toInt()
    private fun haptic(v: View) = v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    private fun circle(c: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c) }
    private fun icon(res: Int, tint: Int, sizeDp: Int) = getDrawable(res)!!.mutate().apply {
        setTint(tint); setBounds(0, 0, px(sizeDp), px(sizeDp))
    }

    /** A soft top-lit surface with a hairline edge, the look of every key. */
    private fun surface(shape: Int, top: Int, bottom: Int, edge: Int) =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom)).apply {
            this.shape = shape
            if (shape == GradientDrawable.RECTANGLE) cornerRadius = 22 * dp
            setStroke(maxOf(1, px(1)), edge)
        }
    private fun roundBg() = surface(GradientDrawable.OVAL, 0xFF22222D.toInt(), 0xFF15151C.toInt(), 0x1FFFFFFF)
    private fun plainCard() = surface(GradientDrawable.RECTANGLE, 0xFF1C1C26.toInt(), 0xFF14141B.toInt(), 0x1FFFFFFF)

    private fun roundBtn(res: Int, iconDp: Int, size: Int, tint: Int = fg, bg: GradientDrawable = roundBg()) = ImageButton(this).apply {
        setImageDrawable(icon(res, tint, iconDp)); background = bg; elevation = 6 * dp
        layoutParams = LinearLayout.LayoutParams(size, size)
    }

    private fun pill(res: Int, bg: GradientDrawable = surface(GradientDrawable.RECTANGLE, 0xFF1F1F29.toInt(), 0xFF15151C.toInt(), 0x1FFFFFFF)) =
        ImageButton(this).apply { setImageDrawable(icon(res, fg, 26)); background = bg.apply { cornerRadius = 26 * dp } }

    private fun cell(i: Int) = LinearLayout.LayoutParams(0, px(64), 1f).apply { if (i == 0) marginEnd = px(6) else marginStart = px(6) }

    /** An app card: an optional badge drawable or a big red letter before the name. */
    private fun app(label: String, badge: Int, letter: String?, bg: GradientDrawable, pkg: String, serif: Boolean = false) =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER; background = bg; isClickable = true
            if (badge != 0) addView(ImageView(context).apply {
                setImageDrawable(getDrawable(badge)!!.mutate().also { if (badge != R.drawable.ic_play_badge) it.setTint(Color.WHITE) })
            }, LinearLayout.LayoutParams(if (badge == R.drawable.ic_play_badge) px(32) else px(24), px(24)).apply { marginEnd = px(10) })
            if (letter != null) addView(TextView(context).apply {
                text = letter; textSize = 26f; setTextColor(0xFFE50914.toInt()); typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = px(10) })
            addView(TextView(context).apply {
                text = label; setTextColor(fg)
                if (serif) { textSize = 20f; typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC) }
                else { textSize = 17f; typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD) }
            })
            setOnClickListener { haptic(this); alpha = 0.7f; animate().alpha(1f).setDuration(200).start(); launch(pkg) }
        }

    /** Key down on touch, key up on release, so holding works (long-press OK, held volume). */
    @SuppressLint("ClickableViewAccessibility")
    private fun <T : View> keyBtn(b: T, code: Int): T = b.apply {
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { v.alpha = 0.7f; haptic(v); link.key(code, true) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.alpha = 1f; link.key(code, false) }
            }
            true
        }
    }

    /** The round D-pad: a dark disc with a violet rim, triangles on the ring, OK in the middle. */
    private inner class DpadView(ctx: Context) : View(ctx) {
        private val disc = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dp }
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 3 * dp; maskFilter = BlurMaskFilter(10 * dp, BlurMaskFilter.Blur.NORMAL)
        }
        private val okFill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val pressed = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x22A78BFF }
        private val arrow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD8D8E0.toInt() }
        private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fg; textSize = 20 * dp; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
        private val tri = Path()
        private var held = 0
        private var outer = 0f; private var inner = 0f

        init { setLayerType(LAYER_TYPE_SOFTWARE, null) }   // the blur glow needs it; the view is small and redraws only on touch

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            val c = w / 2f
            outer = c - 14 * dp; inner = outer * 0.40f
            disc.shader = RadialGradient(c, c * 0.7f, outer * 1.2f, 0xFF201C36.toInt(), 0xFF101018.toInt(), Shader.TileMode.CLAMP)
            val sweep = SweepGradient(c, c, intArrayOf(violetLight, 0x557C4DFF, 0xFF6A3BF0.toInt(), 0x557C4DFF, violetLight), null)
            rim.shader = sweep; glow.shader = sweep
            okFill.shader = LinearGradient(0f, c - inner, 0f, c + inner, 0xFF2A2440.toInt(), 0xFF16141F.toInt(), Shader.TileMode.CLAMP)
            val s = 9 * dp   // triangle pointing up, centred on 0,0
            tri.reset(); tri.moveTo(0f, -s); tri.lineTo(s, s * 0.7f); tri.lineTo(-s, s * 0.7f); tri.close()
        }

        override fun onDraw(c: Canvas) {
            val m = width / 2f
            c.drawCircle(m, m, outer, glow)
            c.drawCircle(m, m, outer, disc)
            if (held != 0 && held != K.KEY_SELECT) {   // light up the pressed quarter
                val start = when (held) { K.KEY_RIGHT -> -45f; K.KEY_DOWN -> 45f; K.KEY_LEFT -> 135f; else -> 225f }
                c.drawArc(RectF(m - outer, m - outer, m + outer, m + outer), start, 90f, true, pressed)
            }
            c.drawCircle(m, m, outer, rim)
            c.drawCircle(m, m, inner, glow)
            c.drawCircle(m, m, inner, okFill)
            if (held == K.KEY_SELECT) c.drawCircle(m, m, inner, pressed)
            c.drawCircle(m, m, inner, rim)
            val o = (outer + inner) / 2f
            for (deg in floatArrayOf(0f, 90f, 180f, 270f)) {
                c.save(); c.translate(m, m); c.rotate(deg); c.translate(0f, -o); c.drawPath(tri, arrow); c.restore()
            }
            c.drawText("OK", m, m + label.textSize / 3, label)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent.requestDisallowInterceptTouchEvent(true)
                    val dx = e.x - width / 2f; val dy = e.y - height / 2f
                    held = if (hypot(dx, dy) < inner) K.KEY_SELECT
                    else when (((Math.toDegrees(atan2(dy, dx).toDouble()) + 360 + 45) % 360).toInt() / 90) {
                        0 -> K.KEY_RIGHT; 1 -> K.KEY_DOWN; 2 -> K.KEY_LEFT; else -> K.KEY_UP
                    }
                    haptic(this); link.key(held, true); invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (held != 0) link.key(held, false); held = 0; invalidate() }
            }
            return true
        }
    }

    /**
     * Air Mouse pad. Hold a thumb on it and point the phone: the cursor follows only while held, so it never
     * drifts and you re-centre by lifting. A quick tap clicks; two fingers dragged up or down scroll.
     */
    private inner class AirPadView(ctx: Context) : View(ctx) {
        private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dp }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9A98B0.toInt(); textSize = 13 * dp; textAlign = Paint.Align.CENTER }
        private val mouse = icon(R.drawable.ic_mouse, violetLight, 44)
        private var downAt = 0L
        private var downX = 0f; private var downY = 0f
        private var scrollY = 0f
        private var twoFinger = false

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            bg.shader = RadialGradient(w / 2f, h * 0.4f, w * 0.7f, 0xFF201C36.toInt(), 0xFF101018.toInt(), Shader.TileMode.CLAMP)
            edge.shader = SweepGradient(w / 2f, h / 2f, intArrayOf(violetLight, 0x557C4DFF, violetLight), null)
        }

        override fun onDraw(c: Canvas) {
            val box = RectF(14 * dp, 14 * dp, width - 14 * dp, height - 14 * dp)
            c.drawRoundRect(box, 40 * dp, 40 * dp, bg)
            edge.alpha = if (pointing) 255 else 110
            c.drawRoundRect(box, 40 * dp, 40 * dp, edge)
            val s = px(22)
            mouse.setBounds(width / 2 - s, height / 2 - s - px(30), width / 2 + s, height / 2 + s - px(30)); mouse.draw(c)
            val y = height / 2f + px(34)
            c.drawText(if (pointing) "Pointing…" else "Hold and point the phone", width / 2f, y, text)
            c.drawText("Tap to click · two fingers to scroll", width / 2f, y + 20 * dp, text)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent.requestDisallowInterceptTouchEvent(true)   // the page must not scroll away from a held thumb
                    downAt = e.eventTime; downX = e.x; downY = e.y; twoFinger = false
                    pointing = true; haptic(this); invalidate()
                }
                MotionEvent.ACTION_POINTER_DOWN -> { twoFinger = true; pointing = false; scrollY = e.getY(0) }
                MotionEvent.ACTION_MOVE -> if (twoFinger && e.pointerCount >= 2) {
                    val step = px(28).toFloat()
                    val dy = e.getY(0) - scrollY
                    if (abs(dy) >= step) { link.scroll(if (dy > 0) 1 else -1); scrollY = e.getY(0) }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val tap = !twoFinger && e.eventTime - downAt < 220 && hypot(e.x - downX, e.y - downY) < px(12)
                    pointing = false; invalidate()
                    if (tap && e.actionMasked == MotionEvent.ACTION_UP) { link.key(K.BTN_LEFT, true); link.key(K.BTN_LEFT, false) }
                }
            }
            return true
        }
    }

    companion object {
        private const val DEAD = 0.015f       // rad/s: below this is hand tremor
        private const val SMOOTH = 0.35f      // low-pass weight per 200 Hz sample
        private const val ACCEL = 0.9f        // how much faster turns speed up the cursor
        private const val PICK = 7
        private const val PX_PER_RAD = 700f   // cursor pixels per radian at 1x, before acceleration
    }
}
