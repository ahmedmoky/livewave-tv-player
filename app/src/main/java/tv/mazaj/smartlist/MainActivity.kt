package tv.mazaj.smartlist

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import coil.dispose
import coil.load
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import okhttp3.OkHttpClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** One line of a pop-up sheet (options, groups, tracks, guide, settings). */
private class Item(
    val label: String,
    val left: String? = null,
    val value: (() -> String?)? = null,
    val mark: Boolean = false,
    val yellow: Boolean = false,
    val action: (() -> Unit)? = null,
)

/**
 * One screen. The video fills it; layers open over it with the remote:
 * the channel list (OK), options (MENU / long OK), guide, info, the player bar and settings.
 * BACK always closes the top layer first.
 */
@OptIn(UnstableApi::class)
class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private lateinit var surface: SurfaceView
    private lateinit var subs: TextView
    private lateinit var spinner: ProgressBar

    private lateinit var listLayer: LinearLayout
    private lateinit var listTab: LinearLayout
    private lateinit var listTitle: TextView
    private lateinit var listIcon: TextView
    private lateinit var listCount: TextView
    private lateinit var listPanel: LinearLayout
    private lateinit var list: ListView
    private lateinit var dots: DotsView
    private lateinit var legend: LinearLayout

    private lateinit var bar: LinearLayout
    private lateinit var barLine: MiniBar
    private lateinit var barName: TextView
    private lateinit var barLogo: LogoView
    private lateinit var barFmt: TextView
    private lateinit var nowTime: TextView
    private lateinit var nowTitle: TextView
    private lateinit var nowLeft: TextView
    private lateinit var nextTime: TextView
    private lateinit var nextTitle: TextView
    private lateinit var nextLeft: TextView
    private lateinit var barClock: TextView
    private lateinit var barStar: TextView
    private lateinit var barState: TextView
    private lateinit var controls: LinearLayout
    private val ctl = LinkedHashMap<String, TextView>()

    private lateinit var infoBox: LinearLayout
    private lateinit var infoTitle: TextView
    private lateinit var infoBody: TextView
    private lateinit var infoScroll: ScrollView

    private lateinit var sheetLayer: FrameLayout
    private lateinit var sheetCol: LinearLayout
    private lateinit var sheetTab: TextView
    private lateinit var sheetBox: LinearLayout
    private lateinit var sheetList: ListView
    private var sheetItems: List<Item> = emptyList()
    private var sheetKeep = false
    private var sheetReturn: View? = null

    private lateinit var toastView: TextView

    private var player: ExoPlayer? = null
    private var views: List<Group> = emptyList()
    private var shown = 0
    private var sel = 0
    private var playView = -1
    private var playIdx = -1
    private var playUrl: String? = null
    private var retries = 0
    private var format = ""
    private var longOk = false
    private var okWatching = false
    private var pausedAt = 0L
    private var zapAt = 0L
    private val adapter = ChannelAdapter()
    private val sheetAdapter = SheetAdapter()
    private val hm = SimpleDateFormat("HH:mm", Locale.US)

    private val hideBar = Runnable { hideBarNow() }
    private val hideToast = Runnable { toastView.visibility = View.GONE }
    private val tick = object : Runnable {
        override fun run() {
            if (bar.visibility == View.VISIBLE) updateBar()
            if (listLayer.visibility == View.VISIBLE) adapter.notifyDataSetChanged()
            ui.postDelayed(this, 30_000)
        }
    }

    private val groupCount get() = views.size.coerceAtLeast(1)
    private val uploadRow get() = views.isEmpty()
    private fun items(): List<Channel> = if (uploadRow) emptyList() else views[shown].channels
    private fun current(): Channel? = views.getOrNull(playView)?.channels?.getOrNull(playIdx)
    private fun selected(): Channel? = items().getOrNull(sel)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Store.init(this)
        Store.load(this)
        Ui.init(this)
        // Logos: one loader with a real User-Agent (some logo hosts refuse the default one).
        coil.Coil.setImageLoader(
            coil.ImageLoader.Builder(applicationContext)
                .okHttpClient {
                    Net.http.newBuilder().addInterceptor { ch -> ch.proceed(ch.request().newBuilder().header("User-Agent", "LiveWave/${BuildConfigVersion.NAME} (Android TV)").build()) }.build()
                }
                .build(),
        )
        if (Build.VERSION.SDK_INT >= 26) window.colorMode = ActivityInfo.COLOR_MODE_HDR
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildUi()
        rebuildViews()
        loadEpg(false)
        if (Store.groups.isEmpty()) {
            showGroup(0, 0)
            showList()
            startActivityForResult(Intent(this, UploadActivity::class.java), 1)
            return
        }
        val last = Store.lastUrl
        if (Ui.resumeLast && last.isNotEmpty()) {
            val v = views.indices.firstOrNull { i -> isRealView(i) && views[i].channels.any { it.url == last } }
                ?: views.indices.firstOrNull { i -> views[i].channels.any { it.url == last } }
            if (v != null) {
                play(v, views[v].channels.indexOfFirst { it.url == last })
                return
            }
        }
        showGroup(firstRealView(), 0)
        showList()
    }

    // ---------------------------------------------------------------- views of the list

    private val favName = "المفضلة"
    private val allName = "كل القنوات"
    private var favViews = 0

    private fun isRealView(i: Int) = i >= favViews
    private fun firstRealView() = favViews.coerceAtMost(views.size)

    private fun sorted(l: List<Channel>) = if (Ui.sortAz) l.sortedBy { it.name.lowercase(Locale.ROOT) } else l

    /** Favourites and "all channels" come first, then the list's own groups. */
    private fun rebuildViews() {
        val fav = Ui.favs()
        val all = Store.groups.flatMap { it.channels }
        val out = ArrayList<Group>()
        val favCh = all.filter { it.url in fav }.distinctBy { it.url }
        if (favCh.isNotEmpty()) out.add(Group(favName, sorted(favCh)))
        if (Ui.showAll && Store.groups.size > 1) out.add(Group(allName, sorted(all)))
        favViews = out.size
        Store.groups.forEach { out.add(Group(it.name, sorted(it.channels))) }
        val oldPlayName = views.getOrNull(playView)?.name
        val oldShownName = views.getOrNull(shown)?.name
        val oldSelUrl = selected()?.url
        views = out
        val url = playUrl
        if (url != null) {
            playView = views.indexOfFirst { it.name == oldPlayName && it.channels.any { c -> c.url == url } }
                .takeIf { it >= 0 } ?: views.indexOfFirst { v -> v.channels.any { it.url == url } }
            playIdx = views.getOrNull(playView)?.channels?.indexOfFirst { it.url == url } ?: -1
        }
        val s = views.indexOfFirst { it.name == oldShownName }
        // (was coerceAtMost(views.size): one past the end, and the list crashed when the shown group vanished)
        shown = if (s >= 0) s else shown.coerceAtMost(views.size - 1).coerceAtLeast(0)
        sel = items().indexOfFirst { it.url == oldSelUrl }.takeIf { it >= 0 } ?: sel.coerceAtMost((items().size - 1).coerceAtLeast(0))
    }

    // ---------------------------------------------------------------- building the screen

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Float) = v * resources.displayMetrics.density

    private fun text(sp: Float, color: Int, bold: Boolean = false, rtl: Boolean = true) = TextView(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        if (rtl) {
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }
    }

    /** A small rounded tile holding a group's emoji. */
    private fun iconTile(sp: Float) = TextView(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        gravity = Gravity.CENTER
        includeFontPadding = false
    }

    private fun setGroupIcon(t: TextView, name: String) {
        val (emoji, color) = groupIcon(name)
        t.text = emoji
        t.background = GradientDrawable().apply { setColor(color); cornerRadius = dpf(7f) }
    }

    /** A channel logo: the picture when there is one, else two letters on a coloured tile. */
    private inner class LogoView {
        val box = FrameLayout(this@MainActivity)
        val img = ImageView(this@MainActivity).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(dp(3), dp(2), dp(3), dp(2)) }
        // A light tile so dark logos stay readable on the dark panels.
        val logoBg = GradientDrawable().apply { setColor(Color.parseColor("#EEF1F6")); cornerRadius = dpf(6f) }
        val ini = TextView(this@MainActivity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        private var shownUrl: String? = null
        private val iniBg = GradientDrawable().apply { cornerRadius = dpf(6f) }

        init {
            ini.background = iniBg
            box.addView(ini, FrameLayout.LayoutParams(-1, -1))
            box.addView(img, FrameLayout.LayoutParams(-1, -1))
        }

        fun bind(name: String, url: String?) {
            ini.text = initials(name)
            iniBg.setColor(tileColor(name))
            if (url == shownUrl && img.drawable != null) return
            shownUrl = url
            img.setImageDrawable(null)
            img.background = null
            ini.visibility = View.VISIBLE
            if (url == null) { img.dispose(); return }
            img.load(url) {
                size(160, 100)
                crossfade(false)
                allowHardware(false)
                listener(
                    onSuccess = { _, _ -> ini.visibility = View.INVISIBLE; img.background = logoBg },
                    onError = { _, _ -> ini.visibility = View.VISIBLE },
                )
            }
        }
    }

    private fun rowSelector() = StateListDrawable().apply {
        addState(intArrayOf(), ColorDrawable(K.ROW_HI))
    }

    private fun buildUi() {
        root = FrameLayout(this).apply {
            background = backdrop()
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            clipChildren = true
            isFocusable = true
        }
        surface = SurfaceView(this).apply { visibility = View.GONE }
        root.addView(surface, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> applyAspect() }

        subs = text(22f, Color.WHITE).apply {
            maxLines = 3
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setShadowLayer(dpf(3f), 0f, dpf(1f), Color.BLACK)
            visibility = View.GONE
        }
        root.addView(subs, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(60), 0, dp(60), dp(40)) })

        spinner = ProgressBar(this).apply {
            visibility = View.GONE
            indeterminateTintList = ColorStateList.valueOf(Color.WHITE)
        }
        root.addView(spinner, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER))

        buildList()
        buildBar()
        buildInfo()
        buildSheet()

        toastView = text(16f, Color.WHITE).apply {
            setPadding(dp(18), dp(9), dp(18), dp(9))
            visibility = View.GONE
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }
        root.addView(toastView, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(22) })
        applyTheme()
        setContentView(root)
    }

    private fun buildList() {
        listLayer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        listTab = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(5), dp(16), dp(6))
        }
        val arrowL = text(20f, K.MUTED).apply { text = "‹" }
        val arrowR = text(20f, K.MUTED).apply { text = "›" }
        listTitle = text(16f, Color.WHITE, rtl = false).apply { textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR }
        listCount = text(13f, K.MUTED, rtl = false)
        listIcon = iconTile(16f)
        listTab.addView(listIcon, LinearLayout.LayoutParams(dp(30), dp(30)).apply { rightMargin = dp(10) })
        listTab.addView(arrowL, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        listTab.addView(listTitle, LinearLayout.LayoutParams(-2, -2))
        listTab.addView(arrowR, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        listTab.addView(listCount, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(12) })
        listLayer.addView(listTab, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(18) })

        listPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(3), dp(8), dp(3), dp(4))
        }
        list = ListView(this).apply {
            divider = null
            selector = rowSelector()
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = false
            scrollBarStyle = View.SCROLLBARS_INSIDE_INSET
            cacheColorHint = Color.TRANSPARENT
            adapter = this@MainActivity.adapter
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    sel = pos
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
            setOnItemClickListener { _, _, pos, _ -> if (uploadRow) settingsSheet() else play(shown, pos) }
        }
        listPanel.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        dots = DotsView(this)
        listPanel.addView(dots, LinearLayout.LayoutParams(-1, dp(14)))
        listLayer.addView(listPanel, LinearLayout.LayoutParams(-1, 0, 1f))

        legend = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(6), dp(14), dp(7))
        }
        fun key(color: Int?, label: String) {
            if (color != null) {
                legend.addView(View(this).apply { background = GradientDrawable().apply { setColor(color); cornerRadius = dpf(2f) } },
                    LinearLayout.LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(6) })
            }
            legend.addView(text(13f, Color.WHITE).apply { this.text = label }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(16) })
        }
        key(null, "OK  تشغيل")
        key(K.RED, "المفضلة")
        key(K.GREEN, "الدليل")
        key(K.AMBER, "ترتيب")
        key(K.BLUE, "المجموعات")
        key(null, "OK مطوّل  خيارات")
        key(null, "MENU  الإعدادات")
        listLayer.addView(legend, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.END; rightMargin = dp(18) })

        root.addView(listLayer, FrameLayout.LayoutParams(dp(680), -1, Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(14); bottomMargin = dp(12)
        })
    }

    private fun buildBar() {
        bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(12))
            visibility = View.GONE
        }
        barLine = MiniBar(this, false)
        bar.addView(barLine, LinearLayout.LayoutParams(-1, dp(3)).apply { bottomMargin = dp(10); rightMargin = dp(110) })

        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        barLogo = LogoView()
        row.addView(barLogo.box, LinearLayout.LayoutParams(dp(64), dp(42)).apply { rightMargin = dp(12) })
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        barName = text(18f, Color.WHITE)
        barFmt = text(12f, K.MUTED)
        left.addView(barName)
        left.addView(barFmt, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(5) })
        row.addView(left, LinearLayout.LayoutParams(dp(190), -2))

        val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun line(): Triple<TextView, TextView, TextView> {
            val l = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            val t = text(15f, K.YELLOW, rtl = false)
            val n = text(16f, K.YELLOW)
            val m = text(15f, Color.WHITE, rtl = false).apply { gravity = Gravity.END }
            l.addView(t, LinearLayout.LayoutParams(dp(56), -2))
            l.addView(n, LinearLayout.LayoutParams(0, -2, 1f))
            l.addView(m, LinearLayout.LayoutParams(dp(56), -2))
            mid.addView(l, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            return Triple(t, n, m)
        }
        line().let { nowTime = it.first; nowTitle = it.second; nowLeft = it.third }
        line().let { nextTime = it.first; nextTitle = it.second; nextLeft = it.third }
        row.addView(mid, LinearLayout.LayoutParams(0, -2, 1f))

        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        barClock = text(15f, Color.WHITE, rtl = false)
        barStar = text(20f, K.YELLOW, rtl = false).apply { text = "★" }
        barState = text(13f, K.RED)
        right.addView(barClock, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.END })
        right.addView(barStar, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.END; topMargin = dp(4) })
        right.addView(barState, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.END; topMargin = dp(4) })
        row.addView(right, LinearLayout.LayoutParams(dp(96), -2).apply { leftMargin = dp(14) })
        bar.addView(row)

        controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        fun button(id: String, label: String, act: () -> Unit) {
            val t = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(Color.BLACK, Color.WHITE)))
                setPadding(dp(14), dp(7), dp(14), dp(7))
                isFocusable = true
                background = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dpf(6f) })
                    addState(intArrayOf(), GradientDrawable().apply { setColor(Color.parseColor("#33FFFFFF")); cornerRadius = dpf(6f) })
                }
                setOnClickListener { bumpBar(); act() }
            }
            ctl[id] = t
            controls.addView(t, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
        button("prev", "◀  السابقة") { switchBy(-1) }
        button("play", "إيقاف مؤقت") { togglePause() }
        button("next", "التالية  ▶") { switchBy(1) }
        button("audio", "الصوت") { audioSheet() }
        button("subs", "الترجمة") { subsSheet() }
        button("aspect", "الأبعاد") { aspectSheet() }
        button("fav", "المفضلة") { current()?.let { toggleFav(it) }; updateControls(); updateBar() }
        button("epg", "الدليل") { current()?.let { epgSheet(it) } }
        button("list", "القنوات") { hideBarNow(); openListAtPlaying() }
        bar.addView(controls, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        root.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(16), 0, dp(16), dp(12)) })
    }

    private fun buildInfo() {
        infoBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(26), dp(18), dp(26), dp(18))
            visibility = View.GONE
        }
        infoTitle = text(20f, K.YELLOW).apply { maxLines = 2 }
        infoBody = text(15f, Color.WHITE).apply {
            maxLines = Int.MAX_VALUE
            ellipsize = null
            setLineSpacing(dpf(4f), 1f)
        }
        infoScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = false
            addView(infoBody)
        }
        infoBox.addView(infoTitle, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        infoBox.addView(infoScroll, LinearLayout.LayoutParams(-1, -2))
        root.addView(infoBox, FrameLayout.LayoutParams(dp(520), dp(250), Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = dp(88) })
    }

    private fun buildSheet() {
        sheetLayer = FrameLayout(this).apply { visibility = View.GONE }
        sheetCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sheetTab = text(15f, Color.WHITE).apply { setPadding(dp(14), dp(5), dp(16), dp(6)) }
        sheetCol.addView(sheetTab, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(16) })
        sheetBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(3), dp(6), dp(3), dp(6))
        }
        sheetList = ListView(this).apply {
            divider = null
            selector = rowSelector()
            cacheColorHint = Color.TRANSPARENT
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = false
            adapter = sheetAdapter
            setOnItemClickListener { _, _, pos, _ ->
                val it = sheetItems.getOrNull(pos) ?: return@setOnItemClickListener
                val a = it.action ?: return@setOnItemClickListener
                if (!sheetKeep) closeSheet()
                a()
                if (sheetKeep && sheetLayer.visibility == View.VISIBLE) sheetAdapter.notifyDataSetChanged()
            }
        }
        sheetBox.addView(sheetList, LinearLayout.LayoutParams(-1, -2))
        sheetCol.addView(sheetBox, LinearLayout.LayoutParams(-1, -2))
        sheetLayer.addView(sheetCol, FrameLayout.LayoutParams(dp(360), -2, Gravity.CENTER))
        root.addView(sheetLayer, FrameLayout.LayoutParams(-1, -1))
    }

    /** Glass or solid panels (setting); applied again when the setting changes. */
    private fun applyTheme() {
        listTab.background = glass(this, 8f, 8f, 0f, 0f)
        listPanel.background = glass(this)
        legend.background = glass(this, 0f, 0f, 8f, 8f)
        bar.background = glass(this)
        infoBox.background = glass(this)
        sheetTab.background = glass(this, 8f, 8f, 0f, 0f)
        sheetBox.background = glass(this)
        toastView.background = glass(this, 18f, 18f, 18f, 18f)
        sheetLayer.setBackgroundColor(if (Ui.solid) Color.TRANSPARENT else Color.parseColor("#66000000"))
    }

    // ---------------------------------------------------------------- channel list

    private fun showGroup(g: Int, select: Int) {
        shown = g.coerceIn(0, (views.size - 1).coerceAtLeast(0))
        if (uploadRow) {
            listTitle.text = "لا توجد قنوات"
            setGroupIcon(listIcon, "")
            listCount.text = ""
        } else {
            listTitle.text = views[shown].name
            setGroupIcon(listIcon, views[shown].name)
            listCount.text = "${views[shown].channels.size}"
        }
        dots.set(groupCount, shown)
        sel = select.coerceIn(0, (adapter.count - 1).coerceAtLeast(0))
        adapter.notifyDataSetChanged()
        list.post { list.setSelectionFromTop(sel, if (sel > 0) dp(96) else 0) }
    }

    private fun stepGroup(d: Int) {
        val g = (shown + d + groupCount) % groupCount
        showGroup(g, if (g == playView) playIdx else 0)
    }

    private fun showList() {
        hideBarNow()
        listLayer.visibility = View.VISIBLE
        list.requestFocus()
        list.post { list.setSelectionFromTop(sel, if (sel > 0) dp(96) else 0) }
    }

    private fun hideList() { listLayer.visibility = View.GONE }

    private fun openListAtPlaying() {
        showGroup(if (playView >= 0) playView else firstRealView(), playIdx.coerceAtLeast(0))
        showList()
    }

    private fun openUpload() = startActivityForResult(Intent(this, UploadActivity::class.java), 1)

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (res == RESULT_OK) {
            playView = -1
            playIdx = -1
            playUrl = null
            player?.stop()
            surface.visibility = View.GONE
            root.background = backdrop()
            rebuildViews()
            loadEpg(true)
            showGroup(firstRealView(), 0)
            showList()
        } else if (Store.groups.isEmpty()) finish()
    }

    // ---------------------------------------------------------------- playing

    /** Opens the channel the viewer stopped on while holding Right/Left (see [play] with defer). */
    private val startPending = Runnable { startPlayback() }

    /**
     * defer: the viewer is holding Right/Left to run through channels. Only the bar follows; the
     * stream of the channel they stop on opens 0.4 s later, instead of one server connection per
     * channel passed (many IPTV accounts allow one connection at a time).
     */
    private fun play(v: Int, i: Int, defer: Boolean = false) {
        val ch = views.getOrNull(v)?.channels?.getOrNull(i) ?: return
        ui.removeCallbacks(startPending)
        playView = v
        playIdx = i
        playUrl = ch.url
        zapAt = android.os.SystemClock.elapsedRealtime()
        Store.lastUrl = ch.url
        retries = 0
        format = ""
        pausedAt = 0
        subs.visibility = View.GONE
        showGroup(v, i)
        if (defer) {
            player?.stop()
            ui.postDelayed(startPending, 400)
        } else startPlayback()
        hideList()
        showBar(false)
    }

    private fun startPlayback() {
        val p = player ?: return
        val ch = current() ?: return
        surface.visibility = View.VISIBLE
        root.setBackgroundColor(Color.BLACK)
        p.setMediaItem(MediaItem.fromUri(ch.url))
        p.prepare()
        p.playWhenReady = true
    }

    private fun switchBy(d: Int, held: Boolean = false) {
        val n = views.getOrNull(playView)?.channels?.size ?: return
        val keepControls = controls.visibility == View.VISIBLE
        play(playView, (playIdx + d + n) % n, defer = held)
        if (keepControls) showControls()
    }

    private fun togglePause() {
        val p = player ?: return
        if (p.playWhenReady) {
            p.pause()
            pausedAt = System.currentTimeMillis()
        } else {
            // Live streams: after a long pause go back to the live edge.
            if (pausedAt > 0 && System.currentTimeMillis() - pausedAt > 30_000 && p.isCurrentMediaItemLive) p.seekToDefaultPosition()
            pausedAt = 0
            p.play()
        }
        updateControls()
        updateBar()
    }

    private fun toggleFav(ch: Channel) {
        val on = Ui.toggleFav(ch.url)
        rebuildViews()
        showGroup(shown, sel)
        toast(if (on) "أُضيفت للمفضلة: ${ch.name}" else "أُزيلت من المفضلة: ${ch.name}")
    }

    private fun external(ch: Channel) {
        try {
            val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(ch.url), "video/*")
            startActivity(Intent.createChooser(i, "مشغّل خارجي"))
            player?.pause()
        } catch (e: Exception) {
            toast("لا يوجد مشغّل خارجي على الجهاز")
        }
    }

    /** Resolution, HDR kind and audio kind the channel really carries. */
    private fun formatText(tracks: Tracks): String {
        var v: Format? = null
        var a: Format? = null
        for (g in tracks.groups) for (i in 0 until g.length) {
            if (!g.isTrackSelected(i)) continue
            if (g.type == C.TRACK_TYPE_VIDEO && v == null) v = g.getTrackFormat(i)
            if (g.type == C.TRACK_TYPE_AUDIO && a == null) a = g.getTrackFormat(i)
        }
        val out = ArrayList<String>()
        if (v != null && v.height > 0) out.add("${v.height}p")
        if (v != null) when {
            v.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION -> out.add("Dolby Vision")
            v.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> out.add("HDR10")
            v.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> out.add("HLG")
        }
        if (a != null) audioKind(a.sampleMimeType)?.let { out.add(it) }
        return out.joinToString("  •  ")
    }

    private fun audioKind(mime: String?) = when (mime) {
        MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Atmos"
        MimeTypes.AUDIO_E_AC3 -> "Dolby Digital+"
        MimeTypes.AUDIO_AC3 -> "Dolby Digital"
        MimeTypes.AUDIO_TRUEHD -> "Dolby TrueHD"
        MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS -> "DTS"
        MimeTypes.AUDIO_AAC -> "AAC"
        MimeTypes.AUDIO_MPEG, MimeTypes.AUDIO_MPEG_L2 -> "MPEG"
        else -> null
    }

    private fun createPlayer() {
        val factory = DefaultRenderersFactory(this)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
            .setEnableDecoderFallback(true)
        // One shared OkHttp client (kept connections, one thread pool) for the player, the guide and the logos.
        val data = OkHttpDataSource.Factory(Net.http).setUserAgent(UploadServer.UA)
        val buf = when (Ui.buffer) {
            0 -> intArrayOf(3000, 15000, 1000, 2000)
            2 -> intArrayOf(15000, 60000, 2500, 5000)
            // A live channel starts moving after one second of data (as in Moky), not 1.5 s.
            else -> intArrayOf(8000, 30000, 1000, 3000)
        }
        // IPTV .ts streams: start on any key frame and find frames without access-unit markers (as in Moky),
        // so a channel does not wait for the next IDR frame before its first picture.
        val extractors = DefaultExtractorsFactory().setTsExtractorFlags(
            DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS,
        )
        val p = ExoPlayer.Builder(this, factory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(data, extractors))
            .setLoadControl(
                DefaultLoadControl.Builder().setBufferDurationsMs(buf[0], buf[1], buf[2], buf[3])
                    // This TV has under 2 GB: cap the buffer so a large buffer on a 4K channel cannot fill the heap.
                    .setTargetBufferBytes(minOf(Runtime.getRuntime().maxMemory() / 4, 64L * 1024 * 1024).toInt())
                    .build(),
            )
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .build()
        applyDolby(p)
        p.setVideoSurfaceView(surface)
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                spinner.visibility = if (state == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
                if (state == Player.STATE_READY) {
                    retries = 0
                    if (zapAt > 0) android.util.Log.i("SL", "playing ${android.os.SystemClock.elapsedRealtime() - zapAt} ms")
                }
                // A live .ts channel whose server closes the connection "ends" instead of failing:
                // it froze for good. Open it again (counts as a retry).
                if (state == Player.STATE_ENDED && current() != null && p.playWhenReady) retry(p, "ended")
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (bar.visibility == View.VISIBLE) { updateBar(); updateControls() }
            }

            override fun onTracksChanged(tracks: Tracks) {
                format = formatText(tracks)
                android.util.Log.i("SL", "format: $format")
                if (bar.visibility == View.VISIBLE) { updateBar(); updateControls() }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) = applyAspect()

            override fun onRenderedFirstFrame() {
                android.util.Log.i("SL", "first frame ${android.os.SystemClock.elapsedRealtime() - zapAt} ms")
            }

            override fun onCues(cueGroup: CueGroup) {
                val t = cueGroup.cues.mapNotNull { it.text?.toString() }.joinToString("\n")
                subs.text = t
                subs.visibility = if (t.isBlank()) View.GONE else View.VISIBLE
            }

            override fun onPlayerError(e: PlaybackException) = retry(p, e.errorCodeName)
        })
        player = p
    }

    /**
     * Opens the same channel again after an error or a dropped stream, up to 3 times (1 s, 2 s, 3 s).
     * A retry left over from a channel the viewer has already left does nothing; a live channel
     * restarts at the live edge.
     */
    private fun retry(p: ExoPlayer, why: String) {
        if (retries < 3) {
            retries++
            android.util.Log.w("SL", "retry $retries: $why")
            val url = playUrl
            ui.postDelayed({
                if (player === p && current() != null && playUrl == url) {
                    p.seekToDefaultPosition()
                    p.prepare()
                    p.playWhenReady = true
                }
            }, 1000L * retries)
        } else {
            spinner.visibility = View.GONE
            showBar(false)
            barState.text = "تعذّر التشغيل"
        }
    }

    private fun applyDolby(p: ExoPlayer) {
        val mimes = if (Ui.preferDolby) arrayOf(MimeTypes.AUDIO_E_AC3_JOC, MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_AC3) else arrayOf()
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setPreferredAudioMimeTypes(*mimes).build()
    }

    private fun recreatePlayer() {
        player?.release()
        player = null
        createPlayer()
        if (current() != null) startPlayback()
    }

    /** Sizes the video surface for the chosen aspect mode (zoom lets it overflow and be clipped). */
    private fun applyAspect() {
        val W = root.width
        val H = root.height
        if (W == 0 || H == 0) return
        val vs = player?.videoSize
        var ar = if (vs != null && vs.width > 0 && vs.height > 0) vs.width * vs.pixelWidthHeightRatio / vs.height else 16f / 9f
        val lp = surface.layoutParams as FrameLayout.LayoutParams
        var w = W
        var h = H
        when (Ui.aspect) {
            2 -> {}
            else -> {
                if (Ui.aspect == 3) ar = 16f / 9f
                if (Ui.aspect == 4) ar = 4f / 3f
                val byWidth = (W / ar).toInt()
                if (Ui.aspect == 1) {
                    if (byWidth >= H) { w = W; h = byWidth } else { h = H; w = (H * ar).toInt() }
                } else {
                    if (byWidth <= H) { w = W; h = byWidth } else { h = H; w = (H * ar).toInt() }
                }
            }
        }
        if (lp.width != w || lp.height != h) {
            lp.width = w
            lp.height = h
            lp.gravity = Gravity.CENTER
            surface.layoutParams = lp
        }
    }

    override fun onStart() {
        super.onStart()
        createPlayer()
        if (current() != null) startPlayback()
        ui.postDelayed(tick, 30_000)
    }

    override fun onStop() {
        ui.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        super.onStop()
    }

    // ---------------------------------------------------------------- bar and controls

    private fun showBar(withControls: Boolean) {
        if (current() == null) return
        updateBar()
        bar.visibility = View.VISIBLE
        controls.visibility = if (withControls) View.VISIBLE else View.GONE
        bumpBar()
    }

    private fun showControls() {
        showBar(true)
        updateControls()
        (ctl["play"])?.requestFocus()
    }

    /** Restarts the auto-hide timer: the bar alone fades after the setting, with controls after 8 s. */
    private fun bumpBar() {
        ui.removeCallbacks(hideBar)
        if (infoBox.visibility == View.VISIBLE) return
        val ms = if (controls.visibility == View.VISIBLE) 8000L else Ui.infoSec * 1000L
        ui.postDelayed(hideBar, ms)
    }

    private fun hideBarNow() {
        ui.removeCallbacks(hideBar)
        val hadFocus = controls.visibility == View.VISIBLE
        bar.visibility = View.GONE
        controls.visibility = View.GONE
        if (hadFocus) root.requestFocus()
    }

    private fun updateBar() {
        val ch = current() ?: return
        val t = System.currentTimeMillis()
        barName.text = "${playIdx + 1}   ${ch.name}"
        barLogo.bind(ch.name, Epg.logo(ch.url))
        barFmt.text = listOf(ch.group, format).filter { it.isNotEmpty() }.joinToString("   ")
        val now = Epg.now(ch.url, t)
        val next = Epg.next(ch.url, t)
        if (now != null) {
            nowTime.text = hm.format(Date(now.start))
            nowTitle.text = now.title
            nowLeft.text = "+${now.minutesLeft(t)}"
            barLine.visibility = View.VISIBLE
            barLine.progress = now.progress(t)
        } else {
            nowTime.text = ""
            nowTitle.text = if (Ui.epgOn) "لا يوجد دليل برامج لهذه القناة" else ""
            nowLeft.text = ""
            barLine.visibility = View.INVISIBLE
        }
        if (next != null) {
            nextTime.text = hm.format(Date(next.start))
            nextTitle.text = next.title
            nextLeft.text = "+${next.minutes()}"
        } else {
            nextTime.text = ""; nextTitle.text = ""; nextLeft.text = ""
        }
        barClock.text = hm.format(Date(t))
        barStar.visibility = if (ch.url in Ui.favs()) View.VISIBLE else View.INVISIBLE
        val playing = player?.playWhenReady != false
        barState.text = if (playing) "مباشر" else "متوقف مؤقتًا"
        barState.setTextColor(if (playing) K.RED else K.MUTED)
    }

    /** Shows only the buttons that do something for this channel. */
    private fun updateControls() {
        val p = player
        val tracks = p?.currentTracks
        var audio = 0
        var text = 0
        tracks?.groups?.forEach { g ->
            if (g.type == C.TRACK_TYPE_AUDIO) audio += (0 until g.length).count { g.isTrackSupported(it) }
            if (g.type == C.TRACK_TYPE_TEXT) text += (0 until g.length).count { g.isTrackSupported(it) }
        }
        ctl["audio"]?.visibility = if (audio > 1) View.VISIBLE else View.GONE
        ctl["subs"]?.visibility = if (text > 0) View.VISIBLE else View.GONE
        ctl["epg"]?.visibility = if (Epg.has(playUrl)) View.VISIBLE else View.GONE
        val many = (views.getOrNull(playView)?.channels?.size ?: 0) > 1
        ctl["prev"]?.visibility = if (many) View.VISIBLE else View.GONE
        ctl["next"]?.visibility = if (many) View.VISIBLE else View.GONE
        ctl["play"]?.text = if (p?.playWhenReady != false) "إيقاف مؤقت" else "تشغيل"
        ctl["fav"]?.text = if (playUrl in Ui.favs()) "★ إزالة من المفضلة" else "☆ المفضلة"
        val f = currentFocus
        if (controls.visibility == View.VISIBLE && (f == null || f.visibility != View.VISIBLE || f.parent != controls)) ctl["play"]?.requestFocus()
    }

    // ---------------------------------------------------------------- info panel

    private fun openInfo(ch: Channel) {
        val t = System.currentTimeMillis()
        val now = Epg.now(ch.url, t)
        val next = Epg.next(ch.url, t)
        infoTitle.text = now?.title ?: ch.name
        infoBody.text = buildString {
            if (now != null) {
                append("${hm.format(Date(now.start))} - ${hm.format(Date(now.end))}   •   ${ch.name}\n\n")
                append(now.desc.ifBlank { "لا يوجد وصف لهذا البرنامج." })
                if (next != null) append("\n\nالتالي:  ${hm.format(Date(next.start))}   ${next.title}")
            } else {
                append(ch.group)
                if (ch.url == playUrl && format.isNotEmpty()) append("\n").append(format)
                append("\n\nلا يوجد دليل برامج لهذه القناة.")
            }
        }
        infoScroll.scrollTo(0, 0)
        infoBox.visibility = View.VISIBLE
        if (ch.url == playUrl && listLayer.visibility != View.VISIBLE) {
            updateBar()
            bar.visibility = View.VISIBLE
            ui.removeCallbacks(hideBar)
        }
        infoScroll.requestFocus()
    }

    private fun closeInfo() {
        infoBox.visibility = View.GONE
        when {
            listLayer.visibility == View.VISIBLE -> list.requestFocus()
            controls.visibility == View.VISIBLE -> ctl["play"]?.requestFocus()
            else -> bumpBar()
        }
    }

    // ---------------------------------------------------------------- sheets

    private fun openSheet(title: String, items: List<Item>, keep: Boolean = false, select: Int = 0, widthDp: Int = 360) {
        if (sheetLayer.visibility != View.VISIBLE) sheetReturn = currentFocus
        sheetTab.text = title
        sheetItems = items
        sheetKeep = keep
        (sheetCol.layoutParams as FrameLayout.LayoutParams).width = dp(widthDp)
        val rows = items.size.coerceAtMost(9)
        (sheetList.layoutParams as LinearLayout.LayoutParams).height = dp(40) * rows
        sheetAdapter.notifyDataSetChanged()
        sheetLayer.visibility = View.VISIBLE
        sheetLayer.requestLayout()
        ui.removeCallbacks(hideBar)
        sheetList.requestFocus()
        val s = select.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        sheetList.post { sheetList.setSelectionFromTop(s, if (s > 0) dp(80) else 0) }
    }

    private fun closeSheet() {
        sheetLayer.visibility = View.GONE
        val back = sheetReturn
        sheetReturn = null
        when {
            back != null && back.isShown -> back.requestFocus()
            listLayer.visibility == View.VISIBLE -> list.requestFocus()
            controls.visibility == View.VISIBLE -> ctl["play"]?.requestFocus()
            else -> root.requestFocus()
        }
        if (bar.visibility == View.VISIBLE) bumpBar()
    }

    private fun optionsSheet(ch: Channel?) {
        val items = ArrayList<Item>()
        if (ch != null) {
            items.add(Item("معلومات") { openInfo(ch) })
            val fav = ch.url in Ui.favs()
            items.add(Item(if (fav) "إزالة من المفضلة" else "إضافة للمفضلة", mark = fav) { toggleFav(ch) })
            if (Epg.has(ch.url)) items.add(Item("دليل البرامج") { epgSheet(ch) })
        }
        items.add(Item(if (Ui.sortAz) "ترتيب حسب القائمة" else "ترتيب أبجدي A-Z") { toggleSort() })
        val allIdx = views.indexOfFirst { it.name == allName }
        if (allIdx >= 0) items.add(Item("كل القنوات") { showGroup(allIdx, 0); showList() })
        items.add(Item("المجموعات") { groupsSheet() })
        if (ch != null) items.add(Item("مشغّل خارجي") { external(ch) })
        items.add(Item("الإعدادات") { settingsSheet() })
        openSheet(ch?.name ?: "خيارات", items)
    }

    private fun toggleSort() {
        Ui.sortAz = !Ui.sortAz
        rebuildViews()
        showGroup(shown, sel)
        toast(if (Ui.sortAz) "ترتيب أبجدي" else "ترتيب حسب القائمة")
    }

    private fun groupsSheet() {
        val items = views.mapIndexed { i, g ->
            Item(g.name, left = groupIcon(g.name).first, value = { "${g.channels.size}" }, mark = i == shown) { showGroup(i, if (i == playView) playIdx else 0); showList() }
        }
        openSheet("≡  المجموعات", items, select = shown, widthDp = 420)
    }

    private fun epgSheet(ch: Channel) {
        val t = System.currentTimeMillis()
        val progs = Epg.list(ch.url).filter { it.end > t - 2 * 3600_000L }
        if (progs.isEmpty()) { toast("لا يوجد دليل برامج لهذه القناة"); return }
        val cur = progs.indexOfFirst { t >= it.start && t < it.end }.coerceAtLeast(0)
        val items = progs.map { p ->
            val on = t >= p.start && t < p.end
            Item(p.title, left = "${hm.format(Date(p.start))} - ${hm.format(Date(p.end))}", mark = on, yellow = true) {
                if (on) {
                    closeSheet()
                    val v = views.indexOfFirst { it.name == views.getOrNull(shown)?.name && it.channels.any { c -> c.url == ch.url } }
                        .takeIf { it >= 0 } ?: views.indexOfFirst { g -> g.channels.any { it.url == ch.url } }
                    if (v >= 0) play(v, views[v].channels.indexOfFirst { it.url == ch.url })
                } else if (p.start > t) toast("يبدأ ${hm.format(Date(p.start))}")
            }
        }
        openSheet("★  ${ch.name}", items, keep = true, select = cur, widthDp = 600)
    }

    private fun audioSheet() {
        val p = player ?: return
        val items = ArrayList<Item>()
        var n = 0
        for (g in p.currentTracks.groups) {
            if (g.type != C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                n++
                val f = g.getTrackFormat(i)
                val label = listOfNotNull(
                    f.label, f.language?.takeIf { it != "und" }?.let { Locale(it).displayLanguage },
                    audioKind(f.sampleMimeType), f.channelCount.takeIf { it > 0 }?.let { "$it ch" },
                ).joinToString("  •  ").ifEmpty { "مسار $n" }
                items.add(Item(label, mark = g.isTrackSelected(i)) {
                    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
                })
            }
        }
        openSheet("الصوت", items, widthDp = 460)
    }

    private fun subsSheet() {
        val p = player ?: return
        val off = p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        val items = ArrayList<Item>()
        var anyOn = false
        var n = 0
        for (g in p.currentTracks.groups) {
            if (g.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                n++
                val f = g.getTrackFormat(i)
                val on = !off && g.isTrackSelected(i)
                anyOn = anyOn || on
                val label = listOfNotNull(f.label, f.language?.takeIf { it != "und" }?.let { Locale(it).displayLanguage }).joinToString("  •  ").ifEmpty { "ترجمة $n" }
                items.add(Item(label, mark = on) {
                    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
                })
            }
        }
        items.add(0, Item("إيقاف الترجمة", mark = !anyOn) {
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            subs.visibility = View.GONE
        })
        openSheet("الترجمة", items, widthDp = 420)
    }

    private fun aspectSheet() {
        val items = Ui.ASPECTS.mapIndexed { i, s -> Item(s, mark = i == Ui.aspect) { Ui.aspect = i; applyAspect(); toast(s) } }
        openSheet("نسبة العرض", items, select = Ui.aspect, widthDp = 400)
    }

    private fun onOff(b: Boolean) = if (b) "تشغيل" else "إيقاف"

    private fun settingsSheet() {
        val items = listOf(
            Item("تشغيل آخر قناة عند الفتح", value = { onOff(Ui.resumeLast) }) { Ui.resumeLast = !Ui.resumeLast },
            Item("دليل البرامج (EPG)", value = {
                if (!Ui.epgOn) "إيقاف" else if (Epg.loading) "جارٍ التحميل…" else Epg.status.ifEmpty { "تشغيل" }
            }) {
                Ui.epgOn = !Ui.epgOn
                if (Ui.epgOn) loadEpg(false) else { Epg.clearGuide(); adapter.notifyDataSetChanged() }
            },
            Item("مصدر الدليل", value = { Ui.EPG_SOURCES[Ui.epgSource] }) {
                if (Epg.loading) { toast("انتظر حتى ينتهي تحميل الدليل"); return@Item }
                Ui.epgSource = (Ui.epgSource + 1) % Ui.EPG_SOURCES.size
                if (Ui.epgOn) loadEpg(false)
            },
            Item("تحديث دليل البرامج الآن", value = { if (Epg.loading) "جارٍ التحميل…" else null }) {
                if (Ui.epgOn) loadEpg(true) else toast("فعّل دليل البرامج أولًا")
            },
            Item("ترتيب القنوات", value = { if (Ui.sortAz) "أبجدي A-Z" else "حسب القائمة" }) { toggleSort() },
            Item("مجموعة كل القنوات", value = { if (Ui.showAll) "ظاهرة" else "مخفية" }) {
                Ui.showAll = !Ui.showAll
                rebuildViews()
                showGroup(shown, sel)
            },
            Item("مدة ظهور شريط القناة", value = { "${Ui.infoSec} ث" }) {
                val opts = listOf(3, 5, 8, 10)
                Ui.infoSec = opts[(opts.indexOf(Ui.infoSec) + 1) % opts.size]
            },
            Item("نسبة العرض", value = { Ui.ASPECTS[Ui.aspect] }) {
                Ui.aspect = (Ui.aspect + 1) % Ui.ASPECTS.size
                applyAspect()
            },
            Item("التخزين المؤقت", value = { Ui.BUFFERS[Ui.buffer] }) {
                Ui.buffer = (Ui.buffer + 1) % Ui.BUFFERS.size
                recreatePlayer()
            },
            Item("تفضيل صوت Dolby / Atmos", value = { onOff(Ui.preferDolby) }) {
                Ui.preferDolby = !Ui.preferDolby
                player?.let { applyDolby(it) }
            },
            Item("شكل القوائم", value = { if (Ui.solid) "معتم (أخف)" else "زجاجي شفاف" }) {
                Ui.solid = !Ui.solid
                applyTheme()
            },
            Item("رفع قائمة قنوات") { closeSheet(); openUpload() },
            Item("الإصدار", value = { "LiveWave  ${BuildConfigVersion.NAME}" }),
        )
        openSheet("⚙  الإعدادات", items, keep = true, widthDp = 560)
    }

    private fun loadEpg(force: Boolean) {
        Epg.load(this, force, Ui.epgOn, Ui.epgSource) {
            adapter.notifyDataSetChanged()
            if (sheetLayer.visibility == View.VISIBLE) sheetAdapter.notifyDataSetChanged()
            if (bar.visibility == View.VISIBLE) { updateBar(); updateControls() }
        }
        if (sheetLayer.visibility == View.VISIBLE) sheetAdapter.notifyDataSetChanged()
    }

    private fun toast(s: String) {
        toastView.text = s
        toastView.visibility = View.VISIBLE
        ui.removeCallbacks(hideToast)
        ui.postDelayed(hideToast, 2500)
    }

    // ---------------------------------------------------------------- keys

    private fun isOk(k: Int) = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val k = e.keyCode
        if (e.action == KeyEvent.ACTION_UP) {
            if (isOk(k) && longOk) { longOk = false; okWatching = false; return true }
            if (isOk(k) && okWatching) { okWatching = false; openListAtPlaying(); return true }
            return super.dispatchKeyEvent(e)
        }
        if (e.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(e)
        if (bar.visibility == View.VISIBLE && sheetLayer.visibility != View.VISIBLE) bumpBar()

        // A long OK opens the options (on the list) or the player controls (while watching).
        if (isOk(k) && e.repeatCount > 0) {
            if (e.repeatCount == 1 && sheetLayer.visibility != View.VISIBLE && infoBox.visibility != View.VISIBLE) {
                longOk = true
                if (okWatching) { okWatching = false; showControls() }
                else if (listLayer.visibility == View.VISIBLE) { if (!uploadRow) optionsSheet(selected()) }
                else if (current() != null) showControls()
            }
            return true
        }

        // Media keys work whatever is open.
        when (k) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                val p = player
                if (p != null && current() != null) {
                    val want = when (k) { KeyEvent.KEYCODE_MEDIA_PLAY -> true; KeyEvent.KEYCODE_MEDIA_PAUSE -> false; else -> !p.playWhenReady }
                    if (want != p.playWhenReady) togglePause()
                    if (listLayer.visibility != View.VISIBLE && controls.visibility != View.VISIBLE) showBar(false)
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_STOP -> { if (player?.playWhenReady == true) togglePause(); return true }
            KeyEvent.KEYCODE_MEDIA_NEXT -> { if (current() != null) switchBy(1, e.repeatCount > 0); return true }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { if (current() != null) switchBy(-1, e.repeatCount > 0); return true }
        }

        // 1. Sheet on top.
        if (sheetLayer.visibility == View.VISIBLE) {
            when (k) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MENU -> { closeSheet(); return true }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> return true
            }
            return super.dispatchKeyEvent(e)
        }
        // 2. Info panel.
        if (infoBox.visibility == View.VISIBLE) {
            when (k) {
                KeyEvent.KEYCODE_DPAD_UP -> infoScroll.smoothScrollBy(0, -dp(60))
                KeyEvent.KEYCODE_DPAD_DOWN -> infoScroll.smoothScrollBy(0, dp(60))
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {}
                else -> closeInfo()
            }
            return true
        }
        // 3. Channel list.
        if (listLayer.visibility == View.VISIBLE) {
            when (k) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { stepGroup(-1); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { stepGroup(1); return true }
                KeyEvent.KEYCODE_MENU -> { settingsSheet(); return true }
                KeyEvent.KEYCODE_INFO -> { selected()?.let { openInfo(it) }; return true }
                KeyEvent.KEYCODE_PROG_RED -> { selected()?.let { toggleFav(it) }; return true }
                KeyEvent.KEYCODE_PROG_GREEN -> { selected()?.let { epgSheet(it) }; return true }
                KeyEvent.KEYCODE_PROG_YELLOW -> { toggleSort(); return true }
                KeyEvent.KEYCODE_PROG_BLUE -> { groupsSheet(); return true }
                KeyEvent.KEYCODE_BACK -> {
                    if (current() != null) { hideList(); root.requestFocus() } else finish()
                    return true
                }
            }
            return super.dispatchKeyEvent(e)
        }
        // 4. Player controls (focus is on the buttons: Left/Right move between them).
        if (controls.visibility == View.VISIBLE) {
            when (k) {
                KeyEvent.KEYCODE_BACK -> { hideBarNow(); return true }
                KeyEvent.KEYCODE_CHANNEL_DOWN -> { switchBy(-1, e.repeatCount > 0); return true }
                KeyEvent.KEYCODE_CHANNEL_UP -> { switchBy(1, e.repeatCount > 0); return true }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> return true
                KeyEvent.KEYCODE_MENU -> { hideBarNow(); settingsSheet(); return true }
                KeyEvent.KEYCODE_INFO -> { current()?.let { openInfo(it) }; return true }
            }
            return super.dispatchKeyEvent(e)
        }
        // 5. Watching.
        if (current() == null) return super.dispatchKeyEvent(e)
        when (k) {
            // Right / Left flip channels; Up / Down open the channel list.
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_CHANNEL_DOWN -> { switchBy(-1, e.repeatCount > 0); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_CHANNEL_UP -> { switchBy(1, e.repeatCount > 0); return true }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { openListAtPlaying(); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (e.repeatCount == 0) okWatching = true
                return true
            }
            KeyEvent.KEYCODE_MENU -> { settingsSheet(); return true }
            KeyEvent.KEYCODE_INFO -> { current()?.let { openInfo(it) }; return true }
            KeyEvent.KEYCODE_PROG_RED -> { current()?.let { toggleFav(it) }; showBar(false); return true }
            KeyEvent.KEYCODE_PROG_GREEN -> { current()?.let { epgSheet(it) }; return true }
            KeyEvent.KEYCODE_PROG_BLUE -> { groupsSheet(); return true }
            KeyEvent.KEYCODE_BACK -> {
                if (bar.visibility == View.VISIBLE) { hideBarNow(); return true }
            }
        }
        return super.dispatchKeyEvent(e)
    }

    // ---------------------------------------------------------------- adapters

    private inner class ChannelAdapter : BaseAdapter() {
        override fun getCount() = if (uploadRow) 1 else items().size
        override fun getItem(position: Int): Any = position
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = (convertView as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), 0, dp(16), 0)
                minimumHeight = dp(44)
                val num = text(15f, K.MUTED, rtl = false).apply { gravity = Gravity.END }
                val star = text(14f, K.YELLOW, rtl = false).apply { gravity = Gravity.CENTER }
                val name = text(16f, Color.WHITE, bold = true)
                val prog = text(15f, K.YELLOW)
                val left = text(14f, Color.WHITE, rtl = false).apply { gravity = Gravity.END }
                val mini = MiniBar(this@MainActivity, true)
                addView(num, LinearLayout.LayoutParams(dp(30), -2))
                addView(star, LinearLayout.LayoutParams(dp(22), -2))
                val logo = LogoView()
                logo.box.tag = logo
                addView(logo.box, LinearLayout.LayoutParams(dp(48), dp(32)).apply { rightMargin = dp(12) })
                addView(name, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(12) })
                addView(prog, LinearLayout.LayoutParams(0, -2, 1f))
                addView(left, LinearLayout.LayoutParams(dp(44), -2).apply { rightMargin = dp(10) })
                addView(mini, LinearLayout.LayoutParams(dp(34), dp(10)))
                tag = arrayOf<View>(num, star, name, prog, left, mini, logo.box)
            }
            @Suppress("UNCHECKED_CAST")
            val v = row.tag as Array<View>
            val num = v[0] as TextView
            val star = v[1] as TextView
            val name = v[2] as TextView
            val prog = v[3] as TextView
            val left = v[4] as TextView
            val mini = v[5] as MiniBar
            if (uploadRow) {
                num.text = "+"
                star.text = ""
                name.text = "لا توجد قنوات: ارفع قائمة من الإعدادات (MENU)"
                prog.text = ""
                left.text = ""
                mini.visibility = View.INVISIBLE
                v[6].visibility = View.GONE
                name.maxWidth = dp(560)
                name.setTextColor(Color.WHITE)
                return row
            }
            val ch = items()[position]
            num.text = "${position + 1}"
            star.text = if (ch.url in Ui.favs()) "★" else ""
            name.text = ch.name
            name.maxWidth = dp(230)
            (v[6].tag as LogoView).let { it.box.visibility = View.VISIBLE; it.bind(ch.name, Epg.logo(ch.url)) }
            name.setTextColor(if (shown == playView && position == playIdx) K.RED else Color.WHITE)
            val now = Epg.now(ch.url)
            if (now != null) {
                prog.text = now.title
                left.text = "+${now.minutesLeft()}"
                mini.visibility = View.VISIBLE
                mini.progress = now.progress()
            } else {
                prog.text = ""
                left.text = ""
                mini.visibility = View.INVISIBLE
            }
            return row
        }
    }

    private inner class SheetAdapter : BaseAdapter() {
        override fun getCount() = sheetItems.size
        override fun getItem(position: Int): Any = sheetItems[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = (convertView as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), 0, dp(16), 0)
                minimumHeight = dp(40)
                val mark = text(14f, K.YELLOW, rtl = false).apply { gravity = Gravity.CENTER }
                val left = text(14f, K.MUTED, rtl = false)
                val label = text(16f, Color.WHITE)
                val value = text(14f, K.MUTED).apply { gravity = Gravity.END }
                addView(mark, LinearLayout.LayoutParams(dp(26), -2))
                addView(left, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(14) })
                addView(label, LinearLayout.LayoutParams(0, -2, 1f))
                addView(value, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(12) })
                tag = arrayOf(mark, left, label, value)
            }
            @Suppress("UNCHECKED_CAST")
            val v = row.tag as Array<TextView>
            val it = sheetItems[position]
            v[0].text = if (it.mark) "●" else ""
            v[1].text = it.left ?: ""
            v[1].visibility = if (it.left == null) View.GONE else View.VISIBLE
            v[2].text = it.label
            v[2].setTextColor(if (it.yellow) K.YELLOW else Color.WHITE)
            val value = it.value?.invoke()
            v[3].text = value ?: ""
            v[3].visibility = if (value == null) View.GONE else View.VISIBLE
            return row
        }
    }
}

/** Version shown in Settings (kept in step with versionName in app/build.gradle.kts). */
object BuildConfigVersion {
    const val NAME = "1.2.2"
}
