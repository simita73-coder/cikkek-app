package __PACKAGE__;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDatabaseLockedException;
import android.database.sqlite.SQLiteStatement;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ForegroundInfo;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.getcapacitor.JSObject;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * ═══════════════════════════════════════════════════════════════════════════════
 * Cikkek – a HÍR-RADAR GYŰJTŐ háttérmunkája (v1.5).
 *
 * WorkManager-munka: akkor is lefut, ha az app be van zárva (a telefon akkumulátorkímélője késleltetheti).
 *   • időzített:  N óránként (alap 2), az első kör a következő „kerek” időpontban (pl. páros órában);
 *   • kézi:       ⚙️ 📡 Gyűjtés → „Lekérés most”.
 * Csak internetkapcsolat mellett indul. Egyszerre csak egy kör futhat.
 *
 * A kör a Gyujto.futtat() (a mag), a cikkeket ez az osztály írja a hr.db-be: forrásonként egy rövid tranzakció
 * (INSERT OR IGNORE – ami már megvan vagy a „látott” listán van, kimarad) + egy sor a fetch_log táblába.
 * A végén: összesítés a beállításokba (az app ⚙️ 📡 fülének), értesítés, és jelzés az appnak, ha épp nyitva van.
 * A beállításokat (be/ki, gyakoriság, útvonalak) az app adja át: CikkPlugin.gyujtoBeallit.
 * ═══════════════════════════════════════════════════════════════════════════════
 */
public class GyujtoWorker extends Worker {

    static final String PREFS = "cikkek_gyujto";
    static final String MUNKA_IDOZITETT = "gyujtes_idozitett";     // v1.5–1.6.1 periodikus munka (csúszott) – lemondva
    static final String MUNKA_ORSZEM = "gyujtes_orszem";           // v1.6.2: óránkénti őrszem (kimaradt kör pótlása)
    static final long ORSZEM_TURES_MS = 20L * 60 * 1000;           // ennyi késés után pótol
    static final String MUNKA_MOST = "gyujtes_most";
    static final String CSATORNA = "gyujtes";
    static final int ERTESITES_ID = 7701;
    /** A WorkManager egy munkát legfeljebb 10 percig enged: 8,5 perc után a kör rendben lezárul. */
    static final long IDOKERET_MS = (8L * 60 + 30) * 1000;
    static final int ELOZMENY_MAX = 40;

    static final AtomicBoolean FUT = new AtomicBoolean(false);
    static volatile boolean leallit = false;

