package com.dipesh.weludo

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import kotlin.math.sqrt

class MainActivity : Activity(), GameHost, SensorEventListener {

    private lateinit var prefs: SharedPreferences
    private lateinit var sound: Sound
    private var board: BoardView? = null
    private var dialog: AlertDialog? = null
    private var sensors: SensorManager? = null
    private var lastShake = 0L

    private val types = Array(10) { if (it == 0) PType.HUMAN else PType.BOT }
    private var seats = 4   // 4 = square board, 5..10 = star boards
    private val speedNames = arrayOf("Slow", "Normal", "Fast", "Turbo")
    private val speedVals = floatArrayOf(1.5f, 1f, 0.6f, 0.35f)
    private var speedIdx = 1
    private var safeStars = true
    private var threeSixes = true
    private var autoMove = true
    private var soundOn = true
    private var musicOn = false
    private lateinit var music: Music
    private var shakeOn = true
    private var instantRoll = false
    private var lowFx = false
    private var teamCount = 0   // 0 = no teams, otherwise how many teams
    private var gfx = 0   // graphics: 0 high, 1 low effects, 2 performance (low effects, 30 frames a second, reduced resolution)
    private var emotesOn = true
    private var turnToast = false
    private var powerAll = false
    private var pwMask = -1   // which power-ups may appear (bit per power)
    private var powerOn = false   // power-ups switched on in the game set-up sheet (remembered)
    private var pwFreq = 2    // how often they appear: 0 very rare .. 4 very often

    private val avatarViews = arrayOfNulls<AvatarView>(10)
    private var updateInfo: Updater.Info? = null
    private var updateBtn: TextView? = null
    private var downloading = false

