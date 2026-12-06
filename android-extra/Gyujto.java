package __PACKAGE__;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.jsoup.select.Elements;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/**
 * ═══════════════════════════════════════════════════════════════════════════════
 * Cikkek – a HÍR-RADAR GYŰJTŐ magja (v1.5). Az asztali Hír-Radar lekérésének Java-átirata:
 *   hr_feeds.py (feeds.txt, resolve_source), hr_mixin_fetch.py (_fetch_body), hr_parsing.py (HTML-kiolvasás).
 *
 * Androidtól független (csak Java + jsoup), ezért gépen is tesztelhető. Az Android-rész (GyujtoWorker)
 * adja hozzá az adatbázis-írást (Tarolo), az értesítést és az ütemezést.
 *
 * Menete forrásonként: letöltés (gzip, átirányítások, 15 mp időkorlát) → ha RSS/Atom: a tételek (cím, link,
 * megjelenés ideje) · ha nem: HTML-kiolvasás (cikk-dobozok, címsorok, legfeljebb 50 link) → a rovat a link
 * domainjéből (resolve_source) → a Tarolo elmenti az újakat (ami már megvan vagy „látott”, kimarad).
 * ═══════════════════════════════════════════════════════════════════════════════
 */
public final class Gyujto {

    private Gyujto() {
    }

    // ── adatszerkezetek ──────────────────────────────────────────────────────────

    /** Egy sor a feeds.txt-ből: név | webcím | (rovat-szűrő). */
    public static final class Forras {
        public final String nev, url, szuro;

        public Forras(String nev, String url, String szuro) {
            this.nev = nev;
            this.url = url;
            this.szuro = szuro;
        }
    }

    /** Egy talált cikk. A pubDatum "yyyy-MM-dd HH:mm" (helyi idő) vagy üres. */
    public static final class Cikk {
        public final String url, cim, rovat, pubDatum;

        public Cikk(String url, String cim, String rovat, String pubDatum) {
            this.url = url;
            this.cim = cim;
            this.rovat = rovat;
            this.pubDatum = pubDatum == null ? "" : pubDatum;
        }
    }

    /** Egy forrás eredménye. mod: rss | html | "" (nem jutott el a feldolgozásig). */
    public static final class ForrasEredmeny {
        public String nev = "", mod = "", hiba = "";
        public int http, talalt, uj;
        public long bajt, ms;
    }

    /** Egy teljes kör összesítése. */
    public static final class Osszesito {
        public long kezdet, veg, bajt;
        public int uj, talalt, forrasok, hibas;
        public boolean leallitva;
        public String hiba = "";
        public final List<ForrasEredmeny> reszlet = new ArrayList<>();
    }

    /** Az új cikkek mentése (Android: hr.db). Visszaadja, hány cikk volt valóban új. Hibánál is hívódik (üres listával). */
    public interface Tarolo {
        int ment(String forrasNev, List<Cikk> cikkek) throws Exception;
    }

    /** Haladás-jelzés és leállítás. */
    public interface Figyelo {
        void halad(int i, int n, String nev);

        boolean leallitva();
    }

    // ── feeds.txt ────────────────────────────────────────────────────────────────

    /** A feeds.txt sorai (név | url | szűrő). Az üres és a #-tel kezdődő sorok kimaradnak. */
    public static List<Forras> beolvas(String text) {
        List<Forras> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        for (String line : text.split("\n", -1)) {
            String l = line.replace("\r", "");
            if (l.trim().isEmpty() || l.trim().startsWith("#")) {
                continue;
            }
            String[] p = l.split("\\|", -1);
            if (p.length >= 2) {
                String url = p[1].trim();
                if (url.isEmpty()) {
                    continue;
                }
                out.add(new Forras(p[0].trim(), url, p.length >= 3 ? p[2].trim() : ""));
            }
        }
        return out;
    }

    // ── egy teljes kör ───────────────────────────────────────────────────────────

