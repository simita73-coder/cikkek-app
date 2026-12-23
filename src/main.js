import { registerPlugin } from '@capacitor/core';
import { App as CapApp } from '@capacitor/app';
import { normalizeTags, unionTags, unionTagsMerge } from './tags.js';
import { createMerge } from './merge.js';
import { createDupes } from './dupes.js';
import { createNaplo } from './naplo.js';
import { createNaploTab } from './naplo-ful.js';
import { createCsere } from './csere.js';
import { createSettingsTabs } from './settings-tabs.js';
import { createGyujtoTab } from './gyujto-ful.js';
import { createTartalomTab } from './tartalom-ful.js';
import { createModellLista } from './modell-lista.js';
import { createTriageTab, ervenyesSzabalyok, illoSzabalyok, szabalyIndok, CSOPORT_NEV, foldHu, foldMinta } from './triage-ful.js';
import { ALAP_FEEDS } from './alap-feeds.js';
import { createMhtml, mhtmlOsszegzes } from './mhtml.js';
import { createMhtmlTomeg } from './mhtml-tomeg.js';
import { createMhtmlTanito } from './mhtml-tanito.js';
import { createKategoriaTab, katLista } from './kategoria-ful.js';
import { ALAP_KATEGORIAK } from './alap-kategoriak.js';
import { createSzamlazas } from './szamlazas.js';
import { COLUMNS, DATA_COLS, katTriage, schemaSql, makeUid, mhtmlIdOfUid } from './schema.js';
import pkg from '../package.json';

// Saját natív plugin (android-extra/CikkPlugin.java). A __MOCK_CK__ csak az automatikus tesztekhez van.
const NATIVE = window.__MOCK_CK__ || registerPlugin('CikkNative');

// A verziószám egyetlen helyen van: a package.json "version" mezőjében.
const VERSION = 'v' + pkg.version.replace(/\.0$/, '');
const $ = id => document.getElementById(id);
const clamp = (v, a, b) => Math.max(a, Math.min(b, v));
const errText = e => (e && (e.message || e.errorMessage)) || String(e);

const ROOT = '/storage/emulated/0/Norbi/Cikkek';
const DEFAULT_PATHS = {
  hr: ROOT + '/hr.db',
  bm: ROOT + '/bm.db',
  hb: ROOT + '/hb.db',
  naplo: ROOT + '/naplo.db',                  // v1.3: a törölt cikkek naplója (naplo.js)
  feeds: ROOT + '/feeds.txt',                 // v1.5: a Hír-Radar gyűjtő forráslistája (gyujto-ful.js)
  mhtml: ROOT + '/MHTML',                     // az offline (MHTML) cikkek mappája – nem adatbázis
};
const DB_NAMES = { hr: '📰 HR', bm: '📚 BM', hb: '🏹 HB' };
const DB_FILES = { hr: 'hr.db', bm: 'bm.db', hb: 'hb.db', naplo: 'naplo.db' };
const BM_STATUS = 'ÚJ FOGÁS (Radar)';
const NO_SOURCE = 'Rovaton kívüli (Vegyes)';
const AI_NAMES = { openai: 'GPT', gpt: 'GPT', chatgpt: 'GPT', anthropic: 'Claude', claude: 'Claude', gemini: 'Gemini', google: 'Gemini' };

$('ver').textContent = VERSION;
document.title = 'Cikkek ' + VERSION;

// ── állapot ─────────────────────────────────────────────────────────────────────
const DBS = { hr: { open: false, size: 0, kind: '' }, bm: { open: false, size: 0, kind: '' }, hb: { open: false, size: 0, kind: '' } };
let act = 'hr';                                // az aktív (megjelenített) adatbázis
let allIds = [], idx = 0, cur = null;          // a lista csak azonosítókat tárol, a cikk külön töltődik
let viewMode = 'all';                          // all | prot | saved | read | del | ai
const flt = { sel: new Set(), excl: false, onlyNew: false, kat: new Set(), katExcl: false };      // v1.21: kat = 🗂 kategóriák ('' = nincs)
const fltActive = () => flt.sel.size > 0 || flt.kat.size > 0 || flt.onlyNew;
// ❓ Hiányzó adat szűrő: melyik adat hiányzik (f), VAGY / ÉS (and)
// v1.13: inv = fordítva (csak ahol MEGVAN) · koteg = csak a kötegben várók · fresh = a legfrissebb tartalom elöl
const miss = { f: new Set(), and: false, inv: false, koteg: false, fresh: false };
const missActive = () => miss.f.size > 0 || miss.koteg || miss.fresh;
const MISS_KEYS = ['tags', 'note', 'title', 'date', 'rovat'];
// 🧠 Ellenőrzés: kinek a döntése (ai = AI-javaslatos, még eldöntetlen | mine = már eldöntött), javaslat, %-tartomány…
const tflt = { who: 'ai', sug: 'all', from: 1, to: 5, unsure: false, kv: 'all', dec: new Set(), aiRel: 'all', noReason: false, pctSort: true };
const triFiltActive = () => tflt.who !== 'ai' || tflt.sug !== 'all' || tflt.from > 1 || tflt.to < 5 || tflt.unsure || tflt.kv !== 'all' || tflt.dec.size > 0 || tflt.aiRel !== 'all' || tflt.noReason;
// v1.17.1: ⚖️ különvélemény – az AI-k nem értenek egyet (van „olvasni” és „törölni” vélemény is; a laptopos, szóközös JSON-t is felismeri)
const KV_SQL = "(((COALESCE(ai_detail, '') LIKE '%\"d\":\"olvasni\"%' OR COALESCE(ai_detail, '') LIKE '%\"d\": \"olvasni\"%')"
  + " AND (COALESCE(ai_detail, '') LIKE '%\"d\":\"torolni\"%' OR COALESCE(ai_detail, '') LIKE '%\"d\": \"torolni\"%'))"
  + " OR COALESCE(ai_detail, '') LIKE '%\"kv\":1%')";              // v1.18: a 👁 szúrópróbában kivett cikk is ⚖️
let sortMode = 'random';
let lastAction = null, searchTimer = null, statsTimer = null;
let renderTok = 0, statsTok = 0, listTok = 0, busy = false;
let pendingShare = null;
let allTagsCache = null, allTagsLoading = null, cmapCache = null;
let rowsVisible = true;
const modalStack = [];

// ── tárolás (csak az eszközön) ──────────────────────────────────────────────────
const lsGet = (k, d = '') => { try { const v = localStorage.getItem(k); return v == null ? d : v; } catch { return d; } };
const lsSet = (k, v) => { try { localStorage.setItem(k, v); } catch { /* nincs tárhely */ } };
const lsDel = k => { try { localStorage.removeItem(k); } catch { /* nincs tárhely */ } };
const getPath = which => lsGet('ck_path_' + which, '') || DEFAULT_PATHS[which];
const rootDir = () => dirOf(getPath('hr'));
const cereDir = () => rootDir() + '/Csere';
const mentesDir = () => rootDir() + '/Mentes';

// AI bizonytalansági határ (%): ez alatt „bizonytalan” a közös javaslat
// v1.18: 5 szint – az ai_score a szint %-értéke (5 → 95 … 1 → 50); a régi, %-os cikkek sávonként kapnak szintet
const SZINT_MIN = [0, 0, 55, 70, 80, 90], SZINT_MAX = [0, 54, 69, 79, 89, 100];
const SZINT_NEV = ['', 'Nem dönthető el', 'Bizonytalan', 'Valószínű', 'Nagyon valószínű', 'Egyértelmű'];
const szintBol = p => { const n = Number(p); for (let s = 5; s > 1; s--) if (n >= SZINT_MIN[s]) return s; return 1; };
const szintSql = l => (l.length ? '(' + l.map(s => `(ai_score >= ${SZINT_MIN[s]} AND ai_score <= ${SZINT_MAX[s]})`).join(' OR ') + ')' : '0');
const parseSzint = v => { const n = Number(String(v ?? '').trim().replace(',', '.')); return Number.isFinite(n) && Math.round(n) >= 1 && Math.round(n) <= 5 ? Math.round(n) : null; };
let aiSzint = parseSzint(lsGet('ck_ai_szint', '')) ?? 2;            // ⚠ bizonytalan: a közös szint ennyi vagy alatta
const limitOf = sz => (sz >= 5 ? 101 : SZINT_MIN[sz + 1]);
let aiLimit = limitOf(aiSzint);                                       // az ennek megfelelő % (ez alatt bizonytalan)

