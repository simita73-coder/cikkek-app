// ═══════════════════════════════════════════════════════════════════════════════
// Cikkek – 📦 CSERE A LAPTOPPAL (⚙️ → 🔄 Csere fül). A main.js-ből kiemelve (v1.3).
//
// 📥 Telefonra: a laptopos Triage csomagjai (Csere/telefonra_….db) – új cikkek és AI-javaslatok.
//    A te döntéseidet, indoklásodat, védelmedet SOHA nem írják felül; a már eltávolított („látott”) cikkeket
//    nem hozzák vissza; a címkék csak hozzáadódnak.
// 📤 Laptopnak: a legutóbbi 📤 óta módosított cikkek (valtozott tábla) teljes sorai, a naplóba került, még
//    ki nem ment hr-cikkek (naplo.db, kiment = 0) és a teljes „látott” lista – egy kis laptopnak_….db fájlban.
//    Csak a hr.db-ből (a laptopos Triage csak azt használja).
// ═══════════════════════════════════════════════════════════════════════════════
import { normalizeTags, unionTagsMerge } from './tags.js';
import { DATA_COLS, SCHEMA_VERSION, schemaSql } from './schema.js';

const PKG_RE = /^telefonra_[0-9_]+\.db$/;
const AI_FIELDS = ['ai_decision', 'ai_score', 'ai_reason', 'ai_detail'];
const CONTENT_FIELDS = ['category', 'tags', 'note', 'orig_title', 'pub_date', 'ai_status', 'ai_date', 'source', 'title', 'domain'];

/**
 * env: { $, NATIVE, DBS, naplo, cereDir, q, qVal, run, exec, inTx, batchAll, getCmap, fmt, esc, errText, toast,
 *        tsNow, stamp, sqlStr, version, onChanged }
 */
