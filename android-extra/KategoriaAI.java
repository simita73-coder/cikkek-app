package __PACKAGE__;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDatabaseLockedException;
import android.database.sqlite.SQLiteStatement;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cikkek – 🤖 kategória-besorolás AI-val, tartalomkészítés nélkül (v1.22).
 *
 * A Claude a címet, a webcímet és a zárt listát (kategoriak.txt – minden indításkor frissen beolvasva) kapja meg, egy
 * kérésben 50 cikkel. v1.22.1: kérhetően a címkéket (mit = 1) vagy a címkéket és a tartalom elejét is (mit = 2); ahol nincs
 * címke, de van tartalom, ott az 1-es fokozat is a tartalom elejét küldi. Ami nincs a listán, azt a program eldobja (Kategoria.ervenyes).
 *
 *  🧪 próba:   500 véletlen cikk, azonnali hívással; az eredmény csak egy fájlba kerül (kat_proba.json), az adatbázisba
 *              akkor, ha a felhasználó az összevetés után kéri
 *  ▶ éles:    a kért darabszám, a legújabbtól visszafelé, kötegben (Message Batches, fél ár); az eredményt a KotegWorker
 *              hívja le és írja be, bezárt appnál is (a kötegek közös listájában fajta = "kat")
 *
 * Kimarad: amit a felhasználó adott (en), amit már az AI adott (ai), és ami törlésre van jelölve.
 * A cikkeket az állandó azonosító (uid) köti össze, így az sem baj, ha közben összevonás volt.
 */
public final class KategoriaAI {

    private KategoriaAI() {
    }

    static final int EGY_KERES = 50;                 // cikk egy kérésben
    static int KOTEG_KERES = 1000;                   // kérés egy kötegben (= 50 000 cikk); a gépi tesztben kisebb
    static final int PROBA_DB = 500;
    static final int CIMKE_MAX = 200;                // karakter
    static final int TARTALOM_MAX = 350;
    static final String PROBA_FAJL = "kat_proba.json";
    static final String SORREND_UJ = "id DESC";
    static final String FELT = Kategoria.SZABAD + " AND COALESCE(decision, '') <> 'torolni' AND " + Kategoria.CIM + " <> ''";

    public static final class Cikk {
        public long id;
        public String uid = "";
        public String cim = "";
        public String url = "";
        public String forras = "";
        public String cimkek = "";
        public String tartalom = "";
        public String regi = "";
        public String regiKi = "";
    }

    public interface Figyelo {
        void jelez(String szoveg, long kesz, long ossz);
    }

    private static volatile boolean fut;
    private static volatile boolean leall;
    private static volatile String most = "";

    public static boolean fut() {
        return fut;
    }

    public static void leallit() {
        leall = true;
    }

    static synchronized void foglal() {
        if (fut) {
            throw new IllegalStateException("Már fut egy AI-besorolás");
        }
        fut = true;
        leall = false;
        most = "";
    }

    // ── a kérés és a válasz ─────────────────────────────────────────────────────

