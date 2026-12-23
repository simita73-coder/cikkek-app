package __PACKAGE__;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ═══════════════════════════════════════════════════════════════════════════════
 * Cikkek – TRIAGE (v1.8): a laptopos Hír Triage 2.1 (triage2_core.py + triage_ai.py) Java-átirata, kiegészítve.
 *
 *  • 📊 Profil: a saját döntéseidből (hr, hb, bm, napló) – adagonként részprofil, majd összefésülés; AI-nként egy.
 *  • 🤖 Javaslat: a három AI egyszerre kapja a cikket a profillal, a saját szabályaiddal és a leghasonlóbb korábbi
 *    döntéseiddel; 5 szint (v1.18), közös: a (többség) szintjeinek átlaga. Ha bizonytalan, 2–3 mondatos kérdést is ír.
 *  • 🧩 Saját szabályok (Cikkek/Triage/szabalyaim.txt): a legerősebbek – a profilnál és a hasonló döntéseknél is.
 *  • 🗒 Megjegyzés a napló törölt cikkeihez (a tartalomból egy mondat: miért nem kellett).
 *
 * Ez az osztály Android-független (a laptopon is tesztelhető); a futtatást a TriageSzolgaltatas végzi.
 * ═══════════════════════════════════════════════════════════════════════════════
 */
public final class Triage {

    private Triage() {
    }

    public static final String[] AI = {"openai", "claude", "gemini"};
    public static final Map<String, String> NEV = new LinkedHashMap<>();

    static {
        NEV.put("openai", "GPT");
        NEV.put("claude", "Claude");
        NEV.put("gemini", "Gemini");
    }

    /** Egy AI beállítása (besorolás vagy profil). Ár: $ / 1 millió token. */
    public static final class Modell {
        public String ai = "";
        public String modell = "";
        public String kulcs = "";
        public double arBe;
        public double arKi;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // AI-hívás rendszer-utasítással (a Tartalom.hivAI testvére)
    // ══════════════════════════════════════════════════════════════════════════

    public static Tartalom.AiValasz chat(Tartalom.Halozat h, Modell m, String system, String user, int maxTok,
                                        Tartalom.Megszakito mg) throws Tartalom.AIHiba, Tartalom.NincsNet, Tartalom.VeglegesHiba {
        String url;
        Map<String, String> fej = new LinkedHashMap<>();
        Map<String, Object> body = new LinkedHashMap<>();
        if ("openai".equals(m.ai)) {
            url = "https://api.openai.com/v1/chat/completions";
            fej.put("Authorization", "Bearer " + m.kulcs);
            List<Object> msgs = new ArrayList<>();
            msgs.add(uzenet("system", system));
            msgs.add(uzenet("user", user));
            body.put("model", m.modell);
            body.put("messages", msgs);
            if (Tartalom.GPT5.matcher(m.modell == null ? "" : m.modell).find()) {
                body.put("max_completion_tokens", (long) maxTok * 3);
            } else {
                body.put("max_tokens", (long) maxTok);
                body.put("temperature", 0.2);
            }
        } else if ("gemini".equals(m.ai)) {
            url = "https://generativelanguage.googleapis.com/v1beta/models/" + m.modell + ":generateContent";
            fej.put("x-goog-api-key", m.kulcs);
            body.put("systemInstruction", reszek(system));
            Map<String, Object> c = reszek(user);
            c.put("role", "user");
            body.put("contents", Tartalom.listOf(c));
            Map<String, Object> gc = new LinkedHashMap<>();
            gc.put("temperature", 0.2);
            gc.put("maxOutputTokens", (long) Math.max(maxTok * 2, 2048));   // a „gondolkodó” modelleknek is maradjon hely
            body.put("generationConfig", gc);
        } else if ("claude".equals(m.ai)) {
            url = "https://api.anthropic.com/v1/messages";
            fej.put("x-api-key", m.kulcs);
            fej.put("anthropic-version", "2023-06-01");
            body.put("model", m.modell);
            body.put("max_tokens", (long) Math.max(maxTok, 1024));
            body.put("system", system);
            body.put("messages", Tartalom.listOf(uzenet("user", user)));
            if (!Tartalom.claudeExtraNelkul(m.modell)) {
                Tartalom.claudeExtra(body);                    // gondolkodás ki (a Haiku 5.5-nél különben elviszi a helyet)
            }
        } else {
            throw new Tartalom.LealloHiba("Ismeretlen AI: " + m.ai);
        }
        Tartalom.Beallitas b = new Tartalom.Beallitas();
        b.ai = m.ai;
        b.modell = m.modell;
        String json = Tartalom.Json.ir(body);
        String utolso = "";
        boolean visszaleptunk = false;
        for (int vi = 0; vi < Tartalom.VARAKOZAS.length; vi++) {
            long varj = Tartalom.VARAKOZAS[vi];
            if (varj > 0) {
                Tartalom.alszik(varj, mg);
            }
            if (mg != null && mg.leallitva()) {
                throw new Tartalom.AIHiba("leállítva");
            }
            Tartalom.AiHttp r;
            try {
                r = h.post(url, json, fej);
            } catch (SocketTimeoutException e) {
                utolso = "időtúllépés";
                continue;
            } catch (IOException e) {
                if (!h.netOk()) {
                    throw new Tartalom.NincsNet(Gyujto.rovid(e));
                }
                utolso = Gyujto.rovid(e);
                continue;
            }
            if (r.kod == 200) {
                return Tartalom.ertelmez(m.ai, r.test);
            }
            if ("claude".equals(m.ai) && r.kod == 400 && !visszaleptunk && body.containsKey("output_config")
                    && Tartalom.claudeParamHiba(r.test)) {
                visszaleptunk = true;
                Tartalom.claudeExtraNelkulJelol(m.modell);
                body.remove("output_config");
                body.remove("thinking");
                json = Tartalom.Json.ir(body);
                vi--;
                continue;
            }
            Tartalom.LealloHiba lh = Tartalom.leallo(b, r.kod, r.test);
            if (lh != null) {
                throw lh;
            }
            utolso = "HTTP " + r.kod + " " + Tartalom.hibaReszlet(r.test);
            if (r.kod == 429 || r.kod >= 500) {
                continue;
            }
            throw new Tartalom.AIHiba(utolso);
        }
        throw new Tartalom.AIHiba(utolso.isEmpty() ? "ismeretlen hiba" : utolso);
    }

