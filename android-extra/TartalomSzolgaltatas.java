package __PACKAGE__;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDatabaseLockedException;
import android.database.sqlite.SQLiteStatement;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.getcapacitor.JSObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * ═══════════════════════════════════════════════════════════════════════════════
 * Cikkek – a TARTALOMÍRÁS futtatója (v1.6): előtér-szolgáltatás állandó értesítéssel.
 *
 * Kézzel indul (⚙️ 📝 Tartalom → ▶ Indítás), és addig fut, amíg:
 *   • el nem fogynak a feldolgozandó cikkek,  • el nem éri a napi keretet (alap 3000 cikk),
 *   • le nem állítod (app vagy értesítés: ⏹),  • végleges AI-hiba nem jön (kulcs, egyenleg, napi keret),
 *   • 10 átmeneti AI-hiba nem jön egymás után.
 * Zárolt képernyővel is fut (előtér-szolgáltatás + részleges ébrenléti zár); szünet: ⏸.
 *
 * Felépítés (mint az asztali RadarEngine): N munkás szál (alap 2) letölt + AI-t hív (Tartalom.feldolgoz),
 * az eredményt EGYETLEN vezérlő szál írja az adatbázisba (rövid tranzakció cikkenként).
 * A sor (Tartalom.Sor): a témák találatai → az eldöntetlenek véletlen sorrendben → a már eldöntöttek.
 * Félóránként átveszi a közben gyűjtött új cikkeket (azok kerülnek sorra elsőként).
 *
 * Melyik cikkek: hr.db – amelyiknek még nincs AI-állapota (ai_status üres);
 *                bm.db – amelyiknek nincs összefoglalója (note üres), és nem HIBA.
 * Írás: csak az ÜRES mezőket tölti ki (kategória, összefoglaló, dátum, eredeti cím); a címkéidhez hozzáad.
 * ═══════════════════════════════════════════════════════════════════════════════
 */
public class TartalomSzolgaltatas extends Service {

    static final String PREFS = "cikkek_tartalom";
    static final String CSATORNA = "tartalom";
    static final int ERT_FUT = 7711;
    static final int ERT_VEGE = 7712;
    static final String M_INDIT = "cikkek.tartalom.INDIT";
    static final String M_SZUNET = "cikkek.tartalom.SZUNET";
    static final String M_TOVABB = "cikkek.tartalom.TOVABB";
    static final String M_LEALLIT = "cikkek.tartalom.LEALLIT";

    static final int NAPLO_MAX = 40;
    static final int ELOZMENY_MAX = 20;
    static long UJ_CIKKEK_MS = 30L * 60 * 1000;              // (a gépi tesztben rövidebb)
    /** Csak a gépi teszthez: hamis hálózat (a valódi helyett). */
    static Tartalom.Halozat tesztHalozat;

    /**
     * hr.db: még nincs AI-állapota · bm.db / hb.db: nincs összefoglalója, nem hibás és nincs kötegben.
     * (v1.7: a kötegbe küldött cikkek „KÖTEG: …” állapotot kapnak, amíg az eredmény meg nem jön.)
     */
    static final String HR_FELT = "(ai_status = '' OR ai_status IS NULL) AND COALESCE(url, '') <> ''";
    static final String BM_FELT = "TRIM(COALESCE(note, '')) = '' AND COALESCE(ai_status, '') NOT LIKE 'HIBA%' "
            + "AND COALESCE(ai_status, '') NOT LIKE 'KÖTEG%' AND COALESCE(url, '') <> ''";

    static String feltetel(String cel) {
        return "hr".equals(cel) ? HR_FELT : BM_FELT;
    }

    static String celFajlNev(String cel) {
        return "bm".equals(cel) ? "bm.db" : "hb".equals(cel) ? "hb.db" : "hr.db";
    }

    static volatile Motor motor;

