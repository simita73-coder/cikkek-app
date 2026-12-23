# Cikkek – v1.23

A Hír-Radar Mobil és a BM Mobil közös telefonos appja az új, egységes adatbázis-felépítéssel.
Egyszerre nyitja meg a **hr.db**-t (Hír-Radar cikkek) és a **bm.db**-t (könyvjelzők), igény szerint a **hb.db**-t is.
A fejléc 2. sorában a 📰 HR ▾ gombbal (lenyíló menü) lehet választani köztük.

## A kód térképe (melyik fájlban mi van)

| Fájl | Mi van benne |
|---|---|
| `src/main.js` | a fő rész: megnyitás, lista, kártya, gombok, szűrők (📁 ❓ 🧠), keresés, címkék, AI-jóváhagyás, 📚 BM-be küldés, megosztás, MHTML, mentés – fejléces szakaszokra (`// ── … ──`) bontva |
| `src/naplo.js` | 📓 a napló (naplo.db): eltávolítás a naplón át, a régi `kimeno` átköltöztetése, szétválasztás, a 📤 csomag naplórésze |
| `src/naplo-ful.js` | a ⚙️ 📓 Napló fül felülete: összesítés, ✂️ szétválasztás, 🗜 tömörítés |
| `src/csere.js` | (v1.8 óta rejtve) a régi 📥 / 📤 csere a laptoppal – a Triage most a telefonon fut |
| `src/triage-ful.js` | 🧭 a ⚙️ Triage fül: profil, AI-javaslatok, ❓ kérdések, 🧩 saját szabályok (szerkesztő), 📌 példa, 🗒 megjegyzések, 📈 pontosság |
| `src/settings-tabs.js` | a ⚙️ Beállítások fülei |
| `src/gyujto-ful.js` | a ⚙️ 📡 Gyűjtés fül: be/ki, gyakoriság, Lekérés most, eredmény, előzmények; a 📡 a statisztika-sorban |
| `src/alap-feeds.js` | az alap forráslista (az asztali Hír-Radar feeds.txt-je) – ebből készül a feeds.txt, ha nincs |
| `android-extra/Gyujto.java` | 📡 a gyűjtő magja (Androidtól független): feeds.txt, letöltés, RSS/Atom, weboldal-kiolvasás (jsoup), rovat, uid |
| `android-extra/GyujtoWorker.java` | 📡 a háttérmunka (WorkManager): időzítés, a cikkek írása a hr.db-be, értesítés |
| `android-extra/GyujtoSzolgaltatas.java` | 📡 (v1.11) a gyűjtő kör előtér-szolgáltatásként – az ébresztő ezt indítja (a háttérmunkát a gyártói energiakezelés visszatarthatja) |
| `android-extra/GyujtoRiaszto.java` | ⏰ a gyűjtés pontos időzítése (Android-ébresztő) és újraütemezése újraindítás / frissítés / óraállítás után |
| `android-extra/NaploFajl.java` | 📄 a naplófájlok (`Cikkek/Naplok/`): gyűjtés körönként + napi összesítő, tartalomírás hibái |
| `src/tartalom-ful.js` | 📝 a ⚙️ Tartalom fül: AI/modell/kulcs/ár, ▶ ⏸ ⏹, 🧪 próba, keret, szálak, témák, költség, legutóbbiak; 📝 a statisztika-sorban |
| `android-extra/Tartalom.java` | 📝 a tartalomírás magja (Androidtól független): cikk letöltése és szövege, AI-hívás (OpenAI / Gemini / Claude), JSON, címkék, sor |
| `android-extra/TartalomSzolgaltatas.java` | 📝 a futtató: előtér-szolgáltatás állandó értesítéssel, munkás szálak, írás a hr.db / bm.db / hb.db-be, napi keret, költség; kötegelt módban az előkészítés és a küldés |
| `android-extra/Koteg.java` | 📦 a kötegelt mód magja (Androidtól független): kérések gyűjtése fájlba, küldés, állapot, eredmények, lemondás (Claude Message Batches API) |
| `android-extra/Triage.java` | 🧭 a Triage magja (Androidtól független): AI-hívás rendszer-utasítással, 🧩 szabályfájl, hasonló döntések keresője, profil-kérések, besorolás, közös döntés, kérdés, új eset |
| `android-extra/TriageSzolgaltatas.java` | 🧭 a futtató: előtér-szolgáltatás értesítéssel; 📊 profil, 🤖 javaslat (3 AI párhuzamosan), 🗒 megjegyzés; írás a hr / hb / bm / naplo fájlba |
| `src/mhtml.js` | 💾 MHTML a telefonon: a ⚙️ 💾 MHTML fül beállításai, 🧪 próba-mentés, egy és több cikk mentése, a fájlnév (a Vivaldi Mentőé) |
| `src/mhtml-tanito.js` | 👆 tanító mód (v1.15): koppintás a felugró ablak gombjára → rules.txt-sor (kattintás szövegre / kijelölőre, eltüntetés, koordináta) |
| `src/mhtml-tomeg.js` | 💾 tömeges MHTML-mentés (v1.14): db / állapot / domain / rovat szűrők, kör, sorrend, leállási feltételek, 🌑 fekete képernyő, hibák listája, napló |
| `android-extra/MhtmlMento.java` | 💾 a mentés: láthatatlan böngésző (WebView) asztali nézetben, rules.txt, süti-gombok, süti-sávok eltüntetése, görgetés, reklámszűrő, MHTML |
| `android-extra/KotegWorker.java` | 📦 negyedóránként ellenőrzi a kötegeket (bezárt appnál is), és beírja a kész eredményt |
| `www/tag_case_map.json` | a címke-szótár (a laptopos HunterBoté) – ha a Cikkek mappában is van ilyen, az az elsőbb |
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
  tag_case_map.json           ← (nem kötelező) frissebb címke-szótár a laptopról; ha nincs, az app beépítettje
  MHTML/                      ← offline mentett cikkek (Vivaldi MHTML Mentő)
  Csere/                      ← 📥 telefonra_….db (Triage) és 📤 laptopnak_….db
  Csere/beolvasva/            ← a már beolvasott csomagok
  rules.txt                   ← 💾 (nem kötelező) a süti-ablakok kattintási szabályai – a laptopos URL_to_MHTML-é (v1.9)
  reklam.txt                  ← 💾 (nem kötelező) saját reklámszűrő-lista, soronként egy domain (v1.9)
  MHTML/Proba/                ← 💾 a 🧪 próba-mentések
  domain_alias.txt            ← (nem kötelező, v1.12) saját domain-álnevek: forrás-host = fő-host
  Triage/                     ← 🧭 profil_openai.txt, profil_claude.txt, profil_gemini.txt, szabalyaim.txt (v1.8)
  Mentes/                     ← napi automatikus mentés: hr, bm, naplo (fájlonként a legutóbbi 2)