    static Map<String, Object> uzenet(String role, String content) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("role", role);
        m.put("content", content);
        return m;
    }

    static Map<String, Object> reszek(String text) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("text", text);
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("parts", Tartalom.listOf(p));
        return c;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // 🧩 Saját szabályok (Cikkek/Triage/szabalyaim.txt)
    // ══════════════════════════════════════════════════════════════════════════

    public static final class Szabaly {
        public String nev = "";
        public String csoport = "kell";      // kell | fugg | nem
        public List<String> kulcsszavak = new ArrayList<>();
        public List<String> kivetelek = new ArrayList<>();   // v1.17: ezekkel a szavakkal AI-hoz megy, nélkülük törölhető
        public String indoklas = "";
        public String igen = "";
        public String nem = "";
        public List<String[]> peldak = new ArrayList<>();   // {"+" / "-", cím, webcím}
        public String atveve = "";           // v1.23: melyik kategória vette át – már csak a be nem sorolt cikkekre számít
    }

    static final Pattern FEJ = Pattern.compile("^\\s*\\[(.+)]\\s*$");
    static final Pattern MEZO = Pattern.compile("^\\s*([^:#]{2,20}):\\s*(.*)$");

    /** A szabályfájl beolvasása (ismeretlen sorokat kihagy). */
    public static List<Szabaly> szabalyok(String szoveg) {
        List<Szabaly> l = new ArrayList<>();
        Szabaly akt = null;
        for (String sor0 : (szoveg == null ? "" : szoveg).split("\n")) {
            String sor = sor0.replace("\r", "");
            if (sor.trim().startsWith("#") || sor.trim().isEmpty()) {
                continue;
            }
            Matcher f = FEJ.matcher(sor);
            if (f.matches()) {
                akt = new Szabaly();
                akt.nev = f.group(1).trim();
                l.add(akt);
                continue;
            }
            Matcher mz = MEZO.matcher(sor);
            if (akt == null || !mz.matches()) {
                continue;
            }
            String nyers = mz.group(1).trim();
            String k = Tartalom.fold(nyers).trim();
            String v = mz.group(2).trim();
            if (k.equals("csoport")) {
                String c = Tartalom.fold(v);
                akt.csoport = c.startsWith("nem") || c.startsWith("soha") || c.startsWith("tor") ? "nem"
                        : c.startsWith("fugg") || c.startsWith("atto") || c.startsWith("eset") ? "fugg" : "kell";
            } else if (k.equals("kulcsszavak") || k.equals("kulcsszo")) {
                for (String w : v.split(",")) {
                    String x = Tartalom.fold(w).trim();
                    if (!x.isEmpty()) {
                        akt.kulcsszavak.add(x);
                    }
                }
            } else if (k.equals("kivetelek") || k.equals("kivetel") || k.equals("kivetel szavak")) {
                for (String w : v.split(",")) {
                    String x = Tartalom.fold(w).trim();
                    if (!x.isEmpty()) {
                        akt.kivetelek.add(x);
                    }
                }
            } else if (k.equals("indoklas") || k.equals("indok")) {
                akt.indoklas = v;
            } else if (k.equals("igen") || k.equals("kell ha")) {
                akt.igen = v;
            } else if (k.equals("nem") || k.equals("nem kell ha")) {
                akt.nem = v;
            } else if (k.equals("atveve")) {
                akt.atveve = v;
            } else if (k.startsWith("pelda")) {
                String jel = nyers.endsWith("-") ? "-" : "+";
                int i = v.lastIndexOf(" | ");
                akt.peldak.add(new String[] {jel, i > 0 ? v.substring(0, i).trim() : v, i > 0 ? v.substring(i + 3).trim() : ""});
            }
        }
        return l;
    }

    /** Az illő szabályok: valamelyik kulcsszava benne van a címben, a címkékben vagy a kategóriában (ékezettől függetlenül). */
    public static List<Szabaly> illo(List<Szabaly> sz, String cim, String cimkek, String kategoria) {
        return illo(sz, cim, cimkek, kategoria, "");
    }

    /** v1.16: a webcímben is keres (pl. penzcentrum.hu/sport/… → „sport”). */
    public static List<Szabaly> illo(List<Szabaly> sz, String cim, String cimkek, String kategoria, String url) {
        List<Szabaly> out = new ArrayList<>();
        String hol = holSzoveg(cim, cimkek, kategoria, url);
        for (Szabaly s : sz) {
            for (String k : s.kulcsszavak) {
                if (!k.isEmpty() && hol.contains(k)) {
                    out.add(s);
                    break;
                }
            }
        }
        return out;
    }

    /** A keresés helye: a cím, a címkék, a kategória és a webcím, összehajtva (kisbetű, ékezet nélkül), szóközzel keretezve. */
    public static String holSzoveg(String cim, String cimkek, String kategoria, String url) {
        return " " + Tartalom.fold((cim == null ? "" : cim) + " " + (cimkek == null ? "" : cimkek) + " "
                + (kategoria == null ? "" : kategoria) + " " + (url == null ? "" : url)) + " ";
    }

