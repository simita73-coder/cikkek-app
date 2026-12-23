// Cikkek – összevonás egy másik, ugyanilyen felépítésű fájllal (pl. a táblagép bm.db-je).
// A megnyitott (aktív) adatbázisba ír, a másik fájlt ATTACH-csal csak olvassa; előtte biztonsági másolat készül.
// A párosítás az állandó cikk-azonosító (uid) alapján megy. Mindkét irányú unió:
//   • csak a másikban lévő cikk bekerül (kivéve, ha itt már véglegesen törölted – „latott”)
//   • a másikban véglegesen törölt cikk itt is törlődik (v1.3: karcsú sora a naplóba kerül – naplo.js)
//   • közös cikknél: a frissebb döntés nyer (decided_at), a védelem „vagy”, a címkék egyesülnek (tag_clean szabályai),
//     a jegyzet a hosszabb, a többi mező az elsődleges oldalé (ha ott üres, a másiké)
import { normalizeTags, splitTags } from './tags.js';
import { DATA_COLS } from './schema.js';

const nz = v => (v == null ? '' : String(v));
export const wsNorm = s => nz(s).replace(/\xa0/g, ' ').replace(/\s+/g, ' ').trim();
export function mergeNote(na, nb) {
  na = nz(na); nb = nz(nb);
  if (!nb.trim()) return na;
  if (!na.trim()) return nb;
  if (wsNorm(na) === wsNorm(nb)) return na;
  return na.length >= nb.length ? na : nb;
}
export const unionClean = (a, b, cmap) => normalizeTags([...splitTags(a), ...splitTags(b)], cmap);

const DEC_PRIO = { torolni: 3, olvasni: 2, menteni: 1, '': 0 };
const STATE_COLS = ['decision', 'decided_by', 'decided_at', 'reason'];
const AI_COLS = ['ai_decision', 'ai_score', 'ai_reason', 'ai_detail'];
const KAT_RANG = { en: 4, ai: 3, szo: 2, '-': 1, '': 0 };
const CONTENT_AI = ['category', 'tags', 'note', 'orig_title', 'pub_date', 'ai_status', 'ai_date'];

/** Két sor egyesítése. a: az elsődleges oldal, b: a másik (objektumok a DATA_COLS mezőivel). */
export function resolveRows(a, b, cmap) {
  const rec = { ...a };
  for (const c of DATA_COLS) {
    if (c === 'protected' || c === 'ai_score') continue;
    if (nz(rec[c]) === '' && nz(b[c]) !== '') rec[c] = b[c];
  }
  // döntés: a frissebb (decided_at); azonos időnél / időpont nélkül a „súlyosabb”
  const da = nz(a.decided_at), db = nz(b.decided_at);
  let winB;
  if (nz(a.decision) && nz(b.decision)) winB = db > da || (db === da && DEC_PRIO[nz(b.decision)] > DEC_PRIO[nz(a.decision)]);
  else winB = !nz(a.decision) && !!nz(b.decision);
  for (const c of STATE_COLS) rec[c] = winB ? nz(b[c]) : nz(a[c]);
  if (!rec.reason && (nz(a.reason) || nz(b.reason))) rec.reason = nz(a.reason) || nz(b.reason);
  rec.protected = (Number(a.protected) || Number(b.protected)) ? 1 : 0;
  if (rec.protected && rec.decision === 'torolni') { rec.decision = ''; rec.decided_by = ''; rec.decided_at = ''; }
  // AI-javaslat: a frissebb AI-feldolgozás oldaláé
  const aiB = !nz(a.ai_decision) || (nz(b.ai_decision) && nz(b.ai_date) > nz(a.ai_date));
  for (const c of AI_COLS) rec[c] = aiB && nz(b.ai_decision) ? b[c] : a[c];
  // AI-tartalom: a sikeresen feldolgozott, frissebb oldalé
  const okA = nz(a.ai_status) === 'OK', okB = nz(b.ai_status) === 'OK';
  if ((okB && !okA) || (okA && okB && nz(b.ai_date) > nz(a.ai_date))) { for (const c of CONTENT_AI) rec[c] = b[c]; }
  else if (!okA && !okB) rec.note = mergeNote(a.note, b.note);
  // v1.21: a kategória együtt mozog azzal, hogy ki adta: te > AI > kulcsszó > nem talált > nem vizsgált
  const katB = (KAT_RANG[nz(b.kat_ki)] || 0) > (KAT_RANG[nz(a.kat_ki)] || 0);
  rec.kat = nz(katB ? b.kat : a.kat); rec.kat_ki = nz(katB ? b.kat_ki : a.kat_ki);
  rec.custom_tags = unionClean(a.custom_tags, b.custom_tags, cmap);
  rec.updated_at = nz(a.updated_at) > nz(b.updated_at) ? nz(a.updated_at) : nz(b.updated_at);
  return rec;
}