```
A régi mappák (Hir-Radar, BM) maradnak, amíg minden rendben nem találtatik.

## Gombok

- Felső sor: ⚙️ beállítások · ↩ visszavonás · ⬇/⬆ dátum · 🔀 véletlen · 📁 rovat / 🗂 kategória · ❓ hiányzó adat
- ❓ Hiányzó adat szűrő: nincs címke / nincs AI jegyzet / nincs cím (vagy csak az URL) / nincs dátum (vagy 1900, 1970) /
  nincs rovat; VAGY / ÉS. Az épp kiválasztott módra rakódik rá; a törlésre jelölteket csak a 🗑 módban mutatja.
  v1.13: 🔁 Fordítva kapcsoló – „csak ahol MEGVAN” (Van címke / Van tartalom / …; a ❓ gomb ilyenkor a saját,
  állítható színét kapja); 📦 csak a kötegben várók (még nem jöttek vissza); 🕒 a legfrissebb tartalom elöl
  (a tartalomírás ideje, `ai_date` szerint – a ⬆⬇🔀 helyett, amíg be van kapcsolva).
- 🔍 Miben: cím, címkék (alap), rovat, domain, dátum, URL, AI jegyzet, teljes szó – a bejelölés megmarad
- Módok: 🧠 Ellenőrzés · 🛡 védett · 💙 menteni · 📖 olvasni · 🗑 törölni · ✨ mind (új + 💙 + 📖)
- Alsó sor: 🌐/📄 megnyitás (rövid: offline MHTML, hosszú: web) · 🛡 · 📖 · 💙 · 🗑 · ✔ AI javaslatának elfogadása
- 💾 Indoklás: már eldöntött cikknél csak az indoklást menti
- Fejléc (v1.6): 1. sor a feliratok (Cikkek, verzió, fájl, méret), 2. sor a gombok: 📰 HR ▾ (adatbázis-választó
  lenyíló menü) · ▲/▼ gombsorok · 🌙/☀️ · 📝 · 💾 · 📚 ▾
- 📝 (v1.9): tartalom (AI-összefoglaló, kategória, címkék) a látható cikkhez, a 📝 Tartalom fül beállításaival – ha már
  van, kérdez, és felülírja. 💾 (v1.9): MHTML mentés a látható cikkről (lásd lent). Mindkettő minden nézetben.
- Kártya (v1.9): a dátum mellett „MHTML” buborék, ha van offline mentés (színe a 🎨 Kinézet fülön).
- 📚 ▾ (fejléc): a hr.db – HB nézetben a hb.db – 💙/📖 cikkeinek átküldése a bm.db-be. v1.9: lenyíló menü:
  📚 BM-be küldés · 📝 Tartalom + küldés (előbb tartalom, ahol még nincs) · 💾 MHTML + küldés (előbb MHTML, ahol még
  nincs). Az előkészítés ⏹-mel megállítható (akkor a küldés elmarad); a hibás cikkek domainnel listázva. Ha a
  tartalomírás kulcs- / egyenleg- / nethiba miatt áll le, a küldés elmarad. A hibás MHTML-ű cikk is átmegy.
- Statisztika-sor: 📝 a futó tartalomírás kész cikkei · 📡 a legutóbbi gyűjtés (koppintásra a fülük nyílik)

## 🧠 Ellenőrzés

- **AI-javaslatok (még nem döntöttem):** javaslat (🗑/📖), közös % -tól -ig (−/+ léptetők), csak a bizonytalanok;
  alapból a legbizonytalanabb elöl.
- **Az én döntéseim:** döntés szerint, az AI-val eltérő / egyező / nincs / „AI döntötte, jóváhagytam”, indoklás nélküliek.
- A kártyán: GPT / Claude / Gemini külön %-kal és indoklással, alattuk a közös javaslat (🗑 piros, 📖 kék).
  A határ (alap 70%) alatt „⚠ bizonytalan”.
- Közös %: ha mindhárom egyetért, az átlag; ha 2:1, a többség átlaga × ⅔ (ezt a Triage számolja).

## Beállítások (fülek, v1.3)

A legutóbb nézett fül megmarad; egy fül adatai akkor számolódnak, amikor megnyitod. A fülek két sorban vannak,
soronként 5 (v1.6.2) – a második sorban van hely újaknak (🧭 Triage).

- **📂 Fájlok:** engedély, útvonalak (hr, bm, hb, naplo), 💾 biztonsági mentés.
- **💾 MHTML** (v1.14): tömeges mentés, a mentés beállításai, 🧪 próba, 📄 MHTML-lista (Vivaldi).
- **📝 Tartalom (v1.6):** AI-tartalomírás – lásd lent.
- **📡 Gyűjtés:** automatikus gyűjtés be/ki, gyakoriság (óra, léptető), értesítés, Lekérés most / Leállítás,
  a legutóbbi kör forrásonként, előzmények, a feeds.txt, háttérfutás (akkumulátorkímélő, rendszerbeállítások).
- **🤖 AI:** bizonytalansági határ; 📖 és 🗑 javaslatok tömeges jóváhagyása %-tól %-ig, 👁 szúrópróbával.
  A jóváhagyott sorok: `decided_by = 'ai_ok'`.
- **🗑 Törlés:** saját törlésre jelöltjeim végleges törlése · 👯 duplikációk · 🔧 védett+törölni javítás.
- **📓 Napló:** összesítés · ✂️ szétválasztás · 🗜 tömörítés (VACUUM).
- **🔀 Összevon:** összevonás egy másik ugyanilyen fájllal (v1.8: a 📥 / 📤 csere kivéve). v1.10: a 🔎 Fájl keresése
  a megadott név mellett a mappa **időbélyeges csomagjait** is listázza (a HunterBot v1.34 gyűjtőfájljai:
  `hb_ÉÉÉÉ-HH-NN_ÓÓPP[_n].db`), időrendben, jelölőkkel – egyszerre több is összevonható, a legrégebbivel kezdve
  (egy biztonsági másolat előtte; hiba esetén a többi kimarad). A típust a név eleje adja (hb_… → hb), az
  időbélyeg nem számít. Kapcsolóval (alap: be) az összevont csomag a `beolvasva/` almappába kerül.
- **🧭 Triage (v1.8):** lásd lent.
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
- **Pontos időzítés (v1.6.2):** a kör kerek időpontra indul (2 óránként: 0:00, 2:00, 4:00…) Android-ébresztővel
  (pontos riasztás, mélyalvásban is), nem csúszik el. Óránként egy őrszem-munka ellenőrzi: ha egy kör 20 percnél
  többet késik, „pótlás” körként elindítja. Újraindítás, app-frissítés és óraállítás után újraütemez. Ha a rendszer
  nem adja meg a pontos riasztást, a 🔋 Háttérfutás részben ⏰ gombbal kérhető (addig néhány percet csúszhat).
- **Naplófájl (v1.6.2):** `Cikkek/Naplok/gyujtes_ÉÉÉÉ-HH.txt` (havonta új fájl). Soronként egy kör: idő, időzített /
  kézi / pótlás, időtartam, új cikk (talált), hibás források a hibával, letöltött MB, „ma eddig”. Éjfél után az első
  kör elé a napi összesítő kerül: a nap összes új cikke és forrásonként (a legtöbbtől lefelé, a hibás forrásokkal).

## 📝 AI-tartalomírás (v1.6)

A laptopos HunterBot „Radar AI-feldolgozás” telefonos változata. Cikkenként: valódi cím, megjelenés napja,
kategória („Fő - Al”), 3–8 címke, 3–5 mondatos összefoglaló – ugyanazzal a prompttal, mint a laptopon.

- **Kézzel indul** (▶), előtér-szolgáltatásként fut állandó értesítéssel (⏸ / ⏹ az értesítésben is), zárolt
  képernyővel is. Leáll: ha elfogynak a cikkek · eléri a napi keretet (alap 3000) · végleges AI-hiba (rossz kulcs,
  elfogyott egyenleg, elfogyott napi ingyenes Gemini-keret, ismeretlen modell) · 10 átmeneti AI-hiba egymás után.
- **Melyik cikkek:** hr.db – amelyiknek még nincs AI-állapota (`ai_status` üres); bm.db és (v1.7) hb.db – amelyiknek
  nincs összefoglalója (`note` üres), nem hibás és nincs kötegben. A ↻ gomb a „HIBA” jelölésűeket visszateszi a sorba.
  A HunterBot v1.33 „🤖 AI-tartalom” kikapcsolva csak címet, webcímet, dátumot ment – ezeket írja meg a telefon.
- **❌ Hibák oka (v1.6.2):** a hibás cikkek csoportonként (🔗 404/410 · 🚫 a szerver elutasította · 📄 túl rövid ·
  🍪 süti-oldal · 🤖 az AI szerint nem cikk · ⚠️ AI-válaszhiba · ⚙️ feldolgozási hiba · ❓ egyéb), csoportonként ↻.
- **Naplófájl (v1.6.2):** `Cikkek/Naplok/tartalom_ÉÉÉÉ-HH.txt`: indulás és vége (összesítővel), minden ❌ hiba
  (ok, forrás, cím, webcím), az átmeneti ⚠️ AI-hibák és a ⛔ leállás oka.
- **Írás:** csak az üres mezőket tölti ki (category, note, pub_date, orig_title); a címkék (custom_tags) bővülnek,
  a meglévők maradnak. `ai_status = 'OK'` vagy `'HIBA: …'`, `ai_date`.
- **Sorrend:** 🎯 témák találatai → eldöntetlenek véletlen sorrendben → a már eldöntöttek; a gyűjtés közben hozott
  új cikkek (félóránként átveszi) kerülnek sorra elsőként. A témák és a napi keret futás közben is módosíthatók.
- **AI:** OpenAI / Gemini / Claude, választható modell (vagy egyéni név). A kulcs az app saját tárhelyén van
  (nem a Cikkek mappában → a Mega nem tölti fel). A `gemini-3.5-flash-lite` csak kártya nélküli
  projekt kulcsával ingyenes (napi kerettel, magyar idő szerint 9:00-kor nullázódik); számlázásos projektnél fizetős,
  ezért az alapár 0,30 / 2,50 $ – ingyenes kulcsnál írd át 0 / 0-ra.
- **Költség:** a szolgáltató tokenszámaiból × a beírt ár ($ / 1M token; modellenként megjegyzi). Ma / összesen / átlag.
- **🧪 Próba:** egy cikk elkészítése mentés nélkül; „🔁 Ugyanez újra” másik modellel – összehasonlításhoz.
- Eltérés a laptoptól: nincs Chrome – ha a sima letöltés nem ad elég szöveget, „HIBA: túl rövid…” (a laptopon is
  csak ~5%-nál kellett a böngésző). A süti-/hozzájárulási oldalt (pl. Google Hírek) az AI-hívás előtt felismeri,
  így arra nem megy pénz; a meta-refresh / JavaScript-átirányítást (pl. rd.hirkereso.hu) követi.

## 📦 Kötegelt tartalomírás (v1.7)

A Claude „Message Batches” szolgáltatása: fél áron dolgozik, az eredmény általában 1 órán belül (legkésőbb 24 óra
alatt) kész. A sok régi cikkhez (pl. a HunterBot origós archívuma a hb.db-ben).

- **Be:** ⚙️ 📝 Tartalom → 📦 Kötegelt mód (csak Claude-dal). Köteg mérete (alap 2000 cikk, léptető ±500), kötegelt
  napi keret (alap 10 000, ±1000) – a sima napi kerettől független.
- **▶ Indítás:** a telefon letölti a cikkeket és elkészíti a kéréseket (ugyanaz a prompt, mint a sima módban), de
  nem vár az AI-ra: egy fájlba gyűjti őket, és ha összegyűlt egy köteg, egyben elküldi. A kötegben lévő cikkek
  `ai_status = 'KÖTEG: <azonosító>'` jelölést kapnak (így nem mennek el kétszer; a kártyán „📦 Kötegben”).
  Leállításkor a félkész köteg is elmegy. A 🎯 témák itt is előre kerülnek. Az előkészítés hibái (404, túl rövid,
  süti-oldal) AI nélkül, ingyen „HIBA” jelölést kapnak.
- **Eredmény:** a KotegWorker negyedóránként ránéz (bezárt appnál is; „↻ Kötegek ellenőrzése most” gomb is van).
  A kész köteg eredményét beírja (mint a sima mód: csak az üres mezőket tölti ki, a címkék bővülnek), értesítést küld.
  A hibás válasz (NEM CIKK, érvénytelen) „HIBA” lesz; a túlterhelt, lejárt, lemondott kérések cikkei visszakerülnek
  a sorba. Ha közben kézzel visszatettél vagy töröltél egy cikket, arra nem ír rá.
- **Költség:** a beírt ár fele (a napi költségbe beszámít). A kötegek listája: küldés ideje, cél, darab, állapot,
  kész / hibás / vissza, költség; a folyamatban lévő ✖-szel lemondható (a kész kérések eredménye megmarad).
- **Fájlok:** a gyűlő kérések és a kötegek adatai az app saját tárhelyén (nem a Mega-mappában). Amíg köteg van
  feldolgozás alatt, ne cseréld ki a cél-adatbázis fájlját (az eredmény a régi fájl cikkeihez tartozik).
- **Naplófájl:** `Naplok/tartalom_ÉÉÉÉ-HH.txt`: „INDUL (📦 KÖTEGELT)”, „📦 KÖTEG ELKÜLDVE”, „📦 KÖTEG KÉSZ” és a
  köteg hibás cikkei.

## 🧭 Triage a telefonon (v1.8)

A laptopos Triage 2.1 átirata: három AI (GPT, Claude, Gemini) mondja meg a te döntéseid alapján, mi kell és mi nem.
A kulcsok a 📝 Tartalom fülről jönnek; mindhárom AI külön kapcsolható, és mindegyiknek külön modellje van a
profilhoz (erősebb) és a besoroláshoz (olcsóbb).

- **📊 Profil:** a kiválasztott fájlok (☑ hr, hb, bm, napló) döntéseiből AI-nként egy profil
  (`Cikkek/Triage/profil_<ai>.txt`). Jelölők: ☑ indoklással, ☑ indoklás nélkül, ☐ az AI-é, amit jóváhagytam.
  Adagonként (alap 3000 döntés) kér részprofilt, az indoklásosakat minden adagba szétosztja, a végén összefésüli.
  500 új döntés után a fül jelzi, hogy érdemes újat készíteni.
- **🤖 AI-javaslatok:** cél (☑ hr, ☑ hb, ☐ bm); ☑ csak tartalommal bíró cikkek; ☑ véletlenszerű X cikk (alap 1000,
  ±500; kikapcsolva a legújabbak); ☐ a már eldöntöttek is (a 📈 pontossághoz). Hasonló döntések: 8. Egy cikket a három
  AI párhuzamosan sorol be; a rossz kulcsú / elfogyott egyenlegű AI kiesik, a többi folytatja. Az eredmény ugyanoda
  kerül, ahová a laptopos Triage írta (`ai_decision`, `ai_score`, `ai_reason`, `ai_detail`), így a 🧠 Ellenőrzés
  szűrői változatlanok. Újra sorra kerül a cikk, ha az előző javaslat hibás volt, vagy azóta tartalom készült hozzá.
- **🧩 Saját szabályok** (`Cikkek/Triage/szabalyaim.txt`): név, csoport (✅ mindig kell · ⚖️ függ · ⛔ soha),
  kulcsszavak, indoklás, „kell, ha” / „nem kell, ha”, példák (+ / −). Az AI-k ezeket veszik a legerősebbnek
  (utána a hasonló korábbi döntéseidet, végül a profilt). Szerkeszthető űrlapon vagy 📝 szövegként.
  A kártyán: 🧩 az illő szabály, 🆕 új eset (nincs illő szabály és indokolt hasonló döntés). Döntéskor az illő szabály
  indoklása magától az indoklásba kerül (kapcsolóval, alap: be). 📌 (az indoklás sorában): a cikk példának egy szabályhoz.
- **🧩 A kijelölt szabályokra (v1.16):** a szabályok négyzettel kijelölhetők; mellettük: hány eldöntetlen cikkre
  illenek és ebből hány vár javaslatra. A kulcsszavakat a címben, a címkékben, a rovatban és a **webcímben** keresi
  (ékezettől, kis-nagybetűtől, elválasztótól függetlenül – a kártya 🧩 jele is). **👁 Megnézem**: a főoldalon kiszűri
  (vesszővel, VAGY). **🧭 Triage a kijelöltekre**: csak ezekre a cikkekre javasol a 3 AI, a cím alapján is (a
  „csak tartalommal” kapcsoló itt nem számít; az „Egy futás” száma igen). **📝 Tartalom, majd 🧭 Triage**: tartalom a
  kijelölt szabályok olvasásra javasolt és bizonytalan (a határ alatti %) cikkeihez, a választott AI-val (alap: 📦 Claude
  kötegelt; a modell és az ár a 📝 Tartalom fül szerint, a fül beállításai nem változnak), fájlonként; utána – kötegnél
  a visszaérkezés után, akár a következő megnyitáskor – magától indul a 🧭 ezekre (a friss tartalommal újra besorol).
- **❓ Kérdések:** ahol az AI-k bizonytalanok (közös % a határ alatt, alap 50, vagy nem egyhangúak), 2–3 mondatban
  leírják, mi hiányzik a profilodból (legfeljebb 30 / futás). A listában válaszolsz (ez lesz az indoklás és a
  döntés), ➕ Szabálynak gombbal szabály is lehet belőle.
- **🗒 Megjegyzések:** a napló törölt cikkeihez (`megj_kell = 1`) egymondatos „miért nem kellett” a tartalomból
  (Claude, ha nincs: Gemini, GPT); utána a tartalom törlődik.
- **📈 Pontosság:** AI-nként mennyire egyezett a döntéseiddel, és milyen gyakran tért el a másik kettőtől.
- Költség, napló, ⏹ leállítás; zárolt képernyővel is fut (értesítés).

## 💾 MHTML a telefonon (v1.9)

A laptopos URL_to_MHTML (Playwright) lépései Android-böngészővel (WebView – ugyanaz a Chromium-motor):
betöltés asztali nézetben (1280×720) → várakozás (alap 2 mp) → a `rules.txt` illő sorai → az általános
„Elfogadom / Mindet elfogadom…” gombok (ha a szabályok nem kattintottak) → a megmaradt süti- és adatvédelmi sávok,
teljes képernyős takarók eltüntetése → lassú görgetés az aljáig (a később töltődő képekért) → mentés.
A koppintás valódi érintés a megtalált gomb közepén; ha a gomb utána még látszik, JS-kattintás is.
A fájl a `MHTML/` mappába kerül, a Vivaldi MHTML Mentő nevével (`dátum_cím_idHR<uid>_domain.mhtml`) – a 📄 gomb
és a lista-módszer változatlanul működik. Ha már van, ugyanazt a fájlt írja felül.

- **Beállítások** (⚙️ 💾 MHTML, v1.14 előtt 📂 Fájlok): 🚫 reklámszűrő (be) · 🍪 süti-ablak szolgáltatók tiltása (ki) · 👆 általános
  süti-gombok (be) · 🧹 süti-sávok eltüntetése (be) · ⬇ görgetés (be) · 🖥 asztali nézet (be) · 👁 látható mentés
  (ki) · várakozás (0–60 mp) · időkorlát (10–300 mp; utána a betöltött részt menti).
- **rules.txt** (a Cikkek mappában, a laptopos formátum): `domain | gomb szövege [| várakozás mp]` ·
  `domain | coord | x, y` (asztali nézetben a laptoppal egyező) · `domain | delay | mp` · újdonság:
  `domain | css | kijelölő` (az elemek eltávolítása, az azonos eredetű keretekben is) · v1.15: `domain | click | kijelölő`
  (kattintás az első látható illő elemre). `#` = kikapcsolt sor.
