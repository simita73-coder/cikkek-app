package __PACKAGE__;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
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
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 💾 MHTML mentés a telefonon (v1.9) – a laptopos URL_to_MHTML (Playwright) lépései Android WebView-val:
 * betöltés asztali nézetben (1280×720, mint a Playwright alapja) → várakozás → rules.txt kattintások →
 * általános süti-gombok → maradék süti-sávok eltüntetése → lassú görgetés (a később töltődő képekért) →
 * mentés MHTML-be (a WebView ugyanazzal a Chromium-motorral menti, mint a laptopos program).
 * Reklámszűrő: a reklám- és mérőszolgáltatók kéréseit üres válasszal zárja le (kisebb fájl, kevesebb felugró).
 * A WebView a fő felület mögé kerül (nem látszik), vagy kérésre kicsinyítve fölé (👁 látható mentés).
 */
final class MhtmlMento {

    static final String UA_ASZTALI = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
            + "Chrome/131.0.0.0 Safari/537.36";

    /** A laptopos program általános gombjai, kibővítve (a hosszabbak elöl). */
    static final String[] SUTI_GOMBOK = {
            "Mindet elfogadom", "Az összes elfogadása", "Összes elfogadása", "Minden elfogadása", "Minden süti elfogadása",
            "Minden sütő elfogadása", "Elfogadom az összeset", "Elmúltam 18 éves", "Accept all cookies", "Accept all",
            "Allow all", "Elfogadom", "Elfogadás", "Egyetértek", "Hozzájárulok", "Elfogad", "Rendben", "I agree", "Agree", "Accept"
    };

    /** Reklám- és mérőszolgáltatók (a domain és minden aldomainje). */
    static final String[] REKLAM = {
            "doubleclick.net", "googlesyndication.com", "googleadservices.com", "googletagservices.com", "googletagmanager.com",
            "google-analytics.com", "adservice.google.com", "adnxs.com", "criteo.com", "criteo.net", "taboola.com", "outbrain.com",
            "gemius.pl", "hotjar.com", "scorecardresearch.com", "pubmatic.com", "rubiconproject.com", "amazon-adsystem.com",
            "teads.tv", "smartadserver.com", "adform.net", "adsrvr.org", "casalemedia.com", "openx.net", "yieldlab.net",
            "moatads.com", "quantserve.com", "facebook.net", "connect.facebook.net", "chartbeat.com", "chartbeat.net",
            "adocean.pl", "cdn.onesignal.com", "onesignal.com", "pushwoosh.com", "sharethrough.com", "33across.com",
            "lijit.com", "sovrn.com", "bidswitch.net", "3lift.com", "media.net", "rlcdn.com", "id5-sync.com", "seedtag.com",
            "googleoptimize.com", "clarity.ms", "mgid.com", "revcontent.com", "dable.io", "adhese.com", "stroeerdigitalgroup.de",
            "admanmedia.com", "ad.gt", "adx.ws", "cxense.com", "permutive.com", "permutive.app", "doubleverify.com",
            "adsafeprotected.com", "imasdk.googleapis.com"
    };

    /** Süti-ablak (hozzájárulás-kezelő) szolgáltatók – csak külön kapcsolóval (van oldal, ami nélkülük nem jelenik meg). */
    static final String[] SUTI_SZOLG = {
            "cookielaw.org", "onetrust.com", "cookiebot.com", "consensu.org", "quantcast.com", "didomi.io", "usercentrics.eu",
            "privacy-mgmt.com", "sourcepoint.com", "trustarcdn.com", "trustarc.com", "cookiepro.com", "iubenda.com",
            "cookieyes.com", "consentmanager.net", "funding-choices", "fundingchoicesmessages.google.com"
    };

    // ------------------------------------------------------------------ beállítások, szabályok

    static final class Beall {
        int varasMs = 2000;            // betöltés után ennyit vár
        int idokorlatMs = 45000;       // eddig vár a betöltésre (utána a betöltött részt menti)
        boolean reklam = true;         // 🚫 reklámszűrő
        boolean sutiSzolg = false;     // 🍪 süti-ablak szolgáltatók tiltása
        boolean sutiGombok = true;     // az általános „Elfogadom” gombok
        boolean tisztit = true;        // a maradék süti-sávok eltüntetése
        boolean gorget = true;         // ⬇ lassú görgetés a képekért
        boolean asztali = true;        // 🖥 asztali nézet (1280×720)
        boolean lathato = false;       // 👁 mentés közben látszik az oldal
        Set<String> sajatReklam = new HashSet<>();   // a reklam.txt domainjei
    }

