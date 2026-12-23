package __PACKAGE__;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.Settings;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Cikkek app natív része (a Hír-Radar Mobil pluginjából):
 *  - közvetlen SQLite-hozzáférés a telefon tárhelyén lévő adatbázisokhoz ("minden fájl kezelése" engedéllyel);
 *    egyszerre több adatbázis is nyitva lehet (hr.db, bm.db, hb.db), névvel azonosítva,
 *  - azonosító-listák egyetlen szövegben (nagy táblákhoz), magyar ékezetes kisbetűs kereséssel,
 *  - webcím megnyitása az alapértelmezett böngészőben,
 *  - a böngészőből "Megosztás" menüvel érkező link fogadása,
 *  - fájlmásolás / listázás / saját biztonsági másolat törlése (az összevonás előtti mentéshez),
 *  - v1.5: a Hír-Radar háttér-gyűjtő (GyujtoWorker) beállítása, indítása, állapota; értesítési engedély,
 *    akkumulátorkímélő alóli kivétel.
 */
@CapacitorPlugin(name = "CikkNative")
public class CikkPlugin extends Plugin {

    private static final Locale HU = Locale.forLanguageTag("hu-HU");

    private final Map<String, SQLiteDatabase> dbs = new HashMap<>();

    /** A futó példány: a háttér-gyűjtő (GyujtoWorker) ezen keresztül szól az appnak, ha az nyitva van. */
    static volatile CikkPlugin peldany;

    // A megosztással érkezett, még fel nem dolgozott szöveg
    private String pendingText = null;
    private String pendingSubject = null;

