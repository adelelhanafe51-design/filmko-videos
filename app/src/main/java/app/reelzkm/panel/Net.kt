package app.reelzkm.panel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object Store {
    private fun p(c: Context) = c.getSharedPreferences("panel", Context.MODE_PRIVATE)
    fun get(c: Context, k: String): String = p(c).getString(k, "") ?: ""
    fun put(c: Context, k: String, v: String) { p(c).edit().putString(k, v).apply() }
}

class Res(val code: Int, val body: String, val scopes: String = "")

object Net {
    const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    fun call(method: String, url: String, headers: Map<String, String> = emptyMap(), body: String? = null): Res {
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 25000
            c.requestMethod = method
            c.setRequestProperty("User-Agent", UA)
            for ((k, v) in headers) c.setRequestProperty(k, v)
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val txt = try {
                (if (code in 200..399) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
            } catch (_: Throwable) { "" }
            val sc = c.getHeaderField("X-OAuth-Scopes") ?: ""
            c.disconnect()
            Res(code, txt, sc)
        } catch (t: Throwable) {
            Res(-1, t.message ?: "network")
        }
    }

    /** Follow redirects the way a browser download would and return the final URL (no body read). */
    fun finalUrl(u: String): String {
        return try {
            val c = URL(u).openConnection() as HttpURLConnection
            c.connectTimeout = 12000
            c.readTimeout = 15000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", UA)
            c.setRequestProperty("Range", "bytes=0-1")
            c.responseCode
            val f = c.url.toString()
            c.disconnect()
            f
        } catch (_: Throwable) { "" }
    }

    /** "code|content-type|length" for a ranged GET (no body read); empty on failure */
    fun probe(u: String, referer: String = "", cookie: String = "", ua: String = ""): String = try {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 12000; c.readTimeout = 15000; c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", if (ua.isBlank()) UA else ua); c.setRequestProperty("Range", "bytes=0-1")
        if (referer.isNotBlank()) c.setRequestProperty("Referer", referer)
        if (cookie.isNotBlank()) c.setRequestProperty("Cookie", cookie)
        val code = c.responseCode
        val r = code.toString() + "|" + (c.contentType ?: "") + "|" + (c.getHeaderField("Content-Range") ?: c.getHeaderField("Content-Length") ?: "")
        c.disconnect(); r
    } catch (t: Throwable) { "" }

    fun bitmap(u: String): Bitmap? = try {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 15000
        c.inputStream.use { BitmapFactory.decodeStream(it) }
    } catch (_: Throwable) { null }
}

object Gh {
    private fun h(t: String) = mapOf("Authorization" to "Bearer $t", "Accept" to "application/vnd.github+json")
    private fun b64(s: String) = android.util.Base64.encodeToString(s.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)

    /** returns login or "" ; message in out[0] */
    fun verify(tok: String, out: Array<String>): String {
        val r = Net.call("GET", "https://api.github.com/user", h(tok))
        if (r.code == -1) { out[0] = "لا يوجد اتصال: " + r.body.take(60); return "" }
        if (r.code != 200) { out[0] = "التوكن غلط أو منتهي (كود ${r.code})"; return "" }
        val login = try { JSONObject(r.body).optString("login") } catch (_: Throwable) { "" }
        out[0] = "الحساب: $login" + (if (r.scopes.isNotBlank()) " — الصلاحيات: ${r.scopes}" else " — توكن بصلاحيات محددة (fine-grained)")
        return login
    }

    private fun put(repo: String, tok: String, path: String, text: String, log: (String) -> Unit): Boolean {
        val api = "https://api.github.com/repos/$repo/contents/$path"
        val cur = Net.call("GET", api, h(tok))
        val sha = if (cur.code == 200) try { JSONObject(cur.body).optString("sha") } catch (_: Throwable) { "" } else ""
        val b = JSONObject().put("message", "reelzkm panel: $path").put("content", b64(text))
        if (sha.isNotBlank()) b.put("sha", sha)
        val r = Net.call("PUT", api, h(tok), b.toString())
        log("رفع $path: كود ${r.code}")
        return r.code == 200 || r.code == 201
    }

