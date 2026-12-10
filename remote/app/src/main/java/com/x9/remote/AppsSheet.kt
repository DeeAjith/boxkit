package com.x9.remote

import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.Base64
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Full-screen list of the TV's apps: Recents (pin, close, close all) on top, every app below. The TV launcher
 * answers through its RemoteProvider, so pins and closes are the same ones the TV's own Recents menu shows.
 */
class AppsSheet(private val a: Activity, private val link: TvLink, private val launch: (String) -> Unit) {
    private class App(val pkg: String, val label: String, val pinned: Boolean, val icon: Bitmap?)

    private val dp = a.resources.displayMetrics.density
    private val fg = 0xFFECECF2.toInt()
    private val muted = 0xFF8C8C99.toInt()
    private val violet = 0xFF7C4DFF.toInt()
    private val dialog = Dialog(a, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen)
    private val recents = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val grid = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private var shownRecents = emptyList<App>()

    fun show() {
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(px(20), px(26), px(20), px(30)) }
        col.addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(a).apply { text = "Apps"; textSize = 22f; setTextColor(fg); typeface = Typeface.DEFAULT_BOLD },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(iconBtn(R.drawable.ic_close, 44) { dialog.dismiss() })
        })
        col.addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(section("Recent"), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(TextView(a).apply {
                text = "Close all"; textSize = 14f; setTextColor(0xFFA78BFF.toInt()); setPadding(px(12), px(8), 0, px(8))
                setOnClickListener { haptic(this); act(shownRecents.map { it.pkg }, "close") }
            })
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(18) })
        col.addView(recents)
        col.addView(section("All apps"), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(26); bottomMargin = px(8) })
        col.addView(grid)
        dialog.setContentView(ScrollView(a).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF0E0D18.toInt(), 0xFF08080D.toInt()))
            addView(col)
        })
        dialog.show()
        loadRecents()
        note(grid, "Loading…")
        link.request("APPS") { out -> a.runOnUiThread { fillGrid(parse(out)) } }
    }

    private fun loadRecents() {
        if (recents.childCount == 0) note(recents, "Loading…")
        link.request("RECENTS") { out -> a.runOnUiThread { fillRecents(parse(out)) } }
    }

    /** pin / unpin / close on the TV, then show the new Recents. Close also force-stops, for an app still on screen. */
    private fun act(pkgs: List<String>, method: String) {
        val safe = pkgs.filter { PKG.matches(it) }
        if (safe.isEmpty()) return
        for (p in safe) link.send(method.uppercase() + " " + p)
        loadRecents()   // same queue as the command above, so it sees the change
    }

    private fun fillRecents(list: List<App>?) {
        recents.removeAllViews(); shownRecents = list.orEmpty()
        if (list == null) return note(recents, "Can't reach the TV launcher. Is the box connected?")
        if (list.isEmpty()) return note(recents, "No recent apps")
        for (app in list) recents.addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = card(); setPadding(px(12), px(8), px(8), px(8))
            setOnClickListener { haptic(this); launch(app.pkg); dialog.dismiss() }
            addView(icon(app, 40))
            addView(TextView(a).apply {
                text = app.label; textSize = 16f; setTextColor(fg); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = px(14) })
            addView(iconBtn(R.drawable.ic_pin, 40, if (app.pinned) violet else 0, if (app.pinned) fg else muted) {
                act(listOf(app.pkg), if (app.pinned) "unpin" else "pin")
            })
            addView(iconBtn(R.drawable.ic_close, 40) { act(listOf(app.pkg), "close") },
                LinearLayout.LayoutParams(px(40), px(40)).apply { marginStart = px(6) })
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(8) })
    }

    private fun fillGrid(list: List<App>?) {
        grid.removeAllViews()
        if (list == null) return note(grid, "Can't reach the TV launcher. Is the box connected?")
        for (row in list.chunked(COLS)) grid.addView(LinearLayout(a).apply {
            for (app in row) addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, px(10), 0, px(10))
                setOnClickListener { haptic(this); launch(app.pkg); dialog.dismiss() }
                addView(icon(app, 54))
                addView(TextView(a).apply {
                    text = app.label; textSize = 12f; setTextColor(fg); gravity = Gravity.CENTER
                    maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(6) })
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            repeat(COLS - row.size) { addView(View(a), LinearLayout.LayoutParams(0, 1, 1f)) }
        })
    }

    // ---- parsing: `content query` prints "Row: N line=pkg<TAB>label<TAB>pinned<TAB>base64 png" --------------

    private fun parse(out: List<String>?): List<App>? {
        if (out == null) return null
        return out.mapNotNull { l ->
            val p = l.split('\t')
            if (p.size < 4) return@mapNotNull null
            val icon = icons.getOrPut(p[0]) {
                runCatching { Base64.decode(p[3], Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) } }.getOrNull()
            }
            App(p[0], p[1], p[2] == "1", icon)
        }
    }

    // ---- views ----------------------------------------------------------------------------------------------

    private fun px(v: Int) = (v * dp).toInt()
    private fun haptic(v: View) = v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    private fun card() = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF1C1C26.toInt(), 0xFF14141B.toInt())).apply {
        cornerRadius = 18 * dp; setStroke(maxOf(1, px(1)), 0x1FFFFFFF)
    }
    private fun section(t: String) = TextView(a).apply { text = t.uppercase(); textSize = 12f; letterSpacing = 0.1f; setTextColor(muted) }
    private fun note(into: LinearLayout, t: String) {
        into.removeAllViews(); into.addView(TextView(a).apply { text = t; textSize = 14f; setTextColor(muted); setPadding(0, px(10), 0, px(10)) })
    }
    private fun icon(app: App, sizeDp: Int) = ImageView(a).apply {
        if (app.icon != null) setImageBitmap(app.icon)
        else setImageDrawable(a.getDrawable(R.drawable.ic_apps)!!.mutate().apply { setTint(muted) })
        layoutParams = LinearLayout.LayoutParams(px(sizeDp), px(sizeDp))
    }
    private fun iconBtn(res: Int, sizeDp: Int, bg: Int = 0, tint: Int = fg, go: () -> Unit) = ImageButton(a).apply {
        setImageDrawable(a.getDrawable(res)!!.mutate().apply { setTint(tint) })
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (bg != 0) bg else 0xFF24242E.toInt()) }
        layoutParams = LinearLayout.LayoutParams(px(sizeDp), px(sizeDp))
        setOnClickListener { haptic(this); go() }
    }

    companion object {
        private const val COLS = 4
        private val PKG = Regex("^[A-Za-z0-9._]+$")
        private val icons = HashMap<String, Bitmap?>()   // icons don't change; keep them for the next open
    }
}
