package app.reelzkm.panel

import android.content.Context
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

private val WALLJS = """(function(){try{
window.__wallHits=window.__wallHits||[];window.__wallIds=window.__wallIds||[];
window.__wallScan=function(){try{
 var all=document.querySelectorAll('div,section,article,main,aside,center,p,span,h2,h3');
 var best=null,ba=0,bw=0,bh=0;
 for(var i=0;i<all.length;i++){var e=all[i];var tc=(e.textContent||'');if(tc.indexOf('النوافذ المنبثقة مقفولة')<0)continue;
  var r=e.getBoundingClientRect();if(r.height<50||r.width<120)continue;
  var a=r.width*r.height;if(best===null||a<ba){best=e;ba=a;bw=Math.round(r.width);bh=Math.round(r.height);}}
 if(!best)return 0;
 var id=(best.id||'')+'|'+((best.className||'')+'')+'|'+bw+'x'+bh;
 if(window.__wallIds.indexOf(id)>=0)return 0;
 window.__wallIds.push(id);
 var t=new Date();var hh=('0'+t.getHours()).slice(-2)+':'+('0'+t.getMinutes()).slice(-2)+':'+('0'+t.getSeconds()).slice(-2)+'.'+('00'+t.getMilliseconds()).slice(-3);
 window.__wallHits.push(hh+' | '+best.tagName+'#'+(best.id||'')+' '+bw+'x'+bh+' | طول نص الصفحة='+((document.body.innerText||'').replace(/\s+/g,' ').length));
 try{best.style.setProperty('display','none','important');}catch(x){}
 return 1;
}catch(x){return -1}};
if(!window.__wallMo){try{window.__wallMo=new MutationObserver(function(){try{window.__wallScan();}catch(e){}});window.__wallMo.observe(document.documentElement,{childList:true,subtree:true});}catch(e){}}
window.__wallScan();return 'ok';}catch(e){return 'err'}})()"""

private val MEDIAJS = """(function(){try{
var out={};
var re=/https?:\/\/[^\s"'<>\\]+?\.(?:mp4|m3u8|mkv|webm)(?:\?[^\s"'<>\\]*)?/gi;
function add(u,src){try{u=String(u).replace(/\\u002F/g,'/').replace(/\\\//g,'/');if(u.indexOf('//')===0)u='https:'+u;if(!/^https?:/i.test(u))return;if(!/\.(mp4|m3u8|mkv|webm)/i.test(u))return;if(!out[u])out[u]=src;}catch(e){}}
var html=document.documentElement.outerHTML||'';var m;re.lastIndex=0;while((m=re.exec(html))){add(m[0],'html');}
var sc=document.querySelectorAll('script');for(var i=0;i<sc.length;i++){var s=sc[i].textContent||'';if(s.length>500000)continue;var r2=new RegExp(re.source,'gi');while((m=r2.exec(s))){add(m[0],'script');}}
var el=document.querySelectorAll('*');for(var i=0;i<el.length&&i<3000;i++){var at=el[i].attributes;for(var j=0;j<at.length;j++){var v=at[j].value||'';if(v.indexOf('.mp4')<0&&v.indexOf('m3u8')<0)continue;var r3=new RegExp(re.source,'gi');while((m=r3.exec(v))){add(m[0],el[i].tagName+'@'+at[j].name);}}}
var o=[];for(var k in out){o.push(out[k]+' | '+k);}return o.join('\n');}catch(e){return ''}})()"""

private val CLICKABLESJS = """(function(){try{var o=[];var els=document.querySelectorAll('a,button,[onclick],[role=button],input[type=button],input[type=submit],h1,h2,h3,div[class*=btn],span[class*=btn],div[class*=download]');
for(var i=0;i<els.length&&i<60;i++){var e=els[i];var r=e.getBoundingClientRect();if(r.width<8||r.height<8)continue;
var t=((e.innerText||e.textContent||'')+'').replace(/\\s+/g,' ').trim().slice(0,40);
o.push(e.tagName+'#'+(e.id||'')+'.'+((typeof e.className==='string'?e.className:'')+'').slice(0,30)+' | '+Math.round(r.left)+','+Math.round(r.top)+','+Math.round(r.width)+'x'+Math.round(r.height)+' | "'+t+'" | onclick='+((e.getAttribute('onclick')||'-')+'').slice(0,50)+' | href='+((e.getAttribute('href')||'-')+'').slice(0,60));}
return o.join('\n');}catch(e){return ''}})()"""

private val CLICKWATCHJS = """(function(){try{if(window.__cw)return 'already';window.__cw=1;window.__mut=[];
var mo=new MutationObserver(function(ms){try{for(var i=0;i<ms.length;i++){var m=ms[i];
 if(m.addedNodes){for(var j=0;j<m.addedNodes.length&&window.__mut.length<40;j++){var x=m.addedNodes[j];if(x.nodeType===1){window.__mut.push('+'+x.tagName+'#'+(x.id||'')+'.'+((typeof x.className==='string'?x.className:'')+'').slice(0,20)+' "'+((x.innerText||'')+'').replace(/\\s+/g,' ').slice(0,40)+'"');}}}
 if(m.type==='attributes'&&window.__mut.length<40)window.__mut.push('~'+m.attributeName+' على '+m.target.tagName+'#'+(m.target.id||''));}}catch(e){}});
mo.observe(document.documentElement,{childList:true,subtree:true,attributes:true,attributeFilter:['href','disabled','class','style']});
return 'ok';}catch(e){return 'err'}})()"""

private val SNAPJS = """(function(){var t0=(window.performance&&performance.now)?performance.now():Date.now();var o={url:location.href,html:'',text:'',links:[],ms:0};
try{o.html=(document.documentElement.outerHTML||'').slice(0,400000)}catch(e){}
try{o.text=((document.body&&document.body.innerText)||'').slice(0,40000)}catch(e){}
try{var a=document.querySelectorAll('a[href]');for(var i=0;i<a.length&&i<400;i++){var h=a[i].getAttribute('href')||'';var t=((a[i].innerText||a[i].textContent||'')+'').replace(/\\s+/g,' ').trim().slice(0,70);o.links.push(t+' => '+h);}}catch(e){}
var t1=(window.performance&&performance.now)?performance.now():Date.now();o.ms=Math.round((t1-t0)*10)/10;
return JSON.stringify(o);})()"""

private val DISMISSJS = """(function(){try{var out=[];var vw=window.innerWidth,vh=window.innerHeight;
var els=document.querySelectorAll('body *');
for(var i=0;i<els.length;i++){var e=els[i];var cs;try{cs=window.getComputedStyle(e);}catch(x){continue;}
 var p=cs.position;if(p!=='fixed'&&p!=='absolute')continue;
 var r=e.getBoundingClientRect();if(r.width<vw*0.6||r.height<vh*0.5)continue;
 var z=parseInt(cs.zIndex,10);if(!(z>=100))continue;
 var t=((e.innerText||'')+'');
 if(t.indexOf('مشاهدة وتحميل')>=0||t.indexOf('سيتم اظهار')>=0||t.indexOf('الجودات')>=0||e.querySelector('a.downloadbtn')||e.querySelector('.cf-turnstile,iframe[src*="challenges.cloudflare.com"]'))continue;
 var closed=false;
 var cb=e.querySelectorAll('[class*=close],[id*=close],button,a,div,span');
 for(var j=0;j<cb.length&&!closed;j++){var c=cb[j];var ct=((c.innerText||c.textContent||'')+'').trim();var cl=((c.className||'')+'')+(c.id||'');
  if(ct==='x'||ct==='X'||ct==='\u00d7'||ct==='\u2715'||ct.indexOf('إغلاق')>=0||ct.toLowerCase()==='close'||/close/i.test(cl)){try{c.click();closed=true;}catch(x){}}}
 var d=e.tagName+'.'+((e.className||'')+'').slice(0,25)+' z'+z+' '+Math.round(r.width)+'x'+Math.round(r.height);
 var still=false;
 try{var r2=e.getBoundingClientRect();var cs2=window.getComputedStyle(e);still=(cs2.display!=='none'&&r2.width>0);}catch(x){}
 if(!closed||still){try{e.parentNode.removeChild(e);d+=' removed';}catch(x){}}else{d+=' closed';}
 out.push(d);if(out.length>=3)break;}
return out.join(' ## ');}catch(x){return ''}})()"""

val AD_HOSTS = listOf("doubleclick", "googlesyndication", "googleadservices", "adservice", "popads", "popcash", "propeller", "adsterra", "exoclick", "clickadu", "adcash", "onclicka", "trafficjunky", "1xbet", "1xlite", "betwinner", "melbet", "mostbet", "pinup", "adnxs", "taboola", "outbrain", "juicyads", "hilltopads", "richads", "monetag", "admaven", "popunder", "bet365", "linebet", "mintegral", "xbeat", "sfile.sbs", "unity3d", "applovin", "vungle", "ironsrc", "adcolony", "chartboost", "inmobi", "pangle", "bytedance", "tiktokv", "facebook", "fbcdn", "googlevideo", "doubleverify", "moatads", "smaato", "criteo")

class Found(val kind: String, val url: String, val q: Int, val server: String = "")

/** Real Android WebView session: the site's own gate only passes inside a real WebView on the phone. */
class Web(private val ctx: Context, private val log: (String) -> Unit) {
    var wv: WebView? = null
    val hits = ArrayList<String>()
    private var finished: CompletableDeferred<Unit>? = null
    private var consoleSeen = 0

    private val adHosts = AD_HOSTS
    private val okHosts = mutableListOf(
        "cimanow", "cimamix", "freex2line", "redirectingfree", "href.li", "cimanowtv", "cloudflare",
        "jetload", "forafile", "filemoon", "uqload", "ok.ru", "savefile", "savefiles", "reva", "dood",
        "streamtape", "voe", "mixdrop", "mp4upload", "vidhide", "upstream", "upload", "vidsrc",
        "vk.com", "vk.ru", "vkuser", "vkvideo", "userapi.com"
    )
    private val blockedSeen = HashSet<String>()
    @Volatile var allowNav = false
    @Volatile var blockAds = true
    /** حجب مشدد في خطوة «تحميل»: كل طلب مش من دومينات الموقع بيتمنع */
    @Volatile var strictAds = false
    /** عدد النوافذ المسموحة في اللمسة الواحدة: واحدة بس (اللي الموقع بيفتحها) */
    @Volatile var windowBudget = 1
    @Volatile var lastPopupUrl = ""
    private val blockedHosts = HashSet<String>()
    @Volatile var popupsOpened = 0
    @Volatile var popupsClosed = 0
    private val popups = ArrayList<WebView>()

    /** the site's own popup: real window that loads normally (small panel at the bottom), closed after 5s */
    /** end of run: close every ad window the site opened */
    fun closeAllPopups() {
        try { popupDialog?.dismiss() } catch (_: Throwable) {}
        popupDialog = null
        val l = synchronized(popups) { popups.toList().also { popups.clear() } }
        for (pw in l) { try { (pw.parent as? android.view.ViewGroup)?.removeView(pw); pw.stopLoading(); pw.loadUrl("about:blank"); pw.destroy() } catch (_: Throwable) {} }
        if (l.isNotEmpty()) log("قفلت " + l.size + " نافذة إعلان في آخر العملية")
    }

    /** النافذة بتفضل مفتوحة (مش مقفولة) بس بتتحول لخلفية 1x1 — عشان الموقع ميشوفهاش «مقفولة» */
    private fun parkPopup(pw: WebView) {
        try { popupDialog?.dismiss() } catch (_: Throwable) {}
        popupDialog = null
        popupTitle = null
        try {
            val main = wv
            val parent = main?.parent as? android.widget.FrameLayout
            (pw.parent as? android.view.ViewGroup)?.removeView(pw)
            if (parent != null) parent.addView(pw, android.widget.FrameLayout.LayoutParams(1, 1)) else pw.visibility = android.view.View.GONE
        } catch (_: Throwable) {}
        log("النافذة بقت في الخلفية (1x1) ولسه شغالة — مقفلتهاش")
    }

    private fun closePopup(pw: WebView) {
        try { popupDialog?.dismiss() } catch (_: Throwable) {}
        popupDialog = null
        popupTitle = null
        try { (pw.parent as? android.view.ViewGroup)?.removeView(pw) } catch (_: Throwable) {}
        synchronized(popups) { popups.remove(pw) }
        try { pw.stopLoading() } catch (_: Throwable) {}
        try { pw.loadUrl("about:blank") } catch (_: Throwable) {}
        try { pw.destroy() } catch (_: Throwable) {}
    }

    /** نفس اللي كروم بيعمله: نوافذ متعددة، كوكيز طرف تالت، DOM storage، جافاسكريبت كامل، ميديا من غير لمسة، زووم */
    private fun fullSettings(s: WebSettings) {
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.loadsImagesAutomatically = true
        s.blockNetworkImage = false
        s.blockNetworkLoads = false
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.setSupportMultipleWindows(true)
        s.javaScriptCanOpenWindowsAutomatically = true
        s.mediaPlaybackRequiresUserGesture = false
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.textZoom = 100
        s.setNeedInitialFocus(true)
        s.setGeolocationEnabled(false)
        s.setOffscreenPreRaster(true)
        s.allowFileAccess = false
        s.allowContentAccess = true
        try { if (android.os.Build.VERSION.SDK_INT >= 29) s.forceDark = WebSettings.FORCE_DARK_OFF } catch (_: Throwable) {}
    }

    /** قدرات المتصفح الكامل بتتفعّل على الصفحة الخضرا بس */
    fun greenBoost(log: (String) -> Unit) {
        try {
            val w = wv ?: return
            fullSettings(w.settings)
            CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
            w.settings.javaScriptCanOpenWindowsAutomatically = true
            log("الصفحة الخضرا: فعّلت قدرات المتصفح الكامل عليها بس — نوافذ متعددة، كوكيز طرف تالت، DOM storage، جافاسكريبت كامل، ميديا، زووم. مفيش أي حاجة متشالة من الصفحة (كوكيز وتوكن وهيدرز زي ما هي).")
        } catch (_: Throwable) {}
    }


    private var popupDialog: android.app.Dialog? = null
    @Volatile private var popupLoaded = false
    private var popupTitle: android.widget.TextView? = null

    private fun hostOf(u: String): String = try { URL(u.removePrefix("blob:")).host.lowercase() } catch (_: Throwable) { "" }

    /** تركيز و ظهور الصفحة الرئيسية — ده اللي بيقول لنا هل النافذة سحبت التركيز فعلاً */
    private fun logFocus(tag: String) {
        val w = wv ?: return
        try {
            w.evaluateJavascript("(function(){try{return 'hasFocus='+(document.hasFocus()?'true':'false')+' visibility='+document.visibilityState+' hidden='+document.hidden}catch(e){return '?'}})()") { r ->
                log("تركيز الصفحة الرئيسية ($tag): " + (r ?: "?").trim('"'))
            }
        } catch (_: Throwable) {}
    }

