import re,sys,time,json
from playwright.sync_api import sync_playwright

LOG=[]
def log(*a):
    s=' '.join(str(x) for x in a); LOG.append(s); print(s,flush=True)

TITLE_KEYS=('شاهد وحمل','شاهد و حمل')
CHALLENGE=('cf-challenge','challenge-platform','just a moment','checking your browser','turnstile','captcha')

def txt(page):
    try: return page.inner_text('body')[:400].replace('\n',' | ')
    except Exception as e: return 'ERR '+str(e)

def challenge(page,html):
    low=(html or '').lower()
    return [k for k in CHALLENGE if k in low]

def main():
    with sync_playwright() as p:
        b=p.chromium.launch(headless=True,args=['--no-sandbox'])
        ctx=b.new_context(locale='ar-EG',viewport={'width':412,'height':900},
            user_agent='Mozilla/5.0 (Linux; Android 13; SM-A536B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36')
        page=ctx.new_page()
        hits=[]
        page.on('request',lambda r: hits.append(r.url) if re.search(r'/api/videos/stream|bysetayico|\.mp4|downloadbtn',r.url,re.I) else None)
        ctx.on('page',lambda pg: pg.on('request',lambda r: hits.append('POPUP '+r.url) if re.search(r'/api/videos/stream|bysetayico|\.mp4',r.url,re.I) else None))
        # 0 runner ip
        try:
            page.goto('https://api.ipify.org?format=json',timeout=30000)
            log('RUNNER_IP',page.inner_text('body'))
        except Exception as e: log('IP_ERR',e)
        # 1 home
        r=page.goto('https://cimanow.cc/',wait_until='domcontentloaded',timeout=60000)
        time.sleep(3)
        html=page.content()
        log('HOME status',r.status if r else None,'len',len(html),'url',page.url)
        log('HOME challenge',challenge(page,html))
        log('HOME text',txt(page))
        # 2 find movie link
        hrefs=[h for h in page.eval_on_selector_all('a','els=>els.map(e=>e.href)') if h and 'mission-impossible' in h.lower()]
        log('HOME mission links',len(hrefs))
        for h in hrefs[:6]: log('  href',h)
        target=next((h for h in hrefs if 'final' in h.lower()),hrefs[0] if hrefs else None)
        if not target:
            for n in range(2,8):
                u=f'https://cimanow.cc/page/{n}/'
                try:
                    r=page.goto(u,wait_until='domcontentloaded',timeout=45000)
                    time.sleep(2)
                    hh=page.eval_on_selector_all('a','els=>els.map(e=>e.href)')
                    cand=[h for h in hh if h and 'mission-impossible' in h.lower()]
                    log('page',n,'status',r.status if r else None,'mission links',len(cand))
                    if cand:
                        target=next((h for h in cand if 'final' in h.lower()),cand[0]); break
                except Exception as e:
                    log('page',n,'ERR',e)
        if not target:
            log('RESULT FAIL step=find_movie_page reason=no link on listing pages'); b.close(); return
        log('MOVIE_URL',target)
        # 3 movie page
        r=page.goto(target,wait_until='domcontentloaded',timeout=60000)
        time.sleep(3)
        html=page.content()
        log('MOVIE status',r.status if r else None,'len',len(html),'challenge',challenge(page,html))
        log('MOVIE text',txt(page))
        if challenge(page,html):
            log('RESULT FAIL step=movie_page reason=challenge page'); b.close(); return
        # 4 click شاهد وحمل
        clicked=False
        for k in TITLE_KEYS+('مشاهدة',):
            try:
                loc=page.get_by_text(k,exact=False).first
                if loc.count()>0:
                    loc.click(timeout=8000); clicked=True; log('CLICK',k,'ok','url',page.url); break
            except Exception as e: log('CLICK',k,'err',str(e)[:120])
        if not clicked:
            log('RESULT FAIL step=watch_button reason=button not found')
        time.sleep(5)
        log('AFTER_WATCH url',page.url,'len',len(page.content()))
        log('AFTER_WATCH text',txt(page))
        # 5 loop: countdown -> a.downloadbtn -> Download
        t0=time.time(); dl=0; dn=0
        while time.time()-t0<120:
            if any('/api/videos/stream' in h for h in hits):
                log('GOT_STREAM'); break
            try:
                if page.locator('a.downloadbtn').count()>0:
                    page.locator('a.downloadbtn').first.click(timeout=5000); dl+=1
                    log('CLICK downloadbtn',dl,'url',page.url); time.sleep(4); continue
            except Exception as e: log('downloadbtn err',str(e)[:100])
            try:
                ok=False
                for k in ('Download','تحميل'):
                    if page.get_by_text(k,exact=False).count()>0:
                        page.get_by_text(k,exact=False).first.click(timeout=5000); ok=True; dn+=1; log('CLICK',k,dn,'url',page.url); break
                if ok: time.sleep(4); continue
            except Exception as e: log('download click err',str(e)[:100])
            time.sleep(2)
        log('FINAL url',page.url)
        log('FINAL text',txt(page))
        st=[h for h in hits if '/api/videos/stream' in h]
        log('STREAM_HITS',len(st))
        for h in st[:5]: log('  stream',h)
        log('ALL_HITS',len(hits))
        for h in hits[:15]: log('  hit',h)
        if st: log('RESULT OK stream_url',st[0])
        else: log('RESULT FAIL step=gate reason=no stream url captured')
        b.close()
main()
