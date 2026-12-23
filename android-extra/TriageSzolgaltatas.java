package __PACKAGE__;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDatabaseLockedException;
import android.database.sqlite.SQLiteStatement;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import com.getcapacitor.JSObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * ═══════════════════════════════════════════════════════════════════════════════
 * Cikkek – a TRIAGE futtatója (v1.8): előtér-szolgáltatás állandó értesítéssel (zárolt képernyővel is fut).
 *
 * Feladatok (egyszerre egy):
 *   profil      – 📊 profil AI-nként a kiválasztott fájlok saját döntéseiből → Cikkek/Triage/profil_<ai>.txt
 *   javaslat    – 🤖 AI-javaslat (és ❓ kérdés) a kiválasztott fájlok eldöntetlen cikkeire → ai_decision, ai_score,
 *                 ai_reason, ai_detail (ugyanoda, ahová a laptopos Triage írta, így az app szűrői változatlanok)
 *   megjegyzes  – 🗒 a napló törölt cikkeihez egymondatos „miért nem kellett” megjegyzés (megj_kell = 1 sorok)
 *
 * A kulcsok a 📝 Tartalom fül kulcsai (cikkek_tartalom beállítások); a Triage saját beállításai: cikkek_triage.
 * ═══════════════════════════════════════════════════════════════════════════════
 */
public class TriageSzolgaltatas extends Service {

    static final String PREFS = "cikkek_triage";
    static final int ERT_FUT = 7721;
    static final int ERT_VEGE = 7722;
    static final String M_INDIT = "cikkek.triage.INDIT";
    static final String M_LEALLIT = "cikkek.triage.LEALLIT";
    static final int NAPLO_MAX = 40;
    static final String[] FORRASOK = {"hr", "hb", "bm", "naplo"};
    static final String[] CELOK = {"hr", "hb", "bm"};

    static volatile Motor motor;
    static Tartalom.Halozat tesztHalozat;

    /** Az alapértelmezett modellek (besorolás / profil). */
    static final Map<String, String[]> ALAP_MODELL = new LinkedHashMap<>();

    static {
        ALAP_MODELL.put("openai", new String[] {"gpt-4.1-mini", "gpt-4.1"});
        ALAP_MODELL.put("claude", new String[] {"claude-haiku-5-5", "claude-sonnet-5-5"});
        ALAP_MODELL.put("gemini", new String[] {"gemini-3.5-flash-lite", "gemini-3.5-flash-lite"});
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent == null ? null : intent.getAction();
        Motor m = motor;
        if (M_INDIT.equals(a)) {
            String f = intent.getStringExtra("feladat");
            String ind = intent.getStringExtra("indito");
            eloterbe(this, "🧭 Triage indul…", feladatNev(f));
            if (m == null || !m.isAlive()) {
                Motor uj = new Motor(this, f == null ? "javaslat" : f);
                uj.indito = ind == null ? "" : ind;
                motor = uj;
                uj.start();
            }
        } else if (M_LEALLIT.equals(a)) {
            if (m != null && m.isAlive()) {
                m.leallit("⏹ Leállítva");
            } else {
                stopSelf();
            }
        } else if (m == null || !m.isAlive()) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        Motor m = motor;
        if (m != null && m.isAlive()) {
            m.leallit("⏹ A rendszer leállította");
        }
        super.onDestroy();
    }

    static boolean fut() {
        Motor m = motor;
        return m != null && m.isAlive();
    }

    static String feladatNev(String f) {
        return "profil".equals(f) ? "📊 Profilkészítés" : "megjegyzes".equals(f) ? "🗒 Megjegyzések a naplóba"
                : "szabaly".equals(f) ? "🧩 AI-javaslatok a kijelölt szabályokra"
                : "kategoria".equals(f) ? "🗂 AI-javaslatok a vegyes kategóriákra"
                : "lanc".equals(f) ? "📝 Újra döntés a kész tartalmakról"
                : "masodik".equals(f) ? "🪜 2. kör: a bizonytalanok a többi AI-nak" : "🤖 AI-javaslatok";
    }

    // ══════════════════════════════════════════════════════════════════════════
    // Beállítások, segédek
    // ══════════════════════════════════════════════════════════════════════════

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean be(SharedPreferences sp, String k) {
        return sp.getBoolean(k, !"d_aiok".equals(k) && !"dontottekIs".equals(k) && !"lepcsos".equals(k));
    }

    static String modellNev(SharedPreferences sp, String ai, boolean profil) {
        String[] alap = ALAP_MODELL.get(ai);
        String m = sp.getString((profil ? "pm_" : "m_") + ai, "").trim();
        return m.isEmpty() ? alap[profil ? 1 : 0] : m;
    }

    /** Egy AI modellje, kulcsa (a 📝 Tartalom fülről) és ára (az app adja át: arak = {modell: [be, ki]}). */
    static Triage.Modell modell(Context ctx, String ai, boolean profil) {
        SharedPreferences sp = prefs(ctx);
        Triage.Modell m = new Triage.Modell();
        m.ai = ai;
        m.modell = modellNev(sp, ai, profil);
        m.kulcs = TartalomSzolgaltatas.prefs(ctx).getString("kulcs_" + ai, "").trim();
        try {
            Object a = Tartalom.Json.ut(Tartalom.Json.olvas(sp.getString("arak", "{}")), m.modell);
            if (a instanceof List && ((List<?>) a).size() == 2) {
                m.arBe = szam(((List<?>) a).get(0));
                m.arKi = szam(((List<?>) a).get(1));
            }
        } catch (RuntimeException ignored) {
            // nincs ár: 0
        }
        return m;
    }

    static double szam(Object o) {
        if (o instanceof Number) {
            return ((Number) o).doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(o));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** A bekapcsolt AI-k, amelyeknek van kulcsuk. */
    static List<String> aik(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        SharedPreferences tt = TartalomSzolgaltatas.prefs(ctx);
        List<String> l = new ArrayList<>();
        for (String ai : Triage.AI) {
            if (sp.getBoolean("ai_" + ai, true) && !tt.getString("kulcs_" + ai, "").trim().isEmpty()) {
                l.add(ai);
            }
        }
        return l;
    }

    static File mappa(SharedPreferences sp) {
        return new File(sp.getString("triageDir", "/storage/emulated/0/Norbi/Cikkek/Triage"));
    }

    static File profilFajl(SharedPreferences sp, String ai) {
        return new File(mappa(sp), "profil_" + ai + ".txt");
    }

    static String olvas(File f) {
        try {
            return f.isFile() ? new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : "";
        } catch (Exception e) {
            return "";
        }
    }

    static void ir(File f, String s) throws Exception {
        File d = f.getParentFile();
        if (d != null && !d.isDirectory() && !d.mkdirs()) {
            throw new IllegalStateException("Nem hozható létre: " + d);
        }
        File tmp = new File(f.getPath() + ".uj");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            w.write(s);
        }
        if (f.exists() && !f.delete()) {
            throw new IllegalStateException("Nem írható felül: " + f);
        }
        if (!tmp.renameTo(f)) {
            throw new IllegalStateException("Nem nevezhető át: " + tmp);
        }
    }

    static List<Triage.Szabaly> szabalyok(SharedPreferences sp) {
        return Triage.szabalyok(olvas(new File(mappa(sp), "szabalyaim.txt")));
    }

    /** v1.23: a kategória-lista a felhasználó döntéseivel (a hr.db mappájában). */
    static List<Kategoria.Kat> kategoriak(SharedPreferences sp) {
        String p = path(sp, "hr");
        return p.isEmpty() ? new ArrayList<>() : Kategoria.beolvas(olvas(new File(new File(p).getParentFile(), Kategoria.FAJL)));
    }

    /** v1.23: a saját szabályok és a kategóriákról hozott döntések az AI-nak. */
    static String szabalySzoveg(SharedPreferences sp, List<Triage.Szabaly> szab) {
        return (Kategoria.dontesSzoveg(kategoriak(sp)) + "\n" + Triage.szabalySzoveg(szab)).trim();
    }

    static String path(SharedPreferences sp, String f) {
        return sp.getString(f + "Path", "");
    }

