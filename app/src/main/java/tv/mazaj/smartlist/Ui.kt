package tv.mazaj.smartlist

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.View

/** Viewer settings (kept apart from the uploaded list, which [Store] owns). */
object Ui {
    private lateinit var p: SharedPreferences

    fun init(c: Context) {
        if (!::p.isInitialized) p = c.applicationContext.getSharedPreferences("sl_ui", Context.MODE_PRIVATE)
    }

    private fun b(k: String, d: Boolean) = p.getBoolean(k, d)
    private fun sb(k: String, v: Boolean) = p.edit().putBoolean(k, v).apply()
    private fun i(k: String, d: Int) = p.getInt(k, d)
    private fun si(k: String, v: Int) = p.edit().putInt(k, v).apply()

    /** Start on the last channel watched. */
    var resumeLast: Boolean get() = b("resume", true); set(v) = sb("resume", v)
    var epgOn: Boolean get() = b("epg", true); set(v) = sb("epg", v)
    var sortAz: Boolean get() = b("az", false); set(v) = sb("az", v)
    var showAll: Boolean get() = b("all", true); set(v) = sb("all", v)
    /** Seconds the channel bar stays after a change. */
    var infoSec: Int get() = i("info", 5); set(v) = si("info", v)
    /** 0 fit, 1 zoom, 2 stretch, 3 16:9, 4 4:3. */
    var aspect: Int get() = i("aspect", 0); set(v) = si("aspect", v)
    /** 0 small, 1 normal, 2 large buffer. */
    var buffer: Int get() = i("buffer", 1); set(v) = si("buffer", v)
    var preferDolby: Boolean get() = b("dolby", true); set(v) = sb("dolby", v)
    /** Where the guide comes from: Epg.SRC_AUTO (list's guide, then the free external one), SRC_SERVER, SRC_EXTERNAL. */
    var epgSource: Int get() = i("epgsrc", Epg.SRC_AUTO).coerceIn(0, 2); set(v) = si("epgsrc", v)
    /** Solid panels instead of see-through ones: lighter for weak GPUs. */
    var solid: Boolean get() = b("solid", false); set(v) = sb("solid", v)

    fun favs(): Set<String> = p.getStringSet("favs", emptySet()) ?: emptySet()

    /** Returns true when the channel is now a favourite. */
    fun toggleFav(url: String): Boolean {
        val s = favs().toMutableSet()
        val on = if (url in s) { s.remove(url); false } else { s.add(url); true }
        p.edit().putStringSet("favs", s).apply()
        return on
    }

    val ASPECTS = listOf("ملء مع الحفاظ على الأبعاد", "تكبير (قص الحواف)", "مطّ لملء الشاشة", "16:9", "4:3")
    val EPG_SOURCES = listOf("تلقائي: السيرفر + مصدر خارجي", "السيرفر فقط", "مصدر خارجي فقط")
    val BUFFERS = listOf("منخفض (أسرع بدءًا)", "عادي", "عالٍ (أقل تقطيعًا)")
}

/** Colours of the look. */
object K {
    val TEXT = Color.WHITE
    val MUTED = Color.parseColor("#B7BDC9")
    val DIM = Color.parseColor("#7D8494")
    val YELLOW = Color.parseColor("#EAC98A")
    val RED = Color.parseColor("#E5304A")
    val GREEN = Color.parseColor("#3DBE5A")
    val AMBER = Color.parseColor("#F2A516")
    val BLUE = Color.parseColor("#2F7DF6")
    val ROW_HI = Color.parseColor("#3DFFFFFF")
    val BORDER = Color.parseColor("#9AA3B2")
    val BG_TOP = Color.parseColor("#1046A0")
    val BG_MID = Color.parseColor("#0A2257")
    val BG_END = Color.parseColor("#03060E")
}

/**
 * The glass panel: dark navy, see-through, soft corners and a light rim.
 * [Ui.solid] gives the same panel fully opaque (no blending over the video).
 * corners: radii for top-left, top-right, bottom-right, bottom-left.
 */
fun glass(c: Context, tl: Float = 10f, tr: Float = 10f, br: Float = 10f, bl: Float = 10f): GradientDrawable {
    val d = c.resources.displayMetrics.density
    val a = if (Ui.solid) 0xFF else 0xD9
    return GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(Color.argb(a, 0x1C, 0x26, 0x3A), Color.argb(a, 0x0C, 0x12, 0x20)),
    ).apply {
        cornerRadii = floatArrayOf(tl * d, tl * d, tr * d, tr * d, br * d, br * d, bl * d, bl * d)
        setStroke((1.6f * d).toInt(), K.BORDER)
    }
}

fun backdrop() = GradientDrawable(
    GradientDrawable.Orientation.TL_BR, intArrayOf(K.BG_TOP, K.BG_MID, K.BG_END),
)

/** A thin bar: outlined (rows, like a fuel gauge of the programme) or a track with a red fill. */
class MiniBar(c: Context, private val outlined: Boolean) : View(c) {
    var progress = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    override fun onDraw(cv: Canvas) {
        val d = resources.displayMetrics.density
        val w = width.toFloat()
        val h = height.toFloat()
        if (outlined) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.4f * d
            paint.color = Color.parseColor("#DDE2EA")
            r.set(d, d, w - d, h - d)
            cv.drawRect(r, paint)
            paint.style = Paint.Style.FILL
            r.set(2.6f * d, 2.6f * d, 2.6f * d + (w - 5.2f * d) * progress, h - 2.6f * d)
            cv.drawRect(r, paint)
        } else {
            paint.style = Paint.Style.FILL
            paint.color = Color.parseColor("#55FFFFFF")
            r.set(0f, 0f, w, h)
            cv.drawRect(r, paint)
            paint.color = K.RED
            r.set(0f, 0f, w * progress, h)
            cv.drawRect(r, paint)
        }
    }
}

