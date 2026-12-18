package tv.mazaj.smartlist

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/** One HTTP client for the whole app: the player, the guide and the logos share its connections and threads. */
object Net {
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }
}

data class Prog(val title: String, val desc: String, val start: Long, val end: Long) {
    fun progress(t: Long = System.currentTimeMillis()) =
        if (end > start) ((t - start).toFloat() / (end - start)).coerceIn(0f, 1f) else 0f
    fun minutesLeft(t: Long = System.currentTimeMillis()) = ((end - t) / 60_000).coerceAtLeast(0)
    fun minutes() = ((end - start) / 60_000).coerceAtLeast(0)
}

/**
 * Programme guide read from XMLTV. It only reads the saved list file (it never changes how the
 * list is uploaded, saved or parsed): the guide address comes from the list header (url-tvg),
 * or, for an Xtream-style link (host/live/user/pass/id), from the same server's xmltv.php.
 */
/** A parsed guide: programmes and icons by guide channel id, and (external guide) which list channel got which id. */
class Guide(val progs: Map<String, List<Prog>>, val icons: Map<String, String>, val urlIds: Map<String, String> = emptyMap())

object Epg {
    /** Guide source setting: 0 the list's guide, then the external one for the rest; 1 the list's only; 2 the external only. */
    const val SRC_AUTO = 0
    const val SRC_SERVER = 1
    const val SRC_EXTERNAL = 2

    @Volatile private var byId: Map<String, List<Prog>> = emptyMap()
    @Volatile private var idByUrl: Map<String, String> = emptyMap()
    @Volatile var status: String = ""
        private set
    @Volatile var loading = false
        private set

    private const val MAX_AGE = 6 * 3600 * 1000L
    private val ATTR = Regex("([\\w-]+)=\"([^\"]*)\"")
    private val XT = Regex("^(https?://[^/]+)/(?:live/)?([^/]+)/([^/]+)/[^/]+$")

    val channels get() = byId.size

    fun list(url: String?): List<Prog> = url?.let { idByUrl[it] }?.let { byId[it] }.orEmpty()
    fun now(url: String?, t: Long = System.currentTimeMillis()) = list(url).firstOrNull { t >= it.start && t < it.end }
    fun next(url: String?, t: Long = System.currentTimeMillis()) = list(url).firstOrNull { it.start >= t }
    fun has(url: String?) = list(url).isNotEmpty()

    @Volatile private var logoByUrl: Map<String, String> = emptyMap()
    @Volatile private var iconById: Map<String, String> = emptyMap()

    @Volatile private var netByUrl: Map<String, String> = emptyMap()
    @Volatile private var sharedByUrl: Map<String, String> = emptyMap()
    @Volatile private var namesByUrl: Map<String, String> = emptyMap()

    /** The channel's logo: from the list (tvg-logo), else the guide's icon, else the open iptv-org logo database. */
    fun logo(url: String?): String? = url?.let { logoByUrl[it] ?: idByUrl[it]?.let { id -> iconById[id] } ?: netByUrl[it] ?: sharedByUrl[it] }

    private val QUALITY = Regex("""\b(fhd|uhd|hd|sd|4k|8k|hevc|h265|1080p?|720p?|576p?|backup|\+1|tv|channel)\b""")
    private val NON_WORD = Regex("""[^\p{L}\p{N}]+""")
    private val RES = Regex("""/\s*\d+\s*p\b""", RegexOption.IGNORE_CASE)
    private val PREFIX = Regex("""^\s*[A-Za-z]{2,3}\s*:\s*""")

    /** "LOCAL SS | beIN Sports 1 /1080P", "BEIN SPORTS 1 4K" and "beIN Sports 1" all become "beinsports1". */
    private fun norm(s: String): String {
        val t = s.substringAfterLast('|').replace(RES, " ").replace(PREFIX, "")
        return t.lowercase(Locale.ROOT).replace(QUALITY, " ").replace(NON_WORD, "")
    }

