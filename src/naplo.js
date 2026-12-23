// ═══════════════════════════════════════════════════════════════════════════════
// Cikkek – NAPLÓ (naplo.db): a hr.db-ből, bm.db-ből (és hb.db-ből) eltávolított cikkek karcsú sorai.
//
// Miért külön fájl? A törölt cikkek jóval többen vannak, mint a megtartottak, és csak az AI-knak (Triage)
// kellenek. Így a hr.db / bm.db kicsi és gyors marad; a naplót böngészés közben semmi nem nyitja meg.
//
// Mi kerül a naplóba? (soronként kb. 0,5 kB, a hosszú AI-tartalom nélkül)
//   cím, URL, domain, rovat (source), kategória, címkék, dátum, döntés, ki döntött, mikor, indoklás, védelem,
//   az AI javaslata (döntés, %, indoklás), megjegyzés, honnan (forras), hogyan (mod), mikor (naplozva).
//
// A megjegyzés („miért nem kellett”) szabálya – csak a 🗑 törölt cikkeknél:
//   • ha te írtál indoklást (reason), az a megjegyzés – külön nem kell semmi;
//   • ha az AI is törlést javasolt és van indoklása, az AI indoklása lesz a megjegyzés (megjegyzes mező);
//   • ha egyik sincs, de van AI-tartalom (note): a tartalom IDEIGLENESEN a „tartalom” mezőbe kerül és
//     megj_kell = 1 – később a Triage ír belőle egymondatos megjegyzést, és a tartalmat törli;
//   • ha tartalom sincs: elég a cím és a címkék.
//
// mod (hogyan került ide):  torles = végleges törlés (saját vagy AI-jóváhagyott) · bm = BM-be küldve (hr.db-ből)
//                           dupla = duplikáció-törlés · osszevonas = a másik fájlban törölt (összevonás)
//                           latott = szétválasztás (a „látott” listán volt, mégis a fájlban – pl. a laptopos hr.db másolata)
// kiment: 1 = a hr.db sora már benne volt egy 📤 Laptopnak fájlban (csak a forras = 'hr' sorok mennek ki).
//
// Atomikusság: az eltávolítás egy tranzakció a két fájlon (ATTACH): vagy a naplóba kerül ÉS törlődik, vagy semmi.
// (journal_mode=DELETE mellett az SQLite a két fájl együttes véglegesítését is garantálja.)
// ═══════════════════════════════════════════════════════════════════════════════

export const NAPLO_VERSION = 1;
export const NP = 'np';                    // a csatolt napló sémájának neve (ATTACH … AS np)

import { KAT_TRIAGE_SQL } from './schema.js';
const NAPLO_COLS = [
  ['uid', 'TEXT PRIMARY KEY'],
  ['url', "TEXT DEFAULT ''"],
  ['title', "TEXT DEFAULT ''"],
  ['domain', "TEXT DEFAULT ''"],
  ['source', "TEXT DEFAULT ''"],           // HR: a portál rovata
  ['category', "TEXT DEFAULT ''"],         // HR: az AI kategóriája · BM: a kategória
  ['custom_tags', "TEXT DEFAULT ''"],
  ['datum', "TEXT DEFAULT ''"],            // a cikk dátuma (pub_date, ha nincs: add_date)
  ['decision', "TEXT DEFAULT ''"],
  ['decided_by', "TEXT DEFAULT ''"],
  ['decided_at', "TEXT DEFAULT ''"],
  ['reason', "TEXT DEFAULT ''"],
  ['protected', 'INTEGER DEFAULT 0'],
  ['ai_decision', "TEXT DEFAULT ''"],
  ['ai_score', 'INTEGER'],
  ['ai_reason', "TEXT DEFAULT ''"],
  ['megjegyzes', "TEXT DEFAULT ''"],       // rövid „miért nem kellett” (AI indoklása vagy később az AI írja)
  ['megj_kell', 'INTEGER DEFAULT 0'],      // 1 = az AI-nak még meg kell írnia a megjegyzést (a tartalomból)
  ['tartalom', "TEXT DEFAULT ''"],         // az AI-tartalom, csak amíg megj_kell = 1
  ['forras', "TEXT DEFAULT ''"],           // hr | bm | hb
  ['mod', "TEXT DEFAULT ''"],              // torles | bm | dupla | osszevonas | latott
  ['naplozva', "TEXT DEFAULT ''"],         // mikor került a naplóba
  ['kiment', 'INTEGER DEFAULT 0'],         // 1 = már ment a laptopnak
];
export const NAPLO_FIELDS = NAPLO_COLS.map(c => c[0]);