    /** A listát tartalmazó utasítás + a cikkek. */
    public static String prompt(List<Kategoria.Kat> katok, List<Cikk> cikkek) {
        StringBuilder b = new StringBuilder();
        b.append("Magyar hírarchívum cikkeit sorolod be a cím, a webcím és – ha van – a címkék és a tartalom alapján.\n\n"
                + "SZABÁLYOK\n"
                + "- Minden cikk 1–3 kategóriát kap, KIZÁRÓLAG az alábbi listából, betűre pontosan a listán szereplő néven.\n"
                + "- Új kategóriát kitalálni tilos. A zárójeles csoportnév nem kategória.\n"
                + "- A legjellemzőbb áll elöl. Csak azt add meg, amiről a cikk TÉNYLEGESEN szól: egy jó kategória jobb, mint három erőltetett.\n"
                + "- Szóképek, nevek ne tévesszenek meg (pl. „megrendítő szavakkal” nem Nyelv, „vihart kavart” nem Időjárás).\n"
                + "- Ha van címke vagy tartalom, az a mérvadó: a cím gyakran csak figyelemfelkeltő.\n"
                + "- A webcímben lévő rovat segítség, de nem kötelez.\n"
                + "- Ha egyik sem illik, vagy a címből nem derül ki: -\n\n"
                + "KATEGÓRIÁK\n");
        for (Kategoria.Kat k : katok) {
            b.append("- ").append(k.nev).append(": ").append(k.leiras.isEmpty() ? k.csoport : k.leiras);
            if (k.tartalek) {
                b.append(" (csak ha más nem illik rá)");
            }
            b.append('\n');
        }
        b.append("\nVÁLASZ: minden cikkhez pontosan egy sor, a cikk számával, vesszővel elválasztott kategóriákkal, semmi más. Például:\n"
                + "1: ").append(katok.get(0).nev);
        if (katok.size() > 1) {
            b.append(", ").append(katok.get(1).nev);
        }
        b.append("\n2: -\n\nCIKKEK\n");
        int i = 0;
        for (Cikk c : cikkek) {
            b.append(++i).append(". ").append(Tartalom.vag(Tartalom.egysor(c.cim), 220));
            String u = rovidUrl(c.url);                   // (a Google-hírek webcíme csak kódolt azonosító)
            if (!u.isEmpty()) {
                b.append(" | ").append(u);
            }
            if (!c.cimkek.isEmpty()) {
                b.append(" | címkék: ").append(c.cimkek);
            }
            if (!c.tartalom.isEmpty()) {
                b.append(" | tartalom: ").append(c.tartalom);
            }
            b.append('\n');
        }
        return b.toString();
    }

    /** Mit kapjon meg az AI a cikkről: 0 = csak cím · 1 = + címkék (címke nélküli cikknél a tartalom eleje) · 2 = + címkék és tartalom. */
    static void szukit(Cikk c, int mit) {
        c.cimkek = mit >= 1 ? Tartalom.vag(Tartalom.egysor(c.cimkek), CIMKE_MAX) : "";
        c.tartalom = mit >= 2 || (mit == 1 && c.cimkek.isEmpty()) ? Tartalom.vag(Tartalom.egysor(c.tartalom), TARTALOM_MAX) : "";
    }

    /** A webcím lényege: protokoll, www és a paraméterek nélkül, legfeljebb 110 karakter. */
    static String rovidUrl(String url) {
        String u = (url == null ? "" : url).replaceFirst("(?i)^https?://(www\\.)?", "").replaceFirst("[?#].*$", "");
        return u.startsWith("news.google.") ? "" : Tartalom.vag(u, 110);
    }

    static final Pattern SOR = Pattern.compile("^\\W*(\\d{1,4})\\s*[:.)\\-–]\\s*(.*)$");

    /** Cikkenként: a kategóriák („|A|B|”), "" = az AI szerint egyik sem illik, null = nincs (érvényes) válasz. */
    public static String[] ertelmez(String valasz, int db, List<Kategoria.Kat> katok) {
        String[] ki = new String[db];
        for (String s0 : (valasz == null ? "" : valasz).split("\n")) {
            Matcher m = SOR.matcher(s0.trim());
            if (!m.matches()) {
                continue;
            }
            int n = Integer.parseInt(m.group(1));
            if (n < 1 || n > db || ki[n - 1] != null) {
                continue;
            }
            String v = m.group(2).trim();
            if (v.isEmpty() || v.matches("[-–—]+")) {
                ki[n - 1] = "";
                continue;
            }
            String k = Kategoria.ervenyes(katok, v);
            ki[n - 1] = k.isEmpty() ? null : k;               // csak listán kívüli szót írt: marad, ami volt
        }
        return ki;
    }

    // ── a cikkek kiválasztása ───────────────────────────────────────────────────

