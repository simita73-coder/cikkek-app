package __PACKAGE__;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * v1.19: a szolgáltatók aktuális modell-listája (🔄 Modellek lekérdezése a 📝 Tartalom és a 🧭 Triage fülön).
 * Csak a szöveges (chat) modelleket adja vissza: a kép-, hang-, beágyazó stb. modelleket kiszűri.
 * A kulcs csak a kérés fejlécében megy el, a hibaüzenetbe sosem kerül.
 */
public final class ModellLista {
    private ModellLista() {
    }

    public static final class Valasz {
        public int kod;
        public String test = "";
    }

    public interface Http {
        Valasz get(String url, Map<String, String> fejlecek) throws IOException;
    }

    /** Egy modell: azonosító és (ha van) megjelenített név. */
    public static final class Modell {
        public String id;
        public String nev;

        Modell(String id, String nev) {
            this.id = id;
            this.nev = nev == null ? "" : nev;
        }
    }

    static final Pattern OPENAI_IGEN = Pattern.compile("^(gpt-|o\\d|chatgpt-).*");
    static final Pattern OPENAI_NEM = Pattern.compile(
            ".*(audio|realtime|tts|transcribe|image|embedding|search|instruct|dall-e|whisper|moderation|codex|computer-use|-\\d{4}-\\d{2}-\\d{2}$|-\\d{4}$).*");
    static final Pattern GEMINI_NEM = Pattern.compile(".*(embedding|image|tts|audio|live|aqa|robotics|computer-use|veo|imagen|learnlm).*");

    public static List<Modell> lekerdez(String ai, String kulcs, Http h) throws IOException {
        Map<String, String> f = new LinkedHashMap<>();
        String url;
        if ("openai".equals(ai)) {
            url = "https://api.openai.com/v1/models";
            f.put("Authorization", "Bearer " + kulcs);
        } else if ("claude".equals(ai)) {
            url = "https://api.anthropic.com/v1/models?limit=100";
            f.put("x-api-key", kulcs);
            f.put("anthropic-version", "2023-06-01");
        } else if ("gemini".equals(ai)) {
            url = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000";
            f.put("x-goog-api-key", kulcs);
        } else {
            throw new IOException("Ismeretlen AI: " + ai);
        }
        Valasz v = h.get(url, f);
        if (v.kod == 401 || v.kod == 403) {
            throw new IOException("A kulcs nem érvényes vagy nincs jogosultsága (HTTP " + v.kod + ")");
        }
        if (v.kod >= 400) {
            String t = v.test == null ? "" : v.test.replace(kulcs, "…");
            throw new IOException("HTTP " + v.kod + (t.isEmpty() ? "" : ": " + Triage.vag(Tartalom.egysor(t), 200)));
        }
        return szur(ai, v.test);
    }

    /** A válasz feldolgozása és szűrése (tesztelhető, hálózat nélkül). */
    public static List<Modell> szur(String ai, String json) {
        List<Modell> out = new ArrayList<>();
        Object o = Tartalom.Json.olvas(json == null ? "" : json);
        if (!(o instanceof Map)) {
            return out;
        }
        Object lista = ((Map<?, ?>) o).get("gemini".equals(ai) ? "models" : "data");
        if (!(lista instanceof List)) {
            return out;
        }
        for (Object x : (List<?>) lista) {
            if (!(x instanceof Map)) {
                continue;
            }
            Map<?, ?> m = (Map<?, ?>) x;
            if ("openai".equals(ai)) {
                String id = Tartalom.szoveg(m.get("id"));
                if (OPENAI_IGEN.matcher(id).matches() && !OPENAI_NEM.matcher(id).matches()) {
                    out.add(new Modell(id, ""));
                }
            } else if ("claude".equals(ai)) {
                String id = Tartalom.szoveg(m.get("id"));
                if (!id.isEmpty()) {
                    out.add(new Modell(id, Tartalom.szoveg(m.get("display_name"))));
                }
            } else {
                String id = Tartalom.szoveg(m.get("name")).replaceFirst("^models/", "");
                Object mod = m.get("supportedGenerationMethods");
                boolean szoveg = mod instanceof List && ((List<?>) mod).contains("generateContent");
                if (szoveg && id.startsWith("gemini") && !GEMINI_NEM.matcher(id).matches()) {
                    out.add(new Modell(id, Tartalom.szoveg(m.get("displayName"))));
                }
            }
        }
        if (!"claude".equals(ai)) {                     // a Claude-é már a legújabb elöl jön
            out.sort((a, b) -> termeszetes(b.id, a.id));
        }
        return out;
    }

    /** Természetes sorrend: a számokat számként hasonlítja (gpt-10 > gpt-9). */
    static int termeszetes(String a, String b) {
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            char x = a.charAt(i);
            char y = b.charAt(j);
            if (Character.isDigit(x) && Character.isDigit(y)) {
                int i2 = i;
                int j2 = j;
                while (i2 < a.length() && Character.isDigit(a.charAt(i2))) {
                    i2++;
                }
                while (j2 < b.length() && Character.isDigit(b.charAt(j2))) {
                    j2++;
                }
                String na = a.substring(i, i2).replaceFirst("^0+(?=.)", "");
                String nb = b.substring(j, j2).replaceFirst("^0+(?=.)", "");
                int c = na.length() != nb.length() ? Integer.compare(na.length(), nb.length()) : na.compareTo(nb);
                if (c != 0) {
                    return c;
                }
                i = i2;
                j = j2;
            } else {
                if (x != y) {
                    return Character.compare(x, y);
                }
                i++;
                j++;
            }
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }

    /** Az app valódi HTTP-kérése. */
    public static final Http HALOZAT = (url, fejlecek) -> {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setRequestMethod("GET");
            c.setConnectTimeout(20000);
            c.setReadTimeout(30000);
            for (Map.Entry<String, String> e : fejlecek.entrySet()) {
                c.setRequestProperty(e.getKey(), e.getValue());
            }
            Valasz r = new Valasz();
            r.kod = c.getResponseCode();
            InputStream in = r.kod >= 400 ? c.getErrorStream() : c.getInputStream();
            if (in != null) {
                try {
                    r.test = new String(Gyujto.beolvasMind(in), StandardCharsets.UTF_8);
                } finally {
                    in.close();
                }
            }
            return r;
        } finally {
            c.disconnect();
        }
    };
}
