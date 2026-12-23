package __PACKAGE__;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.jsoup.select.Elements;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ═══════════════════════════════════════════════════════════════════════════════
 * Cikkek – TARTALOMÍRÁS (v1.6): a HunterBot „Radar AI-feldolgozás” (hunterbot_radar.py v1.31) Java-átirata.
 *
 * Egy cikkből (webcím) elkészíti: valódi cím, megjelenés napja, kategória („Fő - Al”), 3–8 címke,
 * 3–5 mondatos összefoglaló. Ez az osztály Android-független (csak jsoup) → a laptopon is tesztelhető;
 * a futtatást (sor, szálak, adatbázis, értesítés) a TartalomSzolgaltatas végzi.
 *
 * Eltérések az asztalihoz képest (szándékosak):
 *   • nincs Chrome (Playwright): ha a sima letöltés nem ad elég szöveget, a cikk „HIBA: túl rövid…” lesz
 *     (az asztalin a cikkek ~5%-ánál kellett a böngésző, és ezek nagy része így is hibás lett);
 *   • a süti-/hozzájárulási oldalt (pl. Google Hírek → consent.google.com) az AI-hívás ELŐTT felismeri,
 *     így ezekre nem megy el pénz (az asztalin ~130 ilyen AI-hívás volt);
 *   • a meta-refresh / JavaScript-átirányítást (pl. rd.hirkereso.hu) legfeljebb kétszer követi;
 *   • az AI-válaszból a felhasznált tokeneket is kiolvassa (költségszámítás);
 *   • a végleges AI-hibákat (rossz kulcs, elfogyott egyenleg, elfogyott napi ingyenes keret, ismeretlen modell)
 *     külön jelzi → a futás azonnal leáll, nem próbálkozik tovább.
 * ═══════════════════════════════════════════════════════════════════════════════
 */
public final class Tartalom {

    private Tartalom() {
    }

    /** Ennél rövidebb kinyert szöveg nem cikk (fizetős, blokkolt, csak menü…). Mint az asztalin. */
    public static final int MIN_SZOVEG = 400;

    // ── hibák ────────────────────────────────────────────────────────────────────

    /** Végleges hiba (404, túl rövid, nem cikk…): a cikk „HIBA: …” jelölést kap. */
    public static class VeglegesHiba extends Exception {
        public long tokenBe;
        public long tokenKi;

        public VeglegesHiba(String m) {
            super(m);
        }
    }

    /** Átmeneti AI-hiba (túlterhelés, időtúllépés…): a cikk visszamegy a sorba. */
    public static class AIHiba extends Exception {
        public AIHiba(String m) {
            super(m);
        }
    }

    /** Végleges AI-hiba (kulcs, egyenleg, napi keret, modell): a futás leáll, a cikk a sorban marad. */
    public static class LealloHiba extends AIHiba {
        public LealloHiba(String m) {
            super(m);
        }
    }

    /** Nincs internet: a cikk visszamegy a sorba, a futás megvárja a hálózatot. */
    public static class NincsNet extends Exception {
        public NincsNet(String m) {
            super(m);
        }
    }

    // ── adatok ───────────────────────────────────────────────────────────────────

    public static final class Beallitas {
        public String ai = "openai";
        public String modell = "gpt-4.1-mini";
        public String kulcs = "";
        public int szovegKorlat = 8000;
    }

    public static final class Oldal {
        public String cim = "";
        public String datum = "";
        public String szoveg = "";
        public String vegsoUrl = "";
        public int http = 0;
        public long bajt = 0;
    }

    /** v1.7: a letöltött, AI-ra kész cikk (a kötegelt módban az AI később, a kötegben dolgozik rajta). */
    public static final class Elokeszitett {
        public String prompt = "";
        public String htmlCim = "";        // a HTML-ből kinyert cím (og:title / h1)
        public String datum = "";          // a HTML-ből vagy a webcímből
        public int szovegHossz;
        public long msLetoltes;
        public String vegsoUrl = "";
    }

    public static final class Eredmeny {
        public String kategoria = "";
        public String katok = "";          // v1.22: a zárt listáról választott kategóriák, nyersen (beíráskor ellenőrizve)
        public String cimkek = "";
        public String osszefoglalo = "";
        public String pubDatum = "";
        public String eredetiCim = "";
        public long tokenBe;
        public long tokenKi;
        public int szovegHossz;
        public long msLetoltes;
        public long msAI;
        public String vegsoUrl = "";
    }

    public static final class AiValasz {
        public String szoveg = "";
        public long be;
        public long ki;
    }

    public static final class AiHttp {
        public int kod;
        public String test = "";
    }

    /** A hálózati műveletek (a tesztben kicserélhetők). */
    public interface Halozat {
        Gyujto.Valasz get(String url) throws IOException;

        AiHttp post(String url, String body, Map<String, String> fejlecek) throws IOException;

        boolean netOk();

        /** v1.7: API-lekérdezés (GET) fejlécekkel – a kötegek állapotához és eredményeihez. */
        default AiHttp apiGet(String url, Map<String, String> fejlecek) throws IOException {
            throw new IOException("apiGet nincs megvalósítva");
        }

        /** v1.7: POST a fájl tartalmával (a köteg: több MB – így nem kell egyben a memóriában tartani). */
        default AiHttp postFajl(String url, java.io.File fajl, Map<String, String> fejlecek) throws IOException {
            return post(url, new String(java.nio.file.Files.readAllBytes(fajl.toPath()), StandardCharsets.UTF_8), fejlecek);
        }
    }

    /** Leállítás figyelése a hosszú várakozások alatt. */
    public interface Megszakito {
        boolean leallitva();
    }

    /** Alvás (a tesztben azonnali). */
    public interface Alvo {
        void alszik(long ms) throws InterruptedException;
    }

    static Alvo alvo = Thread::sleep;

    // ── alap hálózat ─────────────────────────────────────────────────────────────

    public static class AlapHalozat implements Halozat {
        private final Random rnd = new Random();
        /** v1.8: az AI-válasz olvasási ideje (a hosszú profilkészítésnél több kell). */
        public int olvasasMs = 90000;

        @Override
        public Gyujto.Valasz get(String url) throws IOException {
            return Gyujto.letolt(url, true, rnd);          // teljes böngésző-fejlécekkel
        }

        @Override
        public AiHttp post(String url, String body, Map<String, String> fejlecek) throws IOException {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            try {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setConnectTimeout(20000);
                c.setReadTimeout(olvasasMs);
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                for (Map.Entry<String, String> e : fejlecek.entrySet()) {
                    c.setRequestProperty(e.getKey(), e.getValue());
                }
                byte[] b = body.getBytes(StandardCharsets.UTF_8);
                c.setFixedLengthStreamingMode(b.length);
                OutputStream os = c.getOutputStream();
                try {
                    os.write(b);
                } finally {
                    os.close();
                }
                AiHttp r = new AiHttp();
                r.kod = c.getResponseCode();
                InputStream in = r.kod >= 400 ? c.getErrorStream() : c.getInputStream();
                if (in != null) {
                    try {
                        r.test = new String(Gyujto.beolvasMind(in), StandardCharsets.UTF_8);
                    } finally {
                        in.close();
                    }
                }
                return r;
            } finally {
                c.disconnect();
            }
        }

        @Override
        public AiHttp apiGet(String url, Map<String, String> fejlecek) throws IOException {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            try {
                c.setRequestMethod("GET");
                c.setConnectTimeout(20000);
                c.setReadTimeout(120000);
                for (Map.Entry<String, String> e : fejlecek.entrySet()) {
                    c.setRequestProperty(e.getKey(), e.getValue());
                }
                AiHttp r = new AiHttp();
                r.kod = c.getResponseCode();
                InputStream in = r.kod >= 400 ? c.getErrorStream() : c.getInputStream();
                if (in != null) {
                    try {
                        r.test = new String(Gyujto.beolvasMind(in, 128 << 20), StandardCharsets.UTF_8);
                    } finally {
                        in.close();
                    }
                }
                return r;
            } finally {
                c.disconnect();
            }
        }