- **reklam.txt**: saját reklámszűrő-domainek, soronként egy. A beépített lista a nagy reklám- és mérőszolgáltatók.
- **🧪 Próba-mentés**: tetszőleges webcím az `MHTML/Proba/` mappába; az eredmény (méret, idő, 🚫 letiltott kérés,
  👆 kattintás, 🧹 eltüntetett elem) és „📋 Az utolsó mentés lépései” – a laptopos mentéssel való összevetéshez.
- Egyszerre egy mentés fut; az oldal nem navigálhat el (a koppintás nem visz másik oldalra).

### 👆 Tanító mód (v1.15)

A 🧪 Próba mezőben lévő oldal megnyílik a képernyő tetején, ugyanabban az asztali nézetben (1280×720, reklámszűrővel),
ahogy a mentés látja. Görgetni egy ujjal, nagyítani két ujjal lehet; egy rövid koppintás viszont nem jut el az oldalhoz:
az app megnézi, mi van az ujj alatt, lilán körberajzolja, és az alsó panel felajánlja:
- **👆 Kattintson rá** – ha a gombnak (vagy a gombot tartalmazó linknek) rövid szövege van: `domain | Elfogadom`
  (a laptopos app is érti), különben `domain | click | kijelölő` (pl. az X ikon: `button[aria-label="Bezárás"]`);