// ── segédek ─────────────────────────────────────────────────────────────────────
function esc(s) { return String(s == null ? '' : s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;'); }
let toastTimer;
function toast(msg, ms = 2500) {
  const el = $('toast'); el.textContent = msg; el.classList.add('show');
  clearTimeout(toastTimer); toastTimer = setTimeout(() => el.classList.remove('show'), ms);
}
const fmt = n => Number(n || 0).toLocaleString('hu-HU');
const pad = n => String(n).padStart(2, '0');
const dirOf = p => String(p).replace(/\/[^/]*$/, '');
function dateStr(d = new Date()) { return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`; }
function tsNow(d = new Date()) { return `${dateStr(d)} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`; }
const stamp = (d = new Date()) => `${d.getFullYear()}${pad(d.getMonth() + 1)}${pad(d.getDate())}_${pad(d.getHours())}${pad(d.getMinutes())}`;
function domainOf(url, fallback = '') { try { return new URL(url).hostname.toLowerCase().replace(/^www\./, ''); } catch { return fallback; } }

// ── adatbázis-segédek (natív SQLite, névvel azonosított adatbázisok) ───────────
// Figyelem: a query / queryIds / searchIds paraméterei SZÖVEGKÉNT kötődnek (Android rawQuery) – számmal
// összehasonlításnál CAST(? AS INTEGER) kell, különben egy kifejezés (pl. COALESCE) szövegként hasonlít.
async function q(db, sql, params = []) { return (await NATIVE.query({ db, sql, params })).rows || []; }
async function qVal(db, sql, params = []) { const r = await q(db, sql, params); return r.length ? r[0][0] : null; }
const run = (db, sql, params = []) => NATIVE.run({ db, sql, params });
const exec = (db, sql) => NATIVE.exec({ db, sql });
async function batchAll(db, ops) { for (let i = 0; i < ops.length; i += 1000) await NATIVE.batch({ db, ops: ops.slice(i, i + 1000) }); }
const parseCsv = s => (s ? s.split(',').map(Number) : []);
const rid = id => Math.trunc(Number(id));
async function inTx(db, fn) {
  await exec(db, 'BEGIN');
  let r;
  try { r = await fn(); await exec(db, 'COMMIT'); }
  catch (e) { try { await exec(db, 'ROLLBACK'); } catch { /* nem végzetes */ } throw e; }
  return r;
}
// v1.22: a régi kategóriák törlése után a BM/HB-nél is a portál
const rovatCol = (db = act) => (db === 'hr' ? 'source' : DBS[db].regiNelkul ? "COALESCE(NULLIF(source, ''), domain)" : 'category');      // a 📁 szűrő mezője: HR-nél a portál, BM/HB-nél a kategória
const sqlStr = s => "'" + String(s).replace(/'/g, "''") + "'";
const mbStr = n => (n / 1048576).toFixed(n > 10485760 ? 0 : 1) + ' MB';

// ── napló (naplo.db): minden eltávolított cikk karcsú sora ide kerül – lásd naplo.js ──
const naplo = createNaplo({ NATIVE, getPath, tsNow, dateStr, sqlStr });

// opcionális tag_case_map.json (a BM címketisztító készíti): a Cikkek mappában vagy a megadott mappákban
async function findCmap(extraDirs = []) {
  const szotar = d => Object.fromEntries(Object.entries(d).map(([k, v]) => [String(k), String(v)]));
  for (const dir of [...extraDirs, rootDir()]) {
    try {
      const r = await NATIVE.readText({ path: dir + '/tag_case_map.json' });
      if (r && r.exists && r.text) {
        const d = JSON.parse(r.text);
        if (d && typeof d === 'object' && !Array.isArray(d)) return { cmap: szotar(d), path: dir + '/tag_case_map.json' };
      }
    } catch { /* nincs vagy hibás: alapszabály */ }
  }
  // v1.6: az appba épített szótár (a laptopos HunterBot tag_case_map.json-ja) – a tartalomírás is ezt használja
  try {
    const r = await fetch('tag_case_map.json');
    if (r.ok) { const d = await r.json(); if (d && typeof d === 'object' && !Array.isArray(d)) return { cmap: szotar(d), path: '(beépített)' }; }
  } catch { /* nincs */ }
  return { cmap: {}, path: null };
}
async function getCmap() {
  if (!cmapCache) cmapCache = (await findCmap()).cmap;
  return cmapCache;
}

// ── séma ────────────────────────────────────────────────────────────────────────
async function ensureSchema(db) {
  const cols = (await q(db, 'PRAGMA table_info(bookmarks)')).map(r => r[1]);
  if (!cols.length) throw new Error('nincs „bookmarks” tábla – ez nem a Cikkek felépítésű fájl');
  if (!cols.includes('uid') || !cols.includes('decision')) throw new Error('még a régi felépítésű – alakítsd át a DB Kezelővel (🔄 Cikkek átalakítás)');
  // v1.21: az új oszlopok (kat, kat_ki) a meglévő fájlokba is bekerülnek – az adatokhoz nem nyúl
  for (const [c, t] of COLUMNS) if (['kat', 'kat_ki'].includes(c) && !cols.includes(c)) await exec(db, `ALTER TABLE bookmarks ADD COLUMN ${c} ${t}`);
  for (const sql of schemaSql('main')) await exec(db, sql);
  // (a régi „kimeno” táblát v1.3 óta nem hozzuk létre: a tartalma a naplóba költözik – naplo.migrateKimeno)
  await exec(db, 'CREATE TABLE IF NOT EXISTS valtozott (uid TEXT PRIMARY KEY)');
  // a 🧠 Ellenőrzés gyors szűréséhez és rendezéséhez
  try { await exec(db, 'CREATE INDEX IF NOT EXISTS idx_ck_ai ON bookmarks(decision, ai_decision, ai_score)'); } catch { /* nem kötelező */ }
  try { await exec(db, 'CREATE INDEX IF NOT EXISTS idx_ck_prot ON bookmarks(protected)'); } catch { /* nem kötelező */ }
  let kind = '';
  try { kind = (await qVal(db, "SELECT v FROM meta WHERE k = 'kind'")) || ''; } catch { /* nincs */ }
  return kind;
}
// a felhasználó módosította a cikket: bekerül a következő 📤 Laptopnak fájlba (csak a hr.db-ben számít)
const markChanged = (db, uid) => (db === 'hr' && uid ? run(db, 'INSERT OR IGNORE INTO valtozott (uid) VALUES (?)', [uid]) : Promise.resolve());

// ── engedély + adatbázisok megnyitása ──────────────────────────────────────────
async function refreshPerm() {
  const box = $('perm-box');
  let granted = false;
  try {
    const i = await NATIVE.info();
    granted = !!i.granted;
    box.className = 'box ' + (granted ? 'ok' : 'no');
    box.textContent = granted ? 'Fájlkezelési engedély: megvan ✔' : 'A „Minden fájl kezelése" engedély hiányzik ✘';
  } catch (e) {
    box.className = 'box no';
    box.textContent = 'Az engedély állapota nem kérdezhető le: ' + errText(e);
  }
  $('perm-btn').style.display = granted ? 'none' : '';
  return granted;
}
function setDbLabel(txt) { $('db-lbl').textContent = txt; }
const openDbs = () => Object.keys(DBS).filter(k => DBS[k].open);

async function openOne(which) {
  const d = DBS[which];
  d.open = false;
  try { await NATIVE.closeDb({ db: which }); } catch { /* nem volt nyitva */ }
  const r = await NATIVE.openDb({ db: which, path: getPath(which) });
  try { d.kind = await ensureSchema(which); }
  catch (e) { try { await NATIVE.closeDb({ db: which }); } catch { /* nem végzetes */ } throw e; }
  d.open = true; d.size = r.size || 0;
  try { d.regiNelkul = !!(await qVal(which, "SELECT COUNT(*) FROM meta WHERE k = 'ck_regi_kat_torolve'")); } catch { d.regiNelkul = false; }
  try {
    const n = await migrateTags(which);
    if (n) toast(`🏷 ${DB_FILES[which]}: ${fmt(n)} cikk régi AI-címkéi átkerültek a címkék közé`, 4000);
  } catch (e) { toast(`⚠️ ${DB_FILES[which]} címke-átmásolás: ${errText(e)}`, 5000); }
}

// v1.2: egy címke mező. A régi „AI címkék” (tags) mező tartalma EGYSZER hozzáadódik a címkékhez (custom_tags);
// a meglévő címkék maradnak. A tags mezőt nem üríti (biztonsági másolat), az app ezután nem használja.
async function migrateTags(db) {
  if (await qVal(db, "SELECT COUNT(*) FROM meta WHERE k = 'ck_tags_atmasolva'")) return 0;
  const rows = await q(db, "SELECT uid, COALESCE(custom_tags, ''), tags FROM bookmarks WHERE TRIM(COALESCE(tags, '')) <> '' AND COALESCE(uid, '') <> ''");
  const cmap = await getCmap();
  const ops = [];
  for (const [uid, ct, t] of rows) {
    const v = unionTagsMerge(String(ct), normalizeTags(String(t), cmap), cmap);
    if (v !== String(ct)) ops.push({ sql: 'UPDATE bookmarks SET custom_tags = ? WHERE uid = ?', params: [v, uid] });
  }
  await inTx(db, async () => {
    await batchAll(db, ops);
    await run(db, "INSERT OR REPLACE INTO meta (k, v) VALUES ('ck_tags_atmasolva', ?)", [`${tsNow()} · ${ops.length} cikk`]);
  });
  return ops.length;
}

async function openAll(quiet) {
  lastAction = null; allTagsCache = null; allTagsLoading = null; cmapCache = null;
  const lines = [];
  if (!(await refreshPerm())) {
    for (const k of Object.keys(DBS)) DBS[k].open = false;
    setDbLabel('Nincs fájlkezelési engedély');
    $('db-status-info').textContent = '';
    if (!quiet) toast('⚠️ Előbb add meg a fájlkezelési engedélyt', 3500);
    allIds = []; cur = null; paintDbSwitch(); showEmpty();
    return false;
  }
  const wantHb = lsGet('ck_open_hb') === '1';
  for (const k of ['hr', 'bm', 'hb']) {
    if (k === 'hb' && !wantHb) { DBS.hb.open = false; try { await NATIVE.closeDb({ db: 'hb' }); } catch { /* nem volt */ } continue; }
    try {
      await openOne(k);
      lines.push(`${DB_FILES[k]}: ✔ ${(DBS[k].size / 1048576).toFixed(DBS[k].size > 10485760 ? 0 : 1)} MB`);
    } catch (e) {
      lines.push(`${DB_FILES[k]}: ✘ ${errText(e)}`);
      if (!quiet || k !== 'hb') toast(`❌ ${DB_FILES[k]}: ${errText(e)}`, 5000);
    }
  }
  // a napló: ha még nincs, létrejön; a régi „kimeno” sorok (v1.0–v1.2) egyszer átkerülnek bele
  if (openDbs().length) {
    try {
      await naplo.open();
      lines.push(`naplo.db: ✔ ${mbStr(naplo.size())}`);
      for (const k of openDbs()) {
        try { const n = await naplo.migrateKimeno(k); if (n) toast(`📓 ${DB_FILES[k]}: ${fmt(n)} korábban eltávolított cikk átkerült a naplóba`, 4000); }
        catch (e) { toast(`⚠️ ${DB_FILES[k]} → napló: ${errText(e)}`, 5000); }
      }
    } catch (e) {
      lines.push(`naplo.db: ✘ ${errText(e)}`);
      toast(`❌ naplo.db: ${errText(e)} – a végleges törlés nem működik, amíg nincs napló`, 6000);
    }
  }
  $('db-status-info').innerHTML = lines.map(esc).join('<br>');
  if (openDbs().length) await katTab.betolt();        // v1.21: 🗂 a lista (első alkalommal létrejön a kategoriak.txt)
  const open = openDbs();
  if (!open.length) {
    setDbLabel('Nincs megnyitott adatbázis');
    allIds = []; cur = null; paintDbSwitch(); showEmpty();
    return false;
  }
  if (!DBS[act].open) act = open[0];
  paintDbSwitch();
  await autoBackup();
  await setActive(act, true);
  if (!quiet) toast('✅ Adatbázisok megnyitva');
  return true;
}

// ── HR / BM / HB kapcsoló ──────────────────────────────────────────────────────
function paintDbSwitch() {
  const b = $('db-switch');
  b.textContent = DB_NAMES[act] + ' ▾';
  b.className = 'hb sw-' + act;
  b.disabled = openDbs().length < 1;
  // 📚 BM-be küldés: HR és HB nézetben (v1.4), ha a bm.db is nyitva van
  $('export-btn').style.display = (act === 'hr' || act === 'hb') && DBS[act].open && DBS.bm.open ? '' : 'none';
  // v1.9: 📝 tartalom és 💾 MHTML a látható cikkhez – minden nézetben
  ['tart-btn', 'mhtml-btn'].forEach(i => { $(i).style.display = DBS[act].open ? '' : 'none'; });
  const d = DBS[act];
  setDbLabel(d.open ? `${DB_FILES[act]} · ${(d.size / 1048576).toFixed(d.size > 10485760 ? 0 : 1)} MB · ${openDbs().map(k => DB_FILES[k]).join(' + ')}` : 'Nincs megnyitott adatbázis');
}
async function setActive(which, keepMode) {
  if (!DBS[which] || !DBS[which].open) return;
  if (which !== act) { lastAction = null; clearRovat(); }
  act = which; lsSet('ck_act', act);
  paintDbSwitch();
  if (!keepMode) viewMode = viewMode === 'ai' ? 'all' : viewMode;
  await setMode(viewMode);
}
// v1.6: lenyíló menü (nem körbe vált): a megnyitott adatbázisok, a nem megnyitottak szürkén
function closeDbMenu() { $('db-menu').classList.remove('show'); $('db-menu-bg').classList.remove('show'); }
function openDbMenu() {
  const m = $('db-menu');
  m.innerHTML = Object.keys(DBS).map(k => {
    const d = DBS[k];
    const info = d.open ? `${DB_FILES[k]} · ${mbStr(d.size)}` : 'nincs megnyitva';
    return `<button data-db="${k}"${d.open ? '' : ' disabled'} class="${k === act ? 'on' : ''}"><span class="dm-n">${DB_NAMES[k]}</span><span class="dm-i">${esc(info)}${k === act ? ' ✓' : ''}</span></button>`;
  }).join('');
  m.querySelectorAll('button[data-db]').forEach(btn => btn.addEventListener('click', () => {
    const k = btn.dataset.db;
    closeDbMenu();
    if (k !== act) setActive(k, true).then(() => toast(`${DB_NAMES[k]} – ${DB_FILES[k]}`, 1500));
  }));
  const r = $('db-switch').getBoundingClientRect();
  m.style.left = Math.max(8, r.left) + 'px';
  m.style.top = (r.bottom + 6) + 'px';
  m.classList.add('show'); $('db-menu-bg').classList.add('show');
}
$('db-switch').onclick = () => { if ($('db-menu').classList.contains('show')) closeDbMenu(); else openDbMenu(); };
$('db-menu-bg').onclick = closeDbMenu;

// ── automatikus mentés (naponta egyszer, a Mentes mappába; fájlonként a legutóbbi 2 marad) ──
async function backupDb(which, force) {
  if (!(which === 'naplo' ? naplo.isOpen() : DBS[which].open)) return null;
  const name = which + '_mentes_';
  const dir = mentesDir();
  let files = [];
  try { files = ((await NATIVE.listFiles({ dir })).files || []).filter(n => n.startsWith(name) && /_mentes_\d{8}_\d{4}\.db$/.test(n)).sort(); } catch { /* nincs mappa */ }
  const today = stamp().slice(0, 8);
  if (!force && files.some(n => n.slice(name.length, name.length + 8) === today)) return null;
  let dst = `${dir}/${name}${stamp()}.db`;
  if (files.includes(dst.replace(/^.*\//, ''))) return null;
  await NATIVE.copyFile({ src: getPath(which), dst });
  files.push(dst.replace(/^.*\//, '')); files.sort();
  for (const n of files.slice(0, Math.max(0, files.length - 2))) { try { await NATIVE.deleteFile({ path: `${dir}/${n}` }); } catch { /* nem végzetes */ } }
  return dst;
}
async function autoBackup() {
  if (lsGet('ck_autobackup', '1') !== '1') return;
  for (const k of ['hr', 'bm', 'naplo']) {
    try { await backupDb(k, false); } catch (e) { toast(`⚠️ Automatikus mentés (${DB_FILES[k]}): ${errText(e)}`, 4000); }
  }
}

// ── modálok + Android vissza gomb ──────────────────────────────────────────────
function showModal(id) {
  if (!modalStack.includes(id)) modalStack.push(id);
  $(id).classList.add('show');
}
const modalZaras = {};                  // v1.23: ami egy ablak bezárásakor (✕, Vissza gomb, mellé koppintás) lefut
function closeModal(id) {
  $(id).classList.remove('show');
  const i = modalStack.indexOf(id); if (i >= 0) modalStack.splice(i, 1);
  if (i >= 0 && modalZaras[id]) modalZaras[id]();
}
document.querySelectorAll('[data-close]').forEach(b => b.addEventListener('click', () => closeModal(b.dataset.close)));
document.querySelectorAll('.modal-overlay').forEach(o => o.addEventListener('click', e => { if (e.target === o) closeModal(o.id); }));

let lastBack = 0;
function handleBack() {
  if (tanito.nyitva()) { tanito.bezar(); return; }
  if ($('db-menu').classList.contains('show')) { closeDbMenu(); return; }
  if (modalStack.length) { closeModal(modalStack[modalStack.length - 1]); return; }
  const now = Date.now();
  if (now - lastBack < 2000) { try { CapApp.exitApp(); } catch { /* böngészőben nincs */ } return; }
  lastBack = now; toast('Nyomd meg még egyszer a kilépéshez', 2000);
}
window.__ckBack = handleBack;
try { CapApp.addListener('backButton', handleBack); } catch { /* böngészőben nincs Vissza gomb */ }

// ── billentyűzet: a mezők ne kerüljenek a billentyűzet mögé ────────────────────
function fitKeyboard() {
  const vv = window.visualViewport;
  if (!vv) return;
  const kb = Math.max(0, Math.round(window.innerHeight - vv.height - vv.offsetTop));
  document.documentElement.style.setProperty('--kb', kb > 80 ? kb + 'px' : '0px');
  if (kb > 80 && document.activeElement && /^(INPUT|TEXTAREA)$/.test(document.activeElement.tagName)) {
    setTimeout(() => { try { document.activeElement.scrollIntoView({ block: 'nearest' }); } catch { /* nem végzetes */ } }, 60);
  }
}
if (window.visualViewport) { window.visualViewport.addEventListener('resize', fitKeyboard); window.visualViewport.addEventListener('scroll', fitKeyboard); }

// ── sorok elrejtése, téma ───────────────────────────────────────────────────────
function applyRows() {
  $('nav-row').style.display = rowsVisible ? '' : 'none';
  $('mode-row').style.display = rowsVisible ? '' : 'none';
  $('toggle-rows-btn').textContent = rowsVisible ? '▲' : '▼';
}
$('toggle-rows-btn').onclick = () => { rowsVisible = !rowsVisible; applyRows(); lsSet('ck_rows_visible', rowsVisible ? '1' : '0'); };
$('theme-btn').onclick = () => {
  const light = document.body.classList.toggle('light');
  $('theme-btn').textContent = light ? '☀️' : '🌙';
  lsSet('ck_theme', light ? 'light' : 'dark');
};

// ── színek ──────────────────────────────────────────────────────────────────────
// a keret-színeknél az üres érték = az alap (halvány, témától függő) keret
const COLOR_DEFAULTS = { navIcon: '#9aa0b8', tagChip: '#9aa0b8', domainChip: '#4a9eff', dateChip: '#6b7289', mhtmlChip: '#14b8a6', missInv: '#4acd8d', titleColor: '#e8eaf0', urlColor: '#9aa0b8', statsColor: '#9aa0b8',
  btnBorder: '', actBorder: '', fieldBorder: '', boxBorder: '', katBg: '', katText: '', katBorder: '' };
const COLOR_INPUT_MAP = { nav: 'navIcon', tag: 'tagChip', domain: 'domainChip', date: 'dateChip', mhtml: 'mhtmlChip', minv: 'missInv', title: 'titleColor', url: 'urlColor', stats: 'statsColor',
  btnb: 'btnBorder', actb: 'actBorder', fieldb: 'fieldBorder', boxb: 'boxBorder', katbg: 'katBg', kattx: 'katText', katbo: 'katBorder' };
const CSS_VARS = { navIcon: '--nav-icon-color', tagChip: '--tag-chip-color', domainChip: '--domain-chip-color', dateChip: '--date-chip-color', mhtmlChip: '--mhtml-chip-color', missInv: '--miss-inv-color', titleColor: '--title-color', urlColor: '--url-color', statsColor: '--stats-color',
  btnBorder: '--btn-border', actBorder: '--act-border', fieldBorder: '--field-border', boxBorder: '--box-border', katBg: '--kat-bg', katText: '--kat-text', katBorder: '--kat-border' };
const PREV_DEFAULT = '#4a4f63';
const HEX = /^#[0-9a-fA-F]{6}$/;
const prevColor = v => (HEX.test(v || '') ? v : PREV_DEFAULT);
function getStoredColors() {
  try { return Object.assign({}, COLOR_DEFAULTS, JSON.parse(lsGet('ck_colors', '{}'))); }
  catch { return { ...COLOR_DEFAULTS }; }
}
function applyColors(c) {
  const r = document.documentElement.style;
  Object.entries(CSS_VARS).forEach(([k, v]) => {
    const val = c[k] || COLOR_DEFAULTS[k];
    if (val) r.setProperty(v, val); else r.removeProperty(v);
  });
}
Object.keys(COLOR_INPUT_MAP).forEach(k => {
  $('col-' + k).addEventListener('input', () => { const v = $('col-' + k).value.trim(); if (HEX.test(v) || !v) $('prev-' + k).style.background = prevColor(v); });
});
$('color-apply-btn').onclick = () => {
  const c = {};
  Object.entries(COLOR_INPUT_MAP).forEach(([k, key]) => { const v = $('col-' + k).value.trim(); c[key] = HEX.test(v) ? v : COLOR_DEFAULTS[key]; });
  lsSet('ck_colors', JSON.stringify(c)); applyColors(c); toast('🎨 Színek mentve!');
};
$('color-reset-btn').onclick = () => {
  lsDel('ck_colors'); applyColors(COLOR_DEFAULTS);
  Object.entries(COLOR_INPUT_MAP).forEach(([k, key]) => { $('col-' + k).value = COLOR_DEFAULTS[key]; $('prev-' + k).style.background = prevColor(COLOR_DEFAULTS[key]); });
  toast('↩ Alapértelmezett színek visszaállítva');
};

// ── eltávolítás (végleges törlés, AI-jóváhagyott törlés, BM-be küldés, duplikáció) ──
// Minden eltávolított cikk karcsú sora a naplóba (naplo.db) kerül, az azonosítója a „látott” listára (így egy
// csomag vagy összevonás nem hozza vissza), aztán törlődik – egy tranzakcióban. Lásd naplo.js.
// mod: torles | bm | dupla
const removeRows = (db, where, params = [], mod = 'torles') => naplo.remove(db, where, params, mod);
// napló nélkül nem törlünk (különben a döntéseid elvesznének): a művelet ELEJÉN ellenőrizzük
function needNaplo() {
  if (naplo.isOpen()) return true;
  toast('❌ A napló (naplo.db) nincs megnyitva – a törlés most nem lehetséges. ⚙️ → 📂 Fájlok: útvonal, újranyitás.', 5000);
  return false;
}

// ── beállítások ────────────────────────────────────────────────────────────────
const DEL_COND = "decision = 'torolni' AND COALESCE(protected, 0) <> 1";
const PROT_DEL_COND = "decision = 'torolni' AND protected = 1";

async function refreshFixCount() {
  const btn = $('fix-prot-btn');
  if (!DBS[act].open) { btn.textContent = '🔧 Javítás'; btn.disabled = true; return; }
  try {
    const n = await qVal(act, `SELECT COUNT(*) FROM bookmarks WHERE ${PROT_DEL_COND}`);
    btn.disabled = !n;
    btn.textContent = n ? `🔧 Javítás (${fmt(n)} cikk)` : '✔ Nincs ilyen cikk';
  } catch { btn.disabled = true; }
}
$('fix-prot-btn').onclick = async () => {
  if (!DBS[act].open) { toast('⚠️ Nincs megnyitott adatbázis'); return; }
  try {
    const n = await qVal(act, `SELECT COUNT(*) FROM bookmarks WHERE ${PROT_DEL_COND}`);
    if (!n) { toast('Nincs védett és törlésre jelölt cikk'); return; }
    if (!confirm(`${fmt(n)} cikk védett és egyben törlésre jelölt.\n\nA javítás leveszi róluk a törlés-jelet (a védelem marad). Mehet?`)) return;
    const now = tsNow();
    if (act === 'hr') await run(act, `INSERT OR IGNORE INTO valtozott (uid) SELECT uid FROM bookmarks WHERE ${PROT_DEL_COND}`);
    const r = await run(act, `UPDATE bookmarks SET decision = '', decided_by = '', decided_at = '', updated_at = ? WHERE ${PROT_DEL_COND}`, [now]);
    lastAction = null;
    toast(`🔧 Javítva: ${fmt(r.changes)} cikk`, 3500);
    await loadRecords(); scheduleStats(0); refreshSettingsCounts();
  } catch (e) { toast('❌ ' + errText(e), 4000); }
};

async function refreshDeletableCount() {
  const btn = $('del-all-btn');
  if (!DBS[act].open) { btn.textContent = '🗑 Saját törlésre jelöltjeim végleges törlése'; btn.disabled = true; return; }
  try {
    const n = await qVal(act, `SELECT COUNT(*) FROM bookmarks WHERE ${DEL_COND}`);
    btn.textContent = `🗑 Saját törlésre jelöltjeim végleges törlése (${fmt(n)})`; btn.disabled = !n;
  } catch { btn.disabled = false; }
}
$('del-all-btn').onclick = async () => {
  if (!DBS[act].open) { toast('⚠️ Nincs megnyitott adatbázis'); return; }
  try {
    const n = await qVal(act, `SELECT COUNT(*) FROM bookmarks WHERE ${DEL_COND}`);
    if (!n) { toast('Nincs törlésre jelölt cikk'); return; }
    if (!needNaplo()) return;
    if (!confirm(`Véglegesen törlöd mind a ${fmt(n)} törlésre jelölt cikket a ${DB_FILES[act]}-ből?\n\nA döntéseid (indoklással) a naplóba kerülnek (naplo.db) – abból tanul majd a Triage. A cikkek nem vonhatók vissza.`)) return;
    try { await backupDb(act, true); } catch (e) { if (!confirm(`A biztonsági mentés nem sikerült (${errText(e)}).\nFolytatod mentés nélkül?`)) return; }
    const k = await removeRows(act, DEL_COND);
    lastAction = null;
    toast(`🗑 Véglegesen törölve: ${fmt(k)} cikk`, 3500);
    await loadRecords(); scheduleStats(0); refreshSettingsCounts();
  } catch (e) { toast('❌ ' + errText(e), 4000); }
};

// ── 🤖 AI-javaslatok jóváhagyása szintenként (v1.18) ─────────────────────────────
// 🗑: a jóváhagyott cikkek azonnal véglegesen törlődnek · 📖: olvasni jelet kapnak. Mindkettő „AI döntötte, jóváhagytad”.
// A ⚖️ különvéleményesek (a 👁 szúrópróbában kivettek is) és az 1-es szint sosem kerülnek bele.
function stepper(id, delta) {
  const el = $(id);
  const lo = Number(el.min || 0), hi = Number(el.max || 100);
  const v = clamp((Math.round(Number(String(el.value).replace(',', '.'))) || 0) + delta, lo, hi);
  el.value = v; el.dispatchEvent(new Event('input'));
}
document.querySelectorAll('[data-step]').forEach(b => b.addEventListener('click', () => stepper(b.dataset.step, Number(b.dataset.d))));
const BULK_SZINTEK = [5, 4, 3, 2];
const BULK_ALAP = "COALESCE(decision, '') = '' AND COALESCE(protected, 0) <> 1 AND ai_decision = ?";
const aiBulkCond = szintek => `${BULK_ALAP} AND ${szintSql(szintek)} AND NOT ${KV_SQL}`;
const bulkSzintek = kind => BULK_SZINTEK.filter(sz => $(`bulk-${kind}-s${sz}`).checked);
const bulkDec = kind => (kind === 'del' ? 'torolni' : 'olvasni');
const bulkFelirat = kind => (kind === 'del' ? '🗑 Jóváhagyom és törlöm' : '📖 Jóváhagyom (olvasni)');
const bulkSzam = {};
async function refreshBulk(kind) {
  const btn = $(`bulk-${kind}-run`), l = bulkSzintek(kind);
  lsSet(`ck_bulk_szint_${kind}`, JSON.stringify(l));
  if (!DBS[act].open) { btn.disabled = true; btn.textContent = bulkFelirat(kind); return; }
  try {
    const sel = BULK_SZINTEK.map(sz => `SUM(CASE WHEN ${szintSql([sz])} THEN 1 ELSE 0 END)`).join(', ');
    const r = (await q(act, `SELECT ${sel} FROM bookmarks WHERE ${BULK_ALAP} AND NOT ${KV_SQL}`, [bulkDec(kind)]))[0] || [];
    let n = 0;
    BULK_SZINTEK.forEach((sz, i) => { const x = Number(r[i]) || 0; $(`bulk-${kind}-n${sz}`).textContent = `(${fmt(x)})`; if (l.includes(sz)) n += x; });
    bulkSzam[kind] = n;
    btn.disabled = !n;
    btn.textContent = bulkFelirat(kind) + ` (${fmt(n)} cikk)`;
    $(`bulk-${kind}-view`).disabled = !n;
  } catch (e) { btn.disabled = true; btn.textContent = '❌ ' + errText(e); }
}
async function runBulk(kind) {
  const l = bulkSzintek(kind); if (!l.length || !DBS[act].open) return false;
  try {
    const cond = aiBulkCond(l), params = [bulkDec(kind)];
    const n = await qVal(act, `SELECT COUNT(*) FROM bookmarks WHERE ${cond}`, params);
    if (!n) { toast('Nincs ilyen cikk'); return false; }
    if (kind === 'del' && !needNaplo()) return false;
    const szt = l.join(', ');
    const what = kind === 'del' ? `VÉGLEGESEN TÖRLÖD azt a ${fmt(n)} cikket, amelyet az AI törölni javasol (szint: ${szt})`
      : `📖 olvasni jelet kap az a ${fmt(n)} cikk, amelyet az AI olvasásra javasol (szint: ${szt})`;
    if (!confirm(`${what}?\n\nCsak a még eldöntetlen, nem védett cikkek; a ⚖️ különvéleményesek kimaradnak. A döntés „AI döntötte, jóváhagytad” jelölést kap.${kind === 'del' ? '\nNem vonható vissza.' : ''}`)) return false;
    if (kind === 'del') { try { await backupDb(act, true); } catch (e) { if (!confirm(`A biztonsági mentés nem sikerült (${errText(e)}).\nFolytatod mentés nélkül?`)) return false; } }
    const now = tsNow(), mark = 'ai_ok:' + Date.now();
    await inTx(act, async () => {
      if (act === 'hr') await run(act, `INSERT OR IGNORE INTO valtozott (uid) SELECT uid FROM bookmarks WHERE ${cond}`, params);
      await run(act, `UPDATE bookmarks SET decision = ?, decided_by = 'ai_ok', decided_at = ?, updated_at = ? WHERE ${cond}`, [bulkDec(kind), now, mark, ...params]);
    });
    let k = n;
    if (kind === 'del') k = await removeRows(act, "decided_by = 'ai_ok' AND updated_at = ?", [mark]);
    await run(act, 'UPDATE bookmarks SET updated_at = ? WHERE updated_at = ?', [now, mark]);
    lastAction = null;
    toast(kind === 'del' ? `🗑 Jóváhagyva és törölve: ${fmt(k)} cikk` : `📖 Jóváhagyva: ${fmt(k)} cikk olvasásra`, 3500);
    await loadRecords(); scheduleStats(0); refreshSettingsCounts();
    return true;
  } catch (e) { toast('❌ ' + errText(e), 5000); return false; }
}
for (const kind of ['del', 'read']) {
  let ment = [];
  try { const x = JSON.parse(lsGet(`ck_bulk_szint_${kind}`, '[]')); if (Array.isArray(x)) ment = x.map(Number); } catch { /* nincs */ }
  for (const sz of BULK_SZINTEK) {
    $(`bulk-${kind}-s${sz}`).checked = ment.includes(sz);
    $(`bulk-${kind}-s${sz}`).addEventListener('change', () => refreshBulk(kind));
  }
  $(`bulk-${kind}-view`).onclick = () => szpNyit(kind);
  $(`bulk-${kind}-run`).onclick = () => runBulk(kind);
}

// ── 👁 Szúrópróba-lista (v1.18): cím, webcím, tartalom; koppintás: kivesz (⚖️), hosszú nyomás: megnyit ────
const KV_JEL = "CASE WHEN TRIM(COALESCE(ai_detail, '')) IN ('', '{}') THEN '{\"kv\":1}' ELSE substr(TRIM(ai_detail), 1, length(TRIM(ai_detail)) - 1) || ',\"kv\":1}' END";
const KV_LE = "replace(replace(COALESCE(ai_detail, ''), ',\"kv\":1', ''), '\"kv\":1', '')";
const szp = { kind: null, cond: '', params: [], lap: 0, ki: new Set(), db: 0, dont: new Map(), act: '' };      // v1.23: dont: id → a te döntésed (torolni / olvasni)
const urlRovid = u => String(u || '').replace(/^https?:\/\/(www\.)?/i, '').replace(/[?#].*$/, '');
function szpFej() {
  const n = szp.db - szp.ki.size - szp.dont.size, del = szp.kind === 'del';
  $('szp-fej').innerHTML = `${szp.kind === 'del' ? '🗑 törölni' : '📖 olvasni'} · szint: ${esc(bulkSzintek(szp.kind).join(', '))} · <b>${fmt(szp.db)}</b> cikk` +
    (szp.ki.size ? ` · ⚖️ később: <b>${fmt(szp.ki.size)}</b>` : '') + (szp.dont.size ? ` · ✋ ${del ? '📖 olvasásra' : '🗑 törlésre'}: <b>${fmt(szp.dont.size)}</b>` : '') +
    `<br>${del ? '<b>📖</b> = mégis kell, olvasásra kerül' : '<b>🗑</b> = nem kell, a lista bezárásakor törlődik'} · még egy nyomás visszavonja<br>Koppintás a címre: ⚖️ később döntök · hosszú nyomás: megnyitja a cikket`;
  const btn = $('szp-run');
  btn.className = szp.kind === 'del' ? 'big-btn danger' : 'big-btn blue2';
  const kv = szp.ki.size + szp.dont.size;
  btn.textContent = `${bulkFelirat(szp.kind)} (${fmt(n)} cikk${kv ? `, ${fmt(kv)} kivéve` : ''})`;
  btn.disabled = n <= 0;
}
async function szpLap() {
  const rows = await q(act, `SELECT id, COALESCE(NULLIF(orig_title, ''), title, ''), COALESCE(url, ''), COALESCE(note, ''), COALESCE(ai_score, 0) FROM bookmarks WHERE ${szp.cond}
    ORDER BY ai_score DESC, id DESC LIMIT 200 OFFSET ${szp.lap * 200}`, szp.params);
  szp.lap++;
  const box = $('szp-lista');
  const kezd = (szp.lap - 1) * 200;
  for (const [i, [id, cim, url, note, pont]] of rows.entries()) {
    const d = document.createElement('div');
    d.className = 'szp-sor';
    d.dataset.id = id; d.dataset.url = url;
    const n = String(note).trim();
    d.dataset.szint = szintBol(pont);
    d.innerHTML = `<button class="szp-d" title="${szp.kind === 'del' ? 'Olvasásra' : 'Törlés'}">${szp.kind === 'del' ? '📖' : '🗑'}</button><div class="szp-t"><span class="szp-sz">${kezd + i + 1}.</span>${esc(cim)}</div><div class="szp-u">${esc(urlRovid(url))}</div>` +
      (n ? `<div class="szp-n">${esc(n)}</div>${n.length > 160 ? '<div class="szp-tb">▾ több</div>' : ''}` : '');
    box.appendChild(d);
  }
  $('szp-tobb').style.display = szp.lap * 200 < szp.db ? '' : 'none';
  $('szp-tobb').textContent = `⬇ Még 200 (${fmt(Math.min(szp.lap * 200, szp.db))} / ${fmt(szp.db)})`;
}
async function szpNyit(kind) {
  const l = bulkSzintek(kind); if (!l.length || !DBS[act].open) return;
  Object.assign(szp, { kind, cond: aiBulkCond(l), params: [bulkDec(kind)], lap: 0, ki: new Set(), dont: new Map(), act });
  try {
    szp.db = await qVal(act, `SELECT COUNT(*) FROM bookmarks WHERE ${szp.cond}`, szp.params);
    $('szp-cim').textContent = `👁 Szúrópróba – ${kind === 'del' ? '🗑 törölni' : '📖 olvasni'}`;
    $('szp-lista').innerHTML = '';
    showModal('szp-overlay');
    await szpLap();
    szpFej();
  } catch (e) { toast('❌ ' + errText(e), 4000); }
}
// v1.23: a sor gombja – a te döntésed (✋). A 🗑 cikk a lista bezárásakor törlődik véglegesen; addig még egy nyomás visszavonja.
async function szpDont(sor) {
  const id = Number(sor.dataset.id), be = !szp.dont.has(id), dec = szp.kind === 'del' ? 'olvasni' : 'torolni';
  if (be && dec === 'torolni' && !needNaplo()) return;
  const now = tsNow();
  try {
    const r = be
      ? await run(act, "UPDATE bookmarks SET decision = ?, decided_by = 'en', decided_at = ?, updated_at = ? WHERE id = ? AND COALESCE(decision, '') = ''", [dec, now, now, id])
      : await run(act, "UPDATE bookmarks SET decision = '', decided_by = '', decided_at = '', updated_at = ? WHERE id = ? AND decision = ? AND decided_by = 'en'", [now, id, dec]);
    if (!r.changes) { toast('⚠️ Erről a cikkről közben máshol döntöttél', 3000); return; }
    if (act === 'hr') await run(act, 'INSERT OR IGNORE INTO valtozott (uid) SELECT uid FROM bookmarks WHERE id = ?', [id]);
    if (be) { szp.dont.set(id, dec); if (szp.ki.has(id)) { szp.ki.delete(id); sor.classList.remove('ki'); await run(act, `UPDATE bookmarks SET ai_detail = ${KV_LE} WHERE id = ?`, [id]); } } else szp.dont.delete(id);
    sor.classList.toggle(dec === 'torolni' ? 'dt' : 'dk', be);
    sor.querySelector('.szp-d').textContent = be ? '↩' : dec === 'torolni' ? '🗑' : '📖';
    szpFej();
  } catch (e) { toast('❌ ' + errText(e), 4000); }
}
modalZaras['szp-overlay'] = async () => {
  const kind = szp.kind, db = szp.act, l = [...szp.dont];
  szp.dont = new Map();
  try {
    const tor = l.filter(x => x[1] === 'torolni').map(x => x[0]);
    for (let i = 0; i < tor.length; i += 500) await removeRows(db, `id IN (${tor.slice(i, i + 500).join(',')}) AND decision = 'torolni' AND decided_by = 'en' AND COALESCE(protected, 0) <> 1`);
    if (l.length) { lastAction = null; toast(tor.length ? `🗑 Törölve: ${fmt(tor.length)} cikk` : `📖 Olvasásra: ${fmt(l.length)} cikk`, 3000); await loadRecords(cur ? cur.id : undefined); }
  } catch (e) { toast('❌ ' + errText(e), 5000); }
  scheduleStats(0); if (kind) { refreshBulk('del'); refreshBulk('read'); }
};
async function szpKivesz(sor) {
  const id = Number(sor.dataset.id), ki = !szp.ki.has(id);
  if (szp.dont.has(id)) { toast('✋ Erről már döntöttél – a ↩ gomb visszavonja', 2500); return; }
  try {
    await run(act, `UPDATE bookmarks SET ai_detail = ${ki ? KV_JEL : KV_LE} WHERE id = ?`, [id]);
    if (ki) szp.ki.add(id); else szp.ki.delete(id);
    sor.classList.toggle('ki', ki);
    szpFej();
  } catch (e) { toast('❌ ' + errText(e), 4000); }
}
{
  const box = $('szp-lista');
  let tartas = null, hosszu = false, x0 = 0, y0 = 0;
  box.addEventListener('pointerdown', ev => {
    const sor = ev.target.closest('.szp-sor'); if (!sor || ev.target.closest('.szp-d')) return;
    hosszu = false; x0 = ev.clientX; y0 = ev.clientY;
    tartas = setTimeout(async () => {
      hosszu = true; tartas = null;
      if (sor.dataset.url) { try { await NATIVE.openUrl({ url: sor.dataset.url }); } catch (e) { toast('❌ ' + errText(e), 4000); } }
    }, 550);
  });
  const megse = () => { if (tartas) { clearTimeout(tartas); tartas = null; } };
  box.addEventListener('pointermove', ev => { if (Math.abs(ev.clientX - x0) > 10 || Math.abs(ev.clientY - y0) > 10) megse(); });
  box.addEventListener('pointerup', megse);
  box.addEventListener('pointercancel', megse);
  box.addEventListener('contextmenu', ev => ev.preventDefault());
  box.addEventListener('click', ev => {
    const sor = ev.target.closest('.szp-sor'); if (!sor) return;
    if (ev.target.closest('.szp-d')) { szpDont(sor); return; }
    if (hosszu) { hosszu = false; return; }
    if (ev.target.closest('.szp-tb')) {
      const n = sor.querySelector('.szp-n'); const nyit = !n.classList.contains('nyit');
      n.classList.toggle('nyit', nyit); ev.target.textContent = nyit ? '▴ kevesebb' : '▾ több';
      return;
    }
    szpKivesz(sor);
  });
}
// ── v1.20: a 👁 szúrópróba-lista megjelenése (🎨 Kinézet fül): betű, sortávolság, szín, csíkozás, elválasztó vonal ──
const SZP_ALAP = { cimM: 13, cimS: 1.4, cimC: '', urlM: 11.5, urlS: 1.3, urlC: '', tartM: 12, tartS: 1.4, tartC: '', csik: false, vonalC: '', vonalV: 1 };
const SZP_HAT = { cimM: [9, 30], urlM: [8, 30], tartM: [8, 30], cimS: [1, 3], urlS: [1, 3], tartS: [1, 3], vonalV: [0, 6] };
const SZP_SZIN = ['cimC', 'urlC', 'tartC', 'vonalC'];
let szpSt = { ...SZP_ALAP };
try { szpSt = { ...SZP_ALAP, ...(JSON.parse(lsGet('ck_szp_stilus', '{}')) || {}) }; } catch { /* alap */ }
const hexVagy = v => { const t = String(v || '').trim(); if (!t) return ''; const m = t.match(/^#?([0-9a-f]{6})$/i); return m ? '#' + m[1].toLowerCase() : null; };
const szamVagy = (v, [lo, hi]) => { const n = Number(String(v ?? '').trim().replace(',', '.')); return Number.isFinite(n) && n >= lo && n <= hi ? Math.round(n * 10) / 10 : null; };
function szpStAlkalmaz() {
  const r = document.documentElement.style;
  for (const k of ['cim', 'url', 'tart']) {
    r.setProperty(`--szp-${k}-m`, szpSt[k + 'M'] + 'px'); r.setProperty(`--szp-${k}-s`, String(szpSt[k + 'S']));
    if (szpSt[k + 'C']) r.setProperty(`--szp-${k}-c`, szpSt[k + 'C']); else r.removeProperty(`--szp-${k}-c`);
  }
  r.setProperty('--szp-vonal-v', szpSt.vonalV + 'px');
  if (szpSt.vonalC) r.setProperty('--szp-vonal-c', szpSt.vonalC); else r.removeProperty('--szp-vonal-c');
  for (const id of ['szp-lista', 'szpb-minta']) $(id).classList.toggle('csik', !!szpSt.csik);
}
function szpStMezok() {
  for (const k of Object.keys(SZP_HAT)) $('szpb-' + k).value = String(szpSt[k]);
  for (const k of SZP_SZIN) { $('szpb-' + k).value = szpSt[k]; $(`szpb-${k}-p`).style.background = szpSt[k] || 'transparent'; }
  $('szpb-csik').checked = !!szpSt.csik;
}
document.querySelectorAll('[data-szpl]').forEach(b => b.addEventListener('click', () => {
  const [k, d] = b.dataset.szpl.split(':'); const [lo, hi] = SZP_HAT[k];
  const v = szamVagy($('szpb-' + k).value, [-1e9, 1e9]) ?? szpSt[k];
  $('szpb-' + k).value = String(Math.round(clamp(v + Number(d), lo, hi) * 10) / 10);
}));
for (const k of SZP_SZIN) $('szpb-' + k).addEventListener('input', () => { const h = hexVagy($('szpb-' + k).value); $(`szpb-${k}-p`).style.background = h || 'transparent'; });
$('szpb-ok').onclick = () => {
  const uj = { ...szpSt, csik: $('szpb-csik').checked };
  for (const [k, hat] of Object.entries(SZP_HAT)) {
    const v = szamVagy($('szpb-' + k).value, hat);
    if (v == null) { toast(`⚠️ ${String(hat[0]).replace('.', ',')} és ${String(hat[1]).replace('.', ',')} közötti számot írj`, 3000); $('szpb-' + k).focus(); return; }
    uj[k] = v;
  }
  for (const k of SZP_SZIN) {
    const h = hexVagy($('szpb-' + k).value);
    if (h == null) { toast('⚠️ Hibás szín – #rrggbb formában (pl. #e8e8e8), vagy hagyd üresen', 3500); $('szpb-' + k).focus(); return; }
    uj[k] = h;
  }
  szpSt = uj; lsSet('ck_szp_stilus', JSON.stringify(szpSt)); szpStAlkalmaz(); szpStMezok();
  toast('👁 Szúrópróba-lista: mentve', 2000);
};
$('szpb-alap').onclick = () => { szpSt = { ...SZP_ALAP }; lsSet('ck_szp_stilus', JSON.stringify(szpSt)); szpStAlkalmaz(); szpStMezok(); toast('↩ Szúrópróba-lista: alapértelmezés', 2000); };
szpStAlkalmaz(); szpStMezok();

$('szp-tobb').onclick = () => szpLap().catch(e => toast('❌ ' + errText(e), 4000));
$('szp-run').onclick = async () => {
  if (await runBulk(szp.kind)) closeModal('szp-overlay');
  else { refreshBulk(szp.kind); }
};

// v1.23: amíg a Triage fut, az 🤖 AI fül számai maguktól nőnek – és ki is írjuk, hogy miért
let bulkFrissult = 0;
function paintBulkFut() {
  const a = triageTab.allapot(), fut = !!(a && a.fut && !['profil', 'megjegyzes'].includes(a.feladat));
  $('bulk-fut').style.display = fut ? '' : 'none';
  if (fut) $('bulk-fut').innerHTML = `🧭 <b>A Triage éppen fut</b>${a.futOssz ? ` (${fmt(a.futDb || 0)} / ${fmt(a.futOssz)})` : ''} – ezért nőnek a számok. Leállítás: 🧭 Triage fül.`;
}

$('ai-limit-apply').onclick = () => {
  const v = parseSzint($('ai-limit').value);
  if (v == null) { toast('⚠️ 1 és 5 közötti szintet írj', 3000); $('ai-limit').value = aiSzint; return; }
  aiSzint = v; aiLimit = limitOf(v); lsSet('ck_ai_szint', String(v)); $('ai-limit').value = v;
  toast(`🤖 Bizonytalan: ${v}. szint vagy alatta`); scheduleStats(0); if (cur) paintCard(cur);
};

// A ⚙️ Beállítások fülei (settings-tabs.js). Egy fül adatai akkor frissülnek, amikor megnyitod.
function refreshTab(tab) {
  if (tab === 'files') refreshPerm();
  else if (tab === 'mhtml') { refreshMhtmlSummary(); mhtml.refresh(); mhtTomeg.refresh(); }
  else if (tab === 'ai') { refreshBulk('del'); refreshBulk('read'); paintBulkFut(); triageTab.frissitAllapot().then(paintBulkFut); }
  else if (tab === 'del') { refreshDeletableCount(); refreshFixCount(); }
  else if (tab === 'naplo') naploTab.refresh();
  else if (tab === 'csere') { /* v1.8: csak az összevonás maradt – nincs mit frissíteni */ }
  else if (tab === 'triage' || tab === 'aibe') { triageTab.refresh(); if (tab === 'aibe') szamlazas.refresh(); }
  else if (tab === 'gyujtes') gyujtoTab.refresh();
  else if (tab === 'kat') katTab.refresh();
  else if (tab === 'tartalom') tartalomTab.refresh();
}
// egy művelet után: a látható fül frissül (a többi a megnyitásakor)
function refreshSettingsCounts() {
  if ($('settings-modal-overlay').classList.contains('show')) refreshTab(setTabs.current());
}
async function showSettings() {
  for (const w of ['hr', 'bm', 'hb', 'naplo']) $('path-' + w).value = getPath(w);
  $('open-hb').checked = lsGet('ck_open_hb') === '1';
  $('autobackup').checked = lsGet('ck_autobackup', '1') === '1';
  const c = getStoredColors();
  Object.entries(COLOR_INPUT_MAP).forEach(([k, key]) => { $('col-' + k).value = c[key]; $('prev-' + k).style.background = prevColor(c[key]); });
  $('btn-lock-sec').value = btnLockMs / 1000;
  $('ai-limit').value = aiSzint;
  $('mhtml-result').style.display = 'none';
  $('csere-result').style.display = 'none';
  document.querySelectorAll('.act-db').forEach(e => { e.textContent = DB_FILES[act]; });
  showModal('settings-modal-overlay');
  setTabs.show(setTabs.current());          // a legutóbb nézett fül, frissítve
  if (setTabs.current() !== 'files') await refreshPerm();
}
$('btn-colors').onclick = showSettings;
$('perm-btn').onclick = async () => {
  try { await NATIVE.openSettings(); toast('Kapcsold be az engedélyt, majd lépj vissza ide.', 4000); }
  catch (e) { toast('A beállítások nem nyithatók meg: ' + errText(e), 4000); }
};
$('paths-default-btn').onclick = () => { for (const w of ['hr', 'bm', 'hb', 'naplo']) $('path-' + w).value = DEFAULT_PATHS[w]; };
$('paths-save-btn').onclick = async () => {
  for (const w of ['hr', 'bm', 'hb', 'naplo']) {
    const v = $('path-' + w).value.trim().replace(/\/+$/, '');
    if (v && v !== DEFAULT_PATHS[w]) lsSet('ck_path_' + w, v); else lsDel('ck_path_' + w);
  }
  lsSet('ck_open_hb', $('open-hb').checked ? '1' : '0');
  gyujtoTab.szinkron(false);                 // a háttér-gyűjtő is az új hr.db-be írjon
  if (await openAll(false)) closeModal('settings-modal-overlay');
};
$('autobackup').onchange = () => { lsSet('ck_autobackup', $('autobackup').checked ? '1' : '0'); };
$('backup-now-btn').onclick = async () => {
  const out = [];
  for (const k of ['hr', 'bm', 'naplo']) {
    try { const d = await backupDb(k, true); if (d) out.push(d.replace(/^.*\//, '')); } catch (e) { toast(`❌ ${DB_FILES[k]}: ${errText(e)}`, 5000); }
  }
  if (out.length) toast('💾 Mentve: ' + out.join(', '), 4000);
};
document.addEventListener('visibilitychange', () => { if (!document.hidden && $('settings-modal-overlay').classList.contains('show')) refreshPerm(); });

// ── lista: csak azonosítók ─────────────────────────────────────────────────────
const MODE_SQL = {
  all: "COALESCE(decision, '') IN ('', 'olvasni', 'menteni')",
  prot: 'protected = 1',
  saved: "decision = 'menteni'",
  read: "decision = 'olvasni'",
  del: "decision = 'torolni'",
};
// a címkéknél a vessző szóköz lesz, hogy a „Teljes szó egyezés” a lista első és utolsó címkéjére is találjon
const FIELD_COL = () => ({ title: "COALESCE(NULLIF(orig_title, ''), title)", tags: "REPLACE(COALESCE(custom_tags, ''), ',', ' ')", source: rovatCol(),
  domain: 'domain', date: "COALESCE(NULLIF(pub_date, ''), add_date)", url: 'url', note: 'note' });
const SEARCH_KEYS = ['title', 'tags', 'source', 'domain', 'date', 'url', 'note'];
function searchFields() {
  const f = SEARCH_KEYS.filter(k => $('chk-' + k).checked);
  return f.length ? f : ['title', 'tags'];
}
// ❓ a hiányzó adat feltétele (d = a szűrő vagy az ablak vázlata)
function missClause(d = miss, db = act) {
  const parts = [];
  if (d.f.size) parts.push(missFields(d, db));
  if (d.koteg) parts.push("COALESCE(ai_status, '') LIKE 'KÖTEG%'");
  return parts.length ? parts.join(' AND ') : null;
}
// a bejelölt mezők: hiányzik (alap) / megvan (inv = a feltétel tagadása)
function missFields(d, db) {
  const T = "COALESCE(NULLIF(orig_title, ''), title, '')", D = "COALESCE(NULLIF(pub_date, ''), add_date, '')";
  const sql = {
    tags: "TRIM(COALESCE(custom_tags, '')) = ''",
    note: "TRIM(COALESCE(note, '')) = ''",
    title: `(TRIM(${T}) = '' OR ${T} = COALESCE(url, ''))`,
    date: `(TRIM(${D}) = '' OR ${D} LIKE '1900-01-01%' OR ${D} LIKE '1970-01-01%')`,
    rovat: `TRIM(COALESCE(${rovatCol(db)}, '')) = ''`,
  };
  return '(' + MISS_KEYS.filter(k => d.f.has(k)).map(k => d.inv ? `NOT ${sql[k].startsWith('(') ? sql[k] : '(' + sql[k] + ')'}` : sql[k]).join(d.and ? ' AND ' : ' OR ') + ')';
}
// 🧠 Ellenőrzés: draft = a szűrőablak vázlata (élő darabszámhoz)
function aiWhere(draft) {
  const t = draft || tflt;
  const where = [], params = [];
  if (t.who === 'ai') {
    where.push("COALESCE(decision, '') = ''", "COALESCE(ai_decision, '') <> ''");
    if (t.sug !== 'all') { where.push('ai_decision = ?'); params.push(t.sug); }
    const to = t.unsure ? Math.min(t.to, aiSzint) : t.to;          // v1.18: szintek
    if (t.from > 1) { where.push('ai_score >= CAST(? AS INTEGER)'); params.push(SZINT_MIN[t.from]); }
    if (to < 5) { where.push('COALESCE(ai_score, 0) <= CAST(? AS INTEGER)'); params.push(SZINT_MAX[to]); }
    if (t.kv === 'csak') where.push(KV_SQL); else if (t.kv === 'nelkul') where.push('NOT ' + KV_SQL);
  } else {
    if (t.dec.size) { const l = [...t.dec]; where.push(`decision IN (${l.map(() => '?').join(',')})`); params.push(...l); }
    else where.push("COALESCE(decision, '') <> ''");
    if (t.noReason) where.push("TRIM(COALESCE(reason, '')) = ''");
    if (t.aiRel === 'diff') where.push("COALESCE(ai_decision, '') <> '' AND NOT (ai_decision = decision OR (ai_decision = 'olvasni' AND decision = 'menteni'))");
    else if (t.aiRel === 'same') where.push("COALESCE(ai_decision, '') <> '' AND (ai_decision = decision OR (ai_decision = 'olvasni' AND decision = 'menteni'))");
    else if (t.aiRel === 'none') where.push("COALESCE(ai_decision, '') = ''");
    else if (t.aiRel === 'ai_ok') where.push("decided_by = 'ai_ok'");
  }
  return { where, params };
}
function baseWhere(withMode = true, missD = miss) {
  let where = [], params = [];
  if (withMode) {
    if (viewMode === 'ai') { const w = aiWhere(); where = w.where; params = w.params; }
    else where.push(MODE_SQL[viewMode]);
  }
  if (flt.sel.size) {
    const list = [...flt.sel];
    where.push(`COALESCE(${rovatCol()}, '') ${flt.excl ? 'NOT IN' : 'IN'} (${list.map(() => '?').join(',')})`);
    params.push(...list);
  }
  if (flt.kat.size) {
    const list = [...flt.kat];
    where.push((flt.katExcl ? 'NOT ' : '') + '(' + list.map(k => (k ? "instr(COALESCE(kat, ''), ?) > 0" : "COALESCE(kat, '') = ''")).join(' OR ') + ')');
    params.push(...list.filter(Boolean).map(k => `|${k}|`));
  }
  if (flt.onlyNew && viewMode === 'all') where.push("COALESCE(decision, '') = ''");
  const mc = missClause(missD);
  if (mc) {
    where.push(mc);
    if (!(withMode && viewMode === 'del')) where.push("COALESCE(decision, '') <> 'torolni'");
  }
  if (!where.length) where.push('1');
  return { where, params };
}

// a keresett szöveg LIKE-mintája: %…%, a % _ \ jelek védve, minden nem-ASCII betű (pl. á, Ő) helyén „_”
// (az SQLite LIKE csak az angol betűknél kis-nagybetű-független – így a minta bővebb, sosem szűkebb a pontos egyezésnél)
function likeMinta(text) {
  return '%' + Array.from(text).map(ch => (ch.charCodeAt(0) > 127 ? '_' : /[%_\\]/.test(ch) ? '\\' + ch : ch)).join('') + '%';
}
// v1.16: vessző = VAGY („sport, foci, kézilabda” → bármelyik); a 2 betűnél rövidebb részek kimaradnak
function keresReszek(text) { return String(text || '').split(',').map(x => x.trim()).filter(x => x.length >= 2); }
// v1.16: a 🧩 szabály 👁 Megnézem gombja ékezet- és elválasztófüggetlenül keres (mint maguk a szabályok); gépeléskor visszaáll
let keresFold = false;

async function loadRecords(focusId) {
  if (!DBS[act].open) { allIds = []; idx = 0; cur = null; showEmpty(); return; }
  const tok = ++listTok;
  $('stat-pos').textContent = '⏳';
  const { where, params } = baseWhere();
  const pctOrder = viewMode === 'ai' && tflt.who === 'ai' && tflt.pctSort;
  const order = miss.fresh ? "ORDER BY COALESCE(ai_date, '') DESC, id DESC"
    : pctOrder ? 'ORDER BY COALESCE(ai_score, 0) ASC, id' : sortMode === 'asc' ? 'ORDER BY add_date ASC' : sortMode === 'desc' ? 'ORDER BY add_date DESC' : '';
  const shuffle = !miss.fresh && !pctOrder && sortMode === 'random';
  const text = $('search-input').value.trim();
  let res;
  try {
    const reszek = keresReszek(text);
    if (text.length >= 3 && reszek.length) {
      const fc = FIELD_COL();
      const cols = searchFields().map(f => fc[f]);
      // v1.13.1: előszűrés az SQLite-ban (LIKE: az ékezetes betű helyén „_” = bármely 1 betű) – így a 0,5 millió
      // sorból csak a jelöltek jutnak át a natív oldalra; a pontos (magyar kis-nagybetűs) egyezést a natív rész dönti el.
      // v1.16: több rész (vessző) = VAGY; 🧩 módban ékezetfüggetlen minta.
      const mintak = reszek.map(r => (keresFold ? foldMinta(r) : likeMinta(r)));
      const w2 = [...where, '(' + mintak.flatMap(() => cols.map(c => `${c} LIKE ? ESCAPE '\\'`)).join(' OR ') + ')'];
      const p2 = [...params, ...mintak.flatMap(m => cols.map(() => m))];
      res = await NATIVE.searchIds({ db: act, sql: `SELECT id, ${cols.join(', ')} FROM bookmarks WHERE ${w2.join(' AND ')} ${order}`, params: p2,
        needle: reszek[0], needles: reszek, fold: keresFold, word: $('chk-word').checked, shuffle });
    } else {
      res = await NATIVE.queryIds({ db: act, sql: `SELECT id FROM bookmarks WHERE ${where.join(' AND ')} ${order}`, params, shuffle });
    }
  } catch (e) { if (tok === listTok) { allIds = []; toast('❌ ' + errText(e), 4000); } res = null; }
  if (tok !== listTok) return;
  allIds = res ? parseCsv(res.csv) : [];
  idx = 0;
  if (focusId != null) { const p = allIds.indexOf(Number(focusId)); if (p >= 0) idx = p; }
  await renderCard();
}

const REC_COLS = ['id', 'uid', 'url', 'title', 'domain', 'category', 'tags', 'custom_tags', 'note', 'add_date', 'source', 'orig_title', 'pub_date', 'ai_status',
  'decision', 'protected', 'decided_by', 'decided_at', 'reason', 'ai_decision', 'ai_score', 'ai_reason', 'ai_detail', 'status', 'origin', 'updated_at', 'kat', 'kat_ki'];
async function getRecord(id, db = act) {
  const rows = await q(db, `SELECT ${REC_COLS.join(', ')} FROM bookmarks WHERE id = ${rid(id)}`);
  if (!rows.length) return null;
  const r = {};
  REC_COLS.forEach((c, i) => { r[c] = rows[0][i] == null ? (c === 'ai_score' ? null : '') : rows[0][i]; });
  r.protected = r.protected ? 1 : 0;
  r.db = db;
  return r;
}

// ── statisztika ────────────────────────────────────────────────────────────────
function scheduleStats(ms = 500) { clearTimeout(statsTimer); statsTimer = setTimeout(refreshStats, ms); }
function fitModeNums() { document.querySelectorAll('#mode-row .mn').forEach(e => e.classList.toggle('long', e.textContent.length >= 7)); }
async function refreshStats() {
  if (!DBS[act].open) return;
  const tok = ++statsTok;
  try {
    const rows = await q(act, 'SELECT COALESCE(decision, \'\'), COUNT(*), SUM(CASE WHEN protected = 1 THEN 1 ELSE 0 END) FROM bookmarks GROUP BY 1');
    let total = 0, prot = 0; const by = {};
    for (const [d, n, p] of rows) { total += n; prot += (p || 0); by[d] = n; }
    const ai = await q(act, `SELECT COUNT(*), SUM(CASE WHEN COALESCE(ai_score, 0) < CAST(? AS INTEGER) THEN 1 ELSE 0 END), SUM(CASE WHEN ${KV_SQL} THEN 1 ELSE 0 END) FROM bookmarks WHERE COALESCE(decision, '') = '' AND COALESCE(ai_decision, '') <> ''`, [aiLimit]);
    let exp = 0;
    const expDb = act === 'hb' ? 'hb' : 'hr';               // a 📚 gomb száma: a megjelenített HR / HB fájlé
    if (DBS[expDb].open) exp = await qVal(expDb, "SELECT COUNT(*) FROM bookmarks WHERE decision IN ('menteni', 'olvasni')");
    if (tok !== statsTok) return;
    $('stat-total').textContent = fmt(total); $('stat-seen').textContent = fmt((by[''] || 0) + (by.olvasni || 0) + (by.menteni || 0));
    $('stat-marked').textContent = fmt(by.menteni || 0); $('stat-read').textContent = fmt(by.olvasni || 0);
    $('stat-del').textContent = fmt(by.torolni || 0); $('stat-prot').textContent = fmt(prot);
    const [aiN, aiUnsure, aiKv] = ai.length ? ai[0] : [0, 0, 0];
    $('stat-ai').textContent = aiN ? (aiUnsure ? `⚠${fmt(aiUnsure)}` : fmt(aiN)) : '–';
    $('stat-ai-line').innerHTML = aiN ? `🤖 AI-javaslat eldöntetlen: <b>${fmt(aiN)}</b> · ebből bizonytalan (≤ ${aiSzint}. szint): <b>${fmt(aiUnsure || 0)}</b>` + (aiKv ? ` · ⚖️ különvélemény: <b>${fmt(aiKv)}</b>` : '') : '';
    $('exp-count').textContent = fmt(exp);
    fitModeNums();
  } catch { /* a statisztika nem kritikus */ }
}

// ── megjelenítés ────────────────────────────────────────────────────────────────
const EMPTY_MSGS = {
  all: 'Nincs találat.', prot: 'Nincs védett cikk.', saved: 'A 💙 „Menteni" lista üres.',
  read: 'Az 📖 „Olvasni" lista üres.', del: 'A 🗑 „Törölni" lista üres.',
  ai: 'Nincs ilyen cikk ezzel a 🧠 szűrővel.',
};
const DEC_LABEL = { menteni: '💙 menteni', olvasni: '📖 olvasni', torolni: '🗑 törölni' };
const BY_LABEL = { en: 'te döntötted', ai_ok: 'AI döntötte, te jóváhagytad', ai: 'AI' };

function showEmpty() {
  $('card-content').style.display = 'none'; $('empty-state').style.display = 'flex';
  $('empty-msg').innerHTML = DBS[act].open
    ? esc(EMPTY_MSGS[viewMode] || 'Nincs találat.') + (viewMode === 'ai' && triFiltActive() ? '<br><br>🧠 Szűrő aktív – a 🧠 gombbal módosítható.' : '') + (fltActive() ? '<br><br>📁 Rovat-szűrő aktív – a 📁 gombbal kapcsolható ki.' : '') + (missActive() ? '<br><br>❓ Hiányzó adat szűrő aktív – a ❓ gombbal kapcsolható ki.' : '')
    : 'Nincs adatbázis megnyitva.<br><br>Koppints a ⚙️ gombra az útvonalakhoz és az engedélyhez.';
  $('stat-pos').textContent = '–';
  $('reason-input').value = '';
  ['act-prot', 'act-read', 'act-save', 'act-del'].forEach(i => $(i).classList.remove('on'));
  $('act-ai').style.display = 'none';
  $('btn-reason').style.display = 'none';
}

async function renderCard() {
  const tok = ++renderTok;
  const total = allIds.length;
  if (!total) { cur = null; showEmpty(); return; }
  idx = clamp(idx, 0, total - 1);
  $('stat-pos').textContent = `${idx + 1}/${fmt(total)}`;
  let rec = null;
  try { rec = await getRecord(allIds[idx]); } catch (e) { toast('❌ ' + errText(e), 4000); }
  if (tok !== renderTok) return;
  if (!rec) { allIds.splice(idx, 1); await renderCard(); return; }
  cur = rec; paintCard(rec);
  $('card-area').scrollTop = 0;
}

// az AI-k külön véleménye (ai_detail): {"openai": {"d": "torolni", "p": 85, "r": "…"}, …} – más alakot is elfogad
function parseAiDetail(s) {
  if (!s) return [];
  let o;
  try { o = JSON.parse(s); } catch { return []; }
  const one = (name, v) => {
    if (!v || typeof v !== 'object') return null;
    const d = String(v.d ?? v.decision ?? v.dontes ?? '').toLowerCase();
    const p = Number(v.p ?? v.score ?? v.pct ?? v.szazalek);
    const sz = Number(v.s);
    return { name: AI_NAMES[String(name).toLowerCase()] || String(name), d: d.startsWith('t') ? 'torolni' : d ? 'olvasni' : '', p: Number.isFinite(p) ? Math.round(p) : null,
      s: sz >= 1 && sz <= 5 ? Math.round(sz) : (Number.isFinite(p) ? szintBol(p) : null), r: String(v.r ?? v.reason ?? v.indoklas ?? ''), q: String(v.q ?? '') };
  };
  const list = Array.isArray(o) ? o.map((v, i) => one(v.name || v.ai || `AI ${i + 1}`, v)) : Object.entries(o).map(([k, v]) => one(k, v));
  return list.filter(Boolean);
}
const sugIcon = d => (d === 'torolni' ? '<span class="sg del">🗑</span>' : d === 'olvasni' ? '<span class="sg read">📖</span>' : '');

function paintCard(r) {
  refreshOpenBtn(r);
  $('card-content').style.display = 'block'; $('empty-state').style.display = 'none';
  const rov = r.source || r.domain;                  // v1.21: a (régi) kategória helyett a 🗂 kategóriák látszanak
  $('card-domain').textContent = (rov || '–').toUpperCase();
  $('card-date').textContent = (r.pub_date || r.add_date || '–').slice(0, 10);

  let si = '';
  if (r.protected) si += '🛡';
  if (r.decision === 'olvasni') si += (si ? ' ' : '') + '📖';
  if (r.decision === 'menteni') si += (si ? ' ' : '') + '💙';
  if (r.decision === 'torolni') si += (si ? ' ' : '') + '🗑';
  $('card-status-icons').textContent = si;

  const kl = katLista(r.kat);                        // v1.21: 🗂 kategóriák – koppintásra szerkeszthető
  $('card-kat').innerHTML = kl.length ? kl.map(k => `<span class="kat-chip on">${esc(k)}</span>`).join('') : '<span class="kat-chip">🗂 nincs kategória</span>';
  const tagsEl = $('card-tags');
  const tl = String(r.custom_tags || '').split(',').map(t => t.trim()).filter(Boolean);
  if (tl.length) { tagsEl.innerHTML = tl.map(t => `<span class="tag-chip">${esc(t)}</span>`).join(''); tagsEl.style.display = 'flex'; }
  else { tagsEl.innerHTML = ''; tagsEl.style.display = 'none'; }

  $('card-title').textContent = r.orig_title || r.title || '(nincs cím)';
  // AI-tartalom: kategória, összefoglaló, AI-címkék
  const aiEl = $('card-ai');
  const aiOk = r.ai_status === 'OK' || (r.db !== 'hr' && (r.note || r.tags));
  if (aiOk && r.note) {
    // v1.2: az AI címkéi a címkék között vannak (felül), itt már nem külön
    aiEl.innerHTML = `<div class="ai-note">${esc(r.note)}</div>`;
    aiEl.style.display = 'block';
  } else if (r.ai_status && String(r.ai_status).startsWith('HIBA')) {
    aiEl.innerHTML = `<div class="ai-err">⚠ Nincs AI-összefoglaló: ${esc(String(r.ai_status).slice(5).trim())}</div>`;
    aiEl.style.display = 'block';
  } else if (r.ai_status && String(r.ai_status).startsWith('KÖTEG')) {
    // v1.7: a kötegelt tartalomírás már elküldte – az eredmény általában 1 órán belül jön
    aiEl.innerHTML = '<div class="ai-wait">📦 Kötegben – az AI-tartalom hamarosan megérkezik</div>';
    aiEl.style.display = 'block';
  } else { aiEl.innerHTML = ''; aiEl.style.display = 'none'; }
  $('card-url').textContent = r.url ? (r.url.length > 140 ? r.url.slice(0, 140) + '…' : r.url) : '';

  // döntés és AI-javaslat
  let th = '';
  if (r.decision) {
    th += `<div class="tri-box">🧠 Döntés: <b>${esc(DEC_LABEL[r.decision] || r.decision)}</b>${r.decided_by && BY_LABEL[r.decided_by] ? ` <span class="by">(${esc(BY_LABEL[r.decided_by])})</span>` : ''}${r.reason ? '\n💬 ' + esc(r.reason) : ''}</div>`;
  }
  if (r.ai_decision) {
    const det = parseAiDetail(r.ai_detail);
    const unsure = r.ai_score != null && Number(r.ai_score) < aiLimit;
    const kv = (det.some(x => x.d === 'olvasni') && det.some(x => x.d === 'torolni')) || /"kv":1/.test(r.ai_detail || '');      // v1.17.1: ⚖️ különvélemény
    th += `<div class="tri-box ai${unsure || kv ? ' unsure' : ''}">` +
      det.map(x => `<div class="ai-row">${sugIcon(x.d)} <b>${esc(x.name)}</b> ${x.s ? `${x.s} – ${SZINT_NEV[x.s]}` : ''}${x.r ? `<div class="ai-why">${esc(x.r)}</div>` : ''}${x.q ? `<div class="ai-why">❓ ${esc(x.q)}</div>` : ''}</div>`).join('') +
      `<div class="ai-row ai-sum">${sugIcon(r.ai_decision)} <b>Közös: ${r.ai_decision === 'torolni' ? 'törölni' : 'olvasni'}</b> ${r.ai_score != null ? `<b class="pct">${szintBol(r.ai_score)} – ${SZINT_NEV[szintBol(r.ai_score)]}</b>` : ''}${kv ? ' <span class="warn">⚖️ különvélemény</span>' : unsure ? ` <span class="warn">⚠ bizonytalan (≤ ${aiSzint}. szint)</span>` : ''}</div>` +
      (r.ai_reason ? `<div class="ai-why">${esc(r.ai_reason)}</div>` : '') + '</div>';
  }
  // v1.8: 🧩 az illő saját szabályok, 🆕 új eset (nincs rá szabály és hasonló indokolt döntés)
  const katD = ['en', 'ai'].includes(r.kat_ki) ? katTab.dontesek().filter(k => String(r.kat || '').includes(`|${k.nev}|`)) : [];      // v1.23
  const illo = illoSzabalyok(ervenyesSzabalyok(triageTab.szabalyok(), r), r.orig_title || r.title, r.custom_tags || r.tags, katTriage(r), r.url);
  let ujEset = false; try { ujEset = JSON.parse(r.ai_detail || '{}').uj === 1; } catch { /* nincs */ }
  if (illo.length || katD.length || ujEset) {
    th += `<div class="card-szab">${[...katD.map(k => `🗂 ${esc(k.nev)} → ${{ kell: '✅ kell', nem: '🗑 nem kell', vegyes: '⚖️ vegyes' }[k.dontes]}`), ...illo.map(x => `🧩 ${esc(x.nev)} → ${esc(CSOPORT_NEV[x.csoport] || x.csoport)}`)].join(' · ')}${ujEset && !illo.length && !katD.length ? '🆕 Új eset – nincs rá szabály és hasonló indokolt döntés: érdemes indokolni' : ''}</div>`;
  }
  $('card-tri').innerHTML = th;

  $('reason-input').value = r.reason || '';
  $('act-prot').classList.toggle('on', !!r.protected);
  $('act-read').classList.toggle('on', r.decision === 'olvasni');
  $('act-save').classList.toggle('on', r.decision === 'menteni');
  $('act-del').classList.toggle('on', r.decision === 'torolni');
  const canAccept = !!r.ai_decision && !r.decision && !(r.ai_decision === 'torolni' && r.protected);
  $('act-ai').style.display = canAccept ? '' : 'none';
  $('act-ai').innerHTML = canAccept ? `✔${r.ai_decision === 'torolni' ? '🗑' : '📖'}` : '✔';
  $('btn-reason').style.display = r.decision ? '' : 'none';
}

// ── navigáció ───────────────────────────────────────────────────────────────────
function reasonUnsaved() {
  const v = $('reason-input').value.trim();
  return !!v && v !== String((cur && cur.reason) || '').trim();
}
function warnReason() { if (reasonUnsaved()) toast('💬 Az indoklás nem mentődött (nem döntöttél)', 2500); }
function goPrev() { if (!allIds.length) return; warnReason(); idx = (idx - 1 + allIds.length) % allIds.length; return renderCard(); }
function goNext() { if (!allIds.length) return; warnReason(); idx = (idx + 1) % allIds.length; return renderCard(); }
let txStart = 0, tyStart = 0;
const cardArea = $('card-area');
cardArea.addEventListener('touchstart', e => { txStart = e.touches[0].clientX; tyStart = e.touches[0].clientY; }, { passive: true });
cardArea.addEventListener('touchend', e => {
  const dx = e.changedTouches[0].clientX - txStart, dy = e.changedTouches[0].clientY - tyStart;
  if (Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > 50) { dx < 0 ? goNext() : goPrev(); }
}, { passive: true });
window.__ckNav = { goPrev, goNext };

// ── rendezés: ⬇/⬆ dátum + véletlen ─────────────────────────────────────────────
function paintSortButtons() {
  const b = $('btn-sort');
  b.textContent = sortMode === 'asc' ? '⬆' : '⬇';
  b.title = sortMode === 'asc' ? 'Dátum szerint: a legrégebbi elöl' : 'Dátum szerint: a legújabb elöl';
  b.className = 'nb' + (sortMode === 'random' ? '' : ' on');
  $('btn-shuffle').className = 'nb' + (sortMode === 'random' ? ' on' : '');
}
$('btn-sort').onclick = () => {
  sortMode = sortMode === 'desc' ? 'asc' : 'desc';
  lsSet('ck_sort', sortMode); paintSortButtons(); loadRecords();
  toast((sortMode === 'desc' ? '⬇ Dátum szerint: a legújabb elöl' : '⬆ Dátum szerint: a legrégebbi elöl') + (viewMode === 'ai' && tflt.who === 'ai' && tflt.pctSort ? ' (a 🧠 listában a % szerinti sorrend az erősebb)' : ''));
};
$('btn-shuffle').onclick = () => { sortMode = 'random'; lsSet('ck_sort', sortMode); paintSortButtons(); loadRecords(); toast('🔀 Összekeverve!'); };

// ── módok ───────────────────────────────────────────────────────────────────────
const modeBtnMap = { ai: 'btn-mode-ai', prot: 'btn-mode-prot', saved: 'btn-mode-saved', read: 'btn-mode-read', del: 'btn-mode-del', all: 'btn-mode-all' };
const modeCls = { ai: 'on-green', prot: 'on-purple', saved: 'on', read: 'on-amber', del: 'on-red', all: 'on' };
function paintAiMode() {
  const on = viewMode === 'ai';
  document.body.classList.toggle('ai-mode', on);
  $('btn-mode-ai').classList.toggle('filt', on && triFiltActive());
}
function setMode(mode, focusId) {
  if (mode !== viewMode) lastAction = null;
  viewMode = mode;
  Object.keys(modeBtnMap).forEach(m => { const b = $(modeBtnMap[m]); b.className = 'nb mb'; if (m === mode) b.classList.add(modeCls[m]); });
  paintAiMode();
  idx = 0; scheduleStats(300); return loadRecords(focusId);
}
Object.entries(modeBtnMap).forEach(([m, id]) => { if (m !== 'ai') $(id).onclick = () => setMode(m); });

// ── rovat szűrő ─────────────────────────────────────────────────────────────────
let rovatRows = [], rovatDraft = new Set(), rovatSortAz = lsGet('ck_rovat_sort') === 'az';
let rovatNezet = 'rovat', katKomb = [];         // v1.21: 📁 rovat | 🗂 kat · katKomb: [[kategóriák], db, új] – egy cikk több kategóriában is lehet
function paintRovatBtn() {
  const b = $('btn-rovat'), n = flt.sel.size + flt.kat.size;
  b.textContent = '📁' + (n ? n : (flt.onlyNew ? '●' : ''));
  b.className = 'nb' + (!fltActive() ? '' : (flt.excl && flt.sel.size) || (flt.katExcl && flt.kat.size) ? ' on-amber' : ' on');
}
function clearRovat() { flt.sel.clear(); flt.excl = false; flt.onlyNew = false; flt.kat.clear(); flt.katExcl = false; paintRovatBtn(); }
function rovatLabel(src) { return src === '' ? (rovatNezet === 'kat' ? '(nincs kategória)' : '(nincs rovat)') : src; }
function renderRovatList() {
  const needle = $('rovat-search').value.trim().toLocaleLowerCase('hu');
  const rows = rovatRows.filter(r => !needle || rovatLabel(r.src).toLocaleLowerCase('hu').includes(needle));
  rows.sort(rovatSortAz ? (a, b) => rovatLabel(a.src).localeCompare(rovatLabel(b.src), 'hu') : (a, b) => b.n - a.n);
  const showNew = viewMode === 'all';
  $('rovat-list').innerHTML = rows.length ? rows.map(r =>
    `<div class="rovat-item${rovatDraft.has(r.src) ? ' on' : ''}" data-r="${esc(r.src)}">` +
      `<span class="rv-box"><input type="checkbox" class="rv-chk"${rovatDraft.has(r.src) ? ' checked' : ''}></span>` +
      `<span class="rv-name">${esc(rovatLabel(r.src))}</span>` +
      `<span class="rovat-count">${fmt(r.n)}${showNew ? ` · 🟢${fmt(r.fresh)}` : ''}</span></div>`).join('')
    : `<div class="rovat-item"><span>${rovatNezet === 'kat' ? 'Nincs ilyen kategória.' : 'Nincs ilyen rovat.'}</span></div>`;
  paintRovatSum();
}
function paintRovatSum() {
  const kat = rovatNezet === 'kat', mi = kat ? 'kategória' : 'rovat';
  const alap = kat ? katKomb.map(([l, n, fresh]) => ({ l, n, fresh })) : rovatRows;
  const picked = kat ? alap.filter(x => x.l.some(k => rovatDraft.has(k))) : rovatRows.filter(r => rovatDraft.has(r.src));
  const tot = alap.reduce((s, r) => s + r.n, 0), totNew = alap.reduce((s, r) => s + r.fresh, 0);
  const sel = picked.reduce((s, r) => s + r.n, 0), selNew = picked.reduce((s, r) => s + r.fresh, 0);
  const excl = $('rovat-excl').checked, onlyNew = $('rovat-new').checked && viewMode === 'all';
  const n = rovatDraft.size;
  const cnt = n ? (excl ? tot - sel : sel) : tot, cntNew = n ? (excl ? totNew - selNew : selNew) : totNew;
  const shown = onlyNew ? cntNew : cnt;
  $('rovat-sum').textContent = (n ? `${n} ${mi} ${excl ? 'kivéve' : 'kijelölve'}` : 'Minden ' + mi) + ` → ${fmt(shown)} cikk` + (viewMode === 'all' && !onlyNew ? ` (ebből új: ${fmt(cntNew)})` : '');
  $('rovat-apply').textContent = n ? `✔ Alkalmaz (${n})` : '✔ Alkalmaz';
  $('rovat-sort-n').className = 'rv-sort' + (rovatSortAz ? '' : ' on');
  $('rovat-sort-az').className = 'rv-sort' + (rovatSortAz ? ' on' : '');
}
$('btn-rovat').onclick = async () => {
  if (!DBS[act].open) { toast('⚠️ Nincs megnyitott adatbázis'); return; }
  $('rovat-new').checked = flt.onlyNew;
  // v1.21: 🗂 kategória vagy 📁 rovat – fájlonként a legutóbb használt nyílik meg
  await rovatMutat(flt.kat.size ? 'kat' : flt.sel.size ? 'rovat' : lsGet('ck_rovat_nezet_' + act, act === 'hr' ? 'rovat' : 'kat'));
};
$('rovat-nezet').addEventListener('click', e => { const b = e.target.closest('[data-rn]'); if (b && b.dataset.rn !== rovatNezet) { lsSet('ck_rovat_nezet_' + act, b.dataset.rn); rovatMutat(b.dataset.rn); } });
let rovatTok = 0;
async function rovatMutat(nezet) {
  const tok = ++rovatTok;
  rovatNezet = nezet;
  const kat = nezet === 'kat';
  document.querySelectorAll('#rovat-nezet [data-rn]').forEach(b => b.classList.toggle('on', b.dataset.rn === nezet));
  $('rovat-nezet-r').textContent = act === 'hr' || DBS[act].regiNelkul ? '📁 Rovat' : '📁 Régi kategória';
  rovatDraft = new Set(kat ? flt.kat : flt.sel);
  $('rovat-excl').checked = kat ? flt.katExcl : flt.excl;
  $('rovat-new-row').style.display = viewMode === 'all' ? '' : 'none';
  $('rovat-title').textContent = kat ? '🗂 Kategória szűrő' : act === 'hr' || DBS[act].regiNelkul ? '📁 Rovat szűrő' : '📁 Régi kategória szűrő';
  $('rovat-search').value = '';
  $('rovat-list').innerHTML = '<div class="rovat-item"><span>Betöltés…</span></div>';
  $('rovat-sum').textContent = '';
  showModal('rovat-modal-overlay');
  try {
    const mw = viewMode === 'ai' ? aiWhere() : { where: [MODE_SQL[viewMode]], params: [] };
    const rows = await q(act, `SELECT COALESCE(${kat ? 'kat' : rovatCol()}, ''), COUNT(*), SUM(CASE WHEN COALESCE(decision, '') = '' THEN 1 ELSE 0 END) FROM bookmarks WHERE ${mw.where.join(' AND ')} GROUP BY 1`, mw.params);
    if (tok !== rovatTok) return;
    if (kat) {
      katKomb = rows.map(([k, n, fresh]) => { const l = katLista(k); return [l.length ? l : [''], n || 0, fresh || 0]; });
      const m = new Map();
      for (const [l, n, fresh] of katKomb) for (const k of l) { const x = m.get(k) || { src: k, n: 0, fresh: 0 }; x.n += n; x.fresh += fresh; m.set(k, x); }
      rovatRows = [...m.values()];
    } else rovatRows = rows.map(([src, n, fresh]) => ({ src: String(src), n: n || 0, fresh: fresh || 0 }));
    renderRovatList();
  } catch (e) { $('rovat-list').innerHTML = `<div class="rovat-item"><span>❌ ${esc(errText(e))}</span></div>`; }
}
async function applyRovat(sel) {
  if (rovatNezet === 'kat') { flt.kat = new Set(sel); flt.katExcl = $('rovat-excl').checked; }
  else { flt.sel = new Set(sel); flt.excl = $('rovat-excl').checked; }
  flt.onlyNew = $('rovat-new').checked;
  closeModal('rovat-modal-overlay');
  paintRovatBtn();
  await loadRecords();
  if (fltActive()) {
    const resz = (jel, l, ki, ures, mi) => (l.length ? `${jel} ${ki ? 'Kivéve: ' : ''}${l.length <= 2 ? l.map(x => x || ures).join(', ') : `${l.length} ${mi}`}` : '');
    const what = [resz('📁', [...flt.sel], flt.excl, '(nincs rovat)', 'rovat'), resz('🗂', [...flt.kat], flt.katExcl, '(nincs kategória)', 'kategória')].filter(Boolean).join(' + ') || '🟢 csak új';
    toast(`${what} – ${fmt(allIds.length)} cikk`, 2500);
  } else toast('📁 Minden rovat', 1800);
}
$('rovat-list').addEventListener('click', e => {
  const it = e.target.closest('.rovat-item'); if (!it || it.dataset.r == null) return;
  const src = it.dataset.r;
  if (e.target.closest('.rv-box')) {
    if (rovatDraft.has(src)) rovatDraft.delete(src); else rovatDraft.add(src);
    const on = rovatDraft.has(src);
    it.classList.toggle('on', on); it.querySelector('.rv-chk').checked = on;
    paintRovatSum();
  } else applyRovat([src]);
});
$('rovat-search').addEventListener('input', renderRovatList);
$('rovat-excl').addEventListener('change', paintRovatSum);
$('rovat-new').addEventListener('change', paintRovatSum);
$('rovat-sort-n').onclick = () => { rovatSortAz = false; lsSet('ck_rovat_sort', 'n'); renderRovatList(); };
$('rovat-sort-az').onclick = () => { rovatSortAz = true; lsSet('ck_rovat_sort', 'az'); renderRovatList(); };
$('rovat-apply').onclick = () => applyRovat(rovatDraft);
$('rovat-clear').onclick = () => { rovatDraft = new Set(); $('rovat-excl').checked = false; $('rovat-new').checked = false; clearRovat(); applyRovat([]); };

// ── ❓ hiányzó adat szűrő ────────────────────────────────────────────────────────
let missSumTok = 0;
function paintMissBtn() {
  const b = $('btn-miss');
  b.className = 'nb' + (!missActive() ? '' : miss.inv && miss.f.size ? ' on-inv' : ' on');
  b.title = miss.inv && miss.f.size ? 'Megvan adat szűrő (fordított ❓)' : 'Hiányzó adat szűrő';
}
function readMissDraft() {
  return { f: new Set(MISS_KEYS.filter(k => $('ms-' + k).checked)), and: $('ms-and').checked,
    inv: $('ms-inv').checked, koteg: $('ms-koteg').checked, fresh: $('ms-fresh').checked };
}
// a feliratok a fordított módhoz igazodnak (Nincs … ↔ Van …)
const MISS_LBL = {
  tags: ['🏷 Nincs címke', '🏷 Van címke'], note: ['🤖 Nincs tartalom (AI jegyzet)', '🤖 Van tartalom (AI jegyzet)'],
  title: ['📰 Nincs cím', '📰 Van cím'], date: ['📅 Nincs dátum', '📅 Van dátum'],
  rovat: ['📁 Nincs ', '📁 Van '],
};
const MISS_SMALL = { title: ['(vagy csak az URL)', '(nem csak az URL)'], date: ['(vagy 1900 / 1970)', '(nem 1900 / 1970)'] };
function paintMissLabels() {
  const v = $('ms-inv').checked ? 1 : 0;
  MISS_KEYS.forEach(k => {
    const l = $('ms-' + k + '-lbl');
    const txt = k === 'rovat' ? MISS_LBL.rovat[v] + (act === 'hr' ? 'rovat' : 'kategória') : MISS_LBL[k][v];
    l.textContent = txt;
    if (MISS_SMALL[k]) { const s = document.createElement('small'); s.style.color = 'var(--txt3)'; s.textContent = ' ' + MISS_SMALL[k][v]; l.appendChild(s); }
  });
  $('ms-or-lbl').textContent = v ? 'Legalább az egyik megvan (VAGY)' : 'Legalább az egyik hiányzik (VAGY)';
  $('ms-and-lbl').textContent = v ? 'Mindegyik megvan (ÉS)' : 'Mindegyik hiányzik (ÉS)';
  $('ms-head').textContent = v ? '❓ Megvan adat szűrő' : '❓ Hiányzó adat szűrő';
  $('ms-info').textContent = v
    ? 'Jelöld be, melyik adat MEGVAN (nem üres) a keresett cikkekben – pl. a kötegből visszajött tartalom ellenőrzéséhez. Az épp kiválasztott módra (✨ 💙 📖 🛡 …) rakódik rá. A törlésre jelölteket nem mutatja (csak a 🗑 módban).'
    : 'Jelöld be, melyik adat hiányzik (üres) a keresett cikkekből. Az épp kiválasztott módra (✨ 💙 📖 🛡 …) rakódik rá. A törlésre jelölteket nem mutatja (csak a 🗑 módban).';
}
async function paintMissSum() {
  const tok = ++missSumTok;
  const d = readMissDraft();
  if (!d.f.size && !d.koteg && !d.fresh) { $('ms-sum').textContent = 'Nincs bejelölve semmi → a szűrő kikapcsol.'; return; }
  const w = baseWhere(true, d);
  try {
    const n = await qVal(act, `SELECT COUNT(*) FROM bookmarks WHERE ${w.where.join(' AND ')}`, w.params);
    if (tok === missSumTok) $('ms-sum').textContent = `Ezzel a szűrővel: ${fmt(n)} cikk (${DB_FILES[act]})` + (fltActive() ? ' – a 📁 szűrővel együtt' : '');
  } catch (e) { if (tok === missSumTok) $('ms-sum').textContent = '❌ ' + errText(e); }
}
$('btn-miss').onclick = () => {
  if (!DBS[act].open) { toast('⚠️ Nincs megnyitott adatbázis'); return; }
  MISS_KEYS.forEach(k => { $('ms-' + k).checked = miss.f.has(k); });
  $('ms-and').checked = miss.and; $('ms-or').checked = !miss.and;
  $('ms-inv').checked = miss.inv; $('ms-koteg').checked = miss.koteg; $('ms-fresh').checked = miss.fresh;
  paintMissLabels();
  $('ms-sum').textContent = '…';
  showModal('miss-modal-overlay');
  paintMissSum();
};
document.querySelectorAll('#miss-modal-overlay input').forEach(i => i.addEventListener('change', paintMissSum));
$('ms-inv').addEventListener('change', paintMissLabels);
async function applyMiss(d) {
  miss.f = d.f; miss.and = d.and; miss.inv = d.inv; miss.koteg = d.koteg; miss.fresh = d.fresh;
  closeModal('miss-modal-overlay'); paintMissBtn();
  lastAction = null; idx = 0;
  await loadRecords();
  toast(missActive() ? `❓ ${miss.inv && miss.f.size ? 'Megvan: ' : ''}${fmt(allIds.length)} cikk` + (miss.fresh ? ' · 🕒 a legfrissebb tartalom elöl' : '') : '❓ Hiányzó adat szűrő kikapcsolva', 2000);
}
$('ms-apply').onclick = () => applyMiss(readMissDraft());
$('ms-clear').onclick = () => applyMiss({ f: new Set(), and: miss.and, inv: miss.inv, koteg: false, fresh: false });

// ── 🧠 Ellenőrzés: belépés + szűrőablak ────────────────────────────────────────
const TRI_DECS = ['menteni', 'olvasni', 'torolni'];
let triSumTok = 0;
function readTriDraft() {
  const who = document.querySelector('input[name="tf-who"]:checked');
  const sug = document.querySelector('input[name="tf-sug"]:checked');
  const rel = document.querySelector('input[name="tf-ai"]:checked');
  let from = parseSzint($('tf-from').value) ?? 1, to = parseSzint($('tf-to').value) ?? 5;
  if (from > to) [from, to] = [to, from];
  return {
    who: who ? who.value : 'ai', sug: sug ? sug.value : 'all', from, to, unsure: $('tf-unsure').checked, pctSort: $('tf-pctsort').checked,
    kv: $('tf-kv').checked ? 'csak' : (tflt.kv === 'nelkul' ? 'nelkul' : 'all'),
    dec: new Set(TRI_DECS.filter(k => $('tf-dec-' + k).checked)), aiRel: rel ? rel.value : 'all', noReason: $('tf-noreason').checked,
  };
}
function paintTriWho() {
  const d = readTriDraft();
  $('tf-ai-part').style.display = d.who === 'ai' ? '' : 'none';
  $('tf-mine-part').style.display = d.who === 'ai' ? 'none' : '';
  $('tf-unsure-lbl').textContent = `⚠ Csak a bizonytalanok (${aiSzint}. szint vagy alatta)`;
}
async function paintTriSum() {
  const tok = ++triSumTok;
  paintTriWho();
  const w = aiWhere(readTriDraft());
  try {
    const n = await qVal(act, `SELECT COUNT(*) FROM bookmarks WHERE ${w.where.join(' AND ')}`, w.params);
    if (tok === triSumTok) $('tf-sum').textContent = `Ezzel a szűrővel: ${fmt(n)} cikk (${DB_FILES[act]})` + (flt.sel.size ? ' – a 📁 rovat-szűrő még szűkít' : '');
  } catch (e) { if (tok === triSumTok) $('tf-sum').textContent = '❌ ' + errText(e); }
}
function openTriFilter() {
  document.querySelectorAll('input[name="tf-who"]').forEach(r => { r.checked = r.value === tflt.who; });
  document.querySelectorAll('input[name="tf-sug"]').forEach(r => { r.checked = r.value === tflt.sug; });
  document.querySelectorAll('input[name="tf-ai"]').forEach(r => { r.checked = r.value === tflt.aiRel; });
  $('tf-from').value = tflt.from; $('tf-to').value = tflt.to;
  $('tf-unsure').checked = tflt.unsure; $('tf-pctsort').checked = tflt.pctSort; $('tf-kv').checked = tflt.kv === 'csak';
  TRI_DECS.forEach(k => { $('tf-dec-' + k).checked = tflt.dec.has(k); });
  $('tf-noreason').checked = tflt.noReason;
  $('tf-sum').textContent = '…';
  showModal('tri-modal-overlay');
  paintTriSum();
}
document.querySelectorAll('#tri-modal-overlay input').forEach(i => { i.addEventListener('change', paintTriSum); i.addEventListener('input', paintTriSum); });
async function applyTriFilter(d) {
  Object.assign(tflt, d);
  closeModal('tri-modal-overlay'); paintAiMode();
  await loadRecords();
  toast(`🧠 ${fmt(allIds.length)} cikk`, 2000);
}
$('tf-apply').onclick = () => applyTriFilter(readTriDraft());
$('tf-clear').onclick = () => applyTriFilter({ who: 'ai', sug: 'all', from: 1, to: 5, unsure: false, kv: 'all', dec: new Set(), aiRel: 'all', noReason: false, pctSort: true });
$('btn-mode-ai').onclick = () => {
  if (!DBS[act].open) { toast('⚠️ Nincs megnyitott adatbázis'); return; }
  if (viewMode !== 'ai') setMode('ai');
  openTriFilter();
};

// ── keresés ─────────────────────────────────────────────────────────────────────
$('search-input').addEventListener('input', () => {
  keresFold = false;
  const q0 = $('search-input').value;
  $('search-clear').style.display = q0 ? 'block' : 'none';
  clearTimeout(searchTimer);
  const t = q0.trim();
  if (t.length === 0 || t.length >= 3) searchTimer = setTimeout(() => loadRecords(), 450);
});
$('search-clear').onclick = () => { keresFold = false; $('search-input').value = ''; $('search-clear').style.display = 'none'; loadRecords(); };
function paintSearchBtn() {
  const names = [['chk-title', 'Cím'], ['chk-tags', 'Címke'], ['chk-source', 'Rovat'], ['chk-domain', 'Domain'], ['chk-date', 'Dátum'], ['chk-url', 'URL'], ['chk-note', 'Jegyzet']];
  const n = names.filter(([id]) => $(id).checked).map(([, t]) => t);
  const label = n.length ? n.join(', ') : 'Cím, Címke';
  $('search-fields-btn').textContent = '🔍 ' + (label.length > 14 ? label.slice(0, 14) + '…' : label) + ' ▾';
}
const SEARCH_CHKS = [...SEARCH_KEYS.map(k => 'chk-' + k), 'chk-word'];
function updateSearchBtn() {
  lsSet('ck_search', SEARCH_CHKS.filter(id => $(id).checked).join(','));
  paintSearchBtn(); if ($('search-input').value.trim().length >= 3) loadRecords();
}
function restoreSearchChecks() {
  const v = lsGet('ck_search', null);
  if (v == null) return;                      // még nincs mentve: a HTML alapja (Cím + Címkék)
  const on = new Set(v.split(',').filter(Boolean));
  SEARCH_CHKS.forEach(id => { $(id).checked = on.has(id); });
}
SEARCH_CHKS.forEach(id => $(id).addEventListener('change', updateSearchBtn));
$('search-fields-btn').onclick = () => showModal('search-modal-overlay');

// ── műveletek: döntés, védelem, indoklás, AI elfogadása, visszavonás ───────────
const currentRec = () => (cur && allIds[idx] === cur.id && cur.db === act ? cur : null);
const snapOf = r => ({ id: r.id, uid: r.uid, db: r.db, decision: r.decision, decided_by: r.decided_by, decided_at: r.decided_at, reason: r.reason, protected: r.protected, updated_at: r.updated_at });

async function saveState(r, upd) {
  const now = tsNow();
  const sets = Object.keys(upd).map(k => `${k} = ?`);
  await run(r.db, `UPDATE bookmarks SET ${sets.join(', ')}, updated_at = ? WHERE id = ?`, [...Object.values(upd), now, r.id]);
  await markChanged(r.db, r.uid);
}

async function doDecide(decision, by = 'en') {
  const r = currentRec(); if (!r || busy) return;
  if (decision === 'torolni' && r.protected) { toast('⚠️ Védett cikk, nem törölhető!'); return; }
  busy = true;
  try {
    const off = r.decision === decision && by === 'en';
    let reason = $('reason-input').value.trim();
    // v1.8: ha nem írtál indoklást, és illik rá egy saját szabály, annak az indoka kerül a cikkhez (🧭 Triage – kapcsolható)
    if (!reason && !off && triageTab.autoIndokBe()) reason = szabalyIndok(ervenyesSzabalyok(triageTab.szabalyok(), r), decision, r.orig_title || r.title, r.custom_tags || r.tags, katTriage(r), r.url);
    lastAction = { type: 'state', snap: snapOf(r) };
    await saveState(r, off ? { decision: '', decided_by: '', decided_at: '', reason } : { decision, decided_by: by, decided_at: tsNow(), reason });
    scheduleStats();
    const labels = { menteni: '💙 Mentésre jelölve', olvasni: '📖 Olvasásra jelölve', torolni: '🗑 Törlésre jelölve' };
    toast((off ? '↩ Visszaállítva' : labels[decision]) + (reason && !off ? ' + indoklás' : ''), 2000);
    if (!off) { $('reason-input').value = ''; idx = (idx + 1) % Math.max(1, allIds.length); }
    await renderCard();
  } catch (e) { toast('❌ ' + errText(e), 4000); }
  finally { busy = false; }
}
async function doAcceptAi() {
  const r = currentRec(); if (!r || !r.ai_decision || r.decision) return;
  await doDecide(r.ai_decision, 'en');                       // egyesével megnézve: a te döntésed
}
async function doProtect() {
  const r = currentRec(); if (!r || busy) return;
  if (!r.protected && r.decision === 'torolni') { toast('⚠️ Törlésre jelölt cikk nem védhető – előbb állítsd vissza', 3500); return; }
  busy = true;
  try {
    lastAction = { type: 'state', snap: snapOf(r) };
    await saveState(r, { protected: r.protected ? 0 : 1 });
    scheduleStats();
    toast(r.protected ? '🛡 Védelem levéve' : '🛡 Védelem beállítva', 2000);
    await renderCard();
  } catch (e) { toast('❌ ' + errText(e), 4000); }
  finally { busy = false; }
}
async function doSaveReason() {
  const r = currentRec(); if (!r || busy) return;
  busy = true;
  try {
    const reason = $('reason-input').value.trim();
    if (reason === String(r.reason || '').trim()) { toast('Az indoklás nem változott', 1500); return; }
    lastAction = { type: 'state', snap: snapOf(r) };
    await saveState(r, { reason });
    toast(reason ? '💾 Indoklás mentve' : '💾 Indoklás törölve', 1800);
    if (viewMode === 'ai' && tflt.who === 'mine' && tflt.noReason && reason) {
      allIds.splice(idx, 1);
      if (!allIds.length) { cur = null; showEmpty(); return; }
      if (idx >= allIds.length) idx = 0;
    } else idx = (idx + 1) % allIds.length;
    await renderCard();
  } catch (e) { toast('❌ ' + errText(e), 4000); }
  finally { busy = false; }
}
async function doUndo() {
  if (!lastAction) { toast('Nincs visszavonható művelet'); return; }
  if (busy) return;
  busy = true;
  const s = lastAction.snap;
  try {
    if (s.db !== act || !DBS[s.db].open) { toast('A visszavonás csak ugyanabban az adatbázisban működik'); return; }
    await run(s.db, 'UPDATE bookmarks SET decision = ?, decided_by = ?, decided_at = ?, reason = ?, protected = ?, updated_at = ? WHERE id = ?',
      [s.decision, s.decided_by, s.decided_at, s.reason, s.protected ? 1 : 0, s.updated_at, s.id]);
    lastAction = null; scheduleStats(); toast('↩ Visszavonva');
    let p = allIds.indexOf(s.id);
    if (p < 0) { allIds.splice(idx, 0, s.id); p = idx; }
    idx = p; await renderCard();
  } catch (e) { toast('❌ ' + errText(e), 4000); }
  finally { busy = false; }
}
// Véletlen dupla érintés ellen: ugyanaz a gomb a végrehajtás után csak btnLockMs elteltével nyomható újra. 0 = ki.
const BTN_LOCK_DEFAULT = 2;
const parseLock = v => { const t = String(v ?? '').trim().replace(',', '.'); if (t === '') return null; const n = Number(t); return Number.isFinite(n) && n >= 0 && n <= 10 ? Math.round(n * 10) / 10 : null; };
let btnLockMs = (parseLock(lsGet('ck_btn_lock', '')) ?? BTN_LOCK_DEFAULT) * 1000;
const lockAt = {};
function guardBtn(id, fn) {
  const el = $(id);
  el.onclick = async () => {
    if (btnLockMs > 0 && Date.now() - (lockAt[id] ?? -1e9) < btnLockMs) return;
    const acts = !busy && !!currentRec();
    try { await fn(); }
    finally {
      if (acts && btnLockMs > 0) {
        lockAt[id] = Date.now(); el.classList.add('cool');
        setTimeout(() => el.classList.remove('cool'), btnLockMs);
      }
    }
  };
}
guardBtn('act-prot', doProtect);
guardBtn('act-read', () => doDecide('olvasni'));
guardBtn('act-save', () => doDecide('menteni'));
guardBtn('act-del', () => doDecide('torolni'));
guardBtn('act-ai', doAcceptAi);
$('btn-reason').onclick = doSaveReason;
$('btn-lock-apply').onclick = () => {
  const v = parseLock($('btn-lock-sec').value);
  if (v == null) { toast('⚠️ 0 és 10 közötti számot írj (másodperc)', 3000); $('btn-lock-sec').value = btnLockMs / 1000; return; }
  btnLockMs = v * 1000; lsSet('ck_btn_lock', String(v)); $('btn-lock-sec').value = v;
  toast(v > 0 ? `🛡 Ugyanaz a gomb ${v} mp után nyomható újra` : '🛡 A védelem ki van kapcsolva');
};
$('btn-undo').onclick = doUndo;

// ── MHTML: offline mentett cikkek ─────────────────────────────────────────────
// A fájlnévben a cikk azonosítója van (…_idHR<uid>_domain.mhtml): a Vivaldi MHTML Mentő ugyanazt adja.
async function findOffline(uids) {
  const ids = [...new Set(uids.map(mhtmlIdOfUid))];
  try {
    const r = await NATIVE.findMhtml({ dir: getPath('mhtml'), ids });
    return (r && r.found) || {};
  } catch { return {}; }
}
let openTok = 0;
async function refreshOpenBtn(r) {
  const t = ++openTok, b = $('act-open');
  b.textContent = '🌐'; b.title = 'Megnyitás a böngészőben'; b.classList.remove('offline');
  $('card-mhtml').style.display = 'none';
  if (!r || !r.uid) return;
  const f = await findOffline([r.uid]);
  if (t !== openTok || !f[mhtmlIdOfUid(r.uid)]) return;
  $('card-mhtml').style.display = '';                 // v1.9: „MHTML” buborék a dátum mellett
  b.textContent = '📄'; b.title = 'Rövid nyomás: offline (MHTML) · hosszú nyomás: web'; b.classList.add('offline');
}
// rövid nyomás: offline fájl (ha van), különben a böngésző · hosszú nyomás: mindig a web
let pressTimer = null, longPressed = false;
$('act-open').addEventListener('pointerdown', () => {
  longPressed = false; clearTimeout(pressTimer);
  pressTimer = setTimeout(async () => {
    longPressed = true;
    const r = currentRec();
    if (r && r.url) { try { await NATIVE.openUrl({ url: r.url }); } catch (e) { toast('❌ ' + errText(e), 4000); } }
  }, 600);
});
['pointerup', 'pointerleave', 'pointercancel'].forEach(ev => $('act-open').addEventListener(ev, () => clearTimeout(pressTimer)));
$('act-open').addEventListener('contextmenu', e => e.preventDefault());
$('act-open').onclick = async () => {
  if (longPressed) { longPressed = false; return; }
  const r = currentRec();
  if (!r || !r.url) { toast('⚠️ Nincs webcím'); return; }
  try {
    const path = (await findOffline([r.uid]))[mhtmlIdOfUid(r.uid)];
    if (path) {
      try { await NATIVE.openFile({ path }); return; }
      catch (e) { toast('⚠️ Az offline fájl nem nyílt meg (' + errText(e) + ') – megnyitom a böngészőben', 4000); }
    }
    await NATIVE.openUrl({ url: r.url });
  } catch (e) { toast('❌ ' + errText(e), 4000); }
};

// ── v1.9: 📝 tartalom és 💾 MHTML a látható cikkhez (fejléc, 2. sor) ───────────
const mhtml = createMhtml({ $, NATIVE, lsGet, lsSet, toast, esc, fmt, errText, getPath, rootDir, mhtmlIdOfUid, findOffline });
// v1.14: 💾 tömeges MHTML-mentés (⚙️ 💾 MHTML fül)
// (ha ez elakadna – pl. hiányzó elem a lapon –, a többi rész ettől még működjön)
let mhtTomeg = { refresh() { $('mt-sum') && ($('mt-sum').textContent = '❌ A tömeges mentés nem indult el – lásd a piros sávot.'); }, paint() {}, fut: () => false };
try {
  mhtTomeg = createMhtmlTomeg({ $, NATIVE, DBS, q, lsGet, lsSet, toast, esc, fmt, errText, getPath, rootDir, mhtml, mhtmlIdOfUid, stamp,
    onKesz: () => refreshOpenBtn(currentRec()) });
} catch (e) {
  setTimeout(() => { throw e; }, 0);           // a piros sávba (index.html) – az app többi része fut tovább
}
// v1.15: 👆 tanító mód (a 🧪 Próba alatt)
let tanito = { nyitva: () => false, bezar() {} };
try {
  tanito = createMhtmlTanito({ $, NATIVE, toast, esc, errText, rootDir, lsGet, onSzabaly: () => mhtml.refresh() });
} catch (e) {
  setTimeout(() => { throw e; }, 0);
}
async function frissitKartya(r) {                        // a cikk újraolvasása – ha még mindig ez látszik
  const n = await getRecord(r.id, r.db);
  if (n && cur && cur.id === r.id && cur.db === r.db) { Object.assign(cur, n); paintCard(cur); }
}
let tartFut = false;
$('tart-btn').onclick = async () => {
  const r = currentRec();
  if (!r) { toast('Nincs cikk a képernyőn'); return; }
  if (!r.url) { toast('⚠️ A cikknek nincs webcíme'); return; }
  if (tartFut) { toast('⏳ Már készül egy tartalom'); return; }
  const van = String(r.note || '').trim() !== '';
  if (van && !confirm('Ennek a cikknek már van tartalma.\n\nÚjraírjam? (A régi összefoglaló helyére az új kerül, a címkék bővülnek.)')) return;
  tartFut = true; $('tart-btn').classList.add('dolgozik');
  toast('📝 Tartalom készül…', 180000);
  try {
    const e = await NATIVE.tartalomEgy({ path: getPath(r.db), id: Number(r.id), felulir: van });
    if (e.ok) { toast(`✅ Tartalom kész${e.kategoria ? ' · ' + e.kategoria : ''}`, 3000); await frissitKartya(r); scheduleStats(0); }
    else toast('❌ ' + (e.hiba || 'hiba'), 7000);
  } catch (e) { toast('❌ ' + errText(e), 7000); }
  finally { tartFut = false; $('tart-btn').classList.remove('dolgozik'); }
};
$('mhtml-btn').onclick = async () => {
  const r = currentRec();
  if (!r) { toast('Nincs cikk a képernyőn'); return; }
  if (!r.url) { toast('⚠️ A cikknek nincs webcíme'); return; }
  if (mhtml.fut()) { toast('⏳ Már fut egy MHTML mentés'); return; }
  const meglevo = (await findOffline([r.uid]))[mhtmlIdOfUid(r.uid)] || null;
  if (meglevo && !confirm('Ehhez a cikkhez már van MHTML.\n\nÚjra mentsem (a régi fájl helyére)?')) return;
  $('mhtml-btn').classList.add('dolgozik');
  try {
    const e = await mhtml.mentCikk(r, { meglevo });
    toast('💾 ' + mhtmlOsszegzes(e), e.ok ? 4000 : 8000);
    if (e.ok && cur && cur.id === r.id && cur.db === r.db) refreshOpenBtn(cur);
  } catch (e) { toast('❌ ' + errText(e), 7000); }
  finally { $('mhtml-btn').classList.remove('dolgozik'); }
};

// ── 📄 MHTML-lista a Vivaldi MHTML Mentőnek ────────────────────────────────────
// minden 💙 menteni, 📖 olvasni és 🔒 védett cikk a hr.db-ből és a bm.db-ből. Sor: azonosító|dátum|cím|webcím
const MHTML_COND = "(decision IN ('menteni', 'olvasni') OR protected = 1) AND COALESCE(url, '') <> ''";
let mhtmlRows = [], mhtmlHave = {};
function mhtmlWanted() { return $('mhtml-only-missing').checked ? mhtmlRows.filter(r => !mhtmlHave[r.id]) : mhtmlRows; }
function paintMhtmlSummary() {
  const miss = mhtmlRows.filter(r => !mhtmlHave[r.id]).length;
  const n = mhtmlWanted().length;
  $('mhtml-summary').innerHTML = `💙📖🛡 cikk összesen (HR + BM): <b>${fmt(mhtmlRows.length)}</b> · offline már megvan: <b>${fmt(mhtmlRows.length - miss)}</b> · még nincs: <b>${fmt(miss)}</b><br>A listába kerül: <b>${fmt(n)}</b> cikk`;
  $('mhtml-list-btn').disabled = !n;
}
async function refreshMhtmlSummary() {
  $('path-mhtml').value = getPath('mhtml');
  const dbs = ['hr', 'bm'].filter(k => DBS[k].open);
  if (!dbs.length) { $('mhtml-summary').textContent = 'Nincs megnyitott adatbázis'; $('mhtml-list-btn').disabled = true; return; }
  $('mhtml-summary').textContent = 'Számolás…';
  try {
    const seen = new Set(); mhtmlRows = [];
    for (const db of dbs) {
      const rows = await q(db, `SELECT uid, url, COALESCE(NULLIF(orig_title, ''), title), COALESCE(NULLIF(pub_date, ''), add_date) FROM bookmarks WHERE ${MHTML_COND} ORDER BY add_date`);
      for (const [uid, url, title, date] of rows) {
        if (seen.has(uid)) continue;
        seen.add(uid); mhtmlRows.push({ url, title: title || '', date: String(date || '').slice(0, 10), id: mhtmlIdOfUid(uid) });
      }
    }
    const r = await NATIVE.findMhtml({ dir: getPath('mhtml'), ids: mhtmlRows.map(x => x.id), refresh: true }).catch(() => null);
    mhtmlHave = (r && r.found) || {};
    paintMhtmlSummary();
    if (r && r.exists === false) $('mhtml-summary').innerHTML += '<br>⚠️ Az MHTML mappa nem létezik – minden cikk „még nincs mentve"-nek számít.';
  } catch (e) { $('mhtml-summary').textContent = '❌ ' + errText(e); }
}
$('mhtml-only-missing').onchange = paintMhtmlSummary;
$('mhtml-path-save-btn').onclick = async () => {
  const v = $('path-mhtml').value.trim().replace(/\/+$/, '');
  if (v && v !== DEFAULT_PATHS.mhtml) lsSet('ck_path_mhtml', v); else lsDel('ck_path_mhtml');
  toast('💾 MHTML mappa mentve'); await refreshMhtmlSummary(); refreshOpenBtn(cur);
};
$('mhtml-list-btn').onclick = async () => {
  const rows = mhtmlWanted();
  if (!rows.length) { toast('Nincs mit kiírni'); return; }
  const clean = t => String(t).replace(/[|\r\n\t]+/g, ' ').replace(/\s+/g, ' ').trim();
  const text = rows.map(r => `${r.id}|${r.date}|${clean(r.title)}|${String(r.url).trim()}`).join('\n') + '\n';
  const path = `${rootDir()}/mhtml_lista_${stamp()}.txt`;
  try {
    await NATIVE.writeText({ path, text });
    const box = $('mhtml-result'); box.style.display = '';
    box.innerHTML = `✅ Kiírva: <b>${fmt(rows.length)}</b> cikk<br><span class="mono">${esc(path)}</span><br>Töltsd be a Vivaldi MHTML Mentő bővítményben.`;
    toast(`📄 Lista kiírva (${fmt(rows.length)} cikk)`, 3500);
  } catch (e) { toast('❌ ' + errText(e), 5000); }
};

// ── 📦 Csere a laptoppal (⚙️ → 🔄 Csere fül) – lásd csere.js ─────────────────────
const csere = createCsere({
  $, NATIVE, DBS, naplo, cereDir, q, qVal, run, exec, inTx, batchAll, getCmap, fmt, esc, errText, toast, tsNow, stamp, sqlStr,
  version: VERSION,
  onChanged: async () => { allTagsCache = null; await loadRecords(); scheduleStats(0); },
});
const refreshCsere = () => csere.refresh();

// ── címkék ──────────────────────────────────────────────────────────────────────
let allTagCounts = new Map();
async function loadAllTags() {
  if (allTagsCache) return allTagsCache;
  if (!allTagsLoading) {
    allTagsLoading = (async () => {
      const cnt = new Map();
      const add = rows => { for (const [t] of rows) { if (!t) continue; for (let tag of String(t).split(',')) { tag = tag.trim(); if (!tag) continue; const k = tag.toLowerCase(); const e = cnt.get(k); if (e) e[1]++; else cnt.set(k, [tag, 1]); } } };
      for (const db of openDbs()) {
        try { add(await q(db, "SELECT custom_tags FROM bookmarks WHERE COALESCE(custom_tags, '') <> ''")); } catch { /* nem végzetes */ }
      }
      allTagCounts = cnt;
      allTagsCache = [...cnt.values()].map(e => e[0]).sort((a, b) => a.localeCompare(b, 'hu'));
      return allTagsCache;
    })().finally(() => { allTagsLoading = null; });
  }
  return allTagsLoading;
}
function rankTags(qs) {
  const exact = [], sStart = [], sCont = [], mStart = [], mCont = [];
  for (const [k, e] of allTagCounts) {
    if (k === qs) { exact.push(e); continue; }
    const single = !/\s/.test(k);
    if (k.startsWith(qs)) (single ? sStart : mStart).push(e);
    else if (k.includes(qs)) (single ? sCont : mCont).push(e);
  }
  const cmp = (a, b) => b[1] - a[1] || a[0].toLowerCase().localeCompare(b[0].toLowerCase(), 'hu');
  for (const g of [sStart, sCont, mStart, mCont]) g.sort(cmp);
  return { exact, hits: [...exact, ...sStart, ...sCont, ...mStart, ...mCont] };
}
const SUG_LIMIT = 40;
let sugTok = 0;
const lastFrag = v => v.slice(v.lastIndexOf(',') + 1).trim();
async function updateTagSuggest() {
  const tok = ++sugTok;
  const box = $('tags-suggest'), info = $('tags-suggest-info');
  const frag = lastFrag($('tags-new-input').value);
  if (frag.length < 3) { box.innerHTML = ''; info.style.display = 'none'; return; }
  info.style.display = ''; if (!allTagsCache) info.textContent = 'Címkék betöltése…';
  try { await loadAllTags(); } catch (e) { info.textContent = '❌ ' + errText(e); return; }
  const cmap = await getCmap().catch(() => null);
  if (tok !== sugTok) return;
  const qs = frag.toLowerCase();
  const { exact, hits } = rankTags(qs);
  const have = new Set($('tags-new-input').value.split(',').slice(0, -1).map(t => t.trim().toLowerCase()));
  const list = hits.map(e => e[0]).filter(t => !have.has(t.toLowerCase()));
  const newForm = normalizeTags(frag, cmap);
  const showNew = newForm && !exact.length && !have.has(newForm.toLowerCase());
  box.innerHTML = list.slice(0, SUG_LIMIT).map(t => `<span class="top-tag" data-tag="${esc(t)}">${esc(t)}</span>`).join('') +
    (showNew ? `<span class="top-tag new-tag" data-new="1" data-tag="${esc(newForm)}">➕ új: ${esc(newForm)}</span>` : '');
  info.textContent = list.length
    ? `${fmt(list.length)} javaslat${list.length > SUG_LIMIT ? ` (az első ${SUG_LIMIT} látszik – írj még be karaktert)` : ''} – koppints a beillesztéshez:`
    : (showNew ? 'Nincs ilyen címke – újként felvehető:' : 'Nincs több javaslat.');
}
$('tags-new-input').addEventListener('input', updateTagSuggest);
$('tags-suggest').addEventListener('click', e => {
  const t = e.target.closest('.top-tag'); if (!t) return;
  const inp = $('tags-new-input');
  const parts = inp.value.split(',').map(x => x.trim());
  parts.pop();
  if (!parts.some(x => x.toLowerCase() === t.dataset.tag.toLowerCase())) parts.push(t.dataset.tag);
  inp.value = parts.filter(Boolean).join(', ') + ', ';
  $('tags-suggest').innerHTML = ''; $('tags-suggest-info').style.display = 'none'; sugTok++;
  inp.focus();
});
$('btn-tag').onclick = () => {
  const r = currentRec(); if (!r) { toast('⚠️ Nincs aktuális cikk'); return; }
  $('tags-article-title').textContent = r.orig_title || r.title || r.url || '';
  $('tags-new-input').value = r.custom_tags || '';
  $('tags-suggest').innerHTML = ''; $('tags-suggest-info').style.display = 'none'; sugTok++;
  showModal('tags-modal-overlay');
  loadAllTags().catch(() => { /* a keresésnél kiderül */ });
};
$('tags-save-btn').onclick = async () => {
  const r = currentRec(); if (!r) return;
  try {
    const val = normalizeTags($('tags-new-input').value, await getCmap());
    await saveState(r, { custom_tags: val });
    r.custom_tags = val; allTagsCache = null;
    closeModal('tags-modal-overlay'); toast(val ? '✅ Címkék mentve' : '✅ Címkék törölve'); paintCard(r);
  } catch (e) { toast('❌ ' + errText(e), 4000); }
};

// ── 📚 BM-be küldés (hr.db → bm.db, v1.4 óta hb.db → bm.db is) ─────────────────
// A 💙 és 📖 cikkek átkerülnek a bm.db-be (a döntésükkel, indoklásukkal, címkéikkel, AI-adataikkal), a forrásból
// pedig eltűnnek (karcsú soruk a naplóba kerül – mod = bm, forras = hr / hb –, az azonosítójuk a „látott” listára).
// A forrás a megjelenített adatbázis: 📰 HR vagy 🏹 HB.
const EXP_COND = "decision IN ('menteni', 'olvasni')";
let expSrc = 'hr', expMode = 'kuld', expAllj = false;
// v1.9: a 📚 gomb lenyíló menü: 📚 küldés · 📝 tartalom + küldés · 💾 MHTML + küldés
const EXP_MENU = [['kuld', '📚 BM-be küldés', 'a 💙 és 📖 cikkek'], ['tartalom', '📝 Tartalom + küldés', 'ahol még nincs tartalom'], ['mhtml', '💾 MHTML + küldés', 'ahol még nincs MHTML']];
function closeExpMenu() { $('exp-menu').classList.remove('show'); $('exp-menu-bg').classList.remove('show'); }
function openExpMenu() {
  const m = $('exp-menu');
  m.innerHTML = EXP_MENU.map(([k, n, i]) => `<button data-exp="${k}"><span class="dm-n">${n}</span><span class="dm-i">${i}</span></button>`).join('');
  m.querySelectorAll('button[data-exp]').forEach(btn => btn.addEventListener('click', () => { closeExpMenu(); openExport(btn.dataset.exp); }));
  const r = $('export-btn').getBoundingClientRect();
  m.classList.add('show'); $('exp-menu-bg').classList.add('show');
  m.style.left = Math.max(8, Math.min(r.left, window.innerWidth - m.offsetWidth - 8)) + 'px';
  m.style.top = (r.bottom + 6) + 'px';
}
$('export-btn').onclick = () => { if ($('exp-menu').classList.contains('show')) closeExpMenu(); else openExpMenu(); };
$('exp-menu-bg').onclick = closeExpMenu;
const EXP_GOMB = { kuld: '📚 Küldés indítása', tartalom: '📝 Tartalom, aztán 📚 küldés', mhtml: '💾 MHTML, aztán 📚 küldés' };
/** A küldés előtt előkészítendő cikkek: 📝 ahol nincs tartalom · 💾 ahol nincs MHTML. */
async function elokeszitendo(mode) {
  const rows = (await q(expSrc, `SELECT id, uid, url, title, orig_title, pub_date, add_date, COALESCE(note, '') FROM bookmarks WHERE ${EXP_COND} AND COALESCE(url, '') <> '' ORDER BY id`))
    .map(([id, uid, url, title, orig_title, pub_date, add_date, note]) => ({ id, uid, url, title: title || '', orig_title: orig_title || '', pub_date: pub_date || '', add_date: add_date || '', note }));
  if (mode === 'tartalom') return rows.filter(r => !String(r.note).trim());
  if (mode === 'mhtml') { const f = await findOffline(rows.map(r => r.uid)); return rows.filter(r => !f[mhtmlIdOfUid(r.uid)]); }
  return [];
}
async function openExport(mode) {
  expMode = mode || 'kuld';
  expSrc = act === 'hb' ? 'hb' : 'hr';
  if (!DBS[expSrc].open || !DBS.bm.open) { toast(`⚠️ A ${DB_FILES[expSrc]} és a bm.db is legyen megnyitva`); return; }
  $('exp-result').style.display = 'none'; $('exp-result').textContent = '';     // az előző küldés eredménye ne maradjon ott
  $('exp-elotte').style.display = 'none'; $('exp-elotte').textContent = ''; $('exp-stop-btn').style.display = 'none';
  $('exp-run-btn').textContent = EXP_GOMB[expMode];
  $('exp-run-btn').disabled = true;
  $('exp-summary').textContent = 'Számolás…';
  $('exp-src').textContent = DB_FILES[expSrc];
  showModal('export-modal-overlay');
  try {
    const rows = await q(expSrc, `SELECT decision, COUNT(*), SUM(protected) FROM bookmarks WHERE ${EXP_COND} GROUP BY decision`);
    const c = { menteni: [0, 0], olvasni: [0, 0] };
    rows.forEach(([d, n, p]) => { c[d] = [n, p || 0]; });
    const n = c.menteni[0] + c.olvasni[0];
    $('exp-summary').innerHTML = `💙 Menteni: <b>${fmt(c.menteni[0])}</b> · 📖 Olvasni: <b>${fmt(c.olvasni[0])}</b>` +
      (c.menteni[1] + c.olvasni[1] ? ` · 🛡 védett: <b>${fmt(c.menteni[1] + c.olvasni[1])}</b>` : '') +
      `<br>Honnan: <b>${esc(DB_FILES[expSrc])}</b> · cél: <span class="mono">${esc(getPath('bm'))}</span>`;
    if (n && expMode !== 'kuld') {
      const k = await elokeszitendo(expMode);
      $('exp-summary').innerHTML += `<br>${expMode === 'tartalom' ? '📝 Előtte tartalom' : '💾 Előtte MHTML'}: <b>${fmt(k.length)}</b> cikkhez (amelyikhez még nincs)`;
    }
    $('exp-run-btn').disabled = !n;
    if (!n) $('exp-summary').innerHTML += '<br>Nincs küldhető cikk (💙 vagy 📖 jelölésű).';
  } catch (e) { $('exp-summary').textContent = '❌ ' + errText(e); }
}
$('exp-stop-btn').onclick = () => { expAllj = true; $('exp-stop-btn').disabled = true; $('exp-stop-btn').textContent = '⏹ Megáll a mostani cikk után…'; };
/** 📝 / 💾 a küldés előtt; hamis: a küldés elmarad (megállítva, vagy a kulcs / a net hibája miatt). */
async function elokeszit(mode) {
  const btn = $('exp-run-btn'), box = $('exp-elotte'), stop = $('exp-stop-btn');
  const rows = await elokeszitendo(mode);
  if (!rows.length) return true;
  if (mode === 'mhtml' && mhtml.fut()) { toast('⏳ Már fut egy MHTML mentés'); return false; }
  btn.disabled = true; expAllj = false;
  stop.disabled = false; stop.textContent = '⏹ Megállítás (a küldés elmarad)'; stop.style.display = '';
  box.style.display = ''; box.className = 'box';
  const hibaLista = h => h.slice(0, 30).map(x => `<br>❌ ${esc(x.domain)} – ${esc(x.hiba)}`).join('') + (h.length > 30 ? `<br>… és még ${fmt(h.length - 30)}` : '');
  try {
    if (mode === 'mhtml') {
      const s = await mhtml.mentTobb(rows, { allj: () => expAllj, halad: (i, n, r, l) => { box.innerHTML = `💾 ${fmt(i + 1)} / ${fmt(n)} · ${esc(domainOf(r.url))}<br>${esc(r.orig_title || r.title)}<br>${esc(l)}`; } });
      box.className = 'box ' + (s.hibas ? 'no' : 'ok');
      box.innerHTML = `💾 MHTML: ✅ <b>${fmt(s.ok)}</b> · ❌ <b>${fmt(s.hibas)}</b>` + (s.ok ? ` · összesen ${(s.bajt / 1048576).toFixed(1).replace('.', ',')} MB · átlag ${Math.round(s.ms / s.ok / 1000)} mp/cikk` : '') + hibaLista(s.hibak);
      if (s.megallt) { box.innerHTML += '<br>⏹ Megállítva – a küldés elmaradt.'; return false; }
      return true;
    }
    let ok = 0; const hibak = [];
    for (let i = 0; i < rows.length; i++) {
      if (expAllj) { box.className = 'box no'; box.innerHTML = `📝 Tartalom: ✅ <b>${fmt(ok)}</b> · ❌ <b>${fmt(hibak.length)}</b>${hibaLista(hibak)}<br>⏹ Megállítva – a küldés elmaradt.`; return false; }
      const r = rows[i];
      box.innerHTML = `📝 ${fmt(i + 1)} / ${fmt(rows.length)} · ${esc(domainOf(r.url))}<br>${esc(r.orig_title || r.title)}`;
      let e;
      try { e = await NATIVE.tartalomEgy({ path: getPath(expSrc), id: Number(r.id), felulir: false }); } catch (x) { e = { ok: false, hiba: errText(x) }; }
      if (e.ok) { ok++; continue; }
      hibak.push({ domain: domainOf(r.url), hiba: e.hiba || 'hiba' });
      if (e.leallo || e.nincsNet) { box.className = 'box no'; box.innerHTML = `❌ ${esc(e.hiba)}<br>A tartalomírás leállt, a küldés elmaradt.`; return false; }
    }
    box.className = 'box ' + (hibak.length ? 'no' : 'ok');
    box.innerHTML = `📝 Tartalom: ✅ <b>${fmt(ok)}</b> · ❌ <b>${fmt(hibak.length)}</b>${hibaLista(hibak)}`;
    scheduleStats(0);
    return true;
  } catch (e) { box.className = 'box no'; box.textContent = '❌ ' + errText(e); return false; }
  finally { stop.style.display = 'none'; btn.disabled = false; }
}
$('exp-run-btn').onclick = async () => {
  const btn = $('exp-run-btn'), out = $('exp-result');
  if (!needNaplo()) return;
  if (expMode !== 'kuld' && !(await elokeszit(expMode))) return;
  btn.disabled = true; out.style.display = 'none';
  try {
    const cols = DATA_COLS;
    const src = expSrc;
    const items = (await q(src, `SELECT ${cols.join(', ')} FROM bookmarks WHERE ${EXP_COND}`)).map(r => { const o = {}; cols.forEach((c, i) => { o[c] = r[i]; }); return o; });
    if (!items.length) { toast('Nincs küldhető cikk'); return; }
    const existing = new Map();
    for (let i = 0; i < items.length; i += 400) {
      const uids = items.slice(i, i + 400).map(x => x.uid);
      const rows = await q('bm', `SELECT uid, id, custom_tags, decision, protected FROM bookmarks WHERE uid IN (${uids.map(() => '?').join(',')})`, uids);
      rows.forEach(([u, id, t, d, p]) => existing.set(u, { id, tags: t || '', decision: d || '', prot: p ? 1 : 0 }));
    }
    const cmap = await getCmap();
    const now = tsNow();
    const ops = []; let ins = 0, upd = 0;
    for (const it of items) {
      const tags = normalizeTags(it.custom_tags || '', cmap);
      const ex = existing.get(it.uid);
      if (ex) {
        const sets = ['protected = MAX(COALESCE(protected, 0), ?)', 'decision = ?', 'decided_by = ?', 'decided_at = ?', 'updated_at = ?'];
        const params = [it.protected ? 1 : 0, it.decision, it.decided_by || 'en', it.decided_at || now, now];
        if (it.reason) { sets.push('reason = ?'); params.push(it.reason); }
        const merged = tags ? unionTags(ex.tags, tags) : ex.tags;
        if (merged !== ex.tags) { sets.push('custom_tags = ?'); params.push(merged); }
        // v1.21: a te (✋) vagy az AI (🤖) kategóriája átmegy; a BM-ben kézzel adottat nem írja felül
        if (['en', 'ai'].includes(it.kat_ki)) { const H = `COALESCE(kat_ki, '') = 'en'`; sets.push(`kat = CASE WHEN ${H} THEN kat ELSE ? END`, `kat_ki = CASE WHEN ${H} THEN kat_ki ELSE ? END`); params.push(it.kat || '', it.kat_ki); }
        if (it.ai_status === 'OK') for (const c of ['category', 'tags', 'note', 'orig_title', 'pub_date', 'ai_status', 'ai_date']) { if (it[c] && !(c === 'category' && DBS.bm.regiNelkul)) { sets.push(`${c} = COALESCE(NULLIF(${c}, ''), ?)`); params.push(it[c]); } }
        params.push(it.uid);
        ops.push({ sql: `UPDATE bookmarks SET ${sets.join(', ')} WHERE uid = ?`, params });
        upd++;
      } else {
        const rec = { ...it };
        rec.custom_tags = tags;
        // HR: a kategória az AI-é (ha van), különben a rovat · HB: a saját kategóriája (az AI-é)
        rec.category = src === 'hb' ? (it.category || it.source || '')
          : (it.ai_status === 'OK' && it.category ? it.category : (it.source || it.category || ''));
        if (DBS.bm.regiNelkul) rec.category = '';            // v1.22: a BM-ben már nincsenek régi kategóriák
        rec.title = it.orig_title || it.title || '';
        rec.domain = it.domain || domainOf(it.url, it.source || '');
        rec.add_date = it.pub_date || it.add_date || dateStr();
        // HB: megmarad a saját BM-állapota (pl. „ÚJ FOGÁS (Bot)”), ahogy a HunterBot is a BM-be írta volna
        rec.status = src === 'hb' && it.status ? it.status : BM_STATUS;
        rec.origin = it.origin || src; rec.updated_at = now; rec.sent_at = '';
        ops.push({ sql: `INSERT INTO bookmarks (${cols.join(', ')}) VALUES (${cols.map(() => '?').join(', ')})`, params: cols.map(c => (rec[c] == null ? (c === 'ai_score' ? null : '') : rec[c])) });
        ins++;
      }
    }
    await inTx('bm', () => batchAll('bm', ops));
    // a bm.db-ben már „látott” (régen törölt) azonosító ne akadályozza: most újra a gyűjtemény része
    await batchAll('bm', items.map(x => ({ sql: 'DELETE FROM latott WHERE uid = ?', params: [x.uid] })));
    const k = await removeRows(src, EXP_COND, [], 'bm');
    lastAction = null; allTagsCache = null;
    out.className = 'box ok'; out.style.display = '';
    out.innerHTML = `✅ Kész!<br>Új cikk a bm.db-ben: <b>${fmt(ins)}</b><br>Már megvolt, frissítve: <b>${fmt(upd)}</b><br>A ${esc(DB_FILES[src])}-ből eltávolítva: <b>${fmt(k)}</b> (a döntésük a naplóba került)`;
    toast(`📚 ${fmt(ins + upd)} cikk a BM-ben`, 3500);
    await loadRecords(); scheduleStats(0);
  } catch (e) {
    out.className = 'box no'; out.style.display = ''; out.textContent = '❌ ' + errText(e);
  } finally { btn.disabled = false; }
};

// ── megosztás fogadása (böngésző → Megosztás → Cikkek) ──────────────────────────
function parseShared(d) {
  const text = String(d.text || '');
  const m = text.match(/https?:\/\/[^\s<>"']+/i);
  if (!m) return null;
  const url = m[0].replace(/[).,;]+$/, '');
  let title = String(d.subject || '').trim();
  if (!title) title = text.replace(m[0], '').replace(/\s+/g, ' ').trim();
  return { url, title };
}
// a rovat kitalálása: ugyanazon domainű meglévő cikk rovata / kategóriája (indexelt URL-tartomány-lekérdezés)
async function guessSource(url, db) {
  let host = '';
  try { host = new URL(url).hostname.toLowerCase().replace(/^www\./, ''); } catch { return ''; }
  for (const h of [host, 'www.' + host]) {
    for (const proto of ['https', 'http']) {
      try {
        const rows = await q(db, `SELECT ${rovatCol(db)} FROM bookmarks WHERE url >= ? AND url < ? AND COALESCE(${rovatCol(db)}, '') <> '' LIMIT 1`, [`${proto}://${h}/`, `${proto}://${h}0`]);
        if (rows.length && rows[0][0]) return rows[0][0];
      } catch { /* nem végzetes */ }
    }
  }
  return '';
}
// v1.20.2: ha a cikk már megvan, a döntés / védelem / indoklás a MEGLÉVŐ cikkre kerül (nem jön létre második példány)
let shareDup = null, shareChecking = false, shareKitoltve = '';
const shareDb = () => $('share-db').value;
function paintShare() {
  const m = !!shareDup;
  $('share-cim').textContent = m ? '📌 Meglévő cikk – döntés' : '➕ Cikk hozzáadása';
  $('share-uj').style.display = m ? 'none' : '';
  $('share-del-row').style.display = m ? '' : 'none';
  $('share-open-btn').style.display = m ? '' : 'none';
  if (!m && $('share-del').checked) $('share-marked').checked = true;       // új cikket törölni nincs értelme
  $('share-save-btn').textContent = m ? '💾 Döntés mentése a meglévő cikkre' : `💾 Hozzáadás: ${DB_FILES[shareDb()]}`;
}
async function checkShareDup() {
  const url = $('share-url').value.trim();
  const box = $('share-dup'), btn = $('share-save-btn');
  box.style.display = 'none'; shareDup = null;
  if (!/^https?:\/\//i.test(url)) { btn.disabled = false; paintShare(); return; }
  shareChecking = true; btn.disabled = true;
  const my = url, db = shareDb();
  const elavult = () => $('share-url').value.trim() !== my || shareDb() !== db;
  try {
    const uid = makeUid(url);
    const rows = await q(db, "SELECT id, COALESCE(NULLIF(orig_title, ''), title, '') FROM bookmarks WHERE uid = ?", [uid]);
    const rec = rows.length ? await getRecord(rows[0][0], db) : null;
    if (elavult()) return;
    if (rec) {
      shareDup = rec;
      box.className = 'box';
      box.textContent = `📌 Már megvan a ${DB_FILES[db]}-ben:\n${String(rows[0][1]).slice(0, 160)}\n`
        + `Most: ${DEC_LABEL[rec.decision] || (rec.decision ? rec.decision : 'még eldöntetlen')}${rec.protected ? ' · 🛡 védett' : ''}`;
      box.style.display = '';
      if (shareKitoltve !== db + uid) {                                      // a mostani állapot az űrlapba (egyszer)
        shareKitoltve = db + uid;
        const m = { menteni: 'share-marked', olvasni: 'share-reading', torolni: 'share-del' }[rec.decision];
        if (m) $(m).checked = true;
        if (rec.protected) $('share-prot').checked = true;
        if (!$('share-reason').value.trim()) $('share-reason').value = rec.reason || '';
      }
    } else {
      const other = openDbs().filter(k => k !== db);
      for (const k of other) {
        const r2 = await q(k, 'SELECT title FROM bookmarks WHERE uid = ?', [uid]).catch(() => []);
        if (elavult()) return;
        if (r2.length) { box.className = 'box'; box.textContent = `ℹ️ A ${DB_FILES[k]}-ben már megvan: ${String(r2[0][0] || '').slice(0, 80)}\nHa azon döntenél, fent válaszd ki a ${DB_FILES[k]}-t.`; box.style.display = ''; break; }
      }
      const gone = await qVal(db, 'SELECT deleted_at FROM latott WHERE uid = ?', [uid]).catch(() => null);
      if (elavult()) return;
      if (gone != null && box.style.display === 'none') {
        box.className = 'box'; box.textContent = `ℹ️ Ezt a cikket korábban (${gone || '?'}) véglegesen törölted. Hozzáadhatod, ha mégis kell.`; box.style.display = '';
      }
    }
  } catch { /* nem végzetes: az ellenőrzés nélkül is menthető */ }
  finally { if (!elavult()) { shareChecking = false; btn.disabled = false; paintShare(); } }
}
/** A döntés, a védelem és az indoklás mentése a meglévő cikkre – a helyed a listában marad, ↩-vel visszavonható. */
async function shareMeglevo() {
  const r = shareDup, prot = $('share-prot').checked ? 1 : 0, reason = $('share-reason').value.trim();
  const decision = $('share-del').checked ? 'torolni' : $('share-reading').checked ? 'olvasni' : 'menteni';
  if (decision === 'torolni' && prot) { toast('⚠️ Védett cikk nem törölhető – vedd le a 🛡 jelölést', 3500); return; }
  if (busy) return;
  busy = true;
  try {
    const upd = { protected: prot, reason };
    if (r.decision !== decision || r.decided_by !== 'en') Object.assign(upd, { decision, decided_by: 'en', decided_at: tsNow() });
    await saveState(r, upd);
    if (r.db === act) lastAction = { type: 'state', snap: snapOf(r) };
    closeModal('share-modal-overlay');
    toast(`✅ Mentve a meglévő cikkre: ${DEC_LABEL[decision]}${prot ? ' · 🛡' : ''}`, 3000);
    scheduleStats(0);
    await frissitKartya(r);
  } catch (e) { toast('❌ ' + errText(e), 5000); }
  finally { busy = false; }
}
async function shareMutat(db, id) {
  scheduleStats(0); clearRovat();
  $('search-input').value = ''; $('search-clear').style.display = 'none';
  if (db !== act) { act = db; lsSet('ck_act', act); paintDbSwitch(); }
  await setMode('all', id);
}
$('share-open-btn').onclick = async () => {
  const r = shareDup; if (!r) return;
  closeModal('share-modal-overlay');
  try { await shareMutat(r.db, r.id); } catch (e) { toast('❌ ' + errText(e), 4000); }
};
let shareUrlTimer = null;
$('share-url').addEventListener('input', () => { clearTimeout(shareUrlTimer); shareUrlTimer = setTimeout(checkShareDup, 400); });
$('share-db').addEventListener('change', async () => {
  await checkShareDup();
  const g = await guessSource($('share-url').value.trim(), shareDb()).catch(() => '');
  if (g) $('share-source').value = g;
});
async function handleShared(d) {
  if (!d || !d.text) return;
  if (!openDbs().length) { pendingShare = d; toast('A megosztott linket az adatbázis megnyitása után adom hozzá', 3500); return; }
  const p = parseShared(d);
  if (!p) { toast('⚠️ A megosztott szövegben nincs webcím', 3500); return; }
  const sel = $('share-db');
  sel.innerHTML = openDbs().map(k => `<option value="${k}">${DB_NAMES[k]} – ${DB_FILES[k]}</option>`).join('');
  sel.value = DBS.hr.open ? 'hr' : act;
  // v1.20.2: ha a cikk csak egy másik megnyitott fájlban van meg (pl. hb.db), azt ajánlja fel
  try {
    const uid = makeUid(p.url), sorrend = [sel.value, ...openDbs().filter(k => k !== sel.value)];
    for (const k of sorrend) if (await qVal(k, 'SELECT COUNT(*) FROM bookmarks WHERE uid = ?', [uid])) { sel.value = k; break; }
  } catch { /* marad az alap */ }
  $('share-url').value = p.url; $('share-title').value = p.title; $('share-reason').value = '';
  $('share-source').value = NO_SOURCE; $('share-marked').checked = true; $('share-reading').checked = false; $('share-prot').checked = false;
  $('share-dup').style.display = 'none'; shareDup = null; shareKitoltve = ''; paintShare();
  showModal('share-modal-overlay');
  await checkShareDup();
  try {
    const g = await guessSource(p.url, shareDb());
    if (g && $('share-source').value === NO_SOURCE) $('share-source').value = g;
  } catch { /* nem végzetes */ }
}
$('share-save-btn').onclick = async () => {
  const url = $('share-url').value.trim(); const title = $('share-title').value.trim();
  const db = shareDb();
  if (!/^https?:\/\//i.test(url)) { toast('⚠️ Érvénytelen webcím'); return; }
  if (shareChecking) { toast('Ellenőrzés folyamatban…'); return; }
  if (shareDup) { await shareMeglevo(); return; }
  if (!title) { toast('⚠️ A cím nem lehet üres'); return; }
  if (!DBS[db] || !DBS[db].open) { toast('⚠️ Az adatbázis nincs megnyitva'); return; }
  const decision = $('share-reading').checked ? 'olvasni' : 'menteni';
  const prot = $('share-prot').checked ? 1 : 0;
  const rov = $('share-source').value.trim() || NO_SOURCE;
  const reason = $('share-reason').value.trim();
  const d = new Date(), date = `${dateStr(d)} ${pad(d.getHours())}:${pad(d.getMinutes())}`, now = tsNow(d);
  const uid = makeUid(url);
  try {
    const again = await qVal(db, 'SELECT COUNT(*) FROM bookmarks WHERE uid = ?', [uid]);
    if (again) { await checkShareDup(); toast('📌 Ez a cikk időközben bekerült – a döntés rá menthető', 3000); return; }
    const rec = { uid, url, title, domain: domainOf(url), add_date: date, origin: 'share', status: db === 'hr' ? '' : 'Megosztás (telefon)',
      decision, decided_by: 'en', decided_at: now, reason, protected: prot, updated_at: now };
    if (db === 'hr' || DBS[db].regiNelkul) rec.source = rov; else rec.category = rov;
    Object.assign(rec, await katTab.egy(rec));          // v1.21: 🗂 kategória a kulcsszavak alapján
    const cols = Object.keys(rec);
    await run(db, `INSERT INTO bookmarks (${cols.join(', ')}) VALUES (${cols.map(() => '?').join(', ')})`, cols.map(c => rec[c]));
    await run(db, 'DELETE FROM latott WHERE uid = ?', [uid]);
    await markChanged(db, uid);
    const row = await qVal(db, 'SELECT id FROM bookmarks WHERE uid = ?', [uid]);
    closeModal('share-modal-overlay');
    toast(`✅ Hozzáadva (${decision === 'olvasni' ? '📖' : '💙'}) – ${DB_FILES[db]}`, 3000);
    lastAction = null; allTagsCache = null;
    await shareMutat(db, row);
  } catch (e) { toast('❌ ' + errText(e), 5000); }
};
window.__ckShare = handleShared;
window.__ckUtil = { makeUid };
try { NATIVE.addListener('shared', handleShared); } catch { /* böngészőben nincs */ }

// ── összevonás másik ugyanilyen fájllal + duplikációk ───────────────────────────
const DEFAULT_MERGE_DIR = '/storage/emulated/0/Norbi/Osszevonas';
const common = { $, NATIVE, toast, fmt, esc, errText, showModal, lsGet, lsSet, lsDel, pad, getCmap, findCmap, naplo,
  activeDb: () => act, activeKind: () => DBS[act].kind || act, activePath: () => getPath(act), activeFileName: () => getPath(act).replace(/^.*\//, '') };
const mergeUi = createMerge({
  ...common, defaultDir: DEFAULT_MERGE_DIR, mergeDir: () => lsGet('ck_path_merge', '') || DEFAULT_MERGE_DIR,
  onDone: async () => { allTagsCache = null; allTagsLoading = null; cmapCache = null; lastAction = null; await loadRecords(); scheduleStats(0); refreshSettingsCounts(); },
});
$('merge-open-btn').onclick = () => { if (!DBS[act].open) { toast('⚠️ Nincs megnyitott adatbázis'); return; } mergeUi.open(); };
const dupesUi = createDupes(common);
$('dup-open-btn').onclick = () => { if (!DBS[act].open) { toast('⚠️ Nincs megnyitott adatbázis'); return; } dupesUi.open(); };
$('dup-modal-overlay').addEventListener('click', () => { /* a bezárás után frissít */ });
const dupClose = $('dup-modal-overlay').querySelector('[data-close]');
dupClose.addEventListener('click', async () => { if (dupesUi.isDirty()) { dupesUi.clean(); lastAction = null; await loadRecords(); scheduleStats(0); } });

// ── ⚙️ fülek + 📓 Napló fül ────────────────────────────────────────────────────────
const naploTab = createNaploTab({
  $, NATIVE, DBS, DB_FILES, naplo, fmt, esc, errText, toast, getPath, backupDb,
  onChanged: async () => { lastAction = null; allTagsCache = null; await loadRecords(); scheduleStats(0); },
  onSizes: () => paintDbSwitch(),
});
const setTabs = createSettingsTabs({ $, lsGet, lsSet, onShow: refreshTab });

// ── 🗂 kategóriák (⚙️ 🗂 fül + a kártya választója) – lásd kategoria-ful.js és android-extra/Kategoria.java ──
const katTab = createKategoriaTab({
  szabalyValtozott: () => triageTab.szabalyBetolt(),      // v1.23: az átvett szabályok
  $, NATIVE, toast, fmt, esc, errText, getPath, openDbs, act: () => act, DB_FILES, DB_NAMES, alap: ALAP_KATEGORIAK, showModal, closeModal, lsGet, lsSet,
  // v1.22: 🧹 a régi kategóriák törlése (mentés nélkül nem indul)
  regiVan: db => !DBS[db].regiNelkul,
  regiTorol: async db => {
    // külön néven, hogy a napi mentések ritkítása (a legutóbbi 2 marad) ne törölje
    await NATIVE.copyFile({ src: getPath(db), dst: `${mentesDir()}/${db}_regi_kategoriakkal_${stamp()}.db` });
    const r = await NATIVE.kategoriaRegiTorol({ path: getPath(db) });
    await run(db, "INSERT OR REPLACE INTO meta (k, v) VALUES ('ck_regi_kat_torolve', ?)", [`${tsNow()} · ${r.db} cikk`]);
    DBS[db].regiNelkul = true;
    if (db === act && flt.sel.size) { flt.sel.clear(); paintRovatBtn(); await loadRecords(); }
    return r.db;
  },
  isTabVisible: () => $('settings-modal-overlay').classList.contains('show') && setTabs.current() === 'kat',
  onValtozas: () => { const r = currentRec(); if (r) frissitKartya(r); },
  ment: async (r, k) => { await saveState(r, k); await frissitKartya(r); },
  // egy kategória cikkei a főoldalon ('' = nincs kategória)
  mutat: async (db, kat) => {
    closeModal('settings-modal-overlay');
    if (db !== act) { lastAction = null; act = db; lsSet('ck_act', act); paintDbSwitch(); }
    clearRovat(); flt.kat = new Set([kat]); paintRovatBtn();
    keresFold = false; $('search-input').value = ''; $('search-clear').style.display = 'none';
    await setMode('all');
    toast(`🗂 ${kat || 'Nincs kategória'} – ${fmt(allIds.length)} cikk`, 2500);
  },
});
const szamlazas = createSzamlazas({ $, NATIVE, toast, esc, errText, getPath });      // v1.22.1: 💳 egyenleg-linkek (⚙️ 🧠)
$('card-kat').onclick = () => katTab.valaszto(currentRec());

// ── 📡 Hír-Radar gyűjtés (⚙️ 📡 Gyűjtés fül) – lásd gyujto-ful.js és android-extra/Gyujto*.java ──
const gyujtoTab = createGyujtoTab({
  $, NATIVE, toast, fmt, esc, errText, lsGet, lsSet, lsDel, getPath, defaultFeedsPath: DEFAULT_PATHS.feeds, alapFeeds: ALAP_FEEDS,
  isTabVisible: () => $('settings-modal-overlay').classList.contains('show') && setTabs.current() === 'gyujtes',
  openTab: tab => { showSettings().then(() => setTabs.show(tab)); },
  // új cikkek jöttek (a háttérben): a számok frissülnek; HR nézetben a lista is (a látott cikk marad)
  onUjCikkek: () => {
    scheduleStats(0);
    if (act === 'hr' && DBS.hr.open && !modalStack.length) loadRecords(cur ? cur.id : undefined);
  },
});

// ── 📝 Tartalomírás (⚙️ 📝 Tartalom fül) – lásd tartalom-ful.js és android-extra/Tartalom*.java ──
// v1.8: 🧭 Triage (profil, AI-javaslatok, ❓ kérdések, 🧩 saját szabályok) – lásd triage-ful.js
// v1.19: 🔄 modellek lekérdezése (a 📝 Tartalom és a 🧭 Triage fülön)
const modellLista = createModellLista({ $, NATIVE, toast, esc, errText, lsGet, lsSet, showModal, closeModal });
const triageTab = createTriageTab({
  $, NATIVE, toast, fmt, esc, errText, lsGet, lsSet, getPath, q, run, modellValaszto: modellLista.valaszt,
  isDbOpen: db => (db === 'naplo' ? naplo.isOpen() : !!(DBS[db] && DBS[db].open)), dbFile: db => DB_FILES[db] || db,
  isTabVisible: () => $('settings-modal-overlay').classList.contains('show') && ['triage', 'aibe'].includes(setTabs.current()),
  openTab: tab => { showSettings().then(() => setTabs.show(tab)); },
  // a szabályok vagy a döntések változtak: a látott kártya és a számok frissülnek
  onValtozas: csakKartya => { if (currentRec()) renderCard(); if (!csakKartya) scheduleStats(0); },
  aiLimit: () => aiLimit,
  // v1.23: a kategóriák döntései, és az 🤖 AI fül számai futás közben (legfeljebb 5 másodpercenként)
  katDontesek: () => katTab.dontesek(), katBetolt: () => katTab.betolt(),
  onFut: () => {
    if (!$('settings-modal-overlay').classList.contains('show') || setTabs.current() !== 'ai') return;
    paintBulkFut();
    if (Date.now() - bulkFrissult < 5000 || $('szp-overlay').classList.contains('show')) return;
    bulkFrissult = Date.now(); refreshBulk('del'); refreshBulk('read');
  },
  act: () => act,
  naploNyitva: () => naplo.isOpen(),
  // v1.17: 🗑 a kijelölt szabályok kivétel-szó nélküli cikkeinek tömeges törlése – biztonsági mentés, majd adagonként:
  // „törölni” (a szabály nevével, decided_by = szabaly – így a profilt nem befolyásolja) → napló → törlés
  tomegesTorles: async (db, ids, ok, onProg) => {
    if (!needNaplo()) throw new Error('A napló nincs megnyitva');
    try { await backupDb(db, true); } catch (e) { if (!confirm(`A biztonsági mentés nem sikerült (${errText(e)}).\nFolytatod mentés nélkül?`)) throw new Error('Megszakítva (nincs biztonsági mentés)'); }
    let k = 0;
    const ADAG = 500;
    for (let i = 0; i < ids.length; i += ADAG) {
      const lista = ids.slice(i, i + ADAG).map(Number).filter(Number.isFinite).join(',');
      if (!lista) continue;
      const t = tsNow();
      await run(db, `UPDATE bookmarks SET decision = 'torolni', decided_by = 'szabaly', decided_at = ?, reason = ?, updated_at = ? WHERE id IN (${lista}) AND COALESCE(decision, '') = '' AND COALESCE(protected, 0) <> 1`, [t, ok, t]);
      k += await removeRows(db, `id IN (${lista}) AND decision = 'torolni' AND decided_by = 'szabaly' AND COALESCE(protected, 0) <> 1`);
      if (onProg) onProg(Math.min(i + ADAG, ids.length), ids.length);
    }
    lastAction = null;
    if (db === act) await loadRecords();
    scheduleStats(0); refreshSettingsCounts();
    return k;
  },
  // v1.16: 🧩 👁 Megnézem – a főoldalon a szabály kulcsszavai (VAGY), ékezetfüggetlenül, a címben, címkében, rovatban, webcímben
  szabalyMutat: async (db, kulcsszavak, nev) => {
    ['chk-title', 'chk-tags', 'chk-source', 'chk-url'].forEach(id => { $(id).checked = true; });
    ['chk-domain', 'chk-date', 'chk-note', 'chk-word'].forEach(id => { $(id).checked = false; });
    lsSet('ck_search', SEARCH_CHKS.filter(id => $(id).checked).join(',')); paintSearchBtn();
    $('search-input').value = kulcsszavak.join(', '); $('search-clear').style.display = 'block';
    keresFold = true;
    while (modalStack.length) closeModal(modalStack[modalStack.length - 1]);
    if (db !== act && DBS[db] && DBS[db].open) { act = db; lsSet('ck_act', act); paintDbSwitch(); clearRovat(); }
    await setMode('all');
    toast(`🧩 ${nev}: ${fmt(allIds.length)} eldöntetlen cikk (${DB_FILES[act] || act}) – ékezettől függetlenül`, 3500);
  },
});
$('btn-pelda').onclick = () => { const r = currentRec(); if (r) triageTab.peldaKartyarol(r); };

const tartalomTab = createTartalomTab({
  $, NATIVE, toast, fmt, esc, errText, lsGet, lsSet, getPath, q, run, modellValaszto: modellLista.valaszt,
  isDbOpen: db => !!(DBS[db] && DBS[db].open), dbFile: db => DB_FILES[db] || db,
  isTabVisible: () => $('settings-modal-overlay').classList.contains('show') && setTabs.current() === 'tartalom',
  openTab: tab => { showSettings().then(() => setTabs.show(tab)); },
  // a háttérben kész cikkek: a számok frissülnek (a látott cikk nem ugrik el)
  onKesz: () => { scheduleStats(0); },
});

// ── indulás ─────────────────────────────────────────────────────────────────────
(async () => {
  if (lsGet('ck_theme') === 'light') { document.body.classList.add('light'); $('theme-btn').textContent = '☀️'; }
  if (lsGet('ck_rows_visible') === '0') rowsVisible = false;
  const s = lsGet('ck_sort'); if (s === 'desc' || s === 'asc' || s === 'random') sortMode = s;
  const a = lsGet('ck_act'); if (DBS[a]) act = a;
  applyRows();
  applyColors(getStoredColors());
  paintSortButtons();
  paintRovatBtn();
  paintMissBtn();
  restoreSearchChecks();
  paintSearchBtn();
  showEmpty();
  const d = await NATIVE.getShared().catch(() => null);
  if (d && d.text) pendingShare = d;
  const ok = await openAll(true);
  gyujtoTab.szinkron(false);                 // a háttér-gyűjtő beállításai és időzítése (ha be van kapcsolva)
  tartalomTab.frissitAllapot();              // 📝 ha épp fut a tartalomírás, a statisztika-sorban látszik
  if (!ok) await showSettings();
  else if (pendingShare) { const sh = pendingShare; pendingShare = null; handleShared(sh); }
})();