    /**
     * Logos for channels the list and the guide give none, from iptv-org's public database
     * (channels.json + logos.json, about 14 MB, kept a week). Read as a stream and only the
     * names the list needs are kept, so it stays light on the TV.
     */
    private fun netLogos(c: Context, missing: Map<String, String>) {
        if (missing.isEmpty()) { netByUrl = emptyMap(); return }
        val wanted = HashMap<String, MutableList<String>>()
        missing.forEach { (url, name) -> norm(name).takeIf { it.length >= 2 }?.let { wanted.getOrPut(it) { ArrayList() }.add(url) } }
        if (wanted.isEmpty()) return
        val week = 7 * 24 * 3600_000L
        val chFile = File(c.cacheDir, "iptvorg-channels.json")
        val lgFile = File(c.cacheDir, "iptvorg-logos.json")
        try {
            if (!chFile.exists() || System.currentTimeMillis() - chFile.lastModified() > week) download("https://iptv-org.github.io/api/channels.json", chFile)
            if (!lgFile.exists() || System.currentTimeMillis() - lgFile.lastModified() > week) download("https://iptv-org.github.io/api/logos.json", lgFile)
        } catch (e: Exception) {
            if (!chFile.exists() || !lgFile.exists()) return
        }
        // The two files are ~14 MB of JSON: reuse the last match while they and the list's channels are the same.
        val cacheFile = File(c.cacheDir, "netlogos.bin")
        val key = "${chFile.lastModified()}|${lgFile.lastModified()}|${missing.hashCode()}"
        readMap(cacheFile, key)?.let { netByUrl = it; return }
        val idByNorm = HashMap<String, String>()
        android.util.JsonReader(chFile.reader()).use { r ->
            r.beginArray()
            while (r.hasNext()) {
                var id: String? = null
                val names = ArrayList<String>(2)
                r.beginObject()
                while (r.hasNext()) {
                    when (r.nextName()) {
                        "id" -> id = r.nextString()
                        "name" -> names.add(r.nextString())
                        "alt_names" -> if (r.peek() == android.util.JsonToken.BEGIN_ARRAY) {
                            r.beginArray(); while (r.hasNext()) names.add(r.nextString()); r.endArray()
                        } else r.skipValue()
                        else -> r.skipValue()
                    }
                }
                r.endObject()
                if (id != null) for (n in names) { val k = norm(n); if (k in wanted && k !in idByNorm) idByNorm[k] = id }
            }
            r.endArray()
        }
        val ids = idByNorm.values.toHashSet()
        val logoById = HashMap<String, String>()
        android.util.JsonReader(lgFile.reader()).use { r ->
            r.beginArray()
            while (r.hasNext()) {
                var ch: String? = null
                var url: String? = null
                var feed = false
                r.beginObject()
                while (r.hasNext()) {
                    when (r.nextName()) {
                        "channel" -> ch = r.nextString()
                        "url" -> url = r.nextString()
                        "feed" -> if (r.peek() == android.util.JsonToken.NULL) r.nextNull() else { feed = true; r.skipValue() }
                        else -> r.skipValue()
                    }
                }
                r.endObject()
                if (ch != null && url != null && ch in ids && (ch !in logoById || !feed)) logoById[ch] = url
            }
            r.endArray()
        }
        val out = HashMap<String, String>()
        idByNorm.forEach { (k, id) -> logoById[id]?.let { u -> wanted[k]?.forEach { out[it] = u } } }
        netByUrl = out
        writeMap(cacheFile, key, out)
    }

    fun clear() {
        byId = emptyMap()
        idByUrl = emptyMap()
        logoByUrl = emptyMap()
        iconById = emptyMap()
        status = ""
    }

    /** Drops the programmes only (guide switched off); logos stay. */
    fun clearGuide() {
        byId = emptyMap()
        status = ""
    }

