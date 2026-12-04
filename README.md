# Cikkek – v1.5

A Hír-Radar Mobil és a BM Mobil közös telefonos appja az új, egységes adatbázis-felépítéssel.
Egyszerre nyitja meg a **hr.db**-t (Hír-Radar cikkek) és a **bm.db**-t (könyvjelzők), igény szerint a **hb.db**-t is.
A fejléc 📰 HR / 📚 BM gombjával lehet váltani köztük.

## A kód térképe (melyik fájlban mi van)

| Fájl | Mi van benne |
|---|---|
| `src/main.js` | a fő rész: megnyitás, lista, kártya, gombok, szűrők (📁 ❓ 🧠), keresés, címkék, AI-jóváhagyás, 📚 BM-be küldés, megosztás, MHTML, mentés – fejléces szakaszokra (`// ── … ──`) bontva |
| `src/naplo.js` | 📓 a napló (naplo.db): eltávolítás a naplón át, a régi `kimeno` átköltöztetése, szétválasztás, a 📤 csomag naplórésze |
| `src/naplo-ful.js` | a ⚙️ 📓 Napló fül felülete: összesítés, ✂️ szétválasztás, 🗜 tömörítés |
| `src/csere.js` | 📦 csere a laptoppal: 📥 Telefonra csomag beolvasása, 📤 Laptopnak fájl |
| `src/settings-tabs.js` | a ⚙️ Beállítások fülei |
| `src/gyujto-ful.js` | a ⚙️ 📡 Gyűjtés fül: be/ki, gyakoriság, Lekérés most, eredmény, előzmények; a 📡 a statisztika-sorban |
| `src/alap-feeds.js` | az alap forráslista (az asztali Hír-Radar feeds.txt-je) – ebből készül a feeds.txt, ha nincs |
| `android-extra/Gyujto.java` | 📡 a gyűjtő magja (Androidtól független): feeds.txt, letöltés, RSS/Atom, weboldal-kiolvasás (jsoup), rovat, uid |
| `android-extra/GyujtoWorker.java` | 📡 a háttérmunka (WorkManager): időzítés, a cikkek írása a hr.db-be, értesítés |
| `src/merge.js` | 🔀 összevonás egy másik ugyanilyen fájllal |
| `src/dupes.js` | 👯 duplikációk |
| `src/schema.js` | a közös tábla-felépítés, URL-normalizálás, cikk-azonosító (uid) |
| `src/tags.js` | címke-normalizálás, egyesítés |
| `www/index.html` | a felület (HTML + CSS) |
| `android-extra/CikkPlugin.java` | a natív rész: SQLite, fájlok, linknyitás, megosztás |
| `teszt/` | gépi teszt (a natív rész node:sqlite-utánzattal) – lásd lent |

## Fájlok a telefonon

```
Norbi/Cikkek/
  hr.db, bm.db, (hb.db)      ← a DB Kezelő „🔄 Cikkek átalakítás” Telefon mappájából
  naplo.db                    ← a törölt cikkek naplója (v1.3; ha nincs, létrejön)
  feeds.txt                   ← a gyűjtés forráslistája (v1.5; a 📡 fülön az alap lista létrehozható)
  MHTML/                      ← offline mentett cikkek (Vivaldi MHTML Mentő)
  Csere/                      ← 📥 telefonra_….db (Triage) és 📤 laptopnak_….db
  Csere/beolvasva/            ← a már beolvasott csomagok
  Mentes/                     ← napi automatikus mentés: hr, bm, naplo (fájlonként a legutóbbi 2)
```
A régi mappák (Hir-Radar, BM) maradnak, amíg minden rendben nem találtatik.

## Gombok

- Felső sor: ⚙️ beállítások · ↩ visszavonás · ⬇/⬆ dátum · 🔀 véletlen · 📁 rovat (BM-nél kategória) · ❓ hiányzó adat
- ❓ Hiányzó adat szűrő: nincs címke / nincs AI jegyzet / nincs cím (vagy csak az URL) / nincs dátum (vagy 1900, 1970) /
  nincs rovat; VAGY / ÉS. Az épp kiválasztott módra rakódik rá; a törlésre jelölteket csak a 🗑 módban mutatja.