    /** نافذة الموقع الحقيقية: نافذة مستقلة (Dialog) بنافذتها وتركيزها، زي تاب جديد في كروم */
    private fun openPopup(resultMsg: android.os.Message?): Boolean {
        return try {
            wv ?: return false
            logFocus("قبل فتح النافذة")
            val pw = WebView(ctx)
            fullSettings(pw.settings)
            try { CookieManager.getInstance().setAcceptThirdPartyCookies(pw, true) } catch (_: Throwable) {}
            pw.webChromeClient = object : WebChromeClient() {
                override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean { log("النافذة طلبت نافذة تانية — بفتحها كمان"); return openPopup(resultMsg) }
            }
            pw.webViewClient = object : WebViewClient() {
                private var said = false
                override fun onPageFinished(v: WebView?, url: String?) { try { popupLoaded = true } catch (_: Throwable) {} }
                override fun onPageStarted(v: WebView?, url: String?, f: android.graphics.Bitmap?) {
                    lastPopupUrl = url ?: ""
                    if (!said) { said = true; log("النافذة بتحمّل: " + hostOf(url ?: "")) }
                    try { popupTitle?.text = hostOf(url ?: "") } catch (_: Throwable) {}
                }
                override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                    val u = req?.url?.toString() ?: ""
                    val sch = u.substringBefore(":").lowercase()
                    if (sch != "http" && sch != "https" && sch != "about" && !u.startsWith("blob:http")) { log("النافذة حاولت تفتح تطبيق/بروتوكول — منعتها: " + u.take(40)); return true }
                    return false
                }
            }
            val dm = ctx.resources.displayMetrics
            val root = android.widget.LinearLayout(ctx)
            root.orientation = android.widget.LinearLayout.VERTICAL
            val bar = android.widget.LinearLayout(ctx)
            bar.orientation = android.widget.LinearLayout.HORIZONTAL
            bar.setBackgroundColor(0xFF202020.toInt())
            bar.setPadding(24, 16, 24, 16)
            val title = android.widget.TextView(ctx)
            title.setTextColor(0xFFEEEEEE.toInt()); title.textSize = 13f; title.text = "نافذة الموقع"
            title.layoutParams = android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            popupTitle = title
            val xb = android.widget.TextView(ctx)
            xb.text = "✕"; xb.setTextColor(0xFFFFFFFF.toInt()); xb.textSize = 18f; xb.setPadding(24, 0, 24, 0)
            xb.setOnClickListener { closePopup(pw) }
            bar.addView(title); bar.addView(xb)
            root.addView(bar, android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT))
            root.addView(pw, android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            val dlg = android.app.Dialog(ctx)
            dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            dlg.setContentView(root)
            dlg.setCanceledOnTouchOutside(false)
            dlg.show()
            try {
                dlg.window?.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, (dm.heightPixels * 0.78).toInt())
                dlg.window?.setGravity(android.view.Gravity.BOTTOM)
            } catch (_: Throwable) {}
            popupDialog = dlg
            synchronized(popups) { popups.add(pw) }
            popupsOpened++
            val t = resultMsg?.obj as? WebView.WebViewTransport
            t?.webView = pw
            resultMsg?.sendToTarget()
            log("النافذة اتفتحت كنافذة مستقلة حقيقية (Dialog بنافذتها وتركيزها) — هقفلها بعد ~1ث من وصولها لرابط")
            val hd = android.os.Handler(android.os.Looper.getMainLooper())
            hd.postDelayed({ logFocus("بعد فتح النافذة 400ms") }, 400)
            hd.postDelayed({ logFocus("بعد فتح النافذة 900ms") }, 900)
            val t0 = System.currentTimeMillis()
            var realSince = 0L
            var closed = false
            popupLoaded = false
            val tick = object : Runnable {
                override fun run() {
                    if (closed) return
                    val el = System.currentTimeMillis() - t0
                    val u = try { pw.url ?: "" } catch (_: Throwable) { "" }
                    val real = u.startsWith("http") || u.startsWith("blob:http")
                    if (real && realSince == 0L) {
                        realSince = System.currentTimeMillis()
                        log("النافذة وصلت لرابط حقيقي بعد " + (el / 1000) + "ث: " + hostOf(u) + " — هستنى صفحتها تخلص تحميل الأول")
                    }
                    val afterReal = if (realSince > 0L) System.currentTimeMillis() - realSince else 0L
                    if ((realSince > 0L && afterReal >= 1200L) || el >= 4000L) {
                        closed = true
                        popupsClosed++
                        val why = if (realSince > 0L) "بعد ~1.2ث من وصول رابط حقيقي (إجمالي " + (el / 1000) + "ث)" else "من غير ما توصل رابط حقيقي خلال " + (el / 1000) + "ث"
                        log("قفلت نافذة الإعلان " + why + " (زي v16)")
                        closePopup(pw)
                        hd.postDelayed({ logFocus("بعد تنزيل النافذة للخلفية") }, 300)
                    } else hd.postDelayed(this, 200)
                }
            }
            hd.postDelayed(tick, 200)
            true
        } catch (_: Throwable) { false }
    }

    fun allow(h: String) { if (h.isNotBlank()) okHosts.add(h.lowercase()) }
    fun isAd(h: String): Boolean = adHosts.any { h.contains(it) }

    /** بحث أعمق: الصفحة الرئيسية وكل iframe من نفس الأصل — أتريبيوتس، نصوص، سكريبتات، ولينكات <a>. قراءة بس */
    suspend fun vkHunt(): String = js("""(function(){try{
var out=[];var seen={};var pat=/(?:https?:)?(?:\/\/)?(?:m\.)?vk\.com\/doc\d+_\d+/g;var bare=/doc\d{5,}_\d{3,}/g;
function add(where,v){v=(v||'').replace(/\s+/g,'');if(!v)return;if(seen[v])return;seen[v]=1;out.push(where+' => '+v.slice(0,180));}
var ds=[['main',document]];
var fr=document.querySelectorAll('iframe');
for(var f=0;f<fr.length;f++){try{var cd=fr[f].contentDocument;if(cd)ds.push(['frame'+f,cd]);}catch(e){}}
for(var n=0;n<ds.length;n++){var tag=ds[n][0];var d=ds[n][1];
try{var h=(d.documentElement&&d.documentElement.outerHTML)||'';var mm=h.match(pat)||[];for(var i=0;i<mm.length&&out.length<24;i++)add(tag+':html',mm[i]);}catch(e){}
try{var aa=d.querySelectorAll('a');for(var j=0;j<aa.length&&out.length<24;j++){var hv='';try{hv=aa[j].getAttribute('href')||'';}catch(e){}if(/vk\.com\/doc|vk\.com\/video/.test(hv)){var tx=((aa[j].innerText||aa[j].textContent||'')+'').replace(/\s+/g,' ').slice(0,20);add(tag+':a['+tx+']',hv);}}}catch(e){}
try{var ss=d.querySelectorAll('script');for(var k=0;k<ss.length&&out.length<24;k++){var t=ss[k].textContent||'';var m2=t.match(pat)||[];for(var k2=0;k2<m2.length&&out.length<24;k2++)add(tag+':script',m2[k2]);}}catch(e){}
try{var all=d.querySelectorAll('*');for(var a2=0;a2<all.length&&out.length<24;a2++){var e=all[a2];var at=e.attributes||{};for(var b=0;b<at.length&&out.length<24;b++){var m3=(at[b].value||'').match(bare)||[];for(var c=0;c<m3.length&&out.length<24;c++)add(tag+':attr:'+at[b].name,'vk.com/'+m3[c]);}}}catch(e){}
}
return out.join('\n');}catch(e){return ''}})()""")

    /** كام iframe في الصفحة وإيه أصلها — عشان نعرف لو قسم الجودات جوه فريم */
    suspend fun frameDump(): String = js("""(function(){try{var o=[];var fr=document.querySelectorAll('iframe');
for(var i=0;i<fr.length&&o.length<8;i++){var s='';try{s=fr[i].getAttribute('src')||'';}catch(e){}var same='?';try{same=fr[i].contentDocument?'نفس الأصل':'أصل تاني'}catch(e){same='أصل تاني'}
var r=null;try{r=fr[i].getBoundingClientRect()}catch(e){}
o.push('frame'+i+' | '+same+' | '+(r?Math.round(r.width)+'x'+Math.round(r.height):'?')+' | '+s.slice(0,100));}
return o.join('\n');}catch(e){return ''}})()""")

    /** نسجّل أي حاجة الموقع بينسخها بنفسه (هوك سلبي، من غير أي لمس) */
    suspend fun installClipWatch(): String = js("""(function(){try{if(window.__clipw)return 'already';window.__clipw=1;window.__clip='';
try{if(navigator.clipboard&&navigator.clipboard.writeText){var w=navigator.clipboard.writeText.bind(navigator.clipboard);navigator.clipboard.writeText=function(t){try{window.__clip=String(t)}catch(e){}return w(t);};}}catch(e){}
try{document.addEventListener('copy',function(){try{window.__clip=String(window.getSelection())}catch(e){}},true);}catch(e){}
return 'ok';}catch(e){return 'err'}})()""")
    suspend fun clipLog(): String = js("(function(){try{return window.__clip||''}catch(e){return ''}})()")

    /** الأيقونة جنب 1080p تحت «الجودات (فائق السرعة)» بالتحديد: عنوان القسم ثم الجودة ثم الأيقونة جنبها */
    suspend fun vkAt1080(): String = js("""(function(){try{
var out=[];
function txt(e){return ((e.innerText||e.textContent||'')+'').replace(/\s+/g,' ').trim();}
function attrs(e){var b='';var at=e.attributes||{};for(var i=0;i<at.length;i++){var n=at[i].name,v=at[i].value||'';if(n==='class'||n==='style')continue;if(v.length>140)v=v.slice(0,140);b+=n+'='+v+' ; ';}return b;}
function hrefOf(e){try{return e.getAttribute('href')||e.getAttribute('data-href')||e.getAttribute('data-clipboard-text')||e.getAttribute('data-copy')||'';}catch(x){return '';}}
var all=document.querySelectorAll('h1,h2,h3,h4,h5,div,span,p,strong,b,a');
var heads=[];
for(var i=0;i<all.length;i++){var t=txt(all[i]);if(t.length<40&&t.indexOf('فائق السرعة')>=0)heads.push(all[i]);}
out.push('عناوين «فائق السرعة»: '+heads.length);
for(var h=0;h<heads.length&&h<2;h++){
var sec=heads[h];for(var up=0;up<4;up++){if(sec.parentElement)sec=sec.parentElement;}
var pills=sec.querySelectorAll('a,button,div,span,li');
var found=null;
for(var p=0;p<pills.length;p++){var pt=txt(pills[p]);if(/1080\s*p/i.test(pt)&&pt.length<12){found=pills[p];break;}}
if(!found){out.push('قسم '+h+': مفيش زرار 1080p');continue;}
out.push('قسم '+h+': اخترت 1080p من «فائق السرعة» | <'+found.tagName+'> | '+attrs(found).slice(0,150));
var cands=[];var inner=found.querySelectorAll('*');
for(var q=0;q<inner.length&&q<6;q++)cands.push(['جوه الزرار',inner[q]]);
if(found.nextElementSibling)cands.push(['جنب الزرار',found.nextElementSibling]);
var par=found.parentElement;
if(par){var ps=par.children;for(var r=0;r<ps.length&&r<6;r++){if(ps[r]!==found)cands.push(['نفس الصف',ps[r]]);}}
var anc=null;try{anc=found.closest('a')}catch(x){}
if(anc&&anc!==found)cands.push(['أبوه a',anc]);
for(var c=0;c<cands.length;c++){var e=cands[c][1];var hv=hrefOf(e);
if(/vk\.com\/(doc|video)/.test(hv)){out.push('✓ '+cands[c][0]+' | <'+e.tagName+'> | '+hv.slice(0,200));return out.join('\n');}
out.push('· '+cands[c][0]+' <'+e.tagName+'> '+attrs(e).slice(0,110));}
}
return out.join('\n');}catch(e){return 'err '+e}})()""")

    /** شكل أيقونة النسخ وكود الـonclick بتاعها — عشان نعرف إزاي الموقع بيبني اللينك */
    suspend fun copyIconDump(): String = js("""(function(){try{var out=[];var all=document.querySelectorAll('a,button,i,span,img,div,svg');
for(var i=0;i<all.length&&out.length<6;i++){var e=all[i];var oc='';try{oc=e.getAttribute('onclick')||'';}catch(x){}
var cl=(e.className||'')+'';var ti='';try{ti=e.getAttribute('title')||'';}catch(x){}
if(!/copy|clipboard|نسخ/i.test(oc+' '+cl+' '+ti))continue;
out.push(e.tagName+' | title='+ti.slice(0,30)+' | onclick='+oc.slice(0,180)+' | class='+cl.slice(0,60));}
return out.join('\n');}catch(e){return ''}})()""")

    /** دوال النسخ العامة في الصفحة (لو اللينك بيتبني جوه دالة) */
    suspend fun copyFnDump(): String = js("""(function(){try{var out=[];for(var k in window){try{if(!/copy|clip|نسخ/i.test(k))continue;var f=window[k];if(typeof f!=='function')continue;out.push(k+': '+String(f).slice(0,240));}catch(e){}}return out.slice(0,6).join('\n');}catch(e){return ''}})()""")

    /** لينكات vk.com/doc اللي في أيقونات النسخ جنب كل جودة، مع أقرب جودة والمجموعة — قراءة من الأتريبيوتس بس، مفيش أي لمس ولا فتح */
    suspend fun vkLinks(): String = js("""(function(){try{var out=[];var els=document.querySelectorAll('a,button,div,span,i,img');
for(var i=0;i<els.length;i++){var e=els[i];var at=e.attributes||{};var bag='';
for(var j=0;j<at.length;j++){bag+=' '+at[j].name+'='+(at[j].value||'');}
if(!/vk\.com\/doc|vk\.com\/video|vk\.cc/.test(bag))continue;
var q='';var p=e;for(var k=0;k<6&&p;k++){p=p.parentElement;if(!p)break;var t=(p.innerText||'').replace(/\s+/g,' ');var m=t.match(/(1080|720|480|360)\s*p/i);if(m){q=m[1];break;}}
var g='';var p2=e;for(var k2=0;k2<10&&p2;k2++){p2=p2.parentElement;if(!p2)break;var t2=(p2.innerText||'');if(t2.indexOf('فائق السرعة')>=0){g='فائق';break;}if(t2.indexOf('عالي السرعة')>=0){g='عالي';break;}if(t2.indexOf('خارج السرعة')>=0){g='خارج';break;}}
var v='';try{v=e.getAttribute('href')||e.getAttribute('data-href')||e.getAttribute('data-clipboard-text')||e.getAttribute('data-copy')||'';}catch(_){}
if(!v){var mm=bag.match(/https?:[^\s"']*vk\.com[^\s"']*/);if(mm)v=mm[0];}
if(!v)continue;out.push(q+'|'+g+'|'+v.replace(/\s+/g,'').slice(0,300));if(out.length>=16)break;}
return out.join('\n');}catch(e){return ''}})()""")


    /** ينزّل الملف نفسه بجلسة الصفحة والـreferer — لأن CDN بيرفض أي طلب من غيرهم (403) */
    fun downloadIt(u: String): String = try {
        val ref = try { url() } catch (_: Throwable) { "" }
        val ck = try { if (ref.isBlank()) "" else (android.webkit.CookieManager.getInstance().getCookie(ref) ?: "") } catch (_: Throwable) { "" }
        val ua = try { wv?.settings?.userAgentString ?: "" } catch (_: Throwable) { "" }
        val name = try { URL(u).path.substringAfterLast("/").ifBlank { "video.mp4" } } catch (_: Throwable) { "video.mp4" }
        val req = android.app.DownloadManager.Request(android.net.Uri.parse(u))
        if (ck.isNotBlank()) req.addRequestHeader("Cookie", ck)
        if (ref.isNotBlank()) req.addRequestHeader("Referer", ref)
        if (ua.isNotBlank()) req.addRequestHeader("User-Agent", ua)
        req.setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        try { req.setTitle(name); req.allowScanningByMediaScanner() } catch (_: Throwable) {}
        val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as android.app.DownloadManager
        val id = dm.enqueue(req)
        "بدأ التنزيل (رقم $id): " + name.take(60) + " — هتلاقيه في تنزيلات الجهاز (Download)"
    } catch (t: Throwable) { "مش قادر أبدأ التنزيل: " + (t.message ?: "").take(80) }
    fun isOk(h: String): Boolean = okHosts.any { h.contains(it) }

    /** remove/close full-viewport fixed overlays (ads). Never touches the countdown, red button, pills or the human check. */
    suspend fun dismissOverlays(): String = js(DISMISSJS)

    fun hit(u: String) { synchronized(hits) { if (!hits.contains(u)) hits.add(u) } }
    fun hitList(): List<String> = synchronized(hits) { hits.toList() }

    fun create(): WebView {
        val w = WebView(ctx)
        val s = w.settings
        fullSettings(s)
        try {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(w, true)
        } catch (_: Throwable) {}
        try {
            log("إعدادات المتصفح الكامل: نوافذ متعددة ✔ — كوكيز طرف تالت ✔ — DOM storage ✔ — جافاسكريبت ✔ — ميديا من غير لمسة ✔ — زووم ✔")
            val pkg = if (android.os.Build.VERSION.SDK_INT >= 26) android.webkit.WebView.getCurrentWebViewPackage() else null
            log("محرّك العرض: " + (pkg?.packageName ?: "?") + " " + (pkg?.versionName ?: "?"))
            val rawUa = s.userAgentString ?: ""
            val cleanUa = rawUa.replace("; wv", "").replace("Version/4.0 ", "").replace("Version/4.0", "").replace("  ", " ").trim()
            if (cleanUa.isNotBlank()) s.userAgentString = cleanUa
            log("سلسلة UA بقت زي كروم عادي على أندرويد (من غير wv ولا Version/4.0) بناءً على طلبه: " + cleanUa.take(170))
        } catch (_: Throwable) {}
        w.setDownloadListener { url, _, _, _, _ ->
            val u = url ?: ""
            if (u.isNotBlank()) { log("رابط تحميل مباشر: " + u.take(110)); hit(u) }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
                if (windowBudget <= 0) { log("حجب نافذة زيادة في خطوة التحميل (المسموح نافذة واحدة بس) — مسموح=" + windowBudget); return true }
                windowBudget--
                log("الموقع طلب نافذة جديدة (لمسة مستخدم=" + isUserGesture + "، dialog=" + isDialog + ") — دي النافذة المسموحة في اللمسة")
                return openPopup(resultMsg)
            }

            override fun onConsoleMessage(m: ConsoleMessage?): Boolean {
                val t = (m?.message() ?: "").take(120)
                if (t.isNotBlank() && consoleSeen < 2) { consoleSeen++; log("console: $t") }
                return true
            }
        }
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                val d = finished
                if (d != null && !d.isCompleted) d.complete(Unit)
            }

            private fun block(u: String): Boolean {
                val sch = u.substringBefore(":").lowercase()
                if (sch == "about" || sch == "javascript") return false
                if (sch != "http" && sch != "https" && !u.startsWith("blob:http")) { log("منعت تحويل لتطبيق/بروتوكول: " + u.take(60)); return true }
                val h = try { URL(u.removePrefix("blob:")).host.lowercase() } catch (_: Throwable) { "" }
                if (h.isNotBlank() && h.contains("jetload")) { log("jetload متوقف بأمر المستخدم — منعت فتحه: " + h); return true }
                if (h.isNotBlank() && isAd(h)) { log("حجب كامل: التاب الرئيسي مش هيروح لإعلان: " + h); return true }
                if (allowNav && h.isNotBlank()) { log("تحويل عادي مسموح مؤقتاً: " + h); return false }
                if (!isOk(h)) { log("حجب كامل: منعت تحويل التاب الرئيسي لـ " + (if (h.isBlank()) u.take(50) else h)); return true }
                return false
            }

            override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean = block(req?.url?.toString() ?: "")

            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(v: WebView?, u: String?): Boolean = block(u ?: "")

            override fun shouldInterceptRequest(view: WebView?, req: WebResourceRequest?): WebResourceResponse? {
                val u = try { req?.url?.toString() ?: "" } catch (_: Throwable) { "" }
                val host = try { req?.url?.host?.lowercase() ?: "" } catch (_: Throwable) { "" }
                if (host.isNotBlank() && (isAd(host) || (strictAds && !isOk(host)))) {
                    if (blockedHosts.add(host) && blockedHosts.size <= 12) log((if (strictAds) "حجب مشدد (خطوة التحميل): " else "حجب طلب إعلان: ") + host)
                    return WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)))
                }
                if (u.isNotBlank()) {
                    val x = u.lowercase()
                    if (x.contains(".mp4") || x.contains("jetload") || x.contains("vkuser") || x.contains("cimanowtv.com/uploads") || x.contains("/api/videos/stream")) hit(u)
                }
                return null
            }
        }
        wv = w
        return w
    }

    /** fresh session: the site may have stored a "popups blocked" flag from an earlier run */
    fun clearSiteData() {
        try {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null); cm.flush()
            android.webkit.WebStorage.getInstance().deleteAllData()
            wv?.clearCache(true); wv?.clearHistory()
            log("مسحت كوكيز وبيانات الموقع المحفوظة (الجدار ممكن يكون متخزن من تجارب قبل كده)")
        } catch (t: Throwable) { log("مسح البيانات فشل: " + (t.message ?: "").take(50)) }
    }

    fun destroy() {
        closeAllPopups()
        val w = wv ?: return
        wv = null
        try { w.stopLoading() } catch (_: Throwable) {}
        try { CookieManager.getInstance().flush() } catch (_: Throwable) {}
        try { w.destroy() } catch (_: Throwable) {}
    }

    private fun dec(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return try { org.json.JSONTokener(raw).nextValue() as? String ?: "" } catch (_: Throwable) { "" }
    }

    suspend fun js(code: String): String = suspendCoroutine { c ->
        try {
            val w = wv
            if (w == null) c.resume("") else w.evaluateJavascript(code) { r -> c.resume(dec(r)) }
        } catch (_: Throwable) { c.resume("") }
    }

    fun url(): String = try { wv?.url ?: "" } catch (_: Throwable) { "" }

    /** Load a page and wait for it to finish plus a settle time. Returns outerHTML. */
    suspend fun load(u: String, settleMs: Long = 3000, maxMs: Long = 40000): String {
        val d = CompletableDeferred<Unit>()
        finished = d
        try { wv?.loadUrl(u) } catch (_: Throwable) {}
        withTimeoutOrNull(maxMs) { d.await() }
        delay(settleMs)
        installWallWatch()
        return js("(function(){try{return document.documentElement.outerHTML}catch(e){return ''}})()")
    }

    suspend fun html(): String = js("(function(){try{return document.documentElement.outerHTML}catch(e){return ''}})()")

    suspend fun back() { try { if (wv?.canGoBack() == true) wv?.goBack() } catch (_: Throwable) {} }

    suspend fun clickText(txt: String): Boolean {
        val q = JSONObject.quote(txt)
        return js("(function(){try{var t=" + q + ";var e=document.querySelectorAll('a,button,[role=button]');" +
            "for(var i=0;i<e.length;i++){var s=((e[i].innerText||e[i].textContent||'')+'').trim();" +
            "if(s.indexOf(t)>=0){e[i].click();return 'ok'}}return ''}catch(x){return ''}})()") == "ok"
    }

    private fun labelJs(labels: List<String>, doClick: Boolean): String {
        val arr = org.json.JSONArray(labels).toString()
        return """(function(){try{var L=__L__;var best=null;var bl=1e9;var bd=null;
function scan(doc){
 var els=doc.querySelectorAll('a,button,div,span,input,p,li,h1,h2,h3,img');
 for(var i=0;i<els.length;i++){var e=els[i];var t=((e.innerText||e.value||e.alt||e.textContent||'')+'').replace(/\s+/g,' ').trim();
  if(!t||t.length>60)continue;var ok=false;for(var j=0;j<L.length;j++){if(t.indexOf(L[j])>=0)ok=true;}if(!ok)continue;
  var r=e.getBoundingClientRect();if(r.width<2||r.height<2)continue;
  if(t.length<=bl){bl=t.length;best=e;bd=doc;}}
 var fr=doc.querySelectorAll('iframe');
 for(var k=0;k<fr.length;k++){try{var d=fr[k].contentDocument;if(d)scan(d);}catch(x){}}
}
scan(document);
if(!best)return '';
try{var cl=best.closest?best.closest('a,button,[role=button],input[type=button],input[type=submit]'):null;if(cl)best=cl;}catch(e){}
var tx=((best.innerText||best.value||best.alt||best.textContent||'')+'').replace(/\s+/g,' ').trim();
try{best.scrollIntoView({block:'center'});}catch(e){}
var r=best.getBoundingClientRect();
var cov='free';
try{var top=bd.elementFromPoint(r.left+r.width/2,r.top+r.height/2);
 if(top&&top!==best&&!best.contains(top)&&!top.contains(best)){cov='covered by '+top.tagName+'.'+((top.className||'')+'').slice(0,30)+'#'+(top.id||'');
  }}catch(e){}
var ext='';try{if(best.tagName==='A'){var hh=best.getAttribute('href')||'';if(hh.indexOf('http')===0){var uh=new URL(hh).host;if(uh!==location.host&&!/forafile|jetload|vk\\.|vkuser|cimanow|freex2line|filemoon|uqload/i.test(uh))ext=' || external-A '+uh;}}}catch(e){}
if(ext)cov='external';
if(__CLICK__&&cov==='free'){best.click();}
return best.tagName+':'+tx+' || rect '+Math.round(r.left)+','+Math.round(r.top)+','+Math.round(r.width)+'x'+Math.round(r.height)+' || '+cov+ext+' || href '+(best.getAttribute('href')||'-').slice(0,90)+' target '+(best.getAttribute('target')||'-')+' onclick '+((best.getAttribute('onclick')||'-')+'').slice(0,60)+' || css-view '+window.innerWidth+'x'+window.innerHeight+' dpr '+window.devicePixelRatio+' @'+(r.left+r.width/2-(window.visualViewport?window.visualViewport.offsetLeft:0))+','+(r.top+r.height/2-(window.visualViewport?window.visualViewport.offsetTop:0))+','+(window.visualViewport?window.visualViewport.width:window.innerWidth);
}catch(x){return ''}})()""".replace("__L__", arr).replace("__CLICK__", if (doClick) "true" else "false")
    }

    /** JS click on the smallest matching element (climbs to the nearest a/button) */
    suspend fun clickLabel(labels: List<String>): String = js(labelJs(labels, true)).substringBefore(" @")

    /** real touch: find the element, then dispatch DOWN/UP MotionEvents at its centre through the WebView */
    suspend fun tapLabel(labels: List<String>): String = tapResult(js(labelJs(labels, false)))

    /** top tab «تحميل»: exact short text, small rect, highest on the page; real touch */
    /** an ad video/overlay with a visible close control: tap that control (real touch) after logging what it is */
    suspend fun tapAdClose(): String {
        val cj = """(function(){try{var best=null;var els=document.querySelectorAll('a,button,div,span');
for(var i=0;i<els.length;i++){var e=els[i];var t=((e.innerText||e.textContent||'')+'').replace(/\s+/g,' ').trim();
 var al=((e.getAttribute('aria-label')||'')+' '+(e.getAttribute('title')||'')+' '+(typeof e.className==='string'?e.className:'')).toLowerCase();var hasc=(al.indexOf('close')>=0||al.indexOf('إغلاق')>=0);var isc=(t==='إغلاق'||t==='اغلاق'||t==='Close'||t==='close'||t==='\u00d7'||t==='x'||t==='X'||t==='\u2715'||t==='\u2716'||t==='\u2a2f'||(t.length<3&&hasc));if(!isc)continue;
 var r=e.getBoundingClientRect();if(r.width<8||r.height<8||r.width>160||r.height>80)continue;
 var host=e.parentElement,ctx='';for(var up=0;up<6&&host;up++){var v=host.querySelector('video,iframe');if(v){ctx=v.tagName+' '+((v.currentSrc||v.src||'')+'').slice(0,60);break;}host=host.parentElement;}
 if(!ctx)continue;best=e;best.setAttribute('data-ctx',ctx);break;}
if(!best)return '';
try{best.scrollIntoView({block:'center'});}catch(x){}
var r=best.getBoundingClientRect();
return best.tagName+':'+((best.innerText||'')+'').trim()+' || rect '+Math.round(r.left)+','+Math.round(r.top)+','+Math.round(r.width)+'x'+Math.round(r.height)+' || free || over '+best.getAttribute('data-ctx')+' @'+(r.left+r.width/2-(window.visualViewport?window.visualViewport.offsetLeft:0))+','+(r.top+r.height/2-(window.visualViewport?window.visualViewport.offsetTop:0))+','+(window.visualViewport?window.visualViewport.width:window.innerWidth);}catch(x){return ''}})()"""
        return tapResult(js(cj))
    }

    suspend fun tapTopTab(onBeforeTouch: suspend (String) -> Unit = {}): String {
        val tabJs = """(function(){try{window.__snapJ=__SNAP__;}catch(e){}window.scrollTo(0,0);var best=null,by=1e9;
var els=document.querySelectorAll('a,button,div,span,li,p');
for(var i=0;i<els.length;i++){var e=els[i];var t=((e.innerText||e.textContent||'')+'').replace(/\s+/g,' ').trim();
 if(t!=='تحميل'&&t!=='التحميل'&&t!=='تنزيل')continue;
 var r=e.getBoundingClientRect();if(r.width<8||r.height<8||r.width>260||r.height>90)continue;
 var ay=r.top+window.pageYOffset;if(ay<by-1||(Math.abs(ay-by)<=1&&best&&r.width*r.height<best.getBoundingClientRect().width*best.getBoundingClientRect().height)){by=ay;best=e;}}
if(!best)return '';
try{var cl=best.closest('a,button,[role=button],li');if(cl){var cr=cl.getBoundingClientRect();if(cr.width<300&&cr.height<100)best=cl;}}catch(e){}
try{best.scrollIntoView({block:'center'});}catch(e){}
var r=best.getBoundingClientRect();var cov='free';
try{var tp=document.elementFromPoint(r.left+r.width/2,r.top+r.height/2);
 if(tp&&tp!==best&&!best.contains(tp)&&!tp.contains(best)){cov='covered by '+tp.tagName+'.'+((tp.className||'')+'').slice(0,30);try{tp.style.pointerEvents='none';}catch(e){}}}catch(e){}
return best.tagName+':'+((best.innerText||'')+'').trim().slice(0,20)+' || rect '+Math.round(r.left)+','+Math.round(r.top)+','+Math.round(r.width)+'x'+Math.round(r.height)+' || absY '+Math.round(by)+' || '+cov+' @'+(r.left+r.width/2-(window.visualViewport?window.visualViewport.offsetLeft:0))+','+(r.top+r.height/2-(window.visualViewport?window.visualViewport.offsetTop:0))+','+(window.visualViewport?window.visualViewport.width:window.innerWidth);
}catch(x){return ''}})()"""
        val loc = js(tabJs.replace("__SNAP__", SNAPJS))
        if (loc.isNotBlank()) onBeforeTouch(readSnap())
        return tapResult(loc)
    }

    /** عدّادات: كام <a> وفيهم كام vk، وكام shadow root وكام iframe */
    suspend fun vkCounts(): String = js("""(function(){try{
var a=document.querySelectorAll('a');var n=0;var sample=[];
for(var i=0;i<a.length;i++){var h='';try{h=a[i].getAttribute('href')||''}catch(e){}if(h.indexOf('vk.com')>=0||h.indexOf('doc')>=0){n++;if(sample.length<3)sample.push(h.slice(0,80));}}
var sh=0;try{var al=document.querySelectorAll('*');for(var k=0;k<al.length;k++){if(al[k].shadowRoot)sh++;}}catch(e){}
var fr=document.querySelectorAll('iframe');var same=0;for(var f=0;f<fr.length;f++){try{if(fr[f].contentDocument)same++;}catch(e){}}
return 'anchors='+a.length+' | فيها vk/doc='+n+' | shadowRoots='+sh+' | iframes='+fr.length+' (نفس الأصل '+same+') | '+document.readyState+(sample.length?(' | أمثلة: '+sample.join(' , ')):'');
}catch(e){return 'err '+e}})()""")

    /** لكل مجموعة جودات: زرار 1080p، وكل عنصر جوّاه وكل <a> جوّاه بالـhref بتاعه — إثبات فين الـvk */
    suspend fun pillDeepDump(): String = js("""(function(){try{
var out=[];
function txt(e){return ((e.innerText||e.textContent||'')+'').replace(/\s+/g,' ').trim()}
function cls(e){return ((typeof e.className==='string'?e.className:'')+'')}
function hr(e){try{return e.getAttribute('href')||'-'}catch(x){return '-'}}
var groups=['فائق السرعة','عالي السرعة','خارج السرعة'];
for(var gi=0;gi<groups.length;gi++){
var heads=document.querySelectorAll('h1,h2,h3,h4,h5,div,span,p,strong,b,a');var head=null;
for(var i=0;i<heads.length;i++){var t=txt(heads[i]);if(t.length<40&&t.indexOf(groups[gi])>=0){head=heads[i];break;}}
if(!head){out.push(groups[gi]+': مفيش عنوان');continue;}
var sec=head;for(var up=0;up<4;up++){if(sec.parentElement)sec=sec.parentElement;}
var els=sec.querySelectorAll('a,button,div,span,li');var pill=null;var ba=1e18;
for(var p=0;p<els.length;p++){var e=els[p];if(txt(e).indexOf('1080p')<0)continue;var r=e.getBoundingClientRect();if(r.width<30||r.height<16||r.width>340||r.height>140)continue;var a=r.width*r.height;if(a<ba){ba=a;pill=e;}}
if(!pill){out.push(groups[gi]+': مفيش زرار 1080p');continue;}
out.push(groups[gi]+': <'+pill.tagName+'.'+cls(pill).slice(0,20)+'> href='+hr(pill).slice(0,70)+' rect '+Math.round(pill.getBoundingClientRect().width)+'x'+Math.round(pill.getBoundingClientRect().height));
var ch=pill.querySelectorAll('*');
for(var c=0;c<ch.length&&c<10;c++){var ce=ch[c];var cr=ce.getBoundingClientRect();
out.push('  · <'+ce.tagName+'.'+cls(ce).slice(0,18)+'> href='+hr(ce).slice(0,60)+' | "'+txt(ce).slice(0,12)+'" | '+Math.round(cr.width)+'x'+Math.round(cr.height)+' @'+Math.round(cr.left-pill.getBoundingClientRect().left));}
var as=pill.querySelectorAll('a');
for(var q=0;q<as.length&&q<5;q++){out.push('  a: href='+hr(as[q]).slice(0,80));}
}
return out.join('\n');}catch(e){return 'err '+e}})()""")

    /** دوسة على أيقونة النسخ جنب 1080p تحت «الجودات (فائق السرعة)» — بندوّر على أي عنصر نسخ جنب الزرار، ونسجّل كل مرشّح */
    suspend fun longPressCopyIcon(): String {
        val j = """(function(){try{
var txt=function(e){return ((e.innerText||e.textContent||'')+'').replace(/\s+/g,' ').trim()};
var cls=function(e){return ((typeof e.className==='string'?e.className:'')+'')};
var all=document.querySelectorAll('h1,h2,h3,h4,h5,div,span,p,strong,b,a');
var head=null;for(var i=0;i<all.length;i++){var t=txt(all[i]);if(t.length<40&&t.indexOf('فائق السرعة')>=0){head=all[i];break;}}
var sec=head||document.body;if(head){for(var up=0;up<4;up++){if(sec.parentElement)sec=sec.parentElement;}}
var els=sec.querySelectorAll('a,button,div,span,li');var pill=null;var bestA=1e18;
for(var p2=0;p2<els.length;p2++){var e=els[p2];var pt=txt(e);if(pt.indexOf('1080p')<0)continue;var r=e.getBoundingClientRect();if(r.width<30||r.height<16||r.width>340||r.height>140)continue;var a=r.width*r.height;if(a<bestA){bestA=a;pill=e;}}
if(!pill)return 'NOPILL';
try{pill.scrollIntoView({block:'center'});}catch(e){}
var pr=pill.getBoundingClientRect();
var cands=[];var every=document.querySelectorAll('*');
for(var k=0;k<every.length;k++){var c=every[k];var sig=cls(c)+' '+(function(){try{return (c.getAttribute('title')||'')}catch(x){return ''}})()+' '+(function(){try{return (c.getAttribute('onclick')||'')}catch(x){return ''}})();
if(!/copy|copyright|clipboard|نسخ/i.test(sig))continue;
var cr=c.getBoundingClientRect();if(cr.width<6||cr.height<6)continue;
var dx=Math.max(pr.left-cr.right,cr.left-pr.right);if(dx<0)dx=0;
var dy=Math.abs((cr.top+cr.height/2)-(pr.top+pr.height/2));
cands.push([dx+dy,c,cr]);}
cands.sort(function(a,b){return a[0]-b[0];});
var info='';for(var m=0;m<cands.length&&m<5;m++){var c2=cands[m];info+=c2[1].tagName+'.'+cls(c2[1]).slice(0,24)+' rect '+Math.round(c2[2].left)+','+Math.round(c2[2].top)+','+Math.round(c2[2].width)+'x'+Math.round(c2[2].height)+' | ';}
var tx,ty,tag;
if(cands.length&&cands[0][0]<300){var cr2=cands[0][2];tx=cr2.left+cr2.width/2;ty=cr2.top+cr2.height/2;tag=cands[0][1].tagName+'.'+cls(cands[0][1]).slice(0,24);}
else{tx=pr.right-16;ty=pr.top+pr.height/2;tag='نقطة-جوّه-الزرار-يمين';}
window.__px=tx;window.__py=ty;
var el=null;try{el=document.elementFromPoint(tx,ty)}catch(e){}
window.__iconInfo=info+' || تحت النقطة: '+(el?el.tagName+'.'+cls(el).slice(0,24):'?')+' || الزرار: '+((pill.outerHTML||'')+'').slice(0,140);
return tag+' || rect '+Math.round(pr.left)+','+Math.round(pr.top)+','+Math.round(pr.width)+'x'+Math.round(pr.height)+' || free || over - @'+(tx-(window.visualViewport?window.visualViewport.offsetLeft:0))+','+(ty-(window.visualViewport?window.visualViewport.offsetTop:0))+','+(window.visualViewport?window.visualViewport.width:window.innerWidth);
}catch(x){return 'ERR '+x}})()"""
        val loc = js(j)
        val info = js("(function(){try{return window.__iconInfo||''}catch(e){return ''}})()")
        if (info.isNotBlank()) log("مرشّحي أيقونة النسخ: " + info.take(520))
        if (loc.isBlank() || loc.startsWith("NOPILL") || loc.startsWith("ERR")) { log("الأيقونة: " + loc.take(80)); return "" }
        return tapResult(loc, 900L)
    }

    /** كل العناصر اللي تحت نقطة الضغط (مكدّس كامل) بالـhref والـtitle بتاع كل واحد */
    suspend fun pointStack(): String = js("""(function(){try{var x=window.__px||0,y=window.__py||0;
var a=document.elementsFromPoint(x,y)||[];var o=[];
for(var i=0;i<a.length&&i<8;i++){var e=a[i];var h='';try{h=e.getAttribute('href')||''}catch(z){}var ti='';try{ti=e.getAttribute('title')||''}catch(z){}
o.push(e.tagName+'.'+((typeof e.className==='string'?e.className:'')+'').slice(0,18)+' | href='+h.slice(0,90)+' | title='+ti.slice(0,40));}
return o.join('\n');}catch(e){return ''}})()""")

    /** اللي الـWebView شايفه تحت آخر لمسة: النوع والرابط */
    fun hitUnder(): String = try {
        val hr = wv?.hitTestResult
        if (hr == null) "" else (hr.type.toString() + " | " + (hr.extra ?: ""))
    } catch (_: Throwable) { "" }

    /** نص الحافظة الحالي (لو الموقع أو القائمة نسخت حاجة) */
    fun clipText(): String = try {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        (cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString() ?: "").trim()
    } catch (_: Throwable) { "" }

    /** أول خانة فوق في الصفحة اللي شكلها جودة/تحميل — بلمسة حقيقية */
    suspend fun tapTopCell(): String {
        val j = """(function(){try{var best=null,bt=1e9;
var els=document.querySelectorAll('a,button,li,div,span,td,tr');
for(var i=0;i<els.length;i++){var e=els[i];var t=((e.innerText||'')+'').replace(/\\s+/g,' ').trim();
 var h=(e.getAttribute&&(e.getAttribute('href')||''))||'';var s=(t+' '+h).toLowerCase();
 if(!/1080|720|480|360|download|تحميل|mp4/.test(s))continue;
 var r=e.getBoundingClientRect();if(r.width<40||r.height<16)continue;
 var top=r.top+window.pageYOffset;if(top<bt-1){bt=top;best=e;}}
if(!best)return '';
try{best.scrollIntoView({block:'center'});}catch(e){}
var r=best.getBoundingClientRect();
return best.tagName+'.'+((typeof best.className==='string'?best.className:'')+'').slice(0,25)+' || "'+((best.innerText||'')+'').replace(/\\s+/g,' ').trim().slice(0,40)+'" || absY '+Math.round(bt)+' @'+(r.left+r.width/2-(window.visualViewport?window.visualViewport.offsetLeft:0))+','+(r.top+r.height/2-(window.visualViewport?window.visualViewport.offsetTop:0))+','+(window.visualViewport?window.visualViewport.width:window.innerWidth);
}catch(x){return ''}})()"""
        return tapResult(js(j))
    }

    /** كل لينك ميديا مباشر في الصفحة نفسها: من الـ html، من السكريبتات، ومن أي أتريبيوت (data-* / onclick) */
    suspend fun mediaDump(): String = js(MEDIAJS)

    /** زرار التحميل الحقيقي: العنصر اللي id/class بتاعه بيقول download/btn/dl — بيتقرا من الصفحة نفسها */
    suspend fun tapDownloadish(): String {
        val js2 = """(function(){try{var best=null,ba=0;
var els=document.querySelectorAll('a,button,div,span,li,input');
for(var i=0;i<els.length;i++){var e=els[i];var s=((e.id||'')+' '+((typeof e.className==='string'?e.className:'')+'')).toLowerCase();
 if(!/download|btn|getlink|dl-|ready|submit/.test(s))continue;
 var r=e.getBoundingClientRect();if(r.width<20||r.height<12)continue;
 var a=r.width*r.height;if(best===null||a<ba){best=e;ba=a;}}
if(!best)return '';
try{best.scrollIntoView({block:'center'});}catch(e){}
var r=best.getBoundingClientRect();
return best.tagName+'#'+(best.id||'')+'.'+((typeof best.className==='string'?best.className:'')+'').slice(0,30)+' || "'+((best.innerText||'')+'').replace(/\\s+/g,' ').trim().slice(0,40)+'" || '+Math.round(r.width)+'x'+Math.round(r.height)+' @'+(r.left+r.width/2-(window.visualViewport?window.visualViewport.offsetLeft:0))+','+(r.top+r.height/2-(window.visualViewport?window.visualViewport.offsetTop:0))+','+(window.visualViewport?window.visualViewport.width:window.innerWidth);
}catch(x){return ''}})()"""
        return tapResult(js(js2))
    }

    /** كل حاجة قابلة للضغط في الصفحة بعنوانها وهندستها — عشان نعرف الزرار الحقيقي مش بالاسم بس */
    suspend fun clickables(): String = js(CLICKABLESJS)

    /** نسجّل اللي الكليك عملّه فعلاً: أي نود اتضاف، أي أتريبيوت اتغير */
    suspend fun installClickWatch(): String = js(CLICKWATCHJS)
    suspend fun clickLog(): String = js("(function(){try{return (window.__mut||[]).join(' ⏎ ')}catch(e){return ''}})()")

    /** نسجّل رأي الموقع في نافذته: window.open بترجع إيه وclosed بتبقى إيه بعد كام مللي (قراءة بس) */
    suspend fun installOpenWatch(): String = js("""(function(){try{if(window.__opw)return 'already';window.__opw=1;window.__op=[];
var o=window.open;window.open=function(){var w=null;try{w=o.apply(window,arguments);}catch(e){window.__op.push('open threw '+e);return null;}
var t0=Date.now();function chk(){try{var c='?';try{c=w?String(w.closed):'null';}catch(e){c='err';}
window.__op.push(Math.round((Date.now()-t0)/100)/10+'ث closed='+c);}catch(e){}}
[100,300,600,1200,2500,4000,6000].forEach(function(d){setTimeout(chk,d);});
return w;};return 'ok';}catch(e){return 'err'}})()""")
    suspend fun openLog(): String = js("(function(){try{return (window.__op||[]).join(' | ')}catch(e){return ''}})()")

    /** حساسات الجهاز الحقيقية: بنقول بس إيه اللي الصفحة شايفاه (مفيش أي قراءة مزيفة) */
    suspend fun sensorReport(): String = js("""(function(){try{var o=[];
o.push('لمس='+(('ontouchstart' in window)?'نعم':'لأ')+' maxTouchPoints='+(navigator.maxTouchPoints||0));
o.push('DeviceMotionEvent='+(('DeviceMotionEvent' in window)?'موجود':'مش موجود'));
o.push('DeviceOrientationEvent='+(('DeviceOrientationEvent' in window)?'موجود':'مش موجود'));
o.push('حركة='+(('ondevicemotion' in window)?'نعم':'لأ')+' ميل='+(('ondeviceorientation' in window)?'نعم':'لأ'));
o.push('أنوية='+(navigator.hardwareConcurrency||'?'));
o.push('شاشة='+screen.width+'x'+screen.height+' dpr='+(window.devicePixelRatio||1));
try{o.push('قوة اللمس='+((typeof Touch!=='undefined'&&Touch.prototype&&('force' in Touch.prototype))?'مدعومة':'مش مدعومة'));}catch(e){}
return o.join(' | ');}catch(e){return ''}})()""")

    /** كل زرار جودة في الصفحة الخضرا: الأتريبيوتس بتاعته (href/value/data-*) ونصه — من غير أي لمس */
    suspend fun greenButtons(): String = js("""(function(){try{var o=[];
var els=document.querySelectorAll('a,button,input,div,span,li');
for(var i=0;i<els.length&&o.length<12;i++){var e=els[i];
var t=((e.innerText||e.textContent||'')+'').replace(/\s+/g,' ').trim();
var at=e.attributes||{};var bag='';
for(var j=0;j<at.length;j++){var n=at[j].name,v=at[j].value||'';if(n==='class'||n==='style')continue;if(v.length>200)v=v.slice(0,200);bag+=n+'='+v+' ; ';}
var s=(t+' '+bag).toLowerCase();
if(!/1080|720|480|360|mp4|m3u8|تحميل|download/.test(s))continue;
o.push(e.tagName+' | "'+t.slice(0,40)+'" | '+bag.slice(0,220));}
return o.join('\n');}catch(e){return ''}})()""")

    /** مراقب الجدار: يسجّل كل ظهور بوقته ويخفي العنصر بصرياً (اللوج بيفضل يقول الحقيقة) */
    suspend fun installWallWatch(): String = js(WALLJS)
    suspend fun wallCount(): Int = (js("(function(){try{return (window.__wallHits?window.__wallHits.length:0)+''}catch(e){return '0'}})()").toIntOrNull() ?: 0)
    suspend fun wallLast(): String = js("(function(){try{var h=window.__wallHits||[];return h.length?h[h.length-1]:''}catch(e){return ''}})()")

    /** لقطة فورية للصفحة الحالية (بتتنفذ وتترجع في نفس النداء) */
    suspend fun snapNow(): String = js(SNAPJS)

    /** اللقطة اللي اتاخدت في نفس لحظة لمسة «تحميل» (قبل أي سكريبت يقص أي حاجة) */
    suspend fun readSnap(): String = js("(function(){try{return window.__snapJ||''}catch(e){return ''}})()")

    /** read-only instrumentation: records who removes/replaces big chunks of the page (no blocking, no change of behaviour) */
    suspend fun installHook(): String = js("""(function(){try{if(window.__rzh)return 'already';window.__rzh=1;window.__rz=[];
function rec(k,n){try{var big=false;var t=String(n&&n.nodeName);if(n&&n.nodeType===1){t=n.tagName+'#'+(n.id||'')+'.'+((n.className||'')+'').slice(0,30);big=((n.innerText||'').length>200)||n===document.body||n===document.documentElement;}if(!big)return;
var st=(new Error().stack||'').split('\n').slice(2,5).join(' <- ');window.__rz.push(k+' '+t+' @'+st.slice(0,230));}catch(e){}}
var rc=Node.prototype.removeChild;Node.prototype.removeChild=function(c){rec('removeChild',c);return rc.apply(this,arguments);};
var rp=Node.prototype.replaceChild;Node.prototype.replaceChild=function(n,o){rec('replaceChild',o);return rp.apply(this,arguments);};
var er=Element.prototype.remove;Element.prototype.remove=function(){rec('remove',this);return er.apply(this,arguments);};
try{var d=Object.getOwnPropertyDescriptor(Element.prototype,'innerHTML');Object.defineProperty(Element.prototype,'innerHTML',{get:d.get,set:function(v){if(this===document.body||this===document.documentElement||((this.innerText||'').length>200))rec('innerHTML=',this);return d.set.call(this,v);},configurable:true});}catch(e){}
var dw=document.write;document.write=function(){rec('document.write',document.body);return dw.apply(document,arguments);};
var ob=new MutationObserver(function(ms){for(var i=0;i<ms.length;i++){var m=ms[i];if(m.removedNodes&&m.removedNodes.length&&m.target===document.body)window.__rz.push('body-child-removed x'+m.removedNodes.length+' first='+(m.removedNodes[0].nodeName||'')+'#'+(m.removedNodes[0].id||''));}});
try{ob.observe(document.body,{childList:true});}catch(e){}
return 'ok';}catch(e){return 'err '+e}})()""")

    suspend fun pillDump(): String = js("""(function(){try{var qs=['1080p','720p','480p','360p'];var els=document.querySelectorAll('a,button,div,span,li,label,p');var o=[];
function nt(e){return ((e.innerText||e.textContent||'')+'').replace(/\s+/g,' ').trim();}
var heads=[];for(var h=0;h<els.length;h++){var ht=nt(els[h]);if(ht.indexOf('الجودات')===0&&ht.length<50){var hr=els[h].getBoundingClientRect();var dd=false;for(var c=0;c<els[h].children.length;c++){if(nt(els[h].children[c])===ht)dd=true;}if(!dd)heads.push([hr.top+window.pageYOffset,ht]);}}
for(var i=0;i<els.length;i++){var e=els[i];var t=nt(e);if(!t||t.length>40)continue;var q='';for(var j=0;j<qs.length;j++){if(t.indexOf(qs[j])===0)q=qs[j];}if(!q)continue;
 var dup=false;for(var c=0;c<e.children.length;c++){if(nt(e.children[c])===t){dup=true;break;}}if(dup)continue;
 var r=e.getBoundingClientRect();if(r.width<2||r.height<2)continue;
 var ay=r.top+window.pageYOffset;var gn='';for(var k=0;k<heads.length;k++){if(heads[k][0]<=ay)gn=heads[k][1];}
 var sz=t.replace(q,'').trim().slice(0,18);if(!sz){try{sz=nt(e.parentElement).replace(t,'').trim().slice(0,18);}catch(x){}}
 var oh=(e.outerHTML||'');var ic=/rocket/i.test(oh)?'rocket':(/cloud/i.test(oh)?'cloud':'?');
 e.setAttribute('data-rzp',''+o.length);
 o.push(o.length+'|'+q+'|'+e.tagName+'|'+Math.round(r.left)+','+Math.round(ay)+','+Math.round(r.width)+'x'+Math.round(r.height)+'|'+gn+'|'+sz+'|'+ic+'|'+oh.replace(/\s+/g,' ').slice(0,170));}
return o.join('\n');}catch(x){return ''}})()""")

    suspend fun sectionHtml(): String = js("""(function(){try{var p=document.querySelector('[data-rzp="0"]');if(!p)return '';var g=p;for(var up=0;up<8&&g.parentElement;up++){g=g.parentElement;var t=(g.innerText||'');if(t.split('الجودات').length>=3)break;}return (g.outerHTML||'').replace(/\s+/g,' ').slice(0,900);}catch(x){return ''}})()""")

    suspend fun tapPill(i: Int): String = tapResult(js("""(function(){try{var e=document.querySelector('[data-rzp="$i"]');if(!e)return '';
try{e.scrollIntoView({block:'center'});}catch(x){}
var r=e.getBoundingClientRect();var cov='free';
try{var tp=document.elementFromPoint(r.left+r.width/2,r.top+r.height/2);if(tp&&tp!==e&&!e.contains(tp)&&!tp.contains(e)){cov='covered by '+tp.tagName;try{tp.style.pointerEvents='none';}catch(x){}}}catch(x){}
return e.tagName+':'+((e.innerText||'')+'').trim().slice(0,16)+' || rect '+Math.round(r.left)+','+Math.round(r.top)+','+Math.round(r.width)+'x'+Math.round(r.height)+' || '+cov+' @'+(r.left+r.width/2-(window.visualViewport?window.visualViewport.offsetLeft:0))+','+(r.top+r.height/2-(window.visualViewport?window.visualViewport.offsetTop:0))+','+(window.visualViewport?window.visualViewport.width:window.innerWidth);}catch(x){return ''}})()"""))

    /** server button inside the download section only: climb from a quality pill, exact text match */
    suspend fun tapServer(name: String): String = tapResult(js("""(function(){try{var want=${JSONObject.quote(name)}.toLowerCase();
function nt(e){return ((e.innerText||e.textContent||'')+'').replace(/\s+/g,' ').trim().toLowerCase();}
var p=document.querySelector('[data-rzp="0"]');if(!p)return '';var g=p,best=null;
for(var up=0;up<10&&g&&!best;up++){g=g.parentElement;if(!g)break;var ds=g.querySelectorAll('a,button,div,span,li,label');
 for(var i=0;i<ds.length;i++){var d=ds[i];if(nt(d)!==want)continue;var r=d.getBoundingClientRect();if(r.width<8||r.height<8||r.width>300)continue;best=d;break;}}
if(!best)return '';
try{best.scrollIntoView({block:'center'});}catch(x){}
var r=best.getBoundingClientRect();
return best.tagName+':'+nt(best).slice(0,20)+' || rect '+Math.round(r.left)+','+Math.round(r.top)+','+Math.round(r.width)+'x'+Math.round(r.height)+' || href '+(best.getAttribute('href')||'-')+' @'+(r.left+r.width/2-(window.visualViewport?window.visualViewport.offsetLeft:0))+','+(r.top+r.height/2-(window.visualViewport?window.visualViewport.offsetTop:0))+','+(window.visualViewport?window.visualViewport.width:window.innerWidth);}catch(x){return ''}})()"""))

    private suspend fun tapResult(r: String, holdMs: Long = 0L): String {
        if (r.isBlank()) return ""
        if (r.contains("|| covered by") || r.contains("|| external")) return r.substringBefore(" @") + " — ما لمستش (مغطّى أو رابط خارجي)"
        val pos = r.substringAfter(" @", "")
        val p = pos.split(",")
        val cx = p.getOrNull(0)?.toDoubleOrNull()
        val cy = p.getOrNull(1)?.toDoubleOrNull()
        val iw = p.getOrNull(2)?.toDoubleOrNull()
        val w = wv
        var tapped = false
        if (cx != null && cy != null && iw != null && iw > 0 && w != null && w.width > 0) {
            val sc = w.width.toDouble() / iw
            if (cy * sc < 0 || cy * sc >= w.height) return r.substringBefore(" @") + " || خارج الشاشة y=" + Math.round(cy * sc) + " view " + w.width + "x" + w.height + " — ما لمستش"
            val cxs = Math.min(Math.max(cx * sc, 8.0), w.width - 8.0)
            if (Math.abs(cxs - cx * sc) > 1) log("اللمسة x اتعدلت من " + Math.round(cx * sc) + " لـ " + Math.round(cxs) + " (الزرار طالع برا الشاشة يمين/شمال)")
            tapped = tapAt(w, cxs.toFloat(), (cy * sc).toFloat(), holdMs)
            return r.substringBefore(" @") + " || tap@" + Math.round(cx * sc) + "," + Math.round(cy * sc) + " view-px " + w.width + "x" + w.height + (if (tapped) "" else " (tap failed)")
        }
        return r.substringBefore(" @") + " || no tap coords"
    }

    private suspend fun tapAt(w: WebView, x: Float, y: Float, holdMs: Long = 0L): Boolean {
        return try {
            val t = android.os.SystemClock.uptimeMillis()
            val d = android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, x, y, 0)
            w.dispatchTouchEvent(d); d.recycle()
            val hold = if (holdMs > 0L) holdMs else (120..200).random().toLong()
            delay(hold)
            val u = android.view.MotionEvent.obtain(t, android.os.SystemClock.uptimeMillis(), android.view.MotionEvent.ACTION_UP, x, y, 0)
            w.dispatchTouchEvent(u); u.recycle()
            true
        } catch (_: Throwable) { false }
    }

    /** visible short labels on the page, for diagnostics */
    suspend fun labelsDump(): String = js("(function(){try{var els=document.querySelectorAll('a,button,input[type=button],input[type=submit],[role=button]');var o=[];" +
        "for(var i=0;i<els.length&&o.length<25;i++){var e=els[i];var t=((e.innerText||e.value||e.textContent||'')+'').replace(/\\s+/g,' ').trim();var r=e.getBoundingClientRect();if(t&&t.length<50&&r.width>1&&r.height>1)o.push(t);}return o.join(' | ');}catch(x){return ''}})()")

    suspend fun clickSelector(sel: String): Boolean {
        val q = JSONObject.quote(sel)
        return js("(function(){try{var a=document.querySelector(" + q + ");if(a){a.click();return 'ok'}return ''}catch(x){return ''}})()") == "ok"
    }

    suspend fun clickHref(href: String): Boolean {
        val q = JSONObject.quote(href)
        return js("(function(){try{var w=" + q + ";var t=w.replace(/\\/+\$/,'');var as=document.querySelectorAll('a[href]');" +
            "for(var i=0;i<as.length;i++){var a=as[i];var h=(a.href||'').replace(/\\/+\$/,'');" +
            "if(h===t){try{a.setAttribute('target','_self');}catch(e){}try{a.scrollIntoView({block:'center'});}catch(e){}a.click();return 'ok'}}return ''}catch(e){return ''}})()") == "ok"
    }

    /** Wait for the next page load triggered by the page itself (a click). */
    suspend fun waitNav(maxMs: Long = 15000): Boolean {
        val d = CompletableDeferred<Unit>()
        finished = d
        return withTimeoutOrNull(maxMs) { d.await(); true } ?: false
    }

    fun armNav(): CompletableDeferred<Unit> { val d = CompletableDeferred<Unit>(); finished = d; return d }
}

