package __PACKAGE__;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Cikkek – naplófájlok (v1.6.2): <Cikkek mappa>/Naplok/<előtag>_ÉÉÉÉ-HH.txt, havonta új fájl.
 *   • gyujtes_…  – a Hír-Radar gyűjtés körei és a napi összesítők (GyujtoWorker)
 *   • tartalom_… – a tartalomírás futásai és a hibás cikkek (TartalomSzolgaltatas)
 * Szöveges, UTF-8, sorvég: \n – Solid Explorerrel és a laptopon is olvasható. Androidtól független.
 * Hiba esetén (pl. nincs írási jog) csendben kihagyja: a napló soha nem állíthatja meg a munkát.
 */
public final class NaploFajl {

    private NaploFajl() {
    }

    /** A Naplok mappa az adatbázis mellett (pl. /storage/emulated/0/Norbi/Cikkek/Naplok). */
    public static File mappa(String dbPath) {
        File p = dbPath == null || dbPath.isEmpty() ? null : new File(dbPath).getParentFile();
        return p == null ? null : new File(p, "Naplok");
    }

    public static File fajl(File mappa, String elotag, long ido) {
        String ho = new SimpleDateFormat("yyyy-MM", Locale.ROOT).format(new Date(ido));
        return new File(mappa, elotag + "_" + ho + ".txt");
    }