- **🧹 Tüntesse el** – `domain | css | kijelölő`; **⬆ Nagyobb elem** a szülőre lép (pl. a teljes ablakig);
- **📍 Koordináta** – `domain | coord | x, y` (1280×720-as nézetben, mint a laptopon) – idegen keretben (iframe)
  lévő gombhoz, amibe a script nem lát bele.
A sor a rules.txt végére kerül, a művelet rögtön le is fut (látszik a hatása). ↻ Újratöltés: elölről. A kijelölő
egyedi: azonosító → aria-label / title / data-testid → osztályok (a gépi, számos nevűek nélkül) → útvonal.

### 💾 Tömeges mentés (v1.14)

A ⚙️ 💾 MHTML fül tetején. Szűrők, sorban:
1. **Adatbázis** – 📰 HR · 📚 BM · 🏹 HB kapcsolók (több is lehet; sorrend BM → HB → HR), a gombon: hány cikknek
   nincs még MHTML-je.
2. **Állapot** – 🛡 védett · 📖 olvasni · 💙 menteni (bármelyik illik). Ha egyik sincs bekapcsolva, nem indul:
   eldöntetlen cikket nem ment.
3. **Domain és rovat** – jelölőnégyzetek darabszámmal. A rovat az URL első, nem csak számból álló része, ami nem a
   cikk neve (`origo.hu/tudomany/2026/…` → tudomany). Ha nincs domain bejelölve, a rovatlista az összesből készül
   (tudomany = origo és hvg is); a 🔍 mező csak a listát szűri. Alul élő számláló.