    /** Egy rules.txt sor (a laptopos URL_to_MHTML / BMv3 formátuma, plusz css). */
    static final class Szabaly {
        String domain = "";
        String tipus = "";             // szoveg | coord | delay | css | click (v1.15)
        String szoveg = "";
        float x;
        float y;
        double mp = 1.0;
        String css = "";

        @Override
        public String toString() {
            switch (tipus) {
                case "coord": return domain + " | coord | " + x + ", " + y;
                case "delay": return domain + " | delay | " + mp;
                case "css": return domain + " | css | " + css;
                case "click": return domain + " | click | " + css;
                default: return domain + " | " + szoveg + " | " + mp;
            }
        }
    }

    /**
     * rules.txt:  domain | gomb szövege [| várakozás mp]   ·   domain | coord | x, y   ·   domain | delay | mp
     * ·  domain | css | CSS-kijelölő (az elemek eltávolítása)   ·   domain | click | CSS-kijelölő (kattintás, v1.15)
     * ·  #-tel kezdődő sor: kikapcsolva.
     */
    static List<Szabaly> szabalyok(String szoveg) {
        List<Szabaly> l = new ArrayList<>();
        if (szoveg == null) {
            return l;
        }
        for (String sor : szoveg.split("\r?\n")) {
            String s = sor.trim();
            if (s.isEmpty() || s.startsWith("#")) {
                continue;
            }
            String[] p = s.split("\\|");
            if (p.length < 2) {
                continue;
            }
            Szabaly r = new Szabaly();
            r.domain = p[0].trim().toLowerCase(Locale.ROOT).replaceFirst("^https?://", "").replaceFirst("^www\\.", "");
            String c = p[1].trim();
            String cl = c.toLowerCase(Locale.ROOT);
            String har = p.length >= 3 ? p[2].trim() : "";
            if (r.domain.isEmpty() || c.isEmpty()) {
                continue;
            }
            try {
                if (cl.equals("coord") || cl.equals("koord")) {
                    String[] xy = har.split("[,;]");
                    if (xy.length < 2) {
                        continue;
                    }
                    r.tipus = "coord";
                    r.x = Float.parseFloat(xy[0].trim());
                    r.y = Float.parseFloat(xy[1].trim());
                } else if (cl.equals("delay") || cl.equals("másodperc") || cl.equals("varj") || cl.equals("várj")) {
                    r.tipus = "delay";
                    r.mp = Double.parseDouble(har.replace(',', '.'));
                } else if (cl.equals("css") || cl.equals("click") || cl.equals("kattint")) {
                    if (har.isEmpty()) {
                        continue;
                    }
                    r.tipus = cl.equals("css") ? "css" : "click";
                    r.css = String.join("|", Arrays.copyOfRange(p, 2, p.length)).trim();   // a kijelölőben lehet „|” is
                } else {
                    r.tipus = "szoveg";
                    r.szoveg = c;
                    if (!har.isEmpty()) {
                        r.mp = Double.parseDouble(har.replace(',', '.'));
                    }
                }
            } catch (NumberFormatException e) {
                continue;
            }
            l.add(r);
        }
        return l;
    }

    /** Az adott oldalra illő szabályok (a laptopos program szerint: a szabály domainje szerepel a host-ban). */
    static List<Szabaly> illo(List<Szabaly> l, String host) {
        String h = host == null ? "" : host.toLowerCase(Locale.ROOT);
        List<Szabaly> o = new ArrayList<>();
        for (Szabaly r : l) {
            if (!r.domain.isEmpty() && h.contains(r.domain)) {
                o.add(r);
            }
        }
        return o;
    }

    /** reklam.txt: soronként egy domain (# megjegyzés). */
    static Set<String> domainLista(String szoveg) {
        Set<String> s = new HashSet<>();
        if (szoveg == null) {
            return s;
        }
        for (String sor : szoveg.split("\r?\n")) {
            String d = sor.replaceAll("#.*$", "").trim().toLowerCase(Locale.ROOT).replaceFirst("^https?://", "").replaceFirst("^www\\.", "");
            int p = d.indexOf('/');
            if (p >= 0) {
                d = d.substring(0, p);
            }
            if (!d.isEmpty()) {
                s.add(d);
            }
        }
        return s;
    }