    public static Osszesito futtat(List<Forras> lista, Tarolo tarolo, Figyelo figyelo) {
        Osszesito o = new Osszesito();
        o.kezdet = System.currentTimeMillis();
        Set<String> volt = new HashSet<>();
        Random rnd = new Random();
        int n = lista.size();
        for (int i = 0; i < n; i++) {
            if (figyelo != null && figyelo.leallitva()) {
                o.leallitva = true;
                break;
            }
            Forras f = lista.get(i);
            if (!volt.add(f.url)) {
                continue;                                   // ugyanaz a webcím kétszer: egyszer kérjük le
            }
            if (figyelo != null) {
                figyelo.halad(i + 1, n, f.nev);
            }
            ForrasEredmeny r = new ForrasEredmeny();
            r.nev = f.nev;
            long t0 = System.currentTimeMillis();
            List<Cikk> cikkek = new ArrayList<>();
            try {
                boolean mh = f.url.contains("magyarhirlap.hu");
                if (mh) {
                    try {
                        Thread.sleep(2000 + rnd.nextInt(2000));
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                }
                Valasz v;
                try {
                    v = letolt(f.url, mh, rnd);
                } catch (IOException e1) {
                    if (e1 instanceof SocketTimeoutException) {
                        throw e1;                           // lassú oldal: nem várunk rá még egyszer 15 mp-et
                    }
                    try {
                        Thread.sleep(3000);                 // egyszeri újrapróbálás (pl. pillanatnyi hálózati hiba)
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    v = letolt(f.url, mh, rnd);
                }
                long elozoBajt = 0;
                if (!mh && (v.kod == 403 || v.kod == 429)) {
                    // v1.6: a szerver elutasította (403) vagy túl sok kérés (429): még egyszer, teljes böngésző-fejlécekkel
                    try {
                        Thread.sleep(v.kod == 429 ? 5000 : 1500);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    elozoBajt = v.bajt;
                    v = letolt(f.url, true, rnd);
                }
                r.http = v.kod;
                r.bajt = v.bajt + elozoBajt;
                if (v.kod == 200) {
                    String[] mod = new String[1];
                    cikkek = feldolgoz(v.test, v.charset, v.vegsoUrl, f.nev, lista, mod);
                    r.mod = mod[0];
                    r.talalt = cikkek.size();
                } else {
                    r.hiba = "HTTP " + v.kod;
                }
            } catch (Exception e) {
                r.hiba = rovid(e);
            }
            try {
                r.uj = tarolo.ment(f.nev, cikkek);
            } catch (Exception e) {
                r.hiba = (r.hiba.isEmpty() ? "" : r.hiba + " · ") + "mentés: " + rovid(e);
            }
            r.ms = System.currentTimeMillis() - t0;
            o.reszlet.add(r);
            o.forrasok++;
            o.bajt += r.bajt;
            o.talalt += r.talalt;
            o.uj += r.uj;
            if (!r.hiba.isEmpty()) {
                o.hibas++;
            }
        }
        o.veg = System.currentTimeMillis();
        return o;
    }

    static String rovid(Exception e) {
        String m = e.getMessage();
        String s = e.getClass().getSimpleName() + (m == null ? "" : ": " + m);
        return s.length() > 160 ? s.substring(0, 160) + "…" : s;
    }

    // ── letöltés ─────────────────────────────────────────────────────────────────

    static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";
    static final String[] MH_UA = {
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:121.0) Gecko/20100101 Firefox/121.0",
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
    };
    static final int IDOKORLAT_MS = 15000;
    static final int MAX_MERET = 12 * 1024 * 1024;

    static final class Valasz {
        int kod;
        byte[] test = new byte[0];
        String charset;                 // a Content-Type szerint (lehet null: a feldolgozó maga deríti ki)
        String vegsoUrl;
        long bajt;                      // a ténylegesen letöltött (tömörített) bájtok
    }

    /** Számolja a hálózatról ténylegesen beolvasott bájtokat (a kicsomagolás előtt). */
    static final class Szamlalo extends FilterInputStream {
        long n;

        Szamlalo(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                n++;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int k = super.read(b, off, len);
            if (k > 0) {
                n += k;
            }
            return k;
        }
    }

    /** GET a böngészőhöz hasonló fejlécekkel; az átirányításokat (http ↔ https is) kézzel követi. */
    static Valasz letolt(String url, boolean mh, Random rnd) throws IOException {
        String cur = url;
        long osszes = 0;
        for (int lepes = 0; lepes < 8; lepes++) {
            HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
            try {
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(IDOKORLAT_MS);
                c.setReadTimeout(IDOKORLAT_MS);
                c.setRequestProperty("Accept-Encoding", "gzip");
                if (mh) {
                    c.setRequestProperty("User-Agent", MH_UA[rnd.nextInt(MH_UA.length)]);
                    c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8");
                    c.setRequestProperty("Accept-Language", "hu-HU,hu;q=0.9,en-US;q=0.8,en;q=0.7");
                    c.setRequestProperty("DNT", "1");
                    c.setRequestProperty("Upgrade-Insecure-Requests", "1");
                    c.setRequestProperty("Sec-Fetch-Dest", "document");
                    c.setRequestProperty("Sec-Fetch-Mode", "navigate");
                    c.setRequestProperty("Sec-Fetch-Site", "none");
                    c.setRequestProperty("Cache-Control", "max-age=0");
                    c.setRequestProperty("Referer", "https://www.google.com/");
                } else {
                    c.setRequestProperty("User-Agent", UA);
                    c.setRequestProperty("Accept", "*/*");
                }
                int kod = c.getResponseCode();
                if (kod >= 300 && kod < 400 && kod != 304) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) {
                        throw new IOException("Átirányítás cél nélkül (HTTP " + kod + ")");
                    }
                    cur = new URL(new URL(cur), loc).toString();
                    continue;
                }
                Valasz v = new Valasz();
                v.kod = kod;
                v.vegsoUrl = cur;
                v.charset = charsetOf(c.getContentType());
                if (kod == 200) {
                    Szamlalo sz = new Szamlalo(c.getInputStream());
                    InputStream in = sz;
                    String enc = c.getContentEncoding();
                    if (enc != null && enc.toLowerCase(Locale.ROOT).contains("gzip")) {
                        in = new GZIPInputStream(sz);
                    } else if (enc != null && enc.toLowerCase(Locale.ROOT).contains("deflate")) {
                        in = new InflaterInputStream(sz);
                    }
                    try {
                        v.test = beolvasMind(in);
                    } finally {
                        try {
                            in.close();
                        } catch (IOException ignored) {
                            // nem végzetes
                        }
                    }
                    osszes += sz.n;
                }
                v.bajt = osszes;
                return v;
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("Túl sok átirányítás");
    }

    static byte[] beolvasMind(InputStream in) throws IOException {
        return beolvasMind(in, MAX_MERET);
    }

    /** v1.7: nagyobb korláttal is (a kötegek eredményfájlja több MB lehet). */
    static byte[] beolvasMind(InputStream in, int max) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream(64 * 1024);
        byte[] buf = new byte[16 * 1024];
        int k;
        while ((k = in.read(buf)) > 0) {
            bo.write(buf, 0, k);
            if (bo.size() > max) {
                throw new IOException("Túl nagy válasz (> " + (max >> 20) + " MB)");
            }
        }
        return bo.toByteArray();
    }

    static String charsetOf(String contentType) {
        if (contentType == null) {
            return null;
        }
        Matcher m = Pattern.compile("charset\\s*=\\s*\"?([A-Za-z0-9_.:-]+)", Pattern.CASE_INSENSITIVE).matcher(contentType);
        return m.find() ? m.group(1) : null;
    }

    // ── feldolgozás: RSS/Atom, különben HTML ─────────────────────────────────────

    /** mod[0] = "rss" vagy "html". */
    public static List<Cikk> feldolgoz(byte[] test, String charset, String baseUrl, String feedName, List<Forras> feeds, String[] mod) throws IOException {
        Document x = parseBiztos(test, charset, baseUrl, Parser.xmlParser());
        Elements items = x.getElementsByTag("item");
        if (items.isEmpty()) {
            items = x.getElementsByTag("entry");
        }
        if (!items.isEmpty()) {
            mod[0] = "rss";
            return rssCikkek(items, feedName, feeds);
        }
        mod[0] = "html";
        Document h = parseBiztos(test, charset, baseUrl, Parser.htmlParser());
        return htmlCikkek(h, baseUrl, feedName, feeds);
    }

    /** jsoup-feldolgozás; ha a fejlécben megadott karakterkészlet ismeretlen, a jsoup maga deríti ki. */
    static Document parseBiztos(byte[] test, String charset, String baseUrl, Parser p) throws IOException {
        try {
            return Jsoup.parse(new ByteArrayInputStream(test), charset, baseUrl, p);
        } catch (IllegalArgumentException e) {        // pl. IllegalCharsetNameException / UnsupportedCharsetException
            return Jsoup.parse(new ByteArrayInputStream(test), null, baseUrl, p);
        }
    }

    static Element gyerek(Element e, String... nevek) {
        for (String nev : nevek) {
            for (Element c : e.children()) {
                if (c.normalName().equals(nev)) {
                    return c;
                }
            }
        }
        return null;
    }

    static List<Cikk> rssCikkek(Elements items, String feedName, List<Forras> feeds) {
        List<Cikk> out = new ArrayList<>();
        Set<String> volt = new HashSet<>();
        for (Element it : items) {
            Element t = gyerek(it, "title");
            if (t == null) {
                continue;
            }
            String lnk = "";
            // RSS: <link>szöveg</link> · Atom: <link href="…"> (a rel="alternate" vagy rel nélküli az elsődleges)
            Element elso = null;
            for (Element c : it.children()) {
                if (!c.normalName().equals("link")) {
                    continue;
                }
                String txt = c.text().trim();
                if (!txt.isEmpty()) {
                    elso = c;
                    lnk = txt;
                    break;
                }
                String rel = c.attr("rel");
                if (!c.attr("href").isEmpty() && (rel.isEmpty() || rel.equals("alternate"))) {
                    elso = c;
                    lnk = c.attr("href").trim();
                    break;
                }
                if (elso == null && !c.attr("href").isEmpty()) {
                    elso = c;
                    lnk = c.attr("href").trim();
                }
            }
            if (lnk.isEmpty()) {
                Element g = gyerek(it, "guid", "id");               // tartalék: a guid / Atom id, ha webcím
                if (g != null && g.text().trim().startsWith("http")) {
                    lnk = g.text().trim();
                }
            }
            if (lnk.isEmpty() || !volt.add(lnk)) {
                continue;
            }
            String cim = tiszta(t.text());
            Element d = gyerek(it, "pubdate", "dc:date", "published", "updated", "a10:updated");
            String pub = d == null ? "" : datum(d.text());
            out.add(new Cikk(lnk, cim, rovat(lnk, feedName, feeds, cim), pub));
        }
        return out;
    }

    static String tiszta(String s) {
        return s == null ? "" : s.replaceAll("\\s+", " ").trim();
    }

    // ── HTML-kiolvasás (hr_parsing.extract_articles_from_html) ──────────────────────
    static final Pattern CIKK_OSZTALY = Pattern.compile("(article|post|item|card|entry|content)", Pattern.CASE_INSENSITIVE);
    static final Pattern EV_202X = Pattern.compile("/202[0-9]");
    static final Pattern EV_202X_PER = Pattern.compile("/202[0-9]/");
    static final Pattern EV_4 = Pattern.compile("/[0-9]{4}/");

    static List<Cikk> htmlCikkek(Document doc, String baseUrl, String feedName, List<Forras> feeds) {
        List<Cikk> out = new ArrayList<>();
        Set<String> volt = new LinkedHashSet<>();
        String alap = alapUrl(baseUrl);
        for (Element art : doc.select("article, div")) {
            String cls = art.className();
            if (cls.isEmpty() || !CIKK_OSZTALY.matcher(cls).find()) {
                continue;
            }
            Element a = art.selectFirst("a[href]");
            if (a == null) {
                continue;
            }
            String link = a.attr("href").trim();
            String cim = null;
            for (String tag : new String[] {"h1", "h2", "h3", "h4"}) {
                Element te = art.selectFirst(tag);
                if (te != null) {
                    cim = tiszta(te.text());
                    break;
                }
            }
            if (cim == null || cim.isEmpty()) {
                Element te = art.selectFirst("[class~=(?i)title]");
                if (te != null) {
                    cim = tiszta(te.text());
                }
            }
            if (cim == null || cim.isEmpty()) {
                cim = tiszta(a.text());
            }
            if (cim.isEmpty()) {
                cim = tiszta(a.attr("title"));
            }
            if (cim.length() < 15 || link.contains("/cimke/") || link.contains("/szerzo/") || link.contains("/tag/") || link.contains("/author/")) {
                continue;
            }
            link = abszolut(link, alap);
            if (link == null) {
                continue;
            }
            if (baseUrl.contains("magyarhirlap.hu") && !EV_202X.matcher(link).find()) {
                continue;
            }
            if (baseUrl.contains("raketa.hu") && !EV_202X_PER.matcher(link).find()) {
                continue;
            }
            if (baseUrl.contains("atv.hu") && !EV_4.matcher(link).find()) {
                continue;
            }
            if (volt.add(link)) {
                out.add(new Cikk(link, cim, rovat(link, feedName, feeds, cim), ""));
            }
        }
        if (out.size() < 5) {
            for (Element a : doc.select("a[href]")) {
                String link = a.attr("href").trim();
                String cim = tiszta(a.text());
                if (cim.isEmpty()) {
                    cim = tiszta(a.attr("title"));
                }
                if (cim.length() < 15) {
                    continue;
                }
                link = abszolut(link, alap);
                if (link == null) {
                    continue;
                }
                if (link.contains("/cimke/") || link.contains("/szerzo/") || link.contains("/tag/") || link.contains("/author/") || link.contains("/oldal/") || link.contains("/page/")) {
                    continue;
                }
                if (volt.add(link)) {
                    out.add(new Cikk(link, cim, rovat(link, feedName, feeds, cim), ""));
                }
            }
        }
        return out.size() > 50 ? new ArrayList<>(out.subList(0, 50)) : out;
    }

    /** "séma://domain" a forrás webcíméből (a Python f"{scheme}://{netloc}"). */
    static String alapUrl(String baseUrl) {
        int i = baseUrl.indexOf("://");
        if (i < 0) {
            return "";
        }
        int j = i + 3;
        while (j < baseUrl.length() && "/?#".indexOf(baseUrl.charAt(j)) < 0) {
            j++;
        }
        return baseUrl.substring(0, i).toLowerCase(Locale.ROOT) + "://" + baseUrl.substring(i + 3, j);
    }

    static String abszolut(String link, String alap) {
        if (link.startsWith("/")) {
            return alap + link;
        }
        return link.startsWith("http") ? link : null;
    }

    // ── megjelenés ideje ─────────────────────────────────────────────────────────
    static final String[] DATUM_MINTAK = {
        "EEE, d MMM yyyy HH:mm:ss Z", "EEE, d MMM yyyy HH:mm:ss zzz", "EEE, d MMM yyyy HH:mm Z", "EEE, d MMM yyyy HH:mm zzz",
        "d MMM yyyy HH:mm:ss Z", "d MMM yyyy HH:mm:ss zzz",
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ssZ", "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd",
    };

    /** RSS/Atom dátum → "yyyy-MM-dd HH:mm" helyi idő szerint; ha nem értelmezhető: "". */
    public static String datum(String s) {
        if (s == null) {
            return "";
        }
        String t = s.trim().replaceAll("\\s+", " ");
        if (t.isEmpty()) {
            return "";
        }
        Date d = datumParse(t);
        if (d == null) {
            int k = t.indexOf(", ");                       // pl. magyar napnév: „Cs, 04 Dec 2026 …”
            if (k > 0 && k <= 5) {
                d = datumParse(t.substring(k + 2));
            }
        }
        if (d == null) {
            return "";
        }
        SimpleDateFormat ki = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        ki.setTimeZone(TimeZone.getDefault());
        String r = ki.format(d);
        return r.compareTo("1990") < 0 || r.compareTo("2100") > 0 ? "" : r;
    }

    static Date datumParse(String t) {
        for (String p : DATUM_MINTAK) {
            SimpleDateFormat f = new SimpleDateFormat(p, Locale.US);
            f.setLenient(false);
            try {
                ParsePosition pos = new ParsePosition(0);
                Date d = f.parse(t, pos);
                if (d != null && pos.getIndex() == t.length()) {
                    return d;
                }
            } catch (RuntimeException ignored) {
                // a következő mintával próbálkozunk
            }
        }
        return null;
    }

    // ── rovat: resolve_source (hr_feeds.py) ──────────────────────────────────────

    /** A webcím domainje (kisbetűvel, a "www." nélkül) – a Python urlparse(url).netloc szerint. */
    static String netloc(String url) {
        if (url == null) {
            return "";
        }
        int i = url.indexOf("://");
        if (i <= 0) {
            return "";
        }
        for (int k = 0; k < i; k++) {
            char ch = url.charAt(k);
            if (!(Character.isLetterOrDigit(ch) || ch == '+' || ch == '-' || ch == '.')) {
                return "";
            }
        }
        int j = i + 3;
        int e = j;
        while (e < url.length() && "/?#".indexOf(url.charAt(e)) < 0) {
            e++;
        }
        return url.substring(j, e).toLowerCase(Locale.ROOT);
    }

    static String cleanNetloc(String url) {
        String n = netloc(url);
        return n.startsWith("www.") ? n.substring(4) : n;
    }

    static boolean domainMatch(String feedNetloc, String urlNetloc) {
        if (feedNetloc.isEmpty() || urlNetloc.isEmpty()) {
            return false;
        }
        return urlNetloc.equals(feedNetloc) || urlNetloc.endsWith("." + feedNetloc);
    }

    /** HÍRKERESŐ átirányító linkeknél a valódi cél (a query url= paramétere). */
    static String realUrl(String url) {
        if (!netloc(url).contains("hirkereso.hu")) {
            return url;
        }
        int q = url.indexOf('?');
        if (q < 0) {
            return url;
        }
        int h = url.indexOf('#', q);
        String qs = h < 0 ? url.substring(q + 1) : url.substring(q + 1, h);
        for (String part : qs.split("[&;]")) {
            int eq = part.indexOf('=');
            if (eq < 0) {
                continue;
            }
            String k = pctDecode(part.substring(0, eq).replace('+', ' '));
            String v = pctDecode(part.substring(eq + 1).replace('+', ' '));
            if ("url".equals(k) && v != null && !v.isEmpty()) {
                String vv = pctDecode(v);
                return vv == null ? v : vv;
            }
        }
        return url;
    }

    static String normalizeLabel(String s) {
        if (s == null) {
            return "";
        }
        s = s.toLowerCase(Locale.ROOT).trim();
        if (s.startsWith("www.")) {
            s = s.substring(4);
        }
        for (String suf : new String[] {".hu", ".com", ".org", ".net", ".eu", ".info"}) {
            if (s.endsWith(suf)) {
                s = s.substring(0, s.length() - suf.length());
                break;
            }
        }
        s = Normalizer.normalize(s, Normalizer.Form.NFKD).replaceAll("\\p{M}", "");
        return s.replaceAll("[^a-z0-9]", "");
    }

    static String trailingSource(String title) {
        if (title == null || title.isEmpty()) {
            return null;
        }
        for (String sep : new String[] {" - ", " – ", " — "}) {
            int idx = title.lastIndexOf(sep);
            if (idx != -1) {
                String cand = title.substring(idx + sep.length()).trim();
                if (cand.length() >= 2 && cand.length() <= 40) {
                    return cand;
                }
            }
        }
        return null;
    }

    static String matchLabel(String label, List<Forras> feeds) {
        String norm = normalizeLabel(label);
        if (norm.isEmpty()) {
            return null;
        }
        for (Forras f : feeds) {
            if (!f.szuro.isEmpty()) {
                continue;
            }
            if (normalizeLabel(cleanNetloc(f.url)).equals(norm) || normalizeLabel(f.nev).equals(norm)) {
                return f.nev;
            }
        }
        return null;
    }

    /** A cikk rovata (forrásneve) a link domainje alapján – a leghosszabb egyező domainű forrás nyer. */
    public static String rovat(String url, String eredeti, List<Forras> feeds, String cim) {
        String real = realUrl(url);
        String un = cleanNetloc(real);
        if (un.isEmpty()) {
            return eredeti;
        }
        if (un.contains("google.com") && cim != null && !cim.isEmpty()) {
            String ex = trailingSource(cim);
            if (ex != null) {
                String m = matchLabel(ex, feeds);
                return m != null ? m : ex;
            }
        }
        int max = -1;
        List<String> holtverseny = new ArrayList<>();
        for (Forras f : feeds) {
            if (!f.szuro.isEmpty()) {
                continue;                                      // rovat-feedek kihagyva
            }
            String fn = cleanNetloc(f.url);
            if (domainMatch(fn, un)) {
                if (fn.length() > max) {
                    max = fn.length();
                    holtverseny.clear();
                }
                if (fn.length() == max) {
                    holtverseny.add(f.nev);
                }
            }
        }
        if (holtverseny.isEmpty()) {
            return eredeti;
        }
        if (holtverseny.size() == 1 || !holtverseny.contains(eredeti)) {
            return holtverseny.get(0);
        }
        return eredeti;
    }

    /** A cikk domainje a bookmarks.domain mezőhöz (kisbetű, "www." nélkül). */
    // ── v1.12: domain-álnevek – ugyanaz a cikk két címen; a fő alakra írjuk (így egy azonosítót kap) ──────
    // A Hír-Radar v3.2 és a HunterBot v1.35 ugyanezt a listát használja. Saját lista: Cikkek/domain_alias.txt.
    static final String[][] ALAP_ALIASOK = {
            {"borsonline.origo.hu", "www.borsonline.hu"}, {"borsonline.hu", "www.borsonline.hu"},
            {"gsplus.hu", "www.pcwplus.hu"}, {"www.gsplus.hu", "www.pcwplus.hu"}, {"pcwplus.hu", "www.pcwplus.hu"},
    };
    private static volatile java.util.Map<String, String> aliasok = aliasTerkep(null);

    /** A beépített lista + a domain_alias.txt sorai (forrás-host = fő-host; # megjegyzés). */
    static java.util.Map<String, String> aliasTerkep(String szoveg) {
        java.util.Map<String, String> a = new java.util.HashMap<>();
        for (String[] x : ALAP_ALIASOK) {
            a.put(x[0], x[1]);
        }
        if (szoveg != null) {
            for (String sor : szoveg.split("\r?\n")) {
                int h = sor.indexOf('#');
                String t = (h >= 0 ? sor.substring(0, h) : sor).trim();
                int e = t.indexOf('=');
                if (e <= 0) {
                    continue;
                }
                String k = t.substring(0, e).trim().toLowerCase(Locale.ROOT).replaceFirst("^https?://", "").replaceAll("/+$", "");
                String v = t.substring(e + 1).trim().toLowerCase(Locale.ROOT).replaceFirst("^https?://", "").replaceAll("/+$", "");
                if (!k.isEmpty() && !v.isEmpty() && !k.equals(v)) {
                    a.put(k, v);
                }
            }
        }
        return a;
    }

    /** A domain_alias.txt beolvasása (a kör elején); ha nincs, a beépített lista marad. Visszaadja a darabszámot. */
    public static int aliasBetolt(String szoveg) {
        aliasok = aliasTerkep(szoveg);
        return aliasok.size();
    }

    /** A webcím a fő alakjára (csak a host változik; a többi része marad). */
    public static String alias(String url) {
        if (url == null) {
            return null;
        }
        java.util.regex.Matcher m = ALIAS_URL.matcher(url.trim());
        if (!m.find()) {
            return url;
        }
        String cel = aliasok.get(m.group(2).toLowerCase(Locale.ROOT));
        return cel == null ? url : m.group(1) + cel + url.trim().substring(m.end(2));
    }

    private static final java.util.regex.Pattern ALIAS_URL = java.util.regex.Pattern.compile("^(https?://)([^/?#:@]+)", java.util.regex.Pattern.CASE_INSENSITIVE);

    public static String domain(String url) {
        return cleanNetloc(url);
    }

    // ── cikk-azonosító (schema.js makeUid / cikkek_schema.make_uid pontos mása) ──────
    static final Set<String> KOVETO = new HashSet<>();

    static {
        String[] k = {"utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "utm_id", "utm_reader",
            "fbclid", "gclid", "partner", "ref", "source", "mc_cid", "mc_eid", "trk", "wt.mc_id", "rss_feed"};
        for (String s : k) {
            KOVETO.add(s);
        }
    }

    /** decodeURIComponent: szigorú UTF-8; hibánál null (a JS kivételt dob, ilyenkor marad az eredeti). */
    static String pctDecode(String s) {
        if (s.indexOf('%') < 0) {
            return s;
        }
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        StringBuilder sb = new StringBuilder();
        int i = 0;
        try {
            while (i < s.length()) {
                char ch = s.charAt(i);
                if (ch == '%') {
                    if (i + 2 >= s.length()) {
                        return null;
                    }
                    int hi = Character.digit(s.charAt(i + 1), 16), lo = Character.digit(s.charAt(i + 2), 16);
                    if (hi < 0 || lo < 0) {
                        return null;
                    }
                    bo.write(hi * 16 + lo);
                    i += 3;
                } else {
                    if (bo.size() > 0) {
                        sb.append(strictUtf8(bo.toByteArray()));
                        bo.reset();
                    }
                    sb.append(ch);
                    i++;
                }
            }
            if (bo.size() > 0) {
                sb.append(strictUtf8(bo.toByteArray()));
            }
        } catch (CharacterCodingException e) {
            return null;
        }
        return sb.toString();
    }

    static String strictUtf8(byte[] b) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(b)).toString();
    }

    /** JS String.prototype.trim: a szóköz jellegű karakterek mindkét végén. */
    static String jsTrim(String s) {
        int a = 0, b = s.length();
        while (a < b && jsSpace(s.charAt(a))) {
            a++;
        }
        while (b > a && jsSpace(s.charAt(b - 1))) {
            b--;
        }
        return s.substring(a, b);
    }

    static boolean jsSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000B' || c == '\f' || c == '\u00A0' || c == '\uFEFF'
                || c == '\u1680' || (c >= '\u2000' && c <= '\u200A') || c == '\u2028' || c == '\u2029' || c == '\u202F'
                || c == '\u205F' || c == '\u3000';
    }

    public static String normalizeUrl(String url) {
        String u = jsTrim(url == null ? "" : url).toLowerCase(Locale.ROOT);
        String frag = "";
        int hi = u.indexOf('#');
        if (hi >= 0) {
            frag = u.substring(hi);
            u = u.substring(0, hi);
            if (frag.equals("#")) {
                frag = "";
            }
        }
        String qs = "";
        int qi = u.indexOf('?');
        if (qi >= 0) {
            qs = u.substring(qi + 1);
            u = u.substring(0, qi);
        }
        List<String> kept = new ArrayList<>();
        for (String p : qs.split("&", -1)) {
            if (p.isEmpty()) {
                continue;
            }
            int eq = p.indexOf('=');
            String k = eq < 0 ? p : p.substring(0, eq);
            String dk = pctDecode(k.replace('+', ' '));
            if (dk != null) {
                k = dk;
            }
            if (!KOVETO.contains(k.toLowerCase(Locale.ROOT))) {
                kept.add(p);
            }
        }
        String r = u + (kept.isEmpty() ? "" : "?" + String.join("&", kept)) + frag;
        if (!r.contains("#")) {
            int e = r.length();
            while (e > 0 && r.charAt(e - 1) == '/') {
                e--;
            }
            r = r.substring(0, e);
        }
        return r;
    }

    static long cyrb53(String str) {
        int h1 = 0xdeadbeef, h2 = 0x41c6ce57;
        for (int i = 0; i < str.length(); i++) {
            int ch = str.charAt(i);
            h1 = (h1 ^ ch) * (int) 2654435761L;
            h2 = (h2 ^ ch) * 1597334677;
        }
        h1 = (h1 ^ (h1 >>> 16)) * (int) 2246822507L;
        h1 ^= (h2 ^ (h2 >>> 13)) * (int) 3266489909L;
        h2 = (h2 ^ (h2 >>> 16)) * (int) 2246822507L;
        h2 ^= (h1 ^ (h1 >>> 13)) * (int) 3266489909L;
        return 4294967296L * (2097151 & h2) + (h1 & 0xffffffffL);
    }

    /** A cikk állandó azonosítója: 14 hexa jegy. */
    public static String uid(String url) {
        String h = Long.toHexString(cyrb53(normalizeUrl(url)));
        StringBuilder sb = new StringBuilder();
        for (int i = h.length(); i < 14; i++) {
            sb.append('0');
        }
        return sb.append(h).toString();
    }

    /** A futás ideje a bookmarks.add_date-hez (mint az asztali Hír-Radar: "yyyy-MM-dd HH:mm"). */
    public static String most(String minta) {
        SimpleDateFormat f = new SimpleDateFormat(minta, Locale.ROOT);
        f.setTimeZone(TimeZone.getDefault());
        return f.format(new Date());
    }
}