    /** v1.17: a kivétel-szavak helye: a cím, a címkék és a webcím (a kategória nélkül). */
    public static String holKivetel(String cim, String cimkek, String url) {
        return holSzoveg(cim, cimkek, "", url);
    }

    /**
     * v1.17: egy cikk sorsa a kijelölt szabályok szerint (csak a szöveg alapján): 0 – nem illik egyikre sem; 1 – AI-hoz megy;
     * 2 – törölhető. Törölhető, ha egy kijelölt, kivétel-szavas szabályra illik, a kivétel-szavai közül egy sincs benne, és
     * más szabály nem védi: minden más illő szabály „nem kell” csoportú, és annak a kivétel-szavai sincsenek benne.
     */
    public static int sors(List<Szabaly> kijeloltek, List<Szabaly> mind, String hol, String holKiv) {
        List<Szabaly> illoKij = new ArrayList<>();
        for (Szabaly s : kijeloltek) {
            if (illikBarmelyik(hol, s.kulcsszavak)) {
                illoKij.add(s);
            }
        }
        if (illoKij.isEmpty()) {
            return 0;
        }
        List<Szabaly> illoMind = new ArrayList<>();
        for (Szabaly s : mind) {
            if (illikBarmelyik(hol, s.kulcsszavak)) {
                illoMind.add(s);
            }
        }
        for (Szabaly r : illoKij) {
            if (torolheto(r, illoMind, holKiv)) {
                return 2;
            }
        }
        return 1;
    }