    private val dialogTheme = android.R.style.Theme_DeviceDefault_Dialog_Alert

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Art.init(this)
        Crash.install(File(filesDir, "crash.txt"), try { Updater.currentBuild(this) } catch (e: Exception) { 0 })
        prefs = getSharedPreferences("weludo", Context.MODE_PRIVATE)
        loadSettings()
        sound = Sound(this)
        music = Music(this)
        music.enabled = musicOn
        music.start()
        Thread { Art.warm() }.start()   // warm up 3D pawn sprites off the UI thread
        sound.enabled = soundOn
        sensors = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        showMenu()
        showProblemReport()
    }

    /** If something went wrong last time, show the saved report once so it can be copied and sent. */
    private fun showProblemReport() {
        val f = Crash.file ?: return
        if (!f.exists()) return
        val txt = try { f.readText() } catch (e: Exception) { "" }
        f.delete()
        if (txt.isBlank()) return
        AlertDialog.Builder(this, dialogTheme)
            .setTitle("Problem report")
            .setMessage("The game hit an error last time. Tap Copy and send the text so it can be fixed.\n\n" + txt.take(1800))
            .setPositiveButton("Copy") { _, _ ->
                (getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                    .setPrimaryClip(android.content.ClipData.newPlainText("WeLudo error", txt.take(6000)))
                Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    // ---------- settings ----------
    private fun loadSettings() {
        prefs.getString("types", null)?.split(",")?.forEachIndexed { i, s ->
            if (i < 10) runCatching { types[i] = PType.valueOf(s) }
        }
        speedIdx = prefs.getInt("speed", 1).coerceIn(0, 3)
        safeStars = prefs.getBoolean("safe", true)
        threeSixes = prefs.getBoolean("three", true)
        autoMove = prefs.getBoolean("auto", true)
        soundOn = prefs.getBoolean("sound", true)
        musicOn = prefs.getBoolean("music", false)
        Palette.apply(Palette.parse(prefs.getString("colors_rgb", null)))
        shakeOn = prefs.getBoolean("shake", true)
        instantRoll = prefs.getBoolean("instant", false)
        lowFx = prefs.getBoolean("lowfx", false)
        val isTv = (getSystemService(Context.UI_MODE_SERVICE) as? android.app.UiModeManager)?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
        gfx = prefs.getInt("gfx", if (isTv) 2 else if (lowFx) 1 else 0).coerceIn(0, 2)   // TV boxes start in performance mode
        lowFx = gfx >= 1
        emotesOn = prefs.getBoolean("emotes", true)
        turnToast = prefs.getBoolean("turnToast", false)
        for (i in 0..9) Palette.custom[i] = prefs.getString("name_$i", null)
        powerAll = prefs.getBoolean("powerAll", false)
        pwMask = prefs.getInt("pwMask", -1)
        pwFreq = prefs.getInt("pwFreq", 2).coerceIn(0, 7)
        powerOn = prefs.getBoolean("powerOn", false)
        teamCount = prefs.getInt("teams", 0).coerceIn(0, 5)
        seats = prefs.getInt("seats", 4).coerceIn(4, 10)
    }

    private fun saveSettings() {
        prefs.edit()
            .putString("types", types.joinToString(",") { it.name })
            .putInt("speed", speedIdx).putBoolean("safe", safeStars).putBoolean("three", threeSixes)
            .putBoolean("auto", autoMove).putBoolean("sound", soundOn).putBoolean("music", musicOn).putBoolean("shake", shakeOn)
            .putBoolean("instant", instantRoll).putBoolean("lowfx", lowFx).putInt("gfx", gfx).putBoolean("emotes", emotesOn).putBoolean("turnToast", turnToast)
            .apply()
    }

    // ---------- UI helpers ----------
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun bg(color: Int): StateListDrawable {
        fun glossy(top: Int, bottom: Int, strokeC: Int, sw: Int, pressed: Boolean): android.graphics.drawable.Drawable {
            val r = dp(18).toFloat()
            val shadow = GradientDrawable().apply { cornerRadius = r; setColor(darken(bottom, 0.35f)) }
            val face = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom)).apply {
                cornerRadius = r; setStroke(sw, strokeC)
            }
            val shine = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x55FFFFFF, 0x00FFFFFF)).apply { cornerRadius = r }
            val ld = android.graphics.drawable.LayerDrawable(arrayOf(shadow, face, shine))
            val depth = if (pressed) dp(1) else dp(4)
            ld.setLayerInset(0, 0, depth, 0, 0)
            ld.setLayerInset(1, 0, if (pressed) depth else 0, 0, depth)
            ld.setLayerInset(2, dp(6), (if (pressed) depth else 0) + dp(3), dp(6), dp(22))
            return ld
        }
        val top = lighten(color, 0.3f)
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), glossy(color, darken(color, 0.1f), 0, 0, true))
            addState(intArrayOf(android.R.attr.state_focused), glossy(lighten(color, 0.45f), lighten(color, 0.1f), Color.WHITE, dp(3), false))
            addState(intArrayOf(), glossy(top, color, 0x33FFFFFF, dp(1), false))
        }
    }

    private fun button(label: String, color: Int = 0xFF2A3157.toInt(), size: Float = 17f, onClick: (TextView) -> Unit): TextView {
        val tv = TextView(this)
        tv.text = label
        tv.setTextColor(Color.WHITE)
        tv.textSize = size
        tv.typeface = Typeface.DEFAULT_BOLD
        tv.gravity = Gravity.CENTER
        tv.setPadding(dp(16), dp(13), dp(16), dp(13))
        tv.background = bg(color)
        tv.isFocusable = true
        tv.isClickable = true
        tv.setOnClickListener { sound.play("click"); onClick(tv) }
        tv.setOnFocusChangeListener { v, f -> v.animate().scaleX(if (f) 1.04f else 1f).scaleY(if (f) 1.04f else 1f).setDuration(120).start() }
        tv.setOnTouchListener { v, ev ->   // a springy press
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(70).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(android.view.animation.OvershootInterpolator(3f)).start()
            }
            false
        }
        return tv
    }

    /** A clear white outline on whatever the TV remote has selected. */
    private fun ring(v: View, focused: Boolean, radiusDp: Int = 14) {
        if (android.os.Build.VERSION.SDK_INT >= 23)
            v.foreground = if (focused) GradientDrawable().apply { cornerRadius = dp(radiusDp).toFloat(); setColor(0x26FFFFFF); setStroke(dp(3), Color.WHITE) } else null
    }

    /** Puts a small artwork icon at the left of a button. */
    private fun leftIcon(tv: TextView, res: Int) {
        val d = androidx_free_drawable(res) ?: return
        d.setBounds(0, 0, dp(30), dp(30))
        tv.setCompoundDrawables(d, null, null, null); tv.compoundDrawablePadding = dp(6)
    }
    @Suppress("DEPRECATION")
    private fun androidx_free_drawable(res: Int): android.graphics.drawable.Drawable? = try { resources.getDrawable(res) } catch (e: Exception) { null }

    private var animateMenu = true
    /** Slides a column's children up into place one after another. */
    private fun cascade(group: ViewGroup, startDelay: Long) {
        for (i in 0 until group.childCount) {
            val v = group.getChildAt(i)
            v.alpha = 0f; v.translationY = dp(26).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay(startDelay + i * 45L).setDuration(320)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
        }
    }

    private fun lp(top: Int = 10) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun label(s: String, size: Float, color: Int = Color.WHITE) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); gravity = Gravity.CENTER
    }

    private fun typeLabel(t: PType) = when (t) { PType.HUMAN -> "🙂  Player"; PType.BOT -> "🤖  Computer"; PType.OFF -> "—  None" }

    // ---------- menu ----------
    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(16))
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x30FFFFFF, 0x14FFFFFF)).apply {
            cornerRadius = dp(22).toFloat(); setStroke(dp(1), 0x40FFFFFF)
        }
    }

    private fun sectionTitle(s: String) = label(s, 12f, 0xB3FFFFFF.toInt()).apply {
        gravity = Gravity.START; letterSpacing = 0.12f; typeface = Typeface.DEFAULT_BOLD
    }

    /** Big two-line mode card button. */
    /** A mode tile: artwork on the left, title and a one-line description on the right. */
    private fun modeCard(title: String, sub: String, color: Int, icon: Int = 0, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = bg(color); setPadding(dp(7), dp(6), dp(8), dp(10))
            isFocusable = true; isClickable = true
        }
        if (icon != 0) {
            val iv = android.widget.ImageView(this); iv.setImageResource(icon)
            row.addView(iv, LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(6) })
        }
        val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        txt.addView(label(title, if (icon != 0) 15f else 18f).apply { gravity = if (icon != 0) Gravity.START else Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD; maxLines = 2 })
        txt.addView(label(sub, 11f, 0xE6FFFFFF.toInt()).apply { gravity = if (icon != 0) Gravity.START else Gravity.CENTER; maxLines = 2 }, lp(2))
        row.addView(txt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.setOnClickListener { sound.play("click"); onClick() }
        row.setOnFocusChangeListener { v, f -> v.animate().scaleX(if (f) 1.04f else 1f).scaleY(if (f) 1.04f else 1f).setDuration(120).start() }
        row.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(70).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(android.view.animation.OvershootInterpolator(3f)).start()
            }
            false
        }
        return row
    }

    /** A settings-style row: text on the left, an On/Off pill on the right; the whole row toggles. */
    private fun switchRow(text: String, initial: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        var on = initial
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(0x26FFFFFF); setStroke(dp(1), 0x40FFFFFF) }
            isFocusable = true; isClickable = true
        }
        val pill = label("", 13f).apply { typeface = Typeface.DEFAULT_BOLD; setPadding(dp(16), dp(6), dp(16), dp(6)) }
        fun paint() {
            pill.text = if (on) "On" else "Off"
            pill.background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(if (on) 0xFF2E7D32.toInt() else 0xFF5B5A8C.toInt()) }
        }
        paint()
        row.addView(label(text, 14f).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(10) })
        row.addView(pill)
        row.setOnClickListener { on = !on; paint(); sound.play("click"); onChange(on) }
        row.setOnFocusChangeListener { v, f -> ring(v, f, 18); v.animate().scaleX(if (f) 1.03f else 1f).scaleY(if (f) 1.03f else 1f).setDuration(120).start() }
        return row
    }

    private fun iconButton(icon: String, name: String, onClick: () -> Unit) = button("$icon\n$name", 0xFF3D3A9E.toInt(), 13f) { onClick() }.apply {
        setPadding(dp(4), dp(10), dp(4), dp(12))
    }

    private fun showMenu() {
        board?.dispose()
        board = null
        dialog?.dismiss()
        val dm = resources.displayMetrics
        val wide = dm.widthPixels > dm.heightPixels && dm.widthPixels / dm.density >= 640
        val root = FrameLayout(this)
        root.addView(MenuBgView(this, lowFx), FrameLayout.LayoutParams(-1, -1))
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        val outer = LinearLayout(this)
        outer.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        outer.setPadding(dp(20), dp(20), dp(20), dp(24))
        val maxW = if (wide) dp(1100) else dp(560)
        scroll.addView(outer, FrameLayout.LayoutParams(minOf(dm.widthPixels, maxW), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val right = if (wide) LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } else left
        if (wide) {
            outer.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.1f).apply { rightMargin = dp(20) })
            outer.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        } else outer.addView(left, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))

        // header
        left.addView(MenuHeaderView(this), LinearLayout.LayoutParams(-1, dp(if (wide) 210 else 190)))

        val ub = button("", 0xFF00897B.toInt(), 16f) { startUpdate() }
        ub.visibility = View.GONE
        left.addView(ub, lp(12))
        updateBtn = ub
        updateInfo?.let { showUpdateButton(it) }

        var first: View? = null
        val saved = Game.load(prefs.getString("save", null))
        if (saved != null) {
            val mode = saved.label()
            val b = modeCard("▶  CONTINUE", "$mode · resume where you left off", 0xFF2E7D32.toInt()) { startGame(saved) }
            left.addView(b, lp(14)); first = b
        }

        // game modes: a two-column grid of equal tiles
        left.addView(sectionTitle("PLAY"), lp(20))
        // every mode opens the same set-up sheet, where power-ups can be switched on or off for that game
        val classic = modeCard("Classic", "Traditional rules", 0xFFFF6D00.toInt(), R.drawable.art_mode_classic) { newGame(Mode.CLASSIC) }
        val tiles = listOf(
            classic,
            modeCard("Quick", "First 2 tokens home", 0xFF00BFA5.toInt(), R.drawable.art_mode_quick) { newGame(Mode.QUICK) },
            modeCard("5 Minutes", "Best score on the clock", 0xFF2979FF.toInt(), R.drawable.art_mode_timed) { newGame(Mode.TIMED) },
            modeCard("2 Min Each", "2 minutes per player", 0xFF7C4DFF.toInt(), R.drawable.art_mode_blitz) { newGame(Mode.BLITZ) },
            modeCard("Death Match", "Cut tokens are gone", 0xFFFF1744.toInt(), R.drawable.art_mode_death) { newGame(Mode.DEATH) },
            modeCard("Rush", "Any roll brings a token out", 0xFFE040FB.toInt(), R.drawable.art_mode_rush) { newGame(Mode.RUSH) },
            modeCard("Sprint", "First token home wins", 0xFF00C853.toInt(), R.drawable.art_mode_sprint) { newGame(Mode.SPRINT) }
        )
        for (r in 0 until 3) {
            val rowL = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            rowL.addView(tiles[r * 2], LinearLayout.LayoutParams(0, dp(92), 1f).apply { rightMargin = dp(10) })
            rowL.addView(tiles[r * 2 + 1], LinearLayout.LayoutParams(0, dp(92), 1f))
            left.addView(rowL, lp(if (r == 0) 8 else 10))
        }
        left.addView(tiles[6], LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(92)).apply { topMargin = dp(10) })
        if (first == null) first = classic

        // players card
        right.addView(sectionTitle("PLAYERS"), lp(if (wide) 4 else 22))
        val pc = card()
        fun setSeats(v: Int) { seats = v.coerceIn(4, 10); prefs.edit().putInt("seats", seats).apply(); showMenu() }
        val seatRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        seatRow.addView(label("Seats on the board", 15f).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        seatRow.addView(button("−", 0xFF6A3DE8.toInt(), 18f) { setSeats(seats - 1) }.apply { setPadding(0, dp(8), 0, dp(10)) }, LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT))
        seatRow.addView(label("$seats", 20f).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.WRAP_CONTENT))
        seatRow.addView(button("+", 0xFF6A3DE8.toInt(), 18f) { setSeats(seats + 1) }.apply { setPadding(0, dp(8), 0, dp(10)) }, LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT))
        pc.addView(seatRow)
        // team play: players are dealt into teams in seat order, so partners sit apart
        val players = (0 until seats).filter { types[it] != PType.OFF }
        val maxTeams = minOf(5, players.size / 2)
        if (teamCount > maxTeams) teamCount = 0
        pc.addView(button(if (teamCount == 0) "Teams: Off" else "Teams: $teamCount teams", 0xFF6A3DE8.toInt(), 14f) {
            teamCount = if (teamCount == 0) 2 else teamCount + 1
            if (teamCount > maxTeams) teamCount = 0
            prefs.edit().putInt("teams", teamCount).apply(); showMenu()
        }.apply { leftIcon(this, R.drawable.art_mode_teams) }, lp(10))
        if (teamCount >= 2) {
            val lines = (0 until teamCount).joinToString("\n") { tm ->
                "Team ${'A' + tm}:  " + players.filterIndexed { k, _ -> k % teamCount == tm }.joinToString(", ") { PNAMES[it] }
            }
            pc.addView(label(lines, 13f, 0xD9FFFFFF.toInt()).apply { gravity = Gravity.START; setLineSpacing(dp(3).toFloat(), 1f) }, lp(8))
        }
        for (p in 0 until seats) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            val av = AvatarView(this, p).apply {
                bot = types[p] == PType.BOT
                isFocusable = true; isClickable = true
                contentDescription = "${PNAMES[p]} photo"
                setOnClickListener { sound.play("click"); pickAvatar(p) }
                setOnLongClickListener {
                    Avatars.clear(this@MainActivity, p); invalidate()
                    Toast.makeText(this@MainActivity, "${PNAMES[p]} photo removed", Toast.LENGTH_SHORT).show(); true
                }
                setOnFocusChangeListener { v, f -> ring(v, f, 10); v.animate().scaleX(if (f) 1.15f else 1f).scaleY(if (f) 1.15f else 1f).setDuration(120).start() }
            }
            avatarViews[p] = av
            row.addView(av, LinearLayout.LayoutParams(dp(50), dp(50)))
            row.addView(label(PNAMES[p] + "  ✎", 18f).apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(10), 0, dp(10)); typeface = Typeface.DEFAULT_BOLD
                isFocusable = true; isClickable = true
                setOnFocusChangeListener { v, f -> ring(v, f, 8) }
                setOnClickListener { sound.play("click"); editName(p) }
            },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            fun colorFor(t: PType) = if (t == PType.OFF) 0xFF6A3DE8.toInt() else PDARK[p]
            val b = button(typeLabel(types[p]), colorFor(types[p]), 15f) { v ->
                types[p] = PType.values()[(types[p].ordinal + 1) % 3]
                v.text = typeLabel(types[p]); v.background = bg(colorFor(types[p])); saveSettings()
                avatarViews[p]?.let { it.bot = types[p] == PType.BOT; it.invalidate() }
            }
            row.addView(b, LinearLayout.LayoutParams(dp(140), ViewGroup.LayoutParams.WRAP_CONTENT))
            pc.addView(row, lp(if (p == 0) 14 else 10))
        }
        pc.addView(label("Tap a picture to set a photo · hold to remove", 12f, 0x99FFFFFF.toInt()), lp(12))
        right.addView(pc, lp(8))

        // bottom toolbar
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val items = listOf(
            Triple("⚙️", "Settings") { showSettings() },
            Triple("🎲", "Fairness") { showStats() },
            Triple("📖", "Rules") { showHelp() },
            Triple("⬆️", "Update") { checkUpdates(true) }
        )
        items.forEachIndexed { i, (ic, nm, f) ->
            bar.addView(iconButton(ic, nm, f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i < 3) rightMargin = dp(8) })
        }
        right.addView(bar, lp(18))
        right.addView(label("WeLudo v${Updater.currentBuild(this)}", 12f, 0x88FFFFFF.toInt()), lp(12))
        if (animateMenu) { animateMenu = false; cascade(left, 60); if (right !== left) cascade(right, 180) }

        setContentView(root)
        immersive()
        first?.requestFocus()
        if (updateInfo == null) checkUpdates(false)
    }

    private fun showSettings() {
        fun onOff(b: Boolean) = if (b) "On" else "Off"
        val labels = arrayOf(
            "⏩  Game speed: ${speedNames[speedIdx]}",
            "🎲  Instant dice roll: ${onOff(instantRoll)}",
            "⭐  Safe star squares: ${onOff(safeStars)}",
            "6️⃣  Three 6s lose the turn: ${onOff(threeSixes)}",
            "👆  Auto-move single option: ${onOff(autoMove)}",
            "📳  Shake phone to roll: ${onOff(shakeOn)}",
            "✨  Graphics: ${arrayOf("High", "Low effects (faster)", "Performance (TV, fastest)")[gfx]}",
            "🔊  Sound effects: ${onOff(soundOn)}",
            "🎵  Background music: ${onOff(musicOn)}",
            "🎨  Board colours: ${(0..3).joinToString(" · ") { PNAMES[it] }}",
            "😀  Emoji reactions: ${onOff(emotesOn)}",
            "🔔  Turn banner (whose turn it is): ${onOff(turnToast)}"
        )
        dialog = AlertDialog.Builder(this, dialogTheme)
            .setTitle("Settings")
            .setItems(labels) { _, i ->
                when (i) {
                    0 -> speedIdx = (speedIdx + 1) % 4
                    1 -> instantRoll = !instantRoll
                    2 -> safeStars = !safeStars
                    3 -> threeSixes = !threeSixes
                    4 -> autoMove = !autoMove
                    5 -> shakeOn = !shakeOn
                    6 -> { gfx = (gfx + 1) % 3; lowFx = gfx >= 1; saveSettings(); showMenu(); showSettings(); return@setItems }
                    7 -> { soundOn = !soundOn; sound.enabled = soundOn }
                    8 -> { musicOn = !musicOn; music.enabled = musicOn; if (musicOn) music.start() }
                    9 -> { sound.play("click"); showColors(); return@setItems }
                    10 -> emotesOn = !emotesOn
                    11 -> turnToast = !turnToast
                }
                sound.play("click")
                saveSettings()
                showSettings()
            }
            .setPositiveButton("Done", null)
            .show()
    }

    private var colorScreen = false

    private fun showColors() {
        dialog?.dismiss()
        colorScreen = true
        val root = FrameLayout(this)
        root.addView(MenuBgView(this, true), FrameLayout.LayoutParams(-1, -1))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(label("Board colours", 22f).apply { typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(18), 0, 0) })
        col.addView(label("Tap a corner, then pick any colour. Drag a corner onto another to swap the players.", 13f, 0xCCFFFFFF.toInt()).apply { setPadding(dp(16), dp(4), dp(16), 0) })
        val view = ColorSetupView(this,
            onChange = { prefs.edit().putString("colors_rgb", Palette.encode()).apply() },
            onSwap = { a, b ->
                val t = types[a]; types[a] = types[b]; types[b] = t
                val nm = Palette.custom[a]; Palette.custom[a] = Palette.custom[b]; Palette.custom[b] = nm
                prefs.edit().putString("name_$a", Palette.custom[a]).putString("name_$b", Palette.custom[b]).apply()
                Palette.apply(PCOLORS.copyOf())
                Avatars.swap(this, a, b); saveSettings(); sound.play("click")
            })
        col.addView(view, LinearLayout.LayoutParams(-1, 0, 1f))
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(14), dp(6), dp(14), dp(20)) }
        fun lpw(w: Float) = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w).apply { leftMargin = dp(5); rightMargin = dp(5) }
        bar.addView(button("↺ Reset colours", 0xFF6A3DE8.toInt(), 15f) {
            Palette.apply(Palette.DEFAULT.copyOf()); prefs.edit().remove("colors_rgb").apply(); view.invalidate()
        }, lpw(1f))
        bar.addView(button("✓ Done", 0xFF2E7D32.toInt(), 15f) { colorScreen = false; showMenu() }, lpw(1f))
        col.addView(bar)
        root.addView(col, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        immersive()
        view.requestFocus()
    }

    // ---------- avatars ----------
    /** Tick which power-ups may appear on the board in the next game. */
    private fun showPowers() = showPowerSetup(null)

    /** Power-up picker: a grid of thumbnails to switch on or off, the frequency, and (before a game) a Start button. */
    private fun showPowerSetup(mode: Int?) {
        dialog?.dismiss()
        val cnt = Pw.NAME.size
        val all = (1 shl cnt) - 1
        var mask = pwMask and all
        var started = false
        val dm = resources.displayMetrics
        val cols = if (dm.widthPixels > dm.heightPixels) 7 else 4
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(14)) }
        val count = label("", 13f, 0xB3FFFFFF.toInt())
        val tiles = ArrayList<LinearLayout>()
        fun refresh() {
            for (i in 0 until cnt) {
                val on = (mask and (1 shl i)) != 0
                tiles[i].alpha = if (on) 1f else 0.35f
                tiles[i].background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat(); setColor(if (on) 0x332E7D32 else 0x14FFFFFF); setStroke(dp(2), if (on) 0xFF66BB6A.toInt() else 0x30FFFFFF)
                }
            }
            count.text = "${Integer.bitCount(mask)} of $cnt on  ·  tap a power-up to switch it on or off"
            pwMask = if (mask == all) -1 else mask
            prefs.edit().putInt("pwMask", pwMask).apply()
        }
        for (i in 0 until cnt) {
            val t = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(4), dp(8), dp(4), dp(6)); isFocusable = true; isClickable = true
            }
            val iv = android.widget.ImageView(this); iv.setImageBitmap(Art.powerSprite(i, 128))
            t.addView(iv, LinearLayout.LayoutParams(dp(44), dp(44)))
            t.addView(label(Pw.NAME[i], 11f).apply { maxLines = 2; minLines = 2 }, lp(4))
            t.setOnClickListener { mask = mask xor (1 shl i); sound.play("click"); refresh() }
            t.setOnFocusChangeListener { v, f -> ring(v, f, 12); v.animate().scaleX(if (f) 1.08f else 1f).scaleY(if (f) 1.08f else 1f).setDuration(120).start() }
            tiles += t
        }
        body.addView(count)
        var i = 0
        while (i < cnt) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (k in 0 until cols) {
                val v: View = if (i + k < cnt) tiles[i + k] else View(this)
                row.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (k > 0) leftMargin = dp(6) })
            }
            body.addView(row, lp(if (i == 0) 10 else 6))
            i += cols
        }
        val quick = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        quick.addView(button("All on", 0xFF6A3DE8.toInt(), 14f) { mask = all; refresh() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        quick.addView(button("All off", 0xFF6A3DE8.toInt(), 14f) { mask = 0; refresh() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        body.addView(quick, lp(12))
        val freqNames = arrayOf("Very rare", "Rare", "Normal", "Often", "Very often", "Loads", "Crazy", "Chaos")
        body.addView(button("Frequency: ${freqNames[pwFreq]}", 0xFF6A3DE8.toInt(), 14f) { v ->
            pwFreq = (pwFreq + 1) % 8
            prefs.edit().putInt("pwFreq", pwFreq).apply()
            v.text = "Frequency: ${freqNames[pwFreq]}"
        }, lp(8))
        val go = button(if (mode != null) "Start game" else "Done", 0xFF2E7D32.toInt(), 17f) {
            if (mode == null) dialog?.dismiss()
            else if (powerOn && mask == 0) Toast.makeText(this, "Switch on at least one power-up", Toast.LENGTH_SHORT).show()
            else {
                started = true; dialog?.dismiss()
                startGame(Game(types.copyOfRange(0, seats), safeStars && mode != Mode.DEATH, threeSixes, powerOn, mode, pwMask, teamsFor()))
            }
        }
        body.addView(go, lp(12))
        if (mode != null) {   // the whole power-up section folds away when power-ups are off for this game
            fun fold() { for (k in 0 until body.childCount) { val ch = body.getChildAt(k); if (ch !== go && k > 0) ch.visibility = if (powerOn) View.VISIBLE else View.GONE } }
            val sw = switchRow("Power-ups in this game", powerOn) { on -> powerOn = on; prefs.edit().putBoolean("powerOn", on).apply(); fold() }
            val pi = android.widget.ImageView(this); pi.setImageResource(R.drawable.art_mode_power)
            sw.addView(pi, 0, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(10) })
            body.addView(sw, 0)
            fold()
        }
        refresh()
        val scroll = ScrollView(this); scroll.addView(body)
        dialog = AlertDialog.Builder(this, dialogTheme)
            .setTitle(if (mode != null) Mode.NAME[mode] else "Power-ups")
            .setView(scroll)
            .setOnDismissListener { if (!started) showMenu() }
            .show()
        go.requestFocus()
    }

    private fun editName(p: Int) {
        val input = android.widget.EditText(this).apply {
            setText(Palette.custom[p] ?: "")
            hint = "Player name"
            setSingleLine(true)
            filters = arrayOf(android.text.InputFilter.LengthFilter(14))
            setSelection(text.length)
        }
        val wrap = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(input) }
        fun save(name: String?) {
            Palette.custom[p] = name?.trim()?.takeIf { it.isNotEmpty() }
            prefs.edit().putString("name_$p", Palette.custom[p]).apply()
            Palette.apply(PCOLORS.copyOf())
            showMenu()
        }
        dialog = AlertDialog.Builder(this, dialogTheme)
            .setTitle("Name for this player")
            .setView(wrap)
            .setPositiveButton("Save") { _, _ -> save(input.text.toString()) }
            .setNeutralButton("Use colour name") { _, _ -> save(null) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Shows saved photos for quick picking; falls through to the photo picker when there are none. */
    private fun pickAvatar(p: Int) {
        val lib = Avatars.library(this)
        if (lib.isEmpty()) { launchPicker(p); return }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(4)) }
        col.addView(label("Tap a saved photo to use it · hold to delete it", 13f, 0xCCFFFFFF.toInt()))
        var dlg: AlertDialog? = null
        val per = 4
        var row = LinearLayout(this)
        lib.forEachIndexed { i, f ->
            if (i % per == 0) { row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }; col.addView(row) }
            val iv = android.widget.ImageView(this)
            iv.setImageBitmap(android.graphics.BitmapFactory.decodeFile(f.path))
            iv.setPadding(dp(6), dp(6), dp(6), dp(6))
            iv.isFocusable = true; iv.isClickable = true
            iv.setOnFocusChangeListener { v, foc -> ring(v, foc, 10); v.animate().scaleX(if (foc) 1.2f else 1f).scaleY(if (foc) 1.2f else 1f).setDuration(120).start() }
            iv.setOnClickListener { sound.play("click"); Avatars.use(this, p, f); avatarViews[p]?.invalidate(); dlg?.dismiss() }
            iv.setOnLongClickListener { f.delete(); dlg?.dismiss(); pickAvatar(p); true }
            row.addView(iv, LinearLayout.LayoutParams(0, dp(76), 1f))
        }
        val rem = lib.size % per
        if (rem != 0) repeat(per - rem) { row.addView(View(this), LinearLayout.LayoutParams(0, dp(76), 1f)) }
        val sv = ScrollView(this); sv.addView(col)
        dlg = AlertDialog.Builder(this, dialogTheme)
            .setTitle("Photo for ${PNAMES[p]}")
            .setView(sv)
            .setPositiveButton("New photo…") { _, _ -> launchPicker(p) }
            .setNeutralButton("No photo") { _, _ -> Avatars.clear(this, p); avatarViews[p]?.invalidate() }
            .setNegativeButton("Cancel", null)
            .show()
        dialog = dlg
    }

    private fun launchPicker(p: Int) {
        // Android 13+: the system photo picker (no permissions needed); older: any gallery / file app
        val i = if (android.os.Build.VERSION.SDK_INT >= 33) Intent(android.provider.MediaStore.ACTION_PICK_IMAGES)
        else Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, 100 + p)
        } catch (e: Exception) {
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 100 + p)
            } catch (e2: Exception) {
                Toast.makeText(this, "No photo app found on this device", Toast.LENGTH_LONG).show()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val p = requestCode - 100
        if (p !in 0..3) return
        val uri = data?.data ?: data?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        if (resultCode != RESULT_OK) return
        if (uri == null) { Toast.makeText(this, "No photo was returned — try picking it again", Toast.LENGTH_LONG).show(); return }
        if (p in 0..3 && resultCode == RESULT_OK && uri != null) {
            Thread {
                val bmp = Avatars.decode(this, uri)
                runOnUiThread {
                    if (bmp == null) Toast.makeText(this, "Couldn't open that photo", Toast.LENGTH_SHORT).show()
                    else showCrop(p, bmp)
                }
            }.start()
        }
    }

    private var cropping = false

    private fun showCrop(p: Int, bmp: android.graphics.Bitmap) {
        cropping = true
        val root = FrameLayout(this)
        val crop = CropView(this, bmp)
        root.addView(crop, FrameLayout.LayoutParams(-1, -1))
        root.addView(label("Move and zoom to fit ${PNAMES[p]}'s photo in the frame", 15f).apply {
            setPadding(dp(16), dp(20), dp(16), dp(8)); setShadowLayer(dp(4).toFloat(), 0f, dp(1).toFloat(), Color.BLACK)
        }, FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(12), dp(8), dp(12), dp(20)) }
        fun lpw(w: Float) = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w).apply { leftMargin = dp(5); rightMargin = dp(5) }
        bar.addView(button("✕ Cancel", 0xFF6A3DE8.toInt(), 15f) { cropping = false; showMenu() }, lpw(1.3f))
        bar.addView(button("－", 0xFF6A3DE8.toInt(), 18f) { crop.zoomBy(1f / 1.2f) }, lpw(0.7f))
        bar.addView(button("＋", 0xFF6A3DE8.toInt(), 18f) { crop.zoomBy(1.2f) }, lpw(0.7f))
        val use = button("✓ Use photo", 0xFF2E7D32.toInt(), 15f) {
            val ok = Avatars.save(this, p, crop.result())
            cropping = false
            if (!ok) Toast.makeText(this, "Couldn't save that photo", Toast.LENGTH_SHORT).show()
            showMenu()
        }
        bar.addView(use, lpw(1.5f))
        root.addView(bar, FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        root.setBackgroundColor(0xFF120B3A.toInt())
        setContentView(root)
        immersive()
        crop.requestFocus()
    }

    // ---------- in-game updates ----------
    private fun showUpdateButton(info: Updater.Info) {
        updateBtn?.apply { text = "⬆  Update available — tap to install (v${info.build})"; visibility = View.VISIBLE }
    }

    private fun checkUpdates(manual: Boolean) {
        if (manual) Toast.makeText(this, "Checking for updates…", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val info = Updater.latest()
                val cur = Updater.currentBuild(this)
                runOnUiThread {
                    if (info.build > cur) {
                        updateInfo = info
                        showUpdateButton(info)
                        if (manual) startUpdate()
                    } else if (manual) {
                        Toast.makeText(this, "You have the latest version (v$cur)", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                if (manual) runOnUiThread { Toast.makeText(this, "Couldn't check for updates: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun startUpdate() {
        val info = updateInfo ?: return
        if (downloading) return
        if (!Updater.ensureInstallPermission(this)) {
            Toast.makeText(this, "Allow WeLudo to install updates, then tap Update again", Toast.LENGTH_LONG).show()
            return
        }
        downloading = true
        val tv = TextView(this).apply { setPadding(dp(24), dp(16), dp(24), dp(8)); textSize = 16f; text = "Downloading v${info.build}…  0%" }
        val dlg = AlertDialog.Builder(this, dialogTheme).setTitle("Updating WeLudo").setView(tv).setCancelable(false).show()
        dialog = dlg
        Thread {
            try {
                val f = File(cacheDir, "update.apk")
                Updater.download(info, f) { pct -> runOnUiThread { tv.text = "Downloading v${info.build}…  $pct%" } }
                runOnUiThread {
                    tv.text = "Installing…"
                    try { Updater.install(this, f) } catch (e: Exception) {
                        dlg.dismiss(); downloading = false
                        Toast.makeText(this, "Install failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    dlg.dismiss(); downloading = false
                    Toast.makeText(this, "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action != Updater.ACTION_INSTALL_STATUS) return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> { dialog?.dismiss(); downloading = false }
            else -> {
                dialog?.dismiss(); downloading = false
                val st = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                val m = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown error"
                if (st == PackageInstaller.STATUS_FAILURE_CONFLICT || st == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE || m.contains("signature", true)) {
                    dialog = AlertDialog.Builder(this, dialogTheme)
                        .setTitle("One-time reinstall needed")
                        .setMessage("This update is signed with WeLudo's new permanent key, which is different from the copy on this device.\n\nUninstall WeLudo, then install the new version once. After that, updates install here with one tap.")
                        .setPositiveButton("OK", null).show()
                } else Toast.makeText(this, "Update not installed: $m", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Teams for the next game: the chosen number, as long as there are enough players for every team to have a partner. */
    private fun teamsFor(): Int {
        val players = (0 until seats).count { types[it] != PType.OFF }
        return if (teamCount >= 2 && players >= teamCount * 2) teamCount else 0
    }

    private fun newGame(mode: Int) {
        if (types.take(seats).count { it != PType.OFF } < 2) {
            Toast.makeText(this, "Pick at least 2 players", Toast.LENGTH_SHORT).show(); return
        }
        showPowerSetup(mode)   // power-ups on or off, which ones and how often, then Start
    }

    private fun startGame(g: Game) {
        animateMenu = true   // the menu slides in again when the game is left
        board?.dispose()
        val b = BoardView(this, g, this, sound, speedVals[speedIdx], autoMove, instantRoll, lowFx, emotesOn, turnToast, pwFreq, gfx == 2)
        board = b
        if (gfx == 2) {
            // performance mode: the game is drawn at two-thirds size into its own layer and stretched to fill the screen,
            // so a weak graphics chip has less than half as many pixels to paint
            val f = 0.667f
            val dm = resources.displayMetrics
            val holder = FrameLayout(this)
            holder.setBackgroundColor(Color.BLACK)
            holder.addView(b, FrameLayout.LayoutParams((dm.widthPixels * f).toInt(), (dm.heightPixels * f).toInt()))
            b.pivotX = 0f; b.pivotY = 0f; b.scaleX = 1f / f; b.scaleY = 1f / f
            b.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            holder.addOnLayoutChangeListener { _, l, t, r, bt, _, _, _, _ ->
                val w = ((r - l) * f).toInt(); val h = ((bt - t) * f).toInt()
                val p = b.layoutParams
                if (w > 0 && h > 0 && (p.width != w || p.height != h)) holder.post { p.width = w; p.height = h; b.layoutParams = p }
            }
            setContentView(holder)
        } else setContentView(b)
        immersive()
        b.requestFocus()
        b.post { b.start() }
    }

    // ---------- GameHost ----------
    override fun onPauseRequested() {
        val b = board ?: return
        if (dialog?.isShowing == true) return
        b.paused = true
        dialog = AlertDialog.Builder(this, dialogTheme)
            .setTitle("Paused")
            .setItems(arrayOf("▶  Resume", "↻  Restart", "⌂  Main menu")) { _, i ->
                when (i) {
                    0 -> b.paused = false
                    1 -> startGame(b.game.fresh())
                    else -> showMenu()
                }
            }
            .setOnCancelListener { b.paused = false }
            .show()
    }

    /** End-of-game recap: the winner up top, then a tidy table of places with cuts, losses and (in 5 Minutes) score. */
    override fun onGameOver(g: Game) {
        if (isFinishing) return
        val timed = Mode.timed(g.mode)
        val win = g.ranking.first()
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(18), dp(18), dp(16)); gravity = Gravity.CENTER_HORIZONTAL }
        val trophy = android.widget.ImageView(this); trophy.setImageBitmap(Art.powerSprite(Art.TROPHY, 192))
        body.addView(trophy, LinearLayout.LayoutParams(dp(84), dp(84)))
        if (g.teamPlay) {
            body.addView(label("WINNERS", 12f, 0xB3FFFFFF.toInt()).apply { letterSpacing = 0.25f }, lp(6))
            body.addView(label(g.teamName(win), 26f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD; maxLines = 1 }, lp(2))
            body.addView(label(g.ranking.filter { g.ally(it, win) }.joinToString("  ·  ") { PNAMES[it] }, 14f, 0xD9FFFFFF.toInt()), lp(2))
        } else {
            body.addView(label("WINNER", 12f, 0xB3FFFFFF.toInt()).apply { letterSpacing = 0.25f }, lp(6))
            body.addView(label(PNAMES[win], 26f, PLIGHT[win]).apply { typeface = Typeface.DEFAULT_BOLD; maxLines = 1 }, lp(2))
        }

        fun cell(text: String, size: Float, color: Int, bold: Boolean = false) =
            label(text, size, color).apply { if (bold) typeface = Typeface.DEFAULT_BOLD; maxLines = 1 }
        val colW = dp(52)
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, dp(12), 0) }
        head.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        head.addView(cell("Cuts", 11f, 0x99FFFFFF.toInt()), LinearLayout.LayoutParams(colW, ViewGroup.LayoutParams.WRAP_CONTENT))
        head.addView(cell("Lost", 11f, 0x99FFFFFF.toInt()), LinearLayout.LayoutParams(colW, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (timed) head.addView(cell("Score", 11f, 0x99FFFFFF.toInt()), LinearLayout.LayoutParams(colW, ViewGroup.LayoutParams.WRAP_CONTENT))
        body.addView(head, lp(16))

        val placeCol = intArrayOf(0xFFFFC107.toInt(), 0xFFB0BEC5.toInt(), 0xFFCD7F32.toInt())
        g.ranking.forEachIndexed { i, p ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(9), dp(12), dp(9))
                background = GradientDrawable().apply {
                    val top = if (g.teamPlay) g.ally(p, win) else i == 0
                    cornerRadius = dp(14).toFloat(); setColor(if (top) 0x33FFC107 else 0x1AFFFFFF)
                    if (top) setStroke(dp(1), 0x99FFC107.toInt())
                }
            }
            val tp = if (g.teamPlay) g.teamRank.indexOf(g.teamOf[p]).coerceAtLeast(0) else i   // place of the team, or of the player
            val place = cell("${tp + 1}", 14f, if (tp < 3) 0xFF1B1B2F.toInt() else Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (tp < 3) placeCol[tp] else 0x33FFFFFF) }
            }
            row.addView(place, LinearLayout.LayoutParams(dp(28), dp(28)))
            val dot = View(this).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(PCOLORS[p]); setStroke(dp(2), Color.WHITE) } }
            row.addView(dot, LinearLayout.LayoutParams(dp(18), dp(18)).apply { leftMargin = dp(12) })
            val name = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            name.addView(cell(PNAMES[p], 16f, Color.WHITE, true).apply { gravity = Gravity.START; ellipsize = android.text.TextUtils.TruncateAt.END })
            val sub = listOfNotNull(if (g.teamPlay) g.teamName(p) else null, if (g.types[p] == PType.BOT) "Computer" else null).joinToString(" · ")
            if (sub.isNotEmpty()) name.addView(cell(sub, 11f, 0x99FFFFFF.toInt()).apply { gravity = Gravity.START })
            row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(10) })
            row.addView(cell("${g.kills[p]}", 16f, Color.WHITE, true), LinearLayout.LayoutParams(colW, ViewGroup.LayoutParams.WRAP_CONTENT))
            row.addView(cell("${g.deaths[p]}", 16f, 0xCCFFFFFF.toInt()), LinearLayout.LayoutParams(colW, ViewGroup.LayoutParams.WRAP_CONTENT))
            if (timed) row.addView(cell("${g.score(p)}", 16f, 0xFFFFD54F.toInt(), true), LinearLayout.LayoutParams(colW, ViewGroup.LayoutParams.WRAP_CONTENT))
            body.addView(row, lp(if (i == 0) 6 else 8))
        }

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val menu = button("Menu", 0xFF6A3DE8.toInt(), 16f) { dialog?.dismiss(); showMenu() }
        val again = button("Play again", 0xFF2E7D32.toInt(), 16f) { dialog?.dismiss(); startGame(g.fresh()) }
        bar.addView(menu, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(10) })
        bar.addView(again, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f))
        body.addView(bar, lp(18))

        val scroll = ScrollView(this); scroll.addView(body)
        dialog = AlertDialog.Builder(this, dialogTheme).setView(scroll).setCancelable(false).show()
        again.requestFocus()
    }

    override fun onSave(g: Game?) {
        val e = prefs.edit()
        if (g == null || g.over) e.remove("save") else e.putString("save", g.save())
        e.apply()
    }

    override fun onRoll(face: Int) {
        prefs.edit().putLong("s$face", prefs.getLong("s$face", 0) + 1).apply()
    }

    // ---------- dialogs ----------
    private fun showStats() {
        val counts = (1..6).map { prefs.getLong("s$it", 0) }
        val total = counts.sum()
        val sb = StringBuilder()
        sb.append("Every roll — yours and the computer's — comes from java.security.SecureRandom, ")
        sb.append("a cryptographic random generator. No weighting, no catch-up luck, no colour bias.\n\n")
        sb.append("All rolls so far: $total\n\n")
        val faces = arrayOf("⚀", "⚁", "⚂", "⚃", "⚄", "⚅")
        for (i in 0..5) {
            val pct = if (total > 0) counts[i] * 100.0 / total else 0.0
            sb.append("${faces[i]}  ${i + 1}:  ${counts[i]}   (${"%.1f".format(pct)}%)\n")
        }
        if (total >= 30) {
            val e = total / 6.0
            val chi = counts.sumOf { (it - e) * (it - e) / e }
            sb.append("\nChi-square: ${"%.2f".format(chi)}\n")
            sb.append(if (chi < 11.07) "✔ Consistent with a perfectly fair die (below 11.07)." else "Unusual streak — keep rolling, it evens out over time.")
        } else sb.append("\nPlay some games — the ideal is 16.7% for each face.")
        dialog = AlertDialog.Builder(this, dialogTheme)
            .setTitle("Dice fairness")
            .setMessage(sb.toString())
            .setPositiveButton("OK", null)
            .setNeutralButton("Reset") { _, _ -> val ed = prefs.edit(); for (i in 1..6) ed.remove("s$i"); ed.apply() }
            .show()
    }

    /** How to play: a full page with short sections and the power-ups shown with their artwork. */
    private fun showHelp() {
        dialog?.dismiss()
        colorScreen = true   // Back returns to the home screen
        val dm = resources.displayMetrics
        val root = FrameLayout(this)
        root.addView(MenuBgView(this, true), FrameLayout.LayoutParams(-1, -1))
        val scroll = ScrollView(this)
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(28)) }
        scroll.addView(body, FrameLayout.LayoutParams(minOf(dm.widthPixels, dp(720)), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(label("How to play", 26f).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; typeface = Typeface.DEFAULT_BOLD },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val close = button("✕  Close", 0xFF6A3DE8.toInt(), 15f) { colorScreen = false; showMenu() }
        top.addView(close)
        body.addView(top)

        fun para(s: String, size: Float = 15f, color: Int = Color.WHITE) = label(s, size, color).apply { gravity = Gravity.START; setLineSpacing(dp(3).toFloat(), 1f) }
        fun section(title: String, lines: List<String>) {
            body.addView(sectionTitle(title), lp(22))
            val c = card()
            lines.forEachIndexed { i, s -> c.addView(para(s), lp(if (i == 0) 0 else 12)) }
            body.addView(c, lp(8))
        }
        fun pairs(title: String, items: List<Pair<String, String>>) {
            body.addView(sectionTitle(title), lp(22))
            val c = card()
            items.forEachIndexed { i, (name, info) ->
                c.addView(para(name).apply { typeface = Typeface.DEFAULT_BOLD }, lp(if (i == 0) 0 else 14))
                c.addView(para(info, 14f, 0xD9FFFFFF.toInt()), lp(2))
            }
            body.addView(c, lp(8))
        }

        section("THE BASICS", listOf(
            "Roll a 6 to bring a token out of your yard.",
            "A 6 gives you another roll. Three 6s in a row lose the turn (this can be switched off).",
            "Land on an opponent to send it back to its yard, and roll again.",
            "Star and start squares are safe. A token there cannot be cut or hit by any power except the Rocket Launcher (this can be switched off).",
            "A token needs an exact roll to get home. Getting home earns another roll.",
            "A token thrown onto a trap or pick-up by a power sets it off, just as if it had walked there.",
            "The first player with all 4 tokens home wins. Play goes on for the other places.",
            "Teams: switch them on in the Players card. Players are dealt into teams in seat order, partners cannot cut or harm each other, and the first team with every member finished wins."
        ))
        pairs("CONTROLS", listOf(
            "Phone or tablet" to "Tap your dice or shake the device to roll, then tap a glowing token.",
            "TV remote" to "OK to roll, ◀ ▶ to choose a token, OK to move, Back to pause."
        ))
        pairs("GAME MODES", listOf(
            "Any mode" to "After picking a mode you choose whether power-ups are in the game, which ones, and how often they appear.",
            "Classic" to "Traditional Ludo.",
            "Quick" to "The first player to get 2 tokens home wins.",
            "5 Minutes" to "The highest score when the clock runs out wins: squares moved plus 15 for each cut.",
            "2 Min Each" to "Like 5 Minutes, but the clock is 2 minutes for every player in the game.",
            "Death Match" to "No safe squares, and a cut token is gone for good.",
            "Rush" to "Any roll brings a token out of the yard, not only a 6.",
            "Sprint" to "The first player to get 1 token home wins."
        ))
        pairs("BOARDS", listOf(
            "4 seats" to "The classic square board.",
            "5 to 10 seats" to "A star board with one arm per player. Every token still goes all the way round."
        ))

        body.addView(sectionTitle("POWER-UPS"), lp(22))
        val pc = card()
        for (i in Pw.NAME.indices) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val iv = android.widget.ImageView(this)
            iv.setImageBitmap(Art.powerSprite(i, 128))
            row.addView(iv, LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(14) })
            val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            txt.addView(para(Pw.NAME[i]).apply { typeface = Typeface.DEFAULT_BOLD })
            txt.addView(para(Pw.INFO[i].replaceFirstChar { it.uppercase() } + ".", 14f, 0xD9FFFFFF.toInt()), lp(2))
            row.addView(txt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            pc.addView(row, lp(if (i == 0) 0 else 14))
        }
        pc.addView(para("A saved Magic Dice shows as a badge on your box. Tap it (TV: ▲) before rolling to choose your number.", 13f, 0xB3FFFFFF.toInt()), lp(16))
        body.addView(pc, lp(8))

        setContentView(root)
        immersive()
        close.requestFocus()
    }

    // ---------- lifecycle ----------
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (cropping || colorScreen) { cropping = false; colorScreen = false; showMenu() } else if (board != null) onPauseRequested() else super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        immersive()
        if (dialog?.isShowing != true) board?.paused = false
        sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sensors?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        if (::music.isInitialized && musicOn) music.resume()
    }

    override fun onPause() {
        super.onPause()
        board?.paused = true
        sensors?.unregisterListener(this)
        if (::music.isInitialized) music.stopForBackground()
    }

    override fun onDestroy() {
        board?.dispose()
        sound.release()
        music.release()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    @Suppress("DEPRECATION")
    private fun immersive() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
    }

    override fun onSensorChanged(e: SensorEvent) {
        if (!shakeOn) return
        val b = board ?: return
        val g = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]) / SensorManager.GRAVITY_EARTH
        val n = SystemClock.uptimeMillis()
        if (g > 2.4f && n - lastShake > 1200) { lastShake = n; b.shakeRoll() }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