export function createCsere(env) {
  const { $, NATIVE, DBS, naplo, cereDir, q, qVal, run, exec, inTx, batchAll, getCmap, fmt, esc, errText, toast, tsNow, stamp, sqlStr } = env;

  async function listPackages() {
    try { return ((await NATIVE.listFiles({ dir: cereDir() })).files || []).filter(n => PKG_RE.test(n)).sort(); } catch { return []; }
  }

  // ── a ⚙️ fül adatai: csomagok, módosított és naplózott (ki nem ment) cikkek ──────
  async function refresh() {
    const inBtn = $('csere-in-btn'), outBtn = $('csere-out-btn');
    if (!DBS.hr.open) { inBtn.disabled = true; outBtn.disabled = true; $('csere-info').textContent = 'A hr.db nincs megnyitva.'; return; }
    try {
      const pk = await listPackages();
      inBtn.disabled = !pk.length;
      inBtn.textContent = pk.length ? `📥 Telefonra csomag beolvasása (${pk.length} fájl)` : '📥 Nincs új csomag a Csere mappában';
      const ch = await qVal('hr', 'SELECT COUNT(*) FROM valtozott');
      const gone = naplo.isOpen() ? await naplo.unsentCount() : 0;
      outBtn.disabled = !(ch + gone) || !naplo.isOpen();
      outBtn.textContent = `📤 Laptopnak fájl készítése (${fmt(ch + gone)} cikk)`;
      const last = await qVal('hr', "SELECT v FROM meta WHERE k = 'last_export'");
      $('csere-info').innerHTML = `Mappa: <span class="mono">${esc(cereDir())}</span><br>Módosított cikk: <b>${fmt(ch)}</b> · naplóba került (törölt / BM-be küldött), még nem ment ki: <b>${fmt(gone)}</b>` +
        (naplo.isOpen() ? '' : '<br>⚠️ A napló nincs megnyitva – a 📤 nem készíthető.') + (last ? `<br>Legutóbbi 📤: ${esc(last)}` : '');
    } catch (e) { $('csere-info').textContent = '❌ ' + errText(e); }
  }

  // ── 📥 egy telefonra_….db csomag beolvasása a hr.db-be ─────────────────────────
  async function importPackage(name, log) {
    const path = `${cereDir()}/${name}`;
    try { await exec('hr', 'DETACH DATABASE pk'); } catch { /* nincs csatolva */ }
    await exec('hr', `ATTACH DATABASE ${sqlStr(path)} AS pk`);
    try {
      const cols = (await q('hr', 'PRAGMA pk.table_info(bookmarks)')).map(r => r[1]);
      if (!cols.includes('uid')) throw new Error('ez nem Cikkek-csomag (nincs uid oszlop)');
      const has = c => cols.includes(c);
      const sel = DATA_COLS.map(c => (has(c) ? `x.${c}` : (c === 'ai_score' ? 'NULL' : "''")));
      const total = await qVal('hr', 'SELECT COUNT(*) FROM pk.bookmarks');
      return await inTx('hr', async () => {
        // az eltávolított cikkek mind a „látott” listán vannak (a napló is csak ilyeneket tart) – ezek nem jönnek vissza
        const NOT_HERE = 'NOT EXISTS (SELECT 1 FROM main.bookmarks m WHERE m.uid = x.uid) AND NOT EXISTS (SELECT 1 FROM main.latott l WHERE l.uid = x.uid)';
        const skipped = await qVal('hr', 'SELECT COUNT(*) FROM pk.bookmarks x WHERE NOT EXISTS (SELECT 1 FROM main.bookmarks m WHERE m.uid = x.uid) AND EXISTS (SELECT 1 FROM main.latott l WHERE l.uid = x.uid)');
        const n0 = await qVal('hr', 'SELECT COUNT(*) FROM main.bookmarks');
        // új cikkek: a laptop döntés-mezői nem jönnek át (a döntés a tiéd, itt a telefonon)
        const insCols = DATA_COLS.filter(c => !['decision', 'decided_by', 'decided_at', 'reason', 'sent_at'].includes(c));
        await run('hr', `INSERT INTO main.bookmarks (${insCols.join(', ')}) SELECT ${insCols.map(c => sel[DATA_COLS.indexOf(c)]).join(', ')} FROM pk.bookmarks x WHERE ${NOT_HERE}`);
        const added = (await qVal('hr', 'SELECT COUNT(*) FROM main.bookmarks')) - n0;
        // meglévő cikkek: csak az AI-javaslat és az AI-tartalom frissül (üres értékkel nem írja felül)
        const upd = [...AI_FIELDS, ...CONTENT_FIELDS].filter(has);
        let updated = 0;
        if (upd.length) {
          const sets = upd.map(c => (c === 'ai_score'
            ? `${c} = COALESCE((SELECT x.${c} FROM pk.bookmarks x WHERE x.uid = bookmarks.uid), ${c})`
            : `${c} = COALESCE(NULLIF((SELECT x.${c} FROM pk.bookmarks x WHERE x.uid = bookmarks.uid), ''), ${c})`));
          const diff = upd.map(c => `COALESCE(x.${c}, '') <> '' AND COALESCE(x.${c}, '') <> COALESCE(bookmarks.${c}, '')`).join(' OR ');
          const r = await run('hr', `UPDATE main.bookmarks SET ${sets.join(', ')} WHERE uid IN (SELECT x.uid FROM pk.bookmarks x WHERE x.uid = bookmarks.uid AND (${diff}))`);
          updated = r.changes || 0;
        }
        // címkék: a csomag címkéi (és a régi AI-címke mező tartalma) HOZZÁADÓDNAK a meglévőkhöz – a tieid maradnak
        let tagged = 0;
        if (has('custom_tags') || has('tags')) {
          const xc = has('custom_tags') ? "COALESCE(x.custom_tags, '')" : "''", xt = has('tags') ? "COALESCE(x.tags, '')" : "''";
          const trs = await q('hr', `SELECT m.uid, COALESCE(m.custom_tags, ''), ${xc}, ${xt} FROM pk.bookmarks x JOIN main.bookmarks m ON m.uid = x.uid WHERE TRIM(${xc}) <> '' OR TRIM(${xt}) <> ''`);
          const cmap = await getCmap();
          const ops = [];
          for (const [uid, mt, c, t] of trs) {
            const v = unionTagsMerge(unionTagsMerge(String(mt), normalizeTags(String(c), cmap), cmap), normalizeTags(String(t), cmap), cmap);
            if (v !== String(mt)) ops.push({ sql: 'UPDATE main.bookmarks SET custom_tags = ? WHERE uid = ?', params: [v, uid] });
          }
          await batchAll('hr', ops);
          tagged = ops.length;
        }
        log(`${name}: ${fmt(total)} cikk → új: ${fmt(added)} · AI-adat frissült: ${fmt(updated)}${tagged ? ` · címke bővült: ${fmt(tagged)}` : ''}${skipped ? ` · már eltávolított (kimaradt): ${fmt(skipped)}` : ''}`);
        return { added, updated };
      });
    } finally {
      try { await exec('hr', 'DETACH DATABASE pk'); } catch { /* nem végzetes */ }
    }
  }

  $('csere-in-btn').onclick = async () => {
    const box = $('csere-result'); const lines = [];
    const log = t => { lines.push(t); box.textContent = lines.join('\n'); };
    box.className = 'box'; box.style.display = ''; box.textContent = 'Beolvasás…';
    $('csere-in-btn').disabled = true;
    let fails = 0, add = 0;
    try {
      for (const name of await listPackages()) {
        try {
          const r = await importPackage(name, log);
          add += r.added;
          try { await NATIVE.moveFile({ src: `${cereDir()}/${name}`, dst: `${cereDir()}/beolvasva/${name}` }); }
          catch (e) { log(`  ⚠️ a fájl nem került át a „beolvasva” mappába (${errText(e)}) – töröld vagy helyezd át kézzel, különben újra beolvassa`); }
        } catch (e) { fails++; log(`${name}: ❌ ${errText(e)} – semmi nem változott`); }
      }
      box.className = 'box ' + (fails ? 'no' : 'ok');
      toast(fails ? '⚠️ A beolvasás hibával végzett' : `📥 Kész – ${fmt(add)} új cikk`, 3500);
    } finally {
      await env.onChanged();
      refresh();
    }
  };

  // ── 📤 laptopnak_….db készítése ────────────────────────────────────────────────
  // A hr.db kapcsolatához csatolva: np = napló, kim = az új csomag. A csomag elkészülte után egy tranzakcióban:
  // a naplósorok „kiment” jelet kapnak, a valtozott lista kiürül.
  $('csere-out-btn').onclick = async () => {
    const box = $('csere-result');
    box.className = 'box'; box.style.display = ''; box.textContent = 'Készül…';
    $('csere-out-btn').disabled = true;
    const name = `laptopnak_${stamp()}.db`, path = `${cereDir()}/${name}`;
    let made = false;
    try {
      const ex = await NATIVE.checkPath({ path });
      if (ex.exists) throw new Error('Ilyen nevű fájl már van (egy percen belül másodszor?) – várj egy percet');
      // Az üres csomagfájl létrehozása (a mappával együtt). Az ATTACH magától nem hoz létre új fájlt, mert a
      // hr.db létrehozás-jog nélkül van megnyitva (Android) – ezért előbb külön megnyitjuk create-tel, majd bezárjuk.
      await NATIVE.openDb({ db: 'csomag', path, create: true });
      made = true;
      await NATIVE.closeDb({ db: 'csomag' });
      let n = 0;
      await naplo.withAttached('hr', async () => {
        try { await exec('hr', 'DETACH DATABASE kim'); } catch { /* nincs csatolva */ }
        await exec('hr', `ATTACH DATABASE ${sqlStr(path)} AS kim`);
        try {
          for (const sql of schemaSql('kim')) await exec('hr', sql);
          await run('hr', 'INSERT OR REPLACE INTO kim.meta (k, v) VALUES (?, ?), (?, ?), (?, ?), (?, ?)',
            ['schema_version', String(SCHEMA_VERSION), 'kind', 'laptopnak', 'created', tsNow(), 'forras', 'Cikkek ' + env.version]);
          // előbb a naplózott (eltávolított) cikkek, aztán a még meglévő, módosítottak (ha ugyanaz: az élő nyer)
          await run('hr', naplo.exportSql('kim'));
          await run('hr', `INSERT OR REPLACE INTO kim.bookmarks (${DATA_COLS.join(', ')}) SELECT ${DATA_COLS.join(', ')} FROM main.bookmarks WHERE uid IN (SELECT uid FROM main.valtozott)`);
          await run('hr', 'INSERT OR REPLACE INTO kim.latott (uid, url, deleted_at) SELECT uid, url, deleted_at FROM main.latott');
          n = await qVal('hr', 'SELECT COUNT(*) FROM kim.bookmarks');
        } finally {
          try { await exec('hr', 'DETACH DATABASE kim'); } catch { /* nem végzetes */ }
        }
        await inTx('hr', async () => {
          await run('hr', naplo.markSentSql());
          await run('hr', 'DELETE FROM main.valtozott');
          await run('hr', "INSERT OR REPLACE INTO main.meta (k, v) VALUES ('last_export', ?)", [tsNow()]);
        });
      });
      box.className = 'box ok';
      box.innerHTML = `✅ Kész: <b>${fmt(n)}</b> cikk<br><span class="mono">${esc(path)}</span><br>Másold a laptopra, és olvasd be a Triage-ben (📥 Telefonról).`;
      toast(`📤 Laptopnak: ${fmt(n)} cikk`, 3500);
    } catch (e) {
      box.className = 'box no'; box.textContent = '❌ ' + errText(e) + '\nA telefon adatai nem változtak.';
      if (made) { try { await NATIVE.deleteFile({ path }); } catch { /* nem jött létre */ } }
    } finally { refresh(); }
  };

  return { refresh, listPackages };
}