    public GyujtoWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context ctx = getApplicationContext();
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String indok = getInputData().getString("indok");
        if (indok == null) {
            indok = "idozitett";
        }
        if (!"kezi".equals(indok) && !sp.getBoolean("be", false)) {
            return Result.success();
        }
        if ("orszem".equals(indok)) {
            // v1.6.2: őrszem – ha az ébresztő valamiért nem szólt (a kör kimaradt), most pótolja; különben csak
            // ellenőrzi, hogy a következő ébresztő be van-e állítva
            if (potlasKell(sp)) {
                kimaradtNaplo(ctx, sp, "az őrszem (óránkénti háttérmunka)");     // v1.11: miért maradt ki
                indok = "potlas";
            } else {
                utemez(ctx, false);
                return Result.success();
            }
        }
        if (!FUT.compareAndSet(false, true)) {
            return Result.success();                       // már fut egy kör
        }
        leallit = false;
        try {
            korFuttat(ctx, sp, indok, this::isStopped);
        } catch (Exception e) {
            sp.edit().putBoolean("fut", false).putString("allapot", "❌ " + Gyujto.rovid(e)).apply();
        } finally {
            FUT.set(false);
        }
        return Result.success();
    }

    // ── v1.11: a kimaradt körök felderítése és naplózása ─────────────────────────

    interface Leallito {
        boolean leallitva();
    }

    /** Kimaradt-e a legutóbbi esedékes kör (20 percnél többet késik, és azóta nem indult kör). */
    static boolean potlasKell(SharedPreferences sp) {
        long kov = sp.getLong("kovetkezo", 0);
        return sp.getBoolean("be", false) && kov > 0 && System.currentTimeMillis() > kov + ORSZEM_TURES_MS
                && sp.getLong("kezdet", 0) < kov - 60_000L && !FUT.get();
    }

    /** Egy szabad sor a gyűjtési naplóba (Naplok/gyujtes_ÉÉÉÉ-HH.txt). */
    static void naploSor(Context ctx, SharedPreferences sp, String szoveg) {
        try {
            long t = System.currentTimeMillis();
            NaploFajl.ir(NaploFajl.mappa(sp.getString("hrPath", "")), "gyujtes", t, NaploFajl.GYUJTES_FEJLEC,
                    NaploFajl.ido(t, "yyyy-MM-dd HH:mm:ss") + " | " + szoveg);
        } catch (Exception ignored) {
            // a napló nem állíthatja meg a gyűjtést
        }
    }

    /** Miért maradt ki: szólt-e az ébresztő, és ha igen, miért nem indult a kör. */
    static String kimaradtOk(SharedPreferences sp, long kov) {
        long szolt = sp.getLong("riasztasSzolt", 0);
        if (szolt >= kov - 60_000L) {
            String h = sp.getString("riasztasHiba", "");
            return "az ébresztő szólt (" + NaploFajl.ido(szolt, "HH:mm:ss") + "), de a gyűjtés nem indult el"
                    + (h.isEmpty() ? " (a rendszer visszatartotta a háttérmunkát)" : ": " + h);
        }
        return "az ébresztő nem szólt (a rendszer nem engedte felébredni az appot – energiakezelés?)";
    }

    /** v1.11: a kimaradt kör(ök) sora a naplóba + az appnak (⚙️ 📡). Egy kimaradáshoz csak egyszer ír. */
    static void kimaradtNaplo(Context ctx, SharedPreferences sp, String honnan) {
        long kov = sp.getLong("kovetkezo", 0);
        if (kov <= 0 || sp.getLong("kimaradtNaplozva", 0) == kov) {
            return;
        }
        long most = System.currentTimeMillis();
        long lepes = Math.max(1, Math.min(12, sp.getInt("orak", 2))) * 3_600_000L;
        StringBuilder idok = new StringBuilder();
        int db = 0;
        for (long t = kov; t <= most && db < 12; t += lepes, db++) {
            idok.append(db == 0 ? "" : ", ").append(NaploFajl.ido(t, "HH:mm"));
        }
        String szoveg = "⚠️ KIMARADT " + db + " KÖR (" + idok + ") – ok: " + kimaradtOk(sp, kov) + " – pótlás most: " + honnan;
        naploSor(ctx, sp, szoveg);
        sp.edit().putLong("kimaradtNaplozva", kov)
                .putString("kimaradt", NaploFajl.ido(most, "MM-dd HH:mm") + " · " + db + " kör (" + idok + ") · " + kimaradtOk(sp, kov))
                .putLong("kimaradtIdo", most).apply();
    }

    // ── egy kör ──────────────────────────────────────────────────────────────────

    /** Egy gyűjtő kör (a WorkManager-munkából vagy – v1.11 – az előtér-szolgáltatásból). FUT-ot a hívó kezeli. */
    static void korFuttat(Context ctx, SharedPreferences sp, String indok, Leallito kulso) throws Exception {
        final long t0 = System.currentTimeMillis();
        sp.edit().putBoolean("fut", true).putLong("kezdet", t0).putString("allapot", "Indul…").apply();
        JSObject k = new JSObject();
        k.put("indok", indok);
        CikkPlugin.gyujtesEsemeny("kezd", k);

        String hrPath = sp.getString("hrPath", "");
        String feedsPath = sp.getString("feedsPath", "");
        Gyujto.Osszesito o;
        String hiba = "";
        final boolean[] idokorlat = {false};
        File ff = new File(feedsPath);
        File hf = new File(hrPath);
        if (!ff.isFile()) {
            o = new Gyujto.Osszesito();
            o.kezdet = t0;
            o.veg = System.currentTimeMillis();
            hiba = "Nincs forráslista: " + feedsPath;
        } else if (!hf.isFile()) {
            o = new Gyujto.Osszesito();
            o.kezdet = t0;
            o.veg = System.currentTimeMillis();
            hiba = "Nincs hr.db: " + hrPath;
        } else {
            List<Gyujto.Forras> lista = Gyujto.beolvas(olvas(ff));
            File af = new File(hf.getParentFile(), "domain_alias.txt");      // v1.12: domain-álnevek
            try {
                Gyujto.aliasBetolt(af.isFile() ? olvas(af) : null);
            } catch (Exception ignored) {
                Gyujto.aliasBetolt(null);
            }
            SQLiteDatabase db = SQLiteDatabase.openDatabase(hrPath, null,
                    SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
            try {
                pragma(db, "PRAGMA journal_mode=DELETE");      // Mega-mappa: ne maradjon -wal/-shm fájl
                db.execSQL("CREATE TABLE IF NOT EXISTS fetch_log (id INTEGER PRIMARY KEY AUTOINCREMENT, timestamp TEXT, feed_name TEXT, count INTEGER)");
                final String addDate = Gyujto.most("yyyy-MM-dd HH:mm");
                // v1.21: az új cikkek rögtön kategóriát is kapnak (kulcsszavakkal, AI nélkül)
                final Kategoria.Motor kat = Kategoria.vanOszlop(db) ? Kategoria.motor(new File(hf.getParentFile(), Kategoria.FAJL)) : null;
                o = Gyujto.futtat(lista, (nev, cikkek) -> mentProbal(db, nev, cikkek, addDate, kat), new Gyujto.Figyelo() {
                    @Override
                    public void halad(int i, int n, String nev) {
                        sp.edit().putString("allapot", i + "/" + n + " · " + nev).apply();
                        JSObject h = new JSObject();
                        h.put("i", i);
                        h.put("n", n);
                        h.put("nev", nev);
                        CikkPlugin.gyujtesEsemeny("halad", h);
                    }

                    @Override
                    public boolean leallitva() {
                        if (System.currentTimeMillis() - t0 > IDOKERET_MS) {
                            idokorlat[0] = true;
                            return true;
                        }
                        return leallit || kulso.leallitva();
                    }
                });
            } finally {
                db.close();
            }
        }

        JSONObject s = osszesito(o, indok, hiba, idokorlat[0]);
        JSONArray el;
        try {
            el = new JSONArray(sp.getString("elozmeny", "[]"));
        } catch (Exception e) {
            el = new JSONArray();
        }
        JSONObject rovid = new JSONObject();
        for (String key : new String[] {"kezdet", "ms", "uj", "talalt", "forrasok", "hibas", "bajt", "indok", "hiba", "leallitva"}) {
            rovid.put(key, s.opt(key));
        }
        JSONArray uj = new JSONArray();
        uj.put(rovid);
        for (int i = 0; i < el.length() && uj.length() < ELOZMENY_MAX; i++) {
            uj.put(el.get(i));
        }
        SharedPreferences.Editor ed = sp.edit()
                .putBoolean("fut", false)
                .putString("allapot", "")
                .putString("utolso", s.toString())
                .putString("elozmeny", uj.toString());
        ed.apply();
        if (sp.getBoolean("be", false) && !"kezi".equals(indok)) {
            utemez(ctx, false);                            // v1.6.2: a következő kerek időpont (nem csúszik)
        }
        try {
            // v1.6.2: Naplok/gyujtes_ÉÉÉÉ-HH.txt – a kör sora, új napon előbb az előző nap összesítője
            String allapot = NaploFajl.gyujtesKor(NaploFajl.mappa(hrPath), sp.getString("naploAllapot", ""),
                    o, indok, hiba, idokorlat[0]);
            sp.edit().putString("naploAllapot", allapot).apply();
        } catch (Exception ignored) {
            // a napló nem állíthatja meg a gyűjtést
        }

        if (sp.getBoolean("ertesites", true)) {
            ertesit(ctx, ("potlas".equals(indok) ? "⚠️ Pótolt kör · " : "") + ertesitesCim(o, hiba), ertesitesSzoveg(o, hiba, idokorlat[0]));
        }
        JSObject v = new JSObject();
        v.put("osszesito", s.toString());
        CikkPlugin.gyujtesEsemeny("vege", v);
    }

    /** Ha az app épp ír a hr.db-be (zárolás), legfeljebb 6-szor újrapróbálja 2 mp-enként. */
    private static int mentProbal(SQLiteDatabase db, String nev, List<Gyujto.Cikk> cikkek, String addDate, Kategoria.Motor kat) throws Exception {
        for (int prob = 0; ; prob++) {
            try {
                return ment(db, nev, cikkek, addDate, kat);
            } catch (SQLiteDatabaseLockedException e) {
                if (prob >= 5) {
                    throw e;
                }
                Thread.sleep(2000);
            }
        }
    }

    /** Egy forrás cikkei egy tranzakcióban + a fetch_log sora. Visszaadja az új cikkek számát. */
    private static int ment(SQLiteDatabase db, String nev, List<Gyujto.Cikk> cikkek, String addDate, Kategoria.Motor kat) {
        int uj = 0;
        String most = Gyujto.most("yyyy-MM-dd HH:mm:ss");
        db.beginTransaction();
        try {
            if (!cikkek.isEmpty()) {
                SQLiteStatement st = db.compileStatement(
                        "INSERT OR IGNORE INTO bookmarks (uid, url, title, source, domain, add_date, pub_date, origin, updated_at" + (kat == null ? "" : ", kat, kat_ki") + ") "
                        + "SELECT ?, ?, ?, ?, ?, ?, ?, 'hr', ?" + (kat == null ? "" : ", ?, ?") + " WHERE NOT EXISTS (SELECT 1 FROM latott WHERE uid = ?)");
                try {
                    for (Gyujto.Cikk c : cikkek) {
                        String url = Gyujto.alias(c.url);           // v1.12: domain-álnév (pl. borsonline.origo.hu → www.borsonline.hu)
                        String uid = Gyujto.uid(url);
                        st.clearBindings();
                        st.bindString(1, uid);
                        st.bindString(2, url);
                        st.bindString(3, c.cim);
                        st.bindString(4, c.rovat == null ? "" : c.rovat);
                        st.bindString(5, Gyujto.domain(url));
                        st.bindString(6, addDate);
                        st.bindString(7, c.pubDatum);
                        st.bindString(8, most);
                        if (kat != null) {
                            String[] k = Kategoria.egy(kat, c.cim, "", c.rovat, url);
                            st.bindString(9, k[0]);
                            st.bindString(10, k[1]);
                        }
                        st.bindString(kat == null ? 9 : 11, uid);
                        uj += st.executeUpdateDelete();
                    }
                } finally {
                    st.close();
                }
            }
            SQLiteStatement lg = db.compileStatement("INSERT INTO fetch_log (timestamp, feed_name, count) VALUES (?, ?, ?)");
            try {
                lg.bindString(1, addDate);
                lg.bindString(2, nev);
                lg.bindLong(3, uj);
                lg.executeInsert();
            } finally {
                lg.close();
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return uj;
    }

    private static void pragma(SQLiteDatabase db, String sql) {
        try {
            Cursor c = db.rawQuery(sql, null);
            c.moveToFirst();
            c.close();
        } catch (Exception ignored) {
            // nem végzetes
        }
    }

    private static String olvas(File f) throws Exception {
        InputStream in = new FileInputStream(f);
        try {
            return new String(Gyujto.beolvasMind(in), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }

    private static JSONObject osszesito(Gyujto.Osszesito o, String indok, String hiba, boolean idokorlat) throws Exception {
        JSONObject s = new JSONObject();
        s.put("kezdet", o.kezdet);
        s.put("veg", o.veg);
        s.put("ms", o.veg - o.kezdet);
        s.put("uj", o.uj);
        s.put("talalt", o.talalt);
        s.put("forrasok", o.forrasok);
        s.put("hibas", o.hibas);
        s.put("bajt", o.bajt);
        s.put("indok", indok);
        s.put("hiba", hiba);
        s.put("leallitva", o.leallitva && !idokorlat);
        s.put("idokorlat", idokorlat);
        JSONArray r = new JSONArray();
        for (Gyujto.ForrasEredmeny e : o.reszlet) {
            JSONObject x = new JSONObject();
            x.put("n", e.nev);
            x.put("h", e.http);
            x.put("m", e.mod);
            x.put("t", e.talalt);
            x.put("u", e.uj);
            x.put("b", e.bajt);
            x.put("ms", e.ms);
            x.put("e", e.hiba);
            r.put(x);
        }
        s.put("reszlet", r);
        return s;
    }

    // ── értesítés ────────────────────────────────────────────────────────────────

    static String mb(long b) {
        return String.format(Locale.ROOT, "%.1f MB", b / 1048576.0).replace('.', ',');
    }

    private static String ertesitesCim(Gyujto.Osszesito o, String hiba) {
        if (!hiba.isEmpty()) {
            return "📡 Hír-gyűjtés: hiba";
        }
        return o.uj > 0 ? "📡 " + o.uj + " új cikk" : "📡 Nincs új cikk";
    }

    private static String ertesitesSzoveg(Gyujto.Osszesito o, String hiba, boolean idokorlat) {
        if (!hiba.isEmpty()) {
            return hiba;
        }
        long mp = (o.veg - o.kezdet) / 1000;
        String ido = mp >= 60 ? (mp / 60) + " p " + (mp % 60) + " mp" : mp + " mp";
        return o.forrasok + " forrás · " + (o.hibas > 0 ? o.hibas + " hibás · " : "") + mb(o.bajt) + " · " + ido
                + (o.leallitva ? (idokorlat ? " · időkorlát miatt lezárva" : " · leállítva") : "");
    }

    static void ertesit(Context ctx, String cim, String szoveg) {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26 && nm != null) {
                NotificationChannel ch = new NotificationChannel(CSATORNA, "Hír-gyűjtés", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("A Hír-Radar gyűjtés eredménye (hang nélkül)");
                nm.createNotificationChannel(ch);
            }
            NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CSATORNA)
                    .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                    .setContentTitle(cim)
                    .setContentText(szoveg)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(szoveg))
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true);
            Intent i = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
            if (i != null) {
                b.setContentIntent(PendingIntent.getActivity(ctx, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            }
            NotificationManagerCompat.from(ctx).notify(ERTESITES_ID, b.build());
        } catch (SecurityException ignored) {
            // nincs értesítési engedély
        }
    }

    // ── ütemezés ─────────────────────────────────────────────────────────────────

    /** A következő „kerek” időpont: a nap kezdetétől számított N órás határ (N = 2: páros órák). */
    static long kovetkezoIdopont(long most, int orak) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(most);
        int h = c.get(Calendar.HOUR_OF_DAY);
        int kov = (h / orak + 1) * orak;
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (kov >= 24) {
            c.set(Calendar.HOUR_OF_DAY, 0);
            c.add(Calendar.DAY_OF_MONTH, 1);
        } else {
            c.set(Calendar.HOUR_OF_DAY, kov);
        }
        return c.getTimeInMillis();
    }

    static Constraints halozattal() {
        return new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
    }

    /**
     * Az időzítés beállítása (v1.6.2): pontos Android-ébresztő a következő kerek időpontra (GyujtoRiaszto),
     * plusz egy óránkénti őrszem, amely a kimaradt kört pótolja. A régi periodikus munkát lemondja.
     * ujra: a beállítás változott (most már mindig az aktuális beállítás szerint állít; megmaradt a hívók miatt).
     */
    static long utemez(Context ctx, boolean ujra) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        WorkManager wm = WorkManager.getInstance(ctx);
        wm.cancelUniqueWork(MUNKA_IDOZITETT);               // a régi (csúszó) periodikus munka
        if (!sp.getBoolean("be", false)) {
            GyujtoRiaszto.torol(ctx);
            wm.cancelUniqueWork(MUNKA_ORSZEM);
            sp.edit().remove("kovetkezo").apply();
            return 0;
        }
        int orak = Math.max(1, Math.min(12, sp.getInt("orak", 2)));
        // 5 perc ráhagyás: ha az ébresztő egy hajszállal korábban szól, ne ugyanarra az időpontra állítson újra
        long kov = kovetkezoIdopont(System.currentTimeMillis() + 5 * 60_000L, orak);
        boolean pontos = GyujtoRiaszto.beallit(ctx, kov);
        sp.edit().putLong("kovetkezo", kov).putBoolean("pontos", pontos).apply();
        PeriodicWorkRequest orszem = new PeriodicWorkRequest.Builder(GyujtoWorker.class, 1, TimeUnit.HOURS)
                .setConstraints(halozattal())
                .setInputData(new Data.Builder().putString("indok", "orszem").build())
                .build();
        wm.enqueueUniquePeriodicWork(MUNKA_ORSZEM, ExistingPeriodicWorkPolicy.KEEP, orszem);
        return kov;
    }

    /** Régebbi Androidon (12 alatt) a sürgős munka előtér-értesítést kér. */
    @NonNull
    @Override
    public ForegroundInfo getForegroundInfo() {
        Context ctx = getApplicationContext();
        csatorna(ctx);
        android.app.Notification n = new NotificationCompat.Builder(ctx, CSATORNA)
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle("📡 Hír-gyűjtés…")
                .setOngoing(true)
                .build();
        return new ForegroundInfo(ERTESITES_ID + 1, n);
    }

    static void csatorna(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            NotificationChannel ch = new NotificationChannel(CSATORNA, "Hír-gyűjtés", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("A háttér-gyűjtés eredménye (hang nélkül)");
            nm.createNotificationChannel(ch);
        }
    }

    /** „Lekérés most”: egyszeri kör, amint van internet. */
    static void most(Context ctx) {
        OneTimeWorkRequest req = new OneTimeWorkRequest.Builder(GyujtoWorker.class)
                .setConstraints(halozattal())
                .setInputData(new Data.Builder().putString("indok", "kezi").build())
                .build();
        WorkManager.getInstance(ctx).enqueueUniqueWork(MUNKA_MOST, ExistingWorkPolicy.KEEP, req);
    }
}