object Hunt {
    private const val TXTJS = "(function(){try{return (document.body.innerText||'').replace(/\\s+/g,' ').slice(0,160)}catch(e){return ''}})()"

    private val CDJS = """(function(){try{
var b=document.querySelector('a.downloadbtn');
if(!b)return '';
var href=b.href||'';var tx=((b.innerText||b.textContent||'')+'').trim().slice(0,40);
var dis=false;
try{dis=b.hasAttribute('disabled')||b.getAttribute('aria-disabled')==='true'||b.hasAttribute('hidden');}catch(e){}
try{var cs=window.getComputedStyle(b);if((cs.display||'')==='none'||(cs.visibility||'')==='hidden'||(cs.pointerEvents||'')==='none')dis=true;}catch(e){}
var cd=0;
try{var all=document.querySelectorAll('[id*=count],[class*=count],[id*=timer],[class*=timer],[id*=wait],[class*=wait]');
for(var i=0;i<all.length;i++){var t=((all[i].innerText||all[i].textContent||'')+'');var m=t.match(/\d{1,3}/);if(m){var v=parseInt(m[0],10);if(v>cd&&v<=300)cd=v;}}}catch(e){}
return href+'\u0001'+tx+'\u0001'+(dis?'1':'0')+'\u0001'+cd;
}catch(e){return ''}})()"""

