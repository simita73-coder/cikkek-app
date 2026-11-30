# Cikkek – v1.2

A Hír-Radar Mobil és a BM Mobil közös telefonos appja az új, egységes adatbázis-felépítéssel.
Egyszerre nyitja meg a **hr.db**-t (Hír-Radar cikkek) és a **bm.db**-t (könyvjelzők), igény szerint a **hb.db**-t is.
A fejléc 📰 HR / 📚 BM gombjával lehet váltani köztük.

## Fájlok a telefonon

```
Norbi/Cikkek/
  hr.db, bm.db, (hb.db)      ← a DB Kezelő „🔄 Cikkek átalakítás” Telefon mappájából
  MHTML/                      ← offline mentett cikkek (Vivaldi MHTML Mentő)
  Csere/                      ← 📥 telefonra_….db (Triage) és 📤 laptopnak_….db
  Csere/beolvasva/            ← a már beolvasott csomagok
  Mentes/                     ← napi automatikus mentés (fájlonként a legutóbbi 2)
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
- 📚 (fejléc): a hr.db 💙/📖 cikkeinek átküldése a bm.db-be

## 🧠 Ellenőrzés

- **AI-javaslatok (még nem döntöttem):** javaslat (🗑/📖), közös % -tól -ig (−/+ léptetők), csak a bizonytalanok;
  alapból a legbizonytalanabb elöl.
- **Az én döntéseim:** döntés szerint, az AI-val eltérő / egyező / nincs / „AI döntötte, jóváhagytam”, indoklás nélküliek.
- A kártyán: GPT / Claude / Gemini külön %-kal és indoklással, alattuk a közös javaslat (🗑 piros, 📖 kék).
  A határ (alap 70%) alatt „⚠ bizonytalan”.
- Közös %: ha mindhárom egyetért, az átlag; ha 2:1, a többség átlaga × ⅔ (ezt a Triage számolja).

## Beállítások

- **📦 Csere:** 📥 Telefonra csomag beolvasása · 📤 Laptopnak fájl készítése (csak a hr.db).
- **🤖 AI-javaslatok:** bizonytalansági határ; 📖 és 🗑 javaslatok tömeges jóváhagyása %-tól %-ig,
  👁 szúrópróbával (pontosan azokat mutatja). A jóváhagyott sorok: `decided_by = 'ai_ok'`.
- 🗑 Saját törlésre jelöltjeim végleges törlése · 📄 MHTML-lista · 🔀 Összevonás · 👯 Duplikációk ·
  💾 Mentés · 🛡 Dupla érintés elleni védelem · 🔧 Védett+törölni javítás · színek.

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
  (`valtozott` tábla) és az eltávolított cikkek (`kimeno` tábla: végleges törlés, AI-jóváhagyott törlés,
  BM-be küldés, duplikáció-törlés) teljes sorai; plusz a teljes `latott` lista.
  Ha egy sor döntése üres, a döntést a telefonon visszavontad.
- Eltávolításkor a cikk azonosítója a `latott` listára kerül, így semmi nem hozza vissza.
- Az app saját táblái a hr.db-ben: `kimeno`, `valtozott`; a `meta` táblában `last_export`.

## Építés (GitHub)

1. Új repó: `cikkek-app`. Töltsd fel a mappa tartalmát (a `node_modules`, `android`, `www/app.js` nem kell).
2. A `build-apk.yml`-t kézzel hozd létre a repóban: `.github/workflows/build-apk.yml`.
3. A build végén a Releases alatt: **Legfrissebb Cikkek APK** → `cikkek.apk`.

AppId: `hu.norbi.cikkek` – külön app, a Hír-Radar Mobil és a BM Mobil mellett is fut.

## Verziók

- **v1.2** – ❓ Hiányzó adat szűrő (a BM Mobilból); bővebb keresés (címkék, domain, AI jegyzet), a bejelölés megmarad;
  egy címke mező: a régi AI címkék egyszer átkerülnek a címkék közé, a kártyán már nem külön.

- **v1.1** – a ✨ alatti szám a ✨ lista darabszáma (új + 💙 + 📖); új színbeállítások: felső gombok, alsó nagy gombok,
  mezők (keresés, indoklás) és dobozok kerete (üres = alap).

- **v1.0** – első kiadás: hr.db + bm.db (+ hb.db) együtt, 🧠 Ellenőrzés AI-véleményekkel, tömeges AI-jóváhagyás,
  📥/📤 csere a laptoppal, 📚 BM-be küldés, összevonás, duplikációk, MHTML, napi mentés.