    /** Sorok hozzáírása (a fájl és a mappa szükség esetén létrejön; új fájl elejére a fejléc kerül). */
    public static synchronized boolean ir(File mappa, String elotag, long ido, String fejlec, String... sorok) {
        if (mappa == null) {
            return false;
        }
        try {
            if (!mappa.isDirectory() && !mappa.mkdirs()) {
                return false;
            }
            File f = fajl(mappa, elotag, ido);
            boolean uj = !f.exists() || f.length() == 0;
            Writer w = new OutputStreamWriter(new FileOutputStream(f, true), StandardCharsets.UTF_8);
            try {
                if (uj && fejlec != null && !fejlec.isEmpty()) {
                    w.write(fejlec);
                    if (!fejlec.endsWith("\n")) {
                        w.write('\n');
                    }
                }
                for (String s : sorok) {
                    w.write(s);
                    w.write('\n');
                }
            } finally {
                w.close();
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static String ido(long ms, String minta) {
        return new SimpleDateFormat(minta, Locale.ROOT).format(new Date(ms));
    }

    /** „1 ó 5 p”, „3 p 12 mp”, „45 mp” */
    public static String tartam(long ms) {
        long s = Math.max(0, ms) / 1000;
        if (s >= 3600) {
            return (s / 3600) + " ó " + (s % 3600 / 60) + " p";
        }
        return s >= 60 ? (s / 60) + " p " + (s % 60) + " mp" : s + " mp";
    }

    /** Ezres tagolás szóközzel: 12345 → „12 345”. */
    public static String db(long n) {
        String s = Long.toString(Math.abs(n));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (i > 0 && (s.length() - i) % 3 == 0) {
                sb.append(' ');
            }
            sb.append(s.charAt(i));
        }
        return (n < 0 ? "-" : "") + sb;
    }

    /** A „|” elválasztó ne törje szét a sort (címekben előfordulhat). */
    public static String mezo(String s) {
        return s == null ? "" : s.replace('\n', ' ').replace('\r', ' ').replace("|", "¦").trim();
    }

    static String mb(long b) {
        return String.format(Locale.ROOT, "%.1f MB", b / 1048576.0).replace('.', ',');
    }

    // ══════════════════════════════════════════════════════════════════════════
    // A Hír-Radar gyűjtés naplója: Naplok/gyujtes_ÉÉÉÉ-HH.txt
    // ══════════════════════════════════════════════════════════════════════════

    static final String GYUJTES_FEJLEC = "# Cikkek – Hír-Radar gyűjtés naplója (havonta új fájl)\n"
            + "# Soronként egy kör: idő | időzített / kézi / pótlás | időtartam | új cikk (talált) | források | hibás források | letöltve | ma eddig\n"
            + "# Éjfél után az első kör elé kerül az előző nap összesítője: a napi összes új cikk, és forrásonként.\n";

    /**
     * Egy kör a naplóba. allapot: a napi számlálók JSON-ja (az előző hívás visszatérési értéke; üres = nincs).
     * Ha új nap kezdődött, előbb az előző nap összesítőjét írja. Visszaadja az új állapotot (a hívó elmenti).
     */
    @SuppressWarnings("unchecked")
    public static String gyujtesKor(File mappa, String allapot, Gyujto.Osszesito o, String indok, String hiba, boolean idokorlat) {
        Map<String, Object> a;
        try {
            Object x = Tartalom.Json.olvas(allapot == null || allapot.isEmpty() ? "{}" : allapot);
            a = x instanceof Map ? (Map<String, Object>) x : new LinkedHashMap<>();
        } catch (Exception e) {
            a = new LinkedHashMap<>();
        }
        long t = o.kezdet > 0 ? o.kezdet : System.currentTimeMillis();
        String ma = ido(t, "yyyy-MM-dd");
        String nap = a.get("nap") instanceof String ? (String) a.get("nap") : "";
        Map<String, Object> forr = a.get("forr") instanceof Map ? (Map<String, Object>) a.get("forr") : new LinkedHashMap<>();
        long napDb = Tartalom.Json.szam(a.get("db"));
        long napTalalt = Tartalom.Json.szam(a.get("talalt"));
        long napKor = Tartalom.Json.szam(a.get("kor"));
        if (!nap.isEmpty() && !nap.equals(ma)) {
            napiOsszesito(mappa, nap, napDb, napTalalt, napKor, forr);
            forr = new LinkedHashMap<>();
            napDb = 0;
            napTalalt = 0;
            napKor = 0;
        }
        napDb += o.uj;
        napTalalt += o.talalt;
        napKor++;
        StringBuilder hibak = new StringBuilder();
        for (Gyujto.ForrasEredmeny e : o.reszlet) {
            List<Object> x = forr.get(e.nev) instanceof List ? (List<Object>) forr.get(e.nev) : null;
            long uj = x != null && x.size() > 0 ? Tartalom.Json.szam(x.get(0)) : 0;
            long hdb = x != null && x.size() > 1 ? Tartalom.Json.szam(x.get(1)) : 0;
            String uh = x != null && x.size() > 2 && x.get(2) instanceof String ? (String) x.get(2) : "";
            uj += e.uj;
            if (e.hiba != null && !e.hiba.isEmpty()) {
                hdb++;
                uh = e.hiba;
                if (hibak.length() > 0) {
                    hibak.append(", ");
                }
                hibak.append(e.nev).append(" (").append(mezo(e.hiba)).append(')');
            }
            List<Object> ujx = new ArrayList<>();
            ujx.add(uj);
            ujx.add(hdb);
            ujx.add(uh);
            forr.put(e.nev, ujx);
        }
        String nev = "kezi".equals(indok) ? "kézi" : "potlas".equals(indok) ? "pótlás" : "időzített";
        String sor = ido(t, "yyyy-MM-dd HH:mm:ss") + " | " + nev + " | " + tartam(o.veg - o.kezdet)
                + (hiba != null && !hiba.isEmpty()
                    ? " | HIBA: " + mezo(hiba)
                    : " | +" + db(o.uj) + " új (talált " + db(o.talalt) + ")"
                        + " | " + o.forrasok + " forrás"
                        + " | " + (o.hibas > 0 ? o.hibas + " hibás: " + hibak : "0 hibás")
                        + " | " + mb(o.bajt)
                        + (o.leallitva ? (idokorlat ? " | időkorlát miatt lezárva" : " | leállítva") : ""))
                + " | ma eddig: " + db(napDb) + " új (" + napKor + " kör)";
        ir(mappa, "gyujtes", t, GYUJTES_FEJLEC, sor);
        Map<String, Object> uj = new LinkedHashMap<>();
        uj.put("nap", ma);
        uj.put("db", napDb);
        uj.put("talalt", napTalalt);
        uj.put("kor", napKor);
        uj.put("forr", forr);
        return Tartalom.Json.ir(uj);
    }

    /** Az előző nap összesítője: napi összes, és forrásonként (a legtöbbet hozó elöl). */
    @SuppressWarnings("unchecked")
    static void napiOsszesito(File mappa, String nap, long db, long talalt, long kor, Map<String, Object> forr) {
        List<Object[]> l = new ArrayList<>();
        for (Map.Entry<String, Object> e : forr.entrySet()) {
            List<Object> x = e.getValue() instanceof List ? (List<Object>) e.getValue() : new ArrayList<>();
            l.add(new Object[] {e.getKey(), x.size() > 0 ? Tartalom.Json.szam(x.get(0)) : 0L,
                x.size() > 1 ? Tartalom.Json.szam(x.get(1)) : 0L, x.size() > 2 ? String.valueOf(x.get(2)) : ""});
        }
        Collections.sort(l, (p, q) -> {
            int c = Long.compare((Long) q[1], (Long) p[1]);
            return c != 0 ? c : ((String) p[0]).compareToIgnoreCase((String) q[0]);
        });
        List<String> sorok = new ArrayList<>();
        sorok.add("");
        sorok.add("==== " + nap + " · NAPI ÖSSZESÍTŐ: " + db(db) + " új cikk · " + kor + " kör · talált: " + db(talalt) + " ====");
        for (Object[] x : l) {
            String szam = "+" + db((Long) x[1]);
            StringBuilder sb = new StringBuilder("  ");
            for (int i = szam.length(); i < 7; i++) {
                sb.append(' ');
            }
            sb.append(szam).append("  ").append(x[0]);
            if ((Long) x[2] > 0) {
                sb.append("   (").append(x[2]).append(" körben hiba, utoljára: ").append(mezo((String) x[3])).append(')');
            }
            sorok.add(sb.toString());
        }
        sorok.add("==== " + nap + " vége ====");
        sorok.add("");
        long t;
        try {
            t = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(nap).getTime() + 12 * 3600_000L;
        } catch (Exception e) {
            t = System.currentTimeMillis();
        }
        ir(mappa, "gyujtes", t, GYUJTES_FEJLEC, sorok.toArray(new String[0]));
    }
}
