package app.reelzkm.panel

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var ghField: EditText
    private lateinit var ghStatus: TextView
    private lateinit var tmField: EditText
    private lateinit var tmStatus: TextView
    private lateinit var siteField: EditText
    private lateinit var nameField: EditText
    private lateinit var cardsBox: LinearLayout
    private lateinit var linksBox: LinearLayout
    private lateinit var logView: TextView
    private lateinit var webHolder: FrameLayout
    private val logLines = ArrayList<String>()
    private var web: Web? = null
    private var job: Job? = null
    private var scroll: ScrollView? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(t: String, size: Float = 15f, bold: Boolean = false): TextView = TextView(this).apply {
        text = t; textSize = size; setTextColor(Color.parseColor("#222222"))
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(10), 0, dp(4))
    }

    private fun field(hint: String, secret: Boolean = false): EditText = EditText(this).apply {
        this.hint = hint
        inputType = InputType.TYPE_CLASS_TEXT or (if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI)
        setSingleLine(true)
        textDirection = View.TEXT_DIRECTION_LTR
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    }

    private fun btn(t: String, onClick: () -> Unit): Button = Button(this).apply {
        text = t
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }

    private fun row(vararg v: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        for (x in v) addView(x)
    }

    private val baseWall = System.currentTimeMillis()
    private val baseElapsed = android.os.SystemClock.elapsedRealtime()
    private fun stamp(s: String) = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(baseWall + (android.os.SystemClock.elapsedRealtime() - baseElapsed))) + "  " + s

    private fun log(s: String) {
        runOnUiThread {
            logLines.add(stamp(s))
            while (logLines.size > 300) logLines.removeAt(0)
            logView.text = logLines.joinToString("\n")
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val sv = ScrollView(this)
        scroll = sv
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(30))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        sv.addView(root)
        sv.setBackgroundColor(Color.parseColor("#F4F4F4"))
        setContentView(sv)

        root.addView(label("ريلزكم — لوحة بسيطة", 20f, true))

        // اختبار الخلفية: هل المتصفح المخفي جوه خدمة يقدر يعمل الضغطة المطوّلة ويطلّع اللينك
        root.addView(row(
            btn("اختبار الخلفية") {
                try {
                    val i = Intent(this, ProbeService::class.java)
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
                    log("بدأ اختبار الخلفية — اقفل الشاشة أو سيب التطبيق، وبعد دقيقة افتح «سجل الاختبار»")
                } catch (t: Throwable) { log("مش قادر أبدأ الاختبار: " + (t.message ?: t.javaClass.simpleName)) }
            },
            btn("سجل الاختبار") {
                try {
                    logView.text = File(filesDir, "probe.txt").readText().ifBlank { "الملف فاضي — الاختبار لسه ما كتبش حاجة" }
                    scroll?.post { scroll?.fullScroll(View.FOCUS_DOWN) }
                } catch (t: Throwable) { log("مفيش سجل: " + (t.message ?: t.javaClass.simpleName)) }
            }
        ))

        // 1) GitHub
        root.addView(label("توكن GitHub", 16f, true))
        ghField = field("ghp_… أو github_pat_…", true)
        ghField.setText(Store.get(this, "gh"))
        root.addView(ghField)
        ghStatus = label("", 13f)
        root.addView(row(
            btn("إضافة وتحقق") { addGh() },
            btn("إنشاء سريع") { quickGh() }
        ))
        root.addView(ghStatus)

        // 2) TMDb
        root.addView(label("توكن TMDb API", 16f, true))
        tmField = field("API Read Access Token أو API Key", true)
        tmField.setText(Store.get(this, "tmdb"))
        root.addView(tmField)
        tmStatus = label("", 13f)
        root.addView(row(
            btn("إضافة وتحقق") { addTm() },
            btn("إنشاء سريع") { quickTm() }
        ))
        root.addView(tmStatus)

        // 3) site + name
        root.addView(label("الموقع واسم الفيلم", 16f, true))
        siteField = field("cimanow.cc")
        siteField.setText(Store.get(this, "site"))
        root.addView(siteField)
        nameField = EditText(this).apply {
            hint = "اسم الفيلم"
            setSingleLine(true)
            setText(Store.get(this@MainActivity, "name"))
        }
        root.addView(nameField)
        root.addView(row(btn("بحث في TMDb") { search() }))
        cardsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(cardsBox)

        // 4) links
        root.addView(label("الروابط", 16f, true))
        linksBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(linksBox)

        // site window (a real WebView, visible so a human check can be solved by hand)
        root.addView(label("نافذة الموقع (للتحقق البشري لو ظهر)", 13f))
        webHolder = FrameLayout(this).apply {
            setBackgroundColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, resources.displayMetrics.heightPixels - dp(90))
        }
        root.addView(webHolder)

        root.addView(label("السجل", 13f, true))
        logView = TextView(this).apply {
            textSize = 11f
            setTextIsSelectable(true)
            textDirection = View.TEXT_DIRECTION_RTL
            setTextColor(Color.parseColor("#333333"))
        }
        root.addView(logView)
        root.addView(row(btn("نسخ السجل") { copy("السجل", logLines.joinToString("\n")) }))
        log("جاهز")
    }

    private fun copy(name: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(name, text))
        Toast.makeText(this, "تم نسخ " + name + " ✓", Toast.LENGTH_SHORT).show()
    }

    private fun addGh() {
        val t = ghField.text.toString().trim()
        if (t.isBlank()) { ghStatus.text = "✗ الصق التوكن الأول"; return }
        ghStatus.text = "بتحقق…"
        scope.launch {
            val out = arrayOf("")
            val login = withContext(Dispatchers.IO) { Gh.verify(t, out) }
            if (login.isNotBlank()) { Store.put(this@MainActivity, "gh", t); ghStatus.text = "✓ اتحفظ — " + out[0] }
            else ghStatus.text = "✗ " + out[0]
            log("GitHub تحقق: " + ghStatus.text)
        }
    }

    private fun quickGh() {
        val t = ghField.text.toString().trim()
        if (t.isBlank()) { ghStatus.text = "✗ الصق التوكن الأول"; return }
        ghStatus.text = "شغال…"
        scope.launch {
            val r = withContext(Dispatchers.IO) { Gh.quick(t) { s -> log(s) } }
            if (r.startsWith("✓")) Store.put(this@MainActivity, "gh", t)
            ghStatus.text = r
            log("GitHub إنشاء سريع: $r")
        }
    }

    private fun addTm() {
        val t = tmField.text.toString().trim()
        if (t.isBlank()) { tmStatus.text = "✗ الصق التوكن الأول"; return }
        tmStatus.text = "بتحقق…"
        scope.launch {
            val r = withContext(Dispatchers.IO) { Tmdb.verify(t) }
            if (r.startsWith("✓")) Store.put(this@MainActivity, "tmdb", t)
            tmStatus.text = if (r.startsWith("✓")) "$r — اتحفظ" else r
            log("TMDb تحقق: " + tmStatus.text)
        }
    }

    private fun quickTm() {
        val t = tmField.text.toString().trim()
        if (t.isBlank()) {
            tmStatus.text = "مفيش توكن — فتحتلك صفحة إنشاء API في TMDb (محتاج حساب)"
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.themoviedb.org/settings/api"))) } catch (_: Throwable) {}
            return
        }
        tmStatus.text = "شغال…"
        scope.launch {
            val r = withContext(Dispatchers.IO) { Tmdb.quick(t) }
            if (r.startsWith("✓")) Store.put(this@MainActivity, "tmdb", t)
            tmStatus.text = r
            log("TMDb إنشاء سريع: $r")
        }
    }

    private fun search() {
        val tok = Store.get(this, "tmdb").ifBlank { tmField.text.toString().trim() }
        val name = nameField.text.toString().trim()
        val site = siteField.text.toString().trim()
        if (tok.isBlank()) { Toast.makeText(this, "ضيف توكن TMDb الأول", Toast.LENGTH_SHORT).show(); return }
        if (name.isBlank() || site.isBlank()) { Toast.makeText(this, "اكتب الموقع واسم الفيلم", Toast.LENGTH_SHORT).show(); return }
        Store.put(this, "site", site); Store.put(this, "name", name)
        cardsBox.removeAllViews()
        log("بحث TMDb عن: $name")
        scope.launch {
            val cards = withContext(Dispatchers.IO) { Tmdb.search(tok, name) }
            if (cards.isEmpty()) { log("TMDb: مفيش نتايج (أو التوكن غلط)"); Toast.makeText(this@MainActivity, "مفيش نتايج", Toast.LENGTH_SHORT).show(); return@launch }
            log("TMDb: ${cards.size} نتيجة — اضغط تأكيد على الصح")
            for (c in cards) cardsBox.addView(cardView(c, site))
        }
    }

    private fun cardView(c: Card, site: String): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val img = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(70), dp(105))
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(Color.LTGRAY)
        }
        box.addView(img)
        if (c.poster.isNotBlank()) scope.launch {
            val bm = withContext(Dispatchers.IO) { Net.bitmap(c.poster) }
            if (bm != null) img.setImageBitmap(bm)
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10) }
        }
        col.addView(TextView(this).apply { text = c.title.ifBlank { c.orig }; textSize = 16f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.BLACK) })
        if (c.orig.isNotBlank() && c.orig != c.title) col.addView(TextView(this).apply { text = c.orig; textSize = 13f; textDirection = View.TEXT_DIRECTION_LTR; textAlignment = View.TEXT_ALIGNMENT_VIEW_START })
        col.addView(TextView(this).apply { text = (if (c.type == "movie") "فيلم" else "مسلسل") + (if (c.year.isNotBlank()) " — ${c.year}" else ""); textSize = 13f })
        col.addView(Button(this).apply { text = "تأكيد"; setOnClickListener { confirm(c, site) } })
        box.addView(col)
        box.setOnClickListener { confirm(c, site) }
        return box
    }

    private fun confirm(c: Card, site: String) {
        if (job?.isActive == true) { Toast.makeText(this, "في عملية شغالة", Toast.LENGTH_SHORT).show(); return }
        cardsBox.removeAllViews()
        linksBox.removeAllViews()
        log("اتأكد: ${c.title} (${c.orig}) ${c.year}")
        val names = ArrayList<String>()
        for (n in listOf(c.orig, c.title)) if (n.isNotBlank() && !names.contains(n)) names.add(n)
        job = scope.launch {
            web?.destroy()
            webHolder.removeAllViews()
            val w = Web(this@MainActivity) { s -> log(s) }
            web = w
            scroll?.post { scroll?.smoothScrollTo(0, webHolder.top) }
            val view = w.create()
            webHolder.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            Hunt.onLink = { u -> runOnUiThread { copy("الرابط", u); log("تم النسخ ✓ — الرابط بقى في الحافظة") } }
            val all = try { Hunt.run(w, site, names) { s -> log(s) } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (t: Throwable) {
                log("✗ العملية وقفت: " + (t.message ?: "").take(80)); emptyList()
            }
            val shown = Hunt.pick(all)
            log("النتيجة: " + all.joinToString(" ") { it.kind } + " — المعروض: " + shown.joinToString(" ") { it.kind })
            if (shown.isEmpty()) {
                linksBox.addView(label("مفيش لينك مباشر اتلقى — راجع السجل", 14f))
            }
            for (f in shown) linksBox.addView(linkRow(f))
        }
    }

    private fun linkRow(f: Found): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
            gravity = Gravity.CENTER_VERTICAL
        }
        val tv = TextView(this).apply {
            text = (if (f.server.isNotBlank()) f.server + " — " else f.kind + " ") + (if (f.q > 0) "${f.q}p" else "") + "\n" + f.url
            textSize = 11f
            setTextIsSelectable(true)
            textDirection = View.TEXT_DIRECTION_LTR
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        box.addView(tv)
        box.addView(Button(this).apply { text = "نسخ"; setOnClickListener { copy(f.kind, f.url) } })
        return box
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        web?.destroy()
    }
}