4. **Egy kör** ennyi cikket ment (nincs alapérték, az utolsó beírt marad).

Továbbá: ♻️ a meglévőt is újramenti (ki) · sorrend: legújabb / legrégebbi elöl / domainenként felváltva · szünet
(alap 3 mp) · leállás: 🔌 csak töltőn, 🔋 akku-határ (%), 📶 adatkeret (MB – a mentett fájlok mérete alapján,
becslés) · 🌑 fekete képernyő (be): fekete lap, minimális fényerő, percenként máshová ugró halvány sor, érintésre
visszajön – az app közben elöl marad, így a rejtett böngésző rendesen dolgozik · ↻ a hibásak még egyszer (be) ·
🔔 értesítés hanggal (be) · 👁 előnézet. A végleg hibásak listája: `Cikkek/mhtml_hibak_….txt`
(`azonosító|dátum|cím|webcím`, mint a 📄 Lista kiírása – a laptopos MHTML-appnak); ❌ hibák domainenként;
napló: `Cikkek/Naplok/mhtml_ÉÉÉÉ-HH.txt`.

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
   v1.6: a `scripts/patch_android.py` a manifestbe teszi a tartalomírás előtér-szolgáltatását (`specialUse`),
   az engedélyeket (FOREGROUND_SERVICE, FOREGROUND_SERVICE_SPECIAL_USE, WAKE_LOCK) és a sima http:// engedélyezését.
3. A build végén a Releases alatt: **Legfrissebb Cikkek APK** → `cikkek.apk`.

AppId: `hu.norbi.cikkek` – külön app, a Hír-Radar Mobil és a BM Mobil mellett is fut.

## Gépi teszt (`teszt/`)

A felület jsdom-ban fut, a natív részt (CikkPlugin) egy node:sqlite-utánzat helyettesíti, Android-szerű
viselkedéssel (a lekérdezések paraméterei szövegként kötődnek, az ATTACH nem hoz létre új fájlt).
Node 22+ kell: `npm run build`, majd `cd teszt && npm install && node run.mjs`.
A Java-rész (Tartalom, TartalomSzolgaltatas) a laptopon, Android nélkül is tesztelve: paritás a Python-eredetivel
(dátum, cím, témák, címkék, JSON), hamis hálózattal az AI-hibák, és a szolgáltatás teljes futása (keret, szünet, leállítás).
v1.8: a Triage magja paritásban a laptopos triage2_core-ral (hasonlók, közös döntés), a TriageSzolgaltatas pedig
valódi SQLite-tal (profil, javaslat, kérdés, AI kiesése, leállítás, megjegyzés).
v1.9: a 💾 mentés JS-lépései valódi Chromiumban tesztelve (süti-gomb, keretbeli gomb, takaró, görgetés, képek, MHTML).