    /** v1.23: a be nem olvadt szabályok (a 🗂 kategóriával rendelkező cikkekre csak ezek számítanak). */
    static List<Szabaly> atNemVett(List<Szabaly> l) {
        List<Szabaly> out = new ArrayList<>();
        for (Szabaly s : l) {
            if (s.atveve.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    /** v1.23: a kategória szerint törölhető cikket védi-e egy illő szabály (kell / attól függ, vagy benne van a kivétel-szava). */
    static boolean vedi(List<Szabaly> mind, String hol, String holKiv) {
        for (Szabaly s : mind) {
            if (illikBarmelyik(hol, s.kulcsszavak) && !("nem".equals(s.csoport) || !s.kivetelek.isEmpty() && "fugg".equals(s.csoport))) {
                return true;
            }
            if (illikBarmelyik(hol, s.kulcsszavak) && illikBarmelyik(holKiv, s.kivetelek)) {
                return true;
            }
        }
        return false;
    }

    static boolean torolheto(Szabaly r, List<Szabaly> illoMind, String holKiv) {
        if (r.kivetelek.isEmpty() || illikBarmelyik(holKiv, r.kivetelek)) {
            return false;
        }
        for (Szabaly x : illoMind) {
            if (x.nev.equals(r.nev)) {
                continue;
            }
            if (!"nem".equals(x.csoport) || illikBarmelyik(holKiv, x.kivetelek)) {
                return false;
            }
        }
        return true;
    }

    /** Illik-e valamelyik (már összehajtott) kulcsszó. */
    public static boolean illikBarmelyik(String hol, List<String> kulcsszavak) {
        for (String k : kulcsszavak) {
            if (!k.isEmpty() && hol.contains(k)) {
                return true;
            }
        }
        return false;
    }

    /**
     * SQLite LIKE-előszűrő egy összehajtott kulcsszóhoz: a magánhangzók és a nem-ASCII betűk helyén „_” (bármely betű –
     * így az ékezetes és a nagybetűs alak is átmegy), az elválasztók helyén „%”. Bővebb a pontos egyezésnél, sosem szűkebb.
     */
    public static String likeMinta(String foldKulcs) {
        StringBuilder b = new StringBuilder("%");
        for (int i = 0; i < foldKulcs.length(); i++) {
            char ch = foldKulcs.charAt(i);
            if (ch == ' ') {
                if (b.charAt(b.length() - 1) != '%') {
                    b.append('%');
                }
            } else if (ch > 127 || "aeiou".indexOf(ch) >= 0) {
                b.append('_');
            } else if (ch == '%' || ch == '_' || ch == '\\') {
                b.append('\\').append(ch);
            } else {
                b.append(ch);
            }
        }
        if (b.charAt(b.length() - 1) != '%') {
            b.append('%');
        }
        return b.toString();
    }

    static final Map<String, String> CSOPORT = new HashMap<>();

    static {
        CSOPORT.put("kell", "✅ MINDIG KELL");
        CSOPORT.put("fugg", "⚖️ ATTÓL FÜGG");
        CSOPORT.put("nem", "🗑 NEM KELL");
    }

    /** A szabályok az AI-nak (üres, ha nincs). */
    public static String szabalySzoveg(List<Szabaly> sz) {
        if (sz == null || sz.isEmpty()) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        for (Szabaly s : sz) {
            if (!s.atveve.isEmpty()) {
                continue;                    // v1.23: a kategória döntése tartalmazza (Kategoria.dontesSzoveg)
            }
            b.append("- ").append(CSOPORT.getOrDefault(s.csoport, s.csoport)).append(" – ").append(s.nev);
            if (!s.kulcsszavak.isEmpty()) {
                b.append(" (kulcsszavak: ").append(String.join(", ", s.kulcsszavak)).append(')');
            }
            if (!s.indoklas.isEmpty()) {
                b.append(": ").append(s.indoklas);
            }
            if (!s.igen.isEmpty()) {
                b.append("\n    Kell, ha: ").append(s.igen);
            }
            if (!s.nem.isEmpty()) {
                b.append("\n    Nem kell, ha: ").append(s.nem);
            }
            if (!s.kivetelek.isEmpty()) {
                b.append("\n    Kivétel-szavak (ha ilyen van a címben, érdemes alaposan megnézni): ").append(String.join(", ", s.kivetelek));
            }
            for (String[] p : s.peldak) {
                b.append("\n    Példa (").append("-".equals(p[0]) ? "NEM KELL" : "KELL").append("): ").append(p[1]);
            }
            b.append('\n');
        }
        return b.toString().trim();
    }

    // ══════════════════════════════════════════════════════════════════════════
    // Hasonló korábbi döntések (a triage2_core.SimilarIndex átirata)
    // ══════════════════════════════════════════════════════════════════════════

    static final Pattern SZO = Pattern.compile("[0-9a-záéíóöőúüű]+", Pattern.CASE_INSENSITIVE);
    static final Set<String> STOP = new HashSet<>(java.util.Arrays.asList((
            "a az egy és de hogy is nem meg már még csak mint ami amit aki ezt azt ez az itt ott van volt lesz "
            + "lett lehet kell majd most akkor ha mert vagy sem sőt után előtt alatt fölött között miatt szerint ellen nélkül "
            + "mi mit mikor miért hogyan hol ki kik új nagy kis több első két három egyik másik minden valami semmi").split(" ")));

    static Set<String> tokenek(String s) {
        Set<String> out = new HashSet<>();
        Matcher m = SZO.matcher((s == null ? "" : s).toLowerCase(Locale.ROOT));
        while (m.find()) {
            String w = m.group();
            if (w.length() < 4 || STOP.contains(w)) {
                continue;
            }
            out.add(w.length() > 6 ? w.substring(0, 6) : w);
        }
        return out;
    }

    /** Egy saját döntés (a profilhoz és a hasonlókhoz). */
    public static final class Dontes {
        public String uid = "";
        public String cim = "";
        public String domain = "";
        public String kategoria = "";
        public String cimkek = "";
        public String dontes = "";
        public String indok = "";
        public String megjegyzes = "";       // napló: az AI rövid „miért nem kellett” mondata
    }

    public static final class Hasonlo {
        final List<Dontes> elemek = new ArrayList<>();
        final Map<String, List<Integer>> inv = new HashMap<>();
        final Map<String, Double> idf = new HashMap<>();

        public Hasonlo(List<Dontes> dontesek) {
            for (Dontes d : dontesek) {
                Set<String> t = tokenek(d.cim);
                t.addAll(tokenek(d.cimkek));
                t.addAll(tokenek(d.kategoria.isEmpty() ? d.domain : d.kategoria));
                if (t.isEmpty()) {
                    continue;
                }
                int i = elemek.size();
                elemek.add(d);
                for (String x : t) {
                    inv.computeIfAbsent(x, k -> new ArrayList<>()).add(i);
                }
            }
            int n = Math.max(1, elemek.size());
            for (Map.Entry<String, List<Integer>> e : inv.entrySet()) {
                idf.put(e.getKey(), Math.log(1 + (double) n / e.getValue().size()));
            }
        }

        public int meret() {
            return elemek.size();
        }

        /** A k leghasonlóbb (az indoklásosak előnyben); skipUid: önmagát ne adja vissza. */
        public List<Dontes> keres(String cim, String cimkek, String kat, int k, String skipUid) {
            Set<String> q = tokenek(cim);
            q.addAll(tokenek(cimkek));
            q.addAll(tokenek(kat));
            Map<Integer, Double> pont = new HashMap<>();
            for (String t : q) {
                List<Integer> l = inv.get(t);
                if (l == null || l.size() > 3000) {
                    continue;
                }
                double w = idf.getOrDefault(t, 0.0);
                for (int i : l) {
                    pont.merge(i, w, Double::sum);
                }
            }
            List<Map.Entry<Integer, Double>> best = new ArrayList<>(pont.entrySet());
            best.sort((a, b) -> {
                double pa = a.getValue() + (elemek.get(a.getKey()).indok.isEmpty() ? 0 : 0.6);
                double pb = b.getValue() + (elemek.get(b.getKey()).indok.isEmpty() ? 0 : 0.6);
                int c = Double.compare(pb, pa);
                return c != 0 ? c : Integer.compare(a.getKey(), b.getKey());
            });
            List<Dontes> out = new ArrayList<>();
            for (Map.Entry<Integer, Double> e : best) {
                Dontes d = elemek.get(e.getKey());
                if (skipUid != null && !skipUid.isEmpty() && skipUid.equals(d.uid)) {
                    continue;
                }
                out.add(d);
                if (out.size() >= k) {
                    break;
                }
            }
            return out;
        }
    }

    static final Map<String, String> CIMKE = new HashMap<>();

    static {
        CIMKE.put("menteni", "MENTENI");
        CIMKE.put("olvasni", "OLVASNI");
        CIMKE.put("torolni", "TÖRÖLNI");
    }

    public static String hasonloSzoveg(List<Dontes> l) {
        if (l == null || l.isEmpty()) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        for (Dontes d : l) {
            if (b.length() > 0) {
                b.append('\n');
            }
            b.append("- [").append(CIMKE.getOrDefault(d.dontes, d.dontes)).append("] ").append(vag(d.cim, 110))
                    .append(" (").append(d.kategoria.isEmpty() ? d.domain : d.kategoria).append(')');
            if (!d.indok.isEmpty()) {
                b.append("\n    Indoklásom: ").append(vag(d.indok, 300));
            }
        }
        return b.toString();
    }

    static String vag(String s, int n) {
        return s == null ? "" : s.length() <= n ? s : s.substring(0, n);
    }

    // ══════════════════════════════════════════════════════════════════════════
    // 📊 Profil
    // ══════════════════════════════════════════════════════════════════════════

    static final String PROFIL_SYSTEM = "Te egy személyre szabott hírszűrő rendszer vagy.\n"
            + "A felhasználó saját döntéseit elemzed (melyik cikket tartja meg, melyiket olvassa el,\n"
            + "melyiket törli), és az indoklások alapján összeállítasz egy tömör preferencia profilt.\n"
            + "Ezt a profilt majd te magad fogod használni új cikkek automatikus besorolásához.\n"
            + "Ha a felhasználónak vannak saját szabályai, azok a legerősebbek: ne ismételd meg őket, és ne mondj nekik ellent,\n"
            + "hanem a döntéseiből azt írd le, ami a szabályokon túl jellemző rá (főleg a kivételeket).\n\n"
            + "Készíts strukturált, tömör profilt ezekben a szakaszokban:\n"
            + "MINDIG MENTENI:\nOLVASNI ÉRDEMES:\nMINDIG TÖRÖLNI:\nDÖNTÉSI FŐELV:\nHATÁRESETEK:";

    static final String PROFIL_USER = "Az alábbi cikkekről hozta meg a felhasználó a döntését (indoklással):\n\n{dontesek}\n{szabalyok}\n"
            + "Készítsd el a személyes preferencia profilt a fentiek alapján!\n"
            + "Legyen tömör, konkrét és használható – ezt fogod majd kapni minden besorolásnál.";

    static final String OSSZEFESUL_SYSTEM = "Te egy személyre szabott hírszűrő rendszer vagy. Ugyanannak a felhasználónak több\n"
            + "részprofilját kapod meg – mindegyik a döntései egy-egy részéből készült. Fésüld össze őket EGY tömör,\n"
            + "ellentmondásmentes preferencia profillá, ugyanezekkel a szakaszokkal:\n"
            + "MINDIG MENTENI:\nOLVASNI ÉRDEMES:\nMINDIG TÖRÖLNI:\nDÖNTÉSI FŐELV:\nHATÁRESETEK:\n"
            + "A kivételeket (pl. egy téma általában törlendő, de bizonyos esetben mégis érdekli) a HATÁRESETEK alatt őrizd meg.";

    static final String OSSZEFESUL_USER = "A részprofilok:\n\n{reszek}\n\nKészítsd el belőlük a végleges, közös profilt!";

    public static String dontesSorok(List<Dontes> l) {
        StringBuilder b = new StringBuilder();
        for (Dontes d : l) {
            if (b.length() > 0) {
                b.append('\n');
            }
            String dom = d.domain + (d.kategoria.isEmpty() ? "" : " · " + d.kategoria);
            b.append('[').append(CIMKE.getOrDefault(d.dontes, "?")).append("] ").append(dom).append(" | ").append(vag(d.cim, 90));
            if (!d.indok.isEmpty()) {
                b.append("\n  Indoklás: ").append(vag(d.indok, 400));
            } else if (!d.megjegyzes.isEmpty()) {
                b.append("\n  (AI-megjegyzés: ").append(vag(d.megjegyzes, 200)).append(')');
            }
        }
        return b.toString();
    }

    /** Adagok: az indoklásosak egyenletesen, minden adag elején (mint a laptopon). */
    public static List<List<Dontes>> adagok(List<Dontes> dontesek, int adag) {
        List<Dontes> indokos = new ArrayList<>();
        List<Dontes> tobbi = new ArrayList<>();
        for (Dontes d : dontesek) {
            (d.indok.isEmpty() ? tobbi : indokos).add(d);
        }
        int n = Math.max(1, (int) Math.ceil(dontesek.size() / (double) Math.max(100, adag)));
        List<List<Dontes>> a = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            a.add(new ArrayList<>());
        }
        for (int i = 0; i < indokos.size(); i++) {
            a.get(i % n).add(indokos.get(i));
        }
        for (int i = 0; i < tobbi.size(); i++) {
            a.get(i % n).add(tobbi.get(i));
        }
        return a;
    }

    static String szabalyBlokk(String sz) {
        return sz == null || sz.isEmpty() ? "" : "\nA felhasználó saját szabályai (ezek a legerősebbek – ne mondj nekik ellent):\n" + sz + "\n";
    }

    public static String profilKeres(List<Dontes> adag, String szabalyok) {
        return PROFIL_USER.replace("{dontesek}", dontesSorok(adag)).replace("{szabalyok}", szabalyBlokk(szabalyok));
    }

    public static String osszefesulKeres(List<String> reszek) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < reszek.size(); i++) {
            if (b.length() > 0) {
                b.append("\n\n");
            }
            b.append("=== ").append(i + 1).append(". részprofil ===\n").append(reszek.get(i));
        }
        return OSSZEFESUL_USER.replace("{reszek}", b.toString());
    }