    static SQLiteDatabase nyit(String path, boolean ir) {
        SQLiteDatabase db = SQLiteDatabase.openDatabase(path, null,
                (ir ? SQLiteDatabase.OPEN_READWRITE : SQLiteDatabase.OPEN_READONLY) | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
        if (ir) {
            TartalomSzolgaltatas.pragma(db, "PRAGMA journal_mode=DELETE");
        }
        return db;
    }

    static void zar(SQLiteDatabase db) {
        try {
            if (db != null) {
                db.close();
            }
        } catch (Exception ignored) {
            // nem végzetes
        }
    }

    /** A javaslatra váró cikkek feltétele: eldöntetlen, (tartalommal), és még nincs javaslata / a tartalom újabb / hibás volt. */
    static String javaslatFelt(boolean dontott, boolean csakTartalom) {
        String tart = csakTartalom ? " AND TRIM(COALESCE(note, '')) <> ''" : "";
        if (dontott) {
            return "COALESCE(decision, '') <> '' AND " + kiFelt(false) + " AND COALESCE(ai_decision, '') = ''" + tart;
        }
        // A laptopos Triage szóközzel írja a JSON-t ("t": "…", "hiba": 1), a telefonos anélkül – mindkettőt felismeri.
        // Újra besorolja, ha a javaslat óta tartalom készült (ai_status = OK és ai_date újabb a javaslat idejénél).
        String d = "COALESCE(ai_detail, '')";
        String t = "CASE WHEN instr(" + d + ", '\"t\":\"') > 0 THEN substr(" + d + ", instr(" + d + ", '\"t\":\"') + 5, 19)"
                + " WHEN instr(" + d + ", '\"t\": \"') > 0 THEN substr(" + d + ", instr(" + d + ", '\"t\": \"') + 6, 19) ELSE '' END";
        return "COALESCE(decision, '') = '' AND COALESCE(url, '') <> ''" + tart
                + " AND (COALESCE(ai_decision, '') = '' OR " + d + " LIKE '%\"hiba\":1%' OR " + d + " LIKE '%\"hiba\": 1%'"
                + " OR (COALESCE(ai_status, '') = 'OK' AND COALESCE(ai_date, '') > " + t + "))";
    }

    // ── v1.16: 🧩 a kijelölt szabályok szerinti szűrés (a 🧭 Triage fül jelölőnégyzetei) ─────────────

    interface Talalat {
        void talalat(long id, String datum);
    }

    /** A kijelölt szabályok (a „szabalySzuro” beállítás: nevek soronként) összehajtott kulcsszavai. */
    static List<String> kijeloltKulcsszavak(SharedPreferences sp, List<Triage.Szabaly> szab) {
        java.util.Set<String> nevek = new java.util.HashSet<>(java.util.Arrays.asList(sp.getString("szabalySzuro", "").split("\n")));
        java.util.LinkedHashSet<String> kws = new java.util.LinkedHashSet<>();
        for (Triage.Szabaly s : szab) {
            if (nevek.contains(s.nev)) {
                for (String k : s.kulcsszavak) {
                    if (!k.trim().isEmpty()) {
                        kws.add(k.trim());
                    }
                }
            }
        }
        return new ArrayList<>(kws);
    }

    /** v1.17: a tömeges törléshez a cikk maga is törölhető: nem védett, nincs tartalma / megjegyzése, az AI nem „olvasni”-t javasolt. */
    /** v1.17 🪜: a 2. körre váró cikkek feltétele. */
    static final String MASODIK_FELT = "COALESCE(decision, '') = '' AND (COALESCE(ai_detail, '') LIKE '%\"lepcso\":1%' OR COALESCE(ai_detail, '') LIKE '%\"lepcso\": 1%')";
    static final String TOROLHETO_DB = "COALESCE(protected, 0) <> 1 AND TRIM(COALESCE(note, '')) = '' AND COALESCE(ai_decision, '') = ''";  // v1.20: még nincs javaslata
    /** Az eldöntetlen, webcímes cikkek (a szabályos számolás és törlés alapja). */
    static final String ELDONTETLEN = "COALESCE(decision, '') = '' AND COALESCE(url, '') <> ''";

    interface Bejaro {
        void sor(long id, String datum, String cim, String cimkek, String kat, String url, int[] esetek);
    }

    /**
     * A kulcsszavak valamelyikére illő cikkek bejárása: SQLite-előszűrés (LIKE), majd pontos, ékezetfüggetlen egyezés a címben,
     * címkékben, kategóriában, webcímben. esetek: további SQL-feltételek, soronként 0/1-ként visszaadva.
     */
    static int szabalyBejar(SQLiteDatabase d, String felt, List<String> kws, String[] esetek, Bejaro f) {
        if (kws.isEmpty()) {
            return 0;
        }
        String[] osz = oszlopok(d);
        StringBuilder w = new StringBuilder();
        List<String> args = new ArrayList<>();
        for (String k : kws) {
            String m = Triage.likeMinta(k);
            for (String o : osz) {
                w.append(w.length() == 0 ? "" : " OR ").append(o).append(" LIKE ? ESCAPE '\\'");
                args.add(m);
            }
        }
        StringBuilder sel = new StringBuilder("SELECT id, COALESCE(NULLIF(pub_date, ''), add_date, '')");
        for (String o : osz) {
            sel.append(", ").append(o);
        }
        for (String e : esetek) {
            sel.append(", CASE WHEN ").append(e).append(" THEN 1 ELSE 0 END");
        }
        Cursor c = d.rawQuery(sel + " FROM bookmarks WHERE " + felt + " AND (" + w + ")", args.toArray(new String[0]));
        int n = 0;
        try {
            while (c.moveToNext()) {
                String cim = c.getString(2);
                String cimkek = c.getString(3);
                String kat = c.getString(4);
                String url = c.getString(5);
                if (!Triage.illikBarmelyik(Triage.holSzoveg(cim, cimkek, kat, url), kws)) {
                    continue;
                }
                n++;
                if (f != null) {
                    int[] x = new int[esetek.length];
                    for (int i = 0; i < x.length; i++) {
                        x[i] = c.getInt(6 + i);
                    }
                    f.sor(c.getLong(0), c.getString(1) == null ? "" : c.getString(1), cim, cimkek, kat, url, x);
                }
            }
        } finally {
            c.close();
        }
        return n;
    }

    // ── v1.23: 🗂 a kategóriákról hozott döntések ──────────────────────────────────

    /** Egy cikk sorsa: 0 nem illik · 1 AI · 2 a kijelölt szabály szerint törölhető · 3 ✅ kategória: kell · 4 a 🗑 kategóriája szerint törölhető. */
    static int cikkSors(Kategoria.Dontesek kd, boolean aiKat, List<Triage.Szabaly> kij, List<Triage.Szabaly> mind,
                        String cim, String cimkek, String kat, String url) {
        String hol = Triage.holSzoveg(cim, cimkek, kat, url);
        String kiv = Triage.holKivetel(cim, cimkek, url);
        if (!aiKat) {
            return Triage.sors(kij, mind, hol, kiv);
        }
        List<Triage.Szabaly> m = Triage.atNemVett(mind);
        int s = kd.sors(kat, kiv);
        if (s == Kategoria.S_KELL) {
            return 3;
        }
        if (s == Kategoria.S_NEM) {
            return Triage.vedi(m, hol, kiv) ? 1 : 4;
        }
        return s == Kategoria.S_AI ? 1 : Triage.sors(Triage.atNemVett(kij), m, hol, kiv);
    }

    interface KatBejaro {
        /** x: [törölhető a cikk maga, AI-javaslatra vár] */
        void sor(long id, String datum, String kat, int sors, int[] x);
    }

    /** Az eldöntetlen, ✋ / 🤖 kategóriájú cikkek, amelyek kategóriájáról van döntés. */
    static void katBejar(SQLiteDatabase d, Kategoria.Dontesek kd, List<Triage.Szabaly> szab, KatBejaro f) {
        if (!kd.van() || !Kategoria.vanOszlop(d)) {
            return;
        }
        String[] osz = oszlopok(d);
        Cursor c = d.rawQuery("SELECT id, COALESCE(NULLIF(pub_date, ''), add_date, ''), " + String.join(", ", osz)
                + ", CASE WHEN " + TOROLHETO_DB + " THEN 1 ELSE 0 END, CASE WHEN " + javaslatFelt(false, false) + " THEN 1 ELSE 0 END"
                + " FROM bookmarks WHERE " + ELDONTETLEN + " AND " + Kategoria.aiKatSql(d), null);
        List<Triage.Szabaly> ures = new ArrayList<>();
        try {
            while (c.moveToNext()) {
                int s = cikkSors(kd, true, ures, szab, c.getString(2), c.getString(3), c.getString(4), c.getString(5));
                if (s != 0) {
                    f.sor(c.getLong(0), c.getString(1) == null ? "" : c.getString(1), c.getString(4), s, new int[] {c.getInt(6), c.getInt(7)});
                }
            }
        } finally {
            c.close();
        }
    }

    /** AI-ra vár-e a kategóriája szerint: ⚖️ vegyes / kivétel-szavas, vagy 🗑, de van már tartalma. */
    static boolean katAira(int sors, int[] x) {
        return x[1] == 1 && (sors == 1 || sors == 4 && x[0] == 0);
    }

    /** A célfájlok a 🧭 fül szerint, amelyek megvannak. */
    static Map<String, String> celFajlok(SharedPreferences sp) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String c : CELOK) {
            String p = path(sp, c);
            if (be(sp, "cel_" + c) && !p.isEmpty() && new File(p).isFile()) {
                m.put(c, p);
            }
        }
        return m;
    }

    /** [ingyen törlésre javasolható, AI-döntésre vár, ✅ kell] a kategóriák szerint. */
    static int[] kategoriaSzamok(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        Kategoria.Dontesek kd = new Kategoria.Dontesek(kategoriak(sp));
        List<Triage.Szabaly> szab = szabalyok(sp);
        int[] n = new int[3];
        for (String p : celFajlok(sp).values()) {
            SQLiteDatabase d = nyit(p, false);
            try {
                katBejar(d, kd, szab, (id, dt, kat, s, x) -> {
                    if (s == 4 && x[0] == 1) {
                        n[0]++;
                    } else if (s == 3) {
                        n[2]++;
                    } else if (katAira(s, x)) {
                        n[1]++;
                    }
                });
            } finally {
                d.close();
            }
        }
        return n;
    }

    /** 🗂 AI nélkül, ingyen: a csupa 🗑 kategóriájú cikkek „törölni · 5” javaslatot kapnak. Nem töröl. Fájlonként a darabszám. */
    static Map<String, Integer> kategoriaJavaslat(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        Kategoria.Dontesek kd = new Kategoria.Dontesek(kategoriak(sp));
        List<Triage.Szabaly> szab = szabalyok(sp);
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : celFajlok(sp).entrySet()) {
            Map<Long, String> l = new LinkedHashMap<>();
            SQLiteDatabase d = nyit(e.getValue(), false);
            try {
                katBejar(d, kd, szab, (id, dt, kat, s, x) -> {
                    if (s == 4 && x[0] == 1) {
                        l.put(id, kat);
                    }
                });
            } finally {
                d.close();
            }
            if (!l.isEmpty()) {
                out.put(e.getKey(), torlesJavaslat(e.getValue(), l.keySet(), id -> new String[] {"🗂 " + l.get(id) + ": nem kell (kategória-döntés)", "🗂 " + l.get(id)}));
            }
        }
        return out;
    }

    /** „🗑 törölni · 5 – Egyértelmű” javaslat a megadott cikkekre; szoveg: [indoklás, a szabály neve]. */
    static int torlesJavaslat(String path, java.util.Collection<Long> idk, java.util.function.LongFunction<String[]> szoveg) {
        String most = Gyujto.most("yyyy-MM-dd HH:mm:ss");
        SQLiteDatabase d = nyit(path, true);
        int n = 0;
        try {
            d.beginTransaction();
            try {
                SQLiteStatement st = d.compileStatement("UPDATE bookmarks SET ai_decision = 'torolni', ai_score = ?, ai_reason = ?, ai_detail = ?"
                        + " WHERE id = ? AND COALESCE(decision, '') = '' AND COALESCE(ai_decision, '') = ''");
                for (Long id : idk) {
                    String[] sz = szoveg.apply(id);
                    Map<String, Object> det = new LinkedHashMap<>();
                    det.put("szabaly", sz[1]);
                    det.put("s", 5L);
                    det.put("t", most);
                    st.bindLong(1, Triage.SZINT_P[5]);
                    st.bindString(2, sz[0]);
                    st.bindString(3, Tartalom.Json.ir(det));
                    st.bindLong(4, id);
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
        return n;
    }

    /** v1.23: egy cikk várható ára (mikrodollár) a bekapcsolt AI-kkal: az eddigi futások átlaga, különben a kérés hosszából. */
    static long egyAr(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        List<String> aik = aik(ctx);
        long mert = sp.getLong("atlag_" + arKulcs(ctx, aik), 0);
        if (mert > 0) {
            return mert;
        }
        String sz = szabalySzoveg(sp, szabalyok(sp));
        double o = 0;
        for (String ai : aik) {
            String p = Triage.profilTorzs(olvas(profilFajl(sp, ai)));
            if (p.isEmpty()) {
                continue;
            }
            Triage.Modell m = modell(ctx, ai, false);
            long be = Triage.besorolSystem(p, sz, 1).length() * 2L / 5 + 250;       // magyar szöveg: kb. 2,5 betű / token
            o += Tartalom.koltsegMikro(be, 160, m.arBe, m.arKi);
        }
        return Math.round(o);
    }

    static String arKulcs(Context ctx, List<String> aik) {
        StringBuilder b = new StringBuilder();
        for (String ai : aik) {
            b.append(ai).append(':').append(modellNev(prefs(ctx), ai, false)).append(';');
        }
        return b.toString();
    }

    /**
     * Egy szabály számai egy fájlban, egy menetben: [eldöntetlen illő, ebből AI-javaslatra váró, ebből tömegesen törölhető].
     * (v1.17: a kivétel-szó nélküli, törölhető cikkek nem várnak AI-javaslatra.)
     */
    static int[] szabalySzamol(SQLiteDatabase d, Triage.Szabaly r, List<Triage.Szabaly> mind) {
        return szabalySzamol(d, r, mind, new Kategoria.Dontesek(new ArrayList<>()));
    }

    static int[] szabalySzamol(SQLiteDatabase d, Triage.Szabaly r, List<Triage.Szabaly> mind, Kategoria.Dontesek kd) {
        int[] n = new int[3];
        List<Triage.Szabaly> kij = java.util.Collections.singletonList(r);
        szabalyBejar(d, ELDONTETLEN, r.kulcsszavak, new String[] {javaslatFelt(false, false), TOROLHETO_DB, Kategoria.aiKatSql(d)}, (id, dt, cim, cimkek, kat, url, x) -> {
            int s = cikkSors(kd, x[2] == 1, kij, mind, cim, cimkek, kat, url);
            if (s == 0 || s >= 3) {
                return;                                 // v1.23: a kategóriája már eldöntötte
            }
            n[0]++;
            if (s == 2 && x[1] == 1) {
                n[2]++;
            } else if (x[0] == 1) {
                n[1]++;
            }
        });
        return n;
    }

    /** v1.16 (kompatibilitás): kulcsszavakra, kivétel nélkül – [eldöntetlen illő, ebből javaslatra váró]. */
    static int[] szabalySzamol(SQLiteDatabase d, List<String> kws) {
        Triage.Szabaly r = new Triage.Szabaly();
        r.nev = "";
        r.kulcsszavak = kws;
        int[] x = szabalySzamol(d, r, java.util.Collections.singletonList(r));
        return new int[] {x[0], x[1]};
    }

    /** v1.22: a kategória a tiéd / az AI-é (kat), ha van, különben a régi – lásd Kategoria.triageSql. */
    static String[] oszlopok(SQLiteDatabase d) {
        return new String[] {"COALESCE(NULLIF(orig_title, ''), title, '')", "COALESCE(custom_tags, '') || ' ' || COALESCE(tags, '')",
            Kategoria.triageSql(d), "COALESCE(url, '')"};
    }

    /** A szabályhoz illő cikkek (v1.16 felület; a bejárás a szabalyBejar). */
    static int szabalyTalalat(SQLiteDatabase d, String felt, List<String> kws, Talalat f) {
        return szabalyBejar(d, felt, kws, new String[0], f == null ? null : (id, dt, cim, cimkek, kat, url, x) -> f.talalat(id, dt));
    }

    /** A kijelölt szabályok (a „szabalySzuro” nevei). */
    static List<Triage.Szabaly> kijeloltSzabalyok(SharedPreferences sp, List<Triage.Szabaly> szab) {
        java.util.Set<String> nevek = new java.util.HashSet<>(java.util.Arrays.asList(sp.getString("szabalySzuro", "").split("\n")));
        List<Triage.Szabaly> out = new ArrayList<>();
        for (Triage.Szabaly s : szab) {
            if (nevek.contains(s.nev)) {
                out.add(s);
            }
        }
        return out;
    }

    /**
     * A 🧭 Triage fül számai: szabályonként a javaslatra kijelölt fájlok (cel_…) eldöntetlen cikkei, ebből a még
     * javaslatra várók és a tömegesen törölhetők. Szabálynév → [eldöntetlen, vár, törölhető].
     */
    static Map<String, int[]> szabalySzamok(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        List<Triage.Szabaly> szab = szabalyok(sp);
        Kategoria.Dontesek kd = new Kategoria.Dontesek(kategoriak(sp));
        Map<String, int[]> out = new LinkedHashMap<>();
        for (Triage.Szabaly s : szab) {
            out.put(s.nev, new int[3]);
        }
        for (String c : CELOK) {
            String p = path(sp, c);
            if (!be(sp, "cel_" + c) || p.isEmpty() || !new File(p).isFile()) {
                continue;
            }
            SQLiteDatabase d = nyit(p, false);
            try {
                for (Triage.Szabaly s : szab) {
                    int[] x = out.get(s.nev);
                    int[] r = szabalySzamol(d, s, szab, kd);
                    for (int i = 0; i < 3; i++) {
                        x[i] += r[i];
                    }
                }
            } finally {
                d.close();
            }
        }
        return out;
    }

    /**
     * v1.20 ② 📋 szabály-javaslat: a kijelölt szabályok kivétel-szó nélküli cikkei „🗑 törölni · 5 – Egyértelmű” javaslatot
     * kapnak – AI nélkül, ingyen. Nem töröl: a jóváhagyás az 🤖 AI fülön (👁 szúrópróba-listával) a felhasználóé.
     * Visszaad: fájlonként a javasolt cikkek száma.
     */
    static Map<String, Integer> szabalyJavaslat(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        List<Triage.Szabaly> kij = kijeloltSzabalyok(sp, szabalyok(sp));
        StringBuilder nevek = new StringBuilder();
        for (Triage.Szabaly x : kij) {
            nevek.append(nevek.length() == 0 ? "" : ", ").append(x.nev);
        }
        String ok = "🧩 " + nevek + ": nincs kivétel-szó (szabály-javaslat)";
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Map.Entry<String, List<Long>> e : torolhetok(ctx).entrySet()) {
            out.put(e.getKey(), torlesJavaslat(path(sp, e.getKey()), e.getValue(), id -> new String[] {ok, nevek.toString()}));
        }
        return out;
    }

    /** v1.17: a kijelölt szabályok tömegesen törölhető cikkei fájlonként (cél → azonosítók). */
    static Map<String, List<Long>> torolhetok(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        List<Triage.Szabaly> szab = szabalyok(sp);
        List<Triage.Szabaly> kij = kijeloltSzabalyok(sp, szab);
        List<String> kws = kijeloltKulcsszavak(sp, szab);
        Kategoria.Dontesek kd = new Kategoria.Dontesek(kategoriak(sp));
        Map<String, List<Long>> out = new LinkedHashMap<>();
        for (String c : CELOK) {
            String p = path(sp, c);
            if (!be(sp, "cel_" + c) || p.isEmpty() || !new File(p).isFile()) {
                continue;
            }
            List<Long> ids = new ArrayList<>();
            SQLiteDatabase d = nyit(p, false);
            try {
                szabalyBejar(d, ELDONTETLEN, kws, new String[] {TOROLHETO_DB, Kategoria.aiKatSql(d)}, (id, dt, cim, cimkek, kat, url, x) -> {
                    if (x[0] == 1 && cikkSors(kd, x[1] == 1, kij, szab, cim, cimkek, kat, url) == 2) {
                        ids.add(id);
                    }
                });
            } finally {
                d.close();
            }
            if (!ids.isEmpty()) {
                out.put(c, ids);
            }
        }
        return out;
    }

    /** A „ki döntött” feltétel: saját (en, üres) és – ha kéred – az AI-é, amit jóváhagytál (ai_ok). */
    static String kiFelt(boolean aiOk) {
        return aiOk ? "COALESCE(decided_by, '') IN ('en', '', 'ai_ok')" : "COALESCE(decided_by, '') IN ('en', '')";
    }

    /**
     * A saját döntések a kiválasztott fájlokból (hr, hb, bm, napló). indokkal / nelkul: mely döntések kellenek;
     * aiOk: az AI-é is, amit jóváhagytál. A sorrend: az indoklásosak elöl.
     */
    static List<Triage.Dontes> dontesek(SharedPreferences sp, boolean indokkal, boolean nelkul, boolean aiOk, StringBuilder info) {
        List<Triage.Dontes> ind = new ArrayList<>();
        List<Triage.Dontes> nel = new ArrayList<>();
        for (String f : FORRASOK) {
            if (!be(sp, "forr_" + f)) {
                continue;
            }
            String p = path(sp, f);
            if (p.isEmpty() || !new File(p).isFile()) {
                if (info != null) {
                    info.append(f).append(".db: nincs meg · ");
                }
                continue;
            }
            SQLiteDatabase db = nyit(p, false);
            int n = 0;
            try {
                String sql = "naplo".equals(f)
                        ? "SELECT COALESCE(uid, ''), COALESCE(title, ''), COALESCE(NULLIF(domain, ''), source, ''), COALESCE(category, ''), "
                          + "COALESCE(custom_tags, ''), decision, TRIM(COALESCE(reason, '')), COALESCE(megjegyzes, '') FROM naplo "
                          + "WHERE COALESCE(decision, '') <> '' AND " + kiFelt(aiOk)
                        : "SELECT COALESCE(uid, ''), COALESCE(NULLIF(orig_title, ''), title, ''), COALESCE(NULLIF(domain, ''), source, ''), "
                          + Kategoria.triageSql(db) + ", COALESCE(NULLIF(TRIM(custom_tags), ''), tags, ''), decision, TRIM(COALESCE(reason, '')), '' "
                          + "FROM bookmarks WHERE COALESCE(decision, '') <> '' AND " + kiFelt(aiOk);
                Cursor c = db.rawQuery(sql, null);
                try {
                    while (c.moveToNext()) {
                        Triage.Dontes d = new Triage.Dontes();
                        d.uid = c.getString(0);
                        d.cim = c.getString(1);
                        d.domain = c.getString(2);
                        d.kategoria = c.getString(3);
                        d.cimkek = c.getString(4);
                        d.dontes = c.getString(5);
                        d.indok = c.getString(6);
                        d.megjegyzes = c.getString(7);
                        if (d.indok == null) {
                            d.indok = "";
                        }
                        if (!d.indok.isEmpty() && indokkal) {
                            ind.add(d);
                            n++;
                        } else if (d.indok.isEmpty() && nelkul) {
                            nel.add(d);
                            n++;
                        }
                    }
                } finally {
                    c.close();
                }
            } finally {
                zar(db);
            }
            if (info != null) {
                info.append(f).append(": ").append(n).append(" · ");
            }
        }
        List<Triage.Dontes> l = new ArrayList<>(ind);
        l.addAll(nel);
        return l;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // Az app 🧭 Triage fülének
    // ══════════════════════════════════════════════════════════════════════════

    static JSObject allapot(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        JSObject r = new JSObject();
        Motor m = motor;
        boolean fut = m != null && m.isAlive();
        r.put("fut", fut);
        r.put("feladat", fut ? m.feladat : "");
        r.put("allapot", fut ? m.allapotSzoveg() : "");
        r.put("futDb", fut ? m.db : 0);
        r.put("futOssz", fut ? m.ossz : 0);
        r.put("futKerdes", fut ? m.kerdes : 0);
        r.put("futUj", fut ? m.uj : 0);
        r.put("futHibas", fut ? m.hibas : 0);
        r.put("futMikro", fut ? m.mikro : 0);
        r.put("kezdet", fut ? m.t0 : 0);
        r.put("indito", fut ? m.indito : "");                            // v1.23
        r.put("egyAr", fut ? 0 : egyAr(ctx));                            // v1.23: egy cikk várható ára (mikrodollár)
        for (String k : new String[] {"forr_hr", "forr_hb", "forr_bm", "forr_naplo", "d_indok", "d_nelkul", "d_aiok",
                "cel_hr", "cel_hb", "cel_bm", "csakTartalom", "veletlen", "dontottekIs", "lepcsos"}) {
            r.put(k, be(sp, k));
        }
        r.put("adag", sp.getInt("adag", 3000));
        r.put("db", sp.getInt("db", 1000));
        r.put("hasonlo", sp.getInt("hasonlo", 0));
        r.put("kerdesHatar", sp.getInt("kerdesHatar", 50));
        r.put("kerdesSzint", sp.getInt("kerdesSzint", 1));               // v1.18
        r.put("lepcsoSzint", sp.getInt("lepcsoSzint", 3));               // v1.18
        r.put("kerdesMax", sp.getInt("kerdesMax", 30));
        r.put("megjMax", sp.getInt("megjMax", 200));
        r.put("lepcsoHatar", sp.getInt("lepcsoHatar", 80));             // v1.17: 🪜 az első kör bizonyossági határa
        r.put("futLepcso", fut ? m.lepcso : 0);
        r.put("szabalySzuro", sp.getString("szabalySzuro", ""));        // v1.16: a 🧩 kijelölt szabályok (soronként)
        SharedPreferences tt = TartalomSzolgaltatas.prefs(ctx);
        JSObject aik = new JSObject();
        for (String ai : Triage.AI) {
            JSObject a = new JSObject();
            a.put("be", sp.getBoolean("ai_" + ai, true));
            a.put("kulcs", !tt.getString("kulcs_" + ai, "").trim().isEmpty());
            a.put("m", modellNev(sp, ai, false));
            a.put("pm", modellNev(sp, ai, true));
            File pf = profilFajl(sp, ai);
            a.put("profil", pf.isFile());
            a.put("profilIdo", pf.isFile() ? pf.lastModified() : 0);
            a.put("profilDb", sp.getInt("profilDb_" + ai, 0));
            aik.put(ai, a);
        }
        r.put("aik", aik);
        r.put("profilKeszult", sp.getLong("profilKeszult", 0));
        r.put("profilDontesek", sp.getInt("profilDontesek", 0));
        r.put("naplo", sp.getString("naplo", "[]"));
        r.put("utolso", sp.getString("utolso", ""));
        r.put("osszMikro", sp.getLong("osszMikro", 0));
        r.put("triageDir", mappa(sp).getPath());
        return r;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // Értesítés
    // ══════════════════════════════════════════════════════════════════════════

    static void eloterbe(Service s, String cim, String szoveg) {
        android.app.Notification n = ertesites(s, cim, szoveg, true);
        if (Build.VERSION.SDK_INT >= 34) {
            s.startForeground(ERT_FUT, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            s.startForeground(ERT_FUT, n);
        }
    }

    static android.app.Notification ertesites(Context ctx, String cim, String szoveg, boolean fut) {
        TartalomSzolgaltatas.csatorna(ctx);
        androidx.core.app.NotificationCompat.Builder b = new androidx.core.app.NotificationCompat.Builder(ctx, TartalomSzolgaltatas.CSATORNA)
                .setSmallIcon(android.R.drawable.ic_menu_sort_by_size)
                .setContentTitle(cim)
                .setContentText(szoveg)
                .setStyle(new androidx.core.app.NotificationCompat.BigTextStyle().bigText(szoveg))
                .setOnlyAlertOnce(true);
        if (fut) {
            Intent i = new Intent(ctx, TriageSzolgaltatas.class);
            i.setAction(M_LEALLIT);
            b.setOngoing(true).addAction(0, "⏹ Leállítás", android.app.PendingIntent.getService(ctx, 21, i,
                    android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT));
        } else {
            b.setAutoCancel(true);
        }
        android.app.PendingIntent p = TartalomSzolgaltatas.appNyit(ctx);
        if (p != null) {
            b.setContentIntent(p);
        }
        return b.build();
    }

    static void ertesit(Context ctx, int id, String cim, String szoveg, boolean fut) {
        try {
            androidx.core.app.NotificationManagerCompat.from(ctx).notify(id, ertesites(ctx, cim, szoveg, fut));
        } catch (SecurityException ignored) {
            // nincs értesítési engedély
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    // A motor
    // ══════════════════════════════════════════════════════════════════════════

    static final class Motor extends Thread {
        final TriageSzolgaltatas srv;
        final SharedPreferences sp;
        final String feladat;
        final long t0 = System.currentTimeMillis();
        volatile String indito = "";     // v1.23: te | lanc (a ④ folytatása)
        volatile boolean leall;
        volatile String okVege = "";
        volatile int db;
        volatile int ossz;
        volatile int kerdes;
        volatile int uj;
        volatile int hibas;
        volatile int lepcso;             // v1.17: 🪜 az első körben bizonytalan (2. körre vár)
        volatile long mikro;
        boolean hibaval;
        String allapot = "Indul…";
        Tartalom.Halozat h;
        final ArrayDeque<Map<String, Object>> naplo = new ArrayDeque<>();
        PowerManager.WakeLock zar;
        long utolsoJel;

        Motor(TriageSzolgaltatas srv, String feladat) {
            super("triage-motor");
            this.srv = srv;
            this.sp = prefs(srv);
            this.feladat = feladat;
        }

        synchronized String allapotSzoveg() {
            return allapot;
        }

        synchronized void allapot(String s) {
            allapot = s;
        }

        void leallit(String ok) {
            if (okVege.isEmpty()) {
                okVege = ok;
            }
            leall = true;
        }

        boolean leallitva() {
            return leall;
        }

        synchronized void naploIr(String jel, String cim, String info) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("t", System.currentTimeMillis());
            x.put("j", jel);
            x.put("c", cim == null ? "" : Triage.vag(cim, 160));
            x.put("i", info == null ? "" : Triage.vag(info, 300));
            naplo.addFirst(x);
            while (naplo.size() > NAPLO_MAX) {
                naplo.removeLast();
            }
        }

        synchronized String naploJson() {
            return Tartalom.Json.ir(new ArrayList<Object>(naplo));
        }

        void koltseg(Triage.Modell m, Tartalom.AiValasz v) {
            long k = Tartalom.koltsegMikro(v.be, v.ki, m.arBe, m.arKi);
            synchronized (this) {
                mikro += k;
            }
        }

        void jelez(boolean mindenkepp) {
            long most = System.currentTimeMillis();
            if (!mindenkepp && most - utolsoJel < 2000) {
                return;
            }
            utolsoJel = most;
            sp.edit().putString("naplo", naploJson()).apply();
            String sz = ossz > 0 ? db + " / " + ossz + (kerdes > 0 ? " · ❓ " + kerdes : "") + (lepcso > 0 ? " · 🪜 " + lepcso : "") + " · " + TartalomSzolgaltatas.dollar(mikro)
                    : allapotSzoveg();
            ertesit(srv, ERT_FUT, "🧭 Triage · " + feladatNev(feladat), sz + (ossz > 0 ? "\n" + allapotSzoveg() : ""), true);
            CikkPlugin.triageEsemeny("allapot", TriageSzolgaltatas.allapot(srv));
        }

        @Override
        public void run() {
            try {
                zar = ((PowerManager) srv.getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cikkek:triage");
                zar.setReferenceCounted(false);
                zar.acquire(20L * 3600 * 1000);
            } catch (Exception ignored) {
                zar = null;
            }
            try {
                if (tesztHalozat != null) {
                    h = tesztHalozat;
                } else {
                    TartalomSzolgaltatas.AndroidHalozat ah = new TartalomSzolgaltatas.AndroidHalozat(srv);
                    ah.olvasasMs = "profil".equals(feladat) ? 600000 : 120000;   // a profil írása percekig is tarthat
                    h = ah;
                }
                if (aik(srv).isEmpty()) {
                    hibaval = true;
                    okVege = "⛔ Nincs bekapcsolt AI mentett kulccsal (a kulcsok a 📝 Tartalom fülön vannak)";
                    return;
                }
                jelez(true);
                if ("profil".equals(feladat)) {
                    profil();
                } else if ("megjegyzes".equals(feladat)) {
                    megjegyzes();
                } else {
                    javaslat();
                }
            } catch (Throwable e) {
                hibaval = true;
                if (okVege.isEmpty() || okVege.startsWith("⏹")) {
                    okVege = "❌ " + TartalomSzolgaltatas.hibaSzoveg(e);
                }
            } finally {
                lezar();
                try {
                    if (zar != null && zar.isHeld()) {
                        zar.release();
                    }
                } catch (Exception ignored) {
                    // nem végzetes
                }
            }
        }

        // ── 📊 profil ───────────────────────────────────────────────────────────

        void profil() throws Exception {
            allapot("A döntések összegyűjtése…");
            jelez(true);
            StringBuilder info = new StringBuilder();
            List<Triage.Dontes> d = dontesek(sp, be(sp, "d_indok"), be(sp, "d_nelkul"), be(sp, "d_aiok"), info);
            int indokos = 0;
            for (Triage.Dontes x : d) {
                if (!x.indok.isEmpty()) {
                    indokos++;
                }
            }
            naploIr("📊", d.size() + " döntés (" + indokos + " indoklással)", info.toString().replaceAll(" · $", ""));
            if (d.isEmpty()) {
                okVege = "Nincs a feltételeknek megfelelő döntés – nézd meg a jelölőket";
                return;
            }
            List<List<Triage.Dontes>> adagok = Triage.adagok(d, sp.getInt("adag", 3000));
            String sz = TriageSzolgaltatas.szabalySzoveg(sp, szabalyok(sp));
            List<String> aik = aik(srv);
            ossz = aik.size() * (adagok.size() + (adagok.size() > 1 ? 1 : 0));
            int kesz = 0;
            for (String ai : aik) {
                if (leall) {
                    break;
                }
                Triage.Modell pm = modell(srv, ai, true);
                String nev = Triage.NEV.get(ai);
                int maxTok = "gemini".equals(ai) ? 4000 : 8000;
                try {
                    List<String> reszek = new ArrayList<>();
                    for (int i = 0; i < adagok.size() && !leall; i++) {
                        allapot(nev + ": " + (i + 1) + "/" + adagok.size() + ". adag (" + adagok.get(i).size() + " döntés)…");
                        jelez(true);
                        Tartalom.AiValasz v = Triage.chat(h, pm, Triage.PROFIL_SYSTEM, Triage.profilKeres(adagok.get(i), sz), maxTok, this::leallitva);
                        koltseg(pm, v);
                        reszek.add(v.szoveg.trim());
                        db++;
                    }
                    if (leall) {
                        break;
                    }
                    String vegso = reszek.get(0);
                    if (reszek.size() > 1) {
                        allapot(nev + ": a " + reszek.size() + " részprofil összefésülése…");
                        jelez(true);
                        Tartalom.AiValasz v = Triage.chat(h, pm, Triage.OSSZEFESUL_SYSTEM, Triage.osszefesulKeres(reszek), maxTok, this::leallitva);
                        koltseg(pm, v);
                        vegso = v.szoveg.trim();
                        db++;
                    }
                    if (vegso.isEmpty()) {
                        throw new Tartalom.AIHiba("üres profil");
                    }
                    String fej = "# " + nev + " profil – " + Gyujto.most("yyyy-MM-dd HH:mm") + "\n# Modell: " + pm.modell + "\n# Döntések: "
                            + d.size() + " (" + indokos + " indoklással), " + adagok.size() + " adagból · " + info.toString().replaceAll(" · $", "")
                            + "\n\n";
                    ir(profilFajl(sp, ai), fej + vegso + "\n");
                    sp.edit().putInt("profilDb_" + ai, d.size()).apply();
                    kesz++;
                    naploIr("✅", nev + " profil kész", pm.modell);
                } catch (Tartalom.AIHiba | Tartalom.NincsNet | Tartalom.VeglegesHiba e) {
                    if (leall) {
                        break;
                    }
                    hibas++;
                    naploIr("⛔", nev + ": a profil nem készült el", e.getMessage());
                }
            }
            if (kesz > 0) {
                sp.edit().putLong("profilKeszult", System.currentTimeMillis()).putInt("profilDontesek", d.size()).apply();
            }
            if (okVege.isEmpty()) {
                okVege = kesz == aik.size() ? "✅ " + kesz + " profil kész (" + d.size() + " döntésből)"
                        : kesz > 0 ? "⚠️ " + kesz + " / " + aik.size() + " profil készült el" : "❌ Egy profil sem készült el";
                hibaval = kesz < aik.size();
            }
        }

        // ── 🤖 javaslat ─────────────────────────────────────────────────────────

        static final class Tetel {
            String cel;
            long id;
            String datum;
            boolean dontott;
            int pont;
        }

        /** A besorolandó cikkek feltétele: eldöntetlen, (tartalommal), és még nincs javaslata / a tartalom újabb / hibás volt. */
        String feltetel(boolean dontott) {
            return feltetel(dontott, false);        // v1.20: a „csak tartalommal” kapcsoló megszűnt
        }

        String feltetel(boolean dontott, boolean csakTartalom) {
            return javaslatFelt(dontott, csakTartalom);
        }

        List<Tetel> sor(Map<String, SQLiteDatabase> dbs, int n) {
            if ("szabaly".equals(feladat)) {
                return szabalySor(dbs, n);
            }
            if ("masodik".equals(feladat)) {
                return masodikSor(dbs, n);
            }
            if ("lanc".equals(feladat)) {
                return lancSor(dbs);
            }
            Kategoria.Dontesek kd = new Kategoria.Dontesek(kategoriak(sp));
            if ("kategoria".equals(feladat)) {
                return katSor(dbs, kd, n);
            }
            if (kd.van()) {
                return mindSor(dbs, kd, n);
            }
            boolean veletlen = false;               // v1.20: mindig a legújabbak (a 🎲 kapcsoló megszűnt)
            List<Tetel> eld = new ArrayList<>();
            List<Tetel> dnt = new ArrayList<>();
            for (Map.Entry<String, SQLiteDatabase> e : dbs.entrySet()) {
                for (int k = 0; k < 1; k++) {
                    boolean dontott = k == 1;
                    String sql = "SELECT id, COALESCE(NULLIF(pub_date, ''), add_date, '') AS dt FROM bookmarks WHERE " + feltetel(dontott)
                            + (veletlen ? " ORDER BY RANDOM()" : " ORDER BY dt DESC") + " LIMIT " + n;
                    Cursor c = e.getValue().rawQuery(sql, null);
                    try {
                        while (c.moveToNext()) {
                            Tetel t = new Tetel();
                            t.cel = e.getKey();
                            t.id = c.getLong(0);
                            t.datum = c.getString(1) == null ? "" : c.getString(1);
                            t.dontott = dontott;
                            (dontott ? dnt : eld).add(t);
                        }
                    } finally {
                        c.close();
                    }
                }
            }
            for (List<Tetel> l : java.util.Arrays.asList(eld, dnt)) {
                if (veletlen) {
                    Collections.shuffle(l, new Random());
                } else {
                    l.sort((a, b) -> b.datum.compareTo(a.datum));
                }
            }
            List<Tetel> out = new ArrayList<>(eld.subList(0, Math.min(n, eld.size())));
            if (out.size() < n) {
                out.addAll(dnt.subList(0, Math.min(n - out.size(), dnt.size())));
            }
            return out;
        }

        static Tetel tetel(String cel, long id, String datum) {
            Tetel t = new Tetel();
            t.cel = cel;
            t.id = id;
            t.datum = datum == null ? "" : datum;
            return t;
        }

        static List<Tetel> legujabbak(List<Tetel> l, int n) {
            l.sort((a, b) -> b.datum.compareTo(a.datum));
            return new ArrayList<>(l.subList(0, Math.min(n, l.size())));
        }

        /** v1.23: ④ – csak a lánc cikkei, amelyekhez azóta tartalom készült. */
        List<Tetel> lancSor(Map<String, SQLiteDatabase> dbs) {
            List<Tetel> out = new ArrayList<>();
            Object o = Tartalom.Json.olvas(sp.getString("lancIdk", "{}"));
            for (Map.Entry<String, SQLiteDatabase> e : dbs.entrySet()) {
                Object l = Tartalom.Json.ut(o, e.getKey());
                String[] idk = l == null ? new String[0] : String.valueOf(l).split(",");
                for (int i = 0; i < idk.length; i += 500) {
                    StringBuilder b = new StringBuilder("0");
                    for (String x : java.util.Arrays.copyOfRange(idk, i, Math.min(idk.length, i + 500))) {
                        if (x.trim().matches("\\d+")) {
                            b.append(',').append(x.trim());
                        }
                    }
                    Cursor c = e.getValue().rawQuery("SELECT id, COALESCE(NULLIF(pub_date, ''), add_date, '') FROM bookmarks WHERE id IN (" + b + ") AND "
                            + javaslatFelt(false, true), null);
                    try {
                        while (c.moveToNext()) {
                            out.add(tetel(e.getKey(), c.getLong(0), c.getString(1)));
                        }
                    } finally {
                        c.close();
                    }
                }
            }
            return legujabbak(out, out.size());
        }

        /** v1.23: ③ 🗂 – a ⚖️ vegyes kategóriák, és a 🗑 kategóriák kivétel-szavas cikkei. */
        List<Tetel> katSor(Map<String, SQLiteDatabase> dbs, Kategoria.Dontesek kd, int n) {
            List<Tetel> out = new ArrayList<>();
            List<Triage.Szabaly> szab = szabalyok(sp);
            for (Map.Entry<String, SQLiteDatabase> e : dbs.entrySet()) {
                katBejar(e.getValue(), kd, szab, (id, dt, kat, s, x) -> {
                    if (katAira(s, x)) {
                        out.add(tetel(e.getKey(), id, dt));
                    }
                });
            }
            if (!kd.van()) {
                okVege = "Még egy kategóriáról sem döntöttél (🗂 Kategória fül)";
            }
            return legujabbak(out, n);
        }

        /** v1.23: ③ 🌐 – minden eldöntetlen, kivéve amit a kategóriája már eldöntött (✅ kell, 🗑 ingyen törölhető). */
        List<Tetel> mindSor(Map<String, SQLiteDatabase> dbs, Kategoria.Dontesek kd, int n) {
            List<Tetel> out = new ArrayList<>();
            List<Triage.Szabaly> szab = szabalyok(sp);
            List<Triage.Szabaly> ures = new ArrayList<>();
            int kihagy = 0;
            for (Map.Entry<String, SQLiteDatabase> e : dbs.entrySet()) {
                SQLiteDatabase d = e.getValue();
                Cursor c = d.rawQuery("SELECT id, COALESCE(NULLIF(pub_date, ''), add_date, '') AS dt, " + String.join(", ", oszlopok(d))
                        + ", CASE WHEN " + TOROLHETO_DB + " THEN 1 ELSE 0 END, CASE WHEN " + Kategoria.aiKatSql(d) + " THEN 1 ELSE 0 END"
                        + " FROM bookmarks WHERE " + feltetel(false) + " ORDER BY dt DESC", null);
                int db = 0;
                try {
                    while (db < n && c.moveToNext()) {
                        if (c.getInt(7) == 1) {
                            int s = cikkSors(kd, true, ures, szab, c.getString(2), c.getString(3), c.getString(4), c.getString(5));
                            if (s == 3 || s == 4 && c.getInt(6) == 1) {
                                kihagy++;
                                continue;
                            }
                        }
                        out.add(tetel(e.getKey(), c.getLong(0), c.getString(1)));
                        db++;
                    }
                } finally {
                    c.close();
                }
            }
            if (kihagy > 0) {
                naploIr("🗂", kihagy + " cikk kimaradt", "a kategóriájukról már döntöttél (✅ kell / 🗑 nem kell)");
            }
            return legujabbak(out, n);
        }

        Triage.Cikk cikk(SQLiteDatabase d, long id) {
            Cursor c = d.rawQuery("SELECT COALESCE(uid, ''), COALESCE(NULLIF(orig_title, ''), title, ''), COALESCE(NULLIF(domain, ''), source, ''), "
                    + "COALESCE(NULLIF(pub_date, ''), add_date, ''), " + Kategoria.triageSql(d) + ", COALESCE(NULLIF(TRIM(custom_tags), ''), tags, ''), "
                    + "COALESCE(note, ''), COALESCE(decision, ''), COALESCE(url, ''), CASE WHEN " + Kategoria.aiKatSql(d) + " THEN 1 ELSE 0 END FROM bookmarks WHERE id = ?", new String[] {String.valueOf(id)});
            try {
                if (!c.moveToFirst()) {
                    return null;
                }
                Triage.Cikk k = new Triage.Cikk();
                k.id = id;
                k.uid = c.getString(0);
                k.cim = c.getString(1);
                k.domain = c.getString(2);
                k.datum = c.getString(3);
                k.kategoria = c.getString(4);
                k.cimkek = c.getString(5);
                k.osszefoglalo = c.getString(6);
                k.dontes = c.getString(7);
                k.url = c.getString(8);
                k.aiKat = c.getInt(9) == 1;
                return k;
            } finally {
                c.close();
            }
        }

        /**
         * v1.16: a 🧩 kijelölt szabályok cikkei (a címben, címkékben, kategóriában vagy a webcímben illik egy kulcsszavuk),
         * a javaslatra várók közül – tartalom nélkül is (a 3 AI a cím alapján dönt), a már eldöntöttek nélkül.
         */
        List<Tetel> szabalySor(Map<String, SQLiteDatabase> dbs, int n) {
            List<String> kws = kijeloltKulcsszavak(sp, szabalyok(sp));
            if (kws.isEmpty()) {
                okVege = "Nincs kijelölt szabály (vagy nincs kulcsszava)";
                return new ArrayList<>();
            }
            boolean veletlen = false;               // v1.20: mindig a legújabbak (a 🎲 kapcsoló megszűnt)
            List<Triage.Szabaly> szab = szabalyok(sp);
            List<Triage.Szabaly> kij = kijeloltSzabalyok(sp, szab);
            Kategoria.Dontesek kd = new Kategoria.Dontesek(kategoriak(sp));
            List<Tetel> out = new ArrayList<>();
            int[] kihagy = new int[1];
            for (Map.Entry<String, SQLiteDatabase> e : dbs.entrySet()) {
                // v1.17: a kivétel-szó nélküli, tömegesen törölhető cikkek nem mennek az AI-hoz (azokat a 🗑 gomb törli)
                szabalyBejar(e.getValue(), feltetel(false, false), kws, new String[] {TOROLHETO_DB, Kategoria.aiKatSql(e.getValue())}, (id, dt, cim, cimkek, kat, url, x) -> {
                    int s = cikkSors(kd, x[1] == 1, kij, szab, cim, cimkek, kat, url);
                    if (s == 0 || s == 3) {
                        return;                         // v1.23: a kategóriája szerint nem ide tartozik
                    }
                    if (x[0] == 1 && (s == 2 || s == 4)) {
                        kihagy[0]++;
                        return;
                    }
                    Tetel t = new Tetel();
                    t.cel = e.getKey();
                    t.id = id;
                    t.datum = dt;
                    out.add(t);
                });
            }
            if (kihagy[0] > 0) {
                naploIr("🗑", kihagy[0] + " kivétel-szó nélküli cikk kimarad", "ezeket a ② ingyenes javaslat gombjai intézik");
            }
            if (veletlen) {
                Collections.shuffle(out, new Random());
            } else {
                out.sort((a, b) -> b.datum.compareTo(a.datum));
            }
            return new ArrayList<>(out.subList(0, Math.min(n, out.size())));
        }

        /** v1.17 🪜: a 2. körre váró (az első körben bizonytalan) eldöntetlen cikkek, a legbizonytalanabbak elöl. */
        List<Tetel> masodikSor(Map<String, SQLiteDatabase> dbs, int n) {
            List<Tetel> out = new ArrayList<>();
            for (Map.Entry<String, SQLiteDatabase> e : dbs.entrySet()) {
                Cursor c = e.getValue().rawQuery("SELECT id, COALESCE(NULLIF(pub_date, ''), add_date, ''), COALESCE(ai_score, 0) FROM bookmarks WHERE "
                        + MASODIK_FELT + " ORDER BY ai_score LIMIT " + n, null);
                try {
                    while (c.moveToNext()) {
                        Tetel t = new Tetel();
                        t.cel = e.getKey();
                        t.id = c.getLong(0);
                        t.datum = c.getString(1) == null ? "" : c.getString(1);
                        t.pont = c.getInt(2);
                        out.add(t);
                    }
                } finally {
                    c.close();
                }
            }
            out.sort((a, b) -> Integer.compare(a.pont, b.pont));
            return new ArrayList<>(out.subList(0, Math.min(n, out.size())));
        }

        static String reszlet(SQLiteDatabase d, long id) {
            Cursor c = d.rawQuery("SELECT COALESCE(ai_detail, '') FROM bookmarks WHERE id = ?", new String[] {String.valueOf(id)});
            try {
                return c.moveToFirst() ? c.getString(0) : "";
            } finally {
                c.close();
            }
        }

        void javaslat() throws Exception {
            Map<String, String> profilok = new LinkedHashMap<>();
            Map<String, Triage.Modell> modellek = new LinkedHashMap<>();
            for (String ai : aik(srv)) {
                String p = Triage.profilTorzs(olvas(profilFajl(sp, ai)));
                if (p.isEmpty()) {
                    naploIr("⚠️", Triage.NEV.get(ai) + ": nincs profil – kimarad", "Előbb 📊 Profil készítése");
                    continue;
                }
                profilok.put(ai, p);
                modellek.put(ai, modell(srv, ai, false));
            }
            if (profilok.isEmpty()) {
                okVege = "Nincs profil – előbb készíts egyet (📊 Profil)";
                return;
            }
            // v1.17 🪜 lépcsős mód: az első körben csak egy AI (a Claude, ha be van kapcsolva) – a 2. kör a többi
            boolean masodik = "masodik".equals(feladat);
            boolean lepcsos = false;                // v1.20: a 🪜 lépcsős mód megszűnt (alapból egy AI dönt; ④ tartalom + újra döntés)
            int lepcsoHatar = sp.getInt("lepcsoSzint", 3);          // v1.18: szint (ennyi vagy alatta → 2. kör)
            if (lepcsos) {
                String elso = modellek.containsKey("claude") ? "claude" : modellek.keySet().iterator().next();
                modellek.keySet().retainAll(java.util.Collections.singleton(elso));
                naploIr("🪜", "Lépcsős mód: első kör – " + Triage.NEV.get(elso), "a " + lepcsoHatar + "-es szintű vagy bizonytalanabb / kérdéses cikkek 2. körre várnak");
            }
            List<Triage.Szabaly> szab = szabalyok(sp);
            String szSzoveg = TriageSzolgaltatas.szabalySzoveg(sp, szab);
            Kategoria.Dontesek kd = new Kategoria.Dontesek(kategoriak(sp));
            List<Triage.Szabaly> szabKat = Triage.atNemVett(szab);  // v1.23: a besorolt cikkekre az átvett szabályok helyett a kategória szól
            int hatar = sp.getInt("kerdesSzint", 1);               // v1.18: ❓ kérdés, ha a szint ennyi vagy alatta
            int kerdesMax = Integer.MAX_VALUE;      // v1.20: minden kérdés a listába kerül
            int k = Math.max(0, sp.getInt("hasonlo", 0));          // v1.20: alapból 0 (kikapcsolva)
            allapot("A hasonló döntések keresője…");
            jelez(true);
            Triage.Hasonlo idx = new Triage.Hasonlo(dontesek(sp, true, true, false, null));
            Map<String, SQLiteDatabase> dbs = new LinkedHashMap<>();
            ExecutorService ex = Executors.newFixedThreadPool(3);
            try {
                for (String c : CELOK) {
                    String p = path(sp, c);
                    if (be(sp, "cel_" + c) && !p.isEmpty() && new File(p).isFile()) {
                        dbs.put(c, nyit(p, true));
                    }
                }
                if (dbs.isEmpty()) {
                    okVege = "Nincs kiválasztott (vagy meglévő) cél-adatbázis";
                    return;
                }
                allapot("A sor összeállítása…");
                jelez(true);
                List<Tetel> sor = sor(dbs, Math.max(1, sp.getInt("db", 1000)));
                ossz = sor.size();
                naploIr("🤖", ossz + " cikk · " + String.join(", ", profilok.keySet()) + " · " + szab.size() + " szabály · "
                        + idx.meret() + " korábbi döntés", "");
                if (ossz == 0) {
                    if (okVege.isEmpty()) {
                        okVege = "✅ Nincs besorolandó cikk";
                    }
                    return;
                }
                for (Tetel t : sor) {
                    if (leall || modellek.isEmpty()) {
                        break;
                    }
                    SQLiteDatabase d = dbs.get(t.cel);
                    Triage.Cikk c = cikk(d, t.id);
                    if (c == null) {
                        db++;
                        continue;
                    }
                    allapot(TartalomSzolgaltatas.celFajlNev(t.cel) + ": " + Triage.vag(c.cim, 90));
                    jelez(false);
                    List<Triage.Szabaly> illo = Triage.illo(c.aiKat ? szabKat : szab, c.cim, c.cimkek, c.kategoria, c.url);
                    if (c.aiKat) {
                        illo.addAll(kd.illo(c.kategoria));
                    }
                    List<Triage.Dontes> has = idx.keres(c.cim, c.cimkek, c.kategoria, Math.max(k, 3), c.uid);
                    String user = Triage.besorolUser(c, illo, Triage.hasonloSzoveg(has.subList(0, Math.min(k, has.size()))));
                    Map<String, Triage.Modell> kerdezett = modellek;
                    Map<String, Triage.Velemeny> elozo = null;
                    if (masodik) {
                        elozo = Triage.korabbiVelemenyek(reszlet(d, t.id));
                        kerdezett = new LinkedHashMap<>();
                        for (Map.Entry<String, Triage.Modell> e : modellek.entrySet()) {
                            if (!elozo.containsKey(e.getKey())) {
                                kerdezett.put(e.getKey(), e.getValue());
                            }
                        }
                        if (kerdezett.isEmpty()) {
                            db++;
                            naploIr("⏭", c.cim, "nincs több bekapcsolt AI, ami még nem döntött róla");
                            continue;
                        }
                    }
                    java.util.Set<String> elotte = new java.util.HashSet<>(kerdezett.keySet());
                    Map<String, Triage.Velemeny> per = egyCikk(ex, kerdezett, profilok, szSzoveg, hatar, user);
                    if (masodik) {
                        for (String ai : elotte) {
                            if (!kerdezett.containsKey(ai)) {
                                modellek.remove(ai);            // végleg kiesett (kulcs / egyenleg)
                            }
                        }
                    }
                    if (per == null) {
                        break;                                  // leállították
                    }
                    if (elozo != null) {
                        Map<String, Triage.Velemeny> egyutt = new LinkedHashMap<>(elozo);
                        egyutt.putAll(per);
                        per = egyutt;
                    }
                    Triage.Kozos koz = Triage.kozos(per);
                    boolean lepcsoKell = lepcsos && !t.dontott && Triage.lepcsoBizonytalan(koz, per, lepcsoHatar);
                    boolean kerd = !lepcsos && kerdes < kerdesMax && Triage.kerdesKell(koz, per, hatar) && !t.dontott;
                    boolean ujEset = Triage.ujEset(illo, has);
                    String det = Triage.reszletJson(per, Gyujto.most("yyyy-MM-dd HH:mm:ss"), kerd, ujEset, lepcsoKell);
                    if (lepcsoKell) {
                        lepcso++;
                    }
                    ment(d, t.id, koz, det);
                    db++;
                    if (kerd) {
                        kerdes++;
                    }
                    if (ujEset) {
                        uj++;
                    }
                    if (koz.d == null) {
                        hibas++;
                        naploIr("⚠️", c.cim, "egy AI sem adott használható választ – a következő futás újrapróbálja");
                    } else {
                        naploIr(kerd ? "❓" : lepcsoKell ? "🪜" : "torolni".equals(koz.d) ? "🗑" : "📖", c.cim,
                                "szint " + koz.s + (koz.egyhangu ? "" : " ⚖️") + " · " + koz.r + (kerd ? " · kérdés" : lepcsoKell ? " · 2. körre vár" : ""));
                    }
                }
            } finally {
                ex.shutdownNow();
                for (SQLiteDatabase d : dbs.values()) {
                    zar(d);
                }
            }
            if (okVege.isEmpty()) {
                okVege = modellek.isEmpty() ? "⛔ Minden AI kiesett (kulcs / egyenleg)" : "✅ " + db + " cikk besorolva"
                        + (kerdes > 0 ? " · ❓ " + kerdes + " kérdés" : "") + (lepcso > 0 ? " · 🪜 " + lepcso + " bizonytalan → 2. kör" : "")
                        + (uj > 0 ? " · " + uj + " új eset" : "");
                hibaval = modellek.isEmpty();
            }
        }

        /** Egy cikk a bekapcsolt AI-knál párhuzamosan; a végleges hibás AI kiesik. null: leállították. */
        Map<String, Triage.Velemeny> egyCikk(ExecutorService ex, Map<String, Triage.Modell> modellek, Map<String, String> profilok,
                                            String szSzoveg, int hatar, String user) throws Exception {
            while (true) {
                Map<String, Future<Object>> f = new LinkedHashMap<>();
                for (Map.Entry<String, Triage.Modell> e : modellek.entrySet()) {
                    final Triage.Modell m = e.getValue();
                    final String sys = Triage.besorolSystem(profilok.get(e.getKey()), szSzoveg, hatar);
                    f.put(e.getKey(), ex.submit(() -> {
                        try {
                            return Triage.chat(h, m, sys, user, 600, this::leallitva);
                        } catch (Exception x) {
                            return x;
                        }
                    }));
                }
                Map<String, Triage.Velemeny> per = new LinkedHashMap<>();
                boolean net = false;
                for (Map.Entry<String, Future<Object>> e : f.entrySet()) {
                    Object o = e.getValue().get(10, TimeUnit.MINUTES);
                    String ai = e.getKey();
                    if (o instanceof Tartalom.AiValasz) {
                        Tartalom.AiValasz v = (Tartalom.AiValasz) o;
                        koltseg(modellek.get(ai), v);
                        per.put(ai, Triage.velemeny(v.szoveg));
                    } else if (o instanceof Tartalom.NincsNet) {
                        net = true;
                    } else if (o instanceof Tartalom.LealloHiba) {
                        naploIr("⛔", Triage.NEV.get(ai) + " kiesett", ((Exception) o).getMessage());
                        modellek.remove(ai);
                    } else {
                        Triage.Velemeny v = new Triage.Velemeny();
                        v.hiba = true;
                        v.r = "Hiba: " + Triage.vag(o instanceof Exception ? ((Exception) o).getMessage() : String.valueOf(o), 200);
                        per.put(ai, v);
                    }
                }
                if (leall) {
                    return null;
                }
                if (!net) {
                    return per;
                }
                naploIr("📡", "Nincs hálózat – várakozás…", "");
                while (!leall && !h.netOk()) {
                    allapot("📡 Nincs hálózat – várakozás…");
                    jelez(false);
                    Tartalom.alszik(15000, this::leallitva);
                }
                if (leall) {
                    return null;
                }
            }
        }

        void ment(SQLiteDatabase d, long id, Triage.Kozos k, String det) throws Exception {
            for (int prob = 0; ; prob++) {
                try {
                    SQLiteStatement st = d.compileStatement("UPDATE bookmarks SET ai_decision = ?, ai_score = ?, ai_reason = ?, ai_detail = ? WHERE id = ?");
                    try {
                        st.bindString(1, k.d == null ? "" : k.d);
                        if (k.d == null) {
                            st.bindNull(2);
                        } else {
                            st.bindLong(2, k.p);
                        }
                        st.bindString(3, k.d == null ? "" : k.r);
                        st.bindString(4, det);
                        st.bindLong(5, id);
                        st.executeUpdateDelete();
                    } finally {
                        st.close();
                    }
                    return;
                } catch (SQLiteDatabaseLockedException x) {
                    if (prob >= 7) {
                        throw x;
                    }
                    Thread.sleep(2000);
                }
            }
        }

        // ── 🗒 megjegyzés a naplóba ─────────────────────────────────────────────

        void megjegyzes() throws Exception {
            String p = path(sp, "naplo");
            if (p.isEmpty() || !new File(p).isFile()) {
                okVege = "Nincs meg a napló: " + p;
                return;
            }
            String ai = null;
            List<String> aik = aik(srv);
            for (String x : new String[] {"claude", "gemini", "openai"}) {
                if (aik.contains(x)) {
                    ai = x;
                    break;
                }
            }
            Triage.Modell m = modell(srv, ai, false);
            String profil = Triage.profilTorzs(olvas(profilFajl(sp, ai)));
            String sys = Triage.megjSystem(profil);
            SQLiteDatabase d = nyit(p, true);
            try {
                List<String[]> l = new ArrayList<>();
                Cursor c = d.rawQuery("SELECT uid, COALESCE(title, ''), COALESCE(NULLIF(domain, ''), source, ''), COALESCE(category, ''), "
                        + "COALESCE(tartalom, '') FROM naplo WHERE megj_kell = 1 AND TRIM(COALESCE(tartalom, '')) <> '' LIMIT "
                        + Math.max(1, sp.getInt("megjMax", 200)), null);
                try {
                    while (c.moveToNext()) {
                        l.add(new String[] {c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4)});
                    }
                } finally {
                    c.close();
                }
                ossz = l.size();
                naploIr("🗒", ossz + " törölt cikk vár megjegyzésre", Triage.NEV.get(ai) + " · " + m.modell);
                if (ossz == 0) {
                    okVege = "✅ Nincs megjegyzésre váró cikk";
                    return;
                }
                for (String[] x : l) {
                    if (leall) {
                        break;
                    }
                    allapot(Triage.vag(x[1], 90));
                    jelez(false);
                    try {
                        Tartalom.AiValasz v = Triage.chat(h, m, sys, Triage.megjUser(x[1], x[2], x[3], x[4]), 200, this::leallitva);
                        koltseg(m, v);
                        String mondat = Triage.egyMondat(v.szoveg);
                        if (mondat.isEmpty()) {
                            hibas++;
                            continue;
                        }
                        SQLiteStatement st = d.compileStatement("UPDATE naplo SET megjegyzes = ?, megj_kell = 0, tartalom = '' WHERE uid = ?");
                        try {
                            st.bindString(1, mondat);
                            st.bindString(2, x[0]);
                            st.executeUpdateDelete();
                        } finally {
                            st.close();
                        }
                        db++;
                        naploIr("🗒", x[1], mondat);
                    } catch (Tartalom.LealloHiba e) {
                        hibaval = true;
                        okVege = "⛔ " + e.getMessage();
                        return;
                    } catch (Tartalom.NincsNet e) {
                        while (!leall && !h.netOk()) {
                            allapot("📡 Nincs hálózat – várakozás…");
                            jelez(false);
                            Tartalom.alszik(15000, this::leallitva);
                        }
                    } catch (Tartalom.AIHiba | Tartalom.VeglegesHiba e) {
                        if (leall) {
                            break;
                        }
                        hibas++;
                        naploIr("⚠️", x[1], e.getMessage());
                    }
                }
            } finally {
                zar(d);
            }
            if (okVege.isEmpty()) {
                okVege = "✅ " + db + " megjegyzés kész" + (hibas > 0 ? " · " + hibas + " hibás" : "");
            }
        }

        // ── vége ────────────────────────────────────────────────────────────────

        void lezar() {
            long veg = System.currentTimeMillis();
            if (okVege.isEmpty()) {
                okVege = "⏹ Leállt";
            }
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("feladat", feladat);
            s.put("kezdet", t0);
            s.put("indito", indito);
            s.put("veg", veg);
            s.put("ms", veg - t0);
            s.put("db", (long) db);
            s.put("ossz", (long) ossz);
            s.put("kerdes", (long) kerdes);
            s.put("uj", (long) uj);
            s.put("hibas", (long) hibas);
            s.put("lepcso", (long) lepcso);
            s.put("mikro", mikro);
            s.put("ok", okVege);
            s.put("hiba", hibaval);
            naploIr("🏁", okVege, TartalomSzolgaltatas.dollar(mikro) + " · " + TartalomSzolgaltatas.tartam(veg - t0));
            if (db >= 10 && mikro > 0 && !"profil".equals(feladat) && !"megjegyzes".equals(feladat)) {
                sp.edit().putLong("atlag_" + arKulcs(srv, aik(srv)), mikro / db).apply();
            }
            sp.edit().putString("utolso", Tartalom.Json.ir(s)).putString("naplo", naploJson())
                    .putLong("osszMikro", sp.getLong("osszMikro", 0) + mikro).apply();
            ertesit(srv, ERT_VEGE, "🧭 Triage vége · " + feladatNev(feladat), okVege + "\n" + TartalomSzolgaltatas.dollar(mikro)
                    + " · " + TartalomSzolgaltatas.tartam(veg - t0), false);
            try {
                if (Build.VERSION.SDK_INT >= 24) {
                    srv.stopForeground(Service.STOP_FOREGROUND_REMOVE);
                } else {
                    srv.stopForeground(true);
                }
            } catch (Exception ignored) {
                // nem végzetes
            }
            srv.stopSelf();
            if (motor == this) {
                motor = null;
            }
            JSObject v = TriageSzolgaltatas.allapot(srv);
            v.put("ok", okVege);
            CikkPlugin.triageEsemeny("vege", v);
        }
    }
}