    private val WATCHJS = """(function(){try{
var h=(document.documentElement.outerHTML||'');
var tok='';
try{var q=(location.search||'');var t=q.match(/[?&]token=([^&]+)/);if(t)tok=t[1];}catch(e){}
return tok;
}catch(e){return ''}})()"""

    private val OPENJS = """(function(){try{
if(window.__flkOpen)return 'ok';
window.__flkOpen=1;window.__flkOpened=[];
var o=window.open;
window.open=function(u,n,f){try{if(u)window.__flkOpened.push(String(u));}catch(e){}
return null;};
return 'ok';}catch(e){return 'err'}})()"""

    private val GATEJS = """(function(){try{
var b=document.querySelector('a.downloadbtn');
if(b&&b.href&&b.href.indexOf('http')===0)return 'btn';
var t='';
try{var e=document.querySelector('input[name="cf-turnstile-response"]');if(e)t=e.value||'';}catch(e){}
try{if(!t&&window.turnstile&&window.turnstile.getResponse)t=window.turnstile.getResponse()||'';}catch(e){}
if(t&&t.length>10)return 'tok';
return '0';}catch(e){return '0'}})()"""

    private val HUMANJS = """(function(){try{
var t=((document.body.innerText||'')+'').toLowerCase();
var u=(location.href||'').toLowerCase();
if(t.indexOf('confirm you are human')>=0)return '1';
if(t.indexOf('i am human')>=0)return '1';
if(t.indexOf('not a robot')>=0)return '1';
if(t.indexOf('verify you are human')>=0)return '1';
var ts=false;
try{var el=document.querySelector('input[name="cf-turnstile-response"],.cf-turnstile,iframe[src*="challenges.cloudflare.com"]');
if(el){var r=el.getBoundingClientRect();ts=(r.width>0&&r.height>0);}}catch(e){}
if(ts)return '1';
if((u.indexOf('redirectingfree')>=0||u.indexOf('href.li')>=0)&&t.length<600)return '1';
return '0';}catch(e){return '0'}})()"""

    private val DRAINJS = """(function(){try{var a=window.__flkOpened||[];window.__flkOpened=[];return a.join('\n');}catch(e){return ''}})()"""