    // ══════════════════════════════════════════════════════════════════════════
    // 🤖 Javaslat (besorolás) + ❓ kérdés
    // ══════════════════════════════════════════════════════════════════════════

    static final String BESOROL_SYSTEM = "Te egy személyre szabott hírszűrő AI vagy. A felhasználó saját szabályai, preferencia profilja\n"
            + "és a hasonló cikkekről hozott korábbi döntései alapján javasolj: OLVASNI vagy TÖRÖLNI.\n"
            + "Erősorrend: 1. a saját szabályai, 2. a hasonló cikkeknél hozott korábbi döntései (ha indoklással kivételt tett, azt kövesd),\n"
            + "3. a profil.\n"
            + "A \"szint\" (1–5) azt mutassa, mennyire biztos a döntésed:\n"
            + "  5 – Egyértelmű: egy saját szabálya vagy korábbi döntése pontosan erre az esetre szól, és semmi nem utal kivételre.\n"
            + "  4 – Nagyon valószínű: erős jelek szólnak mellette, csak apró kétség marad.\n"
            + "  3 – Valószínű: inkább így döntene, de van ellenérv.\n"
            + "  2 – Bizonytalan: mindkét irány elképzelhető.\n"
            + "  1 – Nem dönthető el: a rendelkezésre álló adatokból nem derül ki.\n"
            + "Ha a cím (vagy az összefoglaló) egyértelműen egy szabály esetére illik, bátran adj 5-öt – ne csak azért adj kevesebbet,\n"
            + "mert nem láttad a teljes cikket.\n"
            + "Ha a szint {hatar} vagy alacsonyabb, a \"kerdes\" mezőben 2–3 mondatban kérdezd meg a felhasználót: mit nem értesz,\n"
            + "mi hiányzik a szabályaiból vagy a profiljából ahhoz, hogy az ilyen cikkekről biztosan dönthess. Különben a \"kerdes\" üres.\n"
            + "{szabalyok}\nPROFIL:\n{profil}\n\n"
            + "Válaszolj KIZÁRÓLAG JSON formátumban, semmi mást ne írj:\n"
            + "{\"decision\": \"olvasni/torolni\", \"szint\": 4, \"reason\": \"1-2 mondatos, konkrét indoklás magyarul\", \"kerdes\": \"\"}";