## Verziók

- **v1.23** – 🗂 **döntés témánként** (⚙️ 🗂 Kategória fül, a név előtti jel és a ✏️ szerkesztő; a `kategoriak.txt` új mezői:
  `döntés: kell | nem | vegyes`, `kivételek`, `indok`). Csak a ✋ / 🤖 kategóriájú cikkekre számít. 🗑 nem kell: ingyen „törölni”
  javaslatot kap (🧭 ②), ha a cikk mindegyik kategóriája 🗑; kivétel-szóval az AI-hoz megy. ✅ kell: nem kap törlési javaslatot, és nem
  megy a fizetős AI-hoz. ⚖️ vegyes: cikkenként az AI dönt (🧭 ③ 🗂). A saját szabályok egy gombbal átvehetők; megmaradnak, de
  „átvéve” jellel már csak a be nem sorolt cikkekre számítanak.
  👁 **Szúrópróba**: soronként 🗑 / 📖 gomb – a te döntésed (✋). A 🗑 cikk a lista bezárásakor törlődik (napló), addig visszavonható.
  A címre koppintás: ⚖️ később döntök (már nem áthúzott).
  🧭 **Triage**: indítás előtt kérdez, és kiírja a várható költséget; látszik, mikor és mi indította. A ④ utáni újra döntés csak azokra
  a cikkekre fut, amelyekhez tartalom készült (eddig a kijelölt szabály minden várakozó cikkére), és nem indul el kérdés nélkül.
  Az 🤖 AI fül számai futás közben maguktól frissülnek, és kiírja, hogy a Triage éppen dolgozik.
- **v1.22.1** – 🤖 AI-besorolás: választható, mit kapjon meg az AI – csak a címet, a címet + címkéket (alap; címke nélküli
  cikknél a tartalom elejét), vagy a címet + címkéket + tartalmat; a becslés és a mért fogyasztás adatbázisonként és
  fokozatonként külön. 💳 Egyenleg (⚙️ 🧠 AI-beállítások): gombok a Claude, az OpenAI és a Gemini számlázási oldalához; a
  linkek a `Norbi/Cikkek/szamlazas.txt` fájlban (soronként „Név = webcím”), az appban is szerkeszthetők.
- **v1.22** – 🤖 **besorolás AI-val** (⚙️ 🗂 Kategória fül; `KategoriaAI.java`, `src/kategoria-ai.js`): a Claude a cím és a webcím
  alapján, csak a `kategoriak.txt` listájáról választ (tartalom nem készül). Egyszerre egy adatbázis, a beírt darabszámig
  (−/+ ezresével), kérhetően csak a bizonytalan cikkek; előtte árbecslés. 🧪 Próba 500 véletlen cikken: a kulcsszavas és az
  AI-s eredmény egymás mellett, beírás csak kérésre. Az éles futás kötegben megy (fél ár), a `KotegWorker` írja be bezárt
  appnál is. A ✋ kategóriát semmi nem írja felül. A 📝 tartalomkészítés is csak a listáról választ (legfeljebb 3-at), a
  listán kívüli szót a program eldobja. 🧹 A régi kategóriák fájlonként törölhetők (előtte külön mentés:
  `Mentes/<fájl>_regi_kategoriakkal_….db`); utána a BM/HB 📁 szűrője is a portált mutatja. A 🧭 Triage a te és az AI
  kategóriáját látja (a kulcsszavasat nem). 🎨 A kártya kategóriáinak háttere, betűje és kerete színezhető.
- **v1.21** – 🗂 **kategóriák**: zárt lista (59 szó, 8 csoportban), egy cikk legfeljebb 3-at kap. A lista a
  `Norbi/Cikkek/kategoriak.txt` fájlban van; csak a felhasználó bővíti (⚙️ 🗂 Kategória fül: darabszámok, ➕ új, ✏️ szerkesztés,
  átnevezés, 🔀 összevonás, 🗑 törlés – minden cikken átíródik). 🔎 Besorolás AI nélkül, kulcsszavakkal (cím, címkék, régi
  kategória, webcím; `Kategoria.java`), a gyűjtött és a megosztott új cikkeknél magától. A kártyán a kategóriák koppintásra
  módosíthatók (✋ – ezt semmi nem írja felül). A 📁 szűrőben 🗂 Kategória / 📁 Rovat nézet, a kettő együtt is szűr, „nincs
  kategória” is választható. Új oszlopok mindhárom fájlban: `kat` („|Történelem|Régészet|”), `kat_ki` (en / ai / szo / -).
  A régi „Fő - Al” kategória az adatbázisban marad, de a kártyán már nem látszik.
- **v1.20.2** – megosztás: ha a cikk már megvan, a 💙 / 📖 / 🗑, a 🛡 és az indoklás a **meglévő cikkre** menthető (nem jön létre
  második példány; a cím, a címkék és a tartalom nem változik; a mostani döntés előtöltve); 👁 Megnyitom a cikket az appban;
  ha a cikk csak a bm.db-ben vagy a hb.db-ben van meg, azt a fájlt választja ki.
- **v1.20.1** – a 👁 szúrópróba-lista: sorszám a címek előtt (a szint helyett); 🎨 Kinézet → 👁 Szúrópróba-lista: a címre,
  a webcímre és a tartalomra külön betűméret (px), sortávolság és hexa szín, csíkozott sorok, elválasztó vonal (szín, vastagság),
  előnézettel (`ck_szp_stilus`).
- **v1.20** – a 🧭 Triage fül egyszerűsítve, a munka sorrendjében: 📁 fájlok · 🤖 döntő AI-k (kapcsolók) · ① 🧩 szabályok ·
  ② 📋 **szabály-javaslat** (a kivétel-szó nélküli cikkek „🗑 törölni · 5” javaslatot kapnak AI nélkül – nem töröl; a régi
  🗑 tömeges törlés megszűnt) · ③ 🧭 döntés egy ▶ Indítás gombbal (🧩 a kijelöltekre / 🌐 minden eldöntetlenre, egy futás) ·
  ④ 📝 tartalom a bizonytalanokhoz (≤ 3. szint) és az olvasásra javasoltakhoz, majd újra döntés (⚡ azonnal / 📦 kötegelt,
  📦 köteg-állapot: elküldve, kész x / y, visszajött) · ⑤ ❓ minden kérdés · ⑥ ➜ jóváhagyás · 🕘 napló (összecsukva).
  Új fül: **🧠 AI-beállítások** (modellek, 📊 profil, hasonló döntések – alap 0, kérdés-határ, szabály-indok – alap ki, szabályok
  szövegként); a ⚙️ fülek 2×6-ban. Kivéve: 🪜 lépcsős mód, „csak tartalommal”, 🎲 véletlen, 📈 pontosság, 🗒 megjegyzések,
  kérdés-korlát.