    private val PILLJS = """(function(){
function cut(x){var r='';for(var i=0;i<x.length;i++){var c=x.charCodeAt(i);if(c===34||c===39||c===60||c===62||c===32||c===92||c===10||c===9)break;r+=x.charAt(i);}return r;}
var out=[];var seen={};
function add(t,h,c){if(!h||h.indexOf('http')!==0||seen[h])return;seen[h]=1;out.push(t+'||'+h+'##'+(c||''));}
var qs=['1080p','720p','480p','360p'];
var as=document.querySelectorAll('a');
for(var i=0;i<as.length;i++){var a=as[i];var t=(a.textContent||'').replace(/[ \n\t]+/g,' ').trim();var hr=a.getAttribute('href')||'';
 var tag='';
 for(var j=0;j<qs.length;j++){if(t.indexOf(qs[j])===0){tag=qs[j];}}
 if(tag){var ctx='';try{var par=a.parentElement;ctx=((par.innerText||'')+'').replace(/\\s+/g,' ').trim().slice(0,50);var g=a;for(var up=0;up<5&&g;up++){var ps=g.previousElementSibling;while(ps){var pt=((ps.innerText||'')+'');if(pt.indexOf('الجودات')>=0){ctx=pt.replace(/\\s+/g,' ').trim().slice(0,30)+' | '+ctx;g=null;break;}ps=ps.previousElementSibling;}if(g)g=g.parentElement;}}catch(e){}add(tag,hr,ctx);}
 else if(hr.indexOf('jetload')>=0||hr.indexOf('cimanowtv.com/uploads')>=0||hr.indexOf('vkuserphoto')>=0){add('0p',hr);}}
var keys=['vk.com/s/v1/doc/','vk.ru/doc','forafile.com/','jetload.','cimanowtv.com/uploads/','vkuserphoto.ru/'];
var sc=document.querySelectorAll('script');
for(var k=0;k<sc.length;k++){var s=sc[k].textContent||'';if(s.length>400000)continue;
 var parts=s.split('http');
 for(var m=1;m<parts.length;m++){var u='http'+cut(parts[m]);
  for(var n=0;n<keys.length;n++){if(u.indexOf(keys[n])>=0){add('0p',u);}}}}
return out.join('\n');})()"""

    private val VIDRX = Regex("""https?://[^\s"'<>]+?\.mp4(?!\.?[A-Za-z0-9])(?:\?[^\s"'<>]*)?""", RegexOption.IGNORE_CASE)
    private val REVARX = Regex("""(?:https?:)?//[A-Za-z0-9.-]*cimanowtv\.com/uploads/[^\s"'<>\\]+?\.mp4(?:\?[^\s"'<>\\]*)?""", RegexOption.IGNORE_CASE)
    private val JETRX = Regex("""https?://[A-Za-z0-9.-]*jetload\.[a-z]{2,6}/[^\s"'<>]*?[?&]link=([A-Za-z0-9_\-=%]+)""", RegexOption.IGNORE_CASE)
    private val VKRX = Regex("""https?://(?:vk\.(?:com|ru)|vkvideo\.ru)/(?:video|doc|s/v1/doc)[^\s"'<>\\]*""", RegexOption.IGNORE_CASE)
    private val VKCDN = Regex("""https?://[A-Za-z0-9.-]*vkuserphoto\.ru/[^\s"'<>\\]+""", RegexOption.IGNORE_CASE)
    private val ARX = Regex("""<a[^>]+href=["']([^"']+)["'][^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val TAGRX = Regex("<[^>]+>")
    private val ALTRX = Regex("""alt=["']([^"']+)["']""")
    private val FORMRX = Regex("""<form[^>]+action=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val INPRX = Regex("""<input[^>]+name=["'](q|s|search|query|keyword|keys)["']""", RegexOption.IGNORE_CASE)
    private val QRX = Regex("""(1080|720|480|360|240)\s*p?""", RegexOption.IGNORE_CASE)
    private val HARAKAT = Regex("[\u064B-\u065F\u0670]")

    private fun norm(s: String): String {
        var t = HARAKAT.replace(s, "")
        t = t.replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه').replace('ى', 'ي')
        val sb = StringBuilder(t.length)
        for (ch in t) sb.append(if (Character.isLetterOrDigit(ch) || ch.isWhitespace()) ch.lowercaseChar() else ' ')
        return sb.toString()
    }

    private fun words(s: String): Set<String> = norm(s).split(Regex("\\s+")).filter { it.isNotBlank() }.toSet()

    private fun isMatch(label: String, href: String, name: String): Boolean {
        val x = words(label); val y = words(name)
        if (x.isNotEmpty() && y.isNotEmpty() && x.intersect(y).size.toDouble() / x.union(y).size >= 0.5) return true
        if (y.isEmpty()) return false
        val slug = try { URLDecoder.decode(URL(href).path ?: "", "UTF-8") } catch (_: Throwable) { href }
        val have = words(label + " " + slug.replace('-', ' ').replace('/', ' '))
        return y.intersect(have).size.toDouble() / y.size >= 0.7
    }

    private fun anchors(pageUrl: String, html: String): List<Pair<String, String>> {
        val base = try { URL(pageUrl) } catch (_: Throwable) { return emptyList() }
        val out = ArrayList<Pair<String, String>>()
        for (m in ARX.findAll(html)) {
            val inner = m.groupValues[2]
            val label = (TAGRX.replace(inner, " ") + " " + ALTRX.findAll(inner).joinToString(" ") { it.groupValues[1] }).trim()
            val href = try { URL(base, m.groupValues[1].replace("&amp;", "&")).toString() } catch (_: Throwable) { continue }
            if (href.startsWith("http")) out.add(href to label)
        }
        return out
    }

    private fun b64http(s: String): String {
        val t = s.trim().trim('"', '\'')
        if (t.length < 8) return ""
        val padded = if (t.length % 4 == 0) t else t + "=".repeat(4 - t.length % 4)
        val flags = intArrayOf(android.util.Base64.DEFAULT, android.util.Base64.URL_SAFE, android.util.Base64.NO_WRAP, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP)
        for (fl in flags) {
            try {
                val out = String(android.util.Base64.decode(padded, fl), Charsets.UTF_8).trim()
                if (out.startsWith("http")) return out
            } catch (_: Throwable) {}
        }
        return ""
    }

    /** kind of a direct file link by its host: jetload / vk / reva, or "" */
    fun isMp4(u: String): Boolean = try { URL(u).path.lowercase().endsWith(".mp4") } catch (_: Throwable) { false }

    fun kind(u: String): String {
        val host = try { URL(u).host.lowercase() } catch (_: Throwable) { return "" }
        val mp4 = isMp4(u)
        return when {
            host.contains("jetload") && mp4 -> "jetload"
            host.contains("vkuserphoto") -> "vk"
            host.contains("cimanowtv") && mp4 -> "reva"
            mp4 && AD_HOSTS.none { host.contains(it) } -> "direct"
            else -> ""
        }
    }

    private fun qOf(s: String): Int = QRX.find(s)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    /** every candidate link in a page's HTML (mp4s, jetload entries, vk docs, reva uploads) */
    fun harvest(html: String): List<String> {
        val flat = html.replace("\\/", "/").replace("&amp;", "&")
        val out = LinkedHashSet<String>()
        for (m in JETRX.findAll(flat)) {
            val raw = m.groupValues[1]
            val d = try { URLDecoder.decode(raw, "UTF-8") } catch (_: Throwable) { raw }
            val direct = b64http(d).ifBlank { b64http(raw) }
            out.add(if (direct.isNotBlank()) direct else m.value)
        }
        for (m in REVARX.findAll(flat)) out.add(if (m.value.startsWith("//")) "https:" + m.value else m.value)
        for (m in VKCDN.findAll(flat)) out.add(m.value)
        for (m in VKRX.findAll(flat)) out.add(m.value)
        for (m in VIDRX.findAll(flat)) out.add(m.value)
        return out.toList()
    }

    /** turn a candidate into a direct file link when possible; logs why not */
    private fun toDirect(u: String, log: (String) -> Unit): String {
        if (kind(u).isNotEmpty()) return u
        val low = u.lowercase()
        if (low.contains("jetload") && low.contains("link=")) {
            val raw = u.substringAfter("link=").substringBefore("&")
            val d = try { URLDecoder.decode(raw, "UTF-8") } catch (_: Throwable) { raw }
            val direct = b64http(d).ifBlank { b64http(raw) }
            if (direct.isNotBlank() && kind(direct).isNotEmpty()) return direct
            log("jetload: فك الرابط ما طلعش ملف مباشر")
            return ""
        }
        if (low.contains("vk.com/") || low.contains("vk.ru/") || low.contains("vkvideo.ru/")) {
            val f = Net.finalUrl(u)
            if (f.isNotBlank() && kind(f).isNotEmpty()) return f
            log("vk: التحويل وصل لـ " + (if (f.isBlank()) "فشل" else f.take(70)) + " مش ملف")
            return ""
        }
        return ""
    }

    /** one link per server kind, best quality first. A broken candidate is skipped, never fatal. */
    fun resolve(cands: List<Pair<String, Int>>, log: (String) -> Unit): List<Found> {
        val got = LinkedHashMap<String, Found>()
        val seen = HashSet<String>()
        for ((u, q) in cands.sortedByDescending { it.second }) {
            if (!seen.add(u)) continue
            try {
                val d = toDirect(u, log)
                if (d.isBlank()) continue
                val k = kind(d)
                if (k.isNotEmpty() && !got.containsKey(k)) {
                    got[k] = Found(k, d, if (q > 0) q else qOf(d))
                    log("✓ سيرفر $k: " + d.take(90))
                }
            } catch (t: Throwable) { log("✗ تخطيت لينك: " + (t.message ?: "").take(50)) }
        }
        return got.values.toList()
    }

    /** jetload first; if present only it. Else vk and reva (both when both exist). */
    fun pick(all: List<Found>): List<Found> {
        return all.sortedBy { if (it.kind == "jetload") 0 else 1 }.take(2)
    }

    private val srvOf = HashMap<String, String>()
    private var curSrv = "السيرفر الأول"
    private val ordOf = HashMap<String, Int>()
    private var watchU = ""

    private suspend fun <T> step(log: (String) -> Unit, name: String, def: T, block: suspend () -> T): T = try {
        if (wall) def else block()
    } catch (e: CancellationException) { throw e } catch (t: Throwable) {
        log("✗ خطوة فشلت ($name): " + (t.message ?: t.javaClass.simpleName).take(80) + " — كملت")
        def
    }

    private fun searchUrls(site: String, name: String, formHtml: String): List<String> {
        val b = site.trimEnd('/')
        val eq = URLEncoder.encode(name, "UTF-8")
        val out = ArrayList<String>()
        val action = FORMRX.find(formHtml)?.groupValues?.get(1)?.trim().orEmpty()
        val fname = INPRX.find(formHtml)?.groupValues?.get(1)?.trim().orEmpty()
        if (action.isNotBlank() && fname.isNotBlank()) {
            val a = try { URL(URL("$b/"), action.replace("&amp;", "&")).toString() } catch (_: Throwable) { "" }
            if (a.startsWith("http")) out.add(if (a.contains("?")) "$a&$fname=$eq" else "$a?$fname=$eq")
        }
        out.add("$b/?s=$eq")
        return out.distinct()
    }

    /** Full run: root -> site search -> click the matching result -> the site's own gate -> links. */
    suspend fun run(web: Web, siteIn: String, names: List<String>, log: (String) -> Unit): List<Found> {
        var site = siteIn.trim()
        if (site.isBlank()) { log("✗ اكتب الموقع الأول"); return emptyList() }
        if (!site.contains("://")) site = "https://$site"
        site = site.trimEnd('/')
        try { web.allow(URL(site).host.substringAfter("www.")) } catch (_: Throwable) {}
        srvOf.clear(); ordOf.clear(); pillFound.clear(); adCloses = 0; wall = false; refreshes = 0; reentries = 0; filmU = ""; lastWallLogged = 0; curSrv = "السيرفر الأول"
        web.strictAds = true
        webRef = web
        copiedLinks.clear(); tapAt = 0
        log("حجب مشدد على الموقع كله: كل طلب مش من دومينات الموقع بيتمنع، وكل نافذة زيادة بتتمنع، والجدار بيتسجّل كل مرة ويختبي بصرياً")
        web.clearSiteData()
        log("بدء: الموقع $site — الأسماء: " + names.joinToString(" | "))
        val rootHtml = step(log, "فتح الرئيسية", "") { web.load("$site/", 2500, 40000) }
        log("الرئيسية: " + rootHtml.length + " حرف — " + web.url().take(70))
        if (rootHtml.isNotBlank() && web.js(HUMANJS) == "1") waitHuman(web, log, "الرئيسية")

        var titleUrl = ""
        var titleHtml = ""
        loop@ for (name in names) {
            for (su in searchUrls(site, name, web.html().ifBlank { rootHtml }).take(2)) {
                val sh = step(log, "بحث الموقع", "") { web.load(su, 2500, 40000) }
                log("بحث '$name' على ${su.take(70)}: ${sh.length} حرف")
                if (sh.isBlank()) continue
                if (web.js(HUMANJS) == "1") waitHuman(web, log, "صفحة البحث")
                val cur = web.url().ifBlank { su }
                val cand = anchors(cur, web.html().ifBlank { sh }).firstOrNull { (h, l) -> isMatch(l, h, name) && h.trimEnd('/') != site }
                if (cand == null) { log("مفيش نتيجة مطابقة لـ '$name' في هذه الصفحة"); continue }
                log("نتيجة الموقع: " + cand.first.take(100))
                delay(900)
                val nav = web.armNav()
                val clicked = web.clickHref(cand.first)
                var ok = false
                if (clicked) { ok = withTimeoutOrNull(15000) { nav.await(); true } ?: false }
                if (!ok) {
                    log("الضغط ما فتحش صفحة — بفتح رابط النتيجة نفسه")
                    web.load(cand.first, 2500, 40000)
                } else delay(3000)
                titleUrl = web.url().ifBlank { cand.first }
                titleHtml = web.html()
                log("صفحة العنوان: " + titleUrl.take(90) + " — " + titleHtml.length + " حرف")
                if (titleHtml.isNotBlank()) break@loop
            }
        }
        if (titleHtml.isBlank()) { log("✗ ما لقيتش صفحة للعمل على الموقع ده"); return emptyList() }
        if (web.js(HUMANJS) == "1") waitHuman(web, log, "صفحة العنوان")
        cleanAds(web, log)

        val cands = LinkedHashMap<String, Int>()
        fun add(u: String, q: Int) { if (!cands.containsKey(u)) cands[u] = q }
        for (u in harvest(titleHtml)) add(u, 0)
        for (u in web.hitList()) add(u, 0)
        log("روابط من صفحة العنوان: " + cands.size)
        var res = resolve(cands.map { it.key to it.value }, log)

        if (res.isEmpty()) {
            log("مفيش روابط مباشرة في الصفحة — بمشي مسار بوابة الموقع نفسه")
            step(log, "مسار البوابة", Unit) { gate(web, log, cands) }
            res = resolve(cands.map { it.key to it.value }, log).filter { it.kind != "direct" }
            log("بعد البوابة: مهملتش أي mp4 اتلقط من الشبكة على صفحة البوابة — بكمل للمشاهدة وتبويب التحميل")
        }
        // server entry pages (jetload / vk / reva) that show a countdown then a button: wait, click the real button, read the file link
        if (pillFound.isNotEmpty()) res = pillFound.toList()
        if (pillFound.isEmpty() && res.none { it.kind == "jetload" }) {
            val order = LinkedHashSet<String>()
            for (u in cands.keys) order.add(srvOf[u] ?: curSrv)
            log("سيرفرات فيها روابط (بالترتيب): " + order.joinToString(" | "))
            val out = ArrayList<Found>(pillFound.take(2))
            for (sv in order) {
                if (out.size >= 2 || wall) break
                val ents = cands.entries.filter { (srvOf[it.key] ?: curSrv) == sv && !it.key.contains("player.forafile.com") }
                    .sortedWith(compareBy({ if (it.key.lowercase().contains("jetload")) 0 else 1 }, { ordOf[it.key] ?: 9999 })).map { it.key to it.value }
                log("سيرفر $sv: " + ents.joinToString(" ") { (if (it.second > 0) it.second.toString() + "p" else "?") })
                var got: Found? = null
                for ((u, q) in ents) {
                    val direct: String
                    val hostOk = try { URL(u).host.lowercase().let { h -> AD_HOSTS.none { h.contains(it) } } } catch (_: Throwable) { false }
                    if (kind(u).isNotEmpty()) direct = u else if (hostOk) {
                        val before = web.hitList().toSet()
                        val fresh = step(log, "صفحة وسيطة $sv ${q}p", emptyList<String>()) { interstitial(web, log, u, entryKind(u).ifBlank { "صفحة" }) }
                        returnToWatch(web, log)
                        val pool = fresh + web.hitList().filter { !before.contains(it) }
                        direct = pool.firstOrNull { x -> try { kind(toDirect(x, log)).isNotEmpty() } catch (_: Throwable) { false } }?.let { toDirect(it, log) } ?: ""
                    } else continue
                    if (direct.isNotBlank() && !valid(direct, log)) continue
                    log("سيرفر $sv جودة " + (if (q > 0) q.toString() + "p" else "؟") + ": " + (if (direct.isBlank()) "ما طلعش ملف مباشر" else "✓ " + direct.take(90)))
                    if (direct.isNotBlank()) { got = Found(kind(direct), direct, if (q > 0) q else qOf(direct), sv); break }
                }
                if (got != null) out.add(got)
            }
            if (out.isNotEmpty()) res = out
        }
        return res
    }

    /** back to the watching page (same tab), then click the small top «تحميل» tab again */
    private suspend fun returnToWatch(web: Web, log: (String) -> Unit) {
        if (gotDirect) { log("مش راجع لصفحة المشاهدة — اللينك خلاص اتنسخ"); return }
        if (watchU.isBlank()) return
        web.back()
        delay(3000)
        if (web.url().substringBefore("#") != watchU.substringBefore("#")) {
            log("الرجوع وصل " + web.url().take(60) + " — بفتح صفحة المشاهدة نفسها")
            web.load(watchU, 2500, 30000)
        }
        log("رجعت لصفحة المشاهدة — بكليك تبويب «تحميل» تاني")
        pace(log, 3, "تبويب «تحميل» بعد الرجوع")
        val t = step(log, "تبويب التحميل", "") { web.tapTopTab().ifBlank { web.tapLabel(listOf("التحميل")) } }
        log("تبويب «تحميل» بعد الرجوع: " + (if (t.isBlank()) "مش لاقيه" else t.take(110)))
        delay(2500)
    }

    private fun isHome(u: String): Boolean = try { val p = URL(u).path; (p == "" || p == "/") && URL(u).query.isNullOrEmpty() } catch (_: Throwable) { false }

    private fun entryKind(u: String): String {
        val h = try { URL(u).host.lowercase() } catch (_: Throwable) { return "" }
        return when {
            h.contains("jetload") -> "jetload"
            h.contains("vk.com") || h.contains("vk.ru") || h.contains("vkvideo") -> "vk"
            h.contains("cimanowtv") -> "reva"
            h.contains("forafile") -> "forafile"
            else -> ""
        }
    }

    /** same tab: open the server page, watch its countdown, click the one real button (not an ad), collect file links */
    private suspend fun interstitial(web: Web, log: (String) -> Unit, u: String, ek: String, doLoad: Boolean = true): List<String> {
        log("صفحة وسيطة ($ek): بفتح " + u.take(90) + " في نفس التاب")
        val before = web.hitList().toSet()
        val h0 = if (doLoad) web.load(u, 2000, 30000) else web.html()
        log("وصلت: " + web.url().take(80) + " — " + h0.length + " حرف")
        log("مراقب الكليك: " + web.installClickWatch())
        log("عناصر قابلة للضغط في الصفحة: ⏎ " + web.clickables().take(900))
        val labels = listOf("اضغط هنا للتحميل", "Create Download Link", "Download File", "Start Download", "رابط التحميل", "Download", "download", "تحميل", "Get Link", "Get link", "احصل", "اضغط هنا", "Continue", "متابعة", "Click here", "Free Download")
        var clicked = false
        var retries = 0
        var dlTried = false
        val t0 = System.currentTimeMillis()
        val found = LinkedHashSet<String>()
        run {
            val d = bestFromPage(web, log, ek)
            if (d.isNotBlank()) { found.add(d); log("✓ لينك من مصدر الصفحة من غير كليك (" + ek + "): " + d.take(100)) }
        }
        if (!u.contains("jetload") && !web.url().contains("jetload")) {
            val d = pollWrittenLink(web, log, ek)
            if (d.isNotBlank()) { found.add(d); return found.toList() }
        }
        if (u.contains("jetload") || web.url().contains("jetload")) {
            val pageTxt = web.js("(function(){try{return ((document.body.innerText||'')+'').replace(/\\s+/g,' ').slice(0,400)}catch(e){return ''}})()")
            log("صفحة jetload: " + pageTxt.take(200))
            log("حساسات الجهاز الحقيقية على jetload: " + web.sensorReport().take(300))
            val toks = nameTokens(pageTxt)
            log("كلمات اسم الملف اللي هستخدمها للمطابقة: " + toks.take(8).joinToString(" "))
            val d0 = bestFromPage(web, log, "jetload أول ما الصفحة فتحت")
            if (d0.isNotBlank() && scoreLink(d0, toks) > 0) { found.add(d0); log("✓ لينك jetload من مصدر الصفحة: " + d0.take(100)); return found.toList() }
            val blue = listOf("اضغط هنا للتحميل", "اضغط هنا للتحميل", "للتحميل", "اضغط هنا", "تحميل")
            val c1 = web.tapLabel(blue)
            log("لمسة طبيعية على زرار jetload الأزرق: " + (if (c1.isBlank()) "مفيش زرار بالشكل ده — هجرب أول خانة فوق" else c1.take(170)))
            if (c1.isBlank()) log("أول خانة فوق: " + web.tapTopCell().take(150))
            log("بفضل جوه الصفحة 12 ثانية زي مستخدم طبيعي")
            var dwell = ""
            for (i in 1..12) {
                delay(1000)
                if (i % 4 == 0) log("  +" + i + "ث جوه jetload — " + web.js(TXTJS).take(70))
                if (i >= 3) {
                    val cd = web.hitList().firstOrNull { h -> kind(h) == "direct" && scoreLink(h, toks) > 0 }
                    if (cd != null) { dwell = cd; log("✓ لينك طلع جوه jetload بعد " + i + "ث من غير ما أستنى الـ12: " + cd.take(90)); break }
                }
            }
            if (dwell.isNotBlank() && valid(dwell, log)) { found.add(dwell); return found.toList() }
            val c2 = web.tapLabel(blue)
            log("اللمسة التانية جوه jetload بعد 12ث (دي اللي بتجيب اللينك): " + (if (c2.isBlank()) "مفيش زرار — هجرب أول خانة فوق" else c2.take(150)))
            if (c2.isBlank()) log("أول خانة فوق (تاني): " + web.tapTopCell().take(150))
            delay(4000)
            val raw = web.mediaDump()
            val pool = LinkedHashSet<String>()
            if (raw.isNotBlank()) for (l in raw.split("\n")) { val x = l.substringBefore(" | ").trim(); if (x.startsWith("http")) pool.add(x) }
            for (x in web.hitList()) if (x.contains(".mp4") || x.contains("jetload")) pool.add(x)
            val pop = web.lastPopupUrl
            if (pop.isNotBlank()) log("لينك النافذة (مش هو المطلوب): " + pop.take(90))
            val scored = pool.map { it to scoreLink(it, toks) }.filter { it.second > 0 }.sortedByDescending { it.second }
            for ((x, sc) in scored.take(5)) log("مرشح (" + sc + "): " + x.take(110))
            val pick = scored.firstOrNull()?.first ?: ""
            if (pick.isNotBlank()) { found.add(pick); log("✓ اللينك اللي طابق اسم الملف/شكل jetload: " + pick.take(110)); return found.toList() }
            log("مفيش لينك طابق اسم الملف — هكمل بالمسار العام")
        }
        while (System.currentTimeMillis() - t0 < 40_000L) {
            cleanAds(web, log)
            val sec = (System.currentTimeMillis() - t0) / 1000
            val wt = web.js(TXTJS)
            if (wt.contains("النوافذ المنبثقة مقفولة")) { log("⚠ ظهر جدار «النوافذ المنبثقة مقفولة» في صفحة $ek — بخرج من الصفحة دي"); break }
            if (sec >= 2 && isHome(web.url())) { log("وصلت الرئيسية — بوقف الصفحة دي"); break }
            val txt = web.js(TXTJS)
            val h = web.html()
            for (x in harvest(h)) if (kind(x).isNotEmpty()) found.add(x)
            for (x in web.hitList()) if (!before.contains(x) && kind(x).isNotEmpty()) found.add(x)
            val vs = web.js("(function(){try{var o=[];document.querySelectorAll('video,video source').forEach(function(v){if(v.currentSrc)o.push(v.currentSrc);if(v.src)o.push(v.src);});return o.join('\\n')}catch(e){return ''}})()")
            for (x in vs.split("\n")) { val t = x.trim(); if (t.startsWith("http") && kind(t).isNotEmpty()) { found.add(t); log("مشغل الفيديو: " + t.take(90)) } else if (t.startsWith("blob:")) log("مشغل الفيديو blob — بدور على mp4 في الصفحة") }
            if (found.isNotEmpty()) { log("لقيت ملف مباشر بعد " + sec + "ث: " + found.first().take(90)); break }
            if (sec % 5L == 0L) log("عدّاد $ek +" + sec + "ث — " + txt.take(70))
            if (!clicked && sec >= 3) {
                val r = web.tapLabel(labels)
                if (r.isNotBlank() && r.contains("ما لمستش")) { if (sec % 5L == 0L) log("زرار $ek: " + r.take(110) + " — مستني ويعيد البحث") }
                else if (r.isNotBlank() && !r.contains("سيتم")) {
                    log("كليك زرار $ek بعد " + sec + "ث: " + r.take(120))
                    clicked = true
                    delay(2500)
                    log("اللي الكليك عملّه: " + web.clickLog().take(400))
                    log("طلبات جديدة بعد الكليك: " + (web.hitList().size - before.size) + " — نوافذ: " + web.popupsOpened)
                    drain(web, log, HashMap())
                    continue
                }
            }
            if (clicked && retries < 1 && sec % 8L == 0L) {
                retries++
                val r2 = web.clickLabel(labels)
                if (r2.isNotBlank()) log("إعادة كليك $ek: " + r2.take(80))
            }
            if (sec >= 12L && !dlTried) {
                dlTried = true
                val r3 = web.tapDownloadish()
                log("لمسة زرار التحميل الحقيقي (id/class فيه download): " + (if (r3.isBlank()) "مفيش عنصر بالشكل ده" else r3.take(160)))
                if (r3.isNotBlank()) { delay(2500); log("اللي اللمسة عملتها: " + web.clickLog().take(300)) }
            }
            delay(1000)
        }
        if (found.isEmpty()) log("صفحة $ek ما طلعتش ملف — الصفحة " + web.url().take(80) + " — الأزرار: " + web.labelsDump().take(200))
        return found.toList()
    }

    private suspend fun waitHuman(web: Web, log: (String) -> Unit, where: String) {
        log("تحقق بشري على $where: الصفحة ظاهرة قدامك — حله بنفسك وأنا مستني (لحد 5 دقايق)")
        val end = System.currentTimeMillis() + 300_000L
        while (System.currentTimeMillis() < end) {
            delay(2000)
            if (web.js(HUMANJS) != "1") { log("اتحل التحقق — كملت"); return }
        }
        log("انتهت مهلة التحقق — كملت زي ما هي")
    }

    private suspend fun drain(web: Web, log: (String) -> Unit, cands: MutableMap<String, Int>) {
        val raw = web.js(DRAINJS)
        if (raw.isBlank()) return
        for (x in raw.split("\n")) {
            val u = x.trim()
            if (u.isEmpty()) continue
            val h = try { URL(u).host.lowercase() } catch (_: Throwable) { "" }
            if (h.isNotEmpty() && !web.isAd(h) && web.isOk(h) && !u.contains("/wp-admin")) {
                log("window.open (موقع الفلو) -> فتحته في نفس التاب: " + u.take(100))
                web.load(u, 2500, 30000)
            } else log("window.open اتسقط: " + u.take(80))
        }
    }

    /** overlays are only neutralised right before a click (inside tapLabel), not scanned/removed globally: removal and request blocking trip the site's ad-block detector */
    @Volatile private var wall = false
    private var adCloses = 0
    private suspend fun cleanAds(web: Web, log: (String) -> Unit) {
        if (adCloses >= 6) return
        val r = try { web.tapAdClose() } catch (_: Throwable) { "" }
        if (r.isNotBlank()) { adCloses++; log("إعلان فيديو ظاهر — ضغطت زرار الإغلاق: " + r.take(150)); delay(1500) }
    }

    private var refreshes = 0
    private var reentries = 0
    private var lastWallLogged = 0
    private var tapAt = 0L
    private var webRef: Web? = null
    private val copiedLinks = HashSet<String>()
    /** نسخ تلقائي لأول ما الرابط يتأكد */
    var onLink: (String) -> Unit = {}
    private var filmU = ""
    private fun nowMs(): String = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())