    static List<Cikk> olvas(SQLiteDatabase d, String hol, String rend, int limit, int mit) {
        List<Cikk> l = new ArrayList<>();
        try (Cursor c = d.rawQuery("SELECT id, uid, " + Kategoria.CIM + ", COALESCE(url, ''), COALESCE(kat, ''), COALESCE(kat_ki, ''), "
                + (mit >= 1 ? "COALESCE(NULLIF(TRIM(custom_tags), ''), tags, ''), substr(COALESCE(note, ''), 1, 700)" : "'', ''")
                + " FROM bookmarks WHERE " + hol + " ORDER BY " + rend + " LIMIT " + limit, null)) {
            while (c.moveToNext()) {
                Cikk k = new Cikk();
                k.id = c.getLong(0);
                k.uid = c.getString(1);
                k.cim = c.getString(2);
                k.url = c.getString(3);
                k.regi = c.getString(4);
                k.regiKi = c.getString(5);
                k.cimkek = c.getString(6);
                k.tartalom = c.getString(7);
                szukit(k, mit);
                l.add(k);
            }
        }
        return l;
    }

    /** Bizonytalan: a címében egyetlen kulcsszó sincs (csak a rovat / webcím / címke döntött, vagy semmi). */
    static boolean bizonytalan(Kategoria.Motor m, Cikk c) {
        return m.besorol(c.cim, "", "", "").isEmpty();
    }

    // ── 🧪 próba ────────────────────────────────────────────────────────────────

    /** 500 véletlen cikk azonnal, mentés nélkül. Az eredmény (JSON) a fájlba is bekerül. */
    public static String proba(File mappa, String cel, String path, List<Kategoria.Kat> katok, boolean csakBiz, int mit, Tartalom.Beallitas b,
                               Tartalom.Halozat h, double arBe, double arKi, SharedPreferences sp, Figyelo f) throws Exception {
        List<Cikk> l;
        SQLiteDatabase d = TriageSzolgaltatas.nyit(path, false);
        try {
            l = olvas(d, FELT, "RANDOM()", csakBiz ? PROBA_DB * 20 : PROBA_DB, mit);
        } finally {
            d.close();
        }
        if (csakBiz) {
            Kategoria.Motor m = new Kategoria.Motor(katok);
            List<Cikk> o = new ArrayList<>();
            for (Cikk c : l) {
                if (o.size() < PROBA_DB && bizonytalan(m, c)) {
                    o.add(c);
                }
            }
            l = o;
        }
        if (l.isEmpty()) {
            throw new IllegalStateException("Nincs besorolható cikk (mindet te vagy az AI adta már)");
        }
        long be = 0;
        long ki = 0;
        String hiba = "";
        List<Object> sorok = new ArrayList<>();
        for (int i = 0; i < l.size() && !leall; i += EGY_KERES) {
            List<Cikk> r = l.subList(i, Math.min(l.size(), i + EGY_KERES));
            f.jelez("🧪 Próba", i, l.size());
            Tartalom.AiValasz v;
            try {
                v = Tartalom.hivAI(b, h, prompt(katok, r), () -> leall);
            } catch (Tartalom.AIHiba | Tartalom.NincsNet | Tartalom.VeglegesHiba e) {
                hiba = uzenet(e);
                break;
            }
            be += v.be;
            ki += v.ki;
            String[] k = ertelmez(v.szoveg, r.size(), katok);
            for (int j = 0; j < r.size(); j++) {
                Cikk c = r.get(j);
                Map<String, Object> s = new LinkedHashMap<>();
                s.put("uid", c.uid);
                s.put("cim", c.cim);
                s.put("url", c.url);
                s.put("regi", c.regi);
                s.put("cimkek", c.cimkek);
                s.put("tartalom", !c.tartalom.isEmpty());
                s.put("uj", k[j] == null ? "?" : k[j]);
                sorok.add(s);
            }
        }
        long mikro = Tartalom.koltsegMikro(be, ki, arBe, arKi);
        if (be > 0) {
            TartalomSzolgaltatas.Stat.hozzaad(0, 0, be, ki, mikro);
            TartalomSzolgaltatas.Stat.ment(sp);
            atlagMent(sp, cel, mit, be, ki, sorok.size());
        }
        if (sorok.isEmpty()) {
            throw new IllegalStateException(hiba.isEmpty() ? "Megállítva" : hiba);
        }
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("db", cel);
        o.put("modell", b.modell);
        o.put("mit", (long) mit);
        o.put("ido", System.currentTimeMillis());
        o.put("mikro", mikro);
        o.put("be", be);
        o.put("ki", ki);
        o.put("hiba", hiba);
        o.put("beirva", false);
        o.put("sorok", sorok);
        String js = Tartalom.Json.ir(o);
        ir(new File(mappa, PROBA_FAJL), js);
        return js;
    }