- **v1.19** – **🔄 Modellek lekérdezése** (📝 Tartalom: a modellválasztó alatt; 🧭 Triage: AI-nként, ➜ besorolás / ➜ profil):
  a szolgáltató aktuális, szöveges modelljei (`ModellLista.java`, `src/modell-lista.js`; a kép-, hang-, beágyazó és dátumozott
  modellek nélkül); ismeretlen árú modellnél bekéri az árat ($ / 1M token, `ck_tt_arak`). A ⚙️ fülek új sorrendje: felül
  Fájlok · Kinézet · Napló · Törlés · Összevon, alul Gyűjtés · Tartalom · AI · Triage · MHTML.
- **v1.18.1** – javítás: a 👁 szúrópróba-lista görgethető (a lista maga görög, a fejléc és a gombok helyben maradnak).
- **v1.18** – **5 szint** a % helyett: 5 Egyértelmű · 4 Nagyon valószínű · 3 Valószínű · 2 Bizonytalan · 1 Nem dönthető el.
  Az AI-k szintet adnak (`"szint"`, az ai_detail-ben `"s"`); a közös szint az egyetértők szintjeinek átlaga (kerekítve,
  különvéleménynél a többségé); az ai_score a szint %-értéke (95 / 85 / 75 / 60 / 50), a régi %-os cikkek sávonként kapnak
  szintet (90 / 80 / 70 / 55). 🤖 AI fül: szint-kapcsolók darabszámmal; **👁 szúrópróba-lista**: cím, rövidített webcím,
  tartalom (3 sor, ▾ több), 200-anként; koppintás: kivesz (⚖️ `"kv":1`, kimarad), hosszú nyomás: megnyit; jóváhagyás a
  listából. Határok szintben: ⚠ bizonytalan ≤ 2, ❓ kérdés ≤ 1 (`kerdesSzint`), 🪜 2. kör ≤ 3 (`lepcsoSzint`); 🧠 szűrő: szint -tól -ig.
- **v1.17.1** – a közös %: ha minden AI egyetért, a számaik **sima átlaga**; ha nem (**⚖️ különvélemény**), a két egyező
  AI átlaga – a harmadik a saját %-ával látszik a kártyán (a régi „× egyetértők / 3” megszűnt; a meglévő számok maradnak).
  A ⚖️ különvéleményesek: jel a kártyán, szám a statisztika-sorban, külön 🧠 szűrő – és kimaradnak az 🤖 AI fül tömeges
  jóváhagyásából (a szúrópróbából is), mert egyesével átnézendők.
- **v1.17** – 🧩 **kivétel-szavak** a szabályokban (a címben, címkékben, webcímben): a kijelölt szabály kivétel-szavas cikkei
  mennek a 🧭 Triage-be, a kivétel-szó nélküliek a **🗑 tömeges törlés** gombbal törölhetők (20-as véletlen minta,
  🔄 új minta, megerősítés, biztonsági mentés, napló; `decided_by = szabaly`, így a profilt nem befolyásolja; a védett,
  a tartalommal rendelkező, az „olvasni” javaslatú és a más – kell / attól függ – szabállyal védett cikk sosem törölhető).
  A szabálysorban 3 szám: eldöntetlen · 🤖 AI-ra vár · 🗑 törölhető. A 🧩 gombok alatt a futás állapota.
  **🪜 Lépcsős mód** (kapcsoló): előbb csak a Claude dönt; ha a bizonyossága a határ (alap 80%) alatt van vagy kérdezett,
  a cikk 2. körre vár (`"lepcso":1`), és a 🪜 2. kör gomb a többi AI-t (GPT, Gemini) kéri meg rá – ott jönnek a ❓ kérdések.
- **v1.16.1** – az új OpenAI-modellek (gpt-6…, pl. gpt-6.2-sol) is a „gondolkodó” paraméterekkel mennek
  (max_completion_tokens, temperature nélkül) – addig hibát adtak volna; a modell-listában: gpt-6.2-sol, gemini-3.7-flash
  (a december 11-én megszűnt gpt-5-mini / gpt-5-nano kikerült).

- **v1.16** – 🧭 Triage a kijelölt 🧩 szabályokra (jelölőnégyzet + darabszám, 👁 Megnézem, 🧭 a cím alapján, 📝 tartalom
  a bizonytalanokhoz és az olvasnivalókhoz → majd 🧭, lánc a kötegen át); a szabályok a webcímben is keresnek;
  a főoldali kereső: vessző = VAGY (`sport, foci, kézilabda`).

- **v1.15** – 👆 tanító mód: a felugró ablakok megtanítása koppintással (kattintás szövegre vagy kijelölőre,
  eltüntetés, koordináta → rules.txt); új szabálytípus: `domain | click | kijelölő`; a `css` szabály az azonos eredetű
  keretekben is hat.

- **v1.14.2** – javítás: a 💾 tömeges mentés nem indult el a telefonon (a 🌑 fekete lap a lap végén, az app.js után
  állt, így induláskor még nem létezett). A gépi teszt most ezt is ellenőrzi.

- **v1.14.1** – ha az app indításkor programhibán akad el, alul egy piros sáv kiírja, mi és hol (érintésre eltűnik);
  a 💾 tömeges mentés hibája már nem állítja meg az egész appot.

- **v1.14** – 💾 új MHTML fül a beállításokban (ide költöztek az MHTML-beállítások és a 📄 lista): tömeges
  MHTML-mentés adatbázis-, állapot-, domain- és rovatszűrővel, körönkénti darabszámmal, sorrenddel, szünettel,
  leállási feltételekkel (töltő, akku, adatkeret), 🌑 OLED-kímélő fekete képernyővel, a hibásak újrapróbálásával és
  listájával a laptopos appnak, naplóval, hangos értesítéssel, előnézettel.

