package app.reelzkm.panel

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * اختبار واحد بس: هل متصفح مخفي (WebView غير مربوط بأي نافذة) جوه خدمة أمامية يقدر
 * يفتح صفحة الفيلم، يدوس «تحميل»، يستنى قسم الجودات، ويعمل ضغطة 900ms على يمين زرار 1080p
 * ويطلّع اللينك؟ ولو طلّعه، جه منين: من href العنصر، ولا من اعتراض النسخ في الصفحة، ولا من الحافظة.
 * كل سطر بيتكتب في ملف probe.txt ويعرضه زر «سجل الاختبار» في الشاشة.
 */
class ProbeService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val CH = "probe"
    private val FG_ID = 4501
    private lateinit var file: File

    override fun onBind(intent: Intent?): android.os.IBinder? = null

    override fun onCreate() {
        super.onCreate()
        file = File(filesDir, "probe.txt")
        try { file.writeText("") } catch (_: Throwable) {}
    }

    private fun note(text: String): Notification {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CH) == null) {
                nm.createNotificationChannel(NotificationChannel(CH, "اختبار الخلفية", NotificationManager.IMPORTANCE_LOW))
            }
        }
        return NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("اختبار الخلفية")
            .setContentText(text.take(80))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun log(s: String) {
        val line = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()) + "  " + s
        try { file.appendText(line + "\n") } catch (_: Throwable) {}
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(FG_ID, note(s))
        } catch (_: Throwable) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= 29) startForeground(FG_ID, note("بيبدأ"), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(FG_ID, note("بيبدأ"))
        scope.launch {
            try { run() } catch (t: Throwable) { log("وقف بخطأ: " + (t.message ?: t.javaClass.simpleName).take(140)) }
            log("خلص الاختبار — افتح «سجل الاختبار»")
            try { stopForeground(true) } catch (_: Throwable) {}
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        try { scope.cancel() } catch (_: Throwable) {}
        super.onDestroy()
    }

    // ---------- helpers ----------

    private suspend fun js(w: WebView, code: String): String = suspendCoroutine { c ->
        try {
            w.evaluateJavascript(code) { raw -> c.resume(unquote(raw)) }
        } catch (t: Throwable) { c.resume("ERR " + (t.message ?: "")) }
    }

    private fun unquote(raw: String?): String {
        var s = raw ?: return ""
        if (s == "null") return ""
        if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length - 1)
        return s.replace("\\u003C", "<").replace("\\u003E", ">").replace("\\\"", "\"")
            .replace("\\n", "\n").replace("\\/", "/").replace("\\\\", "\\")
    }

    private suspend fun press(w: WebView, x: Float, y: Float, holdMs: Long) {
        val t0 = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, x, y, 0)
        try { w.dispatchTouchEvent(down) } catch (_: Throwable) {}
        down.recycle()
        delay(holdMs)
        val t1 = SystemClock.uptimeMillis()
        val up = MotionEvent.obtain(t0, t1, MotionEvent.ACTION_UP, x, y, 0)
        try { w.dispatchTouchEvent(up) } catch (_: Throwable) {}
        up.recycle()
    }

    private fun shape(list: String): List<String> =
        list.split("\n").map { it.trim() }.filter { it.isNotEmpty() }

    // ---------- the probe ----------

    private suspend fun run() {
        val app = applicationContext
        val dm = resources.displayMetrics
        val wpx = (412 * dm.density).toInt()
        val hpx = (900 * dm.density).toInt()

        val w = WebView(app)
        w.layoutParams = ViewGroup.LayoutParams(wpx, hpx)
        w.measure(View.MeasureSpec.makeMeasureSpec(wpx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(hpx, View.MeasureSpec.EXACTLY))
        w.layout(0, 0, wpx, hpx)
        val s: WebSettings = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.loadsImagesAutomatically = false
        s.blockNetworkImage = true
        s.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        try {
            val ua = (s.userAgentString ?: "").replace("; wv", "").replace("Version/4.0 ", "").replace("Version/4.0", "")
            s.userAgentString = ua
        } catch (_: Throwable) {}

        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) { log("صفحة خلصت: " + (url ?: "").take(110)) }
        }

        val pkg = if (Build.VERSION.SDK_INT >= 26) WebView.getCurrentWebViewPackage() else null
        log("محرّك: " + (pkg?.packageName ?: "?") + " " + (pkg?.versionName ?: "?"))
        log("مقاس الـWebView: " + wpx + "x" + hpx + " — مربوط بنافذة؟ " + (w.parent != null) + " — له تركيز نافذة؟ " + w.hasWindowFocus())

        val hook = """(function(){try{
window.__clip='';window.__clipSrc='';
try{var wr=navigator.clipboard&&navigator.clipboard.writeText;if(wr){navigator.clipboard.writeText=function(t){try{window.__clip=String(t);window.__clipSrc='navigator.clipboard';}catch(e){};return wr.apply(navigator.clipboard,arguments);};}}catch(e){}
try{var ec=document.execCommand.bind(document);document.execCommand=function(c){var r=ec.apply(document,arguments);try{if(String(c).toLowerCase()==='copy'){var sel=window.getSelection?String(window.getSelection()):'';if(sel){window.__clip=sel;window.__clipSrc='execCommand';}}}catch(e){};return r;};}catch(e){}
return 'hook ok focus='+document.hasFocus();}catch(e){return 'hook err'}})()"""

        // 1) search page
        val q = java.net.URLEncoder.encode("الفيل الأزرق 2", "UTF-8")
        w.loadUrl("https://cimanow.cc/?s=" + q)
        delay(7000)
        log("بحث: " + w.url)
        log("  هوك: " + js(w, hook))
        val slug = js(w, """(function(){try{var a=document.querySelectorAll('a');for(var i=0;i<a.length;i++){var h=a[i].href||'';if(h.indexOf('/%d9%81%d9%8a%d9%84%d9%85')>=0||h.indexOf('الفيل')>=0)return h;}return '';}catch(e){return ''}})()""")
        log("  صفحة الفيلم: " + slug.take(150))

        // 2) film page
        if (slug.startsWith("http")) {
            w.loadUrl(slug)
            delay(7000)
            log("فيلم: " + (w.url ?: "").take(110))
            log("  هوك: " + js(w, hook))
            log("  فيه 1080؟ " + js(w, "String((document.documentElement.outerHTML.match(/1080/g)||[]).length)"))
            val dl = js(w, """(function(){try{var a=document.querySelectorAll('a');for(var i=0;i<a.length;i++){var t=(a[i].innerText||'').replace(/\s+/g,' ').trim();if(t.indexOf('شاهد وحمل')>=0||t.indexOf('تحميل')>=0)return a[i].href;}return '';}catch(e){return ''}})()""")
            log("  زرار التحميل: " + dl.take(150))
            if (dl.startsWith("http")) {
                w.loadUrl(dl)
                delay(9000)
                log("بعد التحميل: " + (w.url ?: "").take(120))
                log("  هوك: " + js(w, hook))
                log("  فيه 1080؟ " + js(w, "String((document.documentElement.outerHTML.match(/1080/g)||[]).length)"))
                log("  أول 300 حرف: " + js(w, "(document.body?document.body.innerText:'').replace(/\\s+/g,' ').slice(0,300)"))
                // لو مفيش جودات، جرّب تدوس «تحميل» أو «متابعة» جوه الصفحة
                if (js(w, "String((document.documentElement.outerHTML.match(/1080/g)||[]).length)") == "0") {
                    val clicked = js(w, """(function(){try{var els=document.querySelectorAll('a,button');for(var i=0;i<els.length;i++){var t=(els[i].innerText||'').replace(/\s+/g,' ').trim();if(/^(تحميل|متابعة|استمرار|اضغط هنا|تخطي|تجاوز|Download)$/i.test(t)){els[i].click();return t;}}return '';}catch(e){return ''}})()""")
                    log("  دوست: " + clicked)
                    delay(8000)
                    log("  بعد الدوسة: " + (w.url ?: "").take(120) + " — 1080؟ " + js(w, "String((document.documentElement.outerHTML.match(/1080/g)||[]).length)"))
                }
            }
        }

        // 3) the pill
        val pillJson = js(w, """(function(){try{
var all=document.querySelectorAll('a,button,span,div,li');
var best=null,ba=0;
for(var i=0;i<all.length;i++){var e=all[i];var t=(e.innerText||'').replace(/\s+/g,' ').trim();
 if(!/^1080\s*p?$/i.test(t))continue;var r=e.getBoundingClientRect();if(r.width<20||r.height<12)continue;
 var a=r.width*r.height;if(best===null||a<ba){best=e;ba=a;}}
if(!best)return 'NONE';
var r=best.getBoundingClientRect();
var href='';try{href=best.getAttribute('href')||best.getAttribute('data-href')||'';}catch(e){}
var sec='';var p=best;for(var k=0;k<8&&p;p=p.parentElement){var tt=(p.innerText||'');if(tt.indexOf('فائق السرعة')>=0){sec='فائق السرعة';break;}if(tt.indexOf('عالي السرعة')>=0){sec='عالي السرعة';break;}}
return JSON.stringify({tag:best.tagName,cls:String(best.className||'').slice(0,60),href:href.slice(0,300),sec:sec,
 x:Math.round(r.left),y:Math.round(r.top),w:Math.round(r.width),h:Math.round(r.height),
 html:(best.outerHTML||'').slice(0,600)});}catch(e){return 'ERR '+e}})()""")
        log("الزرار: " + pillJson.take(900))

        if (pillJson.startsWith("{")) {
            val o = org.json.JSONObject(pillJson)
            val x = (o.optDouble("x", 0.0) + o.optDouble("w", 0.0) - 6.0).toFloat()
            val y = (o.optDouble("y", 0.0) + o.optDouble("h", 0.0) / 2.0).toFloat()
            val before = js(w, """(function(){try{var a=document.querySelectorAll('a');var o=[];for(var i=0;i<a.length;i++)o.push(a[i].href||'');return o.join('\\n');}catch(e){return ''}})()""")
            log("قبل الضغط: " + shape(before).size + " لينك في الصفحة")
            log("هضغط 900ms عند " + Math.round(x) + "," + Math.round(y))
            press(w, x, y, 900L)
            delay(2500)
            log("بعد الضغط — هوك: " + js(w, hook))
            val clipJs = js(w, "String(window.__clip||'') + ' || ' + String(window.__clipSrc||'')")
            log("  اعتراض النسخ في الصفحة: " + clipJs.take(300))
            var cb = ""
            try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cb = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() ?: ""
            } catch (_: Throwable) {}
            log("  حافظة النظام (من غير تركيز غالباً فاضية): " + cb.take(200))
            log("  تركيز الصفحة: " + js(w, "String(document.hasFocus())"))
            val after = js(w, """(function(){try{var a=document.querySelectorAll('a');var o=[];for(var i=0;i<a.length;i++)o.push(a[i].href||'');return o.join('\\n');}catch(e){return ''}})()""")
            val b = shape(before).toSet()
            val added = shape(after).filter { it.isNotBlank() && !b.contains(it) }
            log("  لينكات جديدة بعد الضغط: " + added.size)
            added.take(8).forEach { log("    + " + it.take(180)) }
            val vk = js(w, """(function(){try{var h=document.documentElement.outerHTML||'';var re=/https?:\/\/[^\s"'<>\\]+?(?:\.mp4|vk\.com|vkuserphoto|userapi)[^\s"'<>\\]*/gi;var m=h.match(re)||[];return m.slice(0,8).join('\\n');}catch(e){return ''}})()""")
            log("  أشكال mp4/vk في الصفحة بعد الضغط: " + shape(vk).size)
            shape(vk).take(8).forEach { log("    = " + it.take(180)) }
            log("  الزرار بعد الضغط: " + js(w, """(function(){try{var all=document.querySelectorAll('a,button,span,div,li');var best=null,ba=0;
for(var i=0;i<all.length;i++){var e=all[i];var t=(e.innerText||'').replace(/\s+/g,' ').trim();if(!/^1080\s*p?$/i.test(t))continue;var r=e.getBoundingClientRect();if(r.width<20||r.height<12)continue;var a=r.width*r.height;if(best===null||a<ba){best=e;ba=a;}}
return best?((best.outerHTML||'').slice(0,400)):'NONE';}catch(e){return ''}})()""").take(500))
        }

        try { w.loadUrl("about:blank") } catch (_: Throwable) {}
        try { w.destroy() } catch (_: Throwable) {}
    }
}
