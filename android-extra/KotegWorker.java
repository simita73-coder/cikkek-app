package __PACKAGE__;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDatabaseLockedException;
import android.database.sqlite.SQLiteStatement;

import androidx.annotation.NonNull;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.getcapacitor.JSObject;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * ═══════════════════════════════════════════════════════════════════════════════
 * Cikkek – a KÖTEGEK ellenőrzése és az eredmények beírása (v1.7).
 *
 * Negyedóránként (amíg van folyamatban lévő köteg) – bezárt appnál is – megkérdezi a Claude-ot. Ha egy köteg
 * kész, letölti az eredményt és beírja a cikkekbe (ugyanúgy, mint a sima mód: csak az üres mezőket tölti ki,
 * a címkék bővülnek). A hibás válasz „HIBA: …” jelölést kap; a lejárt, lemondott, vagy a szolgáltató oldalán
 * elakadt kérések cikkei visszakerülnek a sorba (a „KÖTEG: …” jelölés lekerül). Költség: a beírt ár fele.
 *
 * A kötegek listája a beállításokban („kotegek”, JSON); egy elem:
 *   id, cel, path, modell, arBe, arKi, db, kuldve, statusz (in_progress | canceling | ended | feldolgozva | hiba),
 *   kesz, hibas, vissza, be, ki, mikro, lezarva, uzenet
 * ═══════════════════════════════════════════════════════════════════════════════
 */
public class KotegWorker extends Worker {

    static final String MUNKA = "koteg_ellenor";
    static final String MUNKA_MOST = "koteg_most";
    static final int ERT_KOTEG = 7713;
    static final int LISTA_MAX = 40;
    static final Object ZAR = new Object();