- 🔍 Miben: cím, címkék (alap), rovat, domain, dátum, URL, AI jegyzet, teljes szó – a bejelölés megmarad
- Módok: 🧠 Ellenőrzés · 🛡 védett · 💙 menteni · 📖 olvasni · 🗑 törölni · ✨ mind (új + 💙 + 📖)
- Alsó sor: 🌐/📄 megnyitás (rövid: offline MHTML, hosszú: web) · 🛡 · 📖 · 💙 · 🗑 · ✔ AI javaslatának elfogadása
- 💾 Indoklás: már eldöntött cikknél csak az indoklást menti
- 📚 (fejléc): a hr.db – HB nézetben a hb.db – 💙/📖 cikkeinek átküldése a bm.db-be

## 🧠 Ellenőrzés

- **AI-javaslatok (még nem döntöttem):** javaslat (🗑/📖), közös % -tól -ig (−/+ léptetők), csak a bizonytalanok;
  alapból a legbizonytalanabb elöl.
- **Az én döntéseim:** döntés szerint, az AI-val eltérő / egyező / nincs / „AI döntötte, jóváhagytam”, indoklás nélküliek.
- A kártyán: GPT / Claude / Gemini külön %-kal és indoklással, alattuk a közös javaslat (🗑 piros, 📖 kék).
  A határ (alap 70%) alatt „⚠ bizonytalan”.
- Közös %: ha mindhárom egyetért, az átlag; ha 2:1, a többség átlaga × ⅔ (ezt a Triage számolja).

## Beállítások (fülek, v1.3)

A legutóbb nézett fül megmarad; egy fül adatai akkor számolódnak, amikor megnyitod.

- **📂 Fájlok:** engedély, útvonalak (hr, bm, hb, naplo), 💾 biztonsági mentés, 📄 MHTML-lista.
- **📡 Gyűjtés:** automatikus gyűjtés be/ki, gyakoriság (óra, léptető), értesítés, Lekérés most / Leállítás,
  a legutóbbi kör forrásonként, előzmények, a feeds.txt, háttérfutás (akkumulátorkímélő, rendszerbeállítások).
- **🤖 AI:** bizonytalansági határ; 📖 és 🗑 javaslatok tömeges jóváhagyása %-tól %-ig, 👁 szúrópróbával.
  A jóváhagyott sorok: `decided_by = 'ai_ok'`.
- **🗑 Törlés:** saját törlésre jelöltjeim végleges törlése · 👯 duplikációk · 🔧 védett+törölni javítás.
- **📓 Napló:** összesítés · ✂️ szétválasztás · 🗜 tömörítés (VACUUM).
- **🔄 Csere:** 📥 Telefonra csomag beolvasása · 📤 Laptopnak fájl · 🔀 összevonás.
- **🎨 Kinézet:** dupla érintés elleni védelem · színek.

## 📡 Hír-Radar gyűjtés (v1.5)

Az asztali Hír-Radar lekérésének Java-átirata (`android-extra/Gyujto.java`), a háttérben fut (WorkManager),
akkor is, ha az app be van zárva. Alap: 2 óránként, az első kör a következő páros órában; csak internettel indul;
egy kör legfeljebb 8,5 perc. Egyszerre egy kör fut.

- Forrásonként: GET (böngésző-fejléc, gzip, átirányítások, 15 mp időkorlát; időtúllépésnél nincs újrapróbálás,
  kapcsolódási hibánál egy) → RSS/Atom tételek (cím, link – Atomnál a `rel="alternate"`, üres linknél a `guid` –,
  megjelenés ideje) · ha nincs tétel: weboldal-kiolvasás (a `hr_parsing.py` szabályai, legfeljebb 50 link).
