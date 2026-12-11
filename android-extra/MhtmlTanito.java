package __PACKAGE__;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.io.ByteArrayInputStream;

/**
 * 👆 TANÍTÓ MÓD (v1.15): az oldal ugyanabban az asztali nézetben (1280×720, asztali böngésző-azonosító, reklámszűrő),
 * ahogy a mentés látja – a képernyő tetején, a teljes szélességre kicsinyítve. Görgetni, csippentve nagyítani lehet;
 * egy rövid koppintás viszont NEM jut el az oldalhoz: helyette az app megnézi, milyen elem van az ujj alatt
 * (kijelölő, szöveg, keret-e, a koppintás helye 1280×720-as koordinátában), körberajzolja, és elküldi a JS-nek.
 * A JS ebből rules.txt-sort készít (👆 kattintson rá · 🧹 tüntesse el · 📍 koordináta).
 */
final class MhtmlTanito {

    interface Esemeny {
        void esemeny(String tipus, String adat);
    }

    interface Valasz {
        void valasz(String json);
    }

    private static MhtmlTanito aktiv;

    static synchronized boolean fut() {
        return aktiv != null;
    }

    private final Activity act;
    private final MhtmlMento.Beall b;
    private final String url;
    private final Esemeny cb;
    private final Handler h = new Handler(Looper.getMainLooper());
    private ViewGroup szulo;
    private WebView w;
    private boolean betoltve = false;
    private float leX;
    private float leY;
    private long leIdo;
    private boolean tobbUjj = false;

    private MhtmlTanito(Activity act, MhtmlMento.Beall b, String url, Esemeny cb) {
        this.act = act;
        this.b = b;
        this.url = url;
        this.cb = cb;
    }

    /** Indítás (bármelyik szálról). false: már fut egy tanító vagy egy mentés. */
    static boolean indit(Activity act, MhtmlMento.Beall b, String url, Esemeny cb) {
        synchronized (MhtmlTanito.class) {
            if (aktiv != null || MhtmlMento.fut()) {
                return false;
            }
            aktiv = new MhtmlTanito(act, b, url, cb);
        }
        final MhtmlTanito t = aktiv;
        act.runOnUiThread(() -> {
            try {
                t.start();
            } catch (Throwable e) {
                t.cb.esemeny("hiba", "A böngésző nem indult: " + TartalomSzolgaltatas.hibaSzoveg(e));
                bezar();
            }
        });
        return true;
    }

    /** A nézet magassága a képernyőn (px) – a JS ez alá teszi a panelt. */
    static int nezetMagassag(Activity act) {
        int kepW = act.getResources().getDisplayMetrics().widthPixels;
        return Math.round(kepW * 720f / 1280f);
    }

    private void start() {
        szulo = act.findViewById(android.R.id.content);
        if (szulo == null) {
            cb.esemeny("hiba", "Nincs hova tenni a böngészőt");
            bezar();
            return;
        }
        float dens = act.getResources().getDisplayMetrics().density;
        int kepW = act.getResources().getDisplayMetrics().widthPixels;
        int szel = Math.round(1280 * dens);
        int mag = Math.round(720 * dens);
        w = new WebView(act);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadsImagesAutomatically(true);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setUserAgentString(MhtmlMento.UA_ASZTALI);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(false);
        s.setSupportZoom(true);                      // csippentéssel nagyítható (a kis X gombokhoz)
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(w, true);
        w.setWebViewClient(new Kliens());
        w.setOnTouchListener(this::erintes);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(szel, mag);
        float sc = Math.min(1f, (float) kepW / szel);
        w.setPivotX(0);
        w.setPivotY(0);
        w.setScaleX(sc);
        w.setScaleY(sc);
        w.setElevation(1000f);
        szulo.addView(w, lp);
        cb.esemeny("lepes", "⏳ Betöltés…");
        w.loadUrl(url);
    }