    static final String BESOROL_USER = "Sorold be ezt a cikket ({mibol}):\n\n"
            + "Forrás: {domain}\nDátum: {datum}\nCím: {cim}\nKategória: {kategoria}\nCímkék: {cimkek}\n\n"
            + "Összefoglaló:\n{osszefoglalo}\n\n"
            + "Illő saját szabályok: {illo}\n\n"
            + "A felhasználó korábbi döntései hasonló cikkekről:\n{hasonlo}";

    public static String besorolSystem(String profil, String szabalyok, int hatar) {
        return BESOROL_SYSTEM.replace("{hatar}", String.valueOf(hatar))
                .replace("{szabalyok}", szabalyok == null || szabalyok.isEmpty() ? ""
                        : "\nA FELHASZNÁLÓ SAJÁT SZABÁLYAI (a legerősebbek):\n" + szabalyok + "\n")
                .replace("{profil}", profil == null || profil.isEmpty() ? "(még nincs profil)" : profil);
    }

    /** A besorolandó cikk adatai. */
    public static final class Cikk {
        public long id;
        public String uid = "";
        public String cim = "";
        public String domain = "";
        public String datum = "";
        public String kategoria = "";
        public String cimkek = "";
        public String osszefoglalo = "";
        public String dontes = "";           // a saját döntésed (a pontosságméréshez), egyébként üres
        public String url = "";              // v1.16: a szabályok a webcímben is keresnek
        public boolean aiKat;                // v1.23: a kategóriát te vagy az AI adta
    }

    public static String besorolUser(Cikk c, List<Szabaly> illo, String hasonlo) {
        List<String> nevek = new ArrayList<>();
        for (Szabaly s : illo) {
            nevek.add(s.nev + " (" + CSOPORT.getOrDefault(s.csoport, s.csoport) + ")");
        }
        boolean van = c.osszefoglalo != null && !c.osszefoglalo.trim().isEmpty();
        return BESOROL_USER.replace("{mibol}", van ? "a cikk valódi szövegéből készült összefoglaló alapján"
                        : "csak a cím alapján – ha a cím nem elég a döntéshez, legyen alacsony a szint")
                .replace("{domain}", c.domain).replace("{datum}", vag(c.datum, 10)).replace("{cim}", c.cim)
                .replace("{kategoria}", c.kategoria.isEmpty() ? "–" : c.kategoria).replace("{cimkek}", c.cimkek.isEmpty() ? "–" : c.cimkek)
                .replace("{osszefoglalo}", van ? vag(c.osszefoglalo, 3000) : "(nincs)")
                .replace("{illo}", nevek.isEmpty() ? "nincs" : String.join(", ", nevek))
                .replace("{hasonlo}", hasonlo == null || hasonlo.isEmpty() ? "(nincs hasonló korábbi döntés)" : hasonlo);
    }

    /** v1.18: a szintek %-értéke (ezt tárolja az ai_score) és a %-sávok alsó határa (a régi, %-os cikkekhez). */
    public static final int[] SZINT_P = {0, 50, 60, 75, 85, 95};
    public static final int[] SZINT_MIN = {0, 0, 55, 70, 80, 90};

    /** A %-ból a szint: 90–100 → 5, 80–89 → 4, 70–79 → 3, 55–69 → 2, alatta 1. */
    public static int szintBol(int p) {
        for (int s = 5; s > 1; s--) {
            if (p >= SZINT_MIN[s]) {
                return s;
            }
        }
        return 1;
    }

    static int szintje(Velemeny v) {
        return v.s >= 1 ? v.s : szintBol(v.p);
    }

    /** Egy AI véleménye. */
    public static final class Velemeny {
        public String d = "";                // olvasni | torolni | "" (hiba)
        public int p;                        // % (v1.18-tól a szintből: 5 → 95, 4 → 85, 3 → 75, 2 → 60, 1 → 50)
        public int s;                        // v1.18: szint 1–5 (0: régi, %-os vélemény – a szint a %-ból jön)
        public String r = "";
        public String q = "";                // kérdés (ha bizonytalan)
        public boolean hiba;
    }