- A rovat a link domainjéből (`resolve_source`: Hírkereső-átirányítás, Google Hírek „ - Forrás” cím-vég, a leghosszabb
  egyező domain nyer). Gépi összevetés: 60 006 valódi cikken azonos a Python eredetivel.
- Mentés a hr.db-be forrásonként egy tranzakcióban: `INSERT OR IGNORE` (uid) és nem a „látott” listáról;
  mezők: uid, url, title, source, domain, add_date (a kör kezdete, „ÉÉÉÉ-HH-NN ÓÓ:PP”), pub_date (az RSS-ből, ha van),
  origin = hr, updated_at. Forrásonként egy sor a `fetch_log` táblába (mint az asztali).
- Az uid Java-ban is ugyanaz: 507 684 valódi webcímen ellenőrizve.
- Az összesítés (forrásonként: talált / új / bájt / hiba) a beállításokban; az előzmények (40 kör) is.
- Értesítés minden kör után (hang nélküli csatorna). Android 13+: az értesítési engedélyt a 📡 fül kéri.

## 📓 Napló (naplo.db, v1.3)

Minden eltávolított cikk (végleges törlés, AI-jóváhagyott törlés, 📚 BM-be küldés, duplikáció, összevonás)
**karcsú sora** a naplóba kerül – egy tranzakcióban a törléssel (ATTACH). Napló nélkül az app nem töröl.

- Mezők: `uid` (kulcs), url, title, domain, source, category, custom_tags, datum, decision, decided_by, decided_at,
  reason, protected, ai_decision, ai_score, ai_reason, **megjegyzes**, **megj_kell**, **tartalom**, **forras** (hr/bm/hb),
  **mod** (torles/bm/dupla/osszevonas/latott), naplozva, **kiment**.
- A hosszú AI-tartalom (`note`) nem kerül át – kivéve, ha egy 🗑 cikkhez se saját indoklás, se egyetértő AI-indoklás
  nincs: ilyenkor `megj_kell = 1` és a tartalom a `tartalom` mezőben vár, amíg a Triage egymondatos megjegyzést
  nem ír belőle (utána a tartalom törlendő). Ha az AI is törlést javasolt, az AI indoklása a `megjegyzes`.
- A Triage a `mod = 'dupla'` sorokat ne vegye döntésnek (a megmaradó cikk viszi a döntést).
- A régi `kimeno` tábla tartalma az első megnyitáskor a naplóba költözik (a `mod` a döntésből), a tábla kiürül.
- **Szétválasztás:** a „látott” listán lévő, mégis a fájlban maradt cikkek (pl. a laptopos hr.db másolatában)
  a naplóba kerülnek (`mod = latott`, `kiment = 1` – a laptopon már megvannak).
- Átlagos méret: ~0,4 kB / cikk (a hr.db-ben ~0,6 kB + az AI-tartalom).

## Adatszabályok (a laptopos programoknak is)

- Az azonosító a `uid` (a normalizált URL cyrb53-a) – ugyanaz, mint a DB Kezelőben.
- `decision`: '' | menteni | olvasni | torolni · `decided_by`: en | ai | ai_ok.
- **Telefonra csomag** beolvasásakor: új cikk csak akkor jön be, ha nincs a hr.db-ben, a `latott` és a `kimeno` táblában.
  Meglévő cikknél csak az AI- és tartalommezők frissülnek (üres értékkel nem ír felül); a döntés, az indoklás,
  a védelem **soha** nem változik; a csomag címkéi (és a régi `tags` mező tartalma) csak **hozzáadódnak** a meglévőkhöz.
- **Egy címke mező (v1.2):** a címkék a `custom_tags` mezőben vannak – a tieid és az AI-éi együtt. A régi `tags`
  (AI címkék) mező tartalma minden fájl első megnyitásakor EGYSZER hozzáadódik (`meta.ck_tags_atmasolva`);
  a `tags` mező érintetlen marad (biztonsági másolat), de az app már nem használja.