    static boolean tiltott(String host, Beall b) {
        if (host == null || host.isEmpty()) {
            return false;
        }
        String h = host.toLowerCase(Locale.ROOT);
        if (b.reklam && (illik(h, Arrays.asList(REKLAM)) || illik(h, b.sajatReklam))) {
            return true;
        }
        return b.sutiSzolg && illik(h, Arrays.asList(SUTI_SZOLG));
    }

    private static boolean illik(String h, Iterable<String> l) {
        for (String d : l) {
            if (h.equals(d) || h.endsWith("." + d) || (!d.contains(".") && h.contains(d))) {
                return true;
            }
        }
        return false;
    }

    /** A Vivaldi MHTML Mentő fájlneve: dátum_cím(60)_id<azonosító>_domain(30).mhtml (a 📄 gomb így találja meg). */
    static String fajlnev(String datum, String cim, String id, String url) {
        String host = hostOf(url).replaceFirst("^www\\.", "");
        if (host.length() > 30) {
            host = host.substring(0, 30);
        }
        String d = datum != null && datum.length() >= 10 ? datum.substring(0, 10) : Gyujto.most("yyyy-MM-dd");
        String c = (cim == null ? "" : cim).replaceAll("[<>:\"/\\\\|?*\\x00-\\x1f]", "_").trim();
        if (c.length() > 60) {
            c = c.substring(0, 60).trim();
        }
        if (c.length() <= 2) {
            c = "cikk";
        }
        return d + "_" + c + "_id" + id + "_" + host + ".mhtml";
    }

    static String hostOf(String url) {
        try {
            String h = new java.net.URI(url.trim().replace(" ", "%20")).getHost();
            return h == null ? "" : h.toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            return "";
        }
    }

    // ------------------------------------------------------------------ a mentés menete

    interface Jelzo {
        void lepes(String szoveg);
    }

    interface Kesz {
        void kesz(Eredmeny e);
    }

    static final class Eredmeny {
        boolean ok;
        String hiba = "";
        String fajl = "";
        long bajt;
        long ms;
        int blokkolt;
        int kattintas;
        int eltuntetett;
        int http;
        boolean idokorlat;
        String naplo = "";
    }

    private static final AtomicInteger FUT = new AtomicInteger();

    static boolean fut() {
        return FUT.get() > 0;
    }

    private final Activity act;
    private final Beall b;
    private final List<Szabaly> szab;
    private final String url;
    private final File cel;
    private final File tmp;
    private final Jelzo jelzo;
    private final Kesz kesz;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final StringBuilder naplo = new StringBuilder();
    private final AtomicInteger blokkolt = new AtomicInteger();
    private final long t0 = System.currentTimeMillis();
    private ViewGroup szulo;
    private WebView w;
    private volatile boolean betoltve = false;
    private boolean vege = false;
    private boolean szabalyKattintott = false;
    private int kattintas = 0;
    private int eltuntetett = 0;
    private int http = 0;
    private boolean idokorlat = false;

    private MhtmlMento(Activity act, Beall b, List<Szabaly> szab, String url, File cel, Jelzo jelzo, Kesz kesz) {
        this.act = act;
        this.b = b;
        this.szab = szab;
        this.url = url;
        this.cel = cel;
        this.tmp = new File(act.getCacheDir(), "ck_mhtml_" + System.currentTimeMillis() + ".mht");
        this.jelzo = jelzo;
        this.kesz = kesz;
    }

    /** Indítás (bármelyik szálról): egyszerre csak egy mentés futhat. */
    static boolean indit(Activity act, Beall b, List<Szabaly> szabalyok, String url, File cel, Jelzo jelzo, Kesz kesz) {
        if (!FUT.compareAndSet(0, 1)) {
            return false;
        }
        MhtmlMento m = new MhtmlMento(act, b, illo(szabalyok, hostOf(url)), url, cel, jelzo, kesz);
        act.runOnUiThread(() -> {
            try {
                m.start();
            } catch (Throwable e) {
                m.hiba("A böngésző nem indult: " + TartalomSzolgaltatas.hibaSzoveg(e));
            }
        });
        return true;
    }

    private void log(String s) {
        naplo.append(String.format(Locale.ROOT, "%5.1f", (System.currentTimeMillis() - t0) / 1000.0)).append(" mp  ").append(s).append('\n');
    }

    private void lepes(String s) {
        log(s);
        if (jelzo != null) {
            try {
                jelzo.lepes(s);
            } catch (Exception ignore) {
                // a jelzés nem végzetes
            }
        }
    }