    /** Görgetés, csippentés: az oldalé. Rövid, egyujjas koppintás: a miénk (az oldal nem kapja meg). */
    private boolean erintes(View v, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                leX = e.getX();
                leY = e.getY();
                leIdo = SystemClock.uptimeMillis();
                tobbUjj = false;
                return false;
            case MotionEvent.ACTION_POINTER_DOWN:
                tobbUjj = true;
                return false;
            case MotionEvent.ACTION_UP:
                float tures = 14 * act.getResources().getDisplayMetrics().density / Math.max(0.05f, w.getScaleX());
                boolean koppintas = !tobbUjj && SystemClock.uptimeMillis() - leIdo < 450
                        && Math.abs(e.getX() - leX) < tures && Math.abs(e.getY() - leY) < tures;
                if (!koppintas || !betoltve) {
                    return false;
                }
                MotionEvent c = MotionEvent.obtain(e);
                c.setAction(MotionEvent.ACTION_CANCEL);      // az oldal ne kattintson
                w.onTouchEvent(c);
                c.recycle();
                float fx = e.getX() / Math.max(1, w.getWidth());
                float fy = e.getY() / Math.max(1, w.getHeight());
                js(PICK + "(" + fx + "," + fy + ")", json -> cb.esemeny("valasztas", json));
                return true;
            default:
                return false;
        }
    }

    private final class Kliens extends WebViewClient {
        @Override
        public void onPageFinished(WebView v, String u) {
            if (v != w || u == null || u.startsWith("about:") || betoltve) {
                return;
            }
            betoltve = true;
            cb.esemeny("betoltve", MhtmlMento.hostOf(u));
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            try {
                if (!r.isForMainFrame() && MhtmlMento.tiltott(r.getUrl().getHost(), b)) {
                    return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                }
            } catch (Exception ignore) {
                // mehet
            }
            return null;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            if (betoltve && r.isForMainFrame()) {            // a kattintás ne vigye el másik oldalra
                return true;
            }
            String sc = r.getUrl() == null ? "" : String.valueOf(r.getUrl().getScheme());
            return !(sc.equals("http") || sc.equals("https"));
        }

        @Override
        public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
            if (r.isForMainFrame() && !betoltve) {
                cb.esemeny("hiba", "Nem tölthető be: " + e.getDescription());
            }
        }

        @Override
        public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            w = null;
            try {
                if (szulo != null) {
                    szulo.removeView(v);
                }
                v.destroy();
            } catch (Exception ignore) {
                // nem végzetes
            }
            cb.esemeny("hiba", "A böngésző-folyamat leállt (kevés memória?)");
            bezar();
            return true;
        }
    }

    private void js(String kod, Valasz v) {
        if (w == null) {
            v.valasz("null");
            return;
        }
        w.evaluateJavascript(kod, r -> {
            Object o = null;
            try {
                o = r == null ? null : Tartalom.Json.olvas(r);
            } catch (Exception ignore) {
                // marad null
            }
            v.valasz(o instanceof String ? (String) o : "null");
        });
    }

    /** A kiválasztott elemmel: szulo · kattint · elrejt (kijelölő) · ujra (újratöltés). Válasz: JSON szöveg. */
    static void muvelet(String mit, String kijelolo, Valasz v) {
        final MhtmlTanito t;
        synchronized (MhtmlTanito.class) {
            t = aktiv;
        }
        if (t == null) {
            v.valasz("null");
            return;
        }
        t.act.runOnUiThread(() -> {
            switch (mit) {
                case "szulo":
                    t.js(INFO_FN + ";(function(){var e=window.__ckSel;if(!e)return null;var p=e.parentElement;"
                            + "if(!p||p===e.ownerDocument.documentElement||p===e.ownerDocument.body){var fr=e.ownerDocument.defaultView.frameElement;"
                            + "if(fr)p=fr;else return JSON.stringify({vege:1});}"
                            + "return __ckInfo(p,window.__ckT?window.__ckT.x:0,window.__ckT?window.__ckT.y:0);})()", v);
                    break;
                case "kattint":
                    t.js("(function(){var e=window.__ckKat||window.__ckSel;if(!e)return JSON.stringify({db:0});" + KIEMEL_LE
                            + "try{e.click();}catch(x){}return JSON.stringify({db:1});})()", v);
                    break;
                case "elrejt":
                    t.js("(function(){var n=0;" + KIEMEL_LE + "var docs=[document];try{document.querySelectorAll('iframe').forEach(function(f){"
                            + "try{if(f.contentDocument)docs.push(f.contentDocument);}catch(x){}});}catch(x){}"
                            + "docs.forEach(function(d){try{d.querySelectorAll(" + MhtmlMento.jsStr(kijelolo) + ").forEach(function(e){e.remove();n++;});}catch(x){}});"
                            + "return JSON.stringify({db:n});})()", v);
                    break;
                case "ujra":
                    t.betoltve = false;
                    if (t.w != null) {
                        t.cb.esemeny("lepes", "⏳ Újratöltés…");
                        t.w.loadUrl(t.url);
                    }
                    v.valasz("{\"ok\":1}");
                    break;
                default:
                    v.valasz("null");
            }
        });
    }

    static void bezar() {
        final MhtmlTanito t;
        synchronized (MhtmlTanito.class) {
            t = aktiv;
            aktiv = null;
        }
        if (t == null) {
            return;
        }
        t.h.removeCallbacksAndMessages(null);
        t.act.runOnUiThread(() -> {
            if (t.w != null) {
                try {
                    t.w.stopLoading();
                    if (t.szulo != null) {
                        t.szulo.removeView(t.w);
                    }
                    t.w.destroy();
                } catch (Exception ignore) {
                    // nem végzetes
                }
                t.w = null;
            }
        });
    }

    // ------------------------------------------------------------------ a JS-oldal

    /** A korábbi kiemelés levétele. */
    static final String KIEMEL_LE = "try{var o=window.__ckKi;if(o&&o.e){o.e.style.outline=o.o;o.e.style.outlineOffset=o.f;}}catch(x){}window.__ckKi=null;";

    /**
     * __ckInfo(elem, x, y): kijelölő (egyedi CSS), szöveg, keret-e, méret, a kattintható ős (gomb/link) kijelölője és szövege;
     * az elemet körberajzolja. JSON szöveget ad vissza.
     */
    static final String INFO_FN = "function __ckInfo(e,x,y){if(!e)return null;"
            + "function es(s){return (window.CSS&&CSS.escape)?CSS.escape(s):String(s).replace(/([^\\w-])/g,'\\\\$1');}"
            + "function jo(c){return !!c&&c.length<=40&&/^[A-Za-z][A-Za-z_-]*[0-9]?$/.test(c);}"
            + "function egy(d,s){try{return d.querySelectorAll(s).length==1;}catch(x){return false;}}"
            + "function sel(e){var d=e.ownerDocument;if(e.id&&jo(e.id)&&egy(d,'#'+es(e.id)))return '#'+es(e.id);"
            + "var tag=e.tagName.toLowerCase();var at=['aria-label','title','data-testid','data-test','name'];"
            + "for(var i=0;i<at.length;i++){var v=e.getAttribute(at[i]);if(v&&v.length<60){var s=tag+'['+at[i]+'=\"'+v.replace(/\"/g,'\\\\\"')+'\"]';if(egy(d,s))return s;}}"
            + "var parts=[],cur=e;while(cur&&cur.nodeType==1&&cur!==d.documentElement&&parts.length<7){var p=cur.tagName.toLowerCase();"
            + "if(cur.id&&jo(cur.id)){parts.unshift('#'+es(cur.id));var s1=parts.join(' > ');if(egy(d,s1))return s1;break;}"
            + "var cl=[].filter.call(cur.classList||[],jo).slice(0,2);if(cl.length)p+='.'+cl.map(es).join('.');"
            + "var par=cur.parentElement;if(par){var tobb=[].filter.call(par.children,function(c){try{return c.matches(p);}catch(x){return false;}});"
            + "if(tobb.length>1){var n=1,c=cur;while((c=c.previousElementSibling))if(c.tagName==cur.tagName)n++;p+=':nth-of-type('+n+')';}}"
            + "parts.unshift(p);var s2=parts.join(' > ');if(egy(d,s2))return s2;cur=par;}return parts.join(' > ');}"
            + "function szov(e){return String(e.innerText||e.value||e.getAttribute('aria-label')||e.getAttribute('title')||'').replace(/\\s+/g,' ').trim();}"
            + KIEMEL_LE
            + "window.__ckSel=e;window.__ckKi={e:e,o:e.style.outline,f:e.style.outlineOffset};"
            + "e.style.outline='4px solid #ff00ff';e.style.outlineOffset='-2px';"
            + "var kat=e.closest?e.closest('button,a,[role=button],input[type=button],input[type=submit],[onclick]'):null;window.__ckKat=kat||e;"
            + "var r=e.getBoundingClientRect(),fr=null;try{fr=e.ownerDocument.defaultView.frameElement;}catch(x){}"
            + "var t=szov(e),kt=kat?szov(kat):'';"
            + "return JSON.stringify({tag:e.tagName.toLowerCase(),szoveg:t.slice(0,80),hossz:t.length,kijelolo:sel(e),"
            + "kat:kat?sel(kat):'',katSzoveg:kt.slice(0,60),katHossz:kt.length,"
            + "keret:e.tagName=='IFRAME',keretben:!!fr,meret:Math.round(r.width)+'×'+Math.round(r.height),"
            + "x:Math.round(x),y:Math.round(y),vw:window.innerWidth,vh:window.innerHeight});}";

    /** Koppintás → elem: a nézet arányos helyéből (fx, fy) a látható tartomány (nagyítás) szerinti CSS-koordináta. */
    static final String PICK = "(function(fx,fy){" + INFO_FN
            + "var vv=window.visualViewport;var x=vv?vv.offsetLeft+fx*vv.width:fx*window.innerWidth;"
            + "var y=vv?vv.offsetTop+fy*vv.height:fy*window.innerHeight;window.__ckT={x:x,y:y};"
            + "var e=document.elementFromPoint(x,y);"
            + "if(e&&e.tagName=='IFRAME'){try{var d=e.contentDocument;if(d){var q=e.getBoundingClientRect();var b2=d.elementFromPoint(x-q.left,y-q.top);if(b2)e=b2;}}catch(z){}}"
            + "return __ckInfo(e,x,y);})";
}