- **v1.13.1** – gyorsabb 🔍 keresés: az SQLite előre kiszűri a jelölteket (LIKE-minta, az ékezetes betűk helyén
  „bármely betű”), így a félmilliós hr.db-ből csak ezek jutnak át a pontos (magyar kis-nagybetűs) ellenőrzésre;
  a keresés saját szálon fut, és gépelés közben az újabb keresés leállítja a régit (nem torlódnak egymás mögé).

- **v1.13** – ❓ fordítva: a Hiányzó adat szűrő „🔁 Fordítva: csak ahol MEGVAN” kapcsolóval (pl. 🤖 Van tartalom –
  a kötegből visszajött cikkek ellenőrzéséhez), 📦 csak a kötegben várók, 🕒 a legfrissebb tartalom elöl;
  a fordított ❓ gomb színe a 🎨 Színeknél állítható.

- **v1.12.1** – javítás: a 📝 gomb (és a 📚 ▾ „tartalom + küldés”) minden cikknél „Nincs ilyen adatbázis vagy cikk”
  hibát adott – a cikk-azonosító kis számként (Integer) érkezett a natív oldalra, amit a `getLong` nem olvasott be.
  A hibaüzenet most szétválik: „Nem találom az adatbázist: …” / „Hibás cikk-azonosító”.

- **v1.12** – 🔗 domain-álnevek a gyűjtésben: ha ugyanaz a cikk két címen jön (borsonline.origo.hu = www.borsonline.hu,
  gsplus.hu = www.pcwplus.hu), a fő alakra íródik, így egy azonosítót kap, és az összevonásnál nem lesz duplikátum.
  Saját lista: `Cikkek/domain_alias.txt` (a laptopon `Cikkek_DB\domain_alias.txt`) – a Hír-Radar v3.2 és a HunterBot
  v1.35 ugyanígy dolgozik. A már meglévő cikkekhez nem nyúl. A Hír-Radar v3.2 időbélyeges `hr_….db` csomagjait az
  🔀 összevonás (v1.10) magától listázza, ha a hr.db van megnyitva.

- **v1.11** – 📡 megbízhatóbb gyűjtés: az ébresztő a kört közvetlenül előtér-szolgáltatásként indítja (rövid
  „📡 Hír-gyűjtés…” értesítéssel), nem háttérmunkaként (azt a Honor / Xiaomi energiakezelése órákig visszatarthatja –
  12-05-én négy kör maradt ki). Ha mégis kimarad egy kör, az őrszem vagy az app következő megnyitása pótolja, és a
  gyűjtési naplóba kerül: „⚠️ KIMARADT n KÖR (időpontok) – ok: az ébresztő nem szólt / szólt, de … – pótlás most: …”.
  A ⚙️ 📡 fülön 3 napig látszik a legutóbbi kimaradás; a háttérfutás tippje a telefon gyártója szerint (Honor, Xiaomi).
  A pótolt kör értesítése „⚠️ Pótolt kör” címmel jön. Ha nincs net, 3 percig vár, utána a háttérmunkára bízza.

- **v1.10** – 🔀 összevonás: a HunterBot időbélyeges csomagjai (`hb_ÉÉÉÉ-HH-NN_ÓÓPP.db`) magától a listában,
  egyszerre több is összevonható; utána a `beolvasva/` almappába kerülnek (kapcsolóval).

- **v1.9** – 📝 tartalom és 💾 MHTML a látható cikkhez (a fejléc 2. sorában, minden nézetben); MHTML mentés a
  telefonon (asztali nézet, rules.txt, süti-gombok, reklámszűrő, görgetés, 🧪 próba); 📚 ▾ lenyíló menü
  (küldés · tartalom + küldés · MHTML + küldés); „MHTML” buborék a kártyán, a színe állítható.

- **v1.8** – 🧭 Triage a telefonon: 📊 profil mind a négy fájlból, 🤖 AI-javaslatok (GPT, Claude, Gemini) választható
  célokra és szűrőkkel, ❓ kérdések a bizonytalan cikkeknél, 🧩 saját szabálytábla (szerkesztő, 📌 példa, automatikus
  indoklás kapcsolóval), 🆕 új eset jelzés, 🗒 megjegyzések a naplóba, 📈 pontosság. A 📥 / 📤 csere gombjai kikerültek
  (a fül neve 🔀 Összevon).

- **v1.7** – 📦 kötegelt tartalomírás Claude-dal (fél ár, az eredményt a háttérben, negyedóránként ellenőrzi és
  beírja); a 🏹 hb.db is lehet a tartalomírás célja; a kártyán „📦 Kötegben” jelzés.

- **v1.6.2** – Claude Haiku 5.5 javítás (a gondolkodás elvitte a válasz helyét: most „effort: low”, gondolkodás ki,
  4096 token; ha a modell nem fogadja, magától nélküle próbálja); helyes alapárak (Gemini Flash-Lite fizetős
  projektnél 0,30 / 2,50, Claude Haiku 5.5 0,10 / 0,50, Sonnet 5.5 2 / 10); ❌ Hibák oka csoportonkénti ↻-val;
  naplófájlok a `Cikkek/Naplok/` mappában (gyűjtés körönként + napi összesítő, tartalomírás hibái); a gyűjtés
  pontos időzítése (kerek időpont, nem csúszik, őrszem pótlással); a beállítások fülei két sorban (5 + 3);
  a futás kerete fix méretű (szálanként 3 sor előre lefoglalva); a napi keret ezresével állítható.

- **v1.6.1** – javítás: a 🧪 Próba és a ▶ Indítás bezárta az appot. Ok: Androidon a regex nem fogadja el a
  `UNICODE_CHARACTER_CLASS` jelzőt, így a Tartalom osztály be sem töltődött. A szóköz-osztály most kézzel felsorolt;
  belső hiba esetén a futás leáll és kiírja az okát, de az app nem záródik be. A gépi teszt ezentúl ellenőrzi a jelzőket.

- **v1.6** – 📝 AI-tartalomírás a telefonon (a HunterBot Radar AI átirata): OpenAI / Gemini / Claude, napi keret,
  szálak, témák, 🧪 próba, költségszámítás, előtér-szolgáltatás értesítéssel; új ⚙️ 📝 Tartalom fül; a fejléc két
  sorba került, az adatbázis-választó lenyíló menü lett; gyűjtés: a sima http:// forrás (VEZESS) működik, a 403 / 429
  válasz után még egyszer próbál teljes böngésző-fejlécekkel.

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