    private void start() {
        szulo = act.findViewById(android.R.id.content);
        if (szulo == null) {
            hiba("Nincs hova tenni a böngészőt");
            return;
        }
        float dens = act.getResources().getDisplayMetrics().density;
        int kepW = act.getResources().getDisplayMetrics().widthPixels;
        int kepH = act.getResources().getDisplayMetrics().heightPixels;
        int szel = b.asztali ? Math.round(1280 * dens) : kepW;
        int mag = b.asztali ? Math.round(720 * dens) : kepH;
        w = new WebView(act);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadsImagesAutomatically(true);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        if (b.asztali) {
            s.setUserAgentString(UA_ASZTALI);
            s.setUseWideViewPort(true);
            s.setLoadWithOverviewMode(false);
        }
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(w, true);
        w.setWebViewClient(new Kliens());
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(szel, mag);
        if (b.lathato) {
            float sc = Math.min(1f, (float) kepW / szel);
            w.setPivotX(0);
            w.setPivotY(0);
            w.setScaleX(sc);
            w.setScaleY(sc);
            w.setElevation(1000f);
            szulo.addView(w, lp);
        } else {
            szulo.addView(w, 0, lp);                     // a fő felület mögé: nem látszik, de rajzolódik (a képek betöltődnek)
        }
        log("Indul: " + url + (b.asztali ? " · asztali nézet 1280×720" : " · mobil nézet") + (b.reklam ? " · reklámszűrő" : "")
                + (szab.isEmpty() ? "" : " · " + szab.size() + " szabály"));
        h.postDelayed(() -> {
            if (!betoltve && !vege) {
                idokorlat = true;
                lepes("⏱ Időkorlát – a betöltött részt mentem");
                betoltveUtan();
            }
        }, b.idokorlatMs);
        h.postDelayed(() -> {
            if (!vege) {
                hiba("Időkorlát (" + (b.idokorlatMs / 1000 + 90) + " mp)");
            }
        }, b.idokorlatMs + 90000L);
        lepes("⏳ Betöltés…");
        w.loadUrl(url);
    }

    private final class Kliens extends WebViewClient {
        @Override
        public void onPageFinished(WebView v, String u) {
            if (v != w || vege || betoltve || u == null || u.startsWith("about:")) {
                return;
            }
            log("Betöltve: " + u);
            betoltveUtan();
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            try {
                if (!r.isForMainFrame() && tiltott(r.getUrl().getHost(), b)) {
                    blokkolt.incrementAndGet();
                    return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                }
            } catch (Exception ignore) {
                // ilyenkor a kérés mehet
            }
            return null;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            if (betoltve && r.isForMainFrame()) {                // a kattintás ne vigye el másik oldalra
                log("↪ Navigáció letiltva: " + r.getUrl());
                return true;
            }
            String sc = r.getUrl() == null ? "" : String.valueOf(r.getUrl().getScheme());
            return !(sc.equals("http") || sc.equals("https"));   // app-linkek (intent://, market://) ne nyíljanak meg
        }

        @Override
        public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
            if (r.isForMainFrame() && !betoltve && !vege) {
                hiba("Nem tölthető be: " + e.getDescription());
            }
        }