    public static String normDontes(Object o) {
        String d = (o == null ? "" : String.valueOf(o)).trim().toLowerCase(Locale.ROOT);
        if (d.startsWith("t") || d.startsWith("del")) {
            return "torolni";
        }
        if (d.startsWith("o") || d.startsWith("m") || d.startsWith("read") || d.startsWith("save")) {
            return "olvasni";
        }
        return "";
    }

    /** Az AI JSON-válaszából a vélemény (hibánál: hiba = true). */
    public static Velemeny velemeny(String valasz) {
        Velemeny v = new Velemeny();
        try {
            Map<String, Object> m = Tartalom.aiJson(valasz);
            v.d = normDontes(m.get("decision"));
            long sz = Tartalom.Json.szam(m.get("szint"));
            if (sz == 0 && m.get("szint") instanceof String) {
                try {
                    sz = Math.round(Double.parseDouble(((String) m.get("szint")).trim()));
                } catch (NumberFormatException ignored) {
                    sz = 0;
                }
            }
            long p = Tartalom.Json.szam(m.get("confidence"));
            if (p == 0 && m.get("confidence") instanceof String) {
                try {
                    p = Math.round(Double.parseDouble(((String) m.get("confidence")).replace("%", "").trim()));
                } catch (NumberFormatException ignored) {
                    p = 0;
                }
            }
            v.p = (int) Math.max(0, Math.min(100, p));
            if (sz >= 1) {
                v.s = (int) Math.min(5, sz);
                v.p = SZINT_P[v.s];
            } else {
                v.s = szintBol(v.p);
            }
            v.r = vag(Tartalom.egysor(Tartalom.szoveg(m.get("reason"))), 500);
            v.q = vag(Tartalom.egysor(Tartalom.szoveg(m.get("kerdes"))), 600);
            if (v.d.isEmpty()) {
                v.hiba = true;
                v.r = "Hiba: nincs döntés a válaszban";
            }
        } catch (RuntimeException e) {
            v.hiba = true;
            v.r = "Hiba: érvénytelen válasz (" + Gyujto.rovid(e) + ")";
        }
        return v;
    }

    /**
     * Közös döntés (v1.17.1): ha minden válaszoló AI egyetért, a számaik sima átlaga; ha nem (⚖️ különvélemény), a többség
     * átlaga – a különvéleményes a saját %-ával az ai_detail-ben marad. Egyenlő szavazatnál a nagyobb átlag, végül az olvasni.
     */
    public static final class Kozos {
        public String d;                     // null: senki nem válaszolt
        public int p;
        public int s;                        // v1.18: a közös szint (1–5); p = SZINT_P[s]
        public String r = "";
        public boolean egyhangu;
    }

    public static Kozos kozos(Map<String, Velemeny> per) {
        Kozos k = new Kozos();
        List<Integer> olv = new ArrayList<>();
        List<Integer> tor = new ArrayList<>();
        String olvTop = null;
        String torTop = null;
        int olvMax = -1;
        int torMax = -1;
        for (Map.Entry<String, Velemeny> e : per.entrySet()) {
            Velemeny v = e.getValue();
            int sz = szintje(v);
            if ("olvasni".equals(v.d)) {
                olv.add(sz);
                if (v.p > olvMax) {
                    olvMax = v.p;
                    olvTop = e.getKey();
                }
            } else if ("torolni".equals(v.d)) {
                tor.add(sz);
                if (v.p > torMax) {
                    torMax = v.p;
                    torTop = e.getKey();
                }
            }
        }
        if (olv.isEmpty() && tor.isEmpty()) {
            return k;
        }
        double ao = olv.isEmpty() ? -1 : olv.stream().mapToInt(Integer::intValue).average().orElse(0);
        double at = tor.isEmpty() ? -1 : tor.stream().mapToInt(Integer::intValue).average().orElse(0);
        boolean olvNyer = olv.size() != tor.size() ? olv.size() > tor.size() : ao >= at;
        k.d = olvNyer ? "olvasni" : "torolni";
        k.s = (int) Math.max(1, Math.min(5, Math.round(olvNyer ? ao : at)));
        k.p = SZINT_P[k.s];
        k.r = per.get(olvNyer ? olvTop : torTop).r;
        k.egyhangu = olv.isEmpty() || tor.isEmpty();
        return k;
    }

    /** v1.17 (kompatibilitás): az osztó már nem számít – a közös % mindig a (többség) átlaga. */
    public static Kozos kozos(Map<String, Velemeny> per, int oszto) {
        return kozos(per);
    }

    /** Az ai_detail JSON: {"openai": {"d","p","r","q"}, …, "t": idő, "hiba": 1, "kerdes": 1, "uj": 1}. */
    public static String reszletJson(Map<String, Velemeny> per, String ido, boolean kerdes, boolean uj) {
        return reszletJson(per, ido, kerdes, uj, false);
    }

    /** v1.17: lepcso – a 🪜 lépcsős mód első körében bizonytalan, a 2. kör (a többi AI) még hátravan. */
    public static String reszletJson(Map<String, Velemeny> per, String ido, boolean kerdes, boolean uj, boolean lepcso) {
        Map<String, Object> o = new LinkedHashMap<>();
        boolean hiba = false;
        for (String ai : AI) {
            Velemeny v = per.get(ai);
            if (v == null) {
                continue;
            }
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("d", v.d);
            x.put("p", (long) v.p);
            if (v.s >= 1) {
                x.put("s", (long) v.s);
            }
            x.put("r", v.r);
            if (!v.q.isEmpty()) {
                x.put("q", v.q);
            }
            o.put(ai, x);
            hiba |= v.hiba;
        }
        o.put("t", ido);
        if (hiba) {
            o.put("hiba", 1L);
        }
        if (kerdes) {
            o.put("kerdes", 1L);
        }
        if (uj) {
            o.put("uj", 1L);
        }
        if (lepcso) {
            o.put("lepcso", 1L);
        }
        return Tartalom.Json.ir(o);
    }