    private static String msg(Exception e) {
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    private boolean granted() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager();
        }
        return true;
    }

    // ------------------------------------------------------------------ megosztás fogadása

    @Override
    public void load() {
        peldany = this;
        readShareIntent(getActivity().getIntent());
    }

    @Override
    protected void handleOnNewIntent(Intent intent) {
        super.handleOnNewIntent(intent);
        if (readShareIntent(intent)) {
            notifyListeners("shared", takePending());
        }
    }

    private boolean readShareIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) {
            return false;
        }
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        String subject = intent.getStringExtra(Intent.EXTRA_SUBJECT);
        // Ne dolgozzuk fel kétszer ugyanazt az intentet (pl. az Activity újraindításakor)
        intent.setAction(Intent.ACTION_MAIN);
        if (text == null || text.trim().isEmpty()) {
            return false;
        }
        pendingText = text;
        pendingSubject = subject;
        return true;
    }

    private JSObject takePending() {
        JSObject r = new JSObject();
        r.put("text", pendingText == null ? "" : pendingText);
        r.put("subject", pendingSubject == null ? "" : pendingSubject);
        pendingText = null;
        pendingSubject = null;
        return r;
    }

    @PluginMethod
    public void getShared(PluginCall call) {
        call.resolve(takePending());
    }

    // ------------------------------------------------------------------ engedély, útvonalak

    @PluginMethod
    public void info(PluginCall call) {
        JSObject r = new JSObject();
        r.put("root", Environment.getExternalStorageDirectory().getAbsolutePath());
        r.put("sdk", Build.VERSION.SDK_INT);
        r.put("granted", granted());
        call.resolve(r);
    }

    @PluginMethod
    public void openSettings(PluginCall call) {
        try {
            String pkg = getContext().getPackageName();
            Intent intent;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + pkg));
            } else {
                intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg));
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(intent);
            call.resolve();
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    @PluginMethod
    public void checkPath(PluginCall call) {
        String path = call.getString("path", "");
        File f = new File(path);
        JSObject r = new JSObject();
        r.put("exists", f.exists());
        r.put("isFile", f.isFile());
        r.put("isDir", f.isDirectory());
        r.put("size", f.isFile() ? f.length() : 0);
        call.resolve(r);
    }

    // ------------------------------------------------------------------ SQLite: megnyitás, zárás

    /** Név szerint megnyitja az adatbázist. create=true: ha nincs ilyen fájl, létrehozza (a mappával együtt). */
    @PluginMethod
    public void openDb(PluginCall call) {
        String name = call.getString("db");
        try {
            String path = call.getString("path");
            if (name == null || name.isEmpty()) {
                call.reject("Hiányzó adatbázis-név");
                return;
            }
            if (path == null || path.trim().isEmpty()) {
                call.reject("Hiányzó adatbázis-útvonal");
                return;
            }
            boolean create = Boolean.TRUE.equals(call.getBoolean("create", false));
            File f = new File(path);
            boolean created = false;
            if (!f.isFile()) {
                if (!create) {
                    call.reject("Az adatbázis nem található: " + path);
                    return;
                }
                File parent = f.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    call.reject("A mappa nem hozható létre: " + parent.getPath());
                    return;
                }
                created = true;
            }
            closeQuietly(name);
            int flags = SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.NO_LOCALIZED_COLLATORS
                    | (create ? SQLiteDatabase.CREATE_IF_NECESSARY : 0);
            SQLiteDatabase d = SQLiteDatabase.openDatabase(path, null, flags);
            dbs.put(name, d);
            // Mega-mappában vagyunk: ne maradjon -wal/-shm fájl az adatbázis mellett, csak rövid életű -journal
            try {
                Cursor c = d.rawQuery("PRAGMA journal_mode=DELETE", null);
                c.moveToFirst();
                c.close();
            } catch (Exception ignored) {
                // nem végzetes
            }
            JSObject r = new JSObject();
            r.put("path", path);
            r.put("size", f.length());
            r.put("created", created);
            call.resolve(r);
        } catch (Exception e) {
            if (name != null) {
                closeQuietly(name);
            }
            call.reject("Az adatbázis nem nyitható meg: " + msg(e));
        }
    }

    @PluginMethod
    public void closeDb(PluginCall call) {
        String name = call.getString("db");
        if (name != null) {
            closeQuietly(name);
        }
        call.resolve();
    }

    private void closeQuietly(String name) {
        SQLiteDatabase d = dbs.remove(name);
        try {
            if (d != null) {
                d.close();
            }
        } catch (Exception ignored) {
            // nincs mit tenni
        }
    }

    private SQLiteDatabase need(PluginCall call) {
        String name = call.getString("db");
        SQLiteDatabase d = name == null ? null : dbs.get(name);
        if (d == null) {
            call.reject("Nincs megnyitott adatbázis: " + name);
        }
        return d;
    }

    // ------------------------------------------------------------------ SQLite: paraméterek

    private String[] textArgs(JSONArray params) throws Exception {
        if (params == null) {
            return new String[0];
        }
        String[] out = new String[params.length()];
        for (int i = 0; i < out.length; i++) {
            Object o = params.get(i);
            out[i] = (o == null || o == JSONObject.NULL) ? null : String.valueOf(o);
        }
        return out;
    }

    private void bindAll(SQLiteStatement st, JSONArray params) throws Exception {
        if (params == null) {
            return;
        }
        for (int i = 0; i < params.length(); i++) {
            Object o = params.get(i);
            int idx = i + 1;
            if (o == null || o == JSONObject.NULL) {
                st.bindNull(idx);
            } else if (o instanceof Boolean) {
                st.bindLong(idx, ((Boolean) o) ? 1 : 0);
            } else if (o instanceof Integer || o instanceof Long) {
                st.bindLong(idx, ((Number) o).longValue());
            } else if (o instanceof Number) {
                double d = ((Number) o).doubleValue();
                if (d == Math.rint(d) && Math.abs(d) < 9.0e15) {
                    st.bindLong(idx, (long) d);
                } else {
                    st.bindDouble(idx, d);
                }
            } else {
                st.bindString(idx, String.valueOf(o));
            }
        }
    }

    // ------------------------------------------------------------------ SQLite: lekérdezések

    /** SELECT. Válasz: {columns:[...], rows:[[...]]}. */
    @PluginMethod
    public void query(PluginCall call) {
        SQLiteDatabase db = need(call);
        if (db == null) {
            return;
        }
        Cursor c = null;
        try {
            String sql = call.getString("sql");
            c = db.rawQuery(sql, textArgs(call.getArray("params")));
            int n = c.getColumnCount();
            JSArray cols = new JSArray();
            for (int i = 0; i < n; i++) {
                cols.put(c.getColumnName(i));
            }
            JSArray rows = new JSArray();
            while (c.moveToNext()) {
                JSArray row = new JSArray();
                for (int i = 0; i < n; i++) {
                    putValue(row, c, i);
                }
                rows.put(row);
            }
            JSObject r = new JSObject();
            r.put("columns", cols);
            r.put("rows", rows);
            call.resolve(r);
        } catch (Exception e) {
            call.reject(msg(e));
        } finally {
            if (c != null) {
                c.close();
            }
        }
    }

    private void putValue(JSArray arr, Cursor c, int i) {
        switch (c.getType(i)) {
            case Cursor.FIELD_TYPE_INTEGER:
                arr.put(c.getLong(i));
                break;
            case Cursor.FIELD_TYPE_FLOAT:
                try {
                    arr.put(c.getDouble(i));   // a JSONArray.put(double) JSONException-t dobhat (NaN/végtelen)
                } catch (Exception e) {
                    arr.put(JSONObject.NULL);
                }
                break;
            case Cursor.FIELD_TYPE_STRING:
                arr.put(c.getString(i));
                break;
            default:
                arr.put(JSONObject.NULL);
        }
    }

    /** Az első oszlop egész számai vesszővel elválasztott szövegben ("csv"), shuffle=true esetén összekeverve. */
    @PluginMethod
    public void queryIds(PluginCall call) {
        SQLiteDatabase db = need(call);
        if (db == null) {
            return;
        }
        Cursor c = null;
        try {
            c = db.rawQuery(call.getString("sql"), textArgs(call.getArray("params")));
            IdList ids = new IdList();
            while (c.moveToNext()) {
                ids.add(c.getLong(0));
            }
            call.resolve(idsResult(ids, Boolean.TRUE.equals(call.getBoolean("shuffle", false))));
        } catch (Exception e) {
            call.reject(msg(e));
        } finally {
            if (c != null) {
                c.close();
            }
        }
    }

    /**
     * Szöveges keresés magyar ékezetes kisbetűsítéssel (az SQLite LOWER() csak az ASCII betűket kezeli).
     * Az SQL első oszlopa az azonosító, a többi a keresendő szöveges mező. Egy sor találat, ha bármelyik mező
     * (kisbetűsítve) tartalmazza a keresett szöveget (word=true: teljes szóként).
     */
    @PluginMethod
    public void searchIds(PluginCall call) {
        final SQLiteDatabase db = need(call);
        if (db == null) {
            return;
        }
        // v1.13.1: saját szálon, és egy újabb keresés leállítja a régit (gépelés közben ne torlódjanak a teljes átnézések)
        final long gen = KERES_GEN.incrementAndGet();
        new Thread(() -> {
            Cursor c = null;
            try {
                // v1.16: több keresett szó (VAGY) · fold: ékezet- és elválasztófüggetlen egyezés (a 🧩 szabályokhoz)
                boolean fold = Boolean.TRUE.equals(call.getBoolean("fold", false));
                List<String> needles = new ArrayList<>();
                JSArray na = call.getArray("needles");
                if (na != null && na.length() > 0) {
                    for (int i = 0; i < na.length(); i++) {
                        String x = na.getString(i);
                        if (x != null && !x.trim().isEmpty()) {
                            needles.add(fold ? Tartalom.fold(x).trim() : x.toLowerCase(HU));
                        }
                    }
                } else {
                    needles.add(fold ? Tartalom.fold(call.getString("needle", "")).trim() : call.getString("needle", "").toLowerCase(HU));
                }
                boolean word = Boolean.TRUE.equals(call.getBoolean("word", false));
                c = db.rawQuery(call.getString("sql"), textArgs(call.getArray("params")));
                int cols = c.getColumnCount();
                IdList ids = new IdList();
                int n = 0;
                while (c.moveToNext()) {
                    if ((++n & 511) == 0 && KERES_GEN.get() != gen) {
                        call.reject("elavult keresés");
                        return;
                    }
                    boolean hit = false;
                    for (int i = 1; i < cols && !hit; i++) {
                        String s = c.getString(i);
                        if (s == null || s.isEmpty()) {
                            continue;
                        }
                        String ls = fold ? Tartalom.fold(s) : s.toLowerCase(HU);
                        for (int k = 0; k < needles.size() && !hit; k++) {
                            String nd = needles.get(k);
                            hit = !nd.isEmpty() && (word ? (" " + ls + " ").contains(" " + nd + " ") : ls.contains(nd));
                        }
                    }
                    if (hit) {
                        ids.add(c.getLong(0));
                    }
                }
                call.resolve(idsResult(ids, Boolean.TRUE.equals(call.getBoolean("shuffle", false))));
            } catch (Exception e) {
                call.reject(msg(e));
            } finally {
                if (c != null) {
                    c.close();
                }
            }
        }, "kereses").start();
    }

    private static final java.util.concurrent.atomic.AtomicLong KERES_GEN = new java.util.concurrent.atomic.AtomicLong();

    /** Növekvő long-tömb (nagy listákhoz, dobozolás nélkül). */
    private static final class IdList {
        long[] a = new long[1024];
        int n = 0;

        void add(long v) {
            if (n == a.length) {
                a = java.util.Arrays.copyOf(a, n * 2);
            }
            a[n++] = v;
        }
    }

    private JSObject idsResult(IdList ids, boolean shuffle) {
        if (shuffle) {
            Random rnd = new Random();
            for (int i = ids.n - 1; i > 0; i--) {
                int j = rnd.nextInt(i + 1);
                long t = ids.a[i];
                ids.a[i] = ids.a[j];
                ids.a[j] = t;
            }
        }
        StringBuilder sb = new StringBuilder(ids.n * 7 + 16);
        for (int i = 0; i < ids.n; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(ids.a[i]);
        }
        JSObject r = new JSObject();
        r.put("csv", sb.toString());
        r.put("n", ids.n);
        return r;
    }

    // ------------------------------------------------------------------ SQLite: írás

    private static long execOne(SQLiteStatement st, String sql) {
        String u = sql.trim().toUpperCase(Locale.ROOT);
        if (u.startsWith("INSERT")) {
            return st.executeInsert();
        }
        if (u.startsWith("UPDATE") || u.startsWith("DELETE") || u.startsWith("REPLACE")) {
            return st.executeUpdateDelete();
        }
        st.execute();
        return 0;
    }

    /** INSERT / UPDATE / DELETE típusos paraméterekkel. Válasz: {changes} vagy INSERT-nél {id}. */
    @PluginMethod
    public void run(PluginCall call) {
        SQLiteDatabase db = need(call);
        if (db == null) {
            return;
        }
        SQLiteStatement st = null;
        try {
            String sql = call.getString("sql");
            st = db.compileStatement(sql);
            bindAll(st, call.getArray("params"));
            long v = execOne(st, sql);
            JSObject r = new JSObject();
            if (sql.trim().toUpperCase(Locale.ROOT).startsWith("INSERT")) {
                r.put("id", v);
            } else {
                r.put("changes", v);
            }
            call.resolve(r);
        } catch (Exception e) {
            call.reject(msg(e));
        } finally {
            if (st != null) {
                st.close();
            }
        }
    }

    /** Több utasítás egyetlen tranzakcióban: ops=[{sql, params}, ...]. Válasz: {results:[...]} (INSERT: azonosító, egyébként módosított sorok). */
    @PluginMethod
    public void batch(PluginCall call) {
        SQLiteDatabase db = need(call);
        if (db == null) {
            return;
        }
        try {
            JSArray ops = call.getArray("ops");
            JSArray results = new JSArray();
            db.beginTransaction();
            try {
                if (ops != null) {
                    for (int i = 0; i < ops.length(); i++) {
                        JSONObject op = ops.getJSONObject(i);
                        String sql = op.getString("sql");
                        SQLiteStatement st = db.compileStatement(sql);
                        try {
                            bindAll(st, op.optJSONArray("params"));
                            results.put(execOne(st, sql));
                        } finally {
                            st.close();
                        }
                    }
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            JSObject r = new JSObject();
            r.put("results", results);
            call.resolve(r);
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    /** Paraméter nélküli utasítás (pl. ALTER TABLE, CREATE INDEX). */
    @PluginMethod
    public void exec(PluginCall call) {
        SQLiteDatabase db = need(call);
        if (db == null) {
            return;
        }
        try {
            db.execSQL(call.getString("sql"));
            call.resolve();
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    /** Kis szövegfájl beolvasása (pl. tag_case_map.json). Ha nincs ilyen fájl: {text:"", exists:false}. */
    @PluginMethod
    public void readText(PluginCall call) {
        try {
            File f = new File(call.getString("path", ""));
            JSObject r = new JSObject();
            if (!f.isFile() || f.length() > 2_000_000L) {
                r.put("text", "");
                r.put("exists", false);
                call.resolve(r);
                return;
            }
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            try {
                byte[] buf = new byte[(int) f.length()];
                int off = 0;
                while (off < buf.length) {
                    int n = in.read(buf, off, buf.length - off);
                    if (n < 0) {
                        break;
                    }
                    off += n;
                }
                r.put("text", new String(buf, 0, off, java.nio.charset.StandardCharsets.UTF_8));
            } finally {
                in.close();
            }
            r.put("exists", true);
            call.resolve(r);
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    // ------------------------------------------------------------------ fájlok (biztonsági másolat az összevonás előtt)

    /** Fájl másolása ideiglenes névre, majd átnevezéssel; a célmappát létrehozza, a szabad helyet ellenőrzi. */
    @PluginMethod
    public void copyFile(PluginCall call) {
        File tmp = null;
        try {
            File src = new File(call.getString("src", ""));
            File dst = new File(call.getString("dst", ""));
            if (!src.isFile()) {
                call.reject("A másolandó fájl nem található: " + src.getPath());
                return;
            }
            if (dst.exists()) {
                call.reject("A célfájl már létezik: " + dst.getPath());
                return;
            }
            File parent = dst.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                call.reject("A mappa nem hozható létre: " + parent.getPath());
                return;
            }
            if (parent != null && parent.getUsableSpace() < src.length() + 64L * 1024L * 1024L) {
                call.reject("Nincs elég szabad hely a biztonsági másolathoz");
                return;
            }
            tmp = new File(dst.getPath() + ".tmp");
            java.io.FileInputStream in = new java.io.FileInputStream(src);
            try {
                java.io.FileOutputStream out = new java.io.FileOutputStream(tmp);
                try {
                    byte[] buf = new byte[1 << 16];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                    out.getFD().sync();
                } finally {
                    out.close();
                }
            } finally {
                in.close();
            }
            if (tmp.length() != src.length() || !tmp.renameTo(dst)) {
                tmp.delete();
                call.reject("A másolás nem sikerült: " + dst.getPath());
                return;
            }
            JSObject r = new JSObject();
            r.put("path", dst.getPath());
            r.put("size", dst.length());
            call.resolve(r);
        } catch (Exception e) {
            if (tmp != null && tmp.exists()) {
                tmp.delete();
            }
            call.reject(msg(e));
        }
    }

    /** Saját csomag áthelyezése (pl. Csere/telefonra_….db → Csere/beolvasva/). A cél nem létezhet. */
    @PluginMethod
    public void moveFile(PluginCall call) {
        try {
            File src = new File(call.getString("src", ""));
            File dst = new File(call.getString("dst", ""));
            if (!OWN_FILE.matcher(src.getName()).matches() && !TS_CSOMAG.matcher(src.getName()).matches()) {
                call.reject("Csak az app saját csomagja vagy időbélyeges csomag (pl. hb_2026-12-06_0645.db) helyezhető át");
                return;
            }
            if (!src.isFile()) {
                call.reject("A fájl nem található: " + src.getPath());
                return;
            }
            if (dst.exists()) {
                call.reject("A célfájl már létezik: " + dst.getPath());
                return;
            }
            File parent = dst.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                call.reject("A mappa nem hozható létre: " + parent.getPath());
                return;
            }
            if (!src.renameTo(dst)) {
                call.reject("Az áthelyezés nem sikerült: " + dst.getPath());
                return;
            }
            call.resolve();
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    /** A mappa fájljainak nevei (almappák nélkül). Ha nincs ilyen mappa: üres lista. */
    @PluginMethod
    public void listFiles(PluginCall call) {
        try {
            File dir = new File(call.getString("dir", ""));
            JSArray names = new JSArray();
            File[] list = dir.isDirectory() ? dir.listFiles() : null;
            if (list != null) {
                for (File f : list) {
                    if (f.isFile()) {
                        names.put(f.getName());
                    }
                }
            }
            JSObject r = new JSObject();
            r.put("files", names);
            call.resolve(r);
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    /** v1.10: időbélyeges csomag (a HunterBot v1.34 gyűjtőfájlja): hb_ÉÉÉÉ-HH-NN_ÓÓPP[_n].db – áthelyezhető (beolvasva/). */
    private static final Pattern TS_CSOMAG = Pattern.compile("^[a-z]{2}_\\d{4}-\\d\\d-\\d\\d_\\d{4}(_\\d+)?\\.db$");

    /** A saját fájlok törölhetők: biztonsági másolat (…_elotte_ / …_mentes_ ÉÉÉÉHHNN_ÓÓPP(PP).db) és beolvasott csomag. */
    private static final Pattern OWN_FILE = Pattern.compile(
            "^([A-Za-z0-9_]+_(elotte|mentes)_\\d{8}_\\d{4,6}|telefonra_[0-9_]+|laptopnak_[0-9_]+)\\.db$");

    @PluginMethod
    public void deleteFile(PluginCall call) {
        try {
            File f = new File(call.getString("path", ""));
            if (!OWN_FILE.matcher(f.getName()).matches()) {
                call.reject("Csak az app saját mentése vagy csomagja törölhető");
                return;
            }
            if (f.isFile() && !f.delete()) {
                call.reject("A fájl nem törölhető: " + f.getPath());
                return;
            }
            call.resolve();
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    // ------------------------------------------------------------------ megnyitás

    /** Webcím megnyitása az Android alapértelmezett böngészőjében. */
    @PluginMethod
    public void openUrl(PluginCall call) {
        try {
            String url = call.getString("url", "").trim();
            String low = url.toLowerCase(Locale.ROOT);
            if (!(low.startsWith("http://") || low.startsWith("https://"))) {
                call.reject("Csak http/https cím nyitható meg: " + url);
                return;
            }
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
            call.resolve();
        } catch (ActivityNotFoundException e) {
            call.reject("Nincs böngésző, amely megnyitná a címet");
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    // ------------------------------------------------------------------ szöveges fájl írása

    /** UTF-8 szövegfájl írása (a mappát létrehozza, a meglévő fájlt felülírja). */
    @PluginMethod
    public void writeText(PluginCall call) {
        try {
            String path = call.getString("path", "");
            String text = call.getString("text", "");
            if (path == null || path.isEmpty()) { call.reject("Nincs útvonal"); return; }
            File f = new File(path);
            File parent = f.getParentFile();
            if (parent != null) parent.mkdirs();
            try (FileOutputStream os = new FileOutputStream(f)) {
                os.write(text.getBytes(StandardCharsets.UTF_8));
            }
            JSObject o = new JSObject();
            o.put("size", f.length());
            call.resolve(o);
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    // ------------------------------------------------------------------ offline (MHTML) cikkek

    // A fájlnévben szereplő azonosító: ..._idHR<14 hexa>_...  (a Vivaldi MHTML Mentő így nevezi el a fájlokat)
    private static final Pattern MHTML_ID = Pattern.compile("_id(HR[0-9a-f]{14})_");
    private final Map<String, String> mhtmlIdx = new HashMap<>();
    private final List<File> mhtmlDirs = new ArrayList<>();
    private String mhtmlRoot = null;
    private long mhtmlSig = 0;

    private long mhtmlSignature(File root) {
        long sig = root.lastModified();
        for (File d : mhtmlDirs) sig = sig * 31 + d.lastModified();
        return sig;
    }

    /** A mappa (és almappái) fájlneveinek beolvasása; csak akkor fut újra, ha a mappa változott (vagy kérik). */
    private synchronized void ensureMhtmlIndex(File root, boolean force) {
        String key = root.getAbsolutePath();
        if (!force && key.equals(mhtmlRoot) && mhtmlSignature(root) == mhtmlSig) return;
        mhtmlIdx.clear();
        mhtmlDirs.clear();
        List<File> stack = new ArrayList<>();
        stack.add(root);
        while (!stack.isEmpty()) {
            File dir = stack.remove(stack.size() - 1);
            mhtmlDirs.add(dir);
            String[] names = dir.list();
            if (names == null) continue;
            for (String n : names) {
                String low = n.toLowerCase(Locale.ROOT);
                if (low.endsWith(".mhtml") || low.endsWith(".mht")) {
                    Matcher m = MHTML_ID.matcher(n);
                    if (m.find()) mhtmlIdx.put(m.group(1), new File(dir, n).getAbsolutePath());
                } else {
                    File sub = new File(dir, n);
                    if (sub.isDirectory()) stack.add(sub);          // csak a nem-MHTML nevekre kell fájlrendszer-lekérdezés
                }
            }
        }
        mhtmlRoot = key;
        mhtmlSig = mhtmlSignature(root);
    }

    /** A megadott azonosítókhoz tartozó MHTML fájlok megkeresése: {exists, count, found: {azonosító: útvonal}}. */
    @PluginMethod
    public void findMhtml(PluginCall call) {
        try {
            String dir = call.getString("dir", "");
            boolean refresh = Boolean.TRUE.equals(call.getBoolean("refresh", false));
            JSArray ids = call.getArray("ids");
            JSObject out = new JSObject();
            JSObject found = new JSObject();
            File root = new File(dir == null ? "" : dir);
            if (!root.isDirectory()) {
                out.put("exists", false);
                out.put("count", 0);
                out.put("found", found);
                call.resolve(out);
                return;
            }
            ensureMhtmlIndex(root, refresh);
            if (ids != null) {
                synchronized (this) {
                    for (int i = 0; i < ids.length(); i++) {
                        String id = ids.getString(i);
                        String p = mhtmlIdx.get(id);
                        if (p != null) found.put(id, p);
                    }
                }
            }
            out.put("exists", true);
            out.put("count", mhtmlIdx.size());
            out.put("found", found);
            call.resolve(out);
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    /** Fájl megnyitása az erre alkalmas alkalmazással (MHTML → böngésző), FileProvider-en át. */
    @PluginMethod
    public void openFile(PluginCall call) {
        try {
            String path = call.getString("path", "");
            File f = new File(path == null ? "" : path);
            if (!f.isFile()) { call.reject("Nincs ilyen fájl: " + path); return; }
            Uri uri = FileProvider.getUriForFile(getContext(), getContext().getPackageName() + ".fileprovider", f);
            String[] types = { "multipart/related", "application/x-mimearchive" };
            for (String t : types) {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(uri, t);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    getContext().startActivity(i);
                    call.resolve();
                    return;
                } catch (ActivityNotFoundException ignore) {
                    // a következő típussal próbáljuk
                }
            }
            call.reject("Nincs alkalmazás, amely megnyitná az MHTML fájlt");
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    // ------------------------------------------------------------------ 📡 Hír-Radar gyűjtő (v1.5)
    // A gyűjtés a GyujtoWorker-ben fut (WorkManager); ezek a metódusok csak beállítják, indítják, lekérdezik.

    /** A háttér-gyűjtő eseménye az appnak (kezd / halad / vege) – csak ha az app épp fut. */
    static void gyujtesEsemeny(String tipus, JSObject adat) {
        CikkPlugin p = peldany;
        if (p == null) {
            return;
        }
        try {
            adat.put("tipus", tipus);
            p.notifyListeners("gyujtes", adat);
        } catch (Exception ignored) {
            // az app közben bezárult
        }
    }

    private SharedPreferences gyujtoPrefs() {
        return getContext().getSharedPreferences(GyujtoWorker.PREFS, Context.MODE_PRIVATE);
    }

    /** Beállítások: be, orak, ertesites, hrPath, feedsPath; ujra=true: az időzítés újraszámolása. */
    @PluginMethod
    public void gyujtoBeallit(PluginCall call) {
        try {
            SharedPreferences sp = gyujtoPrefs();
            SharedPreferences.Editor ed = sp.edit();
            if (call.getBoolean("be") != null) {
                ed.putBoolean("be", Boolean.TRUE.equals(call.getBoolean("be")));
            }
            Integer orak = call.getInt("orak");
            if (orak != null) {
                ed.putInt("orak", Math.max(1, Math.min(12, orak)));
            }
            if (call.getBoolean("ertesites") != null) {
                ed.putBoolean("ertesites", Boolean.TRUE.equals(call.getBoolean("ertesites")));
            }
            String hr = call.getString("hrPath");
            if (hr != null && !hr.isEmpty()) {
                ed.putString("hrPath", hr);
            }
            String fp = call.getString("feedsPath");
            if (fp != null && !fp.isEmpty()) {
                ed.putString("feedsPath", fp);
            }
            ed.commit();
            long kov = GyujtoWorker.utemez(getContext(), Boolean.TRUE.equals(call.getBoolean("ujra", false)));
            JSObject r = gyujtoAllapotObj();
            r.put("kovetkezo", kov);
            call.resolve(r);
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    @PluginMethod
    public void gyujtoMost(PluginCall call) {
        try {
            if (GyujtoWorker.FUT.get()) {
                call.reject("Már fut egy gyűjtés");
                return;
            }
            GyujtoWorker.most(getContext());
            call.resolve();
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    @PluginMethod
    public void gyujtoLeallit(PluginCall call) {
        GyujtoWorker.leallit = true;
        call.resolve();
    }

    private JSObject gyujtoAllapotObj() {
        SharedPreferences sp = gyujtoPrefs();
        JSObject r = new JSObject();
        r.put("be", sp.getBoolean("be", false));
        r.put("orak", sp.getInt("orak", 2));
        r.put("ertesites", sp.getBoolean("ertesites", true));
        r.put("fut", GyujtoWorker.FUT.get());
        r.put("allapot", sp.getString("allapot", ""));
        r.put("kezdet", sp.getLong("kezdet", 0));
        r.put("kovetkezo", sp.getLong("kovetkezo", 0));
        r.put("utolso", sp.getString("utolso", ""));
        r.put("elozmeny", sp.getString("elozmeny", "[]"));
        r.put("ertesitesEngedely", ertesitesEngedve());
        r.put("akkuKivetel", akkuKivetelVan());
        r.put("pontosEngedely", GyujtoRiaszto.pontosEngedve(getContext()));   // v1.6.2
        r.put("riasztasSzolt", sp.getLong("riasztasSzolt", 0));
        r.put("pontos", sp.getBoolean("pontos", false));
        r.put("kimaradt", sp.getString("kimaradt", ""));           // v1.11: a legutóbbi kimaradás (idő, körök, ok)
        r.put("kimaradtIdo", sp.getLong("kimaradtIdo", 0));
        r.put("gyarto", Build.MANUFACTURER == null ? "" : Build.MANUFACTURER);
        return r;
    }

    /** v1.6.2: a „Riasztások és emlékeztetők” (pontos riasztás) beállítási oldala, ha a rendszer nem adta meg. */
    @PluginMethod
    public void pontosRiasztasEngedely(PluginCall call) {
        try {
            if (Build.VERSION.SDK_INT >= 31 && !GyujtoRiaszto.pontosEngedve(getContext())) {
                Intent i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getContext().getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(i);
            }
            JSObject r = new JSObject();
            r.put("granted", GyujtoRiaszto.pontosEngedve(getContext()));
            call.resolve(r);
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    @PluginMethod
    public void gyujtoAllapot(PluginCall call) {
        try {
            // v1.6.2: ha közben megadták a pontos riasztás engedélyét, az ébresztőt pontosra cseréljük
            SharedPreferences sp = getContext().getSharedPreferences(GyujtoWorker.PREFS, Context.MODE_PRIVATE);
            if (sp.getBoolean("be", false) && !sp.getBoolean("pontos", false) && GyujtoRiaszto.pontosEngedve(getContext())
                    && !GyujtoWorker.FUT.get()) {
                GyujtoWorker.utemez(getContext(), false);
            }
            // v1.11: ha egy kör kimaradt (és az őrszem sem pótolta), az app megnyitásakor pótol
            if (GyujtoWorker.potlasKell(sp)) {
                GyujtoWorker.kimaradtNaplo(getContext(), sp, "az app megnyitásakor");
                try {
                    GyujtoSzolgaltatas.indit(getContext(), "potlas");
                } catch (Exception e) {
                    GyujtoRiaszto.kor(getContext(), "potlas");
                }
            }
            call.resolve(gyujtoAllapotObj());
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    private boolean ertesitesEngedve() {
        try {
            if (Build.VERSION.SDK_INT >= 33
                    && ContextCompat.checkSelfPermission(getContext(), "android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
            return NotificationManagerCompat.from(getContext()).areNotificationsEnabled();
        } catch (Exception e) {
            return false;
        }
    }

    /** Android 13+: az értesítési engedély kérése (a rendszer párbeszédablaka). */
    @PluginMethod
    public void ertesitesEngedely(PluginCall call) {
        try {
            boolean van = ertesitesEngedve();
            if (!van && Build.VERSION.SDK_INT >= 33) {
                ActivityCompat.requestPermissions(getActivity(), new String[] {"android.permission.POST_NOTIFICATIONS"}, 7702);
            }
            JSObject r = new JSObject();
            r.put("granted", van);
            call.resolve(r);
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    private boolean akkuKivetelVan() {
        try {
            PowerManager pm = (PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(getContext().getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    /** Az akkumulátorkímélő alóli kivétel kérése (hogy a háttér-gyűjtés ne késsen / ne maradjon el). */
    @PluginMethod
    public void akkuKivetel(PluginCall call) {
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getContext().getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                getContext().startActivity(i);
            } catch (ActivityNotFoundException e) {
                Intent j = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                j.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(j);
            }
            call.resolve();
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    /** Az app saját rendszer-beállításai (pl. Xiaomi: Automatikus indítás, Akkumulátor: Nincs korlátozás). */
    @PluginMethod
    public void appBeallitasok(PluginCall call) {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getContext().getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
            call.resolve();
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    // v1.6: 📝 TARTALOMÍRÁS (a futtató: TartalomSzolgaltatas, a mag: Tartalom)
    // ══════════════════════════════════════════════════════════════════════════

    /** v1.8: a Triage eseménye az appnak (allapot / vege). */
    static void triageEsemeny(String tipus, JSObject adat) {
        CikkPlugin p = peldany;
        if (p == null) {
            return;
        }
        try {
            adat.put("tipus", tipus);
            p.notifyListeners("triage", adat);
        } catch (Exception ignored) {
            // az app közben bezárult
        }
    }

    private static final String[] TRIAGE_BOOL = {"forr_hr", "forr_hb", "forr_bm", "forr_naplo", "d_indok", "d_nelkul", "d_aiok",
        "cel_hr", "cel_hb", "cel_bm", "csakTartalom", "veletlen", "dontottekIs", "ai_openai", "ai_claude", "ai_gemini", "lepcsos"};
    private static final String[] TRIAGE_STR = {"hrPath", "hbPath", "bmPath", "naploPath", "triageDir",
        "m_openai", "m_claude", "m_gemini", "pm_openai", "pm_claude", "pm_gemini", "arak", "szabalySzuro", "lancIdk"};
    private static final Object[][] TRIAGE_INT = {{"adag", 100, 50000}, {"db", 1, 500000}, {"hasonlo", 0, 20},
        {"kerdesHatar", 0, 100}, {"kerdesMax", 0, 1000}, {"megjMax", 1, 100000}, {"lepcsoHatar", 0, 100},
        {"kerdesSzint", 1, 5}, {"lepcsoSzint", 1, 5}};

    /** v1.8: a 🧭 Triage beállításai (mind opcionális). */
    @PluginMethod
    public void triageBeallit(PluginCall call) {
        try {
            SharedPreferences.Editor ed = TriageSzolgaltatas.prefs(getContext()).edit();
            for (String k : TRIAGE_BOOL) {
                Boolean v = call.getBoolean(k);
                if (v != null) {
                    ed.putBoolean(k, v);
                }
            }
            for (String k : TRIAGE_STR) {
                String v = call.getString(k);
                if (v != null) {
                    ed.putString(k, v.trim());
                }
            }
            for (Object[] x : TRIAGE_INT) {
                Integer v = call.getInt((String) x[0]);
                if (v != null) {
                    ed.putInt((String) x[0], Math.max((Integer) x[1], Math.min((Integer) x[2], v)));
                }
            }
            ed.commit();
            call.resolve(TriageSzolgaltatas.allapot(getContext()));
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    @PluginMethod
    public void triageAllapot(PluginCall call) {
        try {
            call.resolve(TriageSzolgaltatas.allapot(getContext()));
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    /** v1.8: ▶ feladat = profil | javaslat | megjegyzes (előtér-szolgáltatásként, értesítéssel). */
    @PluginMethod
    public void triageIndit(PluginCall call) {
        try {
            if (TriageSzolgaltatas.fut()) {
                call.reject("Már fut egy Triage-feladat");
                return;
            }
            if (TriageSzolgaltatas.aik(getContext()).isEmpty()) {
                call.reject("Nincs bekapcsolt AI mentett kulccsal – a kulcsokat a 📝 Tartalom fülön mentheted");
                return;
            }
            Intent i = new Intent(getContext(), TriageSzolgaltatas.class);
            i.setAction(TriageSzolgaltatas.M_INDIT);
            i.putExtra("feladat", call.getString("feladat", "javaslat"));
            i.putExtra("indito", call.getString("indito", ""));              // v1.23: te | lanc
            ContextCompat.startForegroundService(getContext(), i);
            call.resolve();
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    @PluginMethod
    public void triageLeallit(PluginCall call) {
        TriageSzolgaltatas.Motor m = TriageSzolgaltatas.motor;
        if (m != null && m.isAlive()) {
            m.leallit("⏹ Leállítva");
        }
        call.resolve();
    }

    /** A tartalomírás eseménye az appnak (allapot / vege) – csak ha az app épp fut. */
    static void tartalomEsemeny(String tipus, JSObject adat) {
        CikkPlugin p = peldany;
        if (p == null) {
            return;
        }
        try {
            adat.put("tipus", tipus);
            p.notifyListeners("tartalom", adat);
        } catch (Exception ignored) {
            // az app közben bezárult
        }
    }

    private static final java.util.Set<String> AI_NEVEK = new java.util.HashSet<>(java.util.Arrays.asList("openai", "gemini", "claude"));

    /**
     * Beállítások mentése (mind opcionális): ai, modell, kulcs (+ kulcsAi: melyik AI-é; üres szöveg = törlés),
     * napiKeret, szalak, szovegKorlat, temak, cel (hr|bm|hb), hrPath, bmPath, hbPath, arBe, arKi ($ / 1M token);
     * v1.7: kotegelt (Claude kötegelt mód), kotegMeret (cikk / köteg), kotegKeret (kötegelt napi keret).
     */
    @PluginMethod
    public void tartalomBeallit(PluginCall call) {
        try {
            SharedPreferences sp = TartalomSzolgaltatas.prefs(getContext());
            SharedPreferences.Editor ed = sp.edit();
            String ai = call.getString("ai");
            if (ai != null && AI_NEVEK.contains(ai)) {
                ed.putString("ai", ai);
            }
            String modell = call.getString("modell");
            if (modell != null && !modell.trim().isEmpty()) {
                ed.putString("modell", modell.trim());
            }
            String kulcs = call.getString("kulcs");
            if (kulcs != null) {
                String kai = call.getString("kulcsAi", ai != null ? ai : sp.getString("ai", "openai"));
                if (kai != null && AI_NEVEK.contains(kai)) {
                    if (kulcs.trim().isEmpty()) {
                        ed.remove("kulcs_" + kai);
                    } else {
                        ed.putString("kulcs_" + kai, kulcs.trim());
                    }
                }
            }
            Integer nk = call.getInt("napiKeret");
            if (nk != null) {
                ed.putInt("napiKeret", Math.max(1, Math.min(100000, nk)));
            }
            Integer sz = call.getInt("szalak");
            if (sz != null) {
                ed.putInt("szalak", Math.max(1, Math.min(4, sz)));
            }
            Integer sk = call.getInt("szovegKorlat");
            if (sk != null) {
                ed.putInt("szovegKorlat", Math.max(1000, Math.min(50000, sk)));
            }
            String temak = call.getString("temak");
            if (temak != null) {
                ed.putString("temak", temak);
            }
            String cel = call.getString("cel");
            if ("hr".equals(cel) || "bm".equals(cel) || "hb".equals(cel)) {
                ed.putString("cel", cel);
            }
            String hb = call.getString("hbPath");
            if (hb != null && !hb.isEmpty()) {
                ed.putString("hbPath", hb);
            }
            Boolean kt = call.getBoolean("kotegelt");
            if (kt != null) {
                ed.putBoolean("kotegelt", kt);
            }
            Integer km = call.getInt("kotegMeret");
            if (km != null) {
                ed.putInt("kotegMeret", Math.max(100, Math.min(20000, km)));
            }
            Integer kk = call.getInt("kotegKeret");
            if (kk != null) {
                ed.putInt("kotegKeret", Math.max(100, Math.min(200000, kk)));
            }
            String hr = call.getString("hrPath");
            if (hr != null && !hr.isEmpty()) {
                ed.putString("hrPath", hr);
            }
            String bm = call.getString("bmPath");
            if (bm != null && !bm.isEmpty()) {
                ed.putString("bmPath", bm);
            }
            Double ab = call.getDouble("arBe");
            if (ab != null && ab >= 0) {
                ed.putFloat("arBe", ab.floatValue());
            }
            Double ak = call.getDouble("arKi");
            if (ak != null && ak >= 0) {
                ed.putFloat("arKi", ak.floatValue());
            }
            ed.commit();
            call.resolve(TartalomSzolgaltatas.allapot(getContext()));
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    /** ▶ Indítás: előtér-szolgáltatásként fut (állandó értesítéssel), zárolt képernyővel is. */
    @PluginMethod
    public void tartalomIndit(PluginCall call) {
        try {
            if (TartalomSzolgaltatas.fut()) {
                call.reject("Már fut a tartalomírás");
                return;
            }
            SharedPreferences sp = TartalomSzolgaltatas.prefs(getContext());
            Tartalom.Beallitas b = TartalomSzolgaltatas.beallitas(sp);
            if (b.kulcs.isEmpty()) {
                call.reject("Nincs megadva API-kulcs ehhez: " + b.ai);
                return;
            }
            String cel = sp.getString("cel", "hr");
            String path = TartalomSzolgaltatas.dbPath(sp, cel);
            if (path.isEmpty() || !new File(path).isFile()) {
                call.reject("Nincs meg az adatbázis: " + path);
                return;
            }
            if (sp.getBoolean("kotegelt", false)) {
                if (!"claude".equals(b.ai)) {
                    call.reject("A kötegelt mód csak Claude-dal működik – válaszd a Claude-ot, vagy kapcsold ki a kötegelt módot");
                    return;
                }
                int kk = sp.getInt("kotegKeret", 10000);
                if (TartalomSzolgaltatas.Stat.kotegNapDb() >= kk) {
                    call.reject("A mai kötegelt keret (" + kk + " cikk) már elfogyott – emeld meg, vagy holnap folytasd");
                    return;
                }
            } else {
                int keret = sp.getInt("napiKeret", 3000);
                if (TartalomSzolgaltatas.Stat.napDb() >= keret) {
                    call.reject("A mai keret (" + keret + " cikk) már elfogyott – emeld meg, vagy holnap folytasd");
                    return;
                }
            }
            Intent i = new Intent(getContext(), TartalomSzolgaltatas.class);
            i.setAction(TartalomSzolgaltatas.M_INDIT);
            ContextCompat.startForegroundService(getContext(), i);
            call.resolve();
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    /** v1.7: a kötegek ellenőrzése most (az eredmény beírása is), a háttérben; a végén az állapottal tér vissza. */
    @PluginMethod
    public void kotegEllenoriz(PluginCall call) {
        new Thread(() -> {
            try {
                int n = KotegWorker.ellenoriz(getContext(), new TartalomSzolgaltatas.AndroidHalozat(getContext()));
                JSObject r = TartalomSzolgaltatas.allapot(getContext());
                r.put("lezart", n);
                call.resolve(r);
            } catch (Throwable e) {
                call.reject(TartalomSzolgaltatas.hibaSzoveg(e));
            }
        }, "koteg-ellenor").start();
    }

    /** v1.7: egy köteg lemondása ({id}). */
    @PluginMethod
    public void kotegLemond(PluginCall call) {
        String id = call.getString("id", "");
        new Thread(() -> {
            try {
                KotegWorker.lemond(getContext(), new TartalomSzolgaltatas.AndroidHalozat(getContext()), id);
                call.resolve(TartalomSzolgaltatas.allapot(getContext()));
            } catch (Throwable e) {
                call.reject(TartalomSzolgaltatas.hibaSzoveg(e));
            }
        }, "koteg-lemond").start();
    }

    @PluginMethod
    public void tartalomSzunet(PluginCall call) {
        TartalomSzolgaltatas.Motor m = TartalomSzolgaltatas.motor;
        if (m != null && m.isAlive()) {
            m.szunet(Boolean.TRUE.equals(call.getBoolean("be", true)));
        }
        call.resolve();
    }

    @PluginMethod
    public void tartalomLeallit(PluginCall call) {
        TartalomSzolgaltatas.Motor m = TartalomSzolgaltatas.motor;
        if (m != null && m.isAlive()) {
            m.leallit("⏹ Leállítva");
        }
        call.resolve();
    }

    @PluginMethod
    public void tartalomAllapot(PluginCall call) {
        try {
            call.resolve(TartalomSzolgaltatas.allapot(getContext()));
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    /**
     * 🧪 Próba: egy cikk feldolgozása a mentett beállításokkal, MENTÉS NÉLKÜL (a modellek összehasonlításához).
     * url (opcionális; ha nincs: véletlen, még feldolgozatlan cikk a cél-adatbázisból), cim, forras.
     * A felhasznált tokenek a költségbe beszámítanak.
     */
    @PluginMethod
    public void tartalomProba(PluginCall call) {
        final String urlBe = call.getString("url", "");
        final String cimBe = call.getString("cim", "");
        final String forrasBe = call.getString("forras", "");
        final Context ctx = getContext();
        new Thread(() -> {
            JSObject r = new JSObject();
            try {
                SharedPreferences sp = TartalomSzolgaltatas.prefs(ctx);
                Tartalom.Beallitas b = TartalomSzolgaltatas.beallitas(sp);
                if (b.kulcs.isEmpty()) {
                    call.reject("Nincs megadva API-kulcs ehhez: " + b.ai);
                    return;
                }
                String cel = sp.getString("cel", "hr");
                String path = TartalomSzolgaltatas.dbPath(sp, cel);
                String url = urlBe;
                String cim = cimBe;
                String forras = forrasBe;
                if (url == null || url.isEmpty()) {
                    String[] x = probaCikk(path, cel);
                    if (x == null) {
                        call.reject("Nincs feldolgozandó cikk a " + ("bm".equals(cel) ? "bm.db" : "hr.db") + "-ben");
                        return;
                    }
                    url = x[0];
                    cim = x[1];
                    forras = x[2];
                }
                r.put("url", url);
                r.put("cim", cim);
                r.put("forras", forras);
                r.put("ai", b.ai);
                r.put("modell", b.modell);
                double arBe = sp.getFloat("arBe", 0f);
                double arKi = sp.getFloat("arKi", 0f);
                long t0 = System.currentTimeMillis();
                Map<String, String> cmap = TartalomSzolgaltatas.cmapBetolt(ctx, path.isEmpty() ? "/" : path);
                try {
                    Tartalom.Eredmeny e = Tartalom.feldolgoz(b, new TartalomSzolgaltatas.AndroidHalozat(ctx), url, cim, forras, cmap, null);
                    long mikro = Tartalom.koltsegMikro(e.tokenBe, e.tokenKi, arBe, arKi);
                    TartalomSzolgaltatas.Stat.hozzaad(0, 0, e.tokenBe, e.tokenKi, mikro);
                    r.put("ok", true);
                    r.put("kategoria", TartalomSzolgaltatas.katSzoveg(e));
                    r.put("cimkek", e.cimkek);
                    r.put("osszefoglalo", e.osszefoglalo);
                    r.put("pubDatum", e.pubDatum);
                    r.put("eredetiCim", e.eredetiCim);
                    r.put("tokenBe", e.tokenBe);
                    r.put("tokenKi", e.tokenKi);
                    r.put("mikro", mikro);
                    r.put("szovegHossz", e.szovegHossz);
                    r.put("msLetoltes", e.msLetoltes);
                    r.put("msAI", e.msAI);
                } catch (Tartalom.VeglegesHiba e) {
                    long mikro = Tartalom.koltsegMikro(e.tokenBe, e.tokenKi, arBe, arKi);
                    TartalomSzolgaltatas.Stat.hozzaad(0, 0, e.tokenBe, e.tokenKi, mikro);
                    r.put("ok", false);
                    r.put("hiba", "HIBA: " + e.getMessage());
                    r.put("tokenBe", e.tokenBe);
                    r.put("tokenKi", e.tokenKi);
                    r.put("mikro", mikro);
                } catch (Tartalom.AIHiba e) {
                    r.put("ok", false);
                    r.put("hiba", (e instanceof Tartalom.LealloHiba ? "⛔ " : "⚠️ AI-hiba: ") + e.getMessage());
                } catch (Tartalom.NincsNet e) {
                    r.put("ok", false);
                    r.put("hiba", "📡 Nincs internet: " + e.getMessage());
                }
                r.put("ms", System.currentTimeMillis() - t0);
                TartalomSzolgaltatas.Stat.ment(sp);
                call.resolve(r);
            } catch (Throwable e) {                             // v1.6.1: belső hiba se zárja be az appot
                call.reject("Belső hiba: " + TartalomSzolgaltatas.hibaSzoveg(e));
            }
        }, "tartalom-proba").start();
    }

    // ------------------------------------------------------------------ v1.9: 📝 egy cikk tartalma · 💾 MHTML a telefonon

    /** JS-szám → long. A Capacitor getLong csak Long-ot ad vissza, a kis számok viszont Integer-ként jönnek. */
    static Long idOlvas(PluginCall call, String nev) {
        JSObject d = call.getData();
        return d == null ? null : idOlvas(d.opt(nev));
    }

    static Long idOlvas(Object o) {
        if (o instanceof Number) return ((Number) o).longValue();
        if (o instanceof String) {
            try { return Long.parseLong(((String) o).trim()); } catch (NumberFormatException e) { return null; }
        }
        return null;
    }

    /**
     * 📝 Egy cikk tartalma (a 📝 Tartalom fül beállításaival), és beírás a cikkhez: path, id, felulir.
     * felulir = false: csak az üres mezőket tölti ki (mint a futás); true: a meglévő tartalmat is cseréli.
     */
    @PluginMethod
    public void tartalomEgy(PluginCall call) {
        final String path = call.getString("path", "");
        final Long idBe = idOlvas(call, "id");
        final boolean felulir = Boolean.TRUE.equals(call.getBoolean("felulir", false));
        final Context ctx = getContext();
        new Thread(() -> {
            JSObject r = new JSObject();
            try {
                if (path == null || path.isEmpty() || !new File(path).isFile()) {
                    call.reject("Nem találom az adatbázist: " + path);
                    return;
                }
                if (idBe == null) {
                    call.reject("Hibás cikk-azonosító");
                    return;
                }
                SharedPreferences sp = TartalomSzolgaltatas.prefs(ctx);
                Tartalom.Beallitas b = TartalomSzolgaltatas.beallitas(sp);
                if (b.kulcs.isEmpty()) {
                    call.reject("Nincs megadva API-kulcs ehhez: " + b.ai + " (⚙️ 📝 Tartalom fül)");
                    return;
                }
                String url;
                String cim;
                String forras;
                SQLiteDatabase db = SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
                try {
                    Cursor c = db.rawQuery("SELECT COALESCE(url, ''), COALESCE(NULLIF(orig_title, ''), title, ''), COALESCE(source, '') FROM bookmarks WHERE id = ?",
                            new String[] {String.valueOf(idBe)});
                    try {
                        if (!c.moveToFirst()) {
                            call.reject("A cikk már nincs az adatbázisban");
                            return;
                        }
                        url = c.getString(0);
                        cim = c.getString(1);
                        forras = c.getString(2);
                    } finally {
                        c.close();
                    }
                    if (url.isEmpty()) {
                        call.reject("A cikknek nincs webcíme");
                        return;
                    }
                    r.put("ai", b.ai);
                    r.put("modell", b.modell);
                    double arBe = sp.getFloat("arBe", 0f);
                    double arKi = sp.getFloat("arKi", 0f);
                    long t0 = System.currentTimeMillis();
                    Map<String, String> cmap = TartalomSzolgaltatas.cmapBetolt(ctx, path);
                    try {
                        Tartalom.Eredmeny e = Tartalom.feldolgoz(b, new TartalomSzolgaltatas.AndroidHalozat(ctx), url, cim, forras, cmap, null);
                        long mikro = Tartalom.koltsegMikro(e.tokenBe, e.tokenKi, arBe, arKi);
                        TartalomSzolgaltatas.Stat.hozzaad(1, 0, e.tokenBe, e.tokenKi, mikro);
                        for (int prob = 0; ; prob++) {
                            try {
                                TartalomSzolgaltatas.Motor.irDb(db, cmap, idBe, e, null, felulir);
                                break;
                            } catch (android.database.sqlite.SQLiteDatabaseLockedException x) {
                                if (prob >= 7) {
                                    throw x;
                                }
                                Thread.sleep(2000);
                            }
                        }
                        r.put("ok", true);
                        r.put("kategoria", TartalomSzolgaltatas.katSzoveg(e));
                        r.put("cimkek", e.cimkek);
                        r.put("osszefoglalo", e.osszefoglalo);
                        r.put("mikro", mikro);
                    } catch (Tartalom.VeglegesHiba e) {
                        long mikro = Tartalom.koltsegMikro(e.tokenBe, e.tokenKi, arBe, arKi);
                        TartalomSzolgaltatas.Stat.hozzaad(0, 1, e.tokenBe, e.tokenKi, mikro);
                        r.put("ok", false);
                        r.put("hiba", "HIBA: " + e.getMessage());
                        r.put("mikro", mikro);
                    } catch (Tartalom.AIHiba e) {
                        r.put("ok", false);
                        r.put("hiba", (e instanceof Tartalom.LealloHiba ? "⛔ " : "⚠️ AI-hiba: ") + e.getMessage());
                        r.put("leallo", e instanceof Tartalom.LealloHiba);
                    } catch (Tartalom.NincsNet e) {
                        r.put("ok", false);
                        r.put("hiba", "📡 Nincs internet: " + e.getMessage());
                        r.put("nincsNet", true);
                    }
                    r.put("ms", System.currentTimeMillis() - t0);
                } finally {
                    db.close();
                }
                TartalomSzolgaltatas.Stat.ment(sp);
                call.resolve(r);
            } catch (Throwable e) {
                call.reject("Belső hiba: " + TartalomSzolgaltatas.hibaSzoveg(e));
            }
        }, "tartalom-egy").start();
    }

    /**
     * 💾 Egy oldal mentése MHTML-be a telefonon: url, dir, fajlnev (vagy id + datum + cim), rulesPath, reklamPath és a
     * kapcsolók (varasMp, idokorlatMp, reklam, sutiSzolg, sutiGombok, tisztit, gorget, asztali, lathato).
     * Közben „mhtml” eseményben jelzi a lépéseket.
     */
    @PluginMethod
    public void mhtmlMent(PluginCall call) {
        try {
            String url = call.getString("url", "");
            String dir = call.getString("dir", "");
            if (url == null || !url.matches("(?i)^https?://.+")) {
                call.reject("Érvénytelen webcím");
                return;
            }
            if (dir == null || dir.isEmpty()) {
                call.reject("Nincs megadva az MHTML mappa");
                return;
            }
            String nev = call.getString("fajlnev", "");
            if (nev == null || nev.isEmpty()) {
                nev = MhtmlMento.fajlnev(call.getString("datum", ""), call.getString("cim", ""), call.getString("id", "x"), url);
            }
            if (MhtmlTanito.fut()) {
                call.reject("A 👆 tanító mód fut – előbb zárd be");
                return;
            }
            MhtmlMento.Beall b = new MhtmlMento.Beall();
            b.varasMs = (int) Math.round(Math.max(0, Math.min(60, call.getDouble("varasMp", 2.0))) * 1000);
            b.idokorlatMs = (int) Math.round(Math.max(10, Math.min(300, call.getDouble("idokorlatMp", 45.0))) * 1000);
            b.reklam = !Boolean.FALSE.equals(call.getBoolean("reklam", true));
            b.sutiSzolg = Boolean.TRUE.equals(call.getBoolean("sutiSzolg", false));
            b.sutiGombok = !Boolean.FALSE.equals(call.getBoolean("sutiGombok", true));
            b.tisztit = !Boolean.FALSE.equals(call.getBoolean("tisztit", true));
            b.gorget = !Boolean.FALSE.equals(call.getBoolean("gorget", true));
            b.asztali = !Boolean.FALSE.equals(call.getBoolean("asztali", true));
            b.lathato = Boolean.TRUE.equals(call.getBoolean("lathato", false));
            String rp = call.getString("rulesPath", "");
            String kp = call.getString("reklamPath", "");
            List<MhtmlMento.Szabaly> sz = MhtmlMento.szabalyok(MhtmlMento.olvas(rp == null || rp.isEmpty() ? null : new File(rp)));
            b.sajatReklam = MhtmlMento.domainLista(MhtmlMento.olvas(kp == null || kp.isEmpty() ? null : new File(kp)));
            final File cel = new File(dir, nev);
            final String dirKulcs = new File(dir).getAbsolutePath();
            boolean ok = MhtmlMento.indit(getActivity(), b, sz, url, cel, lepes -> {
                JSObject o = new JSObject();
                o.put("lepes", lepes);
                notifyListeners("mhtml", o);
            }, e -> {
                if (e.ok) {
                    Matcher m = MHTML_ID.matcher(cel.getName());
                    if (m.find()) {
                        synchronized (this) {
                            if (dirKulcs.equals(mhtmlRoot)) {
                                mhtmlIdx.put(m.group(1), cel.getAbsolutePath());
                            }
                        }
                    }
                }
                JSObject r = new JSObject();
                r.put("ok", e.ok);
                r.put("hiba", e.hiba);
                r.put("fajl", e.fajl);
                r.put("bajt", e.bajt);
                r.put("ms", e.ms);
                r.put("blokkolt", e.blokkolt);
                r.put("kattintas", e.kattintas);
                r.put("eltuntetett", e.eltuntetett);
                r.put("http", e.http);
                r.put("idokorlat", e.idokorlat);
                r.put("naplo", e.naplo);
                r.put("szabaly", MhtmlMento.illo(sz, MhtmlMento.hostOf(url)).size());
                call.resolve(r);
            });
            if (!ok) {
                call.reject("Már fut egy MHTML mentés");
            }
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    /** A rules.txt állapota: van-e, hány szabály, mely domainekre. */
    @PluginMethod
    public void mhtmlSzabalyok(PluginCall call) {
        String rp = call.getString("rulesPath", "");
        File f = new File(rp == null ? "" : rp);
        List<MhtmlMento.Szabaly> sz = MhtmlMento.szabalyok(MhtmlMento.olvas(f));
        JSObject r = new JSObject();
        r.put("van", f.isFile());
        r.put("db", sz.size());
        java.util.LinkedHashSet<String> d = new java.util.LinkedHashSet<>();
        for (MhtmlMento.Szabaly x : sz) {
            d.add(x.domain);
        }
        r.put("domainek", String.join(", ", d));
        call.resolve(r);
    }

    /** Véletlen, még feldolgozatlan (lehetőleg eldöntetlen) cikk: url, cím, forrás. */
    private static String[] probaCikk(String path, String cel) {
        if (path == null || path.isEmpty() || !new File(path).isFile()) {
            return null;
        }
        SQLiteDatabase db = SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
        try {
            long min = 0;
            long max = 0;
            Cursor c = db.rawQuery("SELECT MIN(id), MAX(id) FROM bookmarks", null);
            try {
                if (c.moveToFirst()) {
                    min = c.getLong(0);
                    max = c.getLong(1);
                }
            } finally {
                c.close();
            }
            long r = min + (long) (new Random().nextDouble() * Math.max(1, max - min + 1));
            String felt = TartalomSzolgaltatas.feltetel(cel);
            String[][] kerdesek = {
                {"SELECT url, COALESCE(NULLIF(orig_title, ''), title, ''), COALESCE(source, '') FROM bookmarks WHERE id >= ? AND "
                    + felt + " AND COALESCE(decision, '') = '' ORDER BY id LIMIT 1", String.valueOf(r)},
                {"SELECT url, COALESCE(NULLIF(orig_title, ''), title, ''), COALESCE(source, '') FROM bookmarks WHERE id >= ? AND "
                    + felt + " AND COALESCE(decision, '') = '' ORDER BY id LIMIT 1", String.valueOf(min)},
                {"SELECT url, COALESCE(NULLIF(orig_title, ''), title, ''), COALESCE(source, '') FROM bookmarks WHERE id >= ? AND "
                    + felt + " ORDER BY id LIMIT 1", String.valueOf(min)},
            };
            for (String[] k : kerdesek) {
                Cursor q = db.rawQuery(k[0], new String[] {k[1]});
                try {
                    if (q.moveToFirst()) {
                        return new String[] {q.getString(0), q.getString(1), q.getString(2)};
                    }
                } finally {
                    q.close();
                }
            }
            return null;
        } finally {
            db.close();
        }
    }

    // ------------------------------------------------------------------ v1.14: tömeges MHTML – akku, fényerő, értesítés, napló

    /** Akku: töltöttség (%) és hogy töltőn van-e (a tömeges MHTML leállási feltételeihez). */
    @PluginMethod
    public void eszkozAllapot(PluginCall call) {
        JSObject r = new JSObject();
        try {
            Intent i = getContext().registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int szint = i == null ? -1 : i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
            int skala = i == null ? 100 : i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
            int dugo = i == null ? 0 : i.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0);
            int all = i == null ? -1 : i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1);
            r.put("akku", szint < 0 || skala <= 0 ? -1 : Math.round(szint * 100f / skala));
            r.put("tolt", dugo != 0 || all == android.os.BatteryManager.BATTERY_STATUS_CHARGING
                    || all == android.os.BatteryManager.BATTERY_STATUS_FULL);
        } catch (Exception e) {
            r.put("akku", -1);
            r.put("tolt", false);
        }
        call.resolve(r);
    }

    /** Az app ablakának fényereje: 0,01…1 · negatív = a rendszer beállítása (a fekete képernyős módhoz). */
    @PluginMethod
    public void fenyero(PluginCall call) {
        final double v = call.getDouble("ertek", -1.0);
        final android.app.Activity a = getActivity();
        if (a == null) {
            call.reject("Nincs ablak");
            return;
        }
        a.runOnUiThread(() -> {
            try {
                android.view.WindowManager.LayoutParams lp = a.getWindow().getAttributes();
                lp.screenBrightness = v < 0 ? android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                        : (float) Math.max(0.01, Math.min(1.0, v));
                a.getWindow().setAttributes(lp);
                call.resolve();
            } catch (Exception e) {
                call.reject(msg(e));
            }
        });
    }

    /** A tömeges MHTML-mentés értesítése (hang = a rendszer értesítési hangjával). */
    @PluginMethod
    public void mhtmlErtesit(PluginCall call) {
        String cim = call.getString("cim", "💾 MHTML");
        String szoveg = call.getString("szoveg", "");
        boolean hang = Boolean.TRUE.equals(call.getBoolean("hang", true));
        Context ctx = getContext();
        String csat = hang ? "mhtml_hang" : "mhtml";
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26 && nm != null) {
                android.app.NotificationChannel ch = new android.app.NotificationChannel(csat,
                        hang ? "MHTML-mentés (hanggal)" : "MHTML-mentés",
                        hang ? android.app.NotificationManager.IMPORTANCE_DEFAULT : android.app.NotificationManager.IMPORTANCE_LOW);
                nm.createNotificationChannel(ch);
            }
            androidx.core.app.NotificationCompat.Builder b = new androidx.core.app.NotificationCompat.Builder(ctx, csat)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(cim)
                    .setContentText(szoveg)
                    .setStyle(new androidx.core.app.NotificationCompat.BigTextStyle().bigText(szoveg))
                    .setAutoCancel(true);
            Intent i = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
            if (i != null) {
                b.setContentIntent(android.app.PendingIntent.getActivity(ctx, 0, i,
                        android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT));
            }
            NotificationManagerCompat.from(ctx).notify(7314, b.build());
            call.resolve();
        } catch (SecurityException e) {
            call.reject("Nincs értesítési engedély");
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    /** Sorok a Naplok/mhtml_ÉÉÉÉ-HH.txt végére (dbPath: bármelyik adatbázis útvonala – mellette a Naplok mappa). */
    @PluginMethod
    public void mhtmlNaplo(PluginCall call) {
        try {
            JSArray a = call.getArray("sorok");
            List<String> l = new ArrayList<>();
            for (int i = 0; a != null && i < a.length(); i++) {
                l.add(a.getString(i));
            }
            boolean ok = NaploFajl.ir(NaploFajl.mappa(call.getString("dbPath", "")), "mhtml", System.currentTimeMillis(),
                    "# Cikkek – tömeges MHTML-mentés naplója (havonta új fájl)", l.toArray(new String[0]));
            JSObject r = new JSObject();
            r.put("ok", ok);
            call.resolve(r);
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    // ------------------------------------------------------------------ v1.15: 👆 tanító mód (MhtmlTanito)

    /** Az oldal megnyitása tanító módban; az események: „tanito” ({tipus: betoltve | valasztas | lepes | hiba, adat}). */
    @PluginMethod
    public void tanitoIndit(PluginCall call) {
        String url = call.getString("url", "");
        if (url == null || !url.matches("(?i)^https?://.+")) {
            call.reject("Érvénytelen webcím");
            return;
        }
        MhtmlMento.Beall b = new MhtmlMento.Beall();
        b.reklam = !Boolean.FALSE.equals(call.getBoolean("reklam", true));
        b.sutiSzolg = Boolean.TRUE.equals(call.getBoolean("sutiSzolg", false));
        String kp = call.getString("reklamPath", "");
        b.sajatReklam = MhtmlMento.domainLista(MhtmlMento.olvas(kp == null || kp.isEmpty() ? null : new File(kp)));
        boolean ok = MhtmlTanito.indit(getActivity(), b, url, (tipus, adat) -> {
            JSObject o = new JSObject();
            o.put("tipus", tipus);
            o.put("adat", adat);
            notifyListeners("tanito", o);
        });
        if (!ok) {
            call.reject(MhtmlTanito.fut() ? "A tanító mód már fut" : "Épp fut egy MHTML-mentés – várd meg");
            return;
        }
        JSObject r = new JSObject();
        float dens = getContext().getResources().getDisplayMetrics().density;
        r.put("magassag", Math.round(MhtmlTanito.nezetMagassag(getActivity()) / dens));   // CSS px: ez alá jön a panel
        call.resolve(r);
    }

    /** mit: szulo · kattint · elrejt (kijelolo) · ujra. Válasz: { json } – a JS-oldal eredménye szövegként. */
    @PluginMethod
    public void tanitoMuvelet(PluginCall call) {
        MhtmlTanito.muvelet(call.getString("mit", ""), call.getString("kijelolo", ""), json -> {
            JSObject r = new JSObject();
            r.put("json", json);
            call.resolve(r);
        });
    }

    @PluginMethod
    public void tanitoBezar(PluginCall call) {
        MhtmlTanito.bezar();
        call.resolve();
    }

    /** Egy sor a rules.txt végére (ha nincs, létrejön). */
    @PluginMethod
    public void szabalyHozzaad(PluginCall call) {
        try {
            File f = new File(call.getString("path", ""));
            String sor = call.getString("sor", "").replaceAll("[\\r\\n]+", " ").trim();
            if (sor.isEmpty()) {
                call.reject("Üres szabály");
                return;
            }
            String regi = f.isFile() ? MhtmlMento.olvas(f) : "";
            String uj = (regi == null || regi.isEmpty() || regi.endsWith("\n") ? "" : "\n") + sor + "\n";
            if (f.getParentFile() != null) {
                f.getParentFile().mkdirs();
            }
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(f, true)) {
                o.write(uj.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            call.resolve();
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    // ------------------------------------------------------------------ v1.16: 🧩 szabályok szerinti Triage és tartalom

    /** Szabályonként: a javaslatra kijelölt fájlok eldöntetlen cikkei és ebből a javaslatra várók ({nev: [eldöntetlen, vár]}). */
    @PluginMethod
    public void triageSzabalySzamok(PluginCall call) {
        new Thread(() -> {
            try {
                JSObject r = new JSObject();
                for (Map.Entry<String, int[]> e : TriageSzolgaltatas.szabalySzamok(getContext()).entrySet()) {
                    JSArray a = new JSArray();
                    for (int x : e.getValue()) {
                        a.put(x);
                    }
                    r.put(e.getKey(), a);
                }
                JSObject o = new JSObject();
                o.put("szamok", r);
                call.resolve(o);
            } catch (Exception e) {
                call.reject(msg(e));
            }
        }, "szabaly-szamok").start();
    }

    /** v1.19: 🔄 a szolgáltató aktuális (szöveges) modelljei – a 📝 Tartalom fülön mentett kulccsal. {modellek: [{id, nev}]} */
    @PluginMethod
    public void modellLista(PluginCall call) {
        String ai = call.getString("ai", "");
        new Thread(() -> {
            try {
                String kulcs = TartalomSzolgaltatas.prefs(getContext()).getString("kulcs_" + ai, "").trim();
                if (kulcs.isEmpty()) {
                    call.reject("Nincs mentett kulcs ehhez az AI-hoz (📝 Tartalom fül)");
                    return;
                }
                JSArray a = new JSArray();
                for (ModellLista.Modell m : ModellLista.lekerdez(ai, kulcs, ModellLista.HALOZAT)) {
                    JSObject o = new JSObject();
                    o.put("id", m.id);
                    o.put("nev", m.nev);
                    a.put(o);
                }
                JSObject r = new JSObject();
                r.put("modellek", a);
                call.resolve(r);
            } catch (Exception e) {
                call.reject(msg(e));
            }
        }, "modell-lista").start();
    }

    /** v1.20 ② 📋 szabály-javaslat: a kijelölt szabályok kivétel-szó nélküli cikkei „🗑 törölni · 5” javaslatot kapnak (AI nélkül). */
    @PluginMethod
    public void triageSzabalyJavaslat(PluginCall call) {
        if (TriageSzolgaltatas.fut()) {
            call.reject("Fut egy Triage-feladat – várd meg a végét");
            return;
        }
        new Thread(() -> {
            try {
                JSObject r = new JSObject();
                long n = 0;
                for (Map.Entry<String, Integer> e : TriageSzolgaltatas.szabalyJavaslat(getContext()).entrySet()) {
                    r.put(e.getKey(), e.getValue());
                    n += e.getValue();
                }
                JSObject o = new JSObject();
                o.put("fajlok", r);
                o.put("db", n);
                call.resolve(o);
            } catch (Exception e) {
                call.reject(msg(e));
            }
        }, "szabaly-javaslat").start();
    }

    /** v1.23: 🗂 a kategóriákról hozott döntések számai: {torolheto, ai, kell}. */
    @PluginMethod
    public void triageKategoriaSzamok(PluginCall call) {
        new Thread(() -> {
            try {
                int[] n = TriageSzolgaltatas.kategoriaSzamok(getContext());
                JSObject o = new JSObject();
                o.put("torolheto", n[0]);
                o.put("ai", n[1]);
                o.put("kell", n[2]);
                call.resolve(o);
            } catch (Exception e) {
                call.reject(msg(e));
            }
        }, "kategoria-szamok").start();
    }

    /** v1.23 ② 🗂: a csupa 🗑 kategóriájú cikkek „törölni · 5” javaslatot kapnak (AI nélkül). */
    @PluginMethod
    public void triageKategoriaJavaslat(PluginCall call) {
        if (TriageSzolgaltatas.fut()) {
            call.reject("Fut egy Triage-feladat – várd meg a végét");
            return;
        }
        new Thread(() -> {
            try {
                long n = 0;
                for (int x : TriageSzolgaltatas.kategoriaJavaslat(getContext()).values()) {
                    n += x;
                }
                JSObject o = new JSObject();
                o.put("db", n);
                call.resolve(o);
            } catch (Exception e) {
                call.reject(msg(e));
            }
        }, "kategoria-javaslat").start();
    }

    // ══════════════════════════════════════════════════════════════════════════
    // v1.21: 🗂 KATEGÓRIÁK (a mag: Kategoria)
    // ══════════════════════════════════════════════════════════════════════════

    /** A hívásban átadott, létező adatbázisfájlok: {hr, bm, hb} → útvonal. */
    private static Map<String, String> katFajlok(PluginCall call) {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        for (String k : new String[] {"hr", "bm", "hb"}) {
            String p = call.getString(k);
            if (p != null && !p.isEmpty() && new File(p).isFile()) {
                m.put(k, p);
            }
        }
        return m;
    }

    private void katEsemeny(String tipus, JSObject o) {
        try {
            o.put("tipus", tipus);
            notifyListeners("kategoria", o);
        } catch (Exception ignored) {
            // az app közben bezárult
        }
    }

    /** 🔎 Kulcsszavas besorolás a háttérben ({hr, bm, hb: útvonal, lista, mind}); események: kategoria / halad, vege. */
    @PluginMethod
    public void kategoriaIndit(PluginCall call) {
        if (Kategoria.fut()) {
            call.reject("Már fut egy besorolás");
            return;
        }
        final Map<String, String> fajlok = katFajlok(call);
        final Kategoria.Motor m = Kategoria.motor(new File(call.getString("lista", "")));
        final boolean mind = Boolean.TRUE.equals(call.getBoolean("mind", false));
        if (m == null) {
            call.reject("A kategória-lista (" + Kategoria.FAJL + ") nem olvasható");
            return;
        }
        new Thread(() -> {
            JSObject v = new JSObject();
            long t0 = System.currentTimeMillis();
            try {
                long[] r = Kategoria.futtat(fajlok, m, mind, (db, kesz, ossz, talalt) -> {
                    JSObject h = new JSObject();
                    h.put("db", db);
                    h.put("kesz", kesz);
                    h.put("ossz", ossz);
                    h.put("talalt", talalt);
                    katEsemeny("halad", h);
                });
                v.put("vizsgalt", r[0]);
                v.put("talalt", r[1]);
                v.put("valtozott", r[2]);
                v.put("leallitva", r[3] == 1);
            } catch (Exception e) {
                v.put("hiba", msg(e));
            }
            v.put("ms", System.currentTimeMillis() - t0);
            katEsemeny("vege", v);
        }, "kategoria").start();
        call.resolve(new JSObject());
    }

    @PluginMethod
    public void kategoriaLeallit(PluginCall call) {
        Kategoria.leallit();
        call.resolve(new JSObject());
    }

    /** Darabszámok fájlonként: {fut, fajlok: {hr: {"#ossz": …, "Régészet": …}}}. */
    @PluginMethod
    public void kategoriaDarab(PluginCall call) {
        final Map<String, String> fajlok = katFajlok(call);
        new Thread(() -> {
            try {
                JSObject o = new JSObject();
                for (Map.Entry<String, String> e : fajlok.entrySet()) {
                    JSObject d = new JSObject();
                    for (Map.Entry<String, Long> x : Kategoria.darab(e.getValue()).entrySet()) {
                        d.put(x.getKey(), (long) x.getValue());
                    }
                    o.put(e.getKey(), d);
                }
                JSObject r = new JSObject();
                r.put("fut", Kategoria.fut());
                r.put("fajlok", o);
                call.resolve(r);
            } catch (Exception e) {
                call.reject(msg(e));
            }
        }, "kategoria-darab").start();
    }

    /** Átnevezés / összevonás / törlés minden cikken ({hr, bm, hb, regi, uj}). */
    @PluginMethod
    public void kategoriaCsere(PluginCall call) {
        final Map<String, String> fajlok = katFajlok(call);
        final String regi = call.getString("regi", "");
        final String uj = call.getString("uj", "");
        new Thread(() -> {
            try {
                JSObject r = new JSObject();
                r.put("db", Kategoria.csere(fajlok, regi, uj));
                call.resolve(r);
            } catch (Exception e) {
                call.reject(msg(e));
            }
        }, "kategoria-csere").start();
    }

    // ── v1.22: 🤖 besorolás AI-val (KategoriaAI) ──

    /** {fut, most, kulcs, atlag, kotegek (csak a kategóriásak, JSON), ellenorizve, proba} */
    private JSObject katAiAllapot() {
        SharedPreferences sp = TartalomSzolgaltatas.prefs(getContext());
        JSObject r = new JSObject();
        r.put("fut", KategoriaAI.fut());
        r.put("most", KategoriaAI.most());
        r.put("kulcs", !sp.getString("kulcs_claude", "").trim().isEmpty());
        JSObject atl = new JSObject();                   // {"hr1": "150.2|18.4"}: mért token / cikk (be | ki)
        for (String c : new String[] {"hr", "bm", "hb"}) {
            for (int m = 0; m <= 2; m++) {
                String a = sp.getString("katAi_" + c + m, "");
                if (!a.isEmpty()) {
                    atl.put(c + m, a);
                }
            }
        }
        r.put("atlag", atl);
        List<Object> l = new ArrayList<>();
        for (Map<String, Object> k : KotegWorker.lista(sp)) {
            if (KotegWorker.kat(k)) {
                l.add(k);
            }
        }
        r.put("kotegek", Tartalom.Json.ir(l));
        r.put("ellenorizve", sp.getLong("kotegEllenorizve", 0));
        r.put("proba", new File(KotegWorker.mappa(getContext()), KategoriaAI.PROBA_FAJL).isFile());
        return r;
    }

    @PluginMethod
    public void kategoriaAiAllapot(PluginCall call) {
        try {
            call.resolve(katAiAllapot());
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    /** Indítás a háttérben: {db, path, lista, modell, arBe, arKi, bizonytalan, mit (0–2), proba, darab}; események: kategoria / aiHalad, aiVege. */
    @PluginMethod
    public void kategoriaAiIndit(PluginCall call) {
        final Context ctx = getContext();
        final SharedPreferences sp = TartalomSzolgaltatas.prefs(ctx);
        final String cel = call.getString("db", "");
        final String path = call.getString("path", "");
        final boolean proba = Boolean.TRUE.equals(call.getBoolean("proba", false));
        final boolean biz = Boolean.TRUE.equals(call.getBoolean("bizonytalan", false));
        final long darab = Math.round(call.getDouble("darab", 0.0));
        final int mit = (int) Math.max(0, Math.min(2, Math.round(call.getDouble("mit", 1.0))));
        final double arBe = call.getDouble("arBe", 0.0);
        final double arKi = call.getDouble("arKi", 0.0);
        final Tartalom.Beallitas b = new Tartalom.Beallitas();
        b.ai = "claude";
        b.modell = call.getString("modell", "");
        b.kulcs = sp.getString("kulcs_claude", "").trim();
        final List<Kategoria.Kat> katok;
        try {
            katok = Kategoria.beolvas(TriageSzolgaltatas.olvas(new File(call.getString("lista", ""))));
        } catch (Exception e) {
            call.reject("A kategória-lista (" + Kategoria.FAJL + ") nem olvasható");
            return;
        }
        if (b.kulcs.isEmpty()) {
            call.reject("Nincs mentett Claude-kulcs (⚙️ 🧠 AI-beállítások)");
            return;
        }
        if (katok.isEmpty() || b.modell.isEmpty() || !new File(path).isFile() || (!proba && darab < 1)) {
            call.reject(katok.isEmpty() ? "Üres a kategória-lista" : "Hiányos beállítás (modell, adatbázis vagy darabszám)");
            return;
        }
        try {
            KategoriaAI.foglal();
        } catch (IllegalStateException e) {
            call.reject(e.getMessage());
            return;
        }
        new Thread(() -> {
            JSObject v = new JSObject();
            v.put("proba", proba);
            v.put("db", cel);
            KategoriaAI.Figyelo f = (sz, kesz, ossz) -> {
                KategoriaAI.most(sz + ": " + kesz + " / " + ossz);
                JSObject h = new JSObject();
                h.put("szoveg", sz);
                h.put("kesz", kesz);
                h.put("ossz", ossz);
                katEsemeny("aiHalad", h);
            };
            try {
                Tartalom.Halozat h = new TartalomSzolgaltatas.AndroidHalozat(ctx);
                if (proba) {
                    KategoriaAI.proba(KotegWorker.mappa(ctx), cel, path, katok, biz, mit, b, h, arBe, arKi, sp, f);
                } else {
                    long[] r = KategoriaAI.kuld(ctx, cel, path, katok, darab, biz, mit, b, h, arBe, arKi, sp, f);
                    v.put("kuldve", r[0]);
                    v.put("koteg", r[1]);
                }
            } catch (Throwable e) {
                v.put("hiba", KategoriaAI.uzenet(e));
            } finally {
                KategoriaAI.vege();
            }
            katEsemeny("aiVege", v);
        }, "kategoria-ai").start();
        call.resolve(new JSObject());
    }

    @PluginMethod
    public void kategoriaAiLeallit(PluginCall call) {
        KategoriaAI.leallit();
        call.resolve(new JSObject());
    }

    /** A legutóbbi próba: muvelet = olvas → {json} · beir ({path}) → {db} · torol. */
    @PluginMethod
    public void kategoriaAiProba(PluginCall call) {
        final String mit = call.getString("muvelet", "olvas");
        final String path = call.getString("path", "");
        final File mappa = KotegWorker.mappa(getContext());
        new Thread(() -> {
            try {
                File pf = new File(mappa, KategoriaAI.PROBA_FAJL);
                JSObject r = new JSObject();
                if ("beir".equals(mit)) {
                    r.put("db", KategoriaAI.probaBeir(mappa, path));
                } else if ("torol".equals(mit)) {
                    Koteg.torol(pf);
                } else {
                    r.put("json", pf.isFile() ? TriageSzolgaltatas.olvas(pf) : "");
                }
                call.resolve(r);
            } catch (Throwable e) {
                call.reject(KategoriaAI.uzenet(e));
            }
        }, "kategoria-ai-proba").start();
    }

    /** 🧹 A régi („Fő - Al”) kategóriák törlése egy fájlból ({path}) → {db}. */
    @PluginMethod
    public void kategoriaRegiTorol(PluginCall call) {
        final String path = call.getString("path", "");
        new Thread(() -> {
            try {
                JSObject r = new JSObject();
                r.put("db", Kategoria.regiTorol(path));
                call.resolve(r);
            } catch (Exception e) {
                call.reject(msg(e));
            }
        }, "kategoria-regi").start();
    }

    /** Egyetlen cikk kulcsszavas besorolása ({lista, cim, cimkek, regi, url}) → {kat, ki}. */
    @PluginMethod
    public void kategoriaEgy(PluginCall call) {
        try {
            Kategoria.Motor m = Kategoria.motor(new File(call.getString("lista", "")));
            String[] k = m == null ? new String[] {"", ""}
                    : Kategoria.egy(m, call.getString("cim", ""), call.getString("cimkek", ""), call.getString("regi", ""), call.getString("url", ""));
            JSObject r = new JSObject();
            r.put("kat", k[0]);
            r.put("ki", k[1]);
            call.resolve(r);
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }

    /** v1.17: a kijelölt szabályok tömegesen törölhető (kivétel-szó nélküli) cikkei fájlonként ({ids: {hr: "1,2,…"}, db}). */
    @PluginMethod
    public void triageTorolhetok(PluginCall call) {
        new Thread(() -> {
            try {
                JSObject ids = new JSObject();
                long n = 0;
                for (Map.Entry<String, List<Long>> e : TriageSzolgaltatas.torolhetok(getContext()).entrySet()) {
                    StringBuilder b = new StringBuilder();
                    for (Long id : e.getValue()) {
                        b.append(b.length() == 0 ? "" : ",").append(id);
                    }
                    ids.put(e.getKey(), b.toString());
                    n += e.getValue().size();
                }
                JSObject o = new JSObject();
                o.put("ids", ids);
                o.put("db", n);
                call.resolve(o);
            } catch (Exception e) {
                call.reject(msg(e));
            }
        }, "szabaly-torolhetok").start();
    }

    /**
     * 📝 Tartalom egy azonosító-listára (a 🧩 kijelölt szabályok bizonytalan / olvasásra javasolt cikkei), a megadott AI-val –
     * a 📝 Tartalom fül beállításait (AI, modell, cél, kötegelt) nem írja át: ez egyetlen futásra szól.
     */
    @PluginMethod
    public void tartalomLista(PluginCall call) {
        try {
            if (TartalomSzolgaltatas.fut()) {
                call.reject("Már fut a tartalomírás – várd meg, vagy állítsd le");
                return;
            }
            String cel = call.getString("cel", "hr");
            String ai = call.getString("ai", "claude");
            String modell = call.getString("modell", "");
            boolean kotegelt = Boolean.TRUE.equals(call.getBoolean("kotegelt", false));
            JSArray ids = call.getArray("ids");
            SharedPreferences sp = TartalomSzolgaltatas.prefs(getContext());
            if (!AI_NEVEK.contains(ai)) {
                call.reject("Ismeretlen AI: " + ai);
                return;
            }
            if (sp.getString("kulcs_" + ai, "").trim().isEmpty()) {
                call.reject("Nincs megadva API-kulcs ehhez: " + ai + " (a 📝 Tartalom fülön mentheted)");
                return;
            }
            if (kotegelt && !"claude".equals(ai)) {
                call.reject("A kötegelt mód csak Claude-dal működik");
                return;
            }
            String path = TartalomSzolgaltatas.dbPath(sp, cel);
            if (path.isEmpty() || !new File(path).isFile()) {
                call.reject("Nincs meg az adatbázis: " + path);
                return;
            }
            if (ids == null || ids.length() == 0) {
                call.reject("Nincs cikk a listában");
                return;
            }
            File f = new File(getContext().getFilesDir(), "tartalom_lista.txt");
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < ids.length(); i++) {
                b.append(ids.getLong(i)).append('\n');
            }
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(f, false)) {
                o.write(b.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            Double be = call.getDouble("arBe");
            Double ki = call.getDouble("arKi");
            sp.edit().putString("lista_fajl", f.getAbsolutePath()).putString("lista_cel", cel).putString("lista_ai", ai)
                    .putString("lista_modell", modell).putBoolean("lista_kotegelt", kotegelt)
                    .putFloat("lista_arBe", be == null ? -1f : be.floatValue()).putFloat("lista_arKi", ki == null ? -1f : ki.floatValue())
                    .commit();
            Intent i = new Intent(getContext(), TartalomSzolgaltatas.class);
            i.setAction(TartalomSzolgaltatas.M_INDIT);
            ContextCompat.startForegroundService(getContext(), i);
            call.resolve();
        } catch (Exception e) {
            call.reject(msg(e));
        }
    }
}