        @Override
        public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse e) {
            if (r.isForMainFrame()) {
                http = e.getStatusCode();
                log("HTTP " + http);
            }
        }

        @Override
        public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            w = null;                                            // a leállt WebView-t már nem szabad használni
            if (szulo != null) {
                try {
                    szulo.removeView(v);
                    v.destroy();
                } catch (Exception ignore) {
                    // nem végzetes
                }
            }
            hiba("A böngésző-folyamat leállt (kevés memória?)");
            return true;
        }
    }

    private void betoltveUtan() {
        if (betoltve || vege) {
            return;
        }
        betoltve = true;
        lepes("⏳ Várakozás " + (b.varasMs / 1000.0) + " mp…");
        h.postDelayed(() -> szabaly(0), b.varasMs);
    }

    // a JS-ből kért értékek (evaluateJavascript JSON-ként adja vissza)
    private interface Ertek {
        void ertek(Object o);
    }

    private void js(String kod, Ertek e) {
        if (vege || w == null) {
            return;
        }
        w.evaluateJavascript(kod, v -> {
            if (vege) {
                return;
            }
            Object o = null;
            try {
                o = v == null ? null : Tartalom.Json.olvas(v);
            } catch (Exception ignore) {
                // marad null
            }
            try {
                e.ertek(o);
            } catch (Throwable x) {
                hiba("Belső hiba: " + TartalomSzolgaltatas.hibaSzoveg(x));
            }
        });
    }

    static String jsStr(String s) {
        return Tartalom.Json.ir(s == null ? "" : s);
    }

    /** Elem keresése szöveg szerint (a legrövidebb szövegű látható találat), a közepe a nézetben: [x, y, innerWidth] (CSS px). */
    static final String KERES_FN = "function __ckKeres(t,sz){t=String(t).toLowerCase().replace(/\\s+/g,' ').trim();"
            + "function lat(e){var r=e.getBoundingClientRect();if(r.width<2||r.height<2)return false;var s=getComputedStyle(e);"
            + "return s.visibility!='hidden'&&s.display!='none'&&parseFloat(s.opacity||'1')>0.05;}"
            + "var sel=sz?'button,a,[role=button],input[type=button],input[type=submit]'"
            + ":'button,a,[role=button],input[type=button],input[type=submit],div,span,p,label,li';"
            + "var docs=[document];try{document.querySelectorAll('iframe').forEach(function(f){try{if(f.contentDocument)docs.push(f.contentDocument);}catch(x){}});}catch(x){}"
            + "var best=null,bl=1e9;for(var d=0;d<docs.length;d++){var els=docs[d].querySelectorAll(sel);"
            + "for(var i=0;i<els.length;i++){var e=els[i];var x=String(e.innerText||e.value||'').replace(/\\s+/g,' ').trim().toLowerCase();"
            + "if(!x||x.length>t.length+(sz?15:40))continue;var ok=sz?(x==t||x.indexOf(t)==0):(x.indexOf(t)>=0);"
            + "if(!ok||!lat(e))continue;if(x.length<bl){best=e;bl=x.length;}}}"
            + "if(!best)return null;window.__ckEl=best;try{best.scrollIntoView({block:'center'});}catch(x){}"
            + "var r=best.getBoundingClientRect(),ox=0,oy=0;try{var fr=best.ownerDocument.defaultView.frameElement;"
            + "if(fr){var q=fr.getBoundingClientRect();ox=q.left;oy=q.top;}}catch(x){}"
            + "return [r.left+r.width/2+ox,r.top+r.height/2+oy,window.innerWidth];}";

    /** Ha a koppintás után a megtalált elem még látszik, sima kattintással is próbálja. */
    static final String UTANA_KATT = "(function(){var e=window.__ckEl;window.__ckEl=null;if(e&&e.isConnected){var r=e.getBoundingClientRect();"
            + "if(r.width>1&&r.height>1){try{e.click();}catch(x){}return 1;}}return 0;})()";

    /** A maradék süti- és adatvédelmi sávok, valamint a teljes képernyős, szöveg nélküli takarók eltüntetése. */
    static final String TISZTIT = "(function(){var n=0;var W=['süti','cookie','adatvédel','hozzájárul','consent','gdpr','adatkezel','privacy','sütik'];"
            + "var vw=window.innerWidth,vh=window.innerHeight;"
            + "document.querySelectorAll('div,section,aside,dialog,iframe,form').forEach(function(e){if(!e.isConnected)return;var s=getComputedStyle(e);"
            + "if(s.position!='fixed'&&s.position!='sticky')return;var z=parseInt(s.zIndex)||0;if(z<=90)return;"
            + "var t=String(e.innerText||'').toLowerCase();var src=String(e.src||'').toLowerCase();var r=e.getBoundingClientRect();"
            + "var sz=W.some(function(w){return t.indexOf(w)>=0||src.indexOf(w)>=0;})||(e.tagName=='IFRAME'&&/consent|cmp|sourcepoint|privacy|cookie/.test(src));"
            + "var takaro=z>900&&r.width*r.height>vw*vh*0.6&&t.trim().length<30&&e.tagName!='IFRAME';"
            + "if(sz||takaro){e.remove();n++;}});"
            + "[document.documentElement,document.body].forEach(function(e){if(e){e.style.setProperty('overflow','auto','important');"
            + "if(getComputedStyle(e).position=='fixed')e.style.setProperty('position','static','important');}});"
            + "if(document.body)['modal-open','no-scroll','noscroll','overflow-hidden','sp-message-open'].forEach(function(c){document.body.classList.remove(c);"
            + "document.documentElement.classList.remove(c);});return n;})()";

    /** A később töltődő képek betöltése: loading=lazy → eager, data-src → src. */
    static final String KEPEK = "(function(){var n=0;document.querySelectorAll('img').forEach(function(i){try{if(i.loading=='lazy'){i.loading='eager';n++;}"
            + "var d=i.getAttribute('data-src')||i.getAttribute('data-lazy-src')||i.getAttribute('data-original');"
            + "if(d&&(!i.getAttribute('src')||String(i.getAttribute('src')).indexOf('data:')==0)){i.setAttribute('src',d);n++;}"
            + "var ds=i.getAttribute('data-srcset');if(ds&&!i.getAttribute('srcset')){i.setAttribute('srcset',ds);}}catch(x){}});return n;})()";

    static final String GORGET = "(function(){window.__ckG=0;var tot=0,d=600;var hh=function(){return Math.max(document.body?document.body.scrollHeight:0,"
            + "document.documentElement.scrollHeight);};var t=setInterval(function(){window.scrollBy(0,d);tot+=d;"
            + "if(tot>=hh()||tot>20000){clearInterval(t);window.__ckG=1;}},250);return 1;})()";

    private void koppint(float cssX, float cssY, Object innerW) {
        if (w == null) {
            return;
        }
        double iw = Tartalom.Json.szam(innerW);
        float sc = iw > 0 ? (float) (w.getWidth() / iw) : act.getResources().getDisplayMetrics().density;
        float px = cssX * sc;
        float py = cssY * sc;
        long t = SystemClock.uptimeMillis();
        MotionEvent le = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, px, py, 0);
        w.dispatchTouchEvent(le);
        le.recycle();
        MotionEvent fel = MotionEvent.obtain(t, t + 60, MotionEvent.ACTION_UP, px, py, 0);
        w.dispatchTouchEvent(fel);
        fel.recycle();
        kattintas++;
    }

    private static float f(Object o) {
        return (float) Tartalom.Json.szam(o);
    }

    /** A rules.txt illő sorai sorban. */
    private void szabaly(int i) {
        if (vege) {
            return;
        }
        if (i >= szab.size()) {
            altalanos();
            return;
        }
        Szabaly r = szab.get(i);
        switch (r.tipus) {
            case "delay":
                lepes("⏳ Szabály: várakozás " + r.mp + " mp");
                h.postDelayed(() -> szabaly(i + 1), Math.round(r.mp * 1000));
                break;
            case "coord":
                js("window.innerWidth", iw -> {
                    lepes("👆 Szabály: koppintás " + r.x + ", " + r.y);
                    szabalyKattintott = true;
                    koppint(r.x, r.y, iw);
                    h.postDelayed(() -> szabaly(i + 1), 1000);
                });
                break;
            case "css":
                js("(function(){var n=0;var docs=[document];try{document.querySelectorAll('iframe').forEach(function(f){try{if(f.contentDocument)docs.push(f.contentDocument);}catch(x){}});}catch(x){}"
                        + "docs.forEach(function(d){try{d.querySelectorAll(" + jsStr(r.css) + ").forEach(function(e){e.remove();n++;});}catch(x){}});return n;})()", n -> {
                    int db = (int) Tartalom.Json.szam(n);
                    eltuntetett += db;
                    lepes("🧹 Szabály: " + r.css + " → " + db + " elem eltüntetve");
                    szabaly(i + 1);
                });
                break;
            case "click":
                lepes("👆 Szabály: kattintás – " + r.css);
                keresKattintCss(r.css, SystemClock.uptimeMillis() + 5000, ok -> {
                    if (ok) {
                        szabalyKattintott = true;
                        h.postDelayed(() -> szabaly(i + 1), 1000);
                    } else {
                        log("   nem található: " + r.css);
                        szabaly(i + 1);
                    }
                });
                break;
            default:
                lepes("🍪 Szabály: „" + r.szoveg + "” keresése");
                keresKattint(r.szoveg, false, SystemClock.uptimeMillis() + 5000, ok -> {
                    if (ok) {
                        szabalyKattintott = true;
                        h.postDelayed(() -> szabaly(i + 1), Math.round(r.mp * 1000));
                    } else {
                        log("   nem található: „" + r.szoveg + "”");
                        szabaly(i + 1);
                    }
                });
        }
    }

    private interface Igen {
        void igen(boolean ok);
    }

    /** 5 mp-ig keresi (fél mp-enként), mint a laptopos program; ha megvan: koppintás, és ha még látszik, kattintás. */
    private void keresKattint(String szoveg, boolean szigoru, long hatar, Igen k) {
        js("(function(){" + KERES_FN + "return __ckKeres(" + jsStr(szoveg) + "," + szigoru + ");})()", o -> {
            if (o instanceof List && ((List<?>) o).size() >= 3) {
                List<?> l = (List<?>) o;
                koppint(f(l.get(0)), f(l.get(1)), l.get(2));
                log("   👆 koppintás: „" + szoveg + "”");
                h.postDelayed(() -> js(UTANA_KATT, x -> {
                    if (Tartalom.Json.szam(x) == 1) {
                        log("   (még látszott – kattintás is)");
                    }
                    k.igen(true);
                }), 600);
            } else if (SystemClock.uptimeMillis() < hatar) {
                h.postDelayed(() -> keresKattint(szoveg, szigoru, hatar, k), 500);
            } else {
                k.igen(false);
            }
        });
    }

    /** v1.15: elem keresése CSS-kijelölővel (az azonos eredetű keretekben is) – az első látható; a közepe: [x, y, innerWidth]. */
    static final String KERES_CSS_FN = "function __ckKeresCss(q){function lat(e){var r=e.getBoundingClientRect();if(r.width<2||r.height<2)return false;"
            + "var s=getComputedStyle(e);return s.visibility!='hidden'&&s.display!='none'&&parseFloat(s.opacity||'1')>0.05;}"
            + "var docs=[document];try{document.querySelectorAll('iframe').forEach(function(f){try{if(f.contentDocument)docs.push(f.contentDocument);}catch(x){}});}catch(x){}"
            + "var best=null;for(var d=0;d<docs.length&&!best;d++){var els=[];try{els=docs[d].querySelectorAll(q);}catch(x){return null;}"
            + "for(var i=0;i<els.length;i++){if(lat(els[i])){best=els[i];break;}}}"
            + "if(!best)return null;window.__ckEl=best;try{best.scrollIntoView({block:'center'});}catch(x){}"
            + "var r=best.getBoundingClientRect(),ox=0,oy=0;try{var fr=best.ownerDocument.defaultView.frameElement;"
            + "if(fr){var q2=fr.getBoundingClientRect();ox=q2.left;oy=q2.top;}}catch(x){}"
            + "return [r.left+r.width/2+ox,r.top+r.height/2+oy,window.innerWidth];}";

    private void keresKattintCss(String kijelolo, long hatar, Igen k) {
        js("(function(){" + KERES_CSS_FN + "return __ckKeresCss(" + jsStr(kijelolo) + ");})()", o -> {
            if (o instanceof List && ((List<?>) o).size() >= 3) {
                List<?> l = (List<?>) o;
                koppint(f(l.get(0)), f(l.get(1)), l.get(2));
                log("   👆 koppintás: " + kijelolo);
                h.postDelayed(() -> js(UTANA_KATT, x -> {
                    if (Tartalom.Json.szam(x) == 1) {
                        log("   (még látszott – kattintás is)");
                    }
                    k.igen(true);
                }), 600);
            } else if (SystemClock.uptimeMillis() < hatar) {
                h.postDelayed(() -> keresKattintCss(kijelolo, hatar, k), 500);
            } else {
                k.igen(false);
            }
        });
    }

    /** Az általános süti-gombok (ha a szabályok nem kattintottak semmit). */
    private void altalanos() {
        if (!b.sutiGombok || szabalyKattintott) {
            tisztit();
            return;
        }
        StringBuilder lista = new StringBuilder("[");
        for (int i = 0; i < SUTI_GOMBOK.length; i++) {
            lista.append(i > 0 ? "," : "").append(jsStr(SUTI_GOMBOK[i]));
        }
        lista.append(']');
        js("(function(){" + KERES_FN + "var L=" + lista + ";for(var i=0;i<L.length;i++){var r=__ckKeres(L[i],true);if(r){r.push(L[i]);return r;}}return null;})()", o -> {
            if (o instanceof List && ((List<?>) o).size() >= 4) {
                List<?> l = (List<?>) o;
                lepes("🍪 Süti-gomb: „" + l.get(3) + "”");
                koppint(f(l.get(0)), f(l.get(1)), l.get(2));
                h.postDelayed(() -> js(UTANA_KATT, x -> h.postDelayed(this::tisztit, 500)), 600);
            } else {
                tisztit();
            }
        });
    }

    private void tisztit() {
        if (!b.tisztit) {
            kepek();
            return;
        }
        js(TISZTIT, n -> {
            int db = (int) Tartalom.Json.szam(n);
            eltuntetett += db;
            if (db > 0) {
                lepes("🧹 " + db + " süti-sáv eltüntetve");
            }
            kepek();
        });
    }

    private void kepek() {
        if (!b.gorget) {
            ment();
            return;
        }
        js(KEPEK, n -> {
            lepes("⬇ Görgetés a képekért…");
            js(GORGET, x -> varGorget(SystemClock.uptimeMillis() + 25000));
        });
    }

    private void varGorget(long hatar) {
        js("window.__ckG", o -> {
            if (Tartalom.Json.szam(o) == 1 || SystemClock.uptimeMillis() > hatar) {
                js("window.scrollTo(0,0);1", x -> h.postDelayed(this::ment, 1500));
            } else {
                h.postDelayed(() -> varGorget(hatar), 400);
            }
        });
    }

    private void ment() {
        if (vege || w == null) {
            return;
        }
        Runnable mentes = () -> {
            if (vege || w == null) {
                return;
            }
            lepes("💾 Mentés…");
            w.saveWebArchive(tmp.getAbsolutePath(), false, v -> {
                if (vege) {
                    return;
                }
                if (v == null || !tmp.isFile() || tmp.length() < 1000) {
                    hiba("Az oldal nem menthető (üres MHTML)");
                    return;
                }
                new Thread(() -> {                          // a másolás ne a felület szálán menjen
                    try {
                        File dir = cel.getParentFile();
                        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
                            throw new java.io.IOException("A mappa nem hozható létre: " + dir);
                        }
                        File part = new File(cel.getAbsolutePath() + ".part");
                        try (InputStream in = new FileInputStream(tmp); OutputStream out = new FileOutputStream(part)) {
                            byte[] buf = new byte[65536];
                            int n;
                            while ((n = in.read(buf)) > 0) {
                                out.write(buf, 0, n);
                            }
                        }
                        if (cel.exists() && !cel.delete()) {
                            throw new java.io.IOException("A régi fájl nem írható felül: " + cel.getName());
                        }
                        if (!part.renameTo(cel)) {
                            throw new java.io.IOException("Az átnevezés nem sikerült: " + cel.getName());
                        }
                        h.post(this::kesz);
                    } catch (Exception e) {
                        h.post(() -> hiba("Írási hiba: " + e.getMessage()));
                    }
                }, "mhtml-masol").start();
            });
        };
        if (b.tisztit) {
            js(TISZTIT, n -> {
                eltuntetett += (int) Tartalom.Json.szam(n);
                mentes.run();
            });
        } else {
            mentes.run();
        }
    }

    private Eredmeny eredmeny(boolean ok, String hiba) {
        Eredmeny e = new Eredmeny();
        e.ok = ok;
        e.hiba = hiba == null ? "" : hiba;
        e.fajl = ok ? cel.getAbsolutePath() : "";
        e.bajt = ok ? cel.length() : 0;
        e.ms = System.currentTimeMillis() - t0;
        e.blokkolt = blokkolt.get();
        e.kattintas = kattintas;
        e.eltuntetett = eltuntetett;
        e.http = http;
        e.idokorlat = idokorlat;
        return e;
    }

    private void kesz() {
        if (vege) {
            return;
        }
        log("✅ Kész: " + cel.getName() + " (" + cel.length() / 1024 + " kB)");
        Eredmeny e = eredmeny(true, "");
        lezar(e);
    }

    private void hiba(String uzenet) {
        if (vege) {
            return;
        }
        log("❌ " + uzenet);
        lezar(eredmeny(false, uzenet));
    }

    private void lezar(Eredmeny e) {
        vege = true;
        h.removeCallbacksAndMessages(null);
        e.naplo = naplo.toString();
        try {
            if (w != null) {
                w.stopLoading();
                if (szulo != null) {
                    szulo.removeView(w);
                }
                w.destroy();
            }
        } catch (Exception ignore) {
            // nem végzetes
        }
        w = null;
        if (tmp.exists() && !tmp.delete()) {
            tmp.deleteOnExit();
        }
        FUT.set(0);
        try {
            kesz.kesz(e);
        } catch (Exception ignore) {
            // a hívó hibája ne akassza meg
        }
    }

    /** Szöveges fájl beolvasása (rules.txt, reklam.txt); ha nincs: üres. */
    static String olvas(File f) {
        if (f == null || !f.isFile()) {
            return "";
        }
        try (InputStream in = new FileInputStream(f)) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                o.write(buf, 0, n);
            }
            return new String(o.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}