    /** كل ظهور للجدار بيتكتب بوقته — الإخفاء بصري بس، اللوج ما بيتخبّاش فيه حاجة */
    private suspend fun logWalls(web: Web, log: (String) -> Unit) {
        val n = web.wallCount()
        if (n > lastWallLogged) {
            lastWallLogged = n
            log("⚠ الجدار ظهر (ظهور رقم " + n + ") الساعة " + nowMs() + " — " + web.wallLast().take(120) + " — اتخبى بصرياً، بس هو حصل وده مسجّل")
        }
    }

    /** لقطة الصفحة اللي اتاخدت في نفس لحظة اللمسة: بنقراها ونطلّع منها اللينكات */
    private fun snapLog(log: (String) -> Unit, raw: String, cands: MutableMap<String, Int>): Int {
        if (raw.isBlank()) { log("لقطة الصفحة: فاضية — الصفحة ماوصلتش قبل القص"); return 0 }
        val o = try { JSONObject(raw) } catch (_: Throwable) { log("لقطة الصفحة: مش قادر أقراها (" + raw.length + " حرف)"); return 0 }
        val html = o.optString("html")
        val text = o.optString("text")
        val arr = o.optJSONArray("links")
        val urls = ArrayList<String>()
        if (arr != null) for (i in 0 until arr.length()) {
            val h = arr.optString(i).substringAfter(" => ", "").trim()
            if (h.isNotBlank()) urls.add(h)
        }
        val ms = o.optDouble("ms", -1.0)
        val dl = urls.filter { it.contains("jetload") || it.contains("vk.") || it.contains(".mp4") || it.contains("forafile") || it.contains("/download") }
        log("لقطة الصفحة عند لمسة «تحميل»: " + ms + "ms جوه الصفحة | html " + html.length + " حرف | نص " + text.length + " حرف | روابط " + urls.size + " | روابط تحميل: " + dl.size)
        if (dl.isNotEmpty()) log("لينكات التحميل اللي في اللقطة: " + dl.take(3).joinToString(" | ") { it.take(90) })
        else log("مفيش لينك تحميل في اللقطة — قسم التحميل لسه مش في الصفحة وقت اللمسة")
        var added = 0
        val pool = ArrayList<String>()
        try { pool.addAll(harvest(html)) } catch (_: Throwable) {}
        pool.addAll(urls)
        for (u in pool) if (!cands.containsKey(u)) { cands[u] = 0; srvOf[u] = curSrv; added++ }
        log("اتضاف من اللقطة: " + added + " رابط جديد")
        return added
    }

    /** استخراج اللينك المباشر من مصدر الصفحة من غير أي كليك، وأعلى جودة */
    private suspend fun bestFromPage(web: Web, log: (String) -> Unit, where: String): String {
        val raw = web.mediaDump()
        if (raw.isBlank()) { log("استخراج من مصدر الصفحة ($where): مفيش لينك ميديا مباشر"); return "" }
        val lines = raw.split("\n").map { it.trim() }.filter { it.isNotBlank() }
        log("استخراج من مصدر الصفحة ($where): " + lines.size + " لينك ميديا")
        for (l in lines.take(4)) log("  " + l.take(120))
        val ranked = lines.mapNotNull { l ->
            val u = l.substringBefore(" | ").trim()
            if (!u.startsWith("http")) null else u to qOf(u)
        }.sortedByDescending { it.second }
        val best = ranked.firstOrNull() ?: return ""
        log("أعلى جودة في الصفحة: " + best.second + "p — " + best.first.take(100))
        return best.first
    }

    /** اللينك المكتوب في الصفحة: بيتقري كل 1.5ث من غير أي كليك، لحد 30ث */
    private suspend fun pollWrittenLink(web: Web, log: (String) -> Unit, where: String, secs: Int = 30): String {
        val t0 = System.currentTimeMillis()
        var lastSay = -5L
        while (System.currentTimeMillis() - t0 < secs * 1000L) {
            val raw = web.mediaDump()
            val lines = if (raw.isBlank()) emptyList() else raw.split("\n").map { it.trim() }.filter { it.isNotBlank() }
            val ranked = lines.mapNotNull { l ->
                val u = l.substringBefore(" | ").trim()
                if (!u.startsWith("http")) null else u to qOf(u)
            }.sortedByDescending { it.second }
            val sec = (System.currentTimeMillis() - t0) / 1000
            if (ranked.isNotEmpty()) {
                for (l in lines.take(3)) log("  " + l.take(120))
                log("✓ اللينك المكتوب في الصفحة ($where) بعد " + sec + "ث — أعلى جودة " + ranked.first().second + "p: " + ranked.first().first.take(100))
                return ranked.first().first
            }
            if (sec - lastSay >= 5) { lastSay = sec; log("  ($where) +" + sec + "ث — لسه مفيش لينك مكتوب في الصفحة (" + web.js(TXTJS).take(60) + ")") }
            delay(1500)
        }
        log("مفيش لينك مكتوب في الصفحة ($where) بعد " + secs + "ث")
        return ""
    }

    private fun nameTokens(t: String): List<String> =
        t.lowercase().replace(Regex("[^a-z0-9]+"), " ").split(" ").filter { it.length >= 4 }.distinct()

    /** يفضّل اللينك اللي بيطابق اسم الملف وشكل jetload، ويستبعد لينك النافذة/الإعلان */
    private fun scoreLink(u: String, toks: List<String>): Int {
        val lu = u.lowercase()
        val h = try { URL(u).host.lowercase() } catch (_: Throwable) { "" }
        if (h.isNotBlank() && isAdHost(h)) return -100
        var sc = 0
        for (t in toks) if (lu.contains(t)) sc += 3
        if (h.contains("jetload")) sc += 2
        if (lu.contains(".mp4")) sc += 2
        if (lu.contains("1xlite") || lu.contains("registration")) sc -= 50
        return sc
    }

    private fun isAdHost(h: String): Boolean = AD_HOSTS.any { h.contains(it) }

    @Volatile private var gotDirect = false

    private fun autoCopy(u: String, log: (String) -> Unit) {
        if (kind(u) == "direct") gotDirect = true
        if (!copiedLinks.add(u)) return
        try { onLink(u) } catch (_: Throwable) {}
        val dt = if (tapAt > 0) " بعد " + (System.currentTimeMillis() - tapAt) + "ms من لمسة «تحميل»" else ""
        log("📋 اتنسخ تلقائياً" + dt + ": " + u.take(90))
    }

    private suspend fun isStripped(web: Web): Boolean = (web.js("(function(){try{return ((document.body&&document.body.innerText)||'').replace(/\\s+/g,' ').length+''}catch(e){return '9999'}})()").toIntOrNull() ?: 9999) < 150