    /** Creates (or reuses) a private repo and uploads two small files. Returns a result line. */
    fun quick(tok: String, log: (String) -> Unit): String {
        val msg = arrayOf("")
        val login = verify(tok, msg)
        log(msg[0])
        if (login.isBlank()) return "✗ " + msg[0]
        val name = "reelzkm-data"
        val repo = "$login/$name"
        val g = Net.call("GET", "https://api.github.com/repos/$repo", h(tok))
        if (g.code == 404) {
            val body = JSONObject().put("name", name).put("private", true).put("auto_init", true)
                .put("description", "reelzkm panel data")
            val c = Net.call("POST", "https://api.github.com/user/repos", h(tok), body.toString())
            log("إنشاء المستودع الخاص $repo: كود ${c.code}")
            if (c.code != 201) return "✗ تعذر إنشاء المستودع (كود ${c.code}) — لازم صلاحية repo على التوكن"
            Thread.sleep(3000)
        } else if (g.code == 200) log("المستودع $repo موجود")
        else return "✗ تعذر الوصول للمستودع (كود ${g.code})"
        val ok1 = put(repo, tok, "README.md", "# reelzkm\nمستودع خاص لتطبيق ريلزكم.\n", log)
        val ok2 = put(repo, tok, "links.json", "{}\n", log)
        return if (ok1 && ok2) "✓ جاهز: $repo (خاص) — اترفع README.md و links.json"
        else "✗ المستودع موجود بس رفع الملفات فشل (راجع السجل)"
    }
}

class Card(val id: Long, val type: String, val title: String, val orig: String, val year: String, val poster: String)

object Tmdb {
    private fun req(tok: String, path: String, q: String): Res {
        val bearer = tok.length > 60 || tok.contains('.')
        val url = "https://api.themoviedb.org/3$path?" + q + (if (bearer) "" else "&api_key=" + URLEncoder.encode(tok, "UTF-8"))
        return Net.call("GET", url, if (bearer) mapOf("Authorization" to "Bearer $tok", "Accept" to "application/json") else mapOf("Accept" to "application/json"))
    }

    fun verify(tok: String): String {
        val r = req(tok, "/configuration", "x=1")
        return when {
            r.code == 200 -> "✓ التوكن شغال"
            r.code == 401 -> "✗ التوكن غلط (401)"
            r.code == -1 -> "✗ لا يوجد اتصال: " + r.body.take(60)
            else -> "✗ كود ${r.code}"
        }
    }

    /** verify + a real test search, so the status says exactly what was checked */
    fun quick(tok: String): String {
        val v = verify(tok)
        if (!v.startsWith("✓")) return v
        val s = search(tok, "Inception")
        return if (s.isNotEmpty()) "✓ التوكن شغال وجربت بحث فعلي: ${s.size} نتيجة (محفوظ على الجهاز)" else "✓ التوكن شغال بس البحث التجريبي رجع فاضي"
    }

    fun search(tok: String, name: String): List<Card> {
        val r = req(tok, "/search/multi", "language=ar&include_adult=false&query=" + URLEncoder.encode(name, "UTF-8"))
        if (r.code != 200) return emptyList()
        val out = ArrayList<Card>()
        try {
            val arr: JSONArray = JSONObject(r.body).optJSONArray("results") ?: return out
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val mt = o.optString("media_type")
                if (mt != "movie" && mt != "tv") continue
                val title = if (mt == "movie") o.optString("title") else o.optString("name")
                val orig = if (mt == "movie") o.optString("original_title") else o.optString("original_name")
                val date = if (mt == "movie") o.optString("release_date") else o.optString("first_air_date")
                val pp = o.optString("poster_path", "")
                out.add(Card(o.optLong("id"), mt, title, orig, date.take(4), if (pp.isNotBlank() && pp != "null") "https://image.tmdb.org/t/p/w185$pp" else ""))
                if (out.size >= 8) break
            }
        } catch (_: Throwable) {}
        return out
    }
}