const ATT = 'dsk';
const CHUNK = 1500;
const SCAN = 3000;

export function createMerge(env) {
  const { $, NATIVE, toast, fmt, esc, errText, showModal, lsSet, lsDel, pad, defaultDir } = env;
  const st = { dir: '', file: 'bm.db', previewKey: null, running: false, cmap: {}, cmapPath: null, hianyzik: new Set() };
  const db = () => env.activeDb();
  const qRows = async (sql, params = []) => (await NATIVE.query({ db: db(), sql, params })).rows || [];
  const qVal = async (sql, params = []) => { const r = await qRows(sql, params); return r.length ? r[0][0] : null; };
  const run = (sql, params = []) => NATIVE.run({ db: db(), sql, params });
  const exec = sql => NATIVE.exec({ db: db(), sql });
  const batchAll = async ops => { for (let i = 0; i < ops.length; i += 1000) await NATIVE.batch({ db: db(), ops: ops.slice(i, i + 1000) }); };
  const hasTable = async (schema, name) => (await qVal(`SELECT COUNT(*) FROM ${schema}.sqlite_master WHERE type = 'table' AND name = ?`, [name])) > 0;

  async function withAttached(path, fn) {
    try { await exec(`DETACH DATABASE ${ATT}`); } catch { /* nincs csatolva */ }
    await exec(`ATTACH DATABASE '${path.replace(/'/g, "''")}' AS ${ATT}`);
    try { return await fn(); }
    finally { try { await exec(`DETACH DATABASE ${ATT}`); } catch { /* nem végzetes */ } }
  }
  async function inTx(fn) {
    await exec('BEGIN');
    let r;
    try { r = await fn(); await exec('COMMIT'); }
    catch (e) { try { await exec('ROLLBACK'); } catch { /* nem végzetes */ } throw e; }
    return r;
  }
  async function checkOther() {
    if (!(await hasTable(ATT, 'bookmarks'))) throw new Error('A másik fájlban nincs „bookmarks” tábla');
    const cols = (await qRows(`PRAGMA ${ATT}.table_info(bookmarks)`)).map(r => r[1]);
    if (!cols.includes('uid') || !cols.includes('decision')) throw new Error('A másik fájl még a régi felépítésű – előbb alakítsd át a DB Kezelővel (🔄 Cikkek átalakítás)');
    st.hianyzik = new Set(['kat', 'kat_ki'].filter(c => !cols.includes(c)));
    let kind = '';
    try { kind = nz(await qVal(`SELECT v FROM ${ATT}.meta WHERE k = 'kind'`)); } catch { /* nincs meta */ }
    const latott = await hasTable(ATT, 'latott');
    return { kind, latott };
  }

  async function scanTags(apply, onProg) {
    let last = -1, seen = 0, bad = 0;
    for (;;) {
      const rows = await qRows(`SELECT id, custom_tags FROM main.bookmarks WHERE id > ${Math.trunc(last)} AND COALESCE(custom_tags, '') <> '' ORDER BY id LIMIT ${SCAN}`);
      if (!rows.length) break;
      const ops = [];
      for (const [id, tags] of rows) {
        const v = normalizeTags(String(tags), st.cmap);
        if (v !== String(tags)) { bad++; if (apply) ops.push({ sql: 'UPDATE main.bookmarks SET custom_tags = ? WHERE id = ?', params: [v, id] }); }
      }
      if (ops.length) await batchAll(ops);
      last = rows[rows.length - 1][0]; seen += rows.length;
      if (onProg) onProg(seen);
      if (rows.length < SCAN) break;
    }
    return bad;
  }

  const ONLY_B = `NOT EXISTS (SELECT 1 FROM main.bookmarks m WHERE m.uid = x.uid) AND NOT EXISTS (SELECT 1 FROM main.latott l WHERE l.uid = x.uid)`;
  // v1.21: egy régebbi fájlban még nincs kat / kat_ki oszlop – olyankor üresnek számít, és nem számít eltérésnek
  const xCol = c => (st.hianyzik.has(c) ? "''" : 'x.' + c);
  const DIFF = () => DATA_COLS.filter(c => c !== 'updated_at' && c !== 'sent_at' && !st.hianyzik.has(c)).map(c => `COALESCE(m.${c}, '') <> COALESCE(x.${c}, '')`).join(' OR ');

  async function preview() {
    const o = await checkOther();
    const nA = await qVal('SELECT COUNT(*) FROM main.bookmarks');
    const nB = await qVal(`SELECT COUNT(*) FROM ${ATT}.bookmarks`);
    const onlyB = await qVal(`SELECT COUNT(*) FROM ${ATT}.bookmarks x WHERE ${ONLY_B}`);
    const both = await qVal(`SELECT COUNT(*) FROM main.bookmarks m JOIN ${ATT}.bookmarks x ON x.uid = m.uid`);
    const diff = await qVal(`SELECT COUNT(*) FROM main.bookmarks m JOIN ${ATT}.bookmarks x ON x.uid = m.uid WHERE ${DIFF()}`);
    const skipped = await qVal(`SELECT COUNT(*) FROM ${ATT}.bookmarks x WHERE NOT EXISTS (SELECT 1 FROM main.bookmarks m WHERE m.uid = x.uid) AND EXISTS (SELECT 1 FROM main.latott l WHERE l.uid = x.uid)`);
    let gone = 0, newLat = 0;
    if (o.latott) {
      gone = await qVal(`SELECT COUNT(*) FROM main.bookmarks m WHERE EXISTS (SELECT 1 FROM ${ATT}.latott l WHERE l.uid = m.uid)`);
      newLat = await qVal(`SELECT COUNT(*) FROM ${ATT}.latott x WHERE NOT EXISTS (SELECT 1 FROM main.latott l WHERE l.uid = x.uid)`);
    }
    const bad = await scanTags(false);
    return [
      o.kind && o.kind !== env.activeKind() ? `⚠️ A másik fájl típusa: <b>${esc(o.kind)}</b>, a megnyitotté: <b>${esc(env.activeKind())}</b>` : '',
      `Megnyitott: <b>${fmt(nA)}</b> cikk · másik fájl: <b>${fmt(nB)}</b>`,
      `Csak a másikban: <b>${fmt(onlyB)}</b> (bekerül) · közös: <b>${fmt(both)}</b> (ebből eltérő: <b>${fmt(diff)}</b>)`,
      skipped ? `Itt már véglegesen törölted, a másikban még megvan: <b>${fmt(skipped)}</b> (nem jön vissza)` : '',
      o.latott ? `A másikban véglegesen törölt, itt még meglévő: <b>${fmt(gone)}</b> (itt is törlődik – a naplóba kerül) · új „látott” azonosító: <b>${fmt(newLat)}</b>` : '',
      `🏷 Javítandó címkéjű sor: <b>${fmt(bad)}</b> – az eredményben mind egységes alakú lesz`,
    ].filter(Boolean);
  }

  async function mergeRun(log, prim) {
    const o = await checkOther();
    const res = { inserted: 0, updated: 0, gone: 0, latott: 0, tagsFixed: 0 };
    const cols = DATA_COLS;
    const toObj = (arr, off) => { const r = {}; cols.forEach((c, i) => { r[c] = arr[off + i]; }); return r; };
    return inTx(async () => {
      // 1) véglegesen törölt cikkek mindkét irányban
      if (o.latott) {
        const l0 = await qVal('SELECT COUNT(*) FROM main.latott');
        await run(`INSERT OR IGNORE INTO main.latott (uid, url, deleted_at) SELECT uid, url, deleted_at FROM ${ATT}.latott`);
        res.latott = (await qVal('SELECT COUNT(*) FROM main.latott')) - l0;
        // ami így eltűnik, a naplóba kerül (mod = osszevonas); a 📤 Laptopnak fájlba is bekerül
        const t = new Date(), now = `${t.getFullYear()}-${pad(t.getMonth() + 1)}-${pad(t.getDate())} ${pad(t.getHours())}:${pad(t.getMinutes())}:${pad(t.getSeconds())}`;
        await run(env.naplo.insertSql('main.bookmarks', 'uid IN (SELECT l.uid FROM main.latott l)', "'osszevonas'", db(), 0), [now]);
        if (db() === 'hr') await run('DELETE FROM main.valtozott WHERE uid IN (SELECT uid FROM main.latott)');
        res.gone = (await run('DELETE FROM main.bookmarks WHERE uid IN (SELECT uid FROM main.latott)')).changes || 0;
        log(`  véglegesen törölt (a másikban): ${fmt(res.gone)} cikk törölve · új „látott” azonosító: ${fmt(res.latott)}`);
      }
      // 2) közös, eltérő cikkek
      let last = -1, seen = 0;
      for (;;) {
        const rows = await qRows(`SELECT m.id, ${cols.map(c => 'm.' + c).join(', ')}, ${cols.map(xCol).join(', ')}
          FROM main.bookmarks m JOIN ${ATT}.bookmarks x ON x.uid = m.uid
          WHERE m.id > ${Math.trunc(last)} AND (${DIFF()}) ORDER BY m.id LIMIT ${CHUNK}`);
        if (!rows.length) break;
        const ops = [];
        for (const r of rows) {
          const m = toObj(r, 1), x = toObj(r, 1 + cols.length);
          const rec = prim === 'other' ? resolveRows(x, m, st.cmap) : resolveRows(m, x, st.cmap);
          const sets = [], params = [];
          for (const c of cols) {
            if (c === 'uid') continue;
            if (nz(rec[c]) !== nz(m[c])) { sets.push(`${c} = ?`); params.push(rec[c] == null ? null : rec[c]); }
          }
          if (sets.length) { params.push(r[0]); ops.push({ sql: `UPDATE main.bookmarks SET ${sets.join(', ')} WHERE id = ?`, params }); }
        }
        if (ops.length) { await batchAll(ops); res.updated += ops.length; }
        last = rows[rows.length - 1][0]; seen += rows.length;
        log(`  közös, eltérő cikk átnézve: ${fmt(seen)}`, 1);
        if (rows.length < CHUNK) break;
      }
      log(`  közös cikk frissítve: ${fmt(res.updated)}`, 2);
      // 3) csak a másikban lévő cikkek
      const n0 = await qVal('SELECT COUNT(*) FROM main.bookmarks');
      await run(`INSERT INTO main.bookmarks (${cols.join(', ')}) SELECT ${cols.map(xCol).join(', ')} FROM ${ATT}.bookmarks x WHERE ${ONLY_B} ORDER BY x.id`);
      res.inserted = (await qVal('SELECT COUNT(*) FROM main.bookmarks')) - n0;
      log(`  új cikk a másik fájlból: ${fmt(res.inserted)}`);
      // 4) minden sor címkéinek egységesítése
      res.tagsFixed = await scanTags(true, n => log(`  címkék átnézve: ${fmt(n)}`, 1));
      log(`  címkék javítva: ${fmt(res.tagsFixed)} sor`, 2);
      return res;
    });
  }

  // ── felület ────────────────────────────────────────────────────────────────
  // v1.10: a megadott nevű fájl mellett a mappa IDŐBÉLYEGES csomagjai is (pl. hb_2026-12-06_0645.db – a HunterBot
  // v1.34 ilyen néven kezd új gyűjtőfájlt): mind egy listában, jelölőkkel, a legrégebbi elöl.
  st.files = [];
  const pathOf = name => `${st.dir}/${name}`;
  const prim = () => ($('mg-prim-other').checked ? 'other' : 'own');
  const chosen = () => [...document.querySelectorAll('#mg-files .mg-fchk')].filter(c => c.checked && !c.disabled).map(c => c.dataset.name);
  const keyNow = () => JSON.stringify([st.dir, chosen(), prim(), db()]);
  const okFile = () => chosen().length > 0;
  const refreshButtons = () => {
    $('merge-scan-btn').disabled = st.running;
    $('merge-preview-btn').disabled = st.running || !okFile();
    $('merge-run-btn').disabled = st.running || !okFile() || st.previewKey !== keyNow();
    $('merge-run-btn').textContent = chosen().length > 1 ? `✅ Összevonás indítása (${chosen().length} fájl)` : '✅ Összevonás indítása';
  };
  const invalidate = () => { st.previewKey = null; $('merge-preview').style.display = 'none'; refreshButtons(); };
  const reEsc = t => t.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  /** Az időbélyeges név (alap_ÉÉÉÉ-HH-NN_ÓÓPP[_n].db) rendezőkulcsa, vagy null. */
  function tsKulcs(name, base) {
    const m = new RegExp(`^${reEsc(base)}_(\\d{4}-\\d\\d-\\d\\d_\\d{4})(?:_(\\d+))?\\.db$`, 'i').exec(name);
    return m ? m[1] + '_' + String(m[2] || 1).padStart(4, '0') : null;
  }
  const athelyez = () => $('mg-athelyez').checked;

  async function scan() {
    const dir = $('merge-dir').value.trim().replace(/\/+$/, '');
    const file = $('merge-file').value.trim() || env.activeFileName();
    if (!dir) { toast('⚠️ Add meg a mappát'); return; }
    if (dir !== defaultDir) lsSet('ck_path_merge', dir); else lsDel('ck_path_merge');
    st.dir = dir; st.file = file; invalidate();
    $('merge-result').style.display = 'none';
    const base = env.activeFileName().replace(/\.db$/i, '');
    let names = [];
    try { names = ((await NATIVE.listFiles({ dir })).files || []).map(String); } catch { /* nincs ilyen mappa */ }
    const ts = names.map(n => [n, tsKulcs(n, base)]).filter(x => x[1]).sort((x, y) => (x[1] < y[1] ? -1 : 1)).map(x => x[0]);
    const lista = [file, ...ts.filter(n => n !== file)];
    st.files = [];
    for (const name of lista) {
      const f = { name, ts: !!tsKulcs(name, base), ok: false, txt: '' };
      try {
        const info = await NATIVE.checkPath({ path: pathOf(name) });
        if (!(info.exists && info.isFile)) f.txt = '✘ nincs ilyen fájl a mappában';
        else if (pathOf(name) === env.activePath()) f.txt = '✘ ez a megnyitott adatbázis maga (válassz másik mappát)';
        else { f.ok = true; f.txt = `✔ megtalálva · ${(info.size / 1048576).toFixed(info.size > 10485760 ? 0 : 1)} MB${f.ts ? ' · ⏱ időbélyeges csomag' : ''}`; }
      } catch (e) { f.txt = '✘ ' + errText(e); }
      if (f.ok || name === file) st.files.push(f);
    }
    $('mg-files').innerHTML = st.files.map((f, i) => `<div class="check-row mg-file${f.ok ? '' : ' off'}" style="border-bottom:none">` +
      `<input type="checkbox" class="mg-fchk" id="mg-f-${i}" data-name="${esc(f.name)}"${f.ok ? ' checked' : ' disabled'}>` +
      `<label for="mg-f-${i}"><span>${esc(f.name)}</span><small>${esc(f.txt)}</small></label></div>`).join('');
    document.querySelectorAll('#mg-files .mg-fchk').forEach(c => c.addEventListener('change', invalidate));
    refreshButtons();
  }

  async function doPreview() {
    const box = $('merge-preview');
    box.style.display = ''; box.innerHTML = 'Számolás…'; st.running = true; refreshButtons();
    try {
      const fc = await env.findCmap([st.dir]); st.cmap = fc.cmap; st.cmapPath = fc.path;
      const nevek = chosen(), out = [];
      for (const name of nevek) {
        if (nevek.length > 1) out.push(`<b>📂 ${esc(name)}</b>`);
        try { out.push(...(await withAttached(pathOf(name), preview))); }
        catch (e) { box.innerHTML = out.join('<br>') + (out.length ? '<br>' : '') + `❌ ${esc(name)}: ${esc(errText(e))}`; return; }
      }
      if (nevek.length > 1) out.push('<span style="color:var(--txt3)">(Fájlonként, a mostani állapothoz képest – egymás után vonódnak össze, a legrégebbivel kezdve.)</span>');
      box.innerHTML = out.join('<br>') + `<br><span style="color:var(--txt3)">${esc(st.cmapPath ? `Címke-szótár: ${st.cmapPath}` : 'Címke-szótár: nincs (tag_case_map.json)')}</span>`;
      st.previewKey = keyNow();
    } finally { st.running = false; refreshButtons(); }
  }

  async function backup() {
    const src = env.activePath(), dir = `${st.dir}/mentes`, base = env.activeFileName().replace(/\.db$/, '');
    const t = new Date();
    const stamp = `${t.getFullYear()}${pad(t.getMonth() + 1)}${pad(t.getDate())}_${pad(t.getHours())}${pad(t.getMinutes())}${pad(t.getSeconds())}`;
    const dst = `${dir}/${base}_elotte_${stamp}.db`;
    await NATIVE.copyFile({ src, dst });
    try {
      const l = await NATIVE.listFiles({ dir });
      const re = new RegExp(`^${base}_elotte_\\d{8}_\\d{6}\\.db$`);
      const names = (l.files || []).filter(n => re.test(n)).sort().reverse();
      for (const n of names.slice(2)) await NATIVE.deleteFile({ path: `${dir}/${n}` });
    } catch { /* a takarítás nem kritikus */ }
    return dst;
  }

  async function runAll() {
    if (!okFile() || st.previewKey !== keyNow()) { toast('Előbb nézd meg az előnézetet'); return; }
    const box = $('merge-result'), logEl = $('merge-log');
    const lines = []; let lastProg = false;
    const log = (t, mode = 0) => {
      if (mode && lastProg) lines[lines.length - 1] = t; else lines.push(t);
      lastProg = mode === 1; logEl.textContent = lines.join('\n');
    };
    box.className = 'box'; box.style.display = ''; logEl.textContent = '';
    st.running = true; refreshButtons();
    let fail = false;
    const nevek = chosen(), base = env.activeFileName().replace(/\.db$/i, '');
    try {
      log(`📂 ${env.activeFileName()}`);
      try {
        log('  biztonsági másolat készül…', 1);
        const dst = await backup();
        log(`  mentés: ${dst.replace(/^.*\//, '')}`, 2);
      } catch (e) { fail = true; log('  ❌ A biztonsági másolat nem sikerült: ' + errText(e) + ' – semmi nem változott'); }
      for (let i = 0; !fail && i < nevek.length; i++) {
        const name = nevek[i];
        if (nevek.length > 1) log(`\n➕ ${i + 1}/${nevek.length}: ${name}`);
        try {
          await env.naplo.withAttached(db(), () => withAttached(pathOf(name), () => mergeRun(log, prim())));
          log('  ✔ kész');
        } catch (e) {
          fail = true; log(`  ❌ ${errText(e)} – ebből a fájlból semmi nem változott` + (i < nevek.length - 1 ? '; a többi kimaradt' : ''));
          break;
        }
        if (athelyez() && tsKulcs(name, base)) {           // v1.10: az összevont csomag a beolvasva/ almappába
          try { await NATIVE.moveFile({ src: pathOf(name), dst: `${st.dir}/beolvasva/${name}` }); log(`  📁 áthelyezve: beolvasva/${name}`); }
          catch (e) { log(`  ⚠️ Nem helyezhető át (${errText(e)}) – a fájl a helyén maradt`); }
        }
      }
      box.className = 'box ' + (fail ? 'no' : 'ok');
      log(fail ? '\n⚠️ Hiba történt (lásd fent).' : nevek.length > 1 ? `\n✅ Az összevonás kész (${nevek.length} fájl).` : '\n✅ Az összevonás kész.');
      toast(fail ? '⚠️ Az összevonás hibával végzett' : '✅ Összevonás kész', 3500);
    } finally {
      st.running = false; st.previewKey = null; refreshButtons();
      try { await env.onDone(); } catch { /* nem végzetes */ }
      if (athelyez()) { const r = lines.slice(); await scan(); logEl.textContent = r.join('\n'); $('merge-result').style.display = ''; }   // az áthelyezettek eltűnnek a listából
    }
  }

  $('merge-scan-btn').onclick = scan;
  $('merge-preview-btn').onclick = () => doPreview().catch(e => { $('merge-preview').innerHTML = '❌ ' + esc(errText(e)); st.running = false; refreshButtons(); });
  $('merge-run-btn').onclick = () => runAll().catch(e => { toast('❌ ' + errText(e), 4000); st.running = false; refreshButtons(); });
  $('mg-athelyez').checked = (env.lsGet ? env.lsGet('ck_mg_athelyez', '1') : '1') === '1';
  $('mg-athelyez').addEventListener('change', () => { lsSet('ck_mg_athelyez', $('mg-athelyez').checked ? '1' : '0'); });
  $('mg-prim-own').addEventListener('change', invalidate);
  $('mg-prim-other').addEventListener('change', invalidate);
  $('merge-dir').addEventListener('input', invalidate);
  $('merge-file').addEventListener('input', invalidate);

  return {
    async open() {
      $('merge-dir').value = env.mergeDir();
      $('merge-file').value = env.activeFileName();
      $('merge-target').textContent = env.activeFileName();
      $('merge-result').style.display = 'none';
      showModal('merge-modal-overlay');
      await scan();
    },
  };
}