    fun load(c: Context, force: Boolean, guide: Boolean, source: Int, done: () -> Unit) {
        if (loading) return
        loading = true
        val app = c.applicationContext
        Thread {
            // Low priority: the guide and the logos must not take the CPU from the channel that is starting.
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            try {
                work(app, force, guide, source)
            } catch (e: Throwable) {
                status = "تعذّر تحميل الدليل"
            }
            try {
                val t0 = System.currentTimeMillis()
                val n = namesByUrl
                netLogos(app, n.filterKeys { u -> logoByUrl[u] == null && idByUrl[u]?.let { iconById[it] } == null })
                android.util.Log.i("SL", "logo database in ${System.currentTimeMillis() - t0} ms (${netByUrl.size} found)")
            } catch (e: Throwable) {
                android.util.Log.w("SL", "logos: ${e.javaClass.simpleName}")
            }
            loading = false
            Handler(Looper.getMainLooper()).post(done)
        }.start()
    }

    private fun work(c: Context, force: Boolean, guide: Boolean, source: Int) {
        val listFile = File(c.filesDir, "list.m3u")
        if (!listFile.exists()) { clear(); return }
        val text = listFile.readText()
        val ids = HashMap<String, String>()
        val logos = HashMap<String, String>()
        var pending: String? = null
        var pendingLogo: String? = null
        var pendingName: String? = null
        val names = HashMap<String, String>()
        var header: String? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim().removePrefix("﻿")
            when {
                line.startsWith("#EXTM3U") -> header = line
                line.startsWith("#EXTINF") -> {
                    val a = ATTR.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2].trim() }
                    pending = a["tvg-id"]?.ifEmpty { null }
                    pendingLogo = (a["tvg-logo"] ?: a["logo"])?.takeIf { it.startsWith("http") }
                    pendingName = line.substringAfterLast("\",", "").ifEmpty { line.substringAfter(",", "") }.trim().ifEmpty { a["tvg-name"] }
                }
                line.isEmpty() || line.startsWith("#") -> {}
                line.contains("://") -> {
                    pending?.let { ids[line] = it }
                    pendingLogo?.let { logos[line] = it }
                    pendingName?.let { names[line] = it }
                    pending = null
                    pendingLogo = null
                    pendingName = null
                }
            }
        }
        // "EPG N/A" and the like (one id on every channel) mean "no id", not a real guide channel.
        val idUses = ids.values.groupingBy { it }.eachCount()
        ids.entries.removeAll { (_, id) -> id.contains("n/a", ignoreCase = true) || id.equals("none", true) || (idUses[id] ?: 0) > 8 }
        idByUrl = ids
        // One picture used by many channels (a country flag, a provider logo) is a placeholder, not their logo.
        val uses = logos.values.groupingBy { it }.eachCount()
        logoByUrl = logos.filterValues { (uses[it] ?: 0) <= 3 }
        sharedByUrl = logos.filterValues { (uses[it] ?: 0) > 3 }
        namesByUrl = names
        if (!guide) { clearGuide(); return }

        // 1. The list's own guide (url-tvg or the Xtream server's xmltv.php), matched by tvg-id.
        val progs = HashMap<String, List<Prog>>()
        val icons = HashMap<String, String>()
        val urlIds = HashMap(ids)
        var serverNote = ""
        if (source != SRC_EXTERNAL) {
            val g = serverGuide(c, force, header, text, ids)
            if (g == null) serverNote = "السيرفر بدون دليل" else { progs.putAll(g.progs); icons.putAll(g.icons) }
        }
        val fromServer = urls(urlIds, progs)
        // 2. Channels still without programmes: the free external guide, matched by channel name.
        var fromExternal = 0
        if (source != SRC_SERVER) {
            val missing = names.filterKeys { u -> urlIds[u]?.let { progs[it] }.isNullOrEmpty() }
            val g = externalGuide(c, force, missing)
            if (g != null) {
                progs.putAll(g.progs)
                icons.putAll(g.icons)
                urlIds.putAll(g.urlIds)
                fromExternal = g.urlIds.count { (_, id) -> !g.progs[id].isNullOrEmpty() }
            }
        }
        iconById = icons
        idByUrl = urlIds
        byId = progs
        val n = fromServer + fromExternal
        status = when {
            n == 0 && serverNote.isNotEmpty() && source == SRC_SERVER -> serverNote
            n == 0 -> "لا توجد برامج مطابقة للقنوات"
            fromExternal == 0 -> "$n قناة (السيرفر)"
            fromServer == 0 -> "$n قناة (مصدر خارجي)"
            else -> "$n قناة (السيرفر $fromServer + خارجي $fromExternal)"
        }
        android.util.Log.i("SL", "guide: $fromServer from server, $fromExternal external, of ${names.size}")
    }

    private fun urls(urlIds: Map<String, String>, progs: Map<String, List<Prog>>) = urlIds.count { (_, id) -> !progs[id].isNullOrEmpty() }

    /** The list's own guide; null when the list has no guide address or it could not be read. */
    private fun serverGuide(c: Context, force: Boolean, header: String?, text: String, ids: Map<String, String>): Guide? {
        val src = source(header, text) ?: return null
        val f = File(c.cacheDir, "epg.xml")
        val stamp = File(c.cacheDir, "epg.src")
        val same = stamp.exists() && stamp.readText() == src
        if (force || !f.exists() || !same || System.currentTimeMillis() - f.lastModified() > MAX_AGE) {
            try {
                download(src, f)
                stamp.writeText(src)
            } catch (e: Exception) {
                if (!f.exists() || !same) return null
            }
        }
        val wanted = ids.values.toHashSet()
        if (wanted.isEmpty()) return null
        // Parsing a whole server's guide takes the weak TV many seconds; reuse the last result while the file is the same.
        val key = "${f.lastModified()}|${f.length()}|${wanted.sorted().hashCode()}"
        val t0 = System.currentTimeMillis()
        val cacheFile = File(c.cacheDir, "epg.bin")
        val cached = readGuideCache(cacheFile, key)
        val g = cached ?: parse(f, wanted).also { writeGuideCache(cacheFile, key, it) }
        android.util.Log.i("SL", "server guide ${if (cached != null) "from cache" else "parsed"} in ${System.currentTimeMillis() - t0} ms (${f.length() / 1024} KB)")
        return g
    }

    /**
     * Free guides for Arabic channels from epgshare01.online (beIN / Gulf and Arabic / Saudi), used for the
     * channels the list's own guide does not cover. Lists like this one carry no usable tvg-id, so channels
     * are matched by name ("BEIN SPORTS 1⁴к PREMIUM" = "beIN_SPORTS1_DIGITAL_Mono_AR").
     */
    private val EXTERNAL = listOf(
        "https://epgshare01.online/epgshare01/epg_ripper_BEIN1.xml.gz",
        "https://epgshare01.online/epgshare01/epg_ripper_AE1.xml.gz",
        "https://epgshare01.online/epgshare01/epg_ripper_SA2.xml.gz",
    )

    private fun externalGuide(c: Context, force: Boolean, missing: Map<String, String>): Guide? {
        if (missing.isEmpty()) return null
        val files = EXTERNAL.mapIndexed { i, src ->
            val f = File(c.cacheDir, "epg-ext$i.xml.gz")
            if (force || !f.exists() || System.currentTimeMillis() - f.lastModified() > MAX_AGE) {
                try { download(src, f) } catch (e: Exception) { android.util.Log.w("SL", "external guide $i: ${e.javaClass.simpleName}") }
            }
            f
        }.filter { it.exists() && it.length() > 0 }
        if (files.isEmpty()) return null
        val key = files.joinToString("|") { "${it.name}:${it.lastModified()}:${it.length()}" } + "|" + missing.hashCode()
        val cacheFile = File(c.cacheDir, "epg-ext.bin")
        val t0 = System.currentTimeMillis()
        readGuideCache(cacheFile, key)?.let {
            android.util.Log.i("SL", "external guide from cache in ${System.currentTimeMillis() - t0} ms")
            return it
        }
        val byKey = HashMap<String, MutableList<String>>()
        missing.forEach { (url, name) -> keysOf(name).forEach { k -> byKey.getOrPut(k) { ArrayList() }.add(url) } }
        val progs = HashMap<String, List<Prog>>()
        val icons = HashMap<String, String>()
        val urlIds = HashMap<String, String>()
        files.forEachIndexed { i, f ->
            try { parseByName(f, "x$i:", byKey, urlIds, progs, icons) } catch (e: Exception) { android.util.Log.w("SL", "external guide $i parse: ${e.javaClass.simpleName}") }
        }
        val g = Guide(progs, icons, urlIds)
        writeGuideCache(cacheFile, key, g)
        android.util.Log.i("SL", "external guide parsed in ${System.currentTimeMillis() - t0} ms (${urlIds.size} channels matched)")
        return g
    }

    // Decorations IPTV lists and guides add to names: superscripts (⁴к, ᴴᴰ), "_", "-", PREMIUM, DIGITAL_Mono, a trailing _AR/_EN.
    private val DECOR = Regex("""[²³¹ʰ-˿Ѐ-ӿᴀ-ᶿ⁰-₟]+""")
    private val NOISE = Regex("""(?i)\b(premium|digital|mono|new|hdr)\b""")
    private val LANG_END = Regex("""(?i)\s+(ar|en)\s*$""")

    private fun normLoose(s: String) = norm(s.replace(DECOR, " ").replace('_', ' ').replace('-', ' ').replace(NOISE, " ").replace(LANG_END, ""))

    private fun keysOf(name: String) = setOf(norm(name), normLoose(name)).filter { k -> k.length >= 3 && k.any { it.isLetter() } }

    /**
     * Reads one external guide: a channel whose name matches a list channel still without a guide gets
     * that channel's programmes (3 h back to 36 h ahead) and icon. Ids get [prefix] so files cannot clash.
     */
    private fun parseByName(
        f: File, prefix: String, byKey: Map<String, List<String>>,
        urlIds: MutableMap<String, String>, progs: MutableMap<String, List<Prog>>, icons: MutableMap<String, String>,
    ) {
        val now = System.currentTimeMillis()
        val from = now - 3 * 3600_000L
        val to = now + 36 * 3600_000L
        val matched = HashSet<String>()
        val out = HashMap<String, MutableList<Prog>>()
        open(f).use { s ->
            val p = Xml.newPullParser()
            p.setInput(s, null)
            var chId: String? = null
            var chIcon: String? = null
            val chNames = ArrayList<String>()
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    when (p.name) {
                        "channel" -> { chId = p.getAttributeValue(null, "id"); chIcon = null; chNames.clear() }
                        "display-name" -> if (chId != null) chNames.add(p.nextText())
                        "icon" -> if (chId != null) chIcon = p.getAttributeValue(null, "src")?.takeIf { it.startsWith("http") }
                        "programme" -> {
                            val ch = p.getAttributeValue(null, "channel").orEmpty()
                            val keep = ch in matched
                            val start = if (keep) time(p.getAttributeValue(null, "start")) else 0L
                            val stop = if (keep) time(p.getAttributeValue(null, "stop")) else 0L
                            var title = ""
                            var desc = ""
                            while (true) {
                                ev = p.next()
                                if (ev == XmlPullParser.END_DOCUMENT) break
                                if (ev == XmlPullParser.END_TAG && p.name == "programme") break
                                if (keep && ev == XmlPullParser.START_TAG) {
                                    // Several languages: the first, or the Arabic one.
                                    val ar = p.getAttributeValue(null, "lang")?.startsWith("ar") == true
                                    when (p.name) {
                                        "title" -> { val t = p.nextText().trim(); if (title.isEmpty() || ar) title = t }
                                        "desc" -> { val t = p.nextText().trim(); if (desc.isEmpty() || ar) desc = t }
                                    }
                                }
                            }
                            if (keep && stop > start && stop > from && start < to) out.getOrPut(prefix + ch) { ArrayList() }.add(Prog(title, desc, start, stop))
                            if (ev == XmlPullParser.END_DOCUMENT) break
                        }
                    }
                } else if (ev == XmlPullParser.END_TAG && p.name == "channel") {
                    val id = chId
                    if (id != null) {
                        var hit = false
                        for (n in chNames) for (k in keysOf(n)) byKey[k]?.forEach { u -> if (u !in urlIds) { urlIds[u] = prefix + id; hit = true } }
                        if (hit) { matched.add(id); chIcon?.let { icons[prefix + id] = it } }
                    }
                    chId = null
                }
                ev = p.next()
            }
        }
        out.forEach { (id, l) -> progs[id] = l.sortedBy { it.start }.distinctBy { it.start } }
    }

    private val withZone = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
    private val plain = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)

    /** XMLTV time ("20261211120000 +0000"); used on the guide thread only. */
    private fun time(s: String?): Long {
        if (s.isNullOrBlank()) return 0
        return runCatching { withZone.parse(s.trim())!!.time }.getOrElse {
            runCatching { plain.parse(s.trim().take(14))!!.time }.getOrDefault(0L)
        }
    }

    private fun source(header: String?, text: String): String? {
        if (header != null) {
            val a = ATTR.findAll(header).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
            (a["url-tvg"] ?: a["x-tvg-url"] ?: a["tvg-url"])?.split(',')?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }?.let { return it }
        }
        val first = text.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("http") } ?: return null
        val m = XT.find(first) ?: return null
        return "${m.groupValues[1]}/xmltv.php?username=${m.groupValues[2]}&password=${m.groupValues[3]}"
    }

    /** OkHttp, not HttpURLConnection: this kind of server answers OkHttp far faster (seen in Moky). */
    private fun download(src: String, dest: File) {
        val req = Request.Builder().url(src).header("User-Agent", UploadServer.UA).build()
        Net.http.newBuilder().readTimeout(60, TimeUnit.SECONDS).build().newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            val tmp = File(dest.path + ".tmp")
            r.body!!.byteStream().use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
            tmp.renameTo(dest)
        }
    }

    // ---- small caches of the parsed results, so a start does not parse the whole guide / logo database again

    private fun cut(s: String, n: Int) = if (s.length > n) s.substring(0, n) else s

    /** A parsed guide saved by [writeGuideCache], when it was made from [key] (the guide files and the channel set). */
    private fun readGuideCache(f: File, key: String): Guide? = runCatching {
        if (!f.exists()) return null
        DataInputStream(BufferedInputStream(f.inputStream())).use { d ->
            if (d.readInt() != 2 || d.readUTF() != key) return null
            val icons = HashMap<String, String>()
            repeat(d.readInt()) { icons[d.readUTF()] = d.readUTF() }
            val urlIds = HashMap<String, String>()
            repeat(d.readInt()) { urlIds[d.readUTF()] = d.readUTF() }
            val from = System.currentTimeMillis() - 3 * 3600_000L
            val out = HashMap<String, List<Prog>>()
            repeat(d.readInt()) {
                val id = d.readUTF()
                val l = ArrayList<Prog>()
                repeat(d.readInt()) { val p = Prog(d.readUTF(), d.readUTF(), d.readLong(), d.readLong()); if (p.end > from) l.add(p) }
                if (l.isNotEmpty()) out[id] = l
            }
            Guide(out, icons, urlIds)
        }
    }.getOrNull()

    private fun writeGuideCache(f: File, key: String, g: Guide) {
        runCatching {
            val tmp = File(f.path + ".tmp")
            DataOutputStream(BufferedOutputStream(tmp.outputStream())).use { d ->
                d.writeInt(2)
                d.writeUTF(key)
                val icons = g.icons.filter { (k, v) -> k.length < 1000 && v.length < 4000 }
                d.writeInt(icons.size)
                icons.forEach { (k, v) -> d.writeUTF(k); d.writeUTF(v) }
                val urlIds = g.urlIds.filter { (k, v) -> k.length < 4000 && v.length < 1000 }
                d.writeInt(urlIds.size)
                urlIds.forEach { (k, v) -> d.writeUTF(k); d.writeUTF(v) }
                val progs = g.progs.filterKeys { it.length < 1000 }
                d.writeInt(progs.size)
                progs.forEach { (id, l) ->
                    d.writeUTF(id)
                    d.writeInt(l.size)
                    l.forEach { p -> d.writeUTF(cut(p.title, 300)); d.writeUTF(cut(p.desc, 2000)); d.writeLong(p.start); d.writeLong(p.end) }
                }
            }
            tmp.renameTo(f)
        }
    }

    private fun readMap(f: File, key: String): Map<String, String>? = runCatching {
        if (!f.exists()) return null
        DataInputStream(BufferedInputStream(f.inputStream())).use { d ->
            if (d.readInt() != 1 || d.readUTF() != key) return null
            val m = HashMap<String, String>()
            repeat(d.readInt()) { m[d.readUTF()] = d.readUTF() }
            m
        }
    }.getOrNull()

    private fun writeMap(f: File, key: String, m: Map<String, String>) {
        runCatching {
            val tmp = File(f.path + ".tmp")
            DataOutputStream(BufferedOutputStream(tmp.outputStream())).use { d ->
                d.writeInt(1)
                d.writeUTF(key)
                val ok = m.filter { (k, v) -> k.length < 4000 && v.length < 4000 }
                d.writeInt(ok.size)
                ok.forEach { (k, v) -> d.writeUTF(k); d.writeUTF(v) }
            }
            tmp.renameTo(f)
        }
    }

    private fun open(f: File): InputStream {
        val s = BufferedInputStream(f.inputStream())
        s.mark(2)
        val b1 = s.read()
        val b2 = s.read()
        s.reset()
        return if (b1 == 0x1f && b2 == 0x8b) GZIPInputStream(s) else s
    }

    /** Keeps only the list's channels, from 3 hours ago to 36 hours ahead (small enough for weak TVs). */
    private fun parse(f: File, wanted: Set<String>): Guide {
        val withZone = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
        val plain = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
        fun time(s: String?): Long {
            if (s.isNullOrBlank()) return 0
            return runCatching { withZone.parse(s.trim())!!.time }.getOrElse {
                runCatching { plain.parse(s.trim().take(14))!!.time }.getOrDefault(0L)
            }
        }
        val now = System.currentTimeMillis()
        val from = now - 3 * 3600_000L
        val to = now + 36 * 3600_000L
        val out = HashMap<String, MutableList<Prog>>()
        val icons = HashMap<String, String>()
        open(f).use { s ->
            val p = Xml.newPullParser()
            p.setInput(s, null)
            var ev = p.eventType
            var chId: String? = null
            while (ev != XmlPullParser.END_DOCUMENT) {
                // <channel id="..."><icon src="..."/></channel>: logos for channels the list gives none.
                if (ev == XmlPullParser.START_TAG && p.name == "channel") chId = p.getAttributeValue(null, "id")
                if (ev == XmlPullParser.END_TAG && p.name == "channel") chId = null
                if (ev == XmlPullParser.START_TAG && p.name == "icon" && chId != null && chId in wanted) {
                    p.getAttributeValue(null, "src")?.takeIf { it.startsWith("http") }?.let { icons[chId!!] = it }
                }
                if (ev == XmlPullParser.START_TAG && p.name == "programme") {
                    val ch = p.getAttributeValue(null, "channel").orEmpty()
                    val keep = ch in wanted
                    val start = if (keep) time(p.getAttributeValue(null, "start")) else 0L
                    val stop = if (keep) time(p.getAttributeValue(null, "stop")) else 0L
                    var title = ""
                    var desc = ""
                    while (true) {
                        ev = p.next()
                        if (ev == XmlPullParser.END_DOCUMENT) break
                        if (ev == XmlPullParser.END_TAG && p.name == "programme") break
                        if (keep && ev == XmlPullParser.START_TAG) when (p.name) {
                            "title" -> title = p.nextText().trim()
                            "desc" -> desc = p.nextText().trim()
                        }
                    }
                    if (keep && stop > start && stop > from && start < to) {
                        out.getOrPut(ch) { ArrayList() }.add(Prog(title, desc, start, stop))
                    }
                }
                if (ev == XmlPullParser.END_DOCUMENT) break
                ev = p.next()
            }
        }
        return Guide(out.mapValues { (_, l) -> l.sortedBy { it.start }.distinctBy { it.start } }, icons)
    }
}