    /** A legutóbbi próba beírása az adatbázisba (amit közben te adtál meg, az marad). */
    static long probaBeir(File mappa, String path) throws Exception {
        File pf = new File(mappa, PROBA_FAJL);
        Object o = Tartalom.Json.olvas(TriageSzolgaltatas.olvas(pf));
        Map<String, String> m = new LinkedHashMap<>();
        Object sorok = Tartalom.Json.ut(o, "sorok");
        if (sorok instanceof List) {
            for (Object s : (List<?>) sorok) {
                String uj = KotegWorker.s(Tartalom.Json.ut(s, "uj"));
                if (!"?".equals(uj)) {
                    m.put(KotegWorker.s(Tartalom.Json.ut(s, "uid")), uj);
                }
            }
        }
        long n;
        SQLiteDatabase d = TriageSzolgaltatas.nyit(path, true);
        try {
            n = beirDb(d, m);
        } finally {
            d.close();
        }
        if (o instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> mo = (Map<String, Object>) o;
            mo.put("beirva", true);
            ir(pf, Tartalom.Json.ir(mo));
        }
        return n;
    }

    static void ir(File f, String s) throws IOException {
        File p = f.getParentFile();
        if (p != null && !p.isDirectory() && !p.mkdirs()) {
            throw new IOException("Nem hozható létre: " + p);
        }
        try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
            w.write(s);
        }
    }

    /** A mért fogyasztás cikkenként (token), adatbázisonként és fokozatonként – a költségbecsléshez. */
    static void atlagMent(SharedPreferences sp, String cel, int mit, long be, long ki, long cikk) {
        if (cikk >= 50 && be > 0) {
            sp.edit().putString("katAi_" + cel + mit, (be * 10 / cikk) / 10.0 + "|" + (ki * 10 / cikk) / 10.0).apply();
        }
    }

    // ── ▶ éles futás: kötegek küldése ───────────────────────────────────────────

    /** Van-e ennek az adatbázisnak folyamatban lévő kategória-kötege (amíg van, új nem indul: ugyanazok a cikkek mennének ki). */
    static boolean varKoteg(SharedPreferences sp, String cel) {
        for (Map<String, Object> k : KotegWorker.lista(sp)) {
            if (KotegWorker.kat(k) && KotegWorker.fut(k) && (cel == null || cel.equals(KotegWorker.s(k.get("cel"))))) {
                return true;
            }
        }
        return false;
    }

    /** Legfeljebb „darab” cikk elküldése kötegekben. Visszaadja: {elküldött cikk, köteg}. */
    public static long[] kuld(Context ctx, String cel, String path, List<Kategoria.Kat> katok, long darab, boolean csakBiz, int mit,
                              Tartalom.Beallitas b, Tartalom.Halozat h, double arBe, double arKi, SharedPreferences sp, Figyelo f) throws Exception {
        if (varKoteg(sp, cel)) {
            throw new IllegalStateException("Ennek az adatbázisnak már van feldolgozás alatt lévő kötege – várd meg, amíg elkészül");
        }
        File mappa = KotegWorker.mappa(ctx);
        if (!mappa.isDirectory() && !mappa.mkdirs()) {
            throw new IOException("Nem hozható létre: " + mappa);
        }
        File torzs = new File(mappa, "kat.body.json");
        File idk = new File(mappa, "kat.ids.jsonl");
        Kategoria.Motor m = csakBiz ? new Kategoria.Motor(katok) : null;
        boolean extra = !KotegWorker.extraNelkul(sp, b.modell);
        long kuldve = 0;
        int koteg = 0;
        long utolso = Long.MAX_VALUE;
        List<Cikk> puffer = new ArrayList<>();
        boolean vege = false;
        SQLiteDatabase d = TriageSzolgaltatas.nyit(path, false);
        try {
            while (!vege && kuldve < darab && !leall) {
                int cikk = 0;
                int keres = 0;
                try (Writer w = iro(torzs); Writer wi = iro(idk)) {
                    w.write("{\"requests\":[");
                    while (keres < KOTEG_KERES && kuldve + cikk < darab && !leall) {
                        int kell = (int) Math.min(EGY_KERES, darab - kuldve - cikk);
                        while (puffer.size() < kell && !vege) {
                            List<Cikk> l = olvas(d, "id < " + utolso + " AND " + FELT, SORREND_UJ, 2000, mit);
                            vege = l.isEmpty();
                            for (Cikk c : l) {
                                utolso = c.id;
                                if (m == null || bizonytalan(m, c)) {
                                    puffer.add(c);
                                }
                            }
                        }
                        if (puffer.isEmpty()) {
                            break;
                        }
                        List<Cikk> r = new ArrayList<>(puffer.subList(0, Math.min(kell, puffer.size())));
                        puffer.subList(0, r.size()).clear();
                        keres++;
                        w.write((keres > 1 ? "," : "") + Koteg.keres(Koteg.customId("kat", keres), b, prompt(katok, r), extra));
                        List<Object> u = new ArrayList<>();
                        for (Cikk c : r) {
                            u.add(c.uid);
                        }
                        Map<String, Object> s = new LinkedHashMap<>();
                        s.put("k", (long) keres);
                        s.put("u", u);
                        wi.write(Tartalom.Json.ir(s) + "\n");
                        cikk += r.size();
                        if (keres % 20 == 0) {
                            f.jelez("📦 Összeállítás", kuldve + cikk, darab);
                        }
                    }
                    w.write("]}");
                }
                if (leall || cikk == 0) {
                    break;
                }
                f.jelez("📤 Köteg küldése", kuldve, darab);
                Koteg.Info info = kuldProbal(h, b.kulcs, torzs);
                File cf = Koteg.ctxFajlja(mappa, info.id);
                Koteg.torol(cf);
                boolean atnevezve = idk.renameTo(cf);
                KotegWorker.ujKoteg(ctx, info, cel, path, b.modell, arBe, arKi, cikk, "kat" + mit);
                kuldve += cikk;
                koteg++;
                NaploFajl.ir(NaploFajl.mappa(path), "tartalom", System.currentTimeMillis(), TartalomSzolgaltatas.TARTALOM_FEJLEC,
                        NaploFajl.ido(System.currentTimeMillis(), "yyyy-MM-dd HH:mm:ss") + " | 🗂 KATEGÓRIA-KÖTEG ELKÜLDVE | " + info.id + " | "
                                + NaploFajl.db(cikk) + " cikk | " + TartalomSzolgaltatas.celFajlNev(cel));
                if (!atnevezve) {
                    throw new IOException("Nem nevezhető át: " + idk);
                }
            }
        } catch (Exception e) {
            if (kuldve > 0) {
                throw new IllegalStateException(uzenet(e) + " (előtte " + NaploFajl.db(kuldve) + " cikk rendben elment)");
            }
            throw e;
        } finally {
            d.close();
            Koteg.torol(torzs);
            Koteg.torol(idk);
        }
        return new long[] {kuldve, koteg};
    }

    static Writer iro(File f) throws IOException {
        return new BufferedWriter(new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8));
    }

    /**
     * Csak akkor próbálja újra, ha biztosan nem jött létre a köteg (a szolgáltató hibával válaszolt). Időtúllépésnél /
     * megszakadt kapcsolatnál nem: lehet, hogy átment, és kétszer kellene kifizetni.
     */
    static Koteg.Info kuldProbal(Tartalom.Halozat h, String kulcs, File torzs) throws Exception {
        for (int p = 0; ; p++) {
            try {
                return Koteg.letrehoz(h, kulcs, torzs);
            } catch (Tartalom.LealloHiba e) {
                throw e;
            } catch (Tartalom.AIHiba e) {
                if (p >= 2 || e.getMessage() == null || !e.getMessage().startsWith("HTTP ")) {
                    throw e;
                }
                Tartalom.alszik(20000L * (p + 1), () -> leall);
            }
        }
    }

    // ── az eredmény beírása (a KotegWorker hívja) ───────────────────────────────

    static void beir(Context ctx, SharedPreferences sp, Tartalom.Halozat h, String kulcs, Map<String, Object> k, Koteg.Info info) throws Exception {
        String id = KotegWorker.s(k.get("id"));
        String cel = KotegWorker.s(k.get("cel"));
        String path = KotegWorker.s(k.get("path"));
        String modell = KotegWorker.s(k.get("modell"));
        if (path.isEmpty() || !new File(path).isFile()) {
            throw new IllegalStateException("Nincs meg az adatbázis: " + path);
        }
        List<Kategoria.Kat> katok = Kategoria.beolvas(TriageSzolgaltatas.olvas(new File(new File(path).getParentFile(), Kategoria.FAJL)));
        if (katok.isEmpty()) {
            throw new IllegalStateException("A kategória-lista (" + Kategoria.FAJL + ") nem olvasható");
        }
        File cf = Koteg.ctxFajlja(KotegWorker.mappa(ctx), id);
        Map<Long, List<String>> idk = azonositok(cf);
        if (idk.isEmpty()) {
            throw new IllegalStateException("Hiányzik a köteg cikk-listája");
        }
        long be = 0;
        long ki = 0;
        long kesz = 0;
        long ossz = 0;
        long valaszolt = 0;
        for (List<String> u : idk.values()) {
            ossz += u.size();
        }
        List<Koteg.Talalat> ts = Koteg.eredmenyek(h, kulcs, info);
        SQLiteDatabase d = TriageSzolgaltatas.nyit(path, true);
        try {
            Map<String, String> m = new LinkedHashMap<>();
            for (Koteg.Talalat t : ts) {
                List<String> u = idk.get(Koteg.idBol(t.customId));
                if (u == null) {
                    continue;
                }
                if (!"succeeded".equals(t.tipus)) {
                    if ("invalid_request_error".equals(t.hibaTipus) && Tartalom.claudeParamHiba(t.hibaUzenet)) {
                        KotegWorker.extraNelkulJelol(sp, modell);
                    }
                    continue;
                }
                be += t.be;
                ki += t.ki;
                valaszolt += u.size();
                String[] e = ertelmez(t.szoveg, u.size(), katok);
                for (int i = 0; i < e.length; i++) {
                    if (e[i] != null) {
                        m.put(u.get(i), e[i]);
                        kesz++;
                    }
                }
                if (m.size() >= 2000) {
                    beirDb(d, m);
                    m.clear();
                }
            }
            beirDb(d, m);
        } finally {
            d.close();
        }
        long mikro = Tartalom.koltsegMikro(be, ki, KotegWorker.d(k.get("arBe")), KotegWorker.d(k.get("arKi"))) / 2;       // fél ár
        TartalomSzolgaltatas.Stat.hozzaad(0, 0, be, ki, mikro);
        TartalomSzolgaltatas.Stat.ment(sp);
        String fj = KotegWorker.s(k.get("fajta"));
        atlagMent(sp, cel, fj.length() > 3 ? fj.charAt(3) - '0' : 0, be, ki, valaszolt);
        k.put("statusz", "feldolgozva");
        k.put("kesz", kesz);
        k.put("hibas", 0L);
        k.put("vissza", Math.max(0, ossz - kesz));
        k.put("be", be);
        k.put("ki", ki);
        k.put("mikro", mikro);
        k.put("lezarva", System.currentTimeMillis());
        Koteg.torol(cf);
        String uz = NaploFajl.db(kesz) + " besorolva · " + NaploFajl.db(Math.max(0, ossz - kesz)) + " kimaradt · " + TartalomSzolgaltatas.dollar(mikro);
        NaploFajl.ir(NaploFajl.mappa(path), "tartalom", System.currentTimeMillis(), TartalomSzolgaltatas.TARTALOM_FEJLEC,
                NaploFajl.ido(System.currentTimeMillis(), "yyyy-MM-dd HH:mm:ss") + " | 🗂 KATEGÓRIA-KÖTEG KÉSZ | " + id + " | "
                        + TartalomSzolgaltatas.celFajlNev(cel) + " | " + uz + " (fél ár) · " + NaploFajl.db(be) + " / " + NaploFajl.db(ki) + " token");
        TartalomSzolgaltatas.vegeErtesites(ctx, "🗂 AI-kategóriák · " + TartalomSzolgaltatas.celFajlNev(cel), uz, KotegWorker.ERT_KOTEG + 1);
    }

    static Map<Long, List<String>> azonositok(File f) throws IOException {
        Map<Long, List<String>> m = new HashMap<>();
        if (!f.isFile()) {
            return m;
        }
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String sor;
            while ((sor = r.readLine()) != null) {
                if (sor.trim().isEmpty()) {
                    continue;
                }
                Object o = Tartalom.Json.olvas(sor);
                List<String> u = new ArrayList<>();
                Object l = Tartalom.Json.ut(o, "u");
                if (l instanceof List) {
                    for (Object x : (List<?>) l) {
                        u.add(String.valueOf(x));
                    }
                }
                m.put(Tartalom.Json.szam(Tartalom.Json.ut(o, "k")), u);
            }
        }
        return m;
    }

    /** uid → kategóriák; amit te adtál (en), azt nem írja felül. Visszaadja a módosított sorok számát. */
    static long beirDb(SQLiteDatabase d, Map<String, String> m) throws Exception {
        if (m.isEmpty()) {
            return 0;
        }
        for (int prob = 0; ; prob++) {
            try {
                long n = 0;
                d.beginTransaction();
                try {
                    SQLiteStatement st = d.compileStatement("UPDATE bookmarks SET kat = ?, kat_ki = 'ai' WHERE uid = ? AND COALESCE(kat_ki, '') <> 'en'");
                    for (Map.Entry<String, String> x : m.entrySet()) {
                        st.bindString(1, x.getValue());
                        st.bindString(2, x.getKey());
                        n += st.executeUpdateDelete();
                    }
                    st.close();
                    d.setTransactionSuccessful();
                } finally {
                    d.endTransaction();
                }
                return n;
            } catch (SQLiteDatabaseLockedException e) {
                if (prob >= 10) {
                    throw e;
                }
                Thread.sleep(1500);
            }
        }
    }

    /** Olvasható hibaüzenet (a saját kivételeknél az osztálynév nélkül). */
    static String uzenet(Throwable e) {
        return e instanceof Tartalom.AIHiba || e instanceof Tartalom.NincsNet || e instanceof Tartalom.VeglegesHiba || e instanceof IllegalStateException
                ? (e instanceof Tartalom.NincsNet ? "Nincs internet: " : "") + e.getMessage() : TartalomSzolgaltatas.hibaSzoveg(e);
    }

    static void most(String s) {
        most = s;
    }

    static String most() {
        return most;
    }

    static void vege() {
        fut = false;
        most = "";
    }
}