- **Laptopnak fájl** (`meta.kind = laptopnak`): a `bookmarks` táblában a legutóbbi 📤 óta módosított cikkek
  (`valtozott` tábla) teljes sorai, és a naplóból a még ki nem ment hr-cikkek (`forras = 'hr' AND kiment = 0`,
  a karcsú mezőkkel; a `note` csak a megjegyzésre várók tartalma); plusz a teljes `latott` lista.
  A 📤 után a naplósorok `kiment = 1` jelet kapnak. Ha egy sor döntése üres, a döntést a telefonon visszavontad.
- Eltávolításkor a cikk azonosítója a `latott` listára kerül, így semmi nem hozza vissza.
- Az app saját táblája a hr.db-ben: `valtozott`; a `meta` táblában `last_export`. (A v1.0–v1.2 `kimeno` táblája üres marad.)

## Építés (GitHub)

1. Új repó: `cikkek-app`. Töltsd fel a mappa tartalmát (a `node_modules`, `android`, `www/app.js` nem kell).
2. A `build-apk.yml`-t kézzel hozd létre a repóban: `.github/workflows/build-apk.yml`.
   (v1.5: frissült – Gradle-gyorsítótár és háromszori újrapróbálás, ha a Maven-tároló „429 Too Many Requests”-et ad.)
3. A build végén a Releases alatt: **Legfrissebb Cikkek APK** → `cikkek.apk`.

AppId: `hu.norbi.cikkek` – külön app, a Hír-Radar Mobil és a BM Mobil mellett is fut.

## Gépi teszt (`teszt/`)

A felület jsdom-ban fut, a natív részt (CikkPlugin) egy node:sqlite-utánzat helyettesíti, Android-szerű
viselkedéssel (a lekérdezések paraméterei szövegként kötődnek, az ATTACH nem hoz létre új fájlt).
Node 22+ kell: `npm run build`, majd `cd teszt && npm install && node run.mjs`.

## Verziók

- **v1.5** – 📡 Hír-Radar gyűjtés a telefonon, a háttérben (Java + jsoup + WorkManager): 2 óránként, értesítéssel;
  új ⚙️ 📡 Gyűjtés fül; 📡 a statisztika-sorban; a cikkek megjelenési ideje (pub_date) is mentődik;
  a build újrapróbál, ha a Maven-tároló épp visszautasít.

- **v1.4** – 📚 BM-be küldés 🏹 HB nézetben is (a hb.db 💙/📖 cikkei; a HB-s BM-állapot és kategória megmarad).

- **v1.3** – 📓 Napló (naplo.db): minden eltávolított cikk karcsú sora oda kerül (a régi `kimeno` helyett), a hr.db / bm.db
  kicsi marad; ✂️ szétválasztás és 🗜 tömörítés; a ⚙️ Beállítások fülekre bontva; a mód-gombok sora a keresősáv fölé
  került (v1.2.1); a 📤 Laptopnak fájl Androidon is létrejön (előbb létrehozza, aztán csatolja); kód: a Csere a saját
  fájljába (csere.js) került.

- **v1.2** – ❓ Hiányzó adat szűrő (a BM Mobilból); bővebb keresés (címkék, domain, AI jegyzet), a bejelölés megmarad;
  egy címke mező: a régi AI címkék egyszer átkerülnek a címkék közé, a kártyán már nem külön.

- **v1.1** – a ✨ alatti szám a ✨ lista darabszáma (új + 💙 + 📖); új színbeállítások: felső gombok, alsó nagy gombok,
  mezők (keresés, indoklás) és dobozok kerete (üres = alap).

- **v1.0** – első kiadás: hr.db + bm.db (+ hb.db) együtt, 🧠 Ellenőrzés AI-véleményekkel, tömeges AI-jóváhagyás,
  📥/📤 csere a laptoppal, 📚 BM-be küldés, összevonás, duplikációk, MHTML, napi mentés.