export function naploSchemaSql(schema = 'main') {
  return [
    `CREATE TABLE IF NOT EXISTS ${schema}.naplo (\n  ` + NAPLO_COLS.map(([c, t]) => `${c} ${t}`).join(',\n  ') + '\n)',
    `CREATE INDEX IF NOT EXISTS ${schema}.idx_np_forras ON naplo(forras, kiment)`,
    `CREATE INDEX IF NOT EXISTS ${schema}.idx_np_megj ON naplo(megj_kell)`,
    `CREATE INDEX IF NOT EXISTS ${schema}.idx_np_decision ON naplo(decision)`,
    `CREATE TABLE IF NOT EXISTS ${schema}.meta (k TEXT PRIMARY KEY, v TEXT)`,
  ];
}

// ── a karcsú sor előállítása egy „bookmarks” felépítésű táblából (bookmarks vagy a régi kimeno) ──
// A feltétel (where) és a forrástábla oszlopai minősítés nélkül hivatkozhatók.
const NEED = "decision = 'torolni' AND TRIM(COALESCE(reason, '')) = '' AND NOT (COALESCE(ai_decision, '') = 'torolni' AND TRIM(COALESCE(ai_reason, '')) <> '') AND TRIM(COALESCE(note, '')) <> ''";
const MEGJ = "CASE WHEN decision = 'torolni' AND TRIM(COALESCE(reason, '')) = '' AND COALESCE(ai_decision, '') = 'torolni' THEN COALESCE(ai_reason, '') ELSE '' END";
// a régi kimeno tábla sorainál a mod a döntésből következik
export const MOD_FROM_DECISION = "CASE COALESCE(decision, '') WHEN 'torolni' THEN 'torles' WHEN '' THEN 'dupla' ELSE 'bm' END";

/**
 * INSERT … SELECT a naplóba. Paraméterek sorrendje: [naplozva, ...whereParams].
 * @param {string} from      forrástábla (pl. 'main.bookmarks')
 * @param {string} where     feltétel a forrástáblára
 * @param {string} modSql    SQL-kifejezés a mod mezőhöz (pl. "'torles'")
 * @param {string} forras    hr | bm | hb
 * @param {number} kiment    0 vagy 1
 */
// v1.22: a naplóba is az új kategória kerül (a kimeno tábla régi felépítésű)
const katKif = from => (from === 'main.bookmarks' ? KAT_TRIAGE_SQL : "COALESCE(category, '')");
export function insertSql(from, where, modSql, forras, kiment = 0) {
  const sel = [
    'uid', "COALESCE(url, '')", "COALESCE(NULLIF(orig_title, ''), title, '')", "COALESCE(domain, '')", "COALESCE(source, '')",
    katKif(from), "COALESCE(custom_tags, '')", "COALESCE(NULLIF(pub_date, ''), add_date, '')",
    "COALESCE(decision, '')", "COALESCE(decided_by, '')", "COALESCE(decided_at, '')", "COALESCE(reason, '')",
    'COALESCE(protected, 0)', "COALESCE(ai_decision, '')", 'ai_score', "COALESCE(ai_reason, '')",
    MEGJ, `CASE WHEN ${NEED} THEN 1 ELSE 0 END`, `CASE WHEN ${NEED} THEN note ELSE '' END`,
    `'${String(forras).replace(/'/g, "''")}'`, modSql, '?', String(kiment ? 1 : 0),
  ];
  return `INSERT OR REPLACE INTO ${NP}.naplo (${NAPLO_FIELDS.join(', ')}) SELECT ${sel.join(', ')} FROM ${from} WHERE uid IS NOT NULL AND (${where})`;
}

