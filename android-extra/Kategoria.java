package __PACKAGE__;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDatabaseLockedException;
import android.database.sqlite.SQLiteStatement;

import java.io.File;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cikkek – 🗂 kategóriák (v1.21). Zárt szólista: Cikkek/kategoriak.txt; egy cikk legfeljebb 3 kategóriát kap.
 *
 *  • bookmarks.kat    – a cikk kategóriái: „|Történelem|Régészet|” (a fontosabb elöl), üres = nincs
 *  • bookmarks.kat_ki – ki adta: 'en' = te (semmi nem írja felül) · 'ai' = az AI · 'szo' = kulcsszavak ·
 *                       '-' = a kulcsszavak nem találtak semmit · '' = még nem volt besorolva
 *
 * A kulcsszavas besorolás AI nélkül megy: a cím, a címkék, a régi kategória és a webcím alapján pontoz.
 * Kulcsszó-formák: szó (a szó eleje) · =szó (csak a teljes szó) · *szó (a szó belsejében is) · /rész, valami.hu (a webcímben) ·
 * ?szó (gyenge: csak akkor számít, ha más kategória nem illik rá).
 * Az ékezet számít (őr ≠ or, kór ≠ kor), a kis- és nagybetű nem.
 */
public final class Kategoria {

    private Kategoria() {
    }

    public static final int MAX = 3;
    static final int ELEJE = 0;
    static final int TELJES = 1;
    static final int BARHOL = 2;
    static final int GYENGE = 3;

    public static final class Kat {
        public String nev = "";
        public String csoport = "";
        public String leiras = "";
        public boolean tartalek;
        public List<String> kulcsszavak = new ArrayList<>();
        // v1.23: a felhasználó döntése az egész kategóriáról – "" (nincs) | kell | nem | vegyes
        public String dontes = "";
        public List<String> kivetelek = new ArrayList<>();   // összehajtva; ilyen szóval a „nem kell” cikk az AI-hoz megy
        public String kivNyers = "";
        public String indok = "";
    }

    static final Pattern FEJ = Pattern.compile("^\\s*\\[(.+)]\\s*$");
    static final Pattern MEZO = Pattern.compile("^\\s*([^:#]{2,20}):\\s*(.*)$");
    static final Pattern WEBCIM = Pattern.compile("^(/\\S+|[a-z0-9-]+(\\.[a-z0-9-]+)*\\.[a-z]{2,6}(/\\S*)?)$");

    /** A lista beolvasása (az ismeretlen sorokat és a megjegyzéseket kihagyja). */
    public static List<Kat> beolvas(String szoveg) {
        Map<String, Kat> l = new LinkedHashMap<>();
        Kat akt = null;
        for (String sor0 : (szoveg == null ? "" : szoveg).split("\n")) {
            String sor = sor0.replace("\r", "");
            if (sor.trim().isEmpty() || sor.trim().startsWith("#")) {
                continue;
            }
            Matcher f = FEJ.matcher(sor);
            if (f.matches()) {
                String nev = tisztaNev(f.group(1));
                akt = new Kat();
                akt.nev = nev;
                if (!nev.isEmpty() && !l.containsKey(nev)) {
                    l.put(nev, akt);
                }
                continue;
            }
            Matcher m = MEZO.matcher(sor);
            if (akt == null || !m.matches()) {
                continue;
            }
            String k = Tartalom.fold(m.group(1)).trim();
            String v = m.group(2).trim();
            if (k.equals("csoport")) {
                akt.csoport = v;
            } else if (k.equals("leiras")) {
                akt.leiras = v;
            } else if (k.equals("tartalek")) {
                akt.tartalek = Tartalom.fold(v).startsWith("i");
            } else if (k.equals("kulcsszavak")) {
                for (String w : v.split(",")) {
                    if (!w.trim().isEmpty()) {
                        akt.kulcsszavak.add(w.trim());
                    }
                }
            } else if (k.equals("dontes")) {
                String d = Tartalom.fold(v).trim();
                akt.dontes = d.startsWith("nem") ? "nem" : d.startsWith("kell") ? "kell" : d.startsWith("vegyes") ? "vegyes" : "";
            } else if (k.equals("kivetelek")) {
                akt.kivNyers = v;
                for (String w : v.split(",")) {
                    String x = Tartalom.fold(w).trim();
                    if (!x.isEmpty()) {
                        akt.kivetelek.add(x);
                    }
                }
            } else if (k.equals("indok")) {
                akt.indok = v;
            }
        }
        return new ArrayList<>(l.values());
    }