/** A row of small dots, one per group; the current group's is red. */
class DotsView(c: Context) : View(c) {
    private var count = 0
    private var active = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun set(n: Int, a: Int) { count = n; active = a; invalidate() }

    override fun onDraw(cv: Canvas) {
        if (count <= 1) return
        val d = resources.displayMetrics.density
        val r = 3f * d
        val gap = 8f * d
        val total = count * 2 * r + (count - 1) * gap
        var x = (width - total) / 2 + r
        for (i in 0 until count) {
            paint.color = if (i == active) K.RED else Color.parseColor("#4D5566")
            cv.drawCircle(x, height / 2f, r, paint)
            x += 2 * r + gap
        }
    }
}

/** An emoji and a tile colour that say what a group holds, worked out from its name. */
fun groupIcon(name: String): Pair<String, Int> {
    val n = name.lowercase(java.util.Locale.ROOT)
    fun has(vararg w: String) = w.any { n.contains(it) }
    return when {
        n == "المفضلة" -> "⭐" to Color.parseColor("#B8860B")
        n == "كل القنوات" -> "📺" to Color.parseColor("#2F5BD3")
        has("sport", "رياض", "bein", "ssc", "كورة", "كرة", "football", "nile sport", "on time", "tod", "event", "ايفنت", "إيفنت", "ثمانية", "thmanyah", "thamanya", "dazn", "espn") ->
            "⚽" to Color.parseColor("#1E8E4A")
        has("news", "أخبار", "اخبار", "خبر", "جزيرة", "العربية", "arabiya", "jazeera") -> "📰" to Color.parseColor("#C0392B")
        has("kid", "child", "cartoon", "أطفال", "اطفال", "كرتون", "spacetoon", "سبيستون", "toon", "junior") -> "🧸" to Color.parseColor("#D6457A")
        has("islam", "quran", "قرآن", "قران", "اسلام", "إسلام", "دين", "مكة", "makkah", "religio") -> "🕌" to Color.parseColor("#13806F")
        has("music", "اغاني", "أغاني", "موسيق", "طرب", "rotana", "مزيكا", "mazzika") -> "🎵" to Color.parseColor("#8E44AD")
        has("radio", "راديو", "إذاعة", "اذاعة", "fm") -> "📻" to Color.parseColor("#7F5A2A")
        has("doc", "وثائق", "geo", "discovery", "طبيعة", "animal") -> "🌍" to Color.parseColor("#2E7D99")
        has("movie", "film", "cinema", "أفلام", "افلام", "سينما", "aflam") -> "🎬" to Color.parseColor("#6C3FC4")
        has("series", "مسلسل", "drama", "دراما", "shahid", "شاهد", "weyyak", "وياك") -> "🎭" to Color.parseColor("#A0522D")
        has("4k", "uhd", "8k") -> "✨" to Color.parseColor("#5B6BD6")
        has("egypt", "مصر", "مصري") -> "🇪🇬" to Color.parseColor("#3B4458")
        has("saudi", "السعود", "ksa") -> "🇸🇦" to Color.parseColor("#3B4458")
        has("emirat", "الإمارات", "الامارات", "uae", "dubai", "دبي", "abu dhabi", "أبوظبي") -> "🇦🇪" to Color.parseColor("#3B4458")
        has("kuwait", "الكويت") -> "🇰🇼" to Color.parseColor("#3B4458")
        has("qatar", "قطر") -> "🇶🇦" to Color.parseColor("#3B4458")
        has("morocco", "المغرب", "maroc") -> "🇲🇦" to Color.parseColor("#3B4458")
        has("algeria", "الجزائر") -> "🇩🇿" to Color.parseColor("#3B4458")
        has("tunis", "تونس") -> "🇹🇳" to Color.parseColor("#3B4458")
        has("iraq", "العراق") -> "🇮🇶" to Color.parseColor("#3B4458")
        has("syria", "سوريا", "سورية") -> "🇸🇾" to Color.parseColor("#3B4458")
        has("leban", "لبنان") -> "🇱🇧" to Color.parseColor("#3B4458")
        has("jordan", "الأردن", "الاردن") -> "🇯🇴" to Color.parseColor("#3B4458")
        has("turk", "تركي") -> "🇹🇷" to Color.parseColor("#3B4458")
        has("uk", "british", "england") -> "🇬🇧" to Color.parseColor("#3B4458")
        has("usa", "america") -> "🇺🇸" to Color.parseColor("#3B4458")
        has("france", "فرنس") -> "🇫🇷" to Color.parseColor("#3B4458")
        else -> "📡" to Color.parseColor("#3B4458")
    }
}

/** Two letters for a channel with no logo, and a steady colour for it. */
fun initials(name: String): String {
    val w = name.replace(Regex("""[^\p{L}\p{N} ]"""), " ").trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
    return when {
        w.isEmpty() -> "TV"
        w.size == 1 -> w[0].take(2).uppercase()
        else -> (w[0].take(1) + w[1].take(1)).uppercase()
    }
}

fun tileColor(name: String): Int {
    val c = intArrayOf(0xFF2F5BD3.toInt(), 0xFF1E8E4A.toInt(), 0xFFC0392B.toInt(), 0xFF8E44AD.toInt(), 0xFF13806F.toInt(), 0xFFB8860B.toInt(), 0xFFD6457A.toInt())
    return c[(name.hashCode() and 0x7fffffff) % c.size]
}