/**
 * A napló kezelése. env: { NATIVE, getPath, tsNow, dateStr, sqlStr }
 * A napló saját, „naplo” nevű kapcsolaton is nyitva van (statisztika); íráskor a hr / bm / hb kapcsolathoz
 * csatoljuk (ATTACH … AS np), hogy az eltávolítás egy tranzakció legyen.
 */
export function createNaplo(env) {
  const { NATIVE, tsNow, dateStr, sqlStr } = env;
  const st = { open: false, size: 0, error: '' };
  const path = () => env.getPath('naplo');
  const q = async (db, sql, params = []) => (await NATIVE.query({ db, sql, params })).rows || [];
  const qVal = async (db, sql, params = []) => { const r = await q(db, sql, params); return r.length ? r[0][0] : null; };
  const run = (db, sql, params = []) => NATIVE.run({ db, sql, params });
  const exec = (db, sql) => NATIVE.exec({ db, sql });

  async function inTx(db, fn) {
    await exec(db, 'BEGIN');
    let r;
    try { r = await fn(); await exec(db, 'COMMIT'); }
    catch (e) { try { await exec(db, 'ROLLBACK'); } catch { /* nem végzetes */ } throw e; }
    return r;
  }
  function need() {
    if (!st.open) throw new Error('A napló (naplo.db) nincs megnyitva' + (st.error ? ': ' + st.error : '') + ' – a törlés nem végezhető el, hogy a döntéseid ne vesszenek el. Nézd meg a ⚙️ → 📂 Fájlok fülön az útvonalat.');
  }

  // ── megnyitás (ha nincs, létrehozza) ──────────────────────────────────────────
  async function open() {
    st.open = false; st.error = '';
    try { await NATIVE.closeDb({ db: 'naplo' }); } catch { /* nem volt nyitva */ }
    try {
      const r = await NATIVE.openDb({ db: 'naplo', path: path(), create: true });
      for (const sql of naploSchemaSql('main')) await exec('naplo', sql);
      await run('naplo', "INSERT OR IGNORE INTO meta (k, v) VALUES ('kind', 'naplo'), ('schema_version', ?), ('created', ?)", [String(NAPLO_VERSION), tsNow()]);
      st.open = true; st.size = r.size || 0;
    } catch (e) {
      st.error = (e && (e.message || e.errorMessage)) || String(e);
      try { await NATIVE.closeDb({ db: 'naplo' }); } catch { /* nem végzetes */ }
      throw e;
    }
  }

  /** A napló csatolása egy adatbázis-kapcsolathoz a művelet idejére (tranzakción KÍVÜL kell hívni). */
  async function withAttached(db, fn) {
    need();
    try { await exec(db, `DETACH DATABASE ${NP}`); } catch { /* nem volt csatolva */ }
    await exec(db, `ATTACH DATABASE ${sqlStr(path())} AS ${NP}`);
    try { return await fn(); }
    finally { try { await exec(db, `DETACH DATABASE ${NP}`); } catch { /* nem végzetes */ } }
  }

  /**
   * Cikkek eltávolítása a db bookmarks táblájából: napló + „látott” lista + törlés, egy tranzakcióban.
   * A hr.db-nél a „valtozott” jelölés is törlődik (a 📤 Laptopnak fájlba a naplóból megy).
   * @returns {Promise<number>} az eltávolított sorok száma
   */
  async function remove(db, where, params = [], mod = 'torles', opts = {}) {
    const kiment = opts.kiment ? 1 : 0;
    return withAttached(db, () => inTx(db, async () => {
      await run(db, insertSql('main.bookmarks', where, sqlStr(mod), db, kiment), [tsNow(), ...params]);
      await run(db, `INSERT OR IGNORE INTO main.latott (uid, url, deleted_at) SELECT uid, COALESCE(url, ''), ? FROM main.bookmarks WHERE ${where}`, [dateStr(), ...params]);
      if (db === 'hr') await run(db, `DELETE FROM main.valtozott WHERE uid IN (SELECT uid FROM main.bookmarks WHERE ${where})`, params);
      const r = await run(db, `DELETE FROM main.bookmarks WHERE ${where}`, params);
      return r.changes || 0;
    }));
  }

  // ── régi „kimeno” tábla (v1.0–v1.2) → napló, egyszer, automatikusan ─────────────
  // A kimeno a 📤 Laptopnak fájlra váró eltávolított sorokat tartotta (teljes adattal). Mostantól a naplóban
  // vannak (kiment = 0, így a következő 📤 Laptopnak fájlba ugyanúgy bekerülnek), a kimeno kiürül.
  async function migrateKimeno(db) {
    if (!st.open) return 0;
    const has = await qVal(db, "SELECT COUNT(*) FROM main.sqlite_master WHERE type = 'table' AND name = 'kimeno'");
    if (!has) return 0;
    const n = await qVal(db, 'SELECT COUNT(*) FROM main.kimeno');
    if (!n) return 0;
    await withAttached(db, () => inTx(db, async () => {
      await run(db, insertSql('main.kimeno', '1', MOD_FROM_DECISION, db, 0), [tsNow()]);
      await run(db, 'DELETE FROM main.kimeno');
    }));
    return n;
  }

  // ── szétválasztás: a „látott” listán lévő, mégis a fájlban maradt cikkek → napló ─────
  // (Például a laptopos hr.db másolatában a Triage a törölt / BM-be küldött cikkeket a döntésükkel megtartotta.)
  const SPLIT_WHERE = 'uid IN (SELECT l.uid FROM main.latott l)';
  const splitCount = db => qVal(db, `SELECT COUNT(*) FROM bookmarks WHERE ${SPLIT_WHERE}`);
  const split = db => remove(db, SPLIT_WHERE, [], 'latott', { kiment: true });

  // ── a 📤 Laptopnak fájlhoz (a hr.db kapcsolatán, ahol az np és a kim is csatolva van) ──
  const UNSENT = "forras = 'hr' AND kiment = 0";
  /** A még ki nem ment hr-sorok a csomag bookmarks táblájába (a hiányzó mezők üresek). */
  const exportSql = kimSchema => `INSERT OR REPLACE INTO ${kimSchema}.bookmarks (uid, url, title, domain, source, category, custom_tags, add_date,
      decision, decided_by, decided_at, reason, protected, ai_decision, ai_score, ai_reason, note, updated_at)
    SELECT uid, url, title, domain, source, category, custom_tags, datum, decision, decided_by, decided_at, reason, protected,
      ai_decision, ai_score, ai_reason, tartalom, naplozva FROM ${NP}.naplo WHERE ${UNSENT}`;
  const markSentSql = () => `UPDATE ${NP}.naplo SET kiment = 1 WHERE ${UNSENT}`;
  const unsentCount = async () => (st.open ? qVal('naplo', `SELECT COUNT(*) FROM naplo WHERE ${UNSENT}`) : 0);

  // ── statisztika a ⚙️ 📓 Napló fülhöz ──────────────────────────────────────────
  async function stats() {
    if (!st.open) return null;
    const by = await q('naplo', `SELECT forras, mod, COUNT(*) FROM naplo GROUP BY 1, 2`);
    const dec = await q('naplo', "SELECT COALESCE(decision, ''), COUNT(*) FROM naplo GROUP BY 1");
    const reason = await qVal('naplo', "SELECT COUNT(*) FROM naplo WHERE TRIM(reason) <> ''");
    const megj = await qVal('naplo', "SELECT COUNT(*) FROM naplo WHERE TRIM(megjegyzes) <> ''");
    const kell = await qVal('naplo', 'SELECT COUNT(*) FROM naplo WHERE megj_kell = 1');
    const unsent = await unsentCount();
    let size = st.size;
    try { const i = await NATIVE.checkPath({ path: path() }); if (i && i.exists) size = i.size || size; } catch { /* marad a régi */ }
    st.size = size;
    return { by, dec, reason, megj, kell, unsent, size };
  }

  return {
    open, withAttached, remove, migrateKimeno, splitCount, split, exportSql, markSentSql, unsentCount, stats, insertSql,
    isOpen: () => st.open, error: () => st.error, path, size: () => st.size,
    close: async () => { st.open = false; try { await NATIVE.closeDb({ db: 'naplo' }); } catch { /* nem végzetes */ } },
  };
}