    /** v1.17: a korábbi vélemények az ai_detail JSON-ból (a hibásak nélkül) – a 🪜 2. körhöz. */
    public static Map<String, Velemeny> korabbiVelemenyek(String det) {
        Map<String, Velemeny> out = new LinkedHashMap<>();
        Object o;
        try {
            o = Tartalom.Json.olvas(det == null ? "" : det);
        } catch (RuntimeException e) {
            return out;
        }
        if (!(o instanceof Map)) {
            return out;
        }
        for (String ai : AI) {
            Object x = ((Map<?, ?>) o).get(ai);
            if (!(x instanceof Map)) {
                continue;
            }
            Map<?, ?> m = (Map<?, ?>) x;
            Velemeny v = new Velemeny();
            v.d = normDontes(m.get("d"));
            v.p = (int) Math.max(0, Math.min(100, Tartalom.Json.szam(m.get("p"))));
            long sz = Tartalom.Json.szam(m.get("s"));
            v.s = sz >= 1 && sz <= 5 ? (int) sz : szintBol(v.p);
            v.r = Tartalom.szoveg(m.get("r"));
            v.q = Tartalom.szoveg(m.get("q"));
            if (!v.d.isEmpty() && !v.r.startsWith("Hiba:")) {
                out.put(ai, v);
            }
        }
        return out;
    }

    /** v1.17 🪜: bizonytalan-e az első kör (egy AI) véleménye: a % a határ alatt van, vagy az AI kérdezett. */
    public static boolean lepcsoBizonytalan(Kozos k, Map<String, Velemeny> per, int szintHatar) {
        if (k.d == null) {
            return false;
        }
        if (k.s <= szintHatar) {
            return true;
        }
        for (Velemeny v : per.values()) {
            if (!v.q.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** Kell-e kérdés: bizonytalan (a közös szint legfeljebb a határ, vagy ⚖️ különvélemény) és valamelyik AI kérdezett. */
    public static boolean kerdesKell(Kozos k, Map<String, Velemeny> per, int szintHatar) {
        if (k.d == null) {
            return false;
        }
        boolean bizonytalan = k.s <= szintHatar || !k.egyhangu;
        if (!bizonytalan) {
            return false;
        }
        for (Velemeny v : per.values()) {
            if (!v.q.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** „Új eset”: nincs rá illő szabály, és a leghasonlóbb 3 korábbi döntés között sincs indoklásos. */
    public static boolean ujEset(List<Szabaly> illo, List<Dontes> hasonlo) {
        if (!illo.isEmpty()) {
            return false;
        }
        for (int i = 0; i < Math.min(3, hasonlo.size()); i++) {
            if (!hasonlo.get(i).indok.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // 🗒 Megjegyzés a napló törölt cikkeihez
    // ══════════════════════════════════════════════════════════════════════════

    static final String MEGJ_SYSTEM = "Te egy személyre szabott hírszűrő AI vagy. A felhasználó TÖRÖLTE ezt a cikket (nem érdekelte).\n"
            + "A cikk tartalmából és (ha van) a profiljából írj EGYETLEN rövid magyar mondatot arról, miről szólt a cikk\n"
            + "és miért valószínű, hogy nem érdekelte. Csak a mondatot írd, semmi mást.{profil}";

    public static String megjSystem(String profil) {
        return MEGJ_SYSTEM.replace("{profil}", profil == null || profil.isEmpty() ? "" : "\n\nPROFIL:\n" + profil);
    }

    public static String megjUser(String cim, String domain, String kategoria, String tartalom) {
        return "Forrás: " + domain + "\nCím: " + cim + "\nKategória: " + (kategoria.isEmpty() ? "–" : kategoria)
                + "\n\nTartalom:\n" + vag(tartalom, 3000);
    }

    /** A válaszból egy mondat (idézőjel, sortörés nélkül, legfeljebb 300 karakter). */
    public static String egyMondat(String s) {
        String t = "";
        for (String sor : (s == null ? "" : s).split("\n")) {        // az első nem üres sor (ha az AI mégis többet írt)
            if (!sor.trim().isEmpty()) {
                t = Tartalom.egysor(sor).trim();
                break;
            }
        }
        while (t.length() > 1 && (t.startsWith("\"") || t.startsWith("„") || t.startsWith("“"))) {
            t = t.substring(1).trim();
        }
        while (t.length() > 1 && (t.endsWith("\"") || t.endsWith("”") || t.endsWith("“"))) {
            t = t.substring(0, t.length() - 1).trim();
        }
        return vag(t, 300);
    }

    // ── segéd ─────────────────────────────────────────────────────────────────────

    /** A profilfájl szövege a fejléc (# …) sorai nélkül. */
    public static String profilTorzs(String fajl) {
        StringBuilder b = new StringBuilder();
        boolean fej = true;
        for (String sor : (fajl == null ? "" : fajl).split("\n")) {
            if (fej && (sor.startsWith("#") || sor.trim().isEmpty())) {
                continue;
            }
            fej = false;
            b.append(sor).append('\n');
        }
        return b.toString().trim();
    }

    public static List<String> lista(String... s) {
        List<String> l = new ArrayList<>();
        Collections.addAll(l, s);
        return l;
    }
}