    /** صفحة متجرّدة أو جدار: الريفرش مش بينفع (التوكن مربوط بالجلسة وبيروح /home).
     *  الحل: نرجع لصفحة الفيلم بالرابط ونعيد الدخول لصفحة المشاهدة من جديد. */
    private suspend fun reenterWatch(web: Web, log: (String) -> Unit): String {
        if (reentries >= 3) { log("⛔ وصلت حد إعادة الدخول (3) والصفحة لسه بتتجرّد — وقفت"); return "" }
        reentries++
        if (filmU.isBlank()) { log("⛔ مش معايا رابط صفحة الفيلم — مش هقدر أدخل صفحة المشاهدة تاني"); return "" }
        log("إعادة دخول رقم $reentries من 3 — برجع لصفحة الفيلم بالرابط (مش رجوع في التاريخ): " + filmU.take(80))
        web.load(filmU, 2500, 40000)
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 15_000L && web.js("(function(){return document.readyState})()") != "complete") delay(500)
        diag(web, log, "صفحة الفيلم بعد إعادة الدخول")
        web.installWallWatch()
        if (web.js(HUMANJS) == "1") waitHuman(web, log, "صفحة الفيلم")
        pace(log, 2, "كليك «شاهد وحمل الان» في إعادة الدخول")
        var c = web.tapLabel(listOf("شاهد وحمل", "شاهد و حمل"))
        log("كليك «شاهد وحمل الان» (إعادة دخول): " + (if (c.isBlank()) "مش لاقيه" else c.take(140)))
        delay(3000)
        drain(web, log, HashMap())
        if (!web.url().contains("freex2line") && !web.url().contains("redirectingfree") && !web.js(TXTJS).contains("سيتم")) {
            val c2 = web.clickLabel(listOf("شاهد وحمل", "شاهد و حمل"))
            log("كليك JS تاني (إعادة دخول): " + c2.take(120))
            delay(3000)
            drain(web, log, HashMap())
        }
        log("بعد الكليك في إعادة الدخول: " + web.url().take(90))
        val s1 = System.currentTimeMillis()
        var red = false
        while (System.currentTimeMillis() - s1 < 25_000L) {
            cleanAds(web, log)
            val r = web.tapLabel(RED)
            if (r.isNotBlank() && !r.contains("سيتم")) {
                log("الزرار الأحمر (إعادة دخول) بعد " + ((System.currentTimeMillis() - s1) / 1000) + "ث: " + r.take(150))
                red = true
                break
            }
            delay(1000)
        }
        if (!red) { log("⛔ الزرار الأحمر ما ظهرش في إعادة الدخول — وقفت"); return "" }
        val s2 = System.currentTimeMillis()
        while (System.currentTimeMillis() - s2 < 30_000L && !web.url().contains("/watching")) delay(500)
        delay(1500)
        val nu = web.url()
        val wallTxt = web.js("(function(){try{return (document.body.innerText||'').indexOf('النوافذ المنبثقة مقفولة')>=0?'ظاهر':'مش ظاهر'}catch(e){return '?'}})()")
        val ok = nu.contains("/watching")
        logWalls(web, log)
        log("إعادة الدخول رقم $reentries: " + (if (ok) "وصلت صفحة المشاهدة تاني — " + nu.take(70) else "ما وصلتش /watching — الرابط " + nu.take(70)) + " | الجدار " + wallTxt + " | متجرّدة=" + isStripped(web))
        return if (ok) nu else ""
    }

    private suspend fun diag(web: Web, log: (String) -> Unit, tag: String) {
        val d = web.js("(function(){try{var b=(document.body&&document.body.innerText||'').replace(/\\s+/g,' ');return 'url='+location.href.slice(0,80)+' | title='+(document.title||'').slice(0,40)+' | ready='+document.readyState+' | bodyLen='+b.length+' | a/button/li='+document.querySelectorAll('a,button,li').length+' | iframes='+document.querySelectorAll('iframe').length+' | text='+b.slice(0,120)+' | bodyKids='+Array.prototype.slice.call(document.body.children).slice(0,8).map(function(c){return c.tagName+'#'+(c.id||'')+'.'+((c.className||'')+'').toString().slice(0,18)+'['+(c.innerText||'').length+']'}).join(',')+' | big='+Array.prototype.slice.call(document.querySelectorAll('body *')).filter(function(e){var cs=getComputedStyle(e);if(cs.position!=='fixed'&&cs.position!=='absolute')return false;var r=e.getBoundingClientRect();return r.width>window.innerWidth*0.6&&r.height>window.innerHeight*0.3}).slice(0,3).map(function(e){return e.tagName+'#'+(e.id||'')+'.'+((e.className||'')+'').toString().slice(0,18)+' txt'+(e.innerText||'').length+' bg='+getComputedStyle(e).backgroundImage.slice(0,40)}).join(';')+' | shadow='+Array.prototype.slice.call(document.querySelectorAll('*')).filter(function(e){return !!e.shadowRoot}).length+' | canv='+document.querySelectorAll('canvas').length+' | hook='+((window.__rz||[]).slice(0,6).join(' ## '))}catch(e){return 'err '+e}})()")
        log("تشخيص ($tag): " + d.take(1100) + " | أزرار: " + web.labelsDump().take(120))
    }

    private suspend fun pace(log: (String) -> Unit, sec: Int, before: String) {
        log("انتظار " + sec + "ث قبل: " + before)
        delay(sec * 1000L)
    }

    /** anti-adblock message: log it and reload the same page (nothing is blocked at request level now) */
    private suspend fun checkAdblock(web: Web, log: (String) -> Unit, where: String): Boolean {
        val t = web.js("(function(){try{return (document.body.innerText||'').slice(0,4000)}catch(e){return ''}})()")
        if (web.wallCount() > 0 || t.contains("النوافذ المنبثقة مقفولة") || t.contains("النوافذ المنبثقة")) {
            log("⚠ ظهر جدار «النوافذ المنبثقة مقفولة» على $where (الصفحة " + web.url().take(70) + ") — هعمل ريفرش لو كملت متجرّدة")
            return false
        }
        if (t.contains("مانع الإعلانات") || t.contains("احذف مانع") || t.contains("مانع الاعلانات")) {
            log("⚠ رسالة مانع الإعلانات على $where — بعيد تحميل الصفحة (مفيش حجب طلبات)")
            val n = web.armNav()
            web.js("(function(){try{location.reload();return 'ok'}catch(e){return ''}})()")
            kotlinx.coroutines.withTimeoutOrNull(20000) { n.await() }
            delay(2500)
            return true
        }
        return false
    }

    private suspend fun pills(web: Web, log: (String) -> Unit, cands: MutableMap<String, Int>, maxRounds: Int = 25) {
        val seen = LinkedHashMap<String, Int>()
        for (round in 0 until maxRounds) {
            val raw = web.js(PILLJS)
            if (raw.isNotBlank()) {
                for (line in raw.split("\n")) {
                    val q = line.substringBefore("||").trim()
                    val rest = line.substringAfter("||", "")
                    val u = rest.substringBefore("##").trim()
                    val ctx = rest.substringAfter("##", "").trim()
                    if (!u.startsWith("http")) continue
                    if (!seen.containsKey(u)) { seen[u] = qOf(q); log("زرار " + q + " [" + ctx.take(70) + "]: " + u.take(100)) }
                }
            }
            if (seen.size >= 4) break
            delay(800)
        }
        log("روابط صفحة التحميل: " + seen.size)
        for ((u, q) in seen) { cands[u] = q; srvOf[u] = curSrv; if (!ordOf.containsKey(u)) ordOf[u] = ordOf.size }
        for (u in harvest(web.html())) if (!cands.containsKey(u)) { cands[u] = 0; srvOf[u] = curSrv }
    }

    private val SERVERS = listOf("Filemoon", "Forafile", "Cima Now", "Uqload", "Upload", "VK", "OK", "Save Files")
    private val RED = listOf("مشاهدة وتحميل", "مشاهدة و تحميل", "مشاهده وتحميل", "مشاهدة والتحميل")

    /** after the red button: the watch page (server row), then the download tab (quality pills) — same tab, no back */
    private suspend fun afterRed(web: Web, log: (String) -> Unit, cands: MutableMap<String, Int>) {
        log("الخطوة 4/6: صفحة المشاهدة " + web.url().take(90))
        checkAdblock(web, log, "صفحة المشاهدة")
        run {
            val tl = System.currentTimeMillis()
            while (System.currentTimeMillis() - tl < 20_000L && (web.popupsOpened != web.popupsClosed || web.js("(function(){return document.readyState})()") != "complete")) delay(500)
            val T = System.currentTimeMillis()
            log("صفحة المشاهدة جاهزة (readyState=complete، نوافذ الإعلان مقفولة: " + web.popupsClosed + "/" + web.popupsOpened + ") — بستنى 5ث كاملة قبل الكليك")
            val extra = (0..2500).random().toLong()
            delay(5000L + extra)
            log("هوك المراقبة (قراءة بس): " + web.installHook())
            log("مراقب الجدار: " + web.installWallWatch())
            log("عدّت 5ث من جاهزية الصفحة (" + (System.currentTimeMillis() - T) + "ms) — هكلك «تحميل» دلوقتي")
        }
        log("ملاحظة: النافذة اللي بتفتح مع «تحميل» الموقع هو اللي بيفتحها، بعد اللمسة بـ0.5-1ث. مفيش نافذة قبل اللمسة — التطبيق مش هيفتح إعلان بنفسه قبل اللمسة. هقفلها بعد ~1ث من فتحها.")
        var opened = false
        var w0 = web.url()
        fun hostOf(u: String) = try { URL(u).host.lowercase() } catch (_: Throwable) { "" }
        for (attempt in 1..5) {
            web.windowBudget = 1
            web.strictAds = true
            val tSnap = System.currentTimeMillis()
            if (tapAt == 0L) tapAt = tSnap
            log("مراقب window.open: " + web.installOpenWatch())
            var snapRaw = ""
            val tab = step(log, "تبويب التحميل", "") {
                if (attempt == 5) web.clickLabel(listOf("تحميل"))
                else web.tapTopTab { sn -> snapRaw = sn; log("لقطة نفس اللحظة قبل اللمسة: " + (System.currentTimeMillis() - tSnap) + "ms") }.ifBlank { web.tapLabel(listOf("التحميل")) }
            }
            val tapMs = System.currentTimeMillis() - tSnap
            log("الخطوة 4/6 تبويب «تحميل» محاولة $attempt (" + tapMs + "ms): " + (if (tab.isBlank()) "مش لاقيه — الأزرار: " + web.labelsDump().take(160) else tab.take(150)))
            snapLog(log, snapRaw, cands)
            val po0 = web.popupsOpened
            val wall0 = web.wallCount()
            // popup cycle: let the site open its ad window, wait until all are closed (5s each), return to the saved watching URL
            val tp = System.currentTimeMillis()
            log("لمست «تحميل» (محاولة $attempt) — براقب ظهور نافذة الإعلان أو الجدار")
            var wallSeen = false
            var lastU = web.url()
            while (System.currentTimeMillis() - tp < 14_000L && web.popupsOpened == po0) {
                delay(500)
                val cu = web.url(); if (cu != lastU) { log("⚠ رابط التاب الرئيسي اتغير بعد " + (System.currentTimeMillis() - tp) + "ms: " + cu.take(90)); lastU = cu }
                logWalls(web, log)
                if (web.wallCount() > wall0) { wallSeen = true; log("⚠ الجدار ظهر بعد " + (System.currentTimeMillis() - tp) + "ms من لمس «تحميل» (نوافذ اتفتحت " + web.popupsOpened + ") — الصفحة متجرّدة=" + isStripped(web)); break }
                if (web.popupsOpened == po0 && web.pillDump().isNotBlank()) { log("قسم التحميل اتفتح من غير أي نافذة بعد " + (System.currentTimeMillis() - tp) + "ms — مفيش انتظار زيادة"); break }
            }
            if (wallSeen) { val nw = reenterWatch(web, log); if (nw.isBlank()) { wall = true; return }; w0 = nw; continue }
            log("نافذة الإعلان الأولى: " + (if (web.popupsOpened > po0) "اتفتحت بعد " + (System.currentTimeMillis() - tp) + "ms من اللمس" else "ما اتفتحتش خلال 14ث"))
            if (web.popupsOpened > po0) {
                log("الموقع فتح " + (web.popupsOpened - po0) + " نافذة إعلان — هتتقفل بعد ~1ث من فتحها")
                val tq = System.currentTimeMillis()
                var lu2 = web.url()
                while (System.currentTimeMillis() - tq < 9_000L && web.popupsClosed < web.popupsOpened) {
                    delay(500)
                    val cu = web.url(); if (cu != lu2) { log("⚠ رابط التاب الرئيسي اتغير والإعلان مفتوح (+" + (System.currentTimeMillis() - tq) + "ms): " + cu.take(90)); lu2 = cu; diag(web, log, "عند تغيير الرابط") }
                }
                delay(1000)
                if (web.url().substringBefore("#") != w0.substringBefore("#")) { log("برجّع الصفحة المحفوظة (من غير رجوع): " + w0.take(80)); web.load(w0, 2500, 30000) }
                else log("رجعت على صفحة المشاهدة المحفوظة")
                diag(web, log, "بعد الرجوع قبل الكليك التاني")
                if (isStripped(web)) { val nw = reenterWatch(web, log); if (nw.isBlank()) return; w0 = nw; continue }
                var pdNow = ""
                val ts1 = System.currentTimeMillis()
                while (System.currentTimeMillis() - ts1 < 20000L) { pdNow = web.pillDump(); if (pdNow.isNotBlank()) break; delay(250) }
                log("فحص قسم التحميل بعد قفل النافذة: " + (if (pdNow.isNotBlank()) "اتفتح بعد " + (System.currentTimeMillis() - ts1) + "ms — مفيش انتظار زيادة" else "لسه مقفول بعد " + (System.currentTimeMillis() - ts1) + "ms"))
                if (pdNow.isBlank()) {
                    web.windowBudget = 1
                    step(log, "تبويب التحميل", "") { web.tapTopTab().ifBlank { web.tapLabel(listOf("التحميل")) } }
                    log("كليك «تحميل» تاني بعد قفل الإعلان")
                }
                diag(web, log, "بعد الكليك التاني بـ1ث")
                val tw2 = System.currentTimeMillis()
                while (System.currentTimeMillis() - tw2 < 12_000L) {
                    delay(1000)
                    logWalls(web, log)
                    if (web.wallCount() > wall0) { wallSeen = true; log("⚠ الجدار ظهر بعد " + (System.currentTimeMillis() - tw2) / 1000 + "ث من الكليك التاني (نوافذ اتفتحت " + web.popupsOpened + " واتسوّت " + web.popupsClosed + ")"); break }
                    if (web.pillDump().isNotBlank()) { log("قسم التحميل اتفتح بعد " + (System.currentTimeMillis() - tw2) / 1000 + "ث"); break }
                }
                if (wallSeen) { val nw = reenterWatch(web, log); if (nw.isBlank()) { wall = true; return }; w0 = nw; continue }
            }
            web.allowNav = true
            var left = false
            val tw = System.currentTimeMillis()
            while (System.currentTimeMillis() - tw < 35_000L) {
                delay(1000)
                val u = web.url()
                if (hostOf(u) != hostOf(w0)) { if (!left) log("الصفحة اتحولت لوحدها (إعلان الموقع) — " + hostOf(u) + " — بستنى ترجع"); left = true }
                else if (left) { log("رجعت لصفحة المشاهدة لوحدها"); break }
                else if (web.pillDump().isNotBlank()) { log("قسم التحميل مفتوح — مفيش انتظار زيادة (" + (System.currentTimeMillis() - tw) + "ms)"); break }
                else if (System.currentTimeMillis() - tw > 6_000L) break
            }
            web.allowNav = false
            if (left && hostOf(web.url()) != hostOf(w0)) { log("✗ الصفحة ما رجعتش لوحدها — وقفت (من غير رجوع يدوي)"); return }
            if (left) delay(5000)
            if (checkAdblock(web, log, "بعد تبويب التحميل")) { delay(5000); continue }
            if (wall) { log("وقفت: الجدار ظهر بعد تبويب التحميل"); return }
            val pd = web.pillDump()
            opened = pd.isNotBlank()
            log("تأكيد فتح قسم التحميل: " + (if (opened) "اتفتح (" + pd.split("\n").size + " زرار جودة)" else "لسه مفتحش"))
            if (opened) break
            diag(web, log, "القسم لسه مفتحش")
            if (isStripped(web)) { val nw = reenterWatch(web, log); if (nw.isBlank()) return; w0 = nw; continue }
            log("القسم لسه مفتحش — بستنى 5ث وبحاول تاني")
            delay(5000)
        }
        if (!opened) { log("✗ قسم التحميل ما اتفتحش — مش هلمس سيرفرات (كانت هتروح لتبويب المشاهدة)"); return }
        var vkPick = ""
        log("هعمل ضغط مطوّل حقيقي على أيقونة النسخ جنب 1080p في «فائق السرعة» — زي ما عملته بإيدك")
        log("عدّادات: " + web.vkCounts().take(240))
        log("جوّه أزرار الجودات: ⏎ " + web.pillDeepDump().take(1000))
        val before = web.clipText()
        val lp = web.longPressCopyIcon()
        log("ضغط مطوّل: " + (if (lp.isBlank()) "مش لاقي الأيقونة" else lp.take(280)))
        log("تحت نقطة الضغط قبل اللمسة: ⏎ " + web.pointStack().ifBlank { "مفيش" }.take(600))
        if (lp.isNotBlank()) {
            kotlinx.coroutines.delay(400)
            log("تحت نقطة الضغط بعد اللمسة: ⏎ " + web.pointStack().ifBlank { "مفيش" }.take(600))
            log("الزرار بعد اللمسة: ⏎ " + web.vkAt1080().take(500))
            kotlinx.coroutines.delay(800)
            val hit = web.hitUnder()
            log("الـWebView تحت الضغط: " + (if (hit.isBlank()) "مفيش" else hit.take(240)))
            vkPick = pickClip(hit)
            val ct = web.clipText()
            if (ct.isNotBlank() && ct != before) log("الحافظة بعد الضغط: " + ct.take(240))
            if (vkPick.isBlank()) vkPick = pickClip(ct)
            if (vkPick.isBlank()) vkPick = pickClip(web.clipLog())
            if (vkPick.isBlank()) { log("شكل أيقونة النسخ: ⏎ " + web.copyIconDump().take(400)); log("دوال النسخ: ⏎ " + web.copyFnDump().take(300)) }
        }
        if (vkPick.isBlank()) {
            log("الضغط المطوّل ما جابش لينك — هقرا الـDOM")
            val icon = web.vkAt1080()
            if (icon.isNotBlank()) log("الأيقونة جنب 1080p في «فائق السرعة»: ⏎ " + icon.take(800))
            vkPick = pickAny(icon)
            val vkRaw = web.vkLinks()
            if (vkPick.isBlank() && vkRaw.isNotBlank()) log("لينكات vk في الأتريبيوتس: ⏎ " + vkRaw.take(600))
            if (vkPick.isBlank()) vkPick = pickVk(vkRaw)
        }
        if (vkPick.isBlank()) {
            log("هوك النسخ (سلبي): " + web.installClipWatch() + " | الفريمات: ⏎ " + web.frameDump().ifBlank { "مفيش فريمات" }.take(300))
            val hunt = web.vkHunt()
            if (hunt.isNotBlank()) log("بحث أعمق في الصفحة كلها: ⏎ " + hunt.take(700))
            vkPick = pickAny(hunt)
        }
        if (vkPick.isNotBlank()) {
            autoCopy(vkPick, log)
            log("✓ لينك vk من أيقونة النسخ جنب أعلى جودة — اتنسخ زي ما هو (مفيش لمسة ومفيش فتح)")
            return
        }
        log("مفيش لينك vk في أيقونات النسخ — هكمل على jetload")
        log("الخطوة 5/6: صف السيرفرات — الأزرار: " + web.labelsDump().take(200))
        var greenDone = false
        run {
            log("الصفحة الخضرا: مش هلمس أي زرار فيها — هقرا اللينك المكتوب في الصفحة وأاخد أعلى جودة")
            web.greenBoost(log)
            log("حساسات الجهاز الحقيقية على الصفحة الخضرا: " + web.sensorReport().take(300))
            log("أزرار الصفحة الخضرا وأتريبيوتسها (من غير لمس): ⏎ " + web.greenButtons().take(900))
            val d = bestFromPage(web, log, "الصفحة الخضرا")
            if (d.isNotBlank() && valid(d, log)) {
                pillFound.add(Found(kind(d), d, qOf(d), "الصفحة الخضرا"))
                greenDone = true
                log("✓ اتنسخ لينك الصفحة الخضرا قبل أي لمسة على jetload: " + d.take(100))
            } else if (d.isNotBlank()) log("اللينك اللي في الصفحة الخضرا ما عدّاش الفحص — هكمل عادي")
        }
        if (!greenDone) {
            log("مفيش لينك على صفحة الموقع — بوقف. (jetload متوقف تماماً، وأزرار الجودات بتوصل له فمش هلمسها)")
            return
        } else log("اللينك اتاخد من صفحة الموقع نفسها — مفيش أي دورة زيادة")
        if (gotDirect) { log("اللينك المباشر في إيدنا — مفيش داعي لأي سيرفر أو دورة تانية"); return }
        if (pillFound.isNotEmpty()) { log("لقيت لينك من الجودات — بوقف (مفيش حاجة للسيرفرات)"); return }
        val watchUrl = web.url()
        watchU = watchUrl
        val done = HashSet<String>()
        for (name in SERVERS) {
            if (done.size >= 5 || wall) break
            if (name == "Upload" && done.contains("Uqload")) continue
            pace(log, 2, "السيرفر $name")
            val before = web.hitList().toSet()
            val r = step(log, "سيرفر $name", "") { web.tapServer(name) }
            if (r.isBlank()) continue
            done.add(name)
            log("سيرفر $name: لمس " + r.take(110))
            delay(3500)
            curSrv = name
            if (web.url() == watchUrl || web.url().substringBefore("#") == watchUrl.substringBefore("#")) step(log, "أزرار $name", Unit) { pills(web, log, cands, 6) }
            drain(web, log, cands)
            val kinds = LinkedHashSet<String>()
            for (x in web.hitList()) if (!before.contains(x) && kind(x).isNotEmpty()) { kinds.add(kind(x)); if (!cands.containsKey(x)) cands[x] = 0 }
            for (x in harvest(web.html())) if (kind(x).isNotEmpty()) { kinds.add(kind(x)); if (!cands.containsKey(x)) cands[x] = 0 }
            if (isHome(web.url())) { log("سيرفر $name وداني للرئيسية — برجع للمشاهدة ومكمل"); returnToWatch(web, log); continue }
            log("سيرفر $name طلع: " + (if (kinds.isEmpty()) "لا ملف مباشر" else kinds.joinToString(",")) + " — الصفحة " + web.url().take(60))
            if (web.url() != watchUrl && web.url().substringBefore("#") != watchUrl.substringBefore("#")) {
                log("الخطوة 6/6: السيرفر $name فتح صفحة تانية في نفس التاب — بمشي عدّاد الصفحة والزرار")
                val found = step(log, "صفحة السيرفر", emptyList<String>()) { interstitial(web, log, web.url(), entryKind(web.url()).ifBlank { name }, false) }
                for (f in found) if (!cands.containsKey(f)) cands[f] = 0
                log("وقفت عند أول سيرفر فتح صفحة (من غير رجوع)")
                break
            }
        }
    }

    private val pillFound = ArrayList<Found>()

    /** inspect a candidate before showing it: host, path, content-type. Only clear failures reject. */
    private suspend fun valid(u: String, log: (String) -> Unit): Boolean {
        val host = try { URL(u).host.lowercase() } catch (_: Throwable) { "" }
        val adh = AD_HOSTS.any { host.contains(it) }
        val path = try { URL(u).path.lowercase() } catch (_: Throwable) { "" }
        val vid = path.endsWith(".mp4") || path.endsWith(".m4v") || path.endsWith(".webm") || path.endsWith(".mkv")
        val ref = try { webRef?.url() ?: "" } catch (_: Throwable) { "" }
        val ck = try { if (ref.isBlank()) "" else (android.webkit.CookieManager.getInstance().getCookie(ref) ?: "") } catch (_: Throwable) { "" }
        val ua = try { webRef?.wv?.settings?.userAgentString ?: "" } catch (_: Throwable) { "" }
        val pr = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Net.probe(u, ref, ck, ua) }
        val code = pr.substringBefore("|").toIntOrNull() ?: 0
        val ct = pr.split("|").getOrElse(1) { "" }.lowercase()
        val total = Regex("/(\\d+)").find(pr.split("|").getOrElse(2) { "" })?.groupValues?.get(1)?.toLongOrNull()
            ?: pr.split("|").getOrElse(2) { "" }.trim().toLongOrNull()
        val small = total != null && total > 2 && total < 20_000_000L && kind(u) == "direct"
        if (total != null) log("حجم الملف: " + (total / 1_000_000) + " MB")
        val jet = host.contains("jetload")
        if (jet) log("لينك jetload — متوقف تماماً، مش هستخدمه: " + host)
        val forb = code == 403 || code == 401
        val bad = jet || adh || small || (!forb && ((!vid && !ct.startsWith("video/")) || ct.startsWith("text/") || ct.contains("html") || ct.contains("json"))) || code == 404 || code == 410
        if (forb && !adh && !small) {
            val jsU = u.replace("\\", "\\\\").replace("'", "\\'")
            try { webRef?.js("(function(){try{window.__chk='جاري';fetch('" + jsU + "',{method:'GET',headers:{'Range':'bytes=0-1'},credentials:'include'}).then(function(r){window.__chk='رد '+r.status}).catch(function(e){window.__chk='فشل' });return 'بدأت'}catch(e){return 'مش قادر'}})()") } catch (_: Throwable) {}
            kotlinx.coroutines.delay(1800)
            val chk = try { webRef?.js("(function(){try{return window.__chk||''}catch(e){return ''}})()") ?: "" } catch (_: Throwable) { "" }
            val good = chk.contains("200") || chk.contains("206")
            if (good || vid) log("⬇ " + (webRef?.downloadIt(u) ?: ""))
            log("السيرفر رد " + code + " على طلب من برّه الجلسة. فحص من جوه الصفحة (بالجلسة والكوكيز): " + (if (chk.isBlank()) "ما اتقراش" else chk) + " ⇒ " + (if (good) "اللينك شغال، والرفض كان لطلبنا إحنا من غير جلسة" else "اللينك نفسه محتاج جلسة الموقع — لو فتحته برّه مش هينزل"))
        }
        if (!bad) autoCopy(u, log)
        log("فحص الرابط: host=" + host + " | مسار " + (if (vid) "ملف فيديو" else "مش ملف فيديو") + " | رد=" + (if (pr.isBlank()) "ما اتفحصش" else pr.take(80)) + " ⇒ " + (if (bad) "مرفوض" else if (code in 200..206) "سليم" else "مقبول (السيرفر ما سمحش بالفحص)"))
        return !bad
    }

    /** tap each quality pill by real touch (first group first), follow the page, read the direct file, come back */
    private suspend fun pillPhase(web: Web, log: (String) -> Unit) {
        val dump = web.pillDump()
        if (dump.isBlank()) { log("أزرار الجودة: مفيش عناصر 1080p/720p/480p/360p في الصفحة"); return }
        class P(val i: Int, val q: Int, val tag: String, val group: String, val size: String, val icon: String)
        val pills = ArrayList<P>()
        val rawOf = HashMap<Int, String>()
        var g = 0; var last = 99999
        for (line in dump.split("\n")) {
            val f = line.split("|", limit = 8); if (f.size < 8) continue
            val q = qOf(f[1]); val i = f[0].toIntOrNull() ?: continue
            if (q >= last) g++
            last = q
            val gname = f[4].ifBlank { "مجموعة ${g + 1}" }
            pills.add(P(i, q, f[2], gname, f[5], f[6])); rawOf[i] = f[7]
            log("قائمة الأزرار: [" + gname + "] " + f[1] + " | حجم " + f[5] + " | أيقونة " + f[6] + " | <" + f[2] + "> " + f[3] + " — " + f[7].take(140))
        }
        log("HTML قسم التحميل (مقصوص): " + web.sectionHtml())
        val gnames = pills.map { it.group }.distinct().sortedBy { if (it.contains("خارق")) 0 else 1 }
        log("المجموعات بالترتيب: " + gnames.joinToString(" ، ") + " — الأولوية للمجموعة اللي فيها «خارق»")
        val grp = pills.map { gnames.indexOf(it.group) }
        val okShape = gnames.any { it.contains("خارق") } && pills.any { it.q == 1080 }
        log("مطابقة الشكل المتوقع: عنوان «خارق السرعة» " + (if (gnames.any { it.contains("خارق") }) "موجود" else "مش موجود") + " | «فائق السرعة» " + (if (gnames.any { it.contains("فائق") }) "موجود" else "مش موجود") + " | أحجام: " + pills.joinToString(",") { it.q.toString() + "p=" + it.size })
        if (!okShape) log("⚠ الشكل مش مطابق للمتوقع — هكمل بحذر بحسب القائمة المقروءة فقط")
        val watch = web.url()
        watchU = watch
        for (gi in 0 until minOf(gnames.size, 3)) {
            if (pillFound.isNotEmpty() || wall) break
            var done = false
            for ((k, p) in pills.withIndex().sortedByDescending { it.value.q }) {
                if (grp[k] != gi || done || wall) continue
                pace(log, 2, "لمس جودة ${p.q}p مجموعة ${gi + 1}")
                val before = web.hitList().toSet()
                val hrefM = Regex("href=[\u0022\u0027]([^\u0022\u0027]*)").find(rawOf[p.i] ?: "")?.groupValues?.get(1) ?: ""
                val hh = try { if (hrefM.startsWith("http")) URL(hrefM).host.lowercase() else "" } catch (_: Throwable) { "" }
                log("فحص قبل اللمس: " + p.q + "p [" + p.group + "] <" + p.tag + "> href=" + (hrefM.ifBlank { "-" }).take(90) + " host=" + hh.ifBlank { "نفس الصفحة" })
                if (hh.isNotBlank() && (AD_HOSTS.any { hh.contains(it) } || !Regex("cimanow|forafile|jetload|vk|filemoon|uqload|freex2line|ok\\.ru|savefile").containsMatchIn(hh))) { log("تخطيت: الرابط رايح لـ $hh (مش موقع/ملف متوقع)"); continue }
                val r = step(log, "لمس جودة", "") { web.tapPill(p.i) }
                log("لمس ${p.q}p مجموعة ${gi + 1}: " + r.take(130))
                if (r.isBlank()) continue
                delay(3500)
                drain(web, log, HashMap())
                val now = web.url()
                log("بعد اللمس الصفحة: " + now.take(90))
                checkAdblock(web, log, "بعد لمس الجودة")
                val fresh = ArrayList<String>()
                if (now.substringBefore("#") != watch.substringBefore("#")) {
                    fresh += step(log, "صفحة الجودة", emptyList<String>()) { interstitial(web, log, now, entryKind(now).ifBlank { "صفحة" }, false) }
                }
                fresh += web.hitList().filter { !before.contains(it) }
                var d = fresh.firstOrNull { x -> try { kind(toDirect(x, log)).isNotEmpty() } catch (_: Throwable) { false } }?.let { toDirect(it, log) } ?: ""
                if (d.isNotBlank() && !valid(d, log)) d = ""
                log("نتيجة ${p.q}p مجموعة ${gi + 1}: " + (if (d.isBlank()) "ما طلعش ملف مباشر" else "✓ " + d.take(90)))
                if (now.substringBefore("#") != watch.substringBefore("#")) returnToWatch(web, log)
                if (d.isNotBlank()) {
                    pillFound.add(Found(kind(d), d, p.q, (if (kind(d) == "jetload") "Jetload" else "") + " " + p.group.replace("الجودات", "").trim() + " " + p.size))
                    done = true
                } else {
                    // re-dump so the data-rzp markers exist again after a reload
                    web.pillDump()
                }
            }
        }
    }

    private suspend fun gate(web: Web, log: (String) -> Unit, cands: MutableMap<String, Int>) {
        val t0 = System.currentTimeMillis()
        fun el() = (System.currentTimeMillis() - t0) / 1000
        log("البوابة: أنا على " + web.url().take(90))
        log("مراقبة window.open: " + web.js(OPENJS))
        val filmUrl = web.url()
        filmU = filmUrl
        val l1 = listOf("شاهد وحمل", "شاهد و حمل")
        log("الشاشة: " + web.js("(function(){return window.innerWidth+'x'+window.innerHeight+' CSS px, dpr '+window.devicePixelRatio})()") + " — WebView " + (web.wv?.width ?: 0) + "x" + (web.wv?.height ?: 0) + " px")
        pace(log, 2, "الخطوة 1/6 كليك «شاهد وحمل الان» على صفحة الفيلم")
        log("الخطوة 1/6: كليك «شاهد وحمل الان»")
        var c1 = web.tapLabel(l1)
        if (c1.isNotBlank()) log("كليك 1 (لمس حقيقي) على: " + c1.take(170))
        else log("كليك 1: مفيش عنصر «شاهد وحمل» في صفحة " + web.url().take(80) + " — أزرار الصفحة: " + web.labelsDump().take(200))
        delay(3000)
        drain(web, log, cands)
        fun moved(): Boolean = web.url() != filmUrl
        if (!moved() && c1.isNotBlank()) {
            log("اللمس ما نقلش الصفحة — بجرب كليك JS على نفس العنصر")
            c1 = web.clickLabel(l1)
            log("كليك 1 (JS): " + c1.take(120))
            delay(3000)
            drain(web, log, cands)
        }
        log("بعد الكليك الأول الصفحة: " + web.url().take(110))
        if (!moved() && !web.js(TXTJS).contains("سيتم")) {
            log("✗ كليك 1 فشل: الصفحة لسه صفحة الفيلم (مش معناها إن الزرار الأحمر مفقود) — الأزرار: " + web.labelsDump().take(200))
            return
        }
        // نفضل على صفحة البوابة: العدّاد والزرار الأحمر «مشاهدة وتحميل» هناك. ممنوع رجوع.
        log("الخطوة 2/6: وصلت صفحة البوابة")
        checkAdblock(web, log, "صفحة البوابة")
        pace(log, 2, "الخطوة 3/6 كليك الزرار الأحمر «مشاهدة وتحميل»")
        val s1 = System.currentTimeMillis()
        var redClicked = false
        while (System.currentTimeMillis() - s1 < 20_000L) {
            val sec = (System.currentTimeMillis() - s1) / 1000
            cleanAds(web, log)
            val r = step(log, "الزرار الأحمر", "") { web.tapLabel(RED) }
            if (r.isNotBlank() && !r.contains("سيتم")) {
                log("كليك (لمس) الزرار الأحمر بعد " + sec + "ث: " + r.take(170))
                redClicked = true
                break
            }
            if (sec % 5L == 0L) log("انتظار صفحة البوابة +" + sec + "ث — " + web.url().take(60) + " — " + (if (web.js(HUMANJS) == "1") "تحقق/عدّاد ظاهر — " else "") + web.js(TXTJS).take(70))
            delay(1000)
        }
        if (!redClicked) log("الزرار الأحمر ما ظهرش خلال 20ث (على صفحة البوابة نفسها) — الصفحة " + web.url().take(90) + " — الأزرار: " + web.labelsDump().take(250))
        else {
            delay(3000); drain(web, log, cands)
            step(log, "السيرفرات", Unit) { afterRed(web, log, cands) }
            return
        }

        var deadline = System.currentTimeMillis() + 120_000L
        var lastUrl = ""
        var clicks = 0
        var fails = 0
        var humanLogged = false
        var redTaps = 0
        var pillsDone = false
        var lastDirect = ""
        while (System.currentTimeMillis() < deadline) {
            val cur = web.url()
            if (cur != lastUrl) {
                lastUrl = cur
                log("الصفحة بقت: " + cur.take(100) + " — " + web.js(TXTJS).take(120))
                if (cur.contains("/watching/") || cur.contains("token=")) {
                    val tok = web.js(WATCHJS)
                    log("توكن: " + (if (tok.isBlank()) "مش موجود" else tok.take(40)))
                    if (!pillsDone) { pillsDone = true; step(log, "قراءة الأزرار", Unit) { pills(web, log, cands) } }
                    if (cands.keys.any { kind(it).isNotEmpty() || it.contains("vk.") || it.contains("jetload") }) return
                }
            }
            if (!pillsDone) {
                val pr = step(log, "قراءة الأزرار", "") { web.js(PILLJS) }
                if (pr.isNotBlank()) {
                    pillsDone = true
                    step(log, "قراءة الأزرار", Unit) { pills(web, log, cands) }
                    if (cands.isNotEmpty()) return
                }
            }
            cleanAds(web, log)
            if (redTaps < 3) {
                val rb = step(log, "الزرار الأحمر", "") { web.tapLabel(RED) }
                if (rb.isNotBlank() && !rb.contains("سيتم")) {
                    redTaps++
                    log("كليك (لمس) الزرار الأحمر (حلقة رئيسية): " + rb.take(170))
                    delay(3000); drain(web, log, cands)
                    step(log, "السيرفرات", Unit) { afterRed(web, log, cands) }
                    return
                }
            }
            val bi = step(log, "زرار التحميل", "") { web.js(CDJS) }
            if (bi.isBlank() && web.js(HUMANJS) == "1") {
                if (!humanLogged) {
                    humanLogged = true
                    log("تحقق بشري/عدّاد على " + cur.take(80) + " — شوف النافذة وحله لو مطلوب")
                    deadline = maxOf(deadline, System.currentTimeMillis() + 300_000L)
                }
                delay(2000)
                continue
            }
            if (bi.isNotBlank()) {
                val p = bi.split('\u0001')
                val href = p.getOrNull(0).orEmpty()
                val blocked = p.getOrNull(2).orEmpty() == "1"
                val cd = p.getOrNull(3).orEmpty().toIntOrNull() ?: 0
                val httpHref = href.startsWith("http")
                if (blocked || !httpHref) {
                    log("downloadbtn موجود بس href مش http أو مقفول — مش بستنى عدّاد، بدور على الزرار الأحمر")
                    delay(1500)
                    continue
                }
                if (href != lastDirect) {
                    lastDirect = href
                    log("فتح href الزرار في نفس الجلسة: " + href.take(110))
                    web.load(href, 3000, 30000)
                    drain(web, log, cands)
                    continue
                }
                if (clicks < 4 && web.clickSelector("a.downloadbtn")) {
                    clicks++
                    log("كليك a.downloadbtn رقم $clicks")
                    delay(2500)
                    drain(web, log, cands)
                    continue
                }
                fails++
                log("استراتيجية فاشلة رقم $fails على " + cur.take(70))
                if (fails >= 2) { log("وقفت المسار: استراتيجيتين فشلوا"); break }
            } else {
                val rr = web.clickLabel(listOf("مشاهدة وتحميل", "مشاهدة و تحميل", "مشاهده وتحميل", "مشاهدة والتحميل"))
                if (rr.isNotBlank() && !rr.contains("سيتم")) log("إعادة كليك الزرار الأحمر: " + rr.take(120))
            }
            delay(2500)
        }
        for (u in harvest(web.html())) if (!cands.containsKey(u)) cands[u] = 0
        log("انتهى المسار: كليكات $clicks — روابط مرشحة " + cands.size)
    }
}

    /** أعلى جودة الأول، وجوه «فائق السرعة» الأول — زي ما طلب */
    internal fun pickVk(raw: String): String {
        if (raw.isBlank()) return ""
        for (q in listOf("1080", "720", "480", "360")) {
            for (g in listOf("فائق", "عالي", "خارج", "?")) {
                for (line in raw.split("\n")) {
                    val p = line.split("|")
                    if (p.size < 3 || p[0] != q) continue
                    if (g != "?" && p[1] != g) continue
                    var v = p[2]
                    if (v.startsWith("//")) v = "https:" + v
                    if (!v.startsWith("http")) v = "https://" + v
                    if (v.contains("vk.com/doc") || v.contains("vk.com/video")) return v
                }
            }
        }
        return ""
    }

