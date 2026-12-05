package __PACKAGE__;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ═══════════════════════════════════════════════════════════════════════════════
 * Cikkek – KÖTEGELT AI-TARTALOMÍRÁS (v1.7): a Claude Message Batches API (fél ár).
 *
 * A telefon letölti a cikkeket és elkészíti a kéréseket (ugyanaz a prompt, mint a sima módban), ezeket
 * egy fájlba gyűjti, és ha összegyűlt egy köteg (alap 2000), egyben elküldi. A Claude a köteget általában
 * 1 órán belül (legkésőbb 24 óra alatt) feldolgozza; az eredményt a KotegWorker tölti le és írja be.
 *
 * Ez az osztály Android-független (a laptopon is tesztelhető): kérés-sor, küldés, állapot, eredmények,
 * lemondás. Az adatbázist a TartalomSzolgaltatas (jelölés) és a KotegWorker (eredmények) kezeli.
 *
 * Egy köteg fájljai (az app saját tárhelyén, a „kotegek” mappában – nem a Mega-mappában):
 *   nyitott.jsonl     – a gyűlő kérések (soronként egy JSON-kérés)
 *   nyitott.ctx.jsonl – soronként a cikk adatai az eredmény beírásához (id, html-cím, dátum, cím, webcím, forrás)
 *   &lt;köteg-id&gt;.ctx.jsonl – elküldés után ezen a néven marad, amíg az eredmény be nem íródik
 * ═══════════════════════════════════════════════════════════════════════════════
 */
public final class Koteg {

    private Koteg() {
    }

    static final String API = "https://api.anthropic.com/v1/messages/batches";

    /** Egy köteg állapota (a Claude szerint). */
    public static final class Info {
        public String id = "";
        public String statusz = "";          // in_progress | canceling | ended
        public long feldolgozas;
        public long kesz;                    // succeeded
        public long hibas;                   // errored
        public long lemondva;                // canceled
        public long lejart;                  // expired
        public String eredmenyUrl = "";
        public String lejar = "";            // expires_at
    }

    /** Egy eredménysor. */
    public static final class Talalat {
        public String customId = "";
        public String tipus = "";            // succeeded | errored | canceled | expired
        public String szoveg = "";           // a válasz szövege (succeeded)
        public long be;
        public long ki;
        public String hibaTipus = "";        // pl. invalid_request_error, overloaded_error
        public String hibaUzenet = "";
    }

    /** A cikk adatai az eredmény beírásához (a kérés mellé mentve). */
    public static final class Kontextus {
        public long id;
        public String htmlCim = "";
        public String datum = "";
        public String cim = "";
        public String url = "";
        public String forras = "";

        String sor() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("h", htmlCim);
            m.put("d", datum);
            m.put("c", cim);
            m.put("u", url);
            m.put("f", forras);
            return Tartalom.Json.ir(m);
        }