    /** A névben nem lehet | , [ ] (ezek választják el a neveket). */
    static String tisztaNev(String s) {
        return (s == null ? "" : s).replaceAll("[|,\\[\\]\\n\\r]", " ").replaceAll("\\s+", " ").trim();
    }

    /** Kisbetűs, csak betű és szám; minden más egy szóköz. Az ékezet marad. */
    static String norm(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        String t = s;
        if (!Normalizer.isNormalized(t, Normalizer.Form.NFC)) {
            t = Normalizer.normalize(t, Normalizer.Form.NFC);
        }
        t = t.toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder(t.length() + 1);
        boolean koz = true;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                b.append(c);
                koz = false;
            } else if (!koz) {
                b.append(' ');
                koz = true;
            }
        }
        int n = b.length();
        if (n > 0 && b.charAt(n - 1) == ' ') {
            b.setLength(n - 1);
        }
        return b.toString();
    }

    /** „|A|B|” → [A, B] */
    public static List<String> szet(String kat) {
        List<String> l = new ArrayList<>();
        for (String x : (kat == null ? "" : kat).split("\\|")) {
            if (!x.trim().isEmpty()) {
                l.add(x.trim());
            }
        }
        return l;
    }

    public static String ossze(Iterable<String> nevek) {
        StringBuilder b = new StringBuilder();
        for (String n : nevek) {
            b.append(b.length() == 0 ? "|" : "").append(n).append('|');
        }
        return b.toString();
    }

    // ── v1.23: a felhasználó döntése kategóriánként ─────────────────────────────

    /** Nincs róla döntés · AI dönt cikkenként · ingyen törlésre javasolható · kell (se AI, se törlés). */
    static final int S_NINCS = 0;
    static final int S_AI = 1;
    static final int S_NEM = 2;
    static final int S_KELL = 3;

    /** A kategóriákról hozott döntések. */
    static final class Dontesek {
        final Map<String, Kat> m = new HashMap<>();

        Dontesek(List<Kat> l) {
            for (Kat k : l) {
                if (!k.dontes.isEmpty()) {
                    m.put(k.nev, k);
                }
            }
        }

        boolean van() {
            return !m.isEmpty();
        }

        /**
         * Egy cikk sorsa a (✋ / 🤖) kategóriái szerint. nevek: „Sport, Baleset”; holKiv: Triage.holKivetel(…).
         * Ha bármelyik ✅ kell → kell. Ha mind 🗑 nem kell → törlésre javasolható, kivétel-szóval az AI-hoz megy.
         * Különben ha van köztük ⚖️ vegyes → AI. Különben nincs döntés (pl. „Sport, Zene”, ha a Zenéről nem döntöttél).
         */
        int sors(String nevek, String holKiv) {
            int nem = 0;
            int db = 0;
            boolean vegyes = false;
            boolean kivetel = false;
            for (String n : (nevek == null ? "" : nevek).split(",")) {
                if (n.trim().isEmpty()) {
                    continue;
                }
                db++;
                Kat k = m.get(n.trim());
                if (k == null) {
                    continue;
                }
                if (k.dontes.equals("kell")) {
                    return S_KELL;
                }
                if (k.dontes.equals("vegyes")) {
                    vegyes = true;
                } else {
                    nem++;
                    kivetel |= Triage.illikBarmelyik(holKiv, k.kivetelek);
                }
            }
            if (db > 0 && nem == db) {
                return kivetel ? S_AI : S_NEM;
            }
            return vegyes ? S_AI : S_NINCS;
        }

        /** Az illő kategóriák az AI-nak, a szabályokkal azonos alakban. */
        List<Triage.Szabaly> illo(String nevek) {
            List<Triage.Szabaly> l = new ArrayList<>();
            for (String n : (nevek == null ? "" : nevek).split(",")) {
                Kat k = m.get(n.trim());
                if (k != null) {
                    Triage.Szabaly s = new Triage.Szabaly();
                    s.nev = k.nev + " kategória";
                    s.csoport = k.dontes.equals("vegyes") ? "fugg" : k.dontes;
                    l.add(s);
                }
            }
            return l;
        }
    }

    /** A kategóriákról hozott döntések az AI-nak (a saját szabályok mellé); üres, ha nincs. */
    static String dontesSzoveg(List<Kat> l) {
        StringBuilder b = new StringBuilder();
        String[][] cs = {{"kell", "KELL"}, {"nem", "NEM KELL"}, {"vegyes", "ATTÓL FÜGG"}};
        for (String[] c : cs) {
            List<String> rovid = new ArrayList<>();
            StringBuilder hosszu = new StringBuilder();
            for (Kat k : l) {
                if (!k.dontes.equals(c[0])) {
                    continue;
                }
                if (k.indok.isEmpty() && k.kivetelek.isEmpty()) {
                    rovid.add(k.nev);
                    continue;
                }
                hosszu.append("- ").append(c[1]).append(" – ").append(k.nev).append(" téma");
                if (!k.indok.isEmpty()) {
                    hosszu.append(": ").append(k.indok);
                }
                if (!k.kivetelek.isEmpty()) {
                    hosszu.append("\n    Kivétel-szavak (ha ilyen van a címben, érdemes alaposan megnézni): ").append(k.kivNyers);
                }
                hosszu.append('\n');
            }
            if (!rovid.isEmpty()) {
                b.append("- ").append(c[1]).append(" – ezek a témák: ").append(String.join(", ", rovid)).append('\n');
            }
            b.append(hosszu);
        }
        return b.toString().trim();
    }

    /** SQL-feltétel: a cikk kategóriáját te vagy az AI adta (a 🔎 kulcsszavas nem számít). */
    static String aiKatSql(SQLiteDatabase d) {
        return vanOszlop(d) ? "(COALESCE(kat_ki, '') IN ('en', 'ai') AND COALESCE(kat, '') <> '')" : "0";
    }

    // ── v1.22: az AI válaszának ellenőrzése – csak a listán lévő szó marad ──────

    /** „régészet; Történelem, Kitalált” → „|Régészet|Történelem|” (legfeljebb 3, a listán szereplő írásmóddal). */
    public static String ervenyes(List<Kat> katok, String nyers) {
        Set<String> ki = new LinkedHashSet<>();
        for (String x : (nyers == null ? "" : nyers).split("[,;|/\\n]")) {
            String n = norm(Tartalom.fold(x));
            if (n.isEmpty()) {
                continue;
            }
            for (Kat k : katok) {
                if (norm(Tartalom.fold(k.nev)).equals(n)) {
                    if (ki.size() < MAX) {
                        ki.add(k.nev);
                    }
                    break;
                }
            }
        }
        return ossze(ki);
    }

    private static File aktFajl;
    private static long aktMod = -1;
    private static List<Kat> akt = new ArrayList<>();

    /** Melyik listát használja a tartalomkészítés (a hr.db mappájában lévő kategoriak.txt). */
    static synchronized void listaFajl(File f) {
        if (f == null || !f.equals(aktFajl)) {
            aktFajl = f;
            aktMod = -1;
            akt = new ArrayList<>();
        }
    }

    /** A mostani lista; ha a fájl közben változott (bővítetted), újraolvassa. Üres, ha nincs lista. */
    static synchronized List<Kat> aktualis() {
        if (aktFajl == null || !aktFajl.isFile()) {
            return new ArrayList<>();
        }
        long m = aktFajl.lastModified() * 31 + aktFajl.length();
        if (m != aktMod) {
            try {
                akt = beolvas(TriageSzolgaltatas.olvas(aktFajl));
                aktMod = m;
            } catch (Exception e) {
                return new ArrayList<>();
            }
        }
        return akt;
    }

    /** Az AI tartalomkészítéskor adott kategóriái a cikkre (csak a listáról; a te kategóriádat nem írja felül). */
    static void aiBeir(SQLiteDatabase d, long id, String nyers) {
        String k = ervenyes(aktualis(), nyers);
        if (k.isEmpty() || !vanOszlop(d)) {
            return;
        }
        SQLiteStatement st = d.compileStatement("UPDATE bookmarks SET kat = ?, kat_ki = 'ai' WHERE id = ? AND COALESCE(kat_ki, '') <> 'en'");
        try {
            st.bindString(1, k);
            st.bindLong(2, id);
            st.executeUpdateDelete();
        } finally {
            st.close();
        }
    }

    /**
     * A Triage által látott kategória (SQL): a te / az AI kategóriája, ha van, különben a régi. A kulcsszavas besorolás nem
     * számít bele, mert téves is lehet, és a 🗑 szabályok is erre a mezőre illeszkednek.
     */
    static String triageSql(SQLiteDatabase d) {
        return vanOszlop(d) ? "CASE WHEN COALESCE(kat_ki, '') IN ('en', 'ai') AND COALESCE(kat, '') <> '' THEN REPLACE(TRIM(kat, '|'), '|', ', ')"
                + " ELSE COALESCE(category, '') END" : "COALESCE(category, '')";
    }

    /** 🧹 A régi („Fő - Al”) kategóriák törlése egy fájlból, részletekben. Visszaadja a módosított cikkek számát. */
    public static long regiTorol(String path) throws Exception {
        SQLiteDatabase d = TriageSzolgaltatas.nyit(path, true);
        try {
            long max = szam(d, "SELECT COALESCE(MAX(id), 0) FROM bookmarks");
            long n = 0;
            for (long a = 0; a <= max; a += 20000) {
                for (int prob = 0; ; prob++) {
                    try {
                        SQLiteStatement st = d.compileStatement("UPDATE bookmarks SET category = '' WHERE id > ? AND id <= ? AND COALESCE(category, '') <> ''");
                        st.bindLong(1, a);
                        st.bindLong(2, a + 20000);
                        n += st.executeUpdateDelete();
                        st.close();
                        break;
                    } catch (SQLiteDatabaseLockedException e) {
                        if (prob >= 10) {
                            throw e;
                        }
                        Thread.sleep(1500);
                    }
                }
            }
            return n;
        } finally {
            d.close();
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    // A besoroló: az összes kulcsszó egyetlen betűfában (gyors: egy cím ~ pár száz lépés)
    // ══════════════════════════════════════════════════════════════════════════
    /** Betűfa: az összes kulcsszó egyetlen menetben keresve. */
    private static final class Fa {
        private final Map<Character, Integer> betuk = new HashMap<>();
        private final int betuDb;
        private int[] fa;                                      // [csomópont * betűszám + betű] → következő csomópont
        private final List<int[]> talalat = new ArrayList<>(); // csomópontonként: {kategória, mód, …} vagy null

        Fa(List<Object[]> szavak) {
            for (Object[] s : szavak) {
                for (char c : ((String) s[0]).toCharArray()) {
                    if (!betuk.containsKey(c)) {
                        betuk.put(c, betuk.size());
                    }
                }
            }
            betuDb = Math.max(1, betuk.size());
            fa = new int[betuDb * 1024];
            talalat.add(null);
            for (Object[] s : szavak) {
                int cs = 0;
                for (char c : ((String) s[0]).toCharArray()) {
                    int i = cs * betuDb + betuk.get(c);
                    if (fa[i] == 0) {
                        talalat.add(null);
                        int uj = talalat.size() - 1;
                        if ((uj + 1) * betuDb > fa.length) {
                            fa = Arrays.copyOf(fa, fa.length * 2);
                        }
                        fa[i] = uj;
                    }
                    cs = fa[i];
                }
                int[] r = talalat.get(cs);
                int[] u = r == null ? new int[2] : Arrays.copyOf(r, r.length + 2);
                u[u.length - 2] = (Integer) s[1];
                u[u.length - 1] = (Integer) s[2];
                talalat.set(cs, u);
            }
        }
    }

    public static final class Motor {
        final List<Kat> katok;
        private final Fa szoFa;
        private final Fa cimFa;                                // ékezet nélkül, a webcímhez
        private final List<Object[]> web = new ArrayList<>();  // {szöveg, kategória, gyenge}
        private final int[] tovabbi;
        private final int[] pont;
        private final int[] hol;
        private final int[] elso;

        public Motor(List<Kat> katok) {
            this.katok = katok;
            List<Object[]> szavak = new ArrayList<>();
            List<Object[]> nyers = new ArrayList<>();
            for (int k = 0; k < katok.size(); k++) {
                Set<String> volt = new LinkedHashSet<>();
                for (String w0 : katok.get(k).kulcsszavak) {
                    String w = w0.toLowerCase(Locale.ROOT).trim();
                    if (!volt.add(w)) {
                        continue;
                    }
                    boolean gyenge = w.startsWith("?");
                    if (WEBCIM.matcher(gyenge ? w.substring(1) : w).matches()) {
                        web.add(new Object[] {gyenge ? w.substring(1) : w, k, gyenge});
                        continue;
                    }
                    int mod = gyenge ? GYENGE : w.startsWith("=") ? TELJES : w.startsWith("*") ? BARHOL : ELEJE;
                    String n = norm(w);
                    if (n.length() < 2) {
                        continue;
                    }
                    szavak.add(new Object[] {n, k, mod});
                    String e = norm(Tartalom.fold(n));
                    if (e.length() >= 5 && mod != GYENGE) {
                        nyers.add(new Object[] {e, k, mod == BARHOL ? ELEJE : mod});
                    }
                }
            }
            szoFa = new Fa(szavak);
            cimFa = new Fa(nyers);
            tovabbi = new int[katok.size()];
            pont = new int[katok.size()];
            hol = new int[katok.size()];
            elso = new int[katok.size()];
        }

        /** Egy szöveg végigjárása: kategóriánként az első találat „suly” pontot ér, a további szavak 1-et (legfeljebb 2-t). */
        private void pontoz(Fa f, String szoveg, int suly, boolean cim) {
            String t = norm(szoveg);
            if (t.isEmpty()) {
                return;
            }
            Arrays.fill(hol, 0);
            Arrays.fill(tovabbi, 0);
            int n = t.length();
            for (int i = 0; i < n; i++) {
                if (t.charAt(i) == ' ') {
                    continue;
                }
                boolean szoEleje = i == 0 || t.charAt(i - 1) == ' ';
                int cs = 0;
                for (int j = i; j < n; j++) {
                    Integer b = f.betuk.get(t.charAt(j));
                    if (b == null) {
                        break;
                    }
                    cs = f.fa[cs * f.betuDb + b];
                    if (cs == 0) {
                        break;
                    }
                    int[] r = f.talalat.get(cs);
                    if (r == null) {
                        continue;
                    }
                    boolean szoVege = j + 1 == n || t.charAt(j + 1) == ' ';
                    for (int q = 0; q < r.length; q += 2) {
                        int k = r[q];
                        int mod = r[q + 1];
                        if (mod == GYENGE) {
                            if (szoEleje && pont[k] == 0) {
                                pont[k] = 1;                   // csak akkor marad, ha más nem illik rá
                            }
                        } else if (mod == BARHOL || (szoEleje && (mod == ELEJE || szoVege))) {
                            if (hol[k] == 0) {
                                pont[k] += suly;
                                hol[k] = i + 1;
                                if (cim) {
                                    elso[k] = i;
                                }
                            } else if (i + 1 > hol[k] + 2 && tovabbi[k] < 2) {
                                pont[k]++;                     // (ugyanazon a helyen több kulcsszó csak egyszer számít)
                                tovabbi[k]++;
                                hol[k] = i + 1;
                            }
                        }
                    }
                }
            }
        }

        private int legjobb(boolean tartalekIs) {
            int l = 0;
            for (int k = 0; k < pont.length; k++) {
                if (tartalekIs || !katok.get(k).tartalek) {
                    l = Math.max(l, pont[k]);
                }
            }
            return l;
        }

        /** A cikk kategóriái: „|A|B|”, vagy üres, ha egyik sem illik rá. */
        public synchronized String besorol(String cim, String cimkek, String regiKat, String url) {
            int db = katok.size();
            Arrays.fill(pont, 0);
            Arrays.fill(elso, 9999);
            pontoz(szoFa, cim, 4, true);
            pontoz(szoFa, cimkek, 2, false);
            pontoz(szoFa, regiKat, 3, false);
            String u = (url == null ? "" : url).toLowerCase(Locale.ROOT).replace("%2f", "/");
            if (!u.isEmpty()) {
                Arrays.fill(hol, 0);
                for (Object[] w : web) {
                    int k = (Integer) w[1];
                    if (hol[k] == 0 && u.contains((String) w[0])) {
                        boolean gyenge = (Boolean) w[2];
                        pont[k] = gyenge ? Math.max(pont[k], 1) : pont[k] + 3;
                        hol[k] = gyenge ? 0 : 1;
                    }
                }
                if (legjobb(false) <= 1) {                     // a címből nem derült ki: a webcím szavai
                    pontoz(cimFa, u.replaceFirst("^https?://[^/]*", ""), 3, false);
                }
            }
            int legj = legjobb(false);
            boolean tartalek = legj == 0;
            if (tartalek) {
                legj = legjobb(true);
            }
            if (legj == 0) {
                return "";
            }
            List<String> ki = new ArrayList<>();
            boolean[] kesz = new boolean[db];
            while (ki.size() < MAX) {
                int j = -1;
                for (int k = 0; k < db; k++) {
                    if (kesz[k] || pont[k] == 0 || pont[k] * 2 < legj || (!tartalek && katok.get(k).tartalek)) {
                        continue;
                    }
                    if (j < 0 || pont[k] > pont[j] || (pont[k] == pont[j] && elso[k] < elso[j])) {
                        j = k;
                    }
                }
                if (j < 0) {
                    break;
                }
                kesz[j] = true;
                ki.add(katok.get(j).nev);
            }
            return ossze(ki);
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    // Az adatbázis: besorolás, darabszámok, átnevezés / összevonás / törlés
    // ══════════════════════════════════════════════════════════════════════════

    public static final String FAJL = "kategoriak.txt";
    private static final int ADAG = 3000;
    static final String CIM = "COALESCE(NULLIF(orig_title, ''), title, '')";
    /** A kulcsszavas besorolás csak ezekhez nyúlhat: ✋ te és 🤖 AI által adott kategóriát soha nem ír felül. */
    static final String SZABAD = "COALESCE(kat_ki, '') NOT IN ('en', 'ai')";

    /** Egy (most gyűjtött / megosztott) cikk besorolása: {kat, kat_ki}. */
    public static String[] egy(Motor m, String cim, String cimkek, String kat, String url) {
        String k = m.besorol(cim, cimkek, kat, url);
        return new String[] {k, k.isEmpty() ? "-" : "szo"};
    }

    /** A lista motorja egy mappából; null, ha nincs lista (vagy üres). */
    static Motor motor(File lista) {
        try {
            if (lista == null || !lista.isFile()) {
                return null;
            }
            List<Kat> l = beolvas(TriageSzolgaltatas.olvas(lista));
            return l.isEmpty() ? null : new Motor(l);
        } catch (Exception e) {
            return null;
        }
    }

    static boolean vanOszlop(SQLiteDatabase d) {
        int n = 0;
        try (Cursor c = d.rawQuery("PRAGMA table_info(bookmarks)", null)) {
            while (c.moveToNext()) {
                String o = c.getString(1);
                if ("kat".equals(o) || "kat_ki".equals(o)) {
                    n++;
                }
            }
        } catch (Exception e) {
            return false;
        }
        return n == 2;
    }

    private static volatile boolean fut;
    private static volatile boolean leall;

    public static boolean fut() {
        return fut;
    }

    public static void leallit() {
        leall = true;
    }

    public interface Figyelo {
        void halad(String db, long kesz, long ossz, long talalt);
    }

    /**
     * A kulcsszavas besorolás a megadott fájlokon. mind = false: csak a még nem vizsgáltak (kat_ki = ''),
     * mind = true: a korábban kulcsszóval besoroltak is újra. Megállítható; a már kész rész megmarad.
     * Visszaadja: {vizsgált, kapott kategóriát, változott, 1 ha megállítva}.
     */
    public static long[] futtat(Map<String, String> fajlok, Motor m, boolean mind, Figyelo f) throws Exception {
        synchronized (Kategoria.class) {
            if (fut) {
                throw new IllegalStateException("Már fut egy besorolás");
            }
            fut = true;
            leall = false;
        }
        long[] ossz = new long[4];
        try {
            for (Map.Entry<String, String> e : fajlok.entrySet()) {
                if (leall) {
                    break;
                }
                SQLiteDatabase d = TriageSzolgaltatas.nyit(e.getValue(), true);
                try {
                    egyFajl(d, e.getKey(), m, mind, f, ossz);
                } finally {
                    d.close();
                }
            }
            ossz[3] = leall ? 1 : 0;
            return ossz;
        } finally {
            fut = false;
        }
    }

    private static void egyFajl(SQLiteDatabase d, String nev, Motor m, boolean mind, Figyelo f, long[] ossz) throws Exception {
        String felt = mind ? SZABAD : "COALESCE(kat_ki, '') = ''";
        long cel = szam(d, "SELECT COUNT(*) FROM bookmarks WHERE " + felt);
        long kesz = 0;
        long talalt = 0;
        long utolso = -1;
        if (f != null) {
            f.halad(nev, 0, cel, 0);
        }
        while (!leall) {
            List<Object[]> ir = new ArrayList<>();
            int db = 0;
            try (Cursor c = d.rawQuery("SELECT id, " + CIM + ", COALESCE(custom_tags, ''), COALESCE(category, '') || ' ' || COALESCE(source, ''), COALESCE(url, ''),"
                    + " COALESCE(kat, ''), COALESCE(kat_ki, '') FROM bookmarks WHERE id > " + utolso + " AND " + felt + " ORDER BY id LIMIT " + ADAG, null)) {
                while (c.moveToNext()) {
                    db++;
                    utolso = c.getLong(0);
                    String[] r = egy(m, c.getString(1), c.getString(2), c.getString(3), c.getString(4));
                    if (!r[0].isEmpty()) {
                        talalt++;
                    }
                    if (!r[0].equals(c.getString(5)) || !r[1].equals(c.getString(6))) {
                        ir.add(new Object[] {utolso, r[0], r[1]});
                    }
                }
            }
            if (db == 0) {
                break;
            }
            if (!ir.isEmpty()) {
                ossz[2] += mentProbal(d, ir);
            }
            kesz += db;
            if (f != null) {
                f.halad(nev, kesz, Math.max(cel, kesz), talalt);
            }
        }
        ossz[0] += kesz;
        ossz[1] += talalt;
    }

    /** Ha az app vagy a gyűjtő épp ír a fájlba, néhányszor újrapróbálja. */
    private static int mentProbal(SQLiteDatabase d, List<Object[]> ir) throws Exception {
        for (int prob = 0; ; prob++) {
            try {
                int n = 0;
                d.beginTransaction();
                try {
                    SQLiteStatement st = d.compileStatement("UPDATE bookmarks SET kat = ?, kat_ki = ? WHERE id = ? AND " + SZABAD);
                    for (Object[] x : ir) {
                        st.bindString(1, (String) x[1]);
                        st.bindString(2, (String) x[2]);
                        st.bindLong(3, (Long) x[0]);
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

    static long szam(SQLiteDatabase d, String sql) {
        try (Cursor c = d.rawQuery(sql, null)) {
            return c.moveToFirst() ? c.getLong(0) : 0;
        }
    }

    /** Darabszámok (a 🗑 törlésre jelöltek nélkül – ahogy a főoldal listája): kategória → cikk; és a {„#”-os} összesítők. */
    public static Map<String, Long> darab(String path) {
        Map<String, Long> o = new LinkedHashMap<>();
        for (String k : new String[] {"#ossz", "#uj", "#nincs", "#en", "#ai", "#szo", "#kesz"}) {
            o.put(k, 0L);
        }
        SQLiteDatabase d = TriageSzolgaltatas.nyit(path, false);
        try (Cursor c = d.rawQuery("SELECT COALESCE(kat, ''), COALESCE(kat_ki, ''), COUNT(*) FROM bookmarks"
                + " WHERE COALESCE(decision, '') <> 'torolni' GROUP BY 1, 2", null)) {
            while (c.moveToNext()) {
                String kat = c.getString(0);
                String ki = c.getString(1);
                long n = c.getLong(2);
                o.merge("#ossz", n, Long::sum);
                if (ki.equals("en") || ki.equals("ai")) {
                    o.merge("#kesz", n, Long::sum);          // ehhez az AI már nem nyúl
                }
                if (kat.isEmpty()) {
                    o.merge("#nincs", n, Long::sum);
                }
                if (ki.isEmpty()) {
                    o.merge("#uj", n, Long::sum);
                } else if (!kat.isEmpty() && o.containsKey("#" + ki)) {
                    o.merge("#" + ki, n, Long::sum);
                }
                for (String k : szet(kat)) {
                    o.merge(k, n, Long::sum);
                }
            }
        } finally {
            d.close();
        }
        return o;
    }

    /** Átnevezés / összevonás (uj = a másik név) vagy törlés (uj = "") minden cikken. Visszaadja a módosított cikkek számát. */
    public static long csere(Map<String, String> fajlok, String regi, String uj) throws Exception {
        if (fut) {
            throw new IllegalStateException("Fut a besorolás – várd meg a végét");
        }
        String r = tisztaNev(regi);
        String u = tisztaNev(uj);
        long n = 0;
        if (r.isEmpty() || r.equals(u)) {
            return 0;
        }
        for (Map.Entry<String, String> e : fajlok.entrySet()) {
            SQLiteDatabase d = TriageSzolgaltatas.nyit(e.getValue(), true);
            try {
                List<Object[]> ir = new ArrayList<>();
                try (Cursor c = d.rawQuery("SELECT id, kat FROM bookmarks WHERE instr(COALESCE(kat, ''), ?) > 0", new String[] {"|" + r + "|"})) {
                    while (c.moveToNext()) {
                        Set<String> s = new LinkedHashSet<>();
                        for (String k : szet(c.getString(1))) {
                            String x = k.equals(r) ? u : k;
                            if (!x.isEmpty()) {
                                s.add(x);
                            }
                        }
                        ir.add(new Object[] {c.getLong(0), ossze(s)});
                    }
                }
                if (ir.isEmpty()) {
                    continue;
                }
                d.beginTransaction();
                try {
                    // ha nem maradt kategóriája, újra „nem vizsgált” lesz – a következő besorolás ránéz
                    SQLiteStatement st = d.compileStatement("UPDATE bookmarks SET kat = ?, kat_ki = CASE WHEN ? = '' THEN '' ELSE kat_ki END WHERE id = ?");
                    for (Object[] x : ir) {
                        st.bindString(1, (String) x[1]);
                        st.bindString(2, (String) x[1]);
                        st.bindLong(3, (Long) x[0]);
                        n += st.executeUpdateDelete();
                    }
                    st.close();
                    d.setTransactionSuccessful();
                } finally {
                    d.endTransaction();
                }
            } finally {
                d.close();
            }
        }
        return n;
    }
}