/** أول لينك vk في نص البحث، وبيقدّم اللي جنبه 1080 */
internal fun pickAny(raw: String): String {
    if (raw.isBlank()) return ""
    val re = Regex("""(?:https?:)?//?(?:m\.)?vk\.com/doc\d+_\d+""")
    fun norm(s: String): String {
        var v = s.trim()
        if (v.startsWith("//")) v = "https:" + v
        if (!v.startsWith("http")) v = "https://" + v
        return v
    }
    val lines = raw.split("\n")
    for (l in lines) if (l.contains("1080")) { val m = re.find(l); if (m != null) return norm(m.value) }
    for (l in lines) { val m = re.find(l); if (m != null) return norm(m.value) }
    return ""
}

/** من نص الحافظة: لينك mp4 (زي psv4.vkuserphoto.ru/s/v1/d/...) أو vk.com/doc — بالمطابقة بالشكل مش بالنص */
internal fun pickClip(raw: String): String {
    if (raw.isBlank()) return ""
    val mp4 = Regex("""https?://[^\s"'<>]+?\.mp4[^\s"'<>]*""", RegexOption.IGNORE_CASE).find(raw)?.value
    if (mp4 != null) return mp4.trim()
    val vk = Regex("""(?:https?:)?//?(?:m\.)?vk\.com/(?:doc|video)\d+_\d+""").find(raw)?.value
    if (vk != null) { var v = vk; if (v.startsWith("//")) v = "https:" + v; if (!v.startsWith("http")) v = "https://" + v; return v }
    return pickAny(raw)
}