    public KotegWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context ctx = getApplicationContext();
        try {
            ellenoriz(ctx, new TartalomSzolgaltatas.AndroidHalozat(ctx));
        } catch (Throwable ignored) {
            // a következő alkalommal újra megpróbálja
        }
        SharedPreferences sp = TartalomSzolgaltatas.prefs(ctx);
        if (folyamatban(sp) == 0) {
            try {
                WorkManager.getInstance(ctx).cancelUniqueWork(MUNKA);
            } catch (Throwable ignored) {
                // nem végzetes
            }
        }
        return Result.success();
    }

    // ── a lista ─────────────────────────────────────────────────────────────────

    static File mappa(Context ctx) {
        return new File(ctx.getFilesDir(), "kotegek");
    }

    static String kotegekJson(SharedPreferences sp) {
        return sp.getString("kotegek", "[]");
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> lista(SharedPreferences sp) {
        List<Map<String, Object>> l = new ArrayList<>();
        try {
            Object o = Tartalom.Json.olvas(kotegekJson(sp));
            if (o instanceof List) {
                for (Object x : (List<?>) o) {
                    if (x instanceof Map) {
                        l.add((Map<String, Object>) x);
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // sérült lista: üresről indul
        }
        return l;
    }

    static void listaIr(SharedPreferences sp, List<Map<String, Object>> l) {
        while (l.size() > LISTA_MAX) {
            // a legrégebbi, már lezárt elemek mennek ki (a folyamatban lévők sosem)
            int i = l.size() - 1;
            while (i >= 0 && fut(l.get(i))) {
                i--;
            }
            if (i < 0) {
                break;
            }
            l.remove(i);
        }
        sp.edit().putString("kotegek", Tartalom.Json.ir(new ArrayList<Object>(l))).commit();
    }

    static boolean fut(Map<String, Object> k) {
        String st = s(k.get("statusz"));
        return "in_progress".equals(st) || "canceling".equals(st) || "ended".equals(st);
    }

    /** v1.22: 🗂 kategória-köteg (KategoriaAI)? A fajta végén a fokozat áll: kat0 / kat1 / kat2 (v1.22: „kat”). */
    static boolean kat(Map<String, Object> k) {
        return s(k.get("fajta")).startsWith("kat");
    }

    static int folyamatban(SharedPreferences sp) {
        int n = 0;
        for (Map<String, Object> k : lista(sp)) {
            if (fut(k)) {
                n++;
            }
        }
        return n;
    }

    static String s(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    static long l(Object o) {
        return Tartalom.Json.szam(o);
    }

    static double d(Object o) {
        if (o instanceof Number) {
            return ((Number) o).doubleValue();
        }
        try {
            return Double.parseDouble(s(o));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** A Claude-modellek, amelyek a kötegben nem fogadták el a gondolkodás kikapcsolását. */
    static boolean extraNelkul(SharedPreferences sp, String modell) {
        return Tartalom.claudeExtraNelkul(modell) || ("|" + sp.getString("kotegExtraNelkul", "") + "|").contains("|" + modell + "|");
    }

    static void extraNelkulJelol(SharedPreferences sp, String modell) {
        if (!extraNelkul(sp, modell)) {
            String r = sp.getString("kotegExtraNelkul", "");
            sp.edit().putString("kotegExtraNelkul", r.isEmpty() ? modell : r + "|" + modell).apply();
        }
        Tartalom.claudeExtraNelkulJelol(modell);
    }

    /** Új (elküldött) köteg a listába + az ellenőrzés ütemezése. */
    static void ujKoteg(Context ctx, Koteg.Info info, String cel, String path, String modell, double arBe, double arKi, int db) {
        ujKoteg(ctx, info, cel, path, modell, arBe, arKi, db, "");
    }

    /** fajta: "" = tartalom · "kat" = v1.22: 🗂 AI-kategória (KategoriaAI). */
    static void ujKoteg(Context ctx, Koteg.Info info, String cel, String path, String modell, double arBe, double arKi, int db, String fajta) {
        synchronized (ZAR) {
            SharedPreferences sp = TartalomSzolgaltatas.prefs(ctx);
            List<Map<String, Object>> l = lista(sp);
            Map<String, Object> k = new LinkedHashMap<>();
            k.put("id", info.id);
            k.put("cel", cel);
            k.put("path", path);
            k.put("modell", modell);
            k.put("arBe", arBe);
            k.put("arKi", arKi);
            k.put("db", (long) db);
            k.put("kuldve", System.currentTimeMillis());
            k.put("statusz", info.statusz.isEmpty() ? "in_progress" : info.statusz);
            k.put("kesz", 0L);
            k.put("hibas", 0L);
            k.put("vissza", 0L);
            k.put("be", 0L);
            k.put("ki", 0L);
            k.put("mikro", 0L);
            k.put("lezarva", 0L);
            k.put("uzenet", "");
            if (!fajta.isEmpty()) {
                k.put("fajta", fajta);
            }
            l.add(0, k);
            listaIr(sp, l);
        }
        utemez(ctx);
    }

    /** Negyedóránkénti ellenőrzés (bezárt appnál is), amíg van folyamatban lévő köteg. */
    static void utemez(Context ctx) {
        try {
            PeriodicWorkRequest r = new PeriodicWorkRequest.Builder(KotegWorker.class, 15, TimeUnit.MINUTES)
                    .setConstraints(GyujtoWorker.halozattal())
                    .setInitialDelay(15, TimeUnit.MINUTES)
                    .build();
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(MUNKA, ExistingPeriodicWorkPolicy.KEEP, r);
        } catch (Throwable ignored) {
            // (a gépi tesztben nincs WorkManager)
        }
    }

    /** „↻ Ellenőrzés most” a háttérben (ha az app közben bezárul, akkor is lefut). */
    static void most(Context ctx) {
        try {
            OneTimeWorkRequest r = new OneTimeWorkRequest.Builder(KotegWorker.class)
                    .setConstraints(GyujtoWorker.halozattal())
                    .build();
            WorkManager.getInstance(ctx).enqueueUniqueWork(MUNKA_MOST, ExistingWorkPolicy.KEEP, r);
        } catch (Throwable ignored) {
            // nem végzetes
        }
    }

    // ── ellenőrzés és beírás ────────────────────────────────────────────────────

    /** Minden folyamatban lévő köteg ellenőrzése; a kész kötegek eredményének beírása. Visszaadja: hány köteg zárult le. */
    static int ellenoriz(Context ctx, Tartalom.Halozat h) {
        synchronized (ZAR) {
            SharedPreferences sp = TartalomSzolgaltatas.prefs(ctx);
            String kulcs = sp.getString("kulcs_claude", "").trim();
            List<Map<String, Object>> l = lista(sp);
            int lezart = 0;
            for (Map<String, Object> k : l) {
                if (!fut(k)) {
                    continue;
                }
                if (kulcs.isEmpty()) {
                    k.put("uzenet", "Nincs mentett Claude-kulcs – az ellenőrzés vár");
                    continue;
                }
                String id = s(k.get("id"));
                Koteg.Info info;
                try {
                    info = Koteg.allapot(h, kulcs, id);
                } catch (Tartalom.LealloHiba e) {
                    if (e.getMessage() != null && e.getMessage().startsWith("A köteg nem található")) {
                        // a köteg eltűnt (lejárt / törölték): a cikkek vissza a sorba
                        long v = kat(k) ? l(k.get("db")) : visszaMind(ctx, k);
                        k.put("statusz", "hiba");
                        k.put("vissza", v);
                        k.put("lezarva", System.currentTimeMillis());
                        k.put("uzenet", e.getMessage());
                        Koteg.torol(Koteg.ctxFajlja(mappa(ctx), id));
                        lezart++;
                    } else {
                        k.put("uzenet", e.getMessage());
                    }
                    continue;
                } catch (Tartalom.AIHiba | Tartalom.NincsNet e) {
                    k.put("uzenet", "Ellenőrzés: " + e.getMessage());
                    continue;
                }
                k.put("statusz", info.statusz);
                k.put("kesz", info.kesz);
                k.put("hibas", info.hibas);
                k.put("feldolgozas", info.feldolgozas);
                k.put("uzenet", "");
                if ("ended".equals(info.statusz)) {
                    try {
                        if (kat(k)) {
                            KategoriaAI.beir(ctx, sp, h, kulcs, k, info);
                        } else {
                            beir(ctx, sp, h, kulcs, k, info);
                        }
                        lezart++;
                    } catch (Throwable e) {
                        k.put("uzenet", "Az eredmény beírása sikertelen (újra megpróbálja): " + TartalomSzolgaltatas.hibaSzoveg(e));
                    }
                }
            }
            listaIr(sp, l);
            sp.edit().putLong("kotegEllenorizve", System.currentTimeMillis()).apply();
            try {
                CikkPlugin.tartalomEsemeny("koteg", TartalomSzolgaltatas.allapot(ctx));
            } catch (Throwable ignored) {
                // az app nincs nyitva
            }
            return lezart;
        }
    }

    /** Lemondás: a már kész kérések eredménye megmarad (a következő ellenőrzés beírja), a többi vissza a sorba. */
    static void lemond(Context ctx, Tartalom.Halozat h, String id) throws Exception {
        synchronized (ZAR) {
            SharedPreferences sp = TartalomSzolgaltatas.prefs(ctx);
            String kulcs = sp.getString("kulcs_claude", "").trim();
            if (kulcs.isEmpty()) {
                throw new IllegalStateException("Nincs mentett Claude-kulcs");
            }
            Koteg.Info info = Koteg.lemond(h, kulcs, id);
            List<Map<String, Object>> l = lista(sp);
            for (Map<String, Object> k : l) {
                if (id.equals(s(k.get("id")))) {
                    k.put("statusz", info.statusz.isEmpty() ? "canceling" : info.statusz);
                    k.put("uzenet", "Lemondva – a kész kérések eredménye megmarad");
                }
            }
            listaIr(sp, l);
        }
        utemez(ctx);
    }

    /** A kész köteg eredményének beírása a köteg adatbázisába. */
    static void beir(Context ctx, SharedPreferences sp, Tartalom.Halozat h, String kulcs, Map<String, Object> k, Koteg.Info info)
            throws Exception {
        String id = s(k.get("id"));
        String cel = s(k.get("cel"));
        String path = s(k.get("path"));
        String modell = s(k.get("modell"));
        TartalomSzolgaltatas.katLista(sp);
        double arBe = d(k.get("arBe"));
        double arKi = d(k.get("arKi"));
        if (path.isEmpty() || !new File(path).isFile()) {
            throw new IllegalStateException("Nincs meg az adatbázis: " + path + " (amíg köteg fut, ne cseréld ki a fájlt)");
        }
        List<Koteg.Talalat> ts = Koteg.eredmenyek(h, kulcs, info);
        Map<String, Koteg.Kontextus> kx = Koteg.kontextusok(mappa(ctx), id, cel);
        Map<String, String> cmap = TartalomSzolgaltatas.cmapBetolt(ctx, path);
        String koteg = "KÖTEG: " + id;
        long kesz = 0;
        long hibas = 0;
        long vissza = 0;
        long be = 0;
        long ki = 0;
        long mikro = 0;
        List<String> naplo = new ArrayList<>();
        String most = NaploFajl.ido(System.currentTimeMillis(), "yyyy-MM-dd HH:mm:ss");
        SQLiteDatabase db = SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
        try {
            TartalomSzolgaltatas.pragma(db, "PRAGMA journal_mode=DELETE");
            int i = 0;
            while (i < ts.size()) {
                int veg = Math.min(ts.size(), i + 200);
                List<Koteg.Talalat> resz = ts.subList(i, veg);
                long[] r = reszBeir(db, resz, kx, koteg, cmap, sp, modell, arBe, arKi, naplo, most);
                kesz += r[0];
                hibas += r[1];
                vissza += r[2];
                be += r[3];
                ki += r[4];
                mikro += r[5];
                i = veg;
            }
            // ami a kötegből eredmény nélkül maradt (pl. sérült sor): vissza a sorba
            vissza += visszaStatusz(db, koteg);
        } finally {
            try {
                db.close();
            } catch (Exception ignored) {
                // nem végzetes
            }
        }
        TartalomSzolgaltatas.Stat.kotegbol(kesz + hibas, hibas, be, ki, mikro);
        TartalomSzolgaltatas.Stat.ment(sp);
        k.put("statusz", "feldolgozva");
        k.put("kesz", kesz);
        k.put("hibas", hibas);
        k.put("vissza", vissza);
        k.put("be", be);
        k.put("ki", ki);
        k.put("mikro", mikro);
        k.put("lezarva", System.currentTimeMillis());
        Koteg.torol(Koteg.ctxFajlja(mappa(ctx), id));
        File nm = NaploFajl.mappa(path);
        naplo.add(most + " | 📦 KÖTEG KÉSZ | " + id + " | " + TartalomSzolgaltatas.celFajlNev(cel) + " | " + NaploFajl.db(kesz) + " kész · "
                + NaploFajl.db(hibas) + " hibás · " + NaploFajl.db(vissza) + " vissza a sorba · " + TartalomSzolgaltatas.dollar(mikro)
                + " (fél ár) · " + NaploFajl.db(be) + " / " + NaploFajl.db(ki) + " token");
        NaploFajl.ir(nm, "tartalom", System.currentTimeMillis(), TartalomSzolgaltatas.TARTALOM_FEJLEC, naplo.toArray(new String[0]));
        TartalomSzolgaltatas.vegeErtesites(ctx, "📦 Köteg kész · " + TartalomSzolgaltatas.celFajlNev(cel),
                kesz + " kész · " + hibas + " hibás · " + vissza + " vissza a sorba · " + TartalomSzolgaltatas.dollar(mikro), ERT_KOTEG);
    }

    /** Legfeljebb 200 eredmény egy tranzakcióban (zárolásnál újrapróbálja). [kész, hibás, vissza, be, ki, mikro] */
    static long[] reszBeir(SQLiteDatabase db, List<Koteg.Talalat> ts, Map<String, Koteg.Kontextus> kx, String koteg,
                           Map<String, String> cmap, SharedPreferences sp, String modell, double arBe, double arKi,
                           List<String> naplo, String most) throws Exception {
        for (int prob = 0; ; prob++) {
            long[] r = new long[6];
            List<String> nap = new ArrayList<>();
            try {
                db.beginTransaction();
                try {
                    for (Koteg.Talalat t : ts) {
                        long rowId = Koteg.idBol(t.customId);
                        if (rowId < 0) {
                            continue;
                        }
                        Koteg.Kontextus k = kx.get(t.customId);
                        if (k == null) {
                            k = new Koteg.Kontextus();
                            k.id = rowId;
                        }
                        if ("succeeded".equals(t.tipus)) {
                            long m = Tartalom.koltsegMikro(t.be, t.ki, arBe, arKi) / 2;      // fél ár
                            r[3] += t.be;
                            r[4] += t.ki;
                            r[5] += m;
                            try {
                                Tartalom.Eredmeny e = Tartalom.tartalomEredmeny(t.szoveg, k.htmlCim, k.datum, k.cim, cmap);
                                if (ir(db, rowId, e, null, koteg, cmap)) {
                                    r[0]++;
                                }
                            } catch (Tartalom.VeglegesHiba v) {
                                String st = "HIBA: " + v.getMessage();
                                if (ir(db, rowId, null, st.length() > 200 ? st.substring(0, 200) : st, koteg, cmap)) {
                                    r[1]++;
                                    nap.add(most + " | ❌ HIBA (köteg) | " + NaploFajl.mezo(v.getMessage()) + " | " + NaploFajl.mezo(k.forras)
                                            + " | " + NaploFajl.mezo(k.cim) + " | " + k.url);
                                }
                            }
                        } else if ("errored".equals(t.tipus) && "invalid_request_error".equals(t.hibaTipus)) {
                            if (Tartalom.claudeParamHiba(t.hibaUzenet)) {
                                // ez a modell nem fogadja a gondolkodás kikapcsolását: legközelebb nélküle, a cikk vissza a sorba
                                extraNelkulJelol(sp, modell);
                                if (ir(db, rowId, null, "", koteg, cmap)) {
                                    r[2]++;
                                }
                            } else {
                                String st = "HIBA: AI-kérés hibás: " + t.hibaUzenet;
                                if (ir(db, rowId, null, st.length() > 200 ? st.substring(0, 200) : st, koteg, cmap)) {
                                    r[1]++;
                                    nap.add(most + " | ❌ HIBA (köteg) | AI-kérés hibás: " + NaploFajl.mezo(t.hibaUzenet) + " | "
                                            + NaploFajl.mezo(k.forras) + " | " + NaploFajl.mezo(k.cim) + " | " + k.url);
                                }
                            }
                        } else {
                            // errored (túlterhelés, belső hiba) / canceled / expired: vissza a sorba
                            if (ir(db, rowId, null, "", koteg, cmap)) {
                                r[2]++;
                            }
                        }
                    }
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
                naplo.addAll(nap);
                return r;
            } catch (SQLiteDatabaseLockedException x) {
                if (prob >= 7) {
                    throw x;
                }
                Thread.sleep(2000);
            }
        }
    }

    /**
     * Beírás egy kötegben lévő cikkbe (csak ha még „KÖTEG: …” jelölésű – közben nem törölték, nem dolgozták fel).
     * e != null: kész tartalom · hibaStatus = "HIBA: …": hibás · hibaStatus = "": vissza a sorba.
     */
    static boolean ir(SQLiteDatabase db, long id, Tartalom.Eredmeny e, String hibaStatus, String koteg, Map<String, String> cmap) {
        String[] arg = {String.valueOf(id)};
        Cursor c = db.rawQuery("SELECT COALESCE(custom_tags, ''), COALESCE(ai_status, '') FROM bookmarks WHERE id = ?", arg);
        String ct;
        String st0;
        try {
            if (!c.moveToFirst()) {
                return false;
            }
            ct = c.getString(0);
            st0 = c.getString(1);
        } finally {
            c.close();
        }
        if (!koteg.equals(st0)) {
            return false;                                       // közben törölték / kézzel visszatették / másik köteg
        }
        String ido = Gyujto.most("yyyy-MM-dd HH:mm:ss");
        SQLiteStatement st;
        if (e != null) {
            st = db.compileStatement(TartalomSzolgaltatas.Motor.OK_SQL);
            st.bindString(1, e.kategoria);
            st.bindString(2, Tartalom.mergeTags(ct, e.cimkek, cmap));
            st.bindString(3, e.osszefoglalo);
            st.bindString(4, e.pubDatum);
            st.bindString(5, e.eredetiCim);
            st.bindString(6, ido);
            st.bindString(7, ido);
            st.bindLong(8, id);
        } else {
            st = db.compileStatement("UPDATE bookmarks SET ai_status = ?, ai_date = ? WHERE id = ?");
            st.bindString(1, hibaStatus);
            st.bindString(2, hibaStatus.isEmpty() ? "" : ido);
            st.bindLong(3, id);
        }
        try {
            st.executeUpdateDelete();
        } finally {
            st.close();
        }
        if (e != null) {
            Kategoria.aiBeir(db, id, e.katok);                  // v1.22: a zárt listáról
        }
        return true;
    }

    /** A köteg minden még jelölt cikke vissza a sorba (a köteg eltűnt, vagy eredmény nélkül maradt). */
    static long visszaStatusz(SQLiteDatabase db, String koteg) {
        SQLiteStatement st = db.compileStatement("UPDATE bookmarks SET ai_status = '', ai_date = '' WHERE ai_status = ?");
        try {
            st.bindString(1, koteg);
            return st.executeUpdateDelete();
        } finally {
            st.close();
        }
    }

    static long visszaMind(Context ctx, Map<String, Object> k) {
        String path = s(k.get("path"));
        if (path.isEmpty() || !new File(path).isFile()) {
            return 0;
        }
        SQLiteDatabase db = SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
        try {
            TartalomSzolgaltatas.pragma(db, "PRAGMA journal_mode=DELETE");
            return visszaStatusz(db, "KÖTEG: " + s(k.get("id")));
        } finally {
            try {
                db.close();
            } catch (Exception ignored) {
                // nem végzetes
            }
        }
    }

    /** Az app 📝 fülének (a „koteg” esemény is ezt küldi). */
    static JSObject allapotJs(Context ctx) {
        return TartalomSzolgaltatas.allapot(ctx);
    }
}