        static Kontextus olvas(String sor) {
            Object o = Tartalom.Json.olvas(sor);
            Kontextus k = new Kontextus();
            k.id = Tartalom.Json.szam(Tartalom.Json.ut(o, "id"));
            k.htmlCim = str(Tartalom.Json.ut(o, "h"));
            k.datum = str(Tartalom.Json.ut(o, "d"));
            k.cim = str(Tartalom.Json.ut(o, "c"));
            k.url = str(Tartalom.Json.ut(o, "u"));
            k.forras = str(Tartalom.Json.ut(o, "f"));
            return k;
        }
    }

    static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    /** A kérés azonosítója: cél + adatbázis-azonosító (pl. „hb-12345”; a Claude csak betűt, számot, - és _ jelet enged). */
    public static String customId(String cel, long id) {
        return cel + "-" + id;
    }

    /** A „hb-12345” azonosítóból az adatbázis-azonosító (rossz formánál -1). */
    public static long idBol(String customId) {
        int i = customId == null ? -1 : customId.lastIndexOf('-');
        if (i < 0) {
            return -1;
        }
        try {
            return Long.parseLong(customId.substring(i + 1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Egy kérés a kötegbe (ugyanazok a paraméterek, mint a sima Claude-hívásnál: gondolkodás ki, 4096 token). */
    public static String keres(String customId, Tartalom.Beallitas b, String prompt, boolean extra) {
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("role", "user");
        msg.put("content", prompt);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("model", b.modell);
        params.put("max_tokens", 4096L);
        params.put("messages", Tartalom.listOf(msg));
        if (extra) {
            Tartalom.claudeExtra(params);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("custom_id", customId);
        r.put("params", params);
        return Tartalom.Json.ir(r);
    }

    static Map<String, String> fejlec(String kulcs) {
        Map<String, String> fej = new LinkedHashMap<>();
        fej.put("x-api-key", kulcs);
        fej.put("anthropic-version", "2023-06-01");
        return fej;
    }

    /** A gyűlő (még el nem küldött) köteg: kérések + adatok – a TartalomSzolgaltatas motorja tölti. */
    public static final class Nyitott {
        final File keresFajl;
        final File ctxFajl;
        private Writer keresIro;
        private Writer ctxIro;
        final List<Long> idk = new ArrayList<>();

        public Nyitott(File mappa) throws IOException {
            if (!mappa.isDirectory() && !mappa.mkdirs()) {
                throw new IOException("Nem hozható létre: " + mappa);
            }
            keresFajl = new File(mappa, "nyitott.jsonl");
            ctxFajl = new File(mappa, "nyitott.ctx.jsonl");
            // egy félbemaradt (el nem küldött) köteg maradéka: a cikkek nincsenek megjelölve → újra sorra kerülnek
            torol(keresFajl);
            torol(ctxFajl);
        }

        public synchronized void hozzaad(String keresSor, Kontextus k) throws IOException {
            if (keresIro == null) {
                keresIro = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(keresFajl, true), StandardCharsets.UTF_8));
                ctxIro = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(ctxFajl, true), StandardCharsets.UTF_8));
            }
            keresIro.write(keresSor);
            keresIro.write('\n');
            ctxIro.write(k.sor());
            ctxIro.write('\n');
            idk.add(k.id);
        }

        public synchronized int meret() {
            return idk.size();
        }

        public synchronized List<Long> idLista() {
            return new ArrayList<>(idk);
        }

        /** A kérések lezárása és a küldendő törzs ({"requests":[…]}) elkészítése; visszaadja a törzs fájlját. */
        synchronized File torzs() throws IOException {
            lezar();
            File t = new File(keresFajl.getParentFile(), "nyitott.body.json");
            try (Writer w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(t), StandardCharsets.UTF_8));
                 BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(keresFajl), StandardCharsets.UTF_8))) {
                w.write("{\"requests\":[");
                String sor;
                boolean elso = true;
                while ((sor = r.readLine()) != null) {
                    if (sor.isEmpty()) {
                        continue;
                    }
                    if (!elso) {
                        w.write(',');
                    }
                    w.write(sor);
                    elso = false;
                }
                w.write("]}");
            }
            return t;
        }

        synchronized void lezar() throws IOException {
            if (keresIro != null) {
                keresIro.close();
                ctxIro.close();
                keresIro = null;
                ctxIro = null;
            }
        }

        /** Sikeres küldés után: az adatok a köteg nevén maradnak, a kérések törlődnek, a gyűjtő kiürül. */
        synchronized void elkuldve(String kotegId) throws IOException {
            lezar();
            File cel = ctxFajlja(keresFajl.getParentFile(), kotegId);
            torol(cel);
            if (!ctxFajl.renameTo(cel)) {
                throw new IOException("Nem nevezhető át: " + ctxFajl);
            }
            torol(keresFajl);
            torol(new File(keresFajl.getParentFile(), "nyitott.body.json"));
            idk.clear();
        }

        /** Eldobás (pl. leállás végleges hibával): a cikkek nincsenek megjelölve, újra sorra kerülnek. */
        synchronized void eldob() {
            try {
                lezar();
            } catch (IOException ignored) {
                // nem végzetes
            }
            torol(keresFajl);
            torol(ctxFajl);
            torol(new File(keresFajl.getParentFile(), "nyitott.body.json"));
            idk.clear();
        }
    }

    static File ctxFajlja(File mappa, String kotegId) {
        return new File(mappa, kotegId.replaceAll("[^A-Za-z0-9_-]", "_") + ".ctx.jsonl");
    }

    static void torol(File f) {
        if (f.exists() && !f.delete()) {
            f.deleteOnExit();
        }
    }

    /** A köteg adatai (customId → kontextus). */
    public static Map<String, Kontextus> kontextusok(File mappa, String kotegId, String cel) throws IOException {
        Map<String, Kontextus> m = new LinkedHashMap<>();
        File f = ctxFajlja(mappa, kotegId);
        if (!f.isFile()) {
            return m;
        }
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String sor;
            while ((sor = r.readLine()) != null) {
                if (sor.trim().isEmpty()) {
                    continue;
                }
                try {
                    Kontextus k = Kontextus.olvas(sor);
                    m.put(customId(cel, k.id), k);
                } catch (RuntimeException ignored) {
                    // sérült sor: kihagyva (a cikk a lejárat után visszakerül a sorba)
                }
            }
        }
        return m;
    }

    // ── API ──────────────────────────────────────────────────────────────────────

    /** Köteg küldése (POST /v1/messages/batches). Hibánál: LealloHiba (kulcs, egyenleg), AIHiba (átmeneti), NincsNet. */
    public static Info letrehoz(Tartalom.Halozat h, String kulcs, File torzs) throws Tartalom.AIHiba, Tartalom.NincsNet {
        Tartalom.AiHttp r;
        try {
            r = h.postFajl(API, torzs, fejlec(kulcs));
        } catch (SocketTimeoutException e) {
            throw new Tartalom.AIHiba("időtúllépés a köteg küldésekor");
        } catch (IOException e) {
            if (!h.netOk()) {
                throw new Tartalom.NincsNet(Gyujto.rovid(e));
            }
            throw new Tartalom.AIHiba(Gyujto.rovid(e));
        }
        return infoValasz(r);
    }

    /** A köteg állapota (GET /v1/messages/batches/{id}). */
    public static Info allapot(Tartalom.Halozat h, String kulcs, String id) throws Tartalom.AIHiba, Tartalom.NincsNet {
        Tartalom.AiHttp r;
        try {
            r = h.apiGet(API + "/" + id, fejlec(kulcs));
        } catch (IOException e) {
            if (!h.netOk()) {
                throw new Tartalom.NincsNet(Gyujto.rovid(e));
            }
            throw new Tartalom.AIHiba(Gyujto.rovid(e));
        }
        return infoValasz(r);
    }

    /** Lemondás (POST /v1/messages/batches/{id}/cancel): a már kész kérések eredménye megmarad. */
    public static Info lemond(Tartalom.Halozat h, String kulcs, String id) throws Tartalom.AIHiba, Tartalom.NincsNet {
        Tartalom.AiHttp r;
        try {
            r = h.post(API + "/" + id + "/cancel", "{}", fejlec(kulcs));
        } catch (IOException e) {
            if (!h.netOk()) {
                throw new Tartalom.NincsNet(Gyujto.rovid(e));
            }
            throw new Tartalom.AIHiba(Gyujto.rovid(e));
        }
        return infoValasz(r);
    }

    /** Az eredményfájl (JSONL) letöltése és soronkénti értelmezése. */
    public static List<Talalat> eredmenyek(Tartalom.Halozat h, String kulcs, Info i) throws Tartalom.AIHiba, Tartalom.NincsNet {
        String url = i.eredmenyUrl.isEmpty() ? API + "/" + i.id + "/results" : i.eredmenyUrl;
        Tartalom.AiHttp r;
        try {
            r = h.apiGet(url, fejlec(kulcs));
        } catch (IOException e) {
            if (!h.netOk()) {
                throw new Tartalom.NincsNet(Gyujto.rovid(e));
            }
            throw new Tartalom.AIHiba(Gyujto.rovid(e));
        }
        if (r.kod != 200) {
            hiba(r);
        }
        return eredmenySorok(r.test);
    }

    /** A JSONL eredményfájl sorai. */
    public static List<Talalat> eredmenySorok(String jsonl) {
        List<Talalat> l = new ArrayList<>();
        for (String sor : (jsonl == null ? "" : jsonl).split("\n")) {
            if (sor.trim().isEmpty()) {
                continue;
            }
            Object o;
            try {
                o = Tartalom.Json.olvas(sor);
            } catch (RuntimeException e) {
                continue;                                     // sérült sor
            }
            Talalat t = new Talalat();
            t.customId = str(Tartalom.Json.ut(o, "custom_id"));
            t.tipus = str(Tartalom.Json.ut(o, "result", "type"));
            if ("succeeded".equals(t.tipus)) {
                Object msg = Tartalom.Json.ut(o, "result", "message");
                try {
                    Tartalom.AiValasz v = Tartalom.ertelmez("claude", Tartalom.Json.ir(msg));
                    t.szoveg = v.szoveg;
                    t.be = v.be;
                    t.ki = v.ki;
                } catch (Exception e) {
                    t.tipus = "errored";
                    t.hibaTipus = "valasz";
                    t.hibaUzenet = "váratlan válasz: " + e.getMessage();
                }
            } else if ("errored".equals(t.tipus)) {
                Object hb = Tartalom.Json.ut(o, "result", "error");
                Object belso = Tartalom.Json.ut(hb, "error");          // a hiba egy szinttel lejjebb is lehet
                Object tip = Tartalom.Json.ut(belso != null ? belso : hb, "type");
                Object uz = Tartalom.Json.ut(belso != null ? belso : hb, "message");
                t.hibaTipus = str(tip);
                t.hibaUzenet = str(uz);
            }
            l.add(t);
        }
        return l;
    }

    static Info infoValasz(Tartalom.AiHttp r) throws Tartalom.AIHiba {
        if (r.kod != 200) {
            hiba(r);
        }
        Object o;
        try {
            o = Tartalom.Json.olvas(r.test);
        } catch (RuntimeException e) {
            throw new Tartalom.AIHiba("váratlan válasz a köteg-API-tól");
        }
        Info i = new Info();
        i.id = str(Tartalom.Json.ut(o, "id"));
        i.statusz = str(Tartalom.Json.ut(o, "processing_status"));
        i.feldolgozas = Tartalom.Json.szam(Tartalom.Json.ut(o, "request_counts", "processing"));
        i.kesz = Tartalom.Json.szam(Tartalom.Json.ut(o, "request_counts", "succeeded"));
        i.hibas = Tartalom.Json.szam(Tartalom.Json.ut(o, "request_counts", "errored"));
        i.lemondva = Tartalom.Json.szam(Tartalom.Json.ut(o, "request_counts", "canceled"));
        i.lejart = Tartalom.Json.szam(Tartalom.Json.ut(o, "request_counts", "expired"));
        Object ru = Tartalom.Json.ut(o, "results_url");
        i.eredmenyUrl = ru == null ? "" : String.valueOf(ru);
        Object ex = Tartalom.Json.ut(o, "expires_at");
        i.lejar = ex == null ? "" : String.valueOf(ex);
        if (i.id.isEmpty()) {
            throw new Tartalom.AIHiba("váratlan válasz a köteg-API-tól (nincs azonosító)");
        }
        return i;
    }

    /** HTTP-hiba: végleges (kulcs, egyenleg, rossz kérés) → LealloHiba, egyébként átmeneti AIHiba. */
    static void hiba(Tartalom.AiHttp r) throws Tartalom.AIHiba {
        if (r.kod == 404) {
            throw new Tartalom.LealloHiba("A köteg nem található (lejárt vagy törölték): " + Tartalom.hibaReszlet(r.test));
        }
        Tartalom.Beallitas b = new Tartalom.Beallitas();
        b.ai = "claude";
        b.modell = "";
        Tartalom.LealloHiba lh = Tartalom.leallo(b, r.kod, r.test);
        if (lh != null) {
            throw lh;
        }
        String u = "HTTP " + r.kod + " " + Tartalom.hibaReszlet(r.test);
        if (r.kod == 400 || r.kod == 413) {
            throw new Tartalom.LealloHiba("A köteg-kérés hibás: " + u);
        }
        throw new Tartalom.AIHiba(u);
    }

}
