package com.djmixer.app

import android.content.Context
import android.net.Uri
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The same small API the desktop Python server offers (/api/health, /api/search,
 * /api/load, /cache/<file>), implemented on the phone with yt-dlp, so the web app
 * runs unchanged.
 */
object Backend {
    private const val MAX_DURATION = 30 * 60
    private const val MAX_QUERY = 200
    private const val KEEP_FILES = 60 // cached songs kept on the phone
    private val ID_RE = Regex("^[A-Za-z0-9_-]{11}$")

    private lateinit var app: Context
    private val ready = CountDownLatch(1)
    @Volatile private var initError: String? = null
    @Volatile var engineVersion: String = ""
        private set
    private val locks = ConcurrentHashMap<String, Any>()

    val cacheDir: File by lazy { File(app.filesDir, "audio").apply { mkdirs() } }

    fun start(context: Context) {
        app = context.applicationContext
        thread(name = "yt-dlp-init") {
            try {
                YoutubeDL.getInstance().init(app)
                // YouTube changes often; a fresh yt-dlp keeps loading working. At most once a day.
                val prefs = app.getSharedPreferences("dj", Context.MODE_PRIVATE)
                val last = prefs.getLong("ytdlpUpdate", 0)
                if (System.currentTimeMillis() - last > TimeUnit.HOURS.toMillis(24)) {
                    try {
                        YoutubeDL.getInstance().updateYoutubeDL(app, YoutubeDL.UpdateChannel._STABLE)
                        prefs.edit().putLong("ytdlpUpdate", System.currentTimeMillis()).apply()
                    } catch (_: Exception) { /* offline: keep the bundled version */ }
                }
                engineVersion = YoutubeDL.getInstance().versionName(app) ?: ""
            } catch (e: Exception) {
                initError = e.message ?: e.toString()
            } finally {
                ready.countDown()
            }
        }
    }

    private fun awaitReady() {
        if (!ready.await(3, TimeUnit.MINUTES)) throw ApiError(503, "מנוע ההורדה עדיין נטען, נסו שוב בעוד רגע")
        initError?.let { throw ApiError(500, "מנוע ההורדה לא עלה: $it") }
    }

    class ApiError(val status: Int, message: String) : Exception(message)

    // ------------------------------------------------------------ helpers
    fun extractVideoId(raw: String): String? {
        val text = raw.trim().take(MAX_QUERY * 3)
        if (ID_RE.matches(text)) return text
        // pull the first link out of shared text like "Listen to X on YouTube Music: https://..."
        val link = Regex("https?://\\S+").find(text)?.value ?: if ('.' in text) "https://$text" else return null
        val u = try { Uri.parse(link) } catch (_: Exception) { return null }
        val host = (u.host ?: "").lowercase()
        if (host.endsWith("youtu.be")) {
            return u.pathSegments.firstOrNull()?.takeIf { ID_RE.matches(it) }
        }
        if (host == "youtube.com" || host.endsWith(".youtube.com")) {
            u.getQueryParameter("v")?.let { if (ID_RE.matches(it)) return it }
            val seg = u.pathSegments
            if (seg.size >= 2 && seg[0] in setOf("shorts", "embed", "live", "v")) {
                return seg[1].takeIf { ID_RE.matches(it) }
            }
        }
        return null
    }

    private fun cleanError(e: Throwable): String {
        val msg = (e.message ?: e.toString()).replace(Regex("\u001b\\[[0-9;]*m"), "")
        val line = msg.lines().lastOrNull { it.contains("ERROR") } ?: msg.lines().lastOrNull { it.isNotBlank() } ?: msg
        return line.take(300)
    }

    // ------------------------------------------------------------ API
    fun health(): JSONObject = JSONObject()
        .put("ok", true)
        .put("youtube", initError == null)
        .put("lan_url", JSONObject.NULL)
        .put("platform", "android")

