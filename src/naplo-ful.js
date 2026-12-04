// ═══════════════════════════════════════════════════════════════════════════════
// Cikkek – a ⚙️ 📓 Napló fül (v1.3): a napló összesítése, ✂️ szétválasztás, 🗜 tömörítés.
// A napló logikája a naplo.js-ben van; ez csak a felület.
// ═══════════════════════════════════════════════════════════════════════════════

const MOD_LABEL = { torles: '🗑 törölve', bm: '📚 BM-be küldve', dupla: '👯 duplikáció', osszevonas: '🔀 összevonásból', latott: '✂️ szétválasztásból' };
const SRC_LABEL = { hr: '📰 HR', bm: '📚 BM', hb: '🏹 HB' };
const mb = n => (n / 1048576).toFixed(n > 10485760 ? 0 : 1) + ' MB';

/**
 * env: { $, NATIVE, DBS, DB_FILES, naplo, fmt, esc, errText, toast, getPath, backupDb, onChanged, onSizes }
 */
export function createNaploTab(env) {
  const { $, NATIVE, DBS, DB_FILES, naplo, fmt, esc, errText, toast } = env;
  let busy = false;
  let splitN = {};
  const openList = () => ['hr', 'bm', 'hb'].filter(k => DBS[k].open);

  // ── összesítés ─────────────────────────────────────────────────────────────────
  async function paintInfo() {
    const box = $('naplo-info');
    if (!naplo.isOpen()) {
      box.className = 'box no';
      box.innerHTML = `❌ A napló nincs megnyitva${naplo.error() ? ': ' + esc(naplo.error()) : ''}<br><span class="mono">${esc(naplo.path())}</span>`;
      return;
    }
    box.className = 'box'; box.textContent = 'Számolás…';
    try {
      const s = await naplo.stats();
      const bySrc = {}, byMod = {};
      let total = 0;
      for (const [src, mod, n] of s.by) { total += n; bySrc[src] = (bySrc[src] || 0) + n; byMod[mod] = (byMod[mod] || 0) + n; }
      // a címkék sorrendjében (HR elöl), utána az esetleges ismeretlenek
      const part = (obj, lab) => [...Object.keys(lab), ...Object.keys(obj).filter(k => !(k in lab))]
        .filter(k => obj[k]).map(k => `${lab[k] || esc(k || '?')}: <b>${fmt(obj[k])}</b>`).join(' · ');
      box.innerHTML = [
        `<b>${esc(naplo.path().replace(/^.*\//, ''))}</b> · ${mb(s.size)} · összesen <b>${fmt(total)}</b> cikk`,
        total ? part(bySrc, SRC_LABEL) : 'A napló még üres.',
        total ? part(byMod, MOD_LABEL) : '',
        total ? `💬 saját indoklással: <b>${fmt(s.reason)}</b> · 🤖 AI-megjegyzéssel: <b>${fmt(s.megj)}</b> · ⏳ megjegyzésre vár: <b>${fmt(s.kell)}</b>` : '',
        s.unsent ? `📤 még nem ment ki a laptopnak: <b>${fmt(s.unsent)}</b>` : '',
        `<span class="mono" style="color:var(--txt3)">${esc(naplo.path())}</span>`,
      ].filter(Boolean).join('<br>');
    } catch (e) { box.className = 'box no'; box.textContent = '❌ ' + errText(e); }
  }

  // ── ✂️ szétválasztás: a „látott” listán lévő, mégis a fájlban maradt cikkek ──────
  async function paintSplit() {
    const box = $('split-info'), btn = $('split-btn');
    const list = openList();
    if (!list.length) { box.textContent = 'Nincs megnyitott adatbázis.'; btn.disabled = true; return; }
    box.textContent = 'Számolás…'; btn.disabled = true;
    splitN = {};
    try {
      for (const k of list) splitN[k] = await naplo.splitCount(k);
      const sum = Object.values(splitN).reduce((a, b) => a + b, 0);
      box.innerHTML = list.map(k => `${DB_FILES[k]}: <b>${fmt(splitN[k])}</b> cikk`).join(' · ') +
        (sum ? '' : '<br>✔ Nincs mit szétválasztani.');
      btn.disabled = !sum || !naplo.isOpen() || busy;
      btn.textContent = sum ? `✂️ Átrakás a naplóba (${fmt(sum)} cikk)` : '✂️ Átrakás a naplóba';
    } catch (e) { box.textContent = '❌ ' + errText(e); }
  }

  // ── 🗜 tömörítés (VACUUM) ───────────────────────────────────────────────────────
  async function sizeOf(path) {
    try { const i = await NATIVE.checkPath({ path }); return i && i.exists ? i.size || 0 : 0; } catch { return 0; }
  }
  async function paintVacuum() {
    const wrap = $('vacuum-btns');
    const items = [...openList(), ...(naplo.isOpen() ? ['naplo'] : [])];
    const sizes = await Promise.all(items.map(k => sizeOf(env.getPath(k))));
    wrap.innerHTML = items.map((k, i) => `<button class="big-btn2 vac-btn" data-db="${k}"${busy ? ' disabled' : ''}>🗜 ${esc(k === 'naplo' ? 'naplo.db' : DB_FILES[k])} tömörítése (${mb(sizes[i])})</button>`).join('') ||
      '<div class="info">Nincs megnyitott fájl.</div>';
  }
  async function vacuum(dbs, log) {
    for (const k of dbs) {
      const path = env.getPath(k);
      const before = await sizeOf(path);
      log(`🗜 ${k === 'naplo' ? 'naplo.db' : DB_FILES[k]}: tömörítés… (${mb(before)})`);
      await NATIVE.exec({ db: k, sql: 'VACUUM' });
      const after = await sizeOf(path);
      if (DBS[k]) DBS[k].size = after;
      log(`   ✔ ${mb(before)} → ${mb(after)}`);
    }
    if (env.onSizes) env.onSizes();
  }
  function logger() {
    const box = $('naplo-result'); const lines = [];
    box.className = 'box'; box.style.display = ''; box.textContent = '';
    return { box, log: t => { lines.push(t); box.textContent = lines.join('\n'); } };
  }
  function setBusy(b) {
    busy = b;
    $('split-btn').disabled = b || !Object.values(splitN).some(n => n);
    document.querySelectorAll('#vacuum-btns .vac-btn').forEach(x => { x.disabled = b; });
  }

  $('vacuum-btns').addEventListener('click', async e => {
    const b = e.target.closest('.vac-btn'); if (!b || busy) return;
    const k = b.dataset.db;
    const { box, log } = logger();
    setBusy(true);
    try {
      log('Ne zárd be az appot, amíg kész nem lesz (nagy fájlnál fél-egy perc is lehet).');
      await vacuum([k], log);
      box.className = 'box ok'; toast('🗜 Tömörítés kész', 2500);
    } catch (e) { box.className = 'box no'; log('❌ ' + errText(e)); }
    finally { setBusy(false); refresh(true); }
  });

  $('split-btn').onclick = async () => {
    if (busy) return;
    const todo = Object.entries(splitN).filter(([, n]) => n);
    if (!todo.length) return;
    const lines = todo.map(([k, n]) => `${DB_FILES[k]}: ${fmt(n)} cikk`).join('\n');
    if (!confirm(`Ezek a cikkek a „látott” (véglegesen törölt / BM-be küldött) listán vannak, mégis a fájlban maradtak:\n${lines}\n\n` +
      'Átkerülnek a naplóba (karcsún, a döntésükkel és az indoklásukkal), a fájlból törlődnek. Előtte biztonsági mentés készül. Mehet?')) return;
    const { box, log } = logger();
    setBusy(true);
    const done = [];
    try {
      for (const [k] of todo) {
        log(`💾 ${DB_FILES[k]}: biztonsági mentés…`);
        try { await env.backupDb(k, true); }
        catch (e) { if (!confirm(`A(z) ${DB_FILES[k]} biztonsági mentése nem sikerült (${errText(e)}).\nFolytatod mentés nélkül?`)) { log('   ⏹ kihagyva'); continue; } }
        const n = await naplo.split(k);
        done.push(k);
        log(`✂️ ${DB_FILES[k]}: ${fmt(n)} cikk a naplóba került`);
      }
      if (done.length && confirm('Kész. A fájlok mérete csak tömörítés után csökken.\n\nTömörítsem most őket (a naplót is)? Nagy fájlnál fél-egy percig is eltarthat.')) {
        log('Ne zárd be az appot, amíg kész nem lesz.');
        await vacuum([...done, 'naplo'], log);
      }
      box.className = 'box ok'; toast('✂️ Szétválasztás kész', 3000);
    } catch (e) { box.className = 'box no'; log('❌ ' + errText(e) + ' – az adott fájlban semmi nem változott'); }
    finally {
      setBusy(false);
      if (done.length) await env.onChanged();
      refresh(true);
    }
  };

  /** keepResult: a művelet eredménye maradjon látható (különben a fül megnyitásakor eltűnik). */
  async function refresh(keepResult) {
    if (!keepResult && !busy) $('naplo-result').style.display = 'none';
    await paintInfo();
    await paintSplit();
    await paintVacuum();
  }
  return { refresh };
}