    static final String TARTALOM_FEJLEC = "# Cikkek – AI-tartalomírás naplója (havonta új fájl)\n"
            + "# ==== INDUL / VÉGE ==== sorok: a futások; közöttük soronként egy hibás cikk:\n"
            + "# idő | ❌ HIBA (a cikk HIBA jelölést kapott) vagy ⚠️ AI-hiba (a cikk a sorban maradt) | ok | forrás | cím | webcím\n";

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent == null ? null : intent.getAction();
        Motor m = motor;
        if (M_INDIT.equals(a)) {
            eloterbe(this, "📝 Tartalomírás indul…", "A sor összeállítása…", false);
            if (m == null || !m.isAlive()) {
                Motor uj = new Motor(this);
                motor = uj;
                uj.start();
            }
        } else if (M_SZUNET.equals(a) || M_TOVABB.equals(a)) {
            if (m != null) {
                m.szunet(M_SZUNET.equals(a));
            }
        } else if (M_LEALLIT.equals(a)) {
            if (m != null && m.isAlive()) {
                m.leallit("⏹ Leállítva");
            } else {
                stopSelf();
            }
        } else if (m == null || !m.isAlive()) {
            stopSelf();                                    // a rendszer indította újra: nincs mit folytatni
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

    // ══════════════════════════════════════════════════════════════════════════
    // Számlálók (napi és összes) – a motor és a 🧪 próba is ide ír
    // ══════════════════════════════════════════════════════════════════════════

    static final class Stat {
        static String nap = "";
        static long napDb;
        static long napHibas;
        static long napBe;
        static long napKi;
        static long napMikro;
        static long osszDb;
        static long osszHibas;
        static long osszBe;
        static long osszKi;
        static long osszMikro;
        static String kotegNap = "";         // v1.7: a kötegbe ma elküldött cikkek (a kötegelt napi kerethez)
        static long kotegNapDb;
        static boolean betoltve;

        static synchronized void betolt(SharedPreferences sp) {
            if (betoltve) {
                return;
            }
            nap = sp.getString("nap", "");
            napDb = sp.getLong("napDb", 0);
            napHibas = sp.getLong("napHibas", 0);
            napBe = sp.getLong("napBe", 0);
            napKi = sp.getLong("napKi", 0);
            napMikro = sp.getLong("napMikro", 0);
            osszDb = sp.getLong("osszDb", 0);
            osszHibas = sp.getLong("osszHibas", 0);
            osszBe = sp.getLong("osszBe", 0);
            osszKi = sp.getLong("osszKi", 0);
            osszMikro = sp.getLong("osszMikro", 0);
            kotegNap = sp.getString("kotegNap", "");
            kotegNapDb = sp.getLong("kotegNapDb", 0);
            betoltve = true;
            napEllenoriz();
        }

        /** Új nap: a napi számlálók nulláról indulnak. */
        static synchronized void napEllenoriz() {
            String ma = Gyujto.most("yyyy-MM-dd");
            if (!ma.equals(nap)) {
                nap = ma;
                napDb = 0;
                napHibas = 0;
                napBe = 0;
                napKi = 0;
                napMikro = 0;
            }
            if (!ma.equals(kotegNap)) {
                kotegNap = ma;
                kotegNapDb = 0;
            }
        }

        /** v1.7: a kötegbe elküldött cikkek (a kötegelt napi kerethez). */
        static synchronized void kotegKuldve(long db) {
            napEllenoriz();
            kotegNapDb += db;
        }

        static synchronized long kotegNapDb() {
            napEllenoriz();
            return kotegNapDb;
        }

        /** v1.7: a kötegek eredménye és a kötegelt előkészítés hibái: költség és összesen – a napi (sima) keretbe nem számít. */
        static synchronized void kotegbol(long db, long hibas, long be, long ki, long mikro) {
            napEllenoriz();
            napBe += be;
            napKi += ki;
            napMikro += mikro;
            osszDb += db;
            osszHibas += hibas;
            osszBe += be;
            osszKi += ki;
            osszMikro += mikro;
        }

        static synchronized void hozzaad(int db, int hibas, long be, long ki, long mikro) {
            napEllenoriz();
            napDb += db;
            napHibas += hibas;
            napBe += be;
            napKi += ki;
            napMikro += mikro;
            osszDb += db;
            osszHibas += hibas;
            osszBe += be;
            osszKi += ki;
            osszMikro += mikro;
        }

        static synchronized long napDb() {
            napEllenoriz();
            return napDb;
        }

        static synchronized void ment(SharedPreferences sp) {
            sp.edit().putString("nap", nap).putLong("napDb", napDb).putLong("napHibas", napHibas)
                    .putLong("napBe", napBe).putLong("napKi", napKi).putLong("napMikro", napMikro)
                    .putLong("osszDb", osszDb).putLong("osszHibas", osszHibas).putLong("osszBe", osszBe)
                    .putLong("osszKi", osszKi).putLong("osszMikro", osszMikro)
                    .putString("kotegNap", kotegNap).putLong("kotegNapDb", kotegNapDb).apply();
        }

        static synchronized void ide(JSObject r) {
            napEllenoriz();
            r.put("nap", nap);
            r.put("napDb", napDb);
            r.put("napHibas", napHibas);
            r.put("napBe", napBe);
            r.put("napKi", napKi);
            r.put("napMikro", napMikro);
            r.put("osszDb", osszDb);
            r.put("osszHibas", osszHibas);
            r.put("osszBe", osszBe);
            r.put("osszKi", osszKi);
            r.put("osszMikro", osszMikro);
            r.put("kotegNapDb", kotegNapDb);
        }
    }

    static SharedPreferences prefs(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Stat.betolt(sp);
        return sp;
    }

    /** Az app 📝 fülének: beállítások, számlálók, a futás állapota, legutóbbi cikkek, előzmények. */
    static JSObject allapot(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        JSObject r = new JSObject();
        Motor m = motor;
        boolean fut = m != null && m.isAlive();
        r.put("fut", fut);
        r.put("szunet", fut && m.szunetel);
        r.put("netVar", fut && m.netVar);
        r.put("allapot", fut ? m.allapotSzoveg() : "");
        r.put("most", fut ? m.mostSzoveg() : "");
        r.put("mostHelyek", fut ? m.mostHelyek() : "");
        r.put("futSzal", fut ? m.most.length : 0);   // v1.6.2: ennyi sornyi helyet foglal le a fül (fix méretű keret)
        r.put("futKesz", fut ? m.futKesz : 0);
        r.put("futHibas", fut ? m.futHibas : 0);
        r.put("futMikro", fut ? m.futMikro : 0);
        r.put("futCel", fut ? m.cel : "");
        r.put("marad", fut && m.sor != null ? m.sor.marad() : -1);
        r.put("temabol", fut && m.sor != null ? m.sor.temabolMarad() : 0);
        r.put("kezdet", fut ? m.t0 : 0);
        r.put("ai", sp.getString("ai", "openai"));
        r.put("modell", sp.getString("modell", "gpt-4.1-mini"));
        r.put("napiKeret", sp.getInt("napiKeret", 3000));
        r.put("szalak", sp.getInt("szalak", 2));
        r.put("szovegKorlat", sp.getInt("szovegKorlat", 8000));
        r.put("temak", sp.getString("temak", ""));
        r.put("cel", sp.getString("cel", "hr"));
        r.put("arBe", (double) sp.getFloat("arBe", 0.4f));
        r.put("arKi", (double) sp.getFloat("arKi", 1.6f));
        JSObject k = new JSObject();
        for (String ai : new String[] {"openai", "gemini", "claude"}) {
            k.put(ai, maszk(sp.getString("kulcs_" + ai, "")));
        }
        r.put("kulcsok", k);
        r.put("naplo", sp.getString("naplo", "[]"));
        r.put("utolso", sp.getString("utolso", ""));
        r.put("elozmeny", sp.getString("elozmeny", "[]"));
        // v1.7: kötegelt mód
        r.put("kotegelt", sp.getBoolean("kotegelt", false));
        r.put("kotegMeret", sp.getInt("kotegMeret", 2000));
        r.put("kotegKeret", sp.getInt("kotegKeret", 10000));
        r.put("futKotegelt", fut && m.kotegelt);
        r.put("futElokeszitve", fut ? m.futElokeszitve : 0);
        r.put("futKuldve", fut ? m.futKuldve : 0);
        r.put("futNyitott", fut && m.nyitott != null ? m.nyitott.meret() : 0);
        r.put("kotegek", KotegWorker.kotegekJson(sp));
        r.put("kotegVar", KotegWorker.folyamatban(sp));
        r.put("kotegEllenorizve", sp.getLong("kotegEllenorizve", 0));
        Stat.ide(r);
        return r;
    }

    /** A kulcsból csak a vége látszik: „…abcd”. */
    static String maszk(String k) {
        if (k == null || k.isEmpty()) {
            return "";
        }
        return "…" + (k.length() > 4 ? k.substring(k.length() - 4) : "");
    }

    /** Hibaüzenet a kiváltó okkal együtt (pl. ExceptionInInitializerError ← IllegalArgumentException). */
    static String hibaSzoveg(Throwable e) {
        StringBuilder sb = new StringBuilder();
        for (Throwable t = e; t != null && sb.length() < 300; t = t.getCause()) {
            if (sb.length() > 0) {
                sb.append(" ← ");
            }
            sb.append(t.getClass().getSimpleName());
            if (t.getMessage() != null) {
                sb.append(": ").append(t.getMessage());
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return sb.length() > 300 ? sb.substring(0, 300) : sb.toString();
    }

    static String dollar(long mikro) {
        double d = mikro / 1e6;
        return ("$" + String.format(Locale.ROOT, d >= 10 ? "%.2f" : "%.3f", d)).replace('.', ',');
    }

    static String tartam(long ms) {
        long s = ms / 1000;
        if (s >= 3600) {
            return (s / 3600) + " ó " + (s % 3600 / 60) + " p";
        }
        return s >= 60 ? (s / 60) + " p " + (s % 60) + " mp" : s + " mp";
    }

    // ══════════════════════════════════════════════════════════════════════════
    // Értesítés
    // ══════════════════════════════════════════════════════════════════════════

    static void csatorna(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            NotificationChannel ch = new NotificationChannel(CSATORNA, "Tartalomírás", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Az AI-tartalomírás állapota (hang nélkül)");
            nm.createNotificationChannel(ch);
        }
    }

    static PendingIntent muvelet(Context ctx, String a, int kod) {
        Intent i = new Intent(ctx, TartalomSzolgaltatas.class);
        i.setAction(a);
        return PendingIntent.getService(ctx, kod, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static PendingIntent appNyit(Context ctx) {
        Intent i = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
        return i == null ? null : PendingIntent.getActivity(ctx, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static android.app.Notification futoErtesites(Context ctx, String cim, String szoveg, boolean szunet) {
        csatorna(ctx);
        NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CSATORNA)
                .setSmallIcon(android.R.drawable.ic_menu_edit)
                .setContentTitle(cim)
                .setContentText(szoveg)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(szoveg))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(0, szunet ? "▶ Tovább" : "⏸ Szünet", muvelet(ctx, szunet ? M_TOVABB : M_SZUNET, 1))
                .addAction(0, "⏹ Leállítás", muvelet(ctx, M_LEALLIT, 2));
        PendingIntent p = appNyit(ctx);
        if (p != null) {
            b.setContentIntent(p);
        }
        return b.build();
    }

    static void eloterbe(Service s, String cim, String szoveg, boolean szunet) {
        android.app.Notification n = futoErtesites(s, cim, szoveg, szunet);
        if (Build.VERSION.SDK_INT >= 34) {
            s.startForeground(ERT_FUT, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            s.startForeground(ERT_FUT, n);
        }
    }

    static void ertesitFrissit(Context ctx, String cim, String szoveg, boolean szunet) {
        try {
            NotificationManagerCompat.from(ctx).notify(ERT_FUT, futoErtesites(ctx, cim, szoveg, szunet));
        } catch (SecurityException ignored) {
            // nincs értesítési engedély
        }
    }

    static void vegeErtesites(Context ctx, String cim, String szoveg) {
        vegeErtesites(ctx, cim, szoveg, ERT_VEGE);
    }

    /** v1.7: más azonosítóval is (a kész köteg értesítése ne írja felül a futás végéét). */
    static void vegeErtesites(Context ctx, String cim, String szoveg, int ertId) {
        try {
            csatorna(ctx);
            NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CSATORNA)
                    .setSmallIcon(android.R.drawable.ic_menu_edit)
                    .setContentTitle(cim)
                    .setContentText(szoveg)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(szoveg))
                    .setAutoCancel(true);
            PendingIntent p = appNyit(ctx);
            if (p != null) {
                b.setContentIntent(p);
            }
            NotificationManagerCompat.from(ctx).notify(ertId, b.build());
        } catch (SecurityException ignored) {
            // nincs értesítési engedély
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    // Segédek: hálózat, címke-szótár, beállítás
    // ══════════════════════════════════════════════════════════════════════════

    /** A hálózat állapotát az Android mondja meg (a 8.8.8.8-as próba mobilneten félrevezethet). */
    static final class AndroidHalozat extends Tartalom.AlapHalozat {
        private final Context ctx;

        AndroidHalozat(Context ctx) {
            this.ctx = ctx.getApplicationContext();
        }

        @Override
        public boolean netOk() {
            try {
                ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm == null) {
                    return super.netOk();
                }
                Network n = cm.getActiveNetwork();
                if (n == null) {
                    return false;
                }
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            } catch (Exception e) {
                return super.netOk();
            }
        }
    }

    /** tag_case_map.json: a Cikkek mappából, ha ott van (a laptopos frissebb lehet), különben az app beépítettje. */
    static Map<String, String> cmapBetolt(Context ctx, String dbPath) {
        try {
            File f = new File(new File(dbPath).getParentFile(), "tag_case_map.json");
            if (f.isFile()) {
                InputStream in = new FileInputStream(f);
                try {
                    Map<String, String> m = Tartalom.cmapOlvas(new String(Gyujto.beolvasMind(in), StandardCharsets.UTF_8));
                    if (!m.isEmpty()) {
                        return m;
                    }
                } finally {
                    in.close();
                }
            }
        } catch (Exception ignored) {
            // a beépítettel megy tovább
        }
        try {
            InputStream in = ctx.getAssets().open("public/tag_case_map.json");
            try {
                return Tartalom.cmapOlvas(new String(Gyujto.beolvasMind(in), StandardCharsets.UTF_8));
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return new HashMap<>();
        }
    }

    static Tartalom.Beallitas beallitas(SharedPreferences sp) {
        Tartalom.Beallitas b = new Tartalom.Beallitas();
        b.ai = sp.getString("ai", "openai");
        b.modell = sp.getString("modell", "gpt-4.1-mini").trim();
        b.kulcs = sp.getString("kulcs_" + b.ai, "").trim();
        b.szovegKorlat = Math.max(1000, sp.getInt("szovegKorlat", 8000));
        katLista(sp);
        return b;
    }

    /** A kiíráshoz: a listáról választott kategóriák, vagy (lista nélkül) a régi szöveges. */
    static String katSzoveg(Tartalom.Eredmeny e) {
        String k = String.join(", ", Kategoria.szet(Kategoria.ervenyes(Kategoria.aktualis(), e.katok)));
        return k.isEmpty() ? e.kategoria : k;
    }

    /** v1.22: a kategória-lista (a hr.db mappájában) – a kérések és az eredmények ellenőrzése is ebből megy. */
    static void katLista(SharedPreferences sp) {
        String p = dbPath(sp, "hr");
        Kategoria.listaFajl(p.isEmpty() ? null : new java.io.File(new java.io.File(p).getParentFile(), Kategoria.FAJL));
    }

    static String dbPath(SharedPreferences sp, String cel) {
        return sp.getString("bm".equals(cel) ? "bmPath" : "hb".equals(cel) ? "hbPath" : "hrPath", "");
    }

    static void pragma(SQLiteDatabase db, String sql) {
        try {
            Cursor c = db.rawQuery(sql, null);
            c.moveToFirst();
            c.close();
        } catch (Exception ignored) {
            // nem végzetes
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    // A motor (vezérlő szál) és a munkások
    // ══════════════════════════════════════════════════════════════════════════

    static final class Eredm {
        final String tipus;          // ok | vegleges | ai | leallo | net | kihagy | veg | elokeszitve (v1.7)
        final long id;
        final String cim;
        final Tartalom.Eredmeny e;
        final String uzenet;
        final long be;
        final long ki;
        String url = "";
        String forras = "";
        Tartalom.Elokeszitett el;    // v1.7: kötegelt mód

        Eredm(String tipus, long id, String cim, Tartalom.Eredmeny e, String uzenet, long be, long ki) {
            this.tipus = tipus;
            this.id = id;
            this.cim = cim;
            this.e = e;
            this.uzenet = uzenet;
            this.be = be;
            this.ki = ki;
        }

        Eredm hol(String u, String f) {
            url = u == null ? "" : u;
            forras = f == null ? "" : f;
            return this;
        }
    }

    static final class Motor extends Thread {
        final TartalomSzolgaltatas srv;
        final SharedPreferences sp;
        final long t0 = System.currentTimeMillis();
        volatile boolean leall;
        volatile boolean szunetel;
        volatile boolean netVar;
        volatile String okVege = "";
        volatile String cel = "hr";
        /** v1.16: egyetlen futásra szóló azonosító-lista (a 🧭 Triage fül 🧩 szabályaiból) – null: a megszokott, teljes sor. */
        java.util.Set<Long> lista;
        volatile Tartalom.Sor sor;
        volatile int futKesz;
        volatile int futHibas;
        volatile long futMikro;
        long futBe;
        long futKi;
        boolean hibaval;
        volatile int aiSorozat;
        String allapot = "Indul…";
        Tartalom.Beallitas b;
        Tartalom.Halozat h;
        Map<String, String> cmap;
        SQLiteDatabase db;
        String path;
        double arBe;
        double arKi;
        String temaSzoveg = "";
        final LinkedBlockingQueue<Eredm> eredmenyek = new LinkedBlockingQueue<>();
        final AtomicInteger folyamatban = new AtomicInteger();
        String[] most = new String[0];
        final ArrayDeque<Map<String, Object>> naplo = new ArrayDeque<>();
        PowerManager.WakeLock zar;
        java.io.File naploMappa;
        // v1.7: kötegelt mód (Claude Message Batches – fél ár)
        boolean kotegelt;
        Koteg.Nyitott nyitott;
        volatile int futElokeszitve;
        volatile int futKuldve;
        int kotegSzam;
        boolean kuldesHiba;

        /** v1.6.2: Naplok/tartalom_ÉÉÉÉ-HH.txt (a futás eleje és vége, a hibás cikkek). */
        void fajlba(String... sorok) {
            NaploFajl.ir(naploMappa, "tartalom", System.currentTimeMillis(), TARTALOM_FEJLEC, sorok);
        }

        Motor(TartalomSzolgaltatas srv) {
            super("tartalom-motor");
            this.srv = srv;
            this.sp = prefs(srv);
        }

        void szunet(boolean be) {
            szunetel = be;
            jelez(true);
        }

        void leallit(String ok) {
            if (okVege.isEmpty()) {
                okVege = ok;
            }
            leall = true;
            szunetel = false;
        }

        boolean leallitva() {
            return leall;
        }

        synchronized String allapotSzoveg() {
            return allapot;
        }

        synchronized void allapot(String s) {
            allapot = s;
        }

        /** v1.6.2: szálanként egy sor, a helyét megtartva (üres sor = az a szál épp nem dolgozik) – így a fülön nem ugrálnak. */
        String mostHelyek() {
            StringBuilder sb = new StringBuilder();
            String[] m = most;
            for (int i = 0; i < m.length; i++) {
                if (i > 0) {
                    sb.append('\n');
                }
                if (m[i] != null) {
                    sb.append(m[i].replace('\n', ' ').replace('\r', ' '));
                }
            }
            return sb.toString();
        }

        String mostSzoveg() {
            StringBuilder sb = new StringBuilder();
            String[] m = most;
            for (String s : m) {
                if (s != null && !s.isEmpty()) {
                    if (sb.length() > 0) {
                        sb.append('\n');
                    }
                    sb.append(s);
                }
            }
            return sb.toString();
        }

        /** A munkás akkor vehet új cikket, ha a mai keretbe még belefér (a folyamatban lévőkkel együtt). */
        synchronized boolean kerhet() {
            if (kotegelt) {
                // v1.7: kötegelt napi keret = a ma elküldött + a gyűlő köteg + a most előkészítés alatt lévők
                int kk = Math.max(1, sp.getInt("kotegKeret", 10000));
                if (Stat.kotegNapDb() + nyitott.meret() + folyamatban.get() >= kk) {
                    return false;
                }
                folyamatban.incrementAndGet();
                return true;
            }
            int keret = Math.max(1, sp.getInt("napiKeret", 3000));
            if (Stat.napDb() + folyamatban.get() >= keret) {
                return false;
            }
            folyamatban.incrementAndGet();
            return true;
        }

        @Override
        public void run() {
            List<Thread> munkasok = new ArrayList<>();
            try {
                zar = ((PowerManager) srv.getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cikkek:tartalom");
                zar.setReferenceCounted(false);
                zar.acquire(20L * 3600 * 1000);
            } catch (Exception ignored) {
                zar = null;
            }
            try {
                sp.edit().putBoolean("fut", true).putLong("kezdet", t0).apply();
                cel = sp.getString("cel", "hr");
                b = beallitas(sp);
                arBe = sp.getFloat("arBe", 0f);
                arKi = sp.getFloat("arKi", 0f);
                boolean listaKoteg = false;
                String lf = sp.getString("lista_fajl", "");
                if (!lf.isEmpty()) {                            // v1.16: 🧩 lista-futás – a saját AI-jával, csak ezekre
                    lista = new java.util.HashSet<>();
                    for (String x : MhtmlMento.olvas(new File(lf)).split("\n")) {
                        try {
                            lista.add(Long.parseLong(x.trim()));
                        } catch (NumberFormatException ignored) {
                            // üres sor
                        }
                    }
                    cel = sp.getString("lista_cel", cel);
                    b.ai = sp.getString("lista_ai", b.ai);
                    String lm = sp.getString("lista_modell", "").trim();
                    if (!lm.isEmpty()) {
                        b.modell = lm;
                    }
                    b.kulcs = sp.getString("kulcs_" + b.ai, "").trim();
                    if (sp.getFloat("lista_arBe", -1f) >= 0) {
                        arBe = sp.getFloat("lista_arBe", 0f);
                        arKi = sp.getFloat("lista_arKi", 0f);
                    }
                    listaKoteg = sp.getBoolean("lista_kotegelt", false);
                    sp.edit().remove("lista_fajl").remove("lista_cel").remove("lista_ai").remove("lista_modell").remove("lista_kotegelt")
                            .remove("lista_arBe").remove("lista_arKi").apply();
                    new File(lf).delete();
                }
                path = dbPath(sp, cel);
                if (b.kulcs.isEmpty()) {
                    throw new IllegalStateException("Nincs API-kulcs (" + b.ai + ")");
                }
                if (b.modell.isEmpty()) {
                    throw new IllegalStateException("Nincs megadva modell");
                }
                if (path.isEmpty() || !new File(path).isFile()) {
                    throw new IllegalStateException("Nincs meg az adatbázis: " + path);
                }
                kotegelt = lista != null ? listaKoteg : sp.getBoolean("kotegelt", false);
                if (kotegelt && !"claude".equals(b.ai)) {
                    throw new IllegalStateException("A kötegelt mód csak Claude-dal működik – válaszd a Claude-ot, vagy kapcsold ki a kötegelt módot");
                }
                if (kotegelt) {
                    if (Stat.kotegNapDb() >= sp.getInt("kotegKeret", 10000)) {
                        okVege = "A mai kötegelt keret (" + sp.getInt("kotegKeret", 10000) + " cikk) már elfogyott";
                        return;
                    }
                    nyitott = new Koteg.Nyitott(KotegWorker.mappa(srv));
                } else if (Stat.napDb() >= sp.getInt("napiKeret", 3000)) {
                    okVege = "A mai keret (" + sp.getInt("napiKeret", 3000) + " cikk) már elfogyott";
                    return;
                }
                h = tesztHalozat != null ? tesztHalozat : new AndroidHalozat(srv);
                cmap = cmapBetolt(srv, path);
                db = SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
                pragma(db, "PRAGMA journal_mode=DELETE");          // Mega-mappa: ne maradjon -wal/-shm fájl
                allapot("A sor összeállítása…");
                jelez(true);
                sorEpit();
                if (sor.marad() == 0) {
                    okVege = "✅ Nincs feldolgozandó cikk";
                    return;
                }
                naploMappa = NaploFajl.mappa(path);
                if (kotegelt) {
                    fajlba("==== " + NaploFajl.ido(t0, "yyyy-MM-dd HH:mm:ss") + " · INDUL (📦 KÖTEGELT) · " + celFajl() + " · " + b.ai + " / " + b.modell
                            + " · " + Math.max(1, Math.min(4, sp.getInt("szalak", 2))) + " szál · köteg " + NaploFajl.db(sp.getInt("kotegMeret", 2000))
                            + " cikk · kötegelt napi keret " + NaploFajl.db(sp.getInt("kotegKeret", 10000))
                            + " (ma eddig " + NaploFajl.db(Stat.kotegNapDb()) + ") · sor: " + NaploFajl.db(sor.marad()) + " cikk ====");
                } else {
                    fajlba("==== " + NaploFajl.ido(t0, "yyyy-MM-dd HH:mm:ss") + " · INDUL · " + celFajl() + " · " + b.ai + " / " + b.modell
                            + " · " + Math.max(1, Math.min(4, sp.getInt("szalak", 2))) + " szál · napi keret " + NaploFajl.db(sp.getInt("napiKeret", 3000))
                            + " (ma eddig " + NaploFajl.db(Stat.napDb()) + ") · sor: " + NaploFajl.db(sor.marad()) + " cikk ====");
                }
                int n = Math.max(1, Math.min(4, sp.getInt("szalak", 2)));
                most = new String[n];
                for (int i = 0; i < n; i++) {
                    Thread t = new Munkas(i);
                    t.start();
                    munkasok.add(t);
                }
                allapot("Fut · " + n + " szál");
                vezerel(n);
            } catch (Throwable e) {                             // v1.6.1: belső hiba se zárja be az appot
                hibaval = true;
                if (okVege.isEmpty() || okVege.startsWith("⏹")) {
                    okVege = "❌ " + hibaSzoveg(e);
                }
            } finally {
                leall = true;
                szunetel = false;
                for (Thread t : munkasok) {
                    try {
                        t.join(120000);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                }
                // a leállítás alatt beérkezett eredmények se vesszenek el
                Eredm r;
                while (db != null && (r = eredmenyek.poll()) != null) {
                    if ("veg".equals(r.tipus)) {
                        continue;
                    }
                    try {
                        kezel(r);
                    } catch (Exception ignored) {
                        // a fájl közben eltűnt: nem végzetes
                    }
                }
                // v1.7: a gyűlő (nem teljes) köteg is elmegy – az előkészítés ne vesszen kárba
                if (kotegelt && nyitott != null && db != null) {
                    try {
                        if (nyitott.meret() > 0 && !kuldesHiba) {
                            kuld();
                        } else {
                            nyitott.eldob();
                        }
                    } catch (Throwable e) {
                        nyitott.eldob();
                        if (okVege.isEmpty() || okVege.startsWith("⏹")) {
                            okVege = "❌ A köteg nem ment el: " + hibaSzoveg(e);
                        }
                    }
                }
                if (db != null) {
                    try {
                        db.close();
                    } catch (Exception ignored) {
                        // nem végzetes
                    }
                }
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

        static final int LAP = 20000;

        /**
         * Lapozva olvassa a feldolgozandó cikkeket (id szerint, LAP soronként): így egy 500 ezres táblán is
         * egyenletes a sebesség (egyetlen nagy lekérdezésnél az Android a kurzorablak minden újratöltésekor elölről lépkedne).
         */
        interface SorFigyelo {
            void sor(long id, boolean eldontott, String url, String cim);
        }

        int lapozva(String extraFelt, boolean szovegKell, SorFigyelo f) {
            long utolso = 0;
            int k = 0;
            String sql = "SELECT id, COALESCE(decision, '') <> ''" + (szovegKell ? ", url, COALESCE(NULLIF(orig_title, ''), title, '')" : "")
                    + " FROM bookmarks WHERE id > ? AND " + feltetel(cel) + extraFelt + " ORDER BY id LIMIT " + LAP;
            while (!leall) {
                Cursor c = db.rawQuery(sql, new String[] {String.valueOf(utolso)});
                int n = 0;
                try {
                    while (c.moveToNext()) {
                        utolso = c.getLong(0);
                        f.sor(utolso, c.getInt(1) != 0, szovegKell ? c.getString(2) : null, szovegKell ? c.getString(3) : null);
                        n++;
                    }
                } finally {
                    c.close();
                }
                k += n;
                if (n < LAP) {
                    break;
                }
                allapot("A sor összeállítása… " + k);
                jelez(false);
            }
            return k;
        }

        /** A sor feltöltése az adatbázisból (csak azonosítók: 500 ezer cikk is elfér pár MB-ban). */
        void sorEpit() {
            sor = new Tartalom.Sor(new Random());
            if (lista != null) {                                 // v1.16: csak a lista cikkei (amik még tartalomra várnak)
                temaSzoveg = sp.getString("temak", "");
                lapozva(" AND COALESCE(decision, '') = ''", false, (id, eld, url, cim) -> {
                    if (lista.contains(id)) {
                        sor.add(id, false);
                    }
                });
                sor.kever();
                naploIr("🧩", "Lista a 🧭 Triage szabályaiból: " + sor.marad() + " cikk (" + lista.size() + " kért)", "");
                return;
            }
            temaSzoveg = sp.getString("temak", "");
            final List<String> kws = Tartalom.temak(temaSzoveg);
            final Tartalom.LongLista talalat = new Tartalom.LongLista();
            lapozva("", !kws.isEmpty(), (id, eld, url, cim) -> {
                sor.add(id, eld);
                if (!kws.isEmpty() && !eld && Tartalom.temaEgyezik(cim, url, kws)) {
                    talalat.add(id);
                }
            });
            sor.kever();
            int t = sor.temak(talalat);
            naploIr("ℹ️", "Sor: " + sor.marad() + " cikk" + (kws.isEmpty() ? "" : " · 🎯 témából: " + t), "");
        }

        /** A témák futás közbeni módosítása: a találatok újraszámolása. */
        void temaFrissit() {
            if (lista != null) {
                return;
            }
            String uj = sp.getString("temak", "");
            if (uj.equals(temaSzoveg)) {
                return;
            }
            temaSzoveg = uj;
            final List<String> kws = Tartalom.temak(uj);
            final Tartalom.LongLista talalat = new Tartalom.LongLista();
            if (!kws.isEmpty()) {
                String elozo = allapotSzoveg();
                allapot("🎯 Témák keresése…");
                jelez(true);
                lapozva(" AND COALESCE(decision, '') = ''", true, (id, eld, url, cim) -> {
                    if (Tartalom.temaEgyezik(cim, url, kws)) {
                        talalat.add(id);
                    }
                });
                allapot(elozo);
            }
            int t = sor.temak(talalat);
            naploIr("🎯", kws.isEmpty() ? "Témák törölve – véletlen sorrend" : "Témák: " + String.join(", ", kws) + " → " + t + " cikk előre", "");
        }

        /** Félóránként: a közben gyűjtött új cikkek (az eldöntetlenek kerülnek sorra elsőként). */
        void ujCikkek() {
            if (lista != null) {
                return;                                          // a lista-futás csak a kért cikkeken dolgozik
            }
            List<String> kws = Tartalom.temak(temaSzoveg);
            Cursor c = db.rawQuery("SELECT id, COALESCE(decision, '') <> '', url, COALESCE(NULLIF(orig_title, ''), title, '') FROM bookmarks WHERE "
                    + feltetel(cel) + " AND id > ?", new String[] {String.valueOf(sor.maxId())});
            int n = 0;
            try {
                while (c.moveToNext()) {
                    boolean eld = c.getInt(1) != 0;
                    if (sor.uj(c.getLong(0), eld, !eld && Tartalom.temaEgyezik(c.getString(3), c.getString(2), kws))) {
                        n++;
                    }
                }
            } finally {
                c.close();
            }
            if (n > 0) {
                naploIr("➕", n + " új cikk került a sorba (a gyűjtés közben hozta)", "");
            }
        }

        void vezerel(int munkasDb) throws Exception {
            int el = munkasDb;
            long utolsoUj = System.currentTimeMillis();
            long utolsoJel = 0;
            while (el > 0) {
                Stat.napEllenoriz();
                b.szovegKorlat = Math.max(1000, sp.getInt("szovegKorlat", 8000));
                katLista(sp);
                temaFrissit();
                if (System.currentTimeMillis() - utolsoUj > UJ_CIKKEK_MS && !leall) {
                    utolsoUj = System.currentTimeMillis();
                    try {
                        ujCikkek();
                    } catch (Exception e) {
                        naploIr("⚠️", "Új cikkek átvétele sikertelen: " + Gyujto.rovid(e), "");
                    }
                }
                if (netVar && !leall) {
                    netVarakozas();
                }
                Eredm r = eredmenyek.poll(1, TimeUnit.SECONDS);
                if (r != null) {
                    if ("veg".equals(r.tipus)) {
                        el--;
                    } else {
                        kezel(r);
                    }
                }
                long most = System.currentTimeMillis();
                if (most - utolsoJel > 2000) {
                    utolsoJel = most;
                    jelez(false);
                }
            }
        }

        void netVarakozas() {
            naploIr("📡", "Nincs hálózat – várakozás a visszatérésére…", "");
            while (!leall && !h.netOk()) {
                allapot("📡 Nincs hálózat – várakozás…");
                jelez(true);
                Tartalom.alszik(15000, this::leallitva);
            }
            netVar = false;
            if (!leall) {
                naploIr("🌐", "A hálózat visszatért – folytatás", "");
                allapot("Fut");
            }
        }

        /** Egy eredmény feldolgozása (csak ez a szál ír az adatbázisba). */
        void kezel(Eredm r) throws Exception {
            switch (r.tipus) {
                case "ok": {
                    long mikro = Tartalom.koltsegMikro(r.be, r.ki, arBe, arKi);
                    boolean megvan = irProbal(r.id, r.e, null);
                    folyamatban.decrementAndGet();
                    if (!megvan) {
                        return;                                 // a cikk közben törlődött
                    }
                    futKesz++;
                    futBe += r.be;
                    futKi += r.ki;
                    futMikro += mikro;
                    aiSorozat = 0;
                    Stat.hozzaad(1, 0, r.be, r.ki, mikro);
                    naploIr("✅", r.cim, katSzoveg(r.e));
                    break;
                }
                case "elokeszitve": {                           // v1.7: kötegelt mód – a kérés a gyűlő kötegbe
                    Koteg.Kontextus k = new Koteg.Kontextus();
                    k.id = r.id;
                    k.htmlCim = r.el.htmlCim;
                    k.datum = r.el.datum;
                    k.cim = r.cim;
                    k.url = r.url;
                    k.forras = r.forras;
                    nyitott.hozzaad(Koteg.keres(Koteg.customId(cel, r.id), b, r.el.prompt, !KotegWorker.extraNelkul(sp, b.modell)), k);
                    folyamatban.decrementAndGet();
                    futElokeszitve++;
                    naploIr("📦", r.cim, "előkészítve – köteg: " + nyitott.meret() + " / " + Math.max(1, sp.getInt("kotegMeret", 2000)));
                    if (nyitott.meret() >= Math.max(1, sp.getInt("kotegMeret", 2000))) {
                        kuld();
                    }
                    break;
                }
                case "vegleges": {
                    long mikro = Tartalom.koltsegMikro(r.be, r.ki, arBe, arKi);
                    String st = ("HIBA: " + r.uzenet);
                    irProbal(r.id, null, st.length() > 200 ? st.substring(0, 200) : st);
                    folyamatban.decrementAndGet();
                    futHibas++;
                    futBe += r.be;
                    futKi += r.ki;
                    futMikro += mikro;
                    if (kotegelt) {
                        Stat.kotegbol(1, 1, r.be, r.ki, mikro);  // v1.7: a sima napi keretbe nem számít
                    } else {
                        Stat.hozzaad(1, 1, r.be, r.ki, mikro);
                    }
                    naploIr("❌", r.cim, r.uzenet);
                    fajlba(NaploFajl.ido(System.currentTimeMillis(), "yyyy-MM-dd HH:mm:ss") + " | ❌ HIBA | " + NaploFajl.mezo(r.uzenet)
                            + " | " + NaploFajl.mezo(r.forras) + " | " + NaploFajl.mezo(r.cim) + " | " + r.url);
                    break;
                }
                case "ai":
                    folyamatban.decrementAndGet();
                    if (leall) {
                        break;                                  // a leállítás szakította félbe – nem hiba
                    }
                    aiSorozat++;
                    naploIr("⚠️", "AI-hiba (" + aiSorozat + ". egymás után)", r.uzenet);
                    fajlba(NaploFajl.ido(System.currentTimeMillis(), "yyyy-MM-dd HH:mm:ss") + " | ⚠️ AI-hiba (" + aiSorozat
                            + ". egymás után, a cikk a sorban marad) | " + NaploFajl.mezo(r.uzenet)
                            + " | " + NaploFajl.mezo(r.forras) + " | " + NaploFajl.mezo(r.cim) + " | " + r.url);
                    if (aiSorozat >= 10) {
                        hibaval = true;
                        leallit("⛔ 10 egymást követő AI-hiba – a futás leállt. Utolsó: " + r.uzenet);
                    }
                    break;
                case "leallo":
                    folyamatban.decrementAndGet();
                    hibaval = true;
                    leallit("⛔ " + r.uzenet);
                    fajlba(NaploFajl.ido(System.currentTimeMillis(), "yyyy-MM-dd HH:mm:ss") + " | ⛔ LEÁLLÁS | " + NaploFajl.mezo(r.uzenet)
                            + " | " + NaploFajl.mezo(r.forras) + " | " + NaploFajl.mezo(r.cim) + " | " + r.url);
                    break;
                case "net":
                    folyamatban.decrementAndGet();
                    netVar = true;
                    break;
                default:                                        // kihagy
                    folyamatban.decrementAndGet();
            }
        }

        /**
         * v1.7: a gyűlő köteg elküldése a Claude-nak; siker esetén a cikkek „KÖTEG: …” jelölést kapnak (így nem kerülnek
         * újra sorra), a köteg bekerül a listába, és a KotegWorker negyedóránként ránéz. Ha nem megy el (4 próba),
         * a futás leáll; a cikkek jelöletlenek maradnak, a következő futás újra előkészíti őket.
         */
        void kuld() throws Exception {
            int n = nyitott.meret();
            if (n == 0) {
                return;
            }
            String elozo = allapotSzoveg();
            allapot("📦 Köteg küldése (" + n + " cikk)…");
            jelez(true);
            java.io.File torzs = nyitott.torzs();
            Koteg.Info info = null;
            String hibaUz = "";
            for (int prob = 0; prob < 4 && info == null; prob++) {
                if (prob > 0) {
                    Tartalom.alszik(30000L * prob, null);      // leállításkor is elküldi (ne vesszen el az előkészítés)
                }
                try {
                    info = Koteg.letrehoz(h, b.kulcs, torzs);
                } catch (Tartalom.LealloHiba e) {
                    hibaUz = e.getMessage();
                    break;
                } catch (Tartalom.AIHiba | Tartalom.NincsNet e) {
                    hibaUz = e.getMessage();
                }
            }
            if (info == null) {
                kuldesHiba = true;
                nyitott.eldob();
                hibaval = true;
                fajlba(NaploFajl.ido(System.currentTimeMillis(), "yyyy-MM-dd HH:mm:ss") + " | ⛔ A KÖTEG NEM MENT EL | "
                        + NaploFajl.mezo(hibaUz) + " | " + n + " cikk (jelöletlenek maradnak, a következő futás újra előkészíti őket)");
                leallit("⛔ A köteg nem ment el: " + hibaUz);
                return;
            }
            List<Long> idk = nyitott.idLista();
            jelolKoteg(idk, "KÖTEG: " + info.id);
            nyitott.elkuldve(info.id);
            KotegWorker.ujKoteg(srv, info, cel, path, b.modell, arBe, arKi, n);
            Stat.kotegKuldve(n);
            futKuldve += n;
            kotegSzam++;
            naploIr("📦", "Köteg elküldve: " + n + " cikk", info.id);
            fajlba(NaploFajl.ido(System.currentTimeMillis(), "yyyy-MM-dd HH:mm:ss") + " | 📦 KÖTEG ELKÜLDVE | " + info.id + " | "
                    + NaploFajl.db(n) + " cikk | " + celFajl() + " | ma eddig " + NaploFajl.db(Stat.kotegNapDb()) + " / "
                    + NaploFajl.db(sp.getInt("kotegKeret", 10000)));
            allapot(elozo);
            jelez(true);
        }

        /** v1.7: a kötegbe küldött cikkek jelölése egy tranzakcióban (zárolásnál újrapróbálja). */
        void jelolKoteg(List<Long> idk, String status) throws Exception {
            String ido = Gyujto.most("yyyy-MM-dd HH:mm:ss");
            for (int prob = 0; ; prob++) {
                try {
                    db.beginTransaction();
                    try {
                        SQLiteStatement st = db.compileStatement("UPDATE bookmarks SET ai_status = ?, ai_date = ? WHERE id = ?");
                        try {
                            for (long id : idk) {
                                st.clearBindings();
                                st.bindString(1, status);
                                st.bindString(2, ido);
                                st.bindLong(3, id);
                                st.executeUpdateDelete();
                            }
                        } finally {
                            st.close();
                        }
                        db.setTransactionSuccessful();
                    } finally {
                        db.endTransaction();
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

        static final String OK_SQL = "UPDATE bookmarks SET "
                + "category = CASE WHEN TRIM(COALESCE(category, '')) = '' THEN ? ELSE category END, "
                + "custom_tags = ?, "
                + "note = CASE WHEN TRIM(COALESCE(note, '')) = '' THEN ? ELSE note END, "
                + "pub_date = CASE WHEN TRIM(COALESCE(pub_date, '')) = '' THEN ? ELSE pub_date END, "
                + "orig_title = CASE WHEN TRIM(COALESCE(orig_title, '')) = '' THEN ? ELSE orig_title END, "
                + "ai_status = 'OK', ai_date = ?, updated_at = ? WHERE id = ?";

        /** v1.9: ugyanez, de a meglévő tartalmat is felülírja (📝 egy cikkre, „újra” kérésre). */
        static final String OK_SQL_FELULIR = OK_SQL.replace("note = CASE WHEN TRIM(COALESCE(note, '')) = '' THEN ? ELSE note END", "note = ?");

        /** Az eredmény (vagy a hiba) beírása; a 📝 egy-cikkes gomb is ezt használja (v1.9). */
        static boolean irDb(SQLiteDatabase db, Map<String, String> cmap, long id, Tartalom.Eredmeny e, String hibaStatus, boolean felulir) {
            String ido = Gyujto.most("yyyy-MM-dd HH:mm:ss");
            String[] arg = {String.valueOf(id)};
            db.beginTransaction();
            try {
                Cursor c = db.rawQuery("SELECT COALESCE(custom_tags, '') FROM bookmarks WHERE id = ?", arg);
                String ct;
                try {
                    ct = c.moveToFirst() ? c.getString(0) : null;
                } finally {
                    c.close();
                }
                if (ct == null) {
                    db.setTransactionSuccessful();
                    return false;
                }
                SQLiteStatement st;
                if (e != null) {
                    st = db.compileStatement(felulir ? OK_SQL_FELULIR : OK_SQL);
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
                    st.bindString(2, ido);
                    st.bindLong(3, id);
                }
                try {
                    st.executeUpdateDelete();
                } finally {
                    st.close();
                }
                if (e != null) {
                    Kategoria.aiBeir(db, id, e.katok);          // v1.22: a zárt listáról
                }
                db.setTransactionSuccessful();
                return true;
            } finally {
                db.endTransaction();
            }
        }

        /** Ha az app épp ír (zárolás), legfeljebb 8-szor újrapróbálja 2 mp-enként. */
        boolean irProbal(long id, Tartalom.Eredmeny e, String hibaStatus) throws Exception {
            for (int prob = 0; ; prob++) {
                try {
                    return ir(id, e, hibaStatus);
                } catch (SQLiteDatabaseLockedException x) {
                    if (prob >= 7) {
                        throw x;
                    }
                    Thread.sleep(2000);
                }
            }
        }

        boolean ir(long id, Tartalom.Eredmeny e, String hibaStatus) {
            return irDb(db, cmap, id, e, hibaStatus, false);
        }

        synchronized void naploIr(String jel, String cim, String info) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("t", System.currentTimeMillis());
            x.put("j", jel);
            x.put("c", cim == null ? "" : (cim.length() > 160 ? cim.substring(0, 160) : cim));
            x.put("i", info == null ? "" : (info.length() > 200 ? info.substring(0, 200) : info));
            naplo.addFirst(x);
            while (naplo.size() > NAPLO_MAX) {
                naplo.removeLast();
            }
        }

        synchronized String naploJson() {
            return Tartalom.Json.ir(new ArrayList<Object>(naplo));
        }

        String celFajl() {
            return celFajlNev(cel);
        }

        /** Állapot mentése, értesítés frissítése, jelzés az appnak (legfeljebb 2 mp-enként hívódik). */
        void jelez(boolean mindenkepp) {
            Stat.ment(sp);
            sp.edit().putString("naplo", naploJson()).apply();
            String cim = (kotegelt ? "📦 Kötegelt tartalomírás · " : "📝 Tartalomírás · ") + celFajl()
                    + (szunetel ? " · ⏸ szünet" : netVar ? " · 📡 nincs net" : "");
            String szoveg = kotegelt
                    ? futElokeszitve + " előkészítve · " + futHibas + " hibás · köteg " + (nyitott == null ? 0 : nyitott.meret()) + "/"
                        + sp.getInt("kotegMeret", 2000) + " · ma elküldve " + Stat.kotegNapDb() + "/" + sp.getInt("kotegKeret", 10000)
                        + (sor != null ? " · hátra " + sor.marad() : "")
                    : futKesz + " kész · " + futHibas + " hibás · ma " + Stat.napDb() + "/" + sp.getInt("napiKeret", 3000)
                        + " · " + dollar(futMikro)
                        + (sor != null ? " · hátra " + sor.marad() : "");
            String m = mostSzoveg();
            if (!m.isEmpty()) {
                szoveg += "\n" + m.replace('\n', ' ');
            } else if (futKesz + futHibas == 0) {
                szoveg = allapotSzoveg();
            }
            ertesitFrissit(srv, cim, szoveg, szunetel);
            JSObject a = TartalomSzolgaltatas.allapot(srv);
            CikkPlugin.tartalomEsemeny("allapot", a);
        }

        /** A futás vége: összesítés, előzmények, záró értesítés, a szolgáltatás leállítása. */
        void lezar() {
            long veg = System.currentTimeMillis();
            if (okVege.isEmpty()) {
                if (kotegelt && sor != null && sor.marad() == 0) {
                    okVege = "📦 Minden cikk kötegben (" + futKuldve + " cikk, " + kotegSzam + " köteg) – az eredmény általában 1 órán belül jön";
                } else if (kotegelt && Stat.kotegNapDb() >= sp.getInt("kotegKeret", 10000)) {
                    okVege = "📅 Elérte a kötegelt napi keretet (" + sp.getInt("kotegKeret", 10000) + " cikk) – " + kotegSzam + " köteg elküldve";
                } else if (sor != null && sor.marad() == 0) {
                    okVege = "✅ Minden cikk elkészült";
                } else if (Stat.napDb() >= sp.getInt("napiKeret", 3000)) {
                    okVege = "📅 Elérte a napi keretet (" + sp.getInt("napiKeret", 3000) + " cikk)";
                } else {
                    okVege = "⏹ Leállt";
                }
            }
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("kezdet", t0);
            s.put("veg", veg);
            s.put("ms", veg - t0);
            s.put("cel", celFajl());
            s.put("ai", b == null ? "" : b.ai);
            s.put("modell", b == null ? "" : b.modell);
            s.put("kesz", futKesz);
            s.put("hibas", futHibas);
            s.put("be", futBe);
            s.put("ki", futKi);
            s.put("mikro", futMikro);
            s.put("ok", okVege);
            s.put("hiba", hibaval);
            if (kotegelt) {
                s.put("koteg", true);
                s.put("elokeszitve", futElokeszitve);
                s.put("kuldve", futKuldve);
                s.put("kotegSzam", kotegSzam);
            }
            String utolso = Tartalom.Json.ir(s);
            List<Object> el = new ArrayList<>();
            el.add(s);
            try {
                Object regi = Tartalom.Json.olvas(sp.getString("elozmeny", "[]"));
                if (regi instanceof List) {
                    for (Object o : (List<?>) regi) {
                        if (el.size() >= ELOZMENY_MAX) {
                            break;
                        }
                        el.add(o);
                    }
                }
            } catch (Exception ignored) {
                // hibás előzmény: újrakezdi
            }
            naploIr("🏁", okVege, kotegelt ? futKuldve + " kötegben · " + futHibas + " hibás"
                    : futKesz + " kész · " + futHibas + " hibás · " + dollar(futMikro));
            fajlba("==== " + NaploFajl.ido(veg, "yyyy-MM-dd HH:mm:ss") + " · VÉGE · " + celFajl()
                    + (kotegelt ? " · 📦 " + NaploFajl.db(futKuldve) + " cikk kötegben (" + kotegSzam + " köteg)" : "") + " · " + NaploFajl.db(futKesz) + " kész · "
                    + NaploFajl.db(futHibas) + " hibás · " + dollar(futMikro) + " · " + NaploFajl.db(futBe) + " / " + NaploFajl.db(futKi) + " token · "
                    + tartam(veg - t0) + " · " + okVege + " ====", "");
            Stat.ment(sp);
            sp.edit().putBoolean("fut", false).putString("utolso", utolso)
                    .putString("elozmeny", Tartalom.Json.ir(el)).putString("naplo", naploJson()).apply();
            vegeErtesites(srv, (kotegelt ? "📦 Kötegelt előkészítés vége · " : "📝 Tartalomírás vége · ") + celFajl(),
                    (kotegelt ? futKuldve + " cikk kötegben · " + futHibas + " hibás · " + tartam(veg - t0)
                              : futKesz + " kész · " + futHibas + " hibás · " + tartam(veg - t0) + " · " + dollar(futMikro)) + "\n" + okVege);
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
            JSObject v = TartalomSzolgaltatas.allapot(srv);
            v.put("ok", okVege);
            CikkPlugin.tartalomEsemeny("vege", v);
        }

        // ── munkás ───────────────────────────────────────────────────────────────

        final class Munkas extends Thread {
            final int n;

            Munkas(int n) {
                super("tartalom-" + n);
                this.n = n;
            }

            @Override
            public void run() {
                try {
                    while (!leall) {
                        if (szunetel || netVar) {
                            Thread.sleep(500);
                            continue;
                        }
                        if (!kerhet()) {
                            if (folyamatban.get() > 0) {
                                Thread.sleep(500);              // a folyamatban lévők még visszakerülhetnek
                                continue;
                            }
                            break;                              // elérte a napi keretet
                        }
                        long id = sor.kovetkezo();
                        if (id < 0) {
                            folyamatban.decrementAndGet();
                            break;                              // elfogyott a sor
                        }
                        egy(id);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (Throwable e) {                         // v1.6.1: belső hiba se zárja be az appot
                    eredmenyek.add(new Eredm("leallo", 0, "", null, "Belső hiba: " + hibaSzoveg(e), 0, 0));
                } finally {
                    most[n] = null;
                    eredmenyek.add(new Eredm("veg", 0, "", null, "", 0, 0));
                }
            }

            void egy(long id) throws InterruptedException {
                String url;
                String cim;
                String forras;
                Cursor c = db.rawQuery("SELECT url, COALESCE(NULLIF(orig_title, ''), title, ''), COALESCE(source, ''), "
                        + "CASE WHEN " + feltetel(cel) + " THEN 1 ELSE 0 END FROM bookmarks WHERE id = ?", new String[] {String.valueOf(id)});
                try {
                    if (!c.moveToFirst() || c.getInt(3) == 0) {
                        eredmenyek.add(new Eredm("kihagy", id, "", null, "", 0, 0));   // törölték vagy már kész
                        return;
                    }
                    url = c.getString(0);
                    cim = c.getString(1);
                    forras = c.getString(2);
                } finally {
                    c.close();
                }
                most[n] = (forras.isEmpty() ? Gyujto.domain(url) : forras) + ": " + (cim.length() > 90 ? cim.substring(0, 90) + "…" : cim);
                if (kotegelt) {
                    elokeszit(id, url, cim, forras);
                    return;
                }
                try {
                    Tartalom.Eredmeny e = Tartalom.feldolgoz(b, h, url, cim, forras, cmap, Motor.this::leallitva);
                    eredmenyek.add(new Eredm("ok", id, cim, e, "", e.tokenBe, e.tokenKi).hol(url, forras));
                } catch (Tartalom.VeglegesHiba e) {
                    eredmenyek.add(new Eredm("vegleges", id, cim, null, e.getMessage(), e.tokenBe, e.tokenKi).hol(url, forras));
                } catch (Tartalom.LealloHiba e) {
                    sor.visszatesz(id);
                    eredmenyek.add(new Eredm("leallo", id, cim, null, e.getMessage(), 0, 0).hol(url, forras));
                } catch (Tartalom.AIHiba e) {
                    sor.visszatesz(id);
                    eredmenyek.add(new Eredm("ai", id, cim, null, e.getMessage(), 0, 0).hol(url, forras));
                    Tartalom.alszik(Math.min(10000L * (aiSorozat + 1), 120000L), Motor.this::leallitva);
                } catch (Tartalom.NincsNet e) {
                    sor.visszatesz(id);
                    netVar = true;
                    eredmenyek.add(new Eredm("net", id, cim, null, e.getMessage(), 0, 0).hol(url, forras));
                } catch (RuntimeException e) {
                    eredmenyek.add(new Eredm("vegleges", id, cim, null, "feldolgozási hiba: " + Gyujto.rovid(e), 0, 0).hol(url, forras));
                } catch (Error e) {
                    // v1.6.1: belső (programhiba): a cikk nem lesz hibás, a futás leáll és kiírja az okát
                    sor.visszatesz(id);
                    eredmenyek.add(new Eredm("leallo", id, cim, null, "Belső hiba: " + hibaSzoveg(e), 0, 0).hol(url, forras));
                } finally {
                    most[n] = null;
                }
            }

            /** v1.7: kötegelt mód – letöltés és prompt, AI nélkül (az AI a kötegben dolgozik rajta). */
            void elokeszit(long id, String url, String cim, String forras) {
                try {
                    Tartalom.Elokeszitett el = Tartalom.elokeszit(b, h, url, forras);
                    Eredm r = new Eredm("elokeszitve", id, cim, null, "", 0, 0).hol(url, forras);
                    r.el = el;
                    eredmenyek.add(r);
                } catch (Tartalom.VeglegesHiba e) {
                    eredmenyek.add(new Eredm("vegleges", id, cim, null, e.getMessage(), 0, 0).hol(url, forras));
                } catch (Tartalom.NincsNet e) {
                    sor.visszatesz(id);
                    netVar = true;
                    eredmenyek.add(new Eredm("net", id, cim, null, e.getMessage(), 0, 0).hol(url, forras));
                } catch (RuntimeException e) {
                    eredmenyek.add(new Eredm("vegleges", id, cim, null, "feldolgozási hiba: " + Gyujto.rovid(e), 0, 0).hol(url, forras));
                } catch (Error e) {
                    sor.visszatesz(id);
                    eredmenyek.add(new Eredm("leallo", id, cim, null, "Belső hiba: " + hibaSzoveg(e), 0, 0).hol(url, forras));
                } finally {
                    most[n] = null;
                }
            }
        }
    }
}
