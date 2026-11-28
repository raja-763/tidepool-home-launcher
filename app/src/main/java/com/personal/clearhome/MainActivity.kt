package com.personal.clearhome

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import android.content.ContentValues
import android.media.AudioAttributes
import android.media.SoundPool
import java.io.File
import java.util.Random
import android.media.RingtoneManager
import android.os.Environment
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

data class AppEntry(val label: String, val component: ComponentName, val category: String) {
    val key: String get() = component.flattenToString()
    val pkg: String get() = component.packageName
}

class MainActivity : Activity() {

    companion object {
        const val COLS = 4
        const val ROWS = 6
        const val PER_PAGE = COLS * ROWS
        const val MAX_DOCK = 4
        const val ACTION_OPTIONS = 1001
        val DIALOG_THEME = android.R.style.Theme_DeviceDefault_Dialog_Alert
        val CATEGORY_ORDER = listOf(
            "Social", "Entertainment", "Productivity", "Games",
            "News & reading", "Travel & maps", "Accessibility", "Utilities"
        )
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var root: FrameLayout
    private lateinit var pager: ViewPager2
    private lateinit var bottomArea: LinearLayout
    private lateinit var dockBar: LinearLayout
    private lateinit var dots: LinearLayout

    private var all: List<AppEntry> = emptyList()
    private var homeApps: List<AppEntry> = emptyList()
    private var dockKeys = mutableListOf<String>()
    private var hidden = mutableSetOf<String>()
    private var order = mutableListOf<String>()
    private var dockInitialised = false
    private var insetTop = 0
    private var insetBottom = 0
    private var dialog: AlertDialog? = null
    private var showPages = false
    private var showDock = true
    private var libraryScroll: ScrollView? = null
    private lateinit var topBar: LinearLayout
    private var sfx = true
    private var soundPool: SoundPool? = null
    private val soundIds = mutableMapOf<String, Int>()
    private var lastPage = -1

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            reload()
        }
    }

    // ---------------------------------------------------------------- setup

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        prefs = getSharedPreferences("home", MODE_PRIVATE)
        hidden = (prefs.getStringSet("hidden", emptySet()) ?: emptySet()).toMutableSet()
        order = (prefs.getString("order", "") ?: "").split("|").filter { it.isNotEmpty() }.toMutableList()
        showPages = prefs.getBoolean("showPages", false)
        showDock = prefs.getBoolean("showDock", true)
        sfx = prefs.getBoolean("sfx", true)
        initSounds()
        // Move an already-enabled notification sound over to the remade chime.
        if (prefs.getBoolean("chime", false) && prefs.getInt("chimeV", 1) < 2 && Settings.System.canWrite(this)) {
            setChime(true)
            prefs.edit().putInt("chimeV", 2).apply()
        }

        val activity = this
        root = object : FrameLayout(activity) {
            private var downX = 0f
            private var downY = 0f
            override fun dispatchTouchEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y }
                    MotionEvent.ACTION_UP -> {
                        val dy = e.y - downY
                        val dx = e.x - downX
                        val topZone = insetTop + dp(110)
                        if (dialog == null && abs(dx) < dy / 2) {
                            if (downY < topZone && dy > dp(80)) {
                                // Like iOS: top-left pulls Notification Center, top-right Control Center.
                                if (downX < width / 2f) post { expandPanel("expandNotificationsPanel") }
                                else post { expandPanel("expandSettingsPanel") }
                            } else if (downY in topZone.toFloat()..(height * 0.6f) && dy > dp(140)) {
                                // Swipe down opens Spotlight (on the library only when scrolled to top).
                                val onLibrary = pager.currentItem >= visiblePages()
                                if (!onLibrary || (libraryScroll?.scrollY ?: 0) == 0) post { showSearch() }
                            }
                        }
                    }
                }
                return super.dispatchTouchEvent(e)
            }
        }
        root.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x22000000, 0x66000000)
        )

        pager = ViewPager2(this)
        pager.adapter = PagesAdapter()
        pager.offscreenPageLimit = 1
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                if (lastPage != -1 && lastPage != position) play("swish")
                lastPage = position
                updateDots()
                val pages = visiblePages()
                val text = if (position >= pages) "App Library" else "Page ${position + 1} of $pages"
                @Suppress("DEPRECATION")
                root.announceForAccessibility(text)
            }
        })
        root.addView(pager, FrameLayout.LayoutParams(-1, -1))

        bottomArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val pill = TextView(this).apply {
            text = "Search"
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            minHeight = dp(44)
            minWidth = dp(120)
            setPadding(dp(24), dp(6), dp(24), dp(6))
            background = rounded(0x40FFFFFF, dp(22))
            contentDescription = "Search apps"
            isClickable = true
            setOnClickListener { showSearch() }
        }
        bottomArea.addView(pill, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(4) })
        dots = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        bottomArea.addView(dots, LinearLayout.LayoutParams(-2, dp(20)))
        dockBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = rounded(0x4DFFFFFF, dp(30))
            setPadding(dp(10), dp(12), dp(10), dp(12))
        }
        bottomArea.addView(dockBar, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = dp(14); rightMargin = dp(14)
        })
        root.addView(bottomArea, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        topBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        topBar.addView(
            pillButton("Notifications", "Notification Center") { expandPanel("expandNotificationsPanel") },
            LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(4), 0, dp(4), 0) }
        )
        topBar.addView(
            pillButton("Control Center", "Control Center") { expandPanel("expandSettingsPanel") },
            LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(4), 0, dp(4), 0) }
        )
        root.addView(topBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        // A soft tick whenever TalkBack moves its focus to something in the launcher.
        root.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onRequestSendAccessibilityEvent(
                host: ViewGroup, child: View, event: AccessibilityEvent
            ): Boolean {
                if (event.eventType == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED) play("focus")
                return super.onRequestSendAccessibilityEvent(host, child, event)
            }
        }

        root.setOnApplyWindowInsetsListener { _, w ->
            val b = w.getInsets(WindowInsets.Type.systemBars())
            insetTop = b.top
            insetBottom = b.bottom
            applyInsets()
            w
        }
        setContentView(root)

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        registerReceiver(packageReceiver, filter, Context.RECEIVER_EXPORTED)
        reload()
    }

    override fun onDestroy() {
        super.onDestroy()
        try { unregisterReceiver(packageReceiver) } catch (_: Exception) {}
        soundPool?.release()
        soundPool = null
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleDemo(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) {
            dialog?.dismiss()
            pager.setCurrentItem(0, true)
        }
    }

    @Deprecated("Back goes to the first home page")
    override fun onBackPressed() {
        if (pager.currentItem != 0) pager.setCurrentItem(0, true)
    }

    private fun applyInsets() {
        (pager.layoutParams as FrameLayout.LayoutParams).apply {
            topMargin = insetTop + dp(56)
            bottomMargin = dp(180) + insetBottom
        }
        topBar.setPadding(dp(10), insetTop + dp(6), dp(10), 0)
        bottomArea.setPadding(0, 0, 0, insetBottom + dp(10))
        root.requestLayout()
    }

    // ----------------------------------------------------------------- data

    private fun reload() {
        all = loadApps()
        if (!dockInitialised) {
            val saved = prefs.getString("dock", null)
            dockKeys = if (saved != null)
                saved.split("|").filter { it.isNotEmpty() }.toMutableList()
            else defaultDock()
            dockInitialised = true
        }
        dockKeys.removeAll { k -> all.none { it.key == k } }
        saveAndRefresh()
    }

    private fun loadApps(): List<AppEntry> {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(i, 0)
            .filter { it.activityInfo.packageName != packageName }
            .map { ri ->
                AppEntry(
                    ri.loadLabel(packageManager).toString(),
                    ComponentName(ri.activityInfo.packageName, ri.activityInfo.name),
                    categoryOf(ri.activityInfo.applicationInfo.category)
                )
            }
            .sortedBy { it.label.lowercase() }
    }

    private fun categoryOf(c: Int): String = when (c) {
        ApplicationInfo.CATEGORY_GAME -> "Games"
        ApplicationInfo.CATEGORY_SOCIAL -> "Social"
        ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO,
        ApplicationInfo.CATEGORY_IMAGE -> "Entertainment"
        ApplicationInfo.CATEGORY_NEWS -> "News & reading"
        ApplicationInfo.CATEGORY_MAPS -> "Travel & maps"
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> "Productivity"
        ApplicationInfo.CATEGORY_ACCESSIBILITY -> "Accessibility"
        else -> "Utilities"
    }

    private fun defaultDock(): MutableList<String> {
        val intents = listOf(
            Intent(Intent.ACTION_DIAL),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
            Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        )
        return intents.mapNotNull { intent ->
            val p = packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName
            all.firstOrNull { it.pkg == p }?.key
        }.distinct().toMutableList()
    }

    private fun computeHome() {
        val idx = order.withIndex().associate { it.value to it.index }
        homeApps = all.filter { it.key !in dockKeys && it.key !in hidden }
            .sortedWith(compareBy({ idx[it.key] ?: Int.MAX_VALUE }, { it.label.lowercase() }))
    }

    private fun saveAndRefresh() {
        prefs.edit()
            .putString("dock", dockKeys.joinToString("|"))
            .putString("order", order.joinToString("|"))
            .putStringSet("hidden", hidden)
            .apply()
        computeHome()
        pager.adapter?.notifyDataSetChanged()
        buildDock()
        updateDots()
    }

    private fun homePageCount() = maxOf(1, ceil(homeApps.size / PER_PAGE.toDouble()).toInt())

    /** Home pages the user actually sees. Zero in App Library only mode. */
    private fun visiblePages() = if (showPages) homePageCount() else 0

    // ---------------------------------------------------------------- pages

    inner class PagesAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = visiblePages() + 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val f = FrameLayout(parent.context)
            f.layoutParams = RecyclerView.LayoutParams(-1, -1)
            return object : RecyclerView.ViewHolder(f) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val f = holder.itemView as FrameLayout
            f.removeAllViews()
            if (position < visiblePages()) f.addView(buildHomePage(position), FrameLayout.LayoutParams(-1, -1))
            else f.addView(buildLibrary(), FrameLayout.LayoutParams(-1, -1))
        }
    }

    private fun buildHomePage(page: Int): View {
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), 0)
        }
        for (r in 0 until ROWS) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until COLS) {
                val i = page * PER_PAGE + r * COLS + c
                val cell: View = if (i < homeApps.size) appCell(homeApps[i], 60, true)
                else View(this)
                row.addView(cell, LinearLayout.LayoutParams(0, -1, 1f))
            }
            grid.addView(row, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        return grid
    }

    private fun buildLibrary(): View {
        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(24))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, 0, dp(12))
        }
        header.addView(TextView(this).apply {
            text = "App Library"
            setTextColor(Color.WHITE)
            textSize = 24f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(pillButton("Sounds", "Sounds, ringtone and tones") { showSounds() })
        lastDefault = isDefaultHome()
        header.addView(pillButton("Settings", "Launcher settings") { showSettings() },
            LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) })
        col.addView(header)
        if (!isDefaultHome()) {
            col.addView(
                pillButton(
                    "Make Clear Home my default home screen",
                    "Make Clear Home my default home screen. Opens a confirmation from Android"
                ) { requestDefaultHome() }.apply { textSize = 15f },
                LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(5), 0, dp(5), dp(12)) }
            )
        }
        libraryScroll = scroll
        val groups = all.groupBy { it.category }
        val names = CATEGORY_ORDER.filter { it in groups }
        var i = 0
        while (i < names.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (j in 0..1) {
                if (i + j < names.size) {
                    row.addView(categoryCard(names[i + j], groups.getValue(names[i + j])),
                        LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) })
                } else row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            }
            col.addView(row)
            i += 2
        }
        scroll.addView(col)
        return scroll
    }

    private fun categoryCard(name: String, apps: List<AppEntry>): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0x40FFFFFF, dp(24))
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val count = apps.size
        card.addView(TextView(this).apply {
            text = if (count > 4) "$name  ($count)" else name
            setTextColor(Color.WHITE)
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            minHeight = dp(44)
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            contentDescription = "$name, $count ${if (count == 1) "app" else "apps"}. Show all"
            isAccessibilityHeading = true
            setOnClickListener { showCategory(name, apps) }
        })
        val shown = apps.take(4)
        var k = 0
        while (k < shown.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            for (j in 0..1) {
                if (k + j < shown.size) {
                    val cell = appCell(shown[k + j], 46, false)
                    row.addView(cell, LinearLayout.LayoutParams(0, dp(56), 1f))
                } else row.addView(View(this), LinearLayout.LayoutParams(0, dp(56), 1f))
            }
            card.addView(row)
            k += 2
        }
        return card
    }

    private fun updateDots() {
        val n = visiblePages() + 1
        dots.removeAllViews()
        if (n == 1) return
        for (i in 0 until n) {
            val d = View(this)
            d.background = rounded(if (i == pager.currentItem) Color.WHITE else 0x80FFFFFF.toInt(), dp(4))
            dots.addView(d, LinearLayout.LayoutParams(dp(8), dp(8)).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
    }

    private fun buildDock() {
        dockBar.removeAllViews()
        val apps = dockKeys.mapNotNull { k -> all.firstOrNull { it.key == k } }
        dockBar.visibility = if (apps.isEmpty() || !showDock) View.GONE else View.VISIBLE
        for (app in apps) {
            dockBar.addView(
                appCell(app, 60, false, "${app.label}, in dock"),
                LinearLayout.LayoutParams(0, -2, 1f)
            )
        }
    }

    // ---------------------------------------------------------------- cells

    private fun appCell(app: AppEntry, iconDp: Int, showLabel: Boolean, desc: String = app.label): View {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        cell.addView(iconView(app, dp(iconDp)))
        if (showLabel) {
            cell.addView(TextView(this).apply {
                text = app.label
                setTextColor(Color.WHITE)
                textSize = 11.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setShadowLayer(4f, 0f, 1f, 0x99000000.toInt())
                setPadding(dp(2), dp(6), dp(2), 0)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
        }
        decorate(cell, app, desc)
        return cell
    }

    private fun iconView(app: AppEntry, px: Int): View {
        val v = View(this)
        v.layoutParams = LinearLayout.LayoutParams(px, px)
        v.background = styledIcon(app, px)
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, view.width * 0.225f)
            }
        }
        v.clipToOutline = true
        v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        return v
    }

    /** Draws every icon as an iOS-style rounded square, whatever shape the app ships. */
    private fun styledIcon(app: AppEntry, px: Int): Drawable {
        val raw: Drawable = try {
            packageManager.getActivityIcon(app.component)
        } catch (e: Exception) {
            packageManager.defaultActivityIcon
        }
        return if (raw is AdaptiveIconDrawable) {
            val l = LayerDrawable(arrayOf(raw.background ?: ColorDrawable(Color.WHITE), raw.foreground ?: ColorDrawable(0)))
            val e = -(px * 0.25f).toInt()
            for (i in 0..1) l.setLayerInset(i, e, e, e, e)
            l
        } else {
            LayerDrawable(arrayOf(ColorDrawable(Color.WHITE), InsetDrawable(raw, (px * 0.14f).toInt())))
        }
    }

    private fun decorate(v: View, app: AppEntry, desc: String) {
        v.contentDescription = desc
        v.isClickable = true
        v.isLongClickable = true
        v.setOnClickListener { launch(app) }
        v.setOnLongClickListener { showMenu(app); true }
        v.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACTION_OPTIONS, "App options"))
            }

            override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                if (action == ACTION_OPTIONS) { showMenu(app); return true }
                return super.performAccessibilityAction(host, action, args)
            }
        }
    }

    // -------------------------------------------------------------- actions

    private fun launch(app: AppEntry) {
        play("tap")
        try {
            startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(app.component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            )
        } catch (e: Exception) {
            toast("Can't open ${app.label}")
        }
    }

    private fun showMenu(app: AppEntry) {
        play("pop")
        val items = mutableListOf<Pair<String, () -> Unit>>()
        val inDock = app.key in dockKeys
        if (inDock) {
            items += "Remove from dock" to {
                dockKeys.remove(app.key); saveAndRefresh(); say("${app.label} removed from dock")
            }
        } else {
            items += "Add to dock" to {
                if (dockKeys.size >= MAX_DOCK) toast("The dock is full. Remove an app from the dock first.")
                else { dockKeys.add(app.key); saveAndRefresh(); say("${app.label} added to dock") }
            }
            if (app.key !in hidden && showPages) {
                items += "Move earlier" to { move(app, -1) }
                items += "Move later" to { move(app, 1) }
            }
        }
        if (app.key in hidden) items += "Show on home screen" to {
            hidden.remove(app.key); saveAndRefresh(); say("${app.label} shown on home screen")
        } else if (!inDock) items += "Hide from home screen" to {
            hidden.add(app.key); saveAndRefresh(); say("${app.label} hidden. It stays in App Library")
        }
        items += "App info" to {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.pkg}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        items += "Uninstall" to {
            startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.pkg}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        dialog?.dismiss()
        dialog = AlertDialog.Builder(this, DIALOG_THEME)
            .setTitle(app.label)
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .setNegativeButton("Cancel", null)
            .create()
        dialog?.setOnDismissListener { dialog = null }
        dialog?.show()
    }

    private fun move(app: AppEntry, delta: Int) {
        val keys = homeApps.map { it.key }.toMutableList()
        val i = keys.indexOf(app.key)
        val j = i + delta
        if (i < 0 || j < 0 || j >= keys.size) {
            say(if (delta < 0) "Already first" else "Already last")
            return
        }
        keys[i] = keys[j].also { keys[j] = keys[i] }
        order = keys
        saveAndRefresh()
        say("${app.label} moved to page ${j / PER_PAGE + 1}, position ${j % PER_PAGE + 1}")
    }

    private fun showCategory(name: String, apps: List<AppEntry>) {
        val lv = ListView(this)
        lv.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, apps.map { it.label })
        dialog?.dismiss()
        val d = AlertDialog.Builder(this, DIALOG_THEME)
            .setTitle(name)
            .setView(lv)
            .setNegativeButton("Close", null)
            .create()
        lv.setOnItemClickListener { _, _, i, _ -> d.dismiss(); launch(apps[i]) }
        lv.setOnItemLongClickListener { _, _, i, _ -> d.dismiss(); showMenu(apps[i]); true }
        d.setOnDismissListener { if (dialog === d) dialog = null }
        dialog = d
        d.show()
    }

    private fun showSearch() {
        play("spotlight")
        dialog?.dismiss()
        var results: List<AppEntry> = all
        var query = ""
        val lv = ListView(this)
        val et = EditText(this).apply {
            hint = "Search apps and the web"
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_GO
        }
        fun update(q: String) {
            query = q.trim()
            results = if (query.isEmpty()) all else all
                .filter { it.label.contains(query, ignoreCase = true) }
                .sortedBy { if (it.label.startsWith(query, ignoreCase = true)) 0 else 1 }
            val rows = results.map { it.label }.toMutableList()
            if (query.isNotEmpty()) rows += "Search the web for $query"
            lv.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, rows)
        }
        update("")
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), 0)
            addView(et, LinearLayout.LayoutParams(-1, -2))
            addView(lv, LinearLayout.LayoutParams(-1, dp(360)))
        }
        val d = AlertDialog.Builder(this, DIALOG_THEME)
            .setTitle("Spotlight")
            .setView(box)
            .setNegativeButton("Close", null)
            .create()
        et.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) { update(s?.toString() ?: "") }
            override fun afterTextChanged(s: Editable?) {}
        })
        et.setOnEditorActionListener { _, _, _ ->
            val first = results.firstOrNull()
            d.dismiss()
            if (first != null) launch(first) else if (query.isNotEmpty()) webSearch(query)
            true
        }
        lv.setOnItemClickListener { _, _, i, _ ->
            d.dismiss()
            if (i < results.size) launch(results[i]) else webSearch(query)
        }
        lv.setOnItemLongClickListener { _, _, i, _ ->
            if (i < results.size) { d.dismiss(); showMenu(results[i]) }
            true
        }
        d.setOnDismissListener { if (dialog === d) dialog = null }
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog = d
        d.show()
    }

    // ------------------------------------------------- launcher sound effects

    private fun initSounds() {
        val sp = SoundPool.Builder()
            .setMaxStreams(3)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            ).build()
        soundPool = sp
        val sounds = mapOf(
            "tap" to wavFromPcm(synthTap2()),
            "swish" to wavFromPcm(synthSweep(0.22, 0.03, 0.35)),
            "whoosh" to wavFromPcm(synthWhoosh2()),
            "spotlight" to wavFromPcm(synthSpotlight2()),
            "pop" to wavFromPcm(synthPop()),
            "focus" to wavFromPcm(synthFocus(), 0.5),
            "tick" to wavFromPcm(synthTick())
        )
        for ((name, bytes) in sounds) {
            try {
                val f = File(cacheDir, "sfx_$name.wav")
                f.writeBytes(bytes)
                soundIds[name] = sp.load(f.path, 1)
            } catch (e: Exception) {
                android.util.Log.w("ClearHome", "sound $name failed", e)
            }
        }
    }

    /** Plays a short original marimba-style ringtone through media volume, as a demo. */
    private fun playRingtoneDemo() {
        try {
            val file = File(cacheDir, "ringtone_demo.wav")
            file.writeBytes(wavFromPcm(synthRemix(), 0.8))
            android.media.MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
                )
                setDataSource(file.path)
                prepare()
                setOnCompletionListener { it.release() }
                start()
            }
        } catch (e: Exception) {
            android.util.Log.w("ClearHome", "ringtone demo failed", e)
        }
    }

    // ---- original sound design: marimba, beat and bass (inspired by the genre, not copied from Apple)

    private val RATE = 44100

    /** One marimba-style note. Wraps around the buffer end when [wrap] is set, so loops stay seamless. */
    private fun marimba(pcm: DoubleArray, start: Double, f: Double, amp: Double, wrap: Boolean = false) {
        val s0 = (start * RATE).toInt()
        val len = (0.9 * RATE).toInt()
        for (k in 0 until len) {
            val idx = if (wrap) (s0 + k) % pcm.size else s0 + k
            if (idx >= pcm.size) break
            val t = k / RATE.toDouble()
            val v = (sin(2 * PI * f * t) +
                0.45 * sin(2 * PI * f * 4.0 * t) * exp(-t * 22.0) +
                0.2 * sin(2 * PI * f * 9.2 * t) * exp(-t * 45.0)) *
                exp(-t * 7.5) * min(1.0, t * 500.0)
            pcm[idx] += v * amp
        }
    }

    private fun kick(pcm: DoubleArray, start: Double, amp: Double) {
        val s0 = (start * RATE).toInt()
        var ph = 0.0
        for (k in 0 until (0.25 * RATE).toInt()) {
            val t = k / RATE.toDouble()
            ph += 2 * PI * (45 + 110 * exp(-t * 28.0)) / RATE
            pcm[(s0 + k) % pcm.size] += sin(ph) * exp(-t * 14.0) * amp
        }
    }

    private fun noiseHit(pcm: DoubleArray, start: Double, amp: Double, decay: Double, len: Double, rnd: Random) {
        val s0 = (start * RATE).toInt()
        var prev = 0.0
        for (k in 0 until (len * RATE).toInt()) {
            val t = k / RATE.toDouble()
            val x = rnd.nextDouble() * 2 - 1
            val hp = x - prev
            prev = x
            pcm[(s0 + k) % pcm.size] += hp * exp(-t * decay) * amp
        }
    }

    private fun bassNote(pcm: DoubleArray, start: Double, f: Double, amp: Double) {
        val s0 = (start * RATE).toInt()
        for (k in 0 until (0.3 * RATE).toInt()) {
            val t = k / RATE.toDouble()
            val v = (sin(2 * PI * f * t) + 0.3 * sin(2 * PI * f * 2 * t)) * exp(-t * 9.0) * min(1.0, t * 300.0)
            pcm[(s0 + k) % pcm.size] += v * amp
        }
    }

    /** An 8 second, 120 bpm marimba groove with kick, clap, hats, bass and a dotted echo. Loops cleanly. */
    private fun synthRemix(): DoubleArray {
        val pcm = DoubleArray(RATE * 8)
        val rnd = Random(3)
        val freq = mapOf(
            "A4" to 440.0, "C5" to 523.25, "D5" to 587.33, "E5" to 659.25,
            "G5" to 783.99, "A5" to 880.0, "C6" to 1046.5
        )
        val bars = listOf(
            "A5 - - E5 - C6 - - A5 - E5 - G5 - - -",
            "D5 - - A5 - G5 - E5 - - D5 - E5 - - -",
            "A5 - - E5 - C6 - A5 - - G5 - E5 - D5 -",
            "C6 - A5 - G5 - E5 - D5 - E5 - A5 - - -"
        )
        val roots = doubleArrayOf(110.0, 110.0, 98.0, 82.41)
        val step = 0.125
        for ((b, bar) in bars.withIndex()) {
            val tokens = bar.split(" ")
            for ((s, tok) in tokens.withIndex()) {
                val t = (b * 16 + s) * step
                freq[tok]?.let {
                    marimba(pcm, t, it, 0.55, true)
                    marimba(pcm, t + 3 * step, it, 0.2, true) // dotted echo
                }
                if (s % 4 == 0) kick(pcm, t, 0.9)
                if (s == 4 || s == 12) noiseHit(pcm, t, 0.35, 38.0, 0.14, rnd)
                if (s % 4 == 2) noiseHit(pcm, t, 0.16, 110.0, 0.05, rnd)
                if (s == 0 || s == 6 || s == 8 || s == 14) bassNote(pcm, t, roots[b], 0.75)
            }
        }
        return pcm
    }

    /** Four rising marimba notes with a glassy shimmer. */
    private fun synthChime2(): DoubleArray {
        val pcm = DoubleArray((RATE * 1.4).toInt())
        val notes = doubleArrayOf(1046.5, 1318.5, 1568.0, 2093.0)
        for ((i, f) in notes.withIndex()) {
            marimba(pcm, i * 0.11, f, 0.8 - i * 0.05)
            marimba(pcm, i * 0.11 + 0.03, f * 2.0, 0.15)
        }
        return pcm
    }

    private fun synthTap2(): DoubleArray {
        val n = (RATE * 0.09).toInt()
        var ph = 0.0
        return DoubleArray(n) { i ->
            val t = i / RATE.toDouble()
            ph += 2 * PI * (520 + 460 * min(1.0, t / 0.03)) / RATE
            sin(ph) * exp(-t * 45.0) * min(1.0, t * 900.0)
        }
    }

    private fun synthSpotlight2(): DoubleArray {
        val pcm = DoubleArray((RATE * 0.75).toInt())
        marimba(pcm, 0.0, 1318.5, 0.9)
        marimba(pcm, 0.07, 1568.0, 0.8)
        marimba(pcm, 0.14, 2093.0, 0.7)
        return pcm
    }

    private fun synthWhoosh2(): DoubleArray {
        val a = synthSweep(0.36, 0.35, 0.03)
        val b = synthSweep(0.36, 0.04, 0.01)
        return DoubleArray(a.size) { a[it] * 0.7 + b[it] * 1.6 }
    }

    private fun handleDemo(i: Intent?) {
        when (i?.getStringExtra("demo")) {
            "ringtone" -> playRingtoneDemo()
            "dark" -> playPcm(synthDarkRing(), 0.8)
            "darktext" -> playPcm(synthDarkText(), 0.8)
        }
    }

    private var player: android.media.MediaPlayer? = null

    private fun playPcm(pcm: DoubleArray, level: Double) {
        try {
            player?.release()
            val file = File(cacheDir, "demo_sound.wav")
            file.writeBytes(wavFromPcm(pcm, level))
            player = android.media.MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
                )
                setDataSource(file.path)
                prepare()
                start()
            }
        } catch (e: Exception) {
            android.util.Log.w("ClearHome", "playPcm failed", e)
        }
    }

    // ---- original dark-fantasy sound set: heartbeat, backwards clock, reversed bells, choir-like pad

    private fun thump(pcm: DoubleArray, start: Double, amp: Double) {
        val s0 = (start * RATE).toInt()
        var ph = 0.0
        for (k in 0 until (0.3 * RATE).toInt()) {
            val t = k / RATE.toDouble()
            ph += 2 * PI * (35 + 50 * exp(-t * 20.0)) / RATE
            pcm[(s0 + k) % pcm.size] += sin(ph) * exp(-t * 16.0) * amp
        }
    }

    private fun heartbeat(pcm: DoubleArray, start: Double, amp: Double) {
        thump(pcm, start, amp)
        thump(pcm, start + 0.22, amp * 0.7)
    }

    private fun clockTick(pcm: DoubleArray, start: Double, amp: Double, tock: Boolean, rnd: Random) {
        noiseHit(pcm, start, amp, 240.0, 0.03, rnd)
        if (tock) {
            val s0 = (start * RATE).toInt()
            for (k in 0 until (0.06 * RATE).toInt()) {
                val t = k / RATE.toDouble()
                pcm[(s0 + k) % pcm.size] += sin(2 * PI * 420.0 * t) * exp(-t * 70.0) * amp * 0.8
            }
        }
    }

    /** A bell played backwards: it swells up and ends right at [endAt]. */
    private fun reversedBell(pcm: DoubleArray, endAt: Double, f: Double, amp: Double, wrap: Boolean) {
        val len = (1.5 * RATE).toInt()
        val tmp = DoubleArray(len) { k ->
            val t = k / RATE.toDouble()
            (sin(2 * PI * f * t) + 0.5 * sin(2 * PI * f * 2.76 * t) + 0.3 * sin(2 * PI * f * 5.4 * t)) * exp(-t * 3.2)
        }
        val e0 = (endAt * RATE).toInt()
        for (k in 0 until len) {
            val idx0 = e0 - len + k
            val idx = if (wrap) ((idx0 % pcm.size) + pcm.size) % pcm.size else idx0
            if (idx < 0 || idx >= pcm.size) continue
            pcm[idx] += tmp[len - 1 - k] * amp
        }
    }

    private fun padChord(pcm: DoubleArray, freqs: DoubleArray, amp: Double) {
        val seconds = pcm.size / RATE.toDouble()
        for (f in freqs) for (detune in doubleArrayOf(0.997, 1.0, 1.003)) {
            val ff = f * detune
            for (i in pcm.indices) {
                val t = i / RATE.toDouble()
                val vib = 0.5 * sin(2 * PI * 5.0 * t)
                val swell = 1.0 + 0.4 * sin(2 * PI * t / (seconds / 2))
                pcm[i] += sin(2 * PI * ff * t + vib) * amp * swell / 3.0
            }
        }
    }

    /** 8 second ominous loop: heartbeat, ticking clock, reversed bells, hollow pad and sparse music-box notes. */
    private fun synthDarkRing(): DoubleArray {
        val pcm = DoubleArray(RATE * 16)
        val rnd = Random(11)
        // Constant low drone, then two chords that swell in and out: A minor, then F.
        padChord(pcm, doubleArrayOf(55.0), 0.14)
        padWindow(pcm, doubleArrayOf(110.0, 164.875, 220.0, 261.625), 0.18, 0.0, 8.0)
        padWindow(pcm, doubleArrayOf(87.375, 130.875, 174.625, 261.625), 0.18, 8.0, 16.0)
        for (b in 0 until 16) heartbeat(pcm, b * 1.0, if (b >= 8) 0.9 else 0.8)
        for (k in 0 until 32) clockTick(pcm, 0.25 + k * 0.5, 0.22, k % 2 == 1, rnd)
        for ((f, end) in listOf(880.0 to 2.0, 659.25 to 6.0, 698.5 to 10.0, 783.99 to 14.0)) {
            reversedBell(pcm, end, f, 0.35, true)
        }
        val box = listOf(
            880.0 to 2.0, 1046.5 to 2.25, 1318.5 to 2.5, 1174.7 to 3.0, 880.0 to 3.5,
            659.25 to 6.0, 783.99 to 6.25, 880.0 to 6.5, 1046.5 to 7.0,
            1046.5 to 10.0, 880.0 to 10.25, 698.5 to 10.5, 783.99 to 11.0, 880.0 to 11.5,
            1318.5 to 13.0, 1174.7 to 13.25, 1046.5 to 13.5, 880.0 to 14.25, 659.25 to 15.0
        )
        for ((f, t) in box) marimba(pcm, t, f, 0.3, true)
        return pcm
    }

    /** A chord that fades in and out between [t0] and [t1] seconds. */
    private fun padWindow(pcm: DoubleArray, freqs: DoubleArray, amp: Double, t0: Double, t1: Double) {
        val i0 = (t0 * RATE).toInt()
        val i1 = minOf((t1 * RATE).toInt(), pcm.size)
        for (f in freqs) for (detune in doubleArrayOf(0.997, 1.0, 1.003)) {
            val ff = f * detune
            for (i in i0 until i1) {
                val t = i / RATE.toDouble()
                val w = sin(PI * (i - i0) / (i1 - i0).toDouble())
                val vib = 0.5 * sin(2 * PI * 5.0 * t)
                pcm[i] += sin(2 * PI * ff * t + vib) * amp * w * w / 3.0
            }
        }
    }

    /** About 1.8 seconds: two ticks, a backwards bell, then a low thump and a bell. */
    private fun synthDarkText(): DoubleArray {
        val pcm = DoubleArray((RATE * 2.0).toInt())
        val rnd = Random(5)
        clockTick(pcm, 0.0, 0.4, false, rnd)
        clockTick(pcm, 0.14, 0.4, true, rnd)
        reversedBell(pcm, 0.85, 880.0, 0.5, false)
        thump(pcm, 0.85, 0.9)
        marimba(pcm, 0.85, 880.0, 0.7)
        marimba(pcm, 0.85, 1760.0, 0.25)
        return pcm
    }

    private fun synthFocus(): DoubleArray {
        val n = (RATE * 0.04).toInt()
        return DoubleArray(n) { i ->
            val t = i / RATE.toDouble()
            sin(2 * PI * 1760.0 * t) * exp(-t * 90.0) * min(1.0, t * 1500.0)
        }
    }

    // ---- default home screen

    private val REQ_HOME = 73
    private var lastDefault = false

    private fun isDefaultHome(): Boolean = try {
        getSystemService(android.app.role.RoleManager::class.java)
            .isRoleHeld(android.app.role.RoleManager.ROLE_HOME)
    } catch (e: Exception) {
        false
    }

    /** Asks Android to make this the default home app. Android shows its own confirmation. */
    private fun requestDefaultHome() {
        try {
            val rm = getSystemService(android.app.role.RoleManager::class.java)
            if (rm.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME)) {
                @Suppress("DEPRECATION")
                startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME), REQ_HOME)
                return
            }
        } catch (e: Exception) {
            android.util.Log.w("ClearHome", "role request failed", e)
        }
        try {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        } catch (e: Exception) {
            toast("Open Settings, Apps, Default apps, Home app")
        }
    }

    // ---- sound chooser

    private var pendingApply: Pair<Boolean, Uri>? = null
    private val REQ_RING = 71
    private val REQ_NOTIF = 72

    private fun showSounds() {
        dialog?.dismiss()
        val items = mutableListOf<Pair<String, () -> Unit>>()
        items += "Ringtone: dark fantasy loop" to {
            ensureSound("ringDark2", "Clear Home Dark Loop Long", true) { wavFromPcm(synthDarkRing(), 0.8) }
                ?.let { applySound(true, it) } ?: toast("Couldn't create the ringtone")
        }
        items += "Ringtone: remix groove" to {
            installRingtone()?.let { applySound(true, it) } ?: toast("Couldn't create the ringtone")
        }
        items += "Ringtone: choose my own file" to { pickAudio(REQ_RING) }
        items += "Text and notification tone: dark tick and bell" to {
            ensureSound("notifDark", "Clear Home Dark Bell", false) { wavFromPcm(synthDarkText(), 0.8) }
                ?.let { applySound(false, it) } ?: toast("Couldn't create the sound")
        }
        items += "Text and notification tone: rising marimba" to {
            installChime()?.let { applySound(false, it) } ?: toast("Couldn't create the sound")
        }
        items += "Text and notification tone: choose my own file" to { pickAudio(REQ_NOTIF) }
        items += "Demo: dark fantasy ringtone" to { playPcm(synthDarkRing(), 0.8) }
        items += "Demo: dark text tone" to { playPcm(synthDarkText(), 0.8) }
        items += "Demo: remix ringtone" to { playRingtoneDemo() }
        items += "Restore my original ringtone and notification sound" to { restoreSounds() }
        val d = AlertDialog.Builder(this, DIALOG_THEME)
            .setTitle("Sounds")
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .setNegativeButton("Close", null)
            .create()
        d.setOnDismissListener { if (dialog === d) dialog = null }
        dialog = d
        d.show()
    }

    private fun applySound(ring: Boolean, uri: Uri) {
        try {
            if (!Settings.System.canWrite(this)) {
                pendingApply = ring to uri
                say("Turn on Allow modify system settings for Clear Home, then come back")
                startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
                return
            }
            val type = if (ring) RingtoneManager.TYPE_RINGTONE else RingtoneManager.TYPE_NOTIFICATION
            val origKey = if (ring) "origRing" else "origSound"
            if (prefs.getString(origKey, null) == null) {
                val orig = RingtoneManager.getActualDefaultRingtoneUri(this, type)
                prefs.edit().putString(origKey, orig?.toString() ?: "").apply()
            }
            RingtoneManager.setActualDefaultRingtoneUri(this, type, uri)
            if (ring) prefs.edit().putBoolean("ring", true).apply()
            else prefs.edit().putBoolean("chime", true).putInt("chimeV", 2).apply()
            say(if (ring) "Ringtone changed" else "Notification tone changed")
            toast(if (ring) "Ringtone changed" else "Notification tone changed")
        } catch (e: Exception) {
            android.util.Log.w("ClearHome", "applySound failed", e)
            toast("Couldn't change the sound")
        }
    }

    private fun restoreSounds() {
        try {
            if (!Settings.System.canWrite(this)) {
                toast("Allow modify system settings first"); return
            }
            for ((key, type) in listOf(
                "origRing" to RingtoneManager.TYPE_RINGTONE,
                "origSound" to RingtoneManager.TYPE_NOTIFICATION
            )) {
                val orig = prefs.getString(key, null) ?: continue
                RingtoneManager.setActualDefaultRingtoneUri(this, type, if (orig.isEmpty()) null else Uri.parse(orig))
                prefs.edit().remove(key).apply()
            }
            prefs.edit().putBoolean("ring", false).putBoolean("chime", false).apply()
            say("Original sounds restored")
            toast("Original sounds restored")
        } catch (e: Exception) {
            toast("Couldn't restore the sounds")
        }
    }

    private fun ensureSound(key: String, name: String, ring: Boolean, bytes: () -> ByteArray): Uri? {
        prefs.getString(key, null)?.let { saved ->
            try {
                contentResolver.openInputStream(Uri.parse(saved))?.close()
                return Uri.parse(saved)
            } catch (_: Exception) {}
        }
        val m = android.provider.MediaStore.Audio.Media::class.java
        val values = ContentValues().apply {
            put(android.provider.MediaStore.Audio.Media.DISPLAY_NAME, "$name.wav")
            put(android.provider.MediaStore.Audio.Media.TITLE, name)
            put(android.provider.MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
            put(
                android.provider.MediaStore.Audio.Media.RELATIVE_PATH,
                if (ring) Environment.DIRECTORY_RINGTONES else Environment.DIRECTORY_NOTIFICATIONS
            )
            put(if (ring) android.provider.MediaStore.Audio.Media.IS_RINGTONE else android.provider.MediaStore.Audio.Media.IS_NOTIFICATION, 1)
            put(android.provider.MediaStore.Audio.Media.IS_MUSIC, 0)
        }
        val coll = android.provider.MediaStore.Audio.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = contentResolver.insert(coll, values) ?: return null
        contentResolver.openOutputStream(uri)?.use { it.write(bytes()) } ?: return null
        prefs.edit().putString(key, uri.toString()).apply()
        return uri
    }

    private fun pickAudio(code: Int) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
        }
        @Suppress("DEPRECATION")
        startActivityForResult(i, code)
    }

    @Deprecated("Used for the audio file picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_HOME) {
            pager.adapter?.notifyDataSetChanged()
            say(if (isDefaultHome()) "Clear Home is now your home screen" else "Your home screen was not changed")
        }
        if (resultCode == RESULT_OK && (requestCode == REQ_RING || requestCode == REQ_NOTIF)) {
            data?.data?.let { importAudio(it, requestCode == REQ_RING) }
        }
    }

    /** Copies a file the user picked into the media library so the phone can use it as a ringtone or tone. */
    private fun importAudio(src: Uri, ring: Boolean) {
        try {
            var name = "My sound"
            contentResolver.query(src, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) name = it.getString(0) ?: name
            }
            val mime = contentResolver.getType(src) ?: "audio/mpeg"
            val values = ContentValues().apply {
                put(android.provider.MediaStore.Audio.Media.DISPLAY_NAME, name)
                put(android.provider.MediaStore.Audio.Media.TITLE, name.substringBeforeLast('.'))
                put(android.provider.MediaStore.Audio.Media.MIME_TYPE, mime)
                put(
                    android.provider.MediaStore.Audio.Media.RELATIVE_PATH,
                    if (ring) Environment.DIRECTORY_RINGTONES else Environment.DIRECTORY_NOTIFICATIONS
                )
                put(if (ring) android.provider.MediaStore.Audio.Media.IS_RINGTONE else android.provider.MediaStore.Audio.Media.IS_NOTIFICATION, 1)
                put(android.provider.MediaStore.Audio.Media.IS_MUSIC, 0)
            }
            val coll = android.provider.MediaStore.Audio.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val dest = contentResolver.insert(coll, values) ?: run { toast("Couldn't import that file"); return }
            contentResolver.openInputStream(src)?.use { input ->
                contentResolver.openOutputStream(dest)?.use { out -> input.copyTo(out) }
            }
            applySound(ring, dest)
        } catch (e: Exception) {
            android.util.Log.w("ClearHome", "importAudio failed", e)
            toast("Couldn't import that file")
        }
    }

    private fun play(name: String) {
        if (!sfx) return
        val id = soundIds[name] ?: return
        soundPool?.play(id, 0.45f, 0.45f, 1, 0, 1f)
    }

    private fun wavFromPcm(pcm: DoubleArray, level: Double = 0.6): ByteArray {
        val rate = 44100
        val peak = pcm.maxOf { abs(it) }.coerceAtLeast(1e-9)
        val data = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (v in pcm) data.putShort((v / peak * level * 32767).toInt().toShort())
        val out = ByteBuffer.allocate(44 + pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVE".toByteArray())
        out.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate)
            .putInt(rate * 2).putShort(2).putShort(16)
        out.put("data".toByteArray()).putInt(pcm.size * 2).put(data.array())
        return out.array()
    }

    /** Soft tap, like a light touch on glass. */
    private fun synthTap(): DoubleArray {
        val n = (44100 * 0.07).toInt()
        return DoubleArray(n) { i ->
            val t = i / 44100.0
            sin(2 * PI * 760.0 * t) * exp(-t * 55.0) * min(1.0, t * 800.0)
        }
    }

    /** Airy swipe: noise passed through a sweeping low-pass filter. */
    private fun synthSweep(seconds: Double, fromCut: Double, toCut: Double): DoubleArray {
        val n = (44100 * seconds).toInt()
        val rnd = Random(7)
        var y = 0.0
        return DoubleArray(n) { i ->
            val p = i / n.toDouble()
            val a = fromCut + (toCut - fromCut) * p
            y += a * (rnd.nextDouble() * 2 - 1 - y)
            val env = sin(PI * p).let { it * it }
            y * env
        }
    }

    private fun synthBells(freqs: DoubleArray, gap: Double, seconds: Double): DoubleArray {
        val rate = 44100
        val n = (rate * (seconds + gap * freqs.size)).toInt()
        val pcm = DoubleArray(n)
        for ((k, f) in freqs.withIndex()) {
            val s0 = (k * gap * rate).toInt()
            for (i in s0 until n) {
                val t = (i - s0) / rate.toDouble()
                pcm[i] += (sin(2 * PI * f * t) + 0.25 * sin(2 * PI * f * 2.76 * t) * exp(-t * 14.0)) *
                    exp(-t * 11.0) * min(1.0, t * 300.0)
            }
        }
        return pcm
    }

    private fun synthPop(): DoubleArray {
        val n = (44100 * 0.1).toInt()
        var phase = 0.0
        return DoubleArray(n) { i ->
            val t = i / 44100.0
            phase += 2 * PI * (360.0 - 1200.0 * t) / 44100.0
            sin(phase) * exp(-t * 32.0) * min(1.0, t * 600.0)
        }
    }

    private fun synthTick(): DoubleArray {
        val n = (44100 * 0.03).toInt()
        return DoubleArray(n) { i ->
            val t = i / 44100.0
            sin(2 * PI * 2100.0 * t) * exp(-t * 140.0)
        }
    }

    // ----------------------------------------------- notification sound

    private var pendingChime = false

    override fun onResume() {
        super.onResume()
        if (::pager.isInitialized && isDefaultHome() != lastDefault) pager.adapter?.notifyDataSetChanged()
        pendingApply?.let { (ring, uri) ->
            pendingApply = null
            if (Settings.System.canWrite(this)) applySound(ring, uri)
        }
        if (pendingRing) {
            pendingRing = false
            if (Settings.System.canWrite(this)) setRingtone(true)
        }
        if (pendingChime) {
            pendingChime = false
            if (Settings.System.canWrite(this)) setChime(true)
            else say("Permission not granted. Notification sound unchanged")
        }
    }

    /** Sets or restores the phone's default notification sound. Apps with their own custom sound keep it. */
    private fun setChime(on: Boolean) {
        try {
            if (on) {
                if (!Settings.System.canWrite(this)) {
                    pendingChime = true
                    say("Turn on Allow modify system settings for Clear Home, then come back")
                    startActivity(
                        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))
                    )
                    return
                }
                val uri = installChime() ?: run { toast("Couldn't create the sound"); return }
                if (prefs.getString("origSound", null) == null) {
                    val orig = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_NOTIFICATION)
                    prefs.edit().putString("origSound", orig?.toString() ?: "").apply()
                }
                RingtoneManager.setActualDefaultRingtoneUri(this, RingtoneManager.TYPE_NOTIFICATION, uri)
                prefs.edit().putBoolean("chime", true).apply()
                say("iOS-style notification sound on")
            } else {
                val orig = prefs.getString("origSound", "") ?: ""
                RingtoneManager.setActualDefaultRingtoneUri(
                    this, RingtoneManager.TYPE_NOTIFICATION, if (orig.isEmpty()) null else Uri.parse(orig)
                )
                prefs.edit().putBoolean("chime", false).remove("origSound").apply()
                say("Original notification sound restored")
            }
        } catch (e: Exception) {
            android.util.Log.w("ClearHome", "setChime failed", e)
            toast("Couldn't change the notification sound")
        }
    }

    private fun installChime(): Uri? {
        prefs.getString("chimeUri2", null)?.let { saved ->
            try {
                contentResolver.openInputStream(Uri.parse(saved))?.close()
                return Uri.parse(saved)
            } catch (_: Exception) {}
        }
        val values = ContentValues().apply {
            put(android.provider.MediaStore.Audio.Media.DISPLAY_NAME, "Clear Home Chime 2.wav")
            put(android.provider.MediaStore.Audio.Media.TITLE, "Clear Home Chime 2")
            put(android.provider.MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
            put(android.provider.MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_NOTIFICATIONS)
            put(android.provider.MediaStore.Audio.Media.IS_NOTIFICATION, 1)
            put(android.provider.MediaStore.Audio.Media.IS_MUSIC, 0)
        }
        val coll = android.provider.MediaStore.Audio.Media.getContentUri(
            android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY
        )
        val uri = contentResolver.insert(coll, values) ?: return null
        contentResolver.openOutputStream(uri)?.use { it.write(wavFromPcm(synthChime2(), 0.7)) } ?: return null
        prefs.edit().putString("chimeUri2", uri.toString()).apply()
        return uri
    }

    private var pendingRing = false

    /** Sets or restores the phone's default ringtone (the original remix-style groove made here). */
    private fun setRingtone(on: Boolean) {
        try {
            if (on) {
                if (!Settings.System.canWrite(this)) {
                    pendingRing = true
                    say("Turn on Allow modify system settings for Clear Home, then come back")
                    startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
                    return
                }
                val uri = installRingtone() ?: run { toast("Couldn't create the ringtone"); return }
                if (prefs.getString("origRing", null) == null) {
                    val orig = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_RINGTONE)
                    prefs.edit().putString("origRing", orig?.toString() ?: "").apply()
                }
                RingtoneManager.setActualDefaultRingtoneUri(this, RingtoneManager.TYPE_RINGTONE, uri)
                prefs.edit().putBoolean("ring", true).apply()
                say("Remix ringtone on")
            } else {
                val orig = prefs.getString("origRing", "") ?: ""
                RingtoneManager.setActualDefaultRingtoneUri(
                    this, RingtoneManager.TYPE_RINGTONE, if (orig.isEmpty()) null else Uri.parse(orig)
                )
                prefs.edit().putBoolean("ring", false).remove("origRing").apply()
                say("Original ringtone restored")
            }
        } catch (e: Exception) {
            android.util.Log.w("ClearHome", "setRingtone failed", e)
            toast("Couldn't change the ringtone")
        }
    }

    private fun installRingtone(): Uri? {
        prefs.getString("ringUri", null)?.let { saved ->
            try {
                contentResolver.openInputStream(Uri.parse(saved))?.close()
                return Uri.parse(saved)
            } catch (_: Exception) {}
        }
        val values = ContentValues().apply {
            put(android.provider.MediaStore.Audio.Media.DISPLAY_NAME, "Clear Home Remix.wav")
            put(android.provider.MediaStore.Audio.Media.TITLE, "Clear Home Remix")
            put(android.provider.MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
            put(android.provider.MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_RINGTONES)
            put(android.provider.MediaStore.Audio.Media.IS_RINGTONE, 1)
            put(android.provider.MediaStore.Audio.Media.IS_MUSIC, 0)
        }
        val coll = android.provider.MediaStore.Audio.Media.getContentUri(
            android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY
        )
        val uri = contentResolver.insert(coll, values) ?: return null
        contentResolver.openOutputStream(uri)?.use { it.write(wavFromPcm(synthRemix(), 0.8)) } ?: return null
        prefs.edit().putString("ringUri", uri.toString()).apply()
        return uri
    }

    /** A short, original three-note glass chime, synthesised here. It is similar in feel to iOS, not a copy. */
    private fun buildChimeWav(): ByteArray {
        val rate = 44100
        val total = (rate * 1.3).toInt()
        val pcm = DoubleArray(total)
        val starts = doubleArrayOf(0.0, 0.16, 0.32)
        val freqs = doubleArrayOf(1046.5, 1318.5, 1568.0)
        for (n in 0..2) {
            val s0 = (starts[n] * rate).toInt()
            for (i in s0 until total) {
                val t = (i - s0) / rate.toDouble()
                val env = exp(-t * 6.0) * min(1.0, t * 250.0)
                val tone = sin(2 * PI * freqs[n] * t) +
                    0.35 * sin(2 * PI * freqs[n] * 2.76 * t) * exp(-t * 12.0) +
                    0.15 * sin(2 * PI * freqs[n] * 5.4 * t) * exp(-t * 20.0)
                pcm[i] += tone * env
            }
        }
        val peak = pcm.maxOf { abs(it) }.coerceAtLeast(1e-9)
        val data = ByteBuffer.allocate(total * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (v in pcm) data.putShort((v / peak * 0.7 * 32767).toInt().toShort())
        val out = ByteBuffer.allocate(44 + total * 2).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray()).putInt(36 + total * 2).put("WAVE".toByteArray())
        out.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate)
            .putInt(rate * 2).putShort(2).putShort(16)
        out.put("data".toByteArray()).putInt(total * 2).put(data.array())
        return out.array()
    }

    private fun webSearch(q: String) {
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q)))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            toast("Can't open the web search")
        }
    }

    private fun showSettings() {
        dialog?.dismiss()
        val labels = arrayOf(
            "Show home screen pages", "Show dock", "iOS-style notification sound",
            "Launcher sound effects", "Remix-style ringtone"
        )
        val checked = booleanArrayOf(
            showPages, showDock, prefs.getBoolean("chime", false), sfx, prefs.getBoolean("ring", false)
        )
        val d = AlertDialog.Builder(this, DIALOG_THEME)
            .setTitle("Launcher settings")
            .setMultiChoiceItems(labels, checked) { dlg, i, on ->
                if (i == 4) {
                    dlg.dismiss()
                    setRingtone(on)
                    return@setMultiChoiceItems
                }
                if (i == 3) {
                    sfx = on
                    prefs.edit().putBoolean("sfx", on).apply()
                    play("tick")
                    say(if (on) "Launcher sound effects on" else "Launcher sound effects off")
                    return@setMultiChoiceItems
                }
                if (i == 2) {
                    dlg.dismiss()
                    setChime(on)
                    return@setMultiChoiceItems
                }
                if (i == 0) {
                    showPages = on
                    prefs.edit().putBoolean("showPages", on).apply()
                } else {
                    showDock = on
                    prefs.edit().putBoolean("showDock", on).apply()
                }
                saveAndRefresh()
                pager.setCurrentItem(visiblePages(), false)
                say(
                    if (i == 0) (if (on) "Home screen pages shown" else "App Library only")
                    else (if (on) "Dock shown" else "Dock hidden")
                )
            }
            .setPositiveButton("Done", null)
            .create()
        d.setOnDismissListener { if (dialog === d) dialog = null }
        dialog = d
        d.show()
    }

    /** Pulls down the notification shade or quick settings (the Control Center equivalent). */
    private fun expandPanel(method: String) {
        play("whoosh")
        try {
            val sb = getSystemService("statusbar")
            Class.forName("android.app.StatusBarManager").getMethod(method).invoke(sb)
        } catch (e: Throwable) {
            android.util.Log.w("ClearHome", "expandPanel failed", e)
            toast("Couldn't open that panel from here")
        }
    }

    private fun pillButton(text: String, desc: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 13f
        gravity = Gravity.CENTER
        minHeight = dp(44)
        setPadding(dp(14), dp(6), dp(14), dp(6))
        background = rounded(0x40FFFFFF, dp(22))
        contentDescription = desc
        isClickable = true
        setOnClickListener { onClick() }
    }

    // -------------------------------------------------------------- helpers

    private fun say(text: String) {
        if (!::root.isInitialized) return
        @Suppress("DEPRECATION")
        root.announceForAccessibility(text)
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
    }
}