        @Override
        public AiHttp postFajl(String url, java.io.File fajl, Map<String, String> fejlecek) throws IOException {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            try {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setConnectTimeout(20000);
                c.setReadTimeout(180000);
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                for (Map.Entry<String, String> e : fejlecek.entrySet()) {
                    c.setRequestProperty(e.getKey(), e.getValue());
                }
                c.setFixedLengthStreamingMode(fajl.length());
                OutputStream os = c.getOutputStream();
                try (InputStream fin = new java.io.FileInputStream(fajl)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = fin.read(buf)) > 0) {
                        os.write(buf, 0, n);
                    }
                } finally {
                    os.close();
                }
                AiHttp r = new AiHttp();
                r.kod = c.getResponseCode();
                InputStream in = r.kod >= 400 ? c.getErrorStream() : c.getInputStream();
                if (in != null) {
                    try {
                        r.test = new String(Gyujto.beolvasMind(in), StandardCharsets.UTF_8);
                    } finally {
                        in.close();
                    }
                }
                return r;
            } finally {
                c.disconnect();
            }
        }

        @Override
        public boolean netOk() {
            Socket s = new Socket();
            try {
                s.connect(new InetSocketAddress("8.8.8.8", 53), 5000);
                return true;
            } catch (IOException e) {
                return false;
            } finally {
                try {
                    s.close();
                } catch (IOException ignored) {
                    // nem végzetes
                }
            }
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    // Egy cikk feldolgozása
    // ══════════════════════════════════════════════════════════════════════════

    /**
     * Letöltés → szöveg → AI → eredmény. Nem ír adatbázisba.
     * Hibák: VeglegesHiba (HIBA-jelölés), AIHiba / LealloHiba (vissza a sorba / leállás), NincsNet.
     */
    public static Eredmeny feldolgoz(Beallitas b, Halozat h, String url, String rssCim, String forras,
                                     Map<String, String> cmap, Megszakito m)
            throws VeglegesHiba, AIHiba, NincsNet {
        Elokeszitett el = elokeszit(b, h, url, forras);
        Eredmeny e = new Eredmeny();
        e.msLetoltes = el.msLetoltes;
        e.vegsoUrl = el.vegsoUrl;
        e.szovegHossz = el.szovegHossz;
        String pr = el.prompt;

        long t1 = System.currentTimeMillis();
        Map<String, Object> data;
        AiValasz v = hivAI(b, h, pr, m);
        e.tokenBe += v.be;
        e.tokenKi += v.ki;
        try {
            data = aiJson(v.szoveg);
        } catch (IllegalArgumentException x) {
            AiValasz v2 = hivAI(b, h, pr + "\n\nCSAK a JSON objektumot írd ki!", m);
            e.tokenBe += v2.be;
            e.tokenKi += v2.ki;
            try {
                data = aiJson(v2.szoveg);
            } catch (IllegalArgumentException x2) {
                throw tokennel(new VeglegesHiba("érvénytelen AI-válasz: " + x2.getMessage()), e);
            }
        }
        e.msAI = System.currentTimeMillis() - t1;
        kitolt(e, data, el.htmlCim, el.datum, rssCim, cmap);
        return e;
    }

    /**
     * v1.7: letöltés → szöveg → prompt (AI nélkül). Hibák: VeglegesHiba (túl rövid, süti-oldal, 404), NincsNet.
     * A kötegelt mód ezt használja; a sima feldolgozás is ezzel kezd.
     */
    public static Elokeszitett elokeszit(Beallitas b, Halozat h, String url, String forras) throws VeglegesHiba, NincsNet {
        Elokeszitett el = new Elokeszitett();
        long t0 = System.currentTimeMillis();
        Oldal o = oldalLetolt(h, url);
        el.msLetoltes = System.currentTimeMillis() - t0;
        el.vegsoUrl = o.vegsoUrl;
        el.szovegHossz = o.szoveg.length();
        if (o.szoveg.length() < MIN_SZOVEG) {
            throw new VeglegesHiba("túl rövid tartalom (nem cikk, fizetős vagy blokkolt)"
                    + (o.http != 0 && o.http != 200 ? " · HTTP " + o.http : ""));
        }
        if (sutiSzoveg(o.szoveg)) {
            throw new VeglegesHiba("süti-/adatvédelmi oldal, nem a cikk (böngésző nélkül nem olvasható)");
        }
        el.htmlCim = o.cim;
        el.datum = o.datum.isEmpty() ? datumUrlbol(url) : o.datum;
        String hint = o.cim.isEmpty() ? ""
                : "\n  A HTML-ből kinyert cím: \"" + o.cim + "\" – ha ez a cikk címe, PONTOSAN ezt add vissza.";
        el.prompt = prompt(hint, forras == null ? "" : forras, url, vag(o.szoveg, Math.max(b.szovegKorlat, 1000)));
        return el;
    }

    /**
     * v1.7: az AI válaszszövegéből (JSON) az eredmény – a kötegelt mód eredményeihez (ott nincs második próba).
     * Hibák: VeglegesHiba (érvénytelen / üres válasz, NEM CIKK).
     */
    public static Eredmeny tartalomEredmeny(String aiSzoveg, String htmlCim, String datum, String rssCim,
                                            Map<String, String> cmap) throws VeglegesHiba {
        Map<String, Object> data;
        try {
            data = aiJson(aiSzoveg);
        } catch (IllegalArgumentException x) {
            throw new VeglegesHiba("érvénytelen AI-válasz: " + x.getMessage());
        }
        Eredmeny e = new Eredmeny();
        kitolt(e, data, htmlCim, datum, rssCim, cmap);
        return e;
    }

    /** Az AI JSON-jából a mezők (közös a sima és a kötegelt módnak). */
    static void kitolt(Eredmeny e, Map<String, Object> data, String htmlCim, String datum, String rssCim,
                       Map<String, String> cmap) throws VeglegesHiba {
        String note = egysor(szoveg(data.get("osszefoglalo")));
        if (note.isEmpty()) {
            throw tokennel(new VeglegesHiba("üres összefoglaló"), e);
        }
        if (note.toUpperCase(Locale.ROOT).startsWith("NEM CIKK")) {
            throw tokennel(new VeglegesHiba(note.length() > 150 ? note.substring(0, 150) : note), e);
        }
        String hc = htmlCim == null ? "" : htmlCim;
        String aiCim = egysor(szoveg(data.get("cim")));
        String orig = !hc.isEmpty() && hc.length() > 5 ? hc : aiCim;
        String pub = datum != null && !datum.isEmpty() ? datum : ervenyesDatum(szoveg(data.get("datum")));
        e.kategoria = egysor(szoveg(data.get("kategoria")));
        Object kl = data.get("kategoriak");
        if (kl instanceof List) {
            StringBuilder kb = new StringBuilder();
            for (Object x : (List<?>) kl) {
                kb.append(kb.length() > 0 ? "," : "").append(x == null ? "" : String.valueOf(x));
            }
            e.katok = egysor(kb.toString());
        } else {
            e.katok = egysor(szoveg(kl));
        }
        e.cimkek = normalizeTags(data.get("cimkek"), cmap);
        e.osszefoglalo = note;
        e.pubDatum = pub;
        e.eredetiCim = orig.isEmpty() ? (rssCim == null ? "" : rssCim) : orig;
    }

    private static VeglegesHiba tokennel(VeglegesHiba v, Eredmeny e) {
        v.tokenBe = e.tokenBe;
        v.tokenKi = e.tokenKi;
        return v;
    }

    /** A szöveg első n karaktere (UTF-16 párt nem vág ketté). */
    static String vag(String s, int n) {
        if (s.length() <= n) {
            return s;
        }
        int k = n;
        if (k > 0 && Character.isHighSurrogate(s.charAt(k - 1))) {
            k--;
        }
        return s.substring(0, k);
    }

    // ── letöltés és szövegkinyerés ───────────────────────────────────────────────

    static final Pattern CONSENT_HOST = Pattern.compile("^(consent\\.|.*\\.consent\\.)", Pattern.CASE_INSENSITIVE);

    /** Letölti és kinyeri a cikket; a meta-refresh / JS-átirányítást legfeljebb kétszer követi. */
    static Oldal oldalLetolt(Halozat h, String url) throws VeglegesHiba, NincsNet {
        String cur = url;
        Oldal legjobb = null;
        for (int ugras = 0; ugras < 3; ugras++) {
            Gyujto.Valasz v;
            try {
                v = h.get(cur);
            } catch (IOException e) {
                if (!h.netOk()) {
                    throw new NincsNet(Gyujto.rovid(e));
                }
                if (legjobb != null) {
                    return legjobb;
                }
                Oldal o = new Oldal();
                o.vegsoUrl = cur;
                return o;
            }
            if (v.kod == 404 || v.kod == 410) {
                throw new VeglegesHiba("HTTP " + v.kod + " (a cikk már nem elérhető)");
            }
            String host = Gyujto.cleanNetloc(v.vegsoUrl == null ? cur : v.vegsoUrl);
            if (CONSENT_HOST.matcher(host).find()) {
                throw new VeglegesHiba("hozzájárulási (süti-) oldalra irányított: " + host + " – böngésző nélkül nem olvasható");
            }
            Oldal o;
            if (v.kod == 200 && v.test != null) {
                Document d;
                try {
                    d = Gyujto.parseBiztos(v.test, v.charset, v.vegsoUrl, Parser.htmlParser());
                } catch (IOException e) {
                    o = new Oldal();
                    o.http = v.kod;
                    o.vegsoUrl = v.vegsoUrl;
                    return legjobb != null ? legjobb : o;
                }
                o = kinyer(d);
                o.http = 200;
                o.vegsoUrl = v.vegsoUrl;
                o.bajt = v.bajt;
                if (o.szoveg.length() >= MIN_SZOVEG) {
                    return o;
                }
                String tovabb = atiranyitas(d, v.vegsoUrl);
                if (tovabb == null || tovabb.equals(cur) || tovabb.equals(v.vegsoUrl)) {
                    return legjobb != null && legjobb.szoveg.length() > o.szoveg.length() ? legjobb : o;
                }
                if (legjobb == null || o.szoveg.length() > legjobb.szoveg.length()) {
                    legjobb = o;
                }
                cur = tovabb;
            } else {
                o = new Oldal();
                o.http = v.kod;
                o.vegsoUrl = v.vegsoUrl;
                return legjobb != null ? legjobb : o;
            }
        }
        return legjobb;
    }

    static final Set<String> SZOVEG_TAGEK = new HashSet<>(Arrays.asList("p", "h1", "h2", "h3"));
    static final String[] DATUM_META = {"article:published_time", "og:article:published_time", "pubdate", "date",
        "DC.date.issued", "publish-date"};

    /** A parse_html() átirata: (cím, dátum, szöveg) a HTML-ből. */
    static Oldal kinyer(Document d) {
        Oldal o = new Oldal();
        String cim = meta(d, "og:title");
        if (cim.isEmpty()) {
            Element h1 = d.selectFirst("h1");
            if (h1 != null) {
                cim = h1.text().trim();
            }
        }
        if (cim.isEmpty()) {
            cim = d.title().trim();
        }
        o.cim = cimTisztit(cim);
        for (String p : DATUM_META) {
            o.datum = ervenyesDatum(meta(d, p));
            if (!o.datum.isEmpty()) {
                break;
            }
        }
        if (o.datum.isEmpty()) {
            for (Element t : d.select("time[datetime]")) {
                String dt = t.attr("datetime");
                if (dt.matches("^\\d{4}-\\d{2}-\\d{2}.*")) {
                    o.datum = ervenyesDatum(dt);
                    break;
                }
            }
        }
        StringBuilder sb = new StringBuilder();
        for (Element e : d.select("p, h1, h2, h3")) {
            boolean benne = false;
            for (Element p : e.parents()) {
                if (SZOVEG_TAGEK.contains(p.normalName())) {
                    benne = true;                          // a szülő szövege már tartalmazza
                    break;
                }
            }
            if (benne) {
                continue;
            }
            String c = egysor(e.text());
            if (c.length() > 20) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(c);
            }
        }
        o.szoveg = sb.toString();
        return o;
    }

    static String meta(Document d, String nev) {
        for (Element m : d.getElementsByTag("meta")) {
            String p = m.attr("property");
            String n = m.attr("name");
            if (nev.equalsIgnoreCase(p) || nev.equalsIgnoreCase(n)) {
                String c = m.attr("content").trim();
                if (!c.isEmpty()) {
                    return c;
                }
            }
        }
        return "";
    }

    static final Pattern REFRESH_URL = Pattern.compile("url\\s*=\\s*['\"]?([^'\";]+)", Pattern.CASE_INSENSITIVE);
    static final Pattern JS_LOCATION = Pattern.compile(
            "(?:location(?:\\.href)?\\s*=\\s*|location\\.(?:replace|assign)\\(\\s*)['\"](https?://[^'\"\\s]+|/[^'\"\\s]*)['\"]");

    /** meta-refresh vagy egyszerű JavaScript-átirányítás célja (abszolút http(s)), különben null. */
    static String atiranyitas(Document d, String alap) {
        for (Element m : d.getElementsByTag("meta")) {
            if ("refresh".equalsIgnoreCase(m.attr("http-equiv"))) {
                Matcher x = REFRESH_URL.matcher(m.attr("content"));
                if (x.find()) {
                    String u = abszolut(x.group(1).trim(), alap);
                    if (u != null) {
                        return u;
                    }
                }
            }
        }
        for (Element s : d.getElementsByTag("script")) {
            Matcher x = JS_LOCATION.matcher(s.data());
            if (x.find()) {
                String u = abszolut(x.group(1), alap);
                if (u != null) {
                    return u;
                }
            }
        }
        return null;
    }

    static String abszolut(String u, String alap) {
        try {
            String a = new URL(new URL(alap), u).toString();
            return a.startsWith("http://") || a.startsWith("https://") ? a : null;
        } catch (Exception e) {
            return null;
        }
    }

    // Figyelem (v1.6.1): Androidon a Pattern NEM fogadja el a UNICODE_CHARACTER_CLASS jelzőt („Unsupported flags: 256”),
    // ezért itt csak kisbetűsítés + egyszerű minták vannak, a szóköz-osztály pedig kézzel felsorolt (lásd SZOKOZ).
    static final Pattern SUTI_1 = Pattern.compile("cookie|süti");
    static final Pattern SUTI_2 = Pattern.compile("hozzájárul|elfogad");
    static final Pattern SUTI_3 = Pattern.compile("adatvédelm|adatkezel");

    /** Rövid szöveg, amelyben süti + hozzájárulás + adatvédelem is szerepel: nagy eséllyel csak a süti-ablak. */
    static boolean sutiSzoveg(String s) {
        if (s.length() >= 2500) {
            return false;
        }
        String k = s.toLowerCase(Locale.ROOT);
        return SUTI_1.matcher(k).find() && SUTI_2.matcher(k).find() && SUTI_3.matcher(k).find();
    }

    // ── kis segédek (az asztali _date_from_url, _valid_date, _strip_title, fold átirata) ──

    static final Pattern URL_DATUM = Pattern.compile("/(20\\d{2})[-/](\\d{2})(?:[-/](\\d{2}))?(?!\\d)");
    static final Pattern ERV_DATUM = Pattern.compile("^(19|20)\\d{2}-\\d{2}-\\d{2}$");
    /** A Unicode „White_Space” karakterei (+ a Python által is szóköznek vett \\x1c–\\x1f) – Androidon és a laptopon is ugyanígy. */
    static final String SZOKOZ = "\\t\\n\\x0B\\f\\r \\x1c-\\x1f\\u0085\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000";
    static final Pattern WS = Pattern.compile("[" + SZOKOZ + "]+");

    static String datumUrlbol(String url) {
        Matcher m = URL_DATUM.matcher(url == null ? "" : url);
        if (m.find()) {
            String y = m.group(1);
            String mo = m.group(2);
            String d = m.group(3) == null ? "01" : m.group(3);
            int im = Integer.parseInt(mo);
            int id = Integer.parseInt(d);
            if (im >= 1 && im <= 12 && id >= 1 && id <= 31) {
                return y + "-" + mo + "-" + d;
            }
        }
        return "";
    }

    static String ervenyesDatum(String s) {
        String t = s == null ? "" : s.trim();
        if (t.length() > 10) {
            t = t.substring(0, 10);
        }
        return ERV_DATUM.matcher(t).matches() ? t : "";
    }

    static String egysor(String s) {
        return s == null ? "" : WS.matcher(s).replaceAll(" ").trim();
    }

    static String cimTisztit(String t) {
        String s = egysor(t);
        for (String sep : new String[] {" | ", " – ", " - "}) {
            int i = s.indexOf(sep);
            if (i >= 0) {
                String head = s.substring(0, i).trim();
                if (head.length() >= 10) {
                    return head;
                }
            }
        }
        return s;
    }

    static final Pattern FOLD_SEP = Pattern.compile("[" + SZOKOZ + "\\-_/.+%]+");
    static final Pattern KOMBINALO = Pattern.compile("\\p{M}+");

    /** Kisbetűs, ékezet nélküli alak (a témák keresése a címben és a webcímben). */
    public static String fold(String s) {
        String t = Normalizer.normalize((s == null ? "" : s).toLowerCase(Locale.ROOT), Normalizer.Form.NFKD);
        t = KOMBINALO.matcher(t).replaceAll("");
        return FOLD_SEP.matcher(t).replaceAll(" ");
    }

    /** „tudomány, űrkutatás” → [tudomany, urkutatas] */
    public static List<String> temak(String text) {
        List<String> out = new ArrayList<>();
        for (String p : (text == null ? "" : text).split(",", -1)) {
            String k = fold(p).trim();
            if (!k.isEmpty()) {
                out.add(k);
            }
        }
        return out;
    }

    public static boolean temaEgyezik(String cim, String url, List<String> kws) {
        if (kws == null || kws.isEmpty()) {
            return false;
        }
        String f = fold(cim) + " " + fold(url);
        for (String k : kws) {
            if (f.contains(k)) {
                return true;
            }
        }
        return false;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // AI
    // ══════════════════════════════════════════════════════════════════════════

    static final String PROMPT = "Egy hírarchívum adatkinyerő asszisztense vagy. A lenti cikkszövegből\n"
            + "töltsd ki a JSON-t. Ez alapján egy másik rendszer dönti el, érdemes-e a cikket\n"
            + "megtartani, ezért a tartalom pontossága a legfontosabb.\n"
            + "\n"
            + "SZABÁLYOK\n"
            + "- \"cim\": a cikk valódi címe.{title_hint}\n"
            + "- \"datum\": a cikk megjelenésének napja ÉÉÉÉ-HH-NN alakban, ha a szövegből kiderül, különben \"\".\n"
            + "- \"kategoria\": \"Főkategória - Alkategória\" alakban, magyarul\n"
            + "  (pl. \"Tudomány - Űrkutatás\", \"Technológia - Mesterséges intelligencia\",\n"
            + "  \"Gazdaság - Pénzügy\", \"Belföld - Politika\", \"Életmód - Egészség\").\n"
            + "- \"cimkek\": 3-8 rövid, magyar címke vesszővel elválasztva; tulajdonnevek eredeti írásmóddal.\n"
            + "- \"osszefoglalo\": 3-5 mondatos, tárgyszerű, magyar nyelvű összefoglaló arról, hogy\n"
            + "  TÉNYLEGESEN miről szól a cikk (mi történt, ki, mi a lényeg). Csak a kapott\n"
            + "  szövegre támaszkodj, ne találj ki semmit. Nem lehet benne felsorolás vagy markdown.\n"
            + "- Ha a szöveg nem cikk (hibaoldal, fizetős fal, csak menü vagy cookie-szöveg),\n"
            + "  akkor \"osszefoglalo\": \"NEM CIKK: <rövid ok>\".\n"
            + "- Ne vedd át ajánlott vagy kapcsolódó cikkek, reklámok szövegét.\n"
            + "\n"
            + "Válaszolj KIZÁRÓLAG egy érvényes JSON objektummal, Markdown nélkül:\n"
            + "{\"cim\": \"...\", \"datum\": \"\", \"kategoria\": \"...\", \"cimkek\": \"...\", \"osszefoglalo\": \"...\"}\n"
            + "\n"
            + "Forrás: {source}\n"
            + "URL: {url}\n"
            + "Cikk szövege:\n"
            + "{text}\n";

    static final String KAT_REGI = "- \"kategoria\": \"Főkategória - Alkategória\" alakban, magyarul\n"
            + "  (pl. \"Tudomány - Űrkutatás\", \"Technológia - Mesterséges intelligencia\",\n"
            + "  \"Gazdaság - Pénzügy\", \"Belföld - Politika\", \"Életmód - Egészség\").\n";

    /** v1.22: ha van kategoriak.txt, az AI csak arról a listáról választhat (legfeljebb 3-at). */
    static String promptSablon(List<Kategoria.Kat> katok) {
        if (katok == null || katok.isEmpty()) {
            return PROMPT;
        }
        StringBuilder b = new StringBuilder("- \"kategoriak\": 1–3 kategória vesszővel elválasztva, a legjellemzőbb elöl, KIZÁRÓLAG erről a listáról,\n"
                + "  betűre pontosan (új kategóriát kitalálni tilos; inkább kevesebb, mint erőltetett):\n");
        for (Kategoria.Kat k : katok) {
            b.append("  · ").append(k.nev);
            if (!k.leiras.isEmpty()) {
                b.append(" (").append(k.leiras).append(k.tartalek ? "; csak ha más nem illik" : "").append(')');
            }
            b.append('\n');
        }
        String s = b.toString().replace("{", "(").replace("}", ")");      // a helyőrzők miatt
        return PROMPT.replace(KAT_REGI, s).replace("\"kategoria\": \"...\"", "\"kategoriak\": \"...\"");
    }

    static final Pattern HELYORZO = Pattern.compile("\\{(title_hint|source|url|text)\\}");

    /** A prompt kitöltése egy menetben (a cikkszövegben lévő kapcsos zárójelek nem zavarnak). */
    static String prompt(String hint, String forras, String url, String szoveg) {
        Matcher m = HELYORZO.matcher(promptSablon(Kategoria.aktualis()));
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String k = m.group(1);
            String v = "title_hint".equals(k) ? hint : "source".equals(k) ? forras : "url".equals(k) ? url : szoveg;
            m.appendReplacement(sb, Matcher.quoteReplacement(v));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** Az új (gondolkodó) OpenAI-modellek: max_completion_tokens kell, temperature nem – o1…o9, gpt-5, gpt-6, … (v1.16.1: a 6-os és újabbak is). */
    static final Pattern GPT5 = Pattern.compile("^(o\\d|gpt-([5-9]|\\d{2,}))");
    static final long[] VARAKOZAS = {0, 15000, 45000, 90000};

    /** Szolgáltató-független hívás; 429 / 5xx esetén háromszor újrapróbál (15, 45, 90 mp), utána AIHiba. */
    static AiValasz hivAI(Beallitas b, Halozat h, String prompt, Megszakito m) throws AIHiba, NincsNet, VeglegesHiba {
        String url;
        Map<String, String> fej = new LinkedHashMap<>();
        Map<String, Object> body = new LinkedHashMap<>();
        List<Object> msgs = new ArrayList<>();
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("role", "user");
        msg.put("content", prompt);
        msgs.add(msg);
        if ("openai".equals(b.ai)) {
            url = "https://api.openai.com/v1/chat/completions";
            fej.put("Authorization", "Bearer " + b.kulcs);
            body.put("model", b.modell);
            body.put("messages", msgs);
            if (GPT5.matcher(b.modell == null ? "" : b.modell).find()) {
                body.put("max_completion_tokens", 2700L);
            } else {
                body.put("max_tokens", 900L);
                body.put("temperature", 0.2);
            }
        } else if ("gemini".equals(b.ai)) {
            url = "https://generativelanguage.googleapis.com/v1beta/models/" + b.modell + ":generateContent";
            fej.put("x-goog-api-key", b.kulcs);                // a kulcs ne a webcímben menjen
            Map<String, Object> part = new LinkedHashMap<>();
            part.put("text", prompt);
            Map<String, Object> content = new LinkedHashMap<>();
            content.put("parts", listOf(part));
            body.put("contents", listOf(content));
            Map<String, Object> gc = new LinkedHashMap<>();
            gc.put("temperature", 0.2);
            gc.put("maxOutputTokens", 4096L);                  // a „gondolkodó” modelleknek is maradjon hely
            body.put("generationConfig", gc);
        } else if ("claude".equals(b.ai)) {
            url = "https://api.anthropic.com/v1/messages";
            fej.put("x-api-key", b.kulcs);
            fej.put("anthropic-version", "2023-06-01");
            body.put("model", b.modell);
            // v1.6.2: a Claude 5.x (pl. Haiku 5.5) alapból „gondolkodik”, és ez is a max_tokens keretbe számít:
            // a 900-as keret elfogyott a válasz előtt. Nagyobb keret + alacsony erőfeszítés + gondolkodás kikapcsolva
            // (a régebbi modellek, amelyek ezt nem ismerik, egyszer visszalépnek a sima kérésre).
            body.put("max_tokens", 4096L);
            body.put("messages", msgs);
            if (!claudeExtraNelkul(b.modell)) {
                claudeExtra(body);
            }
        } else {
            throw new LealloHiba("Ismeretlen AI: " + b.ai);
        }
        String json = Json.ir(body);
        String utolso = "";
        boolean visszaleptunk = false;
        for (int vi = 0; vi < VARAKOZAS.length; vi++) {
            long varj = VARAKOZAS[vi];
            if (varj > 0) {
                alszik(varj, m);
            }
            if (m != null && m.leallitva()) {
                throw new AIHiba("leállítva");
            }
            AiHttp r;
            try {
                r = h.post(url, json, fej);
            } catch (SocketTimeoutException e) {
                utolso = "időtúllépés";
                continue;
            } catch (IOException e) {
                if (!h.netOk()) {
                    throw new NincsNet(Gyujto.rovid(e));
                }
                utolso = Gyujto.rovid(e);
                continue;
            }
            if (r.kod == 200) {
                return ertelmez(b.ai, r.test);
            }
            if ("claude".equals(b.ai) && r.kod == 400 && !visszaleptunk && body.containsKey("output_config")
                    && claudeParamHiba(r.test)) {
                // ez a modell nem ismeri az erőfeszítés / gondolkodás beállítást: sima kérés, azonnal újra
                visszaleptunk = true;
                claudeExtraNelkulJelol(b.modell);
                body.remove("output_config");
                body.remove("thinking");
                json = Json.ir(body);
                vi--;
                continue;
            }
            LealloHiba lh = leallo(b, r.kod, r.test);
            if (lh != null) {
                throw lh;
            }
            utolso = "HTTP " + r.kod + " " + hibaReszlet(r.test);
            if (r.kod == 429 || r.kod >= 500) {
                continue;
            }
            throw new AIHiba(utolso);
        }
        throw new AIHiba(utolso.isEmpty() ? "ismeretlen hiba" : utolso);
    }

    /** A Claude-modellek, amelyek nem fogadják el az output_config / thinking mezőt (futás közben tanulja meg). */
    private static final Set<String> CLAUDE_EXTRA_NELKUL = new HashSet<>();

    static synchronized boolean claudeExtraNelkul(String modell) {
        return CLAUDE_EXTRA_NELKUL.contains(modell);
    }

    static synchronized void claudeExtraNelkulJelol(String modell) {
        CLAUDE_EXTRA_NELKUL.add(modell);
    }

    static void claudeExtra(Map<String, Object> body) {
        Map<String, Object> oc = new LinkedHashMap<>();
        oc.put("effort", "low");                           // a lehető legkevesebb gondolkodás
        body.put("output_config", oc);
        Map<String, Object> th = new LinkedHashMap<>();
        th.put("type", "disabled");                        // egyszerű kinyerési feladat: nem kell gondolkodnia
        body.put("thinking", th);
    }

    static boolean claudeParamHiba(String test) {
        String t = test == null ? "" : test.toLowerCase(Locale.ROOT);
        return t.contains("output_config") || t.contains("effort") || t.contains("thinking");
    }

    static List<Object> listOf(Object o) {
        List<Object> l = new ArrayList<>();
        l.add(o);
        return l;
    }

    /** Várakozás másodpercenként ellenőrizve, hogy nem állították-e le a futást. */
    static void alszik(long ms, Megszakito m) {
        long hatra = ms;
        try {
            while (hatra > 0) {
                if (m != null && m.leallitva()) {
                    return;
                }
                long k = Math.min(hatra, 1000);
                alvo.alszik(k);
                hatra -= k;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** A hibaüzenet lényege (JSON-válaszból az error.message), legfeljebb 200 karakter. */
    static String hibaReszlet(String test) {
        String t = test == null ? "" : test;
        try {
            Object o = Json.olvas(t);
            Object msg = Json.ut(o, "error", "message");
            if (msg == null) {
                msg = Json.ut(o, "error");
            }
            if (msg != null) {
                t = String.valueOf(msg);
            }
        } catch (Exception ignored) {
            // nem JSON
        }
        t = egysor(t);
        return t.length() > 200 ? t.substring(0, 200) : t;
    }

    /** A végleges (a futást leállító) AI-hibák felismerése; null = nem ilyen. */
    static LealloHiba leallo(Beallitas b, int kod, String test) {
        String t = test == null ? "" : test;
        String lt = t.toLowerCase(Locale.ROOT);
        String r = hibaReszlet(t);
        if (kod == 401) {
            return new LealloHiba("Érvénytelen API-kulcs (" + b.ai + ", HTTP 401): " + r);
        }
        if (kod == 400 && (lt.contains("api_key_invalid") || lt.contains("api key not valid"))) {
            return new LealloHiba("Érvénytelen API-kulcs (" + b.ai + "): " + r);
        }
        if (kod == 403) {
            return new LealloHiba("Nincs jogosultság (" + b.ai + ", HTTP 403): " + r);
        }
        if (kod == 404) {
            return new LealloHiba("A modell nem található vagy nem elérhető: " + b.modell + " – " + r);
        }
        if (lt.contains("insufficient_quota") || lt.contains("credit balance is too low")) {
            return new LealloHiba("Elfogyott az egyenleg (" + b.ai + "): " + r);
        }
        if (kod == 429 && "gemini".equals(b.ai) && (lt.contains("perday") || lt.contains("per day") || lt.contains("per_day"))) {
            return new LealloHiba("Elfogyott a mai Gemini-keret (magyar idő szerint 9:00-kor nullázódik): " + r);
        }
        return null;
    }

    /** A válasz szövege és a tokenek a szolgáltató formátumából. */
    static AiValasz ertelmez(String ai, String test) throws AIHiba, VeglegesHiba {
        Object o;
        try {
            o = Json.olvas(test);
        } catch (IllegalArgumentException e) {
            throw new AIHiba("Váratlan AI-válasz (nem JSON): " + e.getMessage());
        }
        AiValasz v = new AiValasz();
        if ("openai".equals(ai)) {
            Object c = Json.ut(o, "choices", 0, "message", "content");
            if (!(c instanceof String) && c != null) {
                throw new AIHiba("Váratlan AI-válasz");
            }
            if (Json.ut(o, "choices", 0) == null) {
                throw new AIHiba("Váratlan AI-válasz: nincs choices");
            }
            v.szoveg = c == null ? "" : (String) c;
            v.be = Json.szam(Json.ut(o, "usage", "prompt_tokens"));
            v.ki = Json.szam(Json.ut(o, "usage", "completion_tokens"));
        } else if ("gemini".equals(ai)) {
            Object parts = Json.ut(o, "candidates", 0, "content", "parts");
            v.be = Json.szam(Json.ut(o, "usageMetadata", "promptTokenCount"));
            v.ki = Json.szam(Json.ut(o, "usageMetadata", "candidatesTokenCount"))
                    + Json.szam(Json.ut(o, "usageMetadata", "thoughtsTokenCount"));
            if (parts instanceof List) {
                StringBuilder sb = new StringBuilder();
                for (Object p : (List<?>) parts) {
                    if (Boolean.TRUE.equals(Json.ut(p, "thought"))) {
                        continue;
                    }
                    Object t = Json.ut(p, "text");
                    if (t instanceof String) {
                        sb.append((String) t);
                    }
                }
                v.szoveg = sb.toString();
            } else {
                Object blokk = Json.ut(o, "promptFeedback", "blockReason");
                Object fin = Json.ut(o, "candidates", 0, "finishReason");
                if (blokk != null || "SAFETY".equals(fin) || "PROHIBITED_CONTENT".equals(fin)) {
                    VeglegesHiba vh = new VeglegesHiba("az AI nem dolgozta fel (" + (blokk != null ? blokk : fin) + ")");
                    vh.tokenBe = v.be;
                    vh.tokenKi = v.ki;
                    throw vh;
                }
                throw new AIHiba("Váratlan AI-válasz: nincs szöveg" + (fin != null ? " (" + fin + ")" : ""));
            }
        } else {
            Object c = Json.ut(o, "content");
            if (!(c instanceof List)) {
                throw new AIHiba("Váratlan AI-válasz: nincs content");
            }
            StringBuilder sb = new StringBuilder();
            for (Object p : (List<?>) c) {
                Object tipus = Json.ut(p, "type");
                if (tipus != null && !"text".equals(tipus)) {
                    continue;                                   // thinking / redacted_thinking blokk
                }
                Object t = Json.ut(p, "text");
                if (t instanceof String) {
                    sb.append((String) t);
                }
            }
            v.szoveg = sb.toString();
            v.be = Json.szam(Json.ut(o, "usage", "input_tokens"));
            v.ki = Json.szam(Json.ut(o, "usage", "output_tokens"));
        }
        return v;
    }

    static final Pattern KERITES = Pattern.compile("^```(?:json)?\\s*|\\s*```$");
    static final Pattern OBJ = Pattern.compile("\\{.*\\}", Pattern.DOTALL);

    /** A parse_ai_json() átirata: kódkerítés le, az első „{” és az utolsó „}” közti rész JSON-ként. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> aiJson(String text) {
        String t = (text == null ? "" : text).trim();
        t = KERITES.matcher(t).replaceAll("");
        Matcher m = OBJ.matcher(t);
        if (!m.find()) {
            throw new IllegalArgumentException("nincs JSON a válaszban");
        }
        Object o = Json.olvas(m.group());
        if (!(o instanceof Map)) {
            throw new IllegalArgumentException("a válasz nem JSON-objektum");
        }
        return (Map<String, Object>) o;
    }

    static String szoveg(Object o) {
        if (o == null) {
            return "";
        }
        if (o instanceof List) {
            StringBuilder sb = new StringBuilder();
            for (Object x : (List<?>) o) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(x == null ? "" : String.valueOf(x));
            }
            return sb.toString();
        }
        if (o instanceof Boolean && !((Boolean) o)) {
            return "";
        }
        return String.valueOf(o);
    }

    /** Költség mikrodollárban: token × ($ / 1M token). */
    public static long koltsegMikro(long be, long ki, double arBe, double arKi) {
        return Math.round(be * Math.max(arBe, 0) + ki * Math.max(arKi, 0));
    }

    // ══════════════════════════════════════════════════════════════════════════
    // Címkék (a tag_clean.py / tags.js átirata)
    // ══════════════════════════════════════════════════════════════════════════

    static final String WRAP = "[]\"“”„‟«»";
    static final Pattern PY_LISTA = Pattern.compile(
            "^\\[\\s*((?:'[^']*'|\"[^\"]*\")\\s*(?:,\\s*(?:'[^']*'|\"[^\"]*\")\\s*)*,?\\s*)?\\]$");
    static final Pattern PY_ELEM = Pattern.compile("'([^']*)'|\"([^\"]*)\"");

    static List<String> splitTags(Object value) {
        List<String> out = new ArrayList<>();
        if (value == null) {
            return out;
        }
        if (value instanceof List) {
            for (Object x : (List<?>) value) {
                if (x != null) {
                    out.add(String.valueOf(x).replace(',', ' '));
                }
            }
            return out;
        }
        String s = String.valueOf(value).trim();
        List<String> items = null;
        if (s.startsWith("[")) {
            try {
                Object v = Json.olvas(s);
                if (v instanceof List) {
                    items = new ArrayList<>();
                    for (Object x : (List<?>) v) {
                        if (x != null) {
                            items.add(String.valueOf(x));
                        }
                    }
                }
            } catch (IllegalArgumentException e) {
                if (PY_LISTA.matcher(s).matches()) {
                    items = new ArrayList<>();
                    Matcher m = PY_ELEM.matcher(s);
                    while (m.find()) {
                        items.add(m.group(1) != null ? m.group(1) : m.group(2));
                    }
                }
            }
        }
        if (items == null) {
            out.addAll(Arrays.asList(s.split(",", -1)));
            return out;
        }
        for (String x : items) {
            out.add(x.replace(',', ' '));
        }
        return out;
    }

    static String trimChars(String s, String chars) {
        int a = 0;
        int b = s.length();
        while (a < b && chars.indexOf(s.charAt(a)) >= 0) {
            a++;
        }
        while (b > a && chars.indexOf(s.charAt(b - 1)) >= 0) {
            b--;
        }
        return s.substring(a, b);
    }

    static int darab(String s, char c) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == c) {
                n++;
            }
        }
        return n;
    }

    static String stripWrappers(String t) {
        t = t.trim();
        while (true) {
            String n = trimChars(t.trim(), WRAP).trim();
            if (n.length() > 2 && n.charAt(0) == '\'' && n.charAt(n.length() - 1) == '\'' && darab(n, '\'') == 2) {
                n = n.substring(1, n.length() - 1).trim();
            }
            if (n.equals(t)) {
                return n;
            }
            t = n;
        }
    }

    static boolean isAcronymShape(String tok) {
        if (!(tok.toUpperCase(Locale.ROOT).equals(tok) && !tok.toLowerCase(Locale.ROOT).equals(tok))) {
            return false;
        }
        int letters = 0;
        boolean digit = false;
        for (int i = 0; i < tok.length(); ) {
            int cp = tok.codePointAt(i);
            if (Character.isLetter(cp)) {
                letters++;
            }
            if (Character.isDigit(cp)) {
                digit = true;
            }
            i += Character.charCount(cp);
        }
        return letters >= 2 || (letters >= 1 && digit);
    }

    static String canonToken(String tok, Map<String, String> cmap) {
        String low = tok.toLowerCase(Locale.ROOT);
        if (cmap != null && cmap.containsKey(low)) {
            return cmap.get(low);
        }
        return isAcronymShape(tok) ? tok : low;
    }

    static final Pattern WS_SIMA = Pattern.compile("[" + SZOKOZ + "]+");

    /** Lista/szöveg → „a, b, c” (kisbetűs, a betűszavak és a szótár szerinti alakok maradnak, ismétlés nélkül). */
    public static String normalizeTags(Object value, Map<String, String> cmap) {
        Set<String> seen = new HashSet<>();
        StringBuilder sb = new StringBuilder();
        for (String raw : splitTags(value)) {
            String t = stripWrappers(WS_SIMA.matcher(raw).replaceAll(" "));
            if (t.isEmpty()) {
                continue;
            }
            StringBuilder tb = new StringBuilder();
            for (String tok : t.split(" ", -1)) {
                if (tb.length() > 0) {
                    tb.append(' ');
                }
                tb.append(canonToken(tok, cmap));
            }
            t = tb.toString();
            if (!seen.add(t.toLowerCase(Locale.ROOT))) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(t);
        }
        return sb.toString();
    }

    /** A hb_cikkek.merge_tags átirata: a meglévő címkék maradnak, az újak hozzáadódnak (ismétlés nélkül). */
    public static String mergeTags(String existing, String added, Map<String, String> cmap) {
        String e = existing == null ? "" : existing.trim();
        String a = added == null ? "" : added.trim();
        if (a.isEmpty()) {
            return e;
        }
        if (e.isEmpty()) {
            return normalizeTags(a, cmap);
        }
        return normalizeTags(e + ", " + a, cmap);
    }

    /** tag_case_map.json → szótár (hibás fájl: üres szótár). */
    public static Map<String, String> cmapOlvas(String json) {
        Map<String, String> out = new java.util.HashMap<>();
        try {
            Object o = Json.olvas(json == null ? "" : json.replace("\uFEFF", ""));
            if (o instanceof Map) {
                for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) {
                    out.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
                }
            }
        } catch (Exception ignored) {
            // hibás fájl
        }
        return out;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // A feldolgozási sor (az asztali PendingQueue átirata, kis memóriával: csak azonosítók)
    // ══════════════════════════════════════════════════════════════════════════

    /** Primitív long-lista. */
    public static final class LongLista {
        long[] a = new long[16];
        int n;

        public void add(long v) {
            if (n == a.length) {
                a = Arrays.copyOf(a, n * 2);
            }
            a[n++] = v;
        }

        void elejere(long v) {
            add(0);
            System.arraycopy(a, 0, a, 1, n - 1);
            a[0] = v;
        }

        long pop() {
            return a[--n];
        }

        public int size() {
            return n;
        }

        void kever(Random r) {
            for (int i = n - 1; i > 0; i--) {
                int j = r.nextInt(i + 1);
                long t = a[i];
                a[i] = a[j];
                a[j] = t;
            }
        }
    }

    /**
     * Sorrend (mint az asztalin): 1) a visszatett cikkek, 2) a témák találatai, 3) az eldöntetlenek
     * véletlen sorrendben, 4) a már eldöntöttek (a sor végén). A pop a lista végéről vesz.
     */
    public static final class Sor {
        private final LongLista prio = new LongLista();
        private final LongLista fo = new LongLista();
        private final LongLista kesoi = new LongLista();
        private final LongLista vissza = new LongLista();
        private final BitSet benne = new BitSet();
        private final BitSet kivett = new BitSet();
        private final BitSet kesoiJel = new BitSet();
        private int osszes;
        private int kivettDb;
        private long maxId;
        private final Random rnd;

        public Sor(Random rnd) {
            this.rnd = rnd;
        }

        /** Feltöltéskor: a sorrendet a kever() adja. */
        public synchronized void add(long id, boolean eldontott) {
            if (id <= 0 || id > Integer.MAX_VALUE || benne.get((int) id)) {
                return;
            }
            benne.set((int) id);
            osszes++;
            maxId = Math.max(maxId, id);
            if (eldontott) {
                kesoiJel.set((int) id);
                kesoi.add(id);
            } else {
                fo.add(id);
            }
        }

        public synchronized void kever() {
            fo.kever(rnd);
            kesoi.kever(rnd);
        }

        /** Futás közben érkezett új cikk: az eldöntetlen a következők közé, az eldöntött a legvégére. */
        public synchronized boolean uj(long id, boolean eldontott, boolean temaban) {
            if (id <= 0 || id > Integer.MAX_VALUE || benne.get((int) id)) {
                return false;
            }
            benne.set((int) id);
            osszes++;
            maxId = Math.max(maxId, id);
            if (eldontott) {
                kesoiJel.set((int) id);
                kesoi.elejere(id);
            } else {
                fo.add(id);
                if (temaban) {
                    prio.add(id);
                }
            }
            return true;
        }

        /** A témák találatai (a még ki nem vett, eldöntetlen cikkek közül) kerülnek előre. Visszaadja a számukat. */
        public synchronized int temak(LongLista talalat) {
            prio.n = 0;
            for (int i = 0; i < talalat.n; i++) {
                long id = talalat.a[i];
                if (id > 0 && id <= Integer.MAX_VALUE && benne.get((int) id) && !kivett.get((int) id) && !kesoiJel.get((int) id)) {
                    prio.add(id);
                }
            }
            prio.kever(rnd);
            return prio.n;
        }

        public synchronized long kovetkezo() {
            if (vissza.n > 0) {
                long id = vissza.a[0];
                System.arraycopy(vissza.a, 1, vissza.a, 0, vissza.n - 1);
                vissza.n--;
                return id;
            }
            for (LongLista l : new LongLista[] {prio, fo, kesoi}) {
                while (l.n > 0) {
                    long id = l.pop();
                    if (!kivett.get((int) id)) {
                        kivett.set((int) id);
                        kivettDb++;
                        return id;
                    }
                }
            }
            return -1;
        }

        /** Hálózati / átmeneti AI-hiba: a cikk visszakerül (a következő lesz). */
        public synchronized void visszatesz(long id) {
            vissza.add(id);
        }

        public synchronized int marad() {
            return osszes - kivettDb + vissza.n;
        }

        public synchronized int temabolMarad() {
            int k = 0;
            for (int i = 0; i < prio.n; i++) {
                if (!kivett.get((int) prio.a[i])) {
                    k++;
                }
            }
            return k;
        }

        public synchronized int eldontetlenMarad() {
            int k = 0;
            for (int i = 0; i < fo.n; i++) {
                if (!kivett.get((int) fo.a[i])) {
                    k++;
                }
            }
            return k;
        }

        public synchronized long maxId() {
            return maxId;
        }

        public synchronized int osszes() {
            return osszes;
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    // Kis JSON-kezelő (függőség nélkül; az Android org.json-ja helyett, hogy a laptopon is tesztelhető legyen)
    // ══════════════════════════════════════════════════════════════════════════

    public static final class Json {
        private final String s;
        private int i;

        private Json(String s) {
            this.s = s;
        }

        /** JSON → Map (LinkedHashMap) / List / String / Long / Double / Boolean / null. */
        public static Object olvas(String s) {
            if (s == null) {
                throw new IllegalArgumentException("üres");
            }
            Json p = new Json(s);
            p.ws();
            Object v = p.ertek(0);
            p.ws();
            if (p.i != s.length()) {
                throw new IllegalArgumentException("fölösleges szöveg a " + p.i + ". karakternél");
            }
            return v;
        }

        private IllegalArgumentException hiba(String m) {
            return new IllegalArgumentException(m + " (" + i + ". karakter)");
        }

        private void ws() {
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    i++;
                } else {
                    break;
                }
            }
        }

        private Object ertek(int mely) {
            if (mely > 200) {
                throw hiba("túl mély");
            }
            if (i >= s.length()) {
                throw hiba("váratlan vég");
            }
            char c = s.charAt(i);
            if (c == '{') {
                i++;
                Map<String, Object> m = new LinkedHashMap<>();
                ws();
                if (i < s.length() && s.charAt(i) == '}') {
                    i++;
                    return m;
                }
                while (true) {
                    ws();
                    if (i >= s.length() || s.charAt(i) != '"') {
                        throw hiba("kulcs kellene");
                    }
                    String k = sztring();
                    ws();
                    if (i >= s.length() || s.charAt(i) != ':') {
                        throw hiba("':' kellene");
                    }
                    i++;
                    ws();
                    m.put(k, ertek(mely + 1));
                    ws();
                    if (i < s.length() && s.charAt(i) == ',') {
                        i++;
                        continue;
                    }
                    if (i < s.length() && s.charAt(i) == '}') {
                        i++;
                        return m;
                    }
                    throw hiba("',' vagy '}' kellene");
                }
            }
            if (c == '[') {
                i++;
                List<Object> l = new ArrayList<>();
                ws();
                if (i < s.length() && s.charAt(i) == ']') {
                    i++;
                    return l;
                }
                while (true) {
                    ws();
                    l.add(ertek(mely + 1));
                    ws();
                    if (i < s.length() && s.charAt(i) == ',') {
                        i++;
                        continue;
                    }
                    if (i < s.length() && s.charAt(i) == ']') {
                        i++;
                        return l;
                    }
                    throw hiba("',' vagy ']' kellene");
                }
            }
            if (c == '"') {
                return sztring();
            }
            if (s.startsWith("true", i)) {
                i += 4;
                return Boolean.TRUE;
            }
            if (s.startsWith("false", i)) {
                i += 5;
                return Boolean.FALSE;
            }
            if (s.startsWith("null", i)) {
                i += 4;
                return null;
            }
            int a = i;
            if (i < s.length() && (s.charAt(i) == '-' || s.charAt(i) == '+')) {
                i++;
            }
            boolean tort = false;
            while (i < s.length()) {
                char d = s.charAt(i);
                if (d >= '0' && d <= '9') {
                    i++;
                } else if (d == '.' || d == 'e' || d == 'E' || ((d == '-' || d == '+') && i > a && (s.charAt(i - 1) == 'e' || s.charAt(i - 1) == 'E'))) {
                    tort = true;
                    i++;
                } else {
                    break;
                }
            }
            String num = s.substring(a, i);
            if (num.isEmpty() || num.equals("-") || num.equals("+")) {
                throw hiba("ismeretlen érték");
            }
            try {
                if (!tort) {
                    return Long.parseLong(num);
                }
                return Double.parseDouble(num);
            } catch (NumberFormatException e) {
                try {
                    return Double.parseDouble(num);
                } catch (NumberFormatException e2) {
                    throw hiba("hibás szám");
                }
            }
        }

        private String sztring() {
            i++;                                           // "
            StringBuilder sb = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c == '\\') {
                    if (i >= s.length()) {
                        break;
                    }
                    char e = s.charAt(i++);
                    switch (e) {
                        case 'n': sb.append('\n'); break;
                        case 't': sb.append('\t'); break;
                        case 'r': sb.append('\r'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'u':
                            if (i + 4 > s.length()) {
                                throw hiba("hibás \\u");
                            }
                            try {
                                sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                            } catch (NumberFormatException x) {
                                throw hiba("hibás \\u");
                            }
                            i += 4;
                            break;
                        case '"':
                        case '\\':
                        case '/':
                            sb.append(e);
                            break;
                        default:
                            throw hiba("hibás escape: \\" + e);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw hiba("lezáratlan szöveg");
        }

        /** Objektum → JSON-szöveg. */
        public static String ir(Object o) {
            StringBuilder sb = new StringBuilder();
            ir(o, sb);
            return sb.toString();
        }

        private static void ir(Object o, StringBuilder sb) {
            if (o == null) {
                sb.append("null");
            } else if (o instanceof String) {
                idez((String) o, sb);
            } else if (o instanceof Map) {
                sb.append('{');
                boolean elso = true;
                for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) {
                    if (!elso) {
                        sb.append(',');
                    }
                    elso = false;
                    idez(String.valueOf(e.getKey()), sb);
                    sb.append(':');
                    ir(e.getValue(), sb);
                }
                sb.append('}');
            } else if (o instanceof List) {
                sb.append('[');
                boolean elso = true;
                for (Object x : (List<?>) o) {
                    if (!elso) {
                        sb.append(',');
                    }
                    elso = false;
                    ir(x, sb);
                }
                sb.append(']');
            } else if (o instanceof Double || o instanceof Float) {
                double d = ((Number) o).doubleValue();
                sb.append(Double.isFinite(d) ? String.valueOf(d) : "null");
            } else if (o instanceof Number || o instanceof Boolean) {
                sb.append(o);
            } else {
                idez(String.valueOf(o), sb);
            }
        }

        static void idez(String s, StringBuilder sb) {
            sb.append('"');
            for (int k = 0; k < s.length(); k++) {
                char c = s.charAt(k);
                switch (c) {
                    case '"': sb.append("\\\""); break;
                    case '\\': sb.append("\\\\"); break;
                    case '\n': sb.append("\\n"); break;
                    case '\r': sb.append("\\r"); break;
                    case '\t': sb.append("\\t"); break;
                    case '\b': sb.append("\\b"); break;
                    case '\f': sb.append("\\f"); break;
                    default:
                        if (c < 0x20 || c == '\u2028' || c == '\u2029') {
                            sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                        } else {
                            sb.append(c);
                        }
                }
            }
            sb.append('"');
        }

        /** Út a fában: kulcs (String) vagy index (Integer). Hiány → null. */
        public static Object ut(Object o, Object... ut) {
            Object cur = o;
            for (Object k : ut) {
                if (cur == null) {
                    return null;
                }
                if (k instanceof Integer) {
                    if (!(cur instanceof List)) {
                        return null;
                    }
                    List<?> l = (List<?>) cur;
                    int ix = (Integer) k;
                    cur = ix >= 0 && ix < l.size() ? l.get(ix) : null;
                } else {
                    if (!(cur instanceof Map)) {
                        return null;
                    }
                    cur = ((Map<?, ?>) cur).get(String.valueOf(k));
                }
            }
            return cur;
        }

        public static long szam(Object o) {
            return o instanceof Number ? ((Number) o).longValue() : 0;
        }
    }
}