    fun search(query: String): JSONObject {
        val q = query.trim()
        if (q.isEmpty()) throw ApiError(400, "חסר טקסט לחיפוש")
        if (q.length > MAX_QUERY) throw ApiError(400, "טקסט החיפוש ארוך מדי")
        extractVideoId(q)?.let { id ->
            return JSONObject().put("results", JSONArray().put(result(id, q, "", null)))
        }
        awaitReady()
        val req = YoutubeDLRequest("ytsearch12:$q")
        req.addOption("--flat-playlist")
        req.addOption("-J")
        req.addOption("--no-warnings")
        val out = try {
            YoutubeDL.getInstance().execute(req).out
        } catch (e: YoutubeDLException) {
            throw ApiError(502, "שגיאה מ-YouTube: ${cleanError(e)}")
        }
        val entries = JSONObject(out).optJSONArray("entries") ?: JSONArray()
        val results = JSONArray()
        for (i in 0 until entries.length()) {
            val e = entries.optJSONObject(i) ?: continue
            val id = e.optString("id")
            if (!ID_RE.matches(id)) continue
            val channel = e.optString("channel").ifEmpty { e.optString("uploader") }
            val dur = if (e.has("duration") && !e.isNull("duration")) e.optDouble("duration") else null
            results.put(result(id, e.optString("title", id), channel, dur))
        }
        return JSONObject().put("results", results)
    }

    private fun result(id: String, title: String, channel: String, duration: Double?) = JSONObject()
        .put("id", id).put("title", title).put("channel", channel)
        .put("duration", duration ?: JSONObject.NULL)
        .put("thumb", "https://i.ytimg.com/vi/$id/mqdefault.jpg")

    fun load(url: String): JSONObject {
        val id = extractVideoId(url) ?: throw ApiError(400, "זה לא נראה כמו קישור של YouTube / YouTube Music")
        val lock = locks.getOrPut(id) { Any() }
        synchronized(lock) {
            val metaFile = File(cacheDir, "$id.json")
            if (metaFile.exists()) {
                val meta = JSONObject(metaFile.readText())
                val f = File(cacheDir, meta.optString("file"))
                if (f.exists()) {
                    f.setLastModified(System.currentTimeMillis())
                    return publicMeta(meta)
                }
            }
            awaitReady()
            val req = YoutubeDLRequest("https://www.youtube.com/watch?v=$id")
            req.addOption("-f", "bestaudio[ext=m4a]/bestaudio[acodec^=opus]/bestaudio")
            req.addOption("-o", File(cacheDir, "%(id)s.%(ext)s").absolutePath)
            req.addOption("--no-playlist")
            req.addOption("--no-mtime")
            req.addOption("--no-warnings")
            req.addOption("--match-filter", "!is_live & duration < $MAX_DURATION")
            req.addOption("--print-json")
            val out = try {
                YoutubeDL.getInstance().execute(req).out
            } catch (e: YoutubeDLException) {
                throw ApiError(502, "שגיאה מ-YouTube: ${cleanError(e)}")
            }
            val info = out.lines().lastOrNull { it.trim().startsWith("{") }?.let { JSONObject(it) }
            val file = cacheDir.listFiles { f ->
                f.name.startsWith("$id.") && !f.name.endsWith(".json") && !f.name.endsWith(".part") && !f.name.endsWith(".ytdl")
            }?.firstOrNull()
            if (info == null || file == null) {
                throw ApiError(400, "השיר לא נטען: שידורים חיים ושירים ארוכים מ-${MAX_DURATION / 60} דקות לא נתמכים")
            }
            val meta = JSONObject()
                .put("id", id)
                .put("title", info.optString("title", id))
                .put("channel", info.optString("channel").ifEmpty { info.optString("uploader") })
                .put("duration", info.opt("duration") ?: JSONObject.NULL)
                .put("file", file.name)
            metaFile.writeText(meta.toString())
            trimCache()
            return publicMeta(meta)
        }
    }

    private fun publicMeta(meta: JSONObject): JSONObject =
        JSONObject(meta.toString()).put("url", "cache/" + Uri.encode(meta.optString("file")))

    /** Keep the phone's storage in check: drop the least recently used songs. */
    private fun trimCache() {
        val audio = cacheDir.listFiles { f -> !f.name.endsWith(".json") }?.sortedByDescending { it.lastModified() } ?: return
        audio.drop(KEEP_FILES).forEach { f ->
            f.delete()
            File(cacheDir, f.name.substringBeforeLast('.') + ".json").delete()
        }
    }

    /** A cached audio file by name, or null. Only plain names: no paths, no metadata. */
    fun cachedFile(name: String): File? {
        if (name.isEmpty() || name.startsWith(".") || '/' in name || '\\' in name || name.endsWith(".json")) return null
        val f = File(cacheDir, name)
        return if (f.isFile && f.parentFile?.canonicalPath == cacheDir.canonicalPath) f else null
    }
}
