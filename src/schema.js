// Cikkek – a közös adatbázis-felépítés (1. sémaverzió). A laptopos cikkek_schema.py mása (+ v1.21: kat, kat_ki):
// ugyanaz a tábla, ugyanaz az URL-normalizálás és ugyanaz a cikk-azonosító (uid).

export const SCHEMA_VERSION = 1;

export const COLUMNS = [
  ['id', 'INTEGER PRIMARY KEY AUTOINCREMENT'],
  ['uid', 'TEXT NOT NULL UNIQUE'],
  ['url', "TEXT DEFAULT ''"],
  ['title', "TEXT DEFAULT ''"],
  ['domain', "TEXT DEFAULT ''"],
  ['category', "TEXT DEFAULT ''"],
  ['tags', "TEXT DEFAULT ''"],
  ['custom_tags', "TEXT DEFAULT ''"],
  ['note', "TEXT DEFAULT ''"],
  ['add_date', "TEXT DEFAULT ''"],
  ['local_path', "TEXT DEFAULT ''"],
  ['origin', "TEXT DEFAULT ''"],
  ['status', "TEXT DEFAULT ''"],
  ['source', "TEXT DEFAULT ''"],
  ['orig_title', "TEXT DEFAULT ''"],
  ['pub_date', "TEXT DEFAULT ''"],
  ['ai_status', "TEXT DEFAULT ''"],
  ['ai_date', "TEXT DEFAULT ''"],
  ['decision', "TEXT DEFAULT ''"],
  ['protected', 'INTEGER DEFAULT 0'],
  ['decided_by', "TEXT DEFAULT ''"],
  ['decided_at', "TEXT DEFAULT ''"],
  ['reason', "TEXT DEFAULT ''"],
  ['ai_decision', "TEXT DEFAULT ''"],
  ['ai_score', 'INTEGER'],
  ['ai_reason', "TEXT DEFAULT ''"],
  ['ai_detail', "TEXT DEFAULT ''"],
  ['sent_at', "TEXT DEFAULT ''"],
  ['updated_at', "TEXT DEFAULT ''"],
  ['kat', "TEXT DEFAULT ''"],             // v1.21: 🗂 kategóriák: „|Történelem|Régészet|” (legfeljebb 3)
  ['kat_ki', "TEXT DEFAULT ''"],          // v1.21: ki adta: en | ai | szo | - | '' (lásd kategoria-ful.js)
];
// v1.22: a Triage által látott kategória – a te (✋) / az AI (🤖) kategóriája, ha van, különben a régi szöveges
// (a kulcsszavas nem számít bele: téves is lehet, és a 🗑 szabályok is erre illeszkednek) – mint Kategoria.triageSql
export const KAT_TRIAGE_SQL = "CASE WHEN COALESCE(kat_ki, '') IN ('en', 'ai') AND COALESCE(kat, '') <> '' THEN REPLACE(TRIM(kat, '|'), '|', ', ') ELSE COALESCE(category, '') END";
export const katTriage = r => (['en', 'ai'].includes(r.kat_ki) && r.kat ? r.kat.split('|').filter(Boolean).join(', ') : r.category || '');
export const COLS = COLUMNS.map(c => c[0]);
export const DATA_COLS = COLS.filter(c => c !== 'id');

const tableSql = (schema, table) => `CREATE TABLE IF NOT EXISTS ${schema}.${table} (\n  ` +
  COLUMNS.map(([c, t]) => `${c} ${t}`).join(',\n  ') + '\n)';

/** A közös táblák (a megadott sémában: main vagy egy ATTACH-olt fájl). */
export function schemaSql(schema = 'main') {
  return [
    tableSql(schema, 'bookmarks'),
    `CREATE INDEX IF NOT EXISTS ${schema}.idx_url ON bookmarks(url)`,
    `CREATE INDEX IF NOT EXISTS ${schema}.idx_decision ON bookmarks(decision)`,
    `CREATE INDEX IF NOT EXISTS ${schema}.idx_add_date ON bookmarks(add_date)`,
    `CREATE INDEX IF NOT EXISTS ${schema}.idx_ai_status ON bookmarks(ai_status)`,
    `CREATE TABLE IF NOT EXISTS ${schema}.latott (uid TEXT PRIMARY KEY, url TEXT DEFAULT '', deleted_at TEXT DEFAULT '')`,
    `CREATE TABLE IF NOT EXISTS ${schema}.meta (k TEXT PRIMARY KEY, v TEXT)`,
    `CREATE TABLE IF NOT EXISTS ${schema}.fetch_log (id INTEGER PRIMARY KEY AUTOINCREMENT, timestamp TEXT, feed_name TEXT, count INTEGER)`,
  ];
}
// (v1.3: a régi „kimeno” tábla helyett az eltávolított cikkek a naplóba kerülnek – naplo.js)

// ── URL-normalizálás (a Hír-Radar normalize_url_fetch / cikkek_schema.normalize_url) ──
const FETCH_TRACKING_PARAMS = new Set(['utm_source', 'utm_medium', 'utm_campaign', 'utm_term', 'utm_content', 'utm_id', 'utm_reader',
  'fbclid', 'gclid', 'partner', 'ref', 'source', 'mc_cid', 'mc_eid', 'trk', 'wt.mc_id', 'rss_feed']);
export function splitUrl(u) {
  u = String(u || '').trim().toLowerCase();
  let frag = '';
  const hi = u.indexOf('#');
  if (hi >= 0) { frag = u.slice(hi); u = u.slice(0, hi); if (frag === '#') frag = ''; }
  let qs = '';
  const qi = u.indexOf('?');
  if (qi >= 0) { qs = u.slice(qi + 1); u = u.slice(0, qi); }
  return { base: u, qs, frag };
}
export function normalizeUrl(url) {
  const { base, qs, frag } = splitUrl(url);
  const kept = qs.split('&').filter(p => {
    if (!p) return false;
    let k = p.split('=')[0];
    try { k = decodeURIComponent(k.replace(/\+/g, ' ')); } catch { /* marad */ }
    return !FETCH_TRACKING_PARAMS.has(k.toLowerCase());
  });
  let r = base + (kept.length ? '?' + kept.join('&') : '') + frag;
  if (!r.includes('#')) r = r.replace(/\/+$/, '');
  return r;
}
export function cyrb53(str) {
  let h1 = 0xdeadbeef, h2 = 0x41c6ce57;
  for (let i = 0; i < str.length; i++) { const ch = str.charCodeAt(i); h1 = Math.imul(h1 ^ ch, 2654435761); h2 = Math.imul(h2 ^ ch, 1597334677); }
  h1 = Math.imul(h1 ^ (h1 >>> 16), 2246822507); h1 ^= Math.imul(h2 ^ (h2 >>> 13), 3266489909);
  h2 = Math.imul(h2 ^ (h2 >>> 16), 2246822507); h2 ^= Math.imul(h1 ^ (h1 >>> 13), 3266489909);
  return 4294967296 * (2097151 & h2) + (h1 >>> 0);
}
/** A cikk állandó azonosítója: 14 hexa jegy. */
export const makeUid = url => cyrb53(normalizeUrl(url)).toString(16).padStart(14, '0');
/** Az MHTML fájlnévben szereplő azonosító (…_idHR<uid>_….mhtml). */
export const mhtmlIdOfUid = uid => 'HR' + uid;
