// ═══════════════════════════════════════════════════════════════════════════════
// Cikkek – a ⚙️ 📝 Tartalom fül (v1.6): az AI-tartalomírás felülete.
//
// A munka a natív részben fut (android-extra/Tartalom.java + TartalomSzolgaltatas.java): előtér-szolgáltatás
// állandó értesítéssel, zárolt képernyővel is. Ez a fájl csak:
//   • átadja a beállításokat (AI, modell, kulcs, ár, napi keret, szálak, szövegkorlát, témák, cél-adatbázis)
//     – NATIVE.tartalomBeallit; a beállítások a telefonon, az app saját tárhelyén vannak (a kulcs is)
//   • ▶ Indítás / ⏸ Szünet / ⏹ Leállítás, 🧪 Próba egy cikken (mentés nélkül, modell-összehasonlításhoz)
//   • kiírja az állapotot, a költséget, a legutóbbi cikkeket és az előzményeket
//   • ↻ a hibás cikkek visszatétele a sorba (a cél-adatbázisban)
//   • a statisztika-sorban: 📝 a futás közben kész cikkek száma
// ═══════════════════════════════════════════════════════════════════════════════

/** Ajánlott modellek, árral ($ / 1 millió token: be / ki). null: az árat neked kell beírnod. */
export const MODELLEK = {
  openai: [
    { m: 'gpt-4.1-mini', be: 0.40, ki: 1.60, n: 'jó minőség – a laptopon is ez ment' },
    { m: 'gpt-4.1-nano', be: 0.10, ki: 0.40, n: 'kb. negyedannyiba kerül, gyengébb' },
    { m: 'gpt-5-mini', be: 0.25, ki: 2.00, n: '„gondolkodó”: lassabb, több kimenő token' },
    { m: 'gpt-5-nano', be: 0.05, ki: 0.40, n: '„gondolkodó”, olcsó' },
  ],
  gemini: [
    { m: 'gemini-3.5-flash-lite', be: 0, ki: 0, n: 'ingyenes szinten 0 (napi korláttal) · fizetősen 0,30 / 2,50' },
  ],
  claude: [
    { m: 'claude-haiku-5-5', be: null, ki: null, n: 'az árat írd be az Anthropic árlistája szerint' },
    { m: 'claude-sonnet-5-5', be: null, ki: null, n: 'drága – inkább csak próbára' },
  ],
};
export const AI_NEV = { openai: 'OpenAI (GPT)', gemini: 'Google Gemini', claude: 'Anthropic Claude' };
const EGYENI = '__egyeni__';

/** mikrodollár → „$0,163” (10 $ felett két tizedes) */
export const dollar = m => '$' + (Number(m || 0) / 1e6).toFixed(Number(m || 0) >= 1e7 ? 2 : 3).replace('.', ',');
const pad = n => String(n).padStart(2, '0');
const hhmm = ms => { const d = new Date(ms); return `${pad(d.getHours())}:${pad(d.getMinutes())}`; };
function mikor(ms) {
  if (!ms) return '–';
  const d = new Date(ms), ma = new Date();
  const nap = d.toDateString() === ma.toDateString() ? 'ma' : `${d.getMonth() + 1}.${pad(d.getDate())}.`;
  return `${nap} ${hhmm(ms)}`;
}
const tartam = ms => { const s = Math.round(ms / 1000); return s >= 3600 ? `${Math.floor(s / 3600)} ó ${Math.floor(s % 3600 / 60)} p` : s >= 60 ? `${Math.floor(s / 60)} p ${s % 60} mp` : `${s} mp`; };
const ezer = n => { n = Number(n || 0); return n >= 1e6 ? (n / 1e6).toFixed(1).replace('.', ',') + ' M' : n >= 1e4 ? Math.round(n / 1000) + ' e' : String(n); };
const egeszVagy = (v, a, b) => { const n = Number(String(v ?? '').trim()); return Number.isInteger(n) && n >= a && n <= b ? n : null; };
const arVagy = v => { const s = String(v ?? '').trim().replace(',', '.'); if (s === '') return null; const n = Number(s); return Number.isFinite(n) && n >= 0 && n < 1000 ? n : null; };

/** A cél-adatbázis feldolgozandó cikkei (ugyanaz a feltétel, mint a TartalomSzolgaltatas-ban). */
export const FELTETEL = {
  hr: "(ai_status = '' OR ai_status IS NULL) AND COALESCE(url, '') <> ''",
  bm: "TRIM(COALESCE(note, '')) = '' AND COALESCE(ai_status, '') NOT LIKE 'HIBA%' AND COALESCE(url, '') <> ''",
};

/**
 * env: { $, NATIVE, toast, fmt, esc, errText, lsGet, lsSet, getPath, q, run, isDbOpen(db), dbFile(db),
 *        isTabVisible, openTab, onKesz }
 */
export function createTartalomTab(env) {
  const { $, NATIVE, toast, fmt, esc, errText, lsGet, lsSet } = env;
  let all = null;                 // a legutóbbi tartalomAllapot / esemény
  let proba = null;               // a legutóbbi próba cikke (🔁 ugyanez másik modellel)
  let pollTimer = null;
  let szamlalo = null;            // a cél-adatbázis számai
  let probaFolyik = false;
  const nincsNativ = () => typeof NATIVE.tartalomAllapot !== 'function';

  // ── a modell-árak: modellenként megjegyezve (localStorage), alapból a MODELLEK szerint ──────────
  const arak = () => { try { return JSON.parse(lsGet('ck_tt_arak', '{}')) || {}; } catch { return {}; } };
  function arModell(m) {
    const a = arak()[m];
    if (a && a.length === 2) return a;
    for (const l of Object.values(MODELLEK)) { const x = l.find(y => y.m === m); if (x) return [x.be, x.ki]; }
    return [null, null];
  }
  const egyeniModellek = ai => { try { return JSON.parse(lsGet('ck_tt_egyeni_' + ai, '[]')) || []; } catch { return []; } };

  async function beallit(o) {
    if (nincsNativ()) return null;
    try {
      all = await NATIVE.tartalomBeallit({ hrPath: env.getPath('hr'), bmPath: env.getPath('bm'), ...o });
      return all;
    } catch (e) { toast('⚠️ ' + errText(e), 4000); return null; }
  }
  async function frissitAllapot() {
    if (nincsNativ()) return null;
    try { all = await NATIVE.tartalomAllapot(); } catch { /* marad a régi */ }
    paintStat();
    return all;
  }

  // ── események a natív résztől (2 mp-enként, amíg fut; a végén „vege”) ─────────────────────────
  function esemeny(ev) {
    if (!ev) return;
    const voltFut = all && all.fut;
    all = ev;
    if (ev.tipus === 'vege') {
      all.fut = false;
      toast(`📝 Tartalomírás vége: ${fmt(ev.futKesz || 0)} kész · ${fmt(ev.futHibas || 0)} hibás${ev.ok ? ' · ' + ev.ok : ''}`, 5000);
      if (env.onKesz) env.onKesz();
      if (env.isTabVisible()) refresh(); else paintStat();
      return;
    }
    if (!voltFut && ev.fut && env.onKesz) env.onKesz();
    paintStat();
    if (env.isTabVisible()) paintFutas();
  }
  try { NATIVE.addListener('tartalom', esemeny); } catch { /* böngészőben nincs */ }

  // ── statisztika-sor: 📝 ──────────────────────────────────────────────────────────────────────
  function paintStat() {
    const el = $('stat-tt'); if (!el) return;
    if (!all || !all.fut) { el.textContent = ''; return; }
    el.innerHTML = `📝 <b>${fmt(all.futKesz || 0)}</b>${all.szunet ? ' ⏸' : all.netVar ? ' 📡' : ''}`;
  }

  // ── a fül: állapot ───────────────────────────────────────────────────────────────────────────
  function paintFutas() {
    const box = $('tt-status');
    if (nincsNativ()) { box.className = 'box no'; box.textContent = 'A tartalomíráshoz az új (v1.6) APK kell.'; return; }
    const a = all || {};
    const keret = a.napiKeret || 3000;
    const ma = `ma: <b>${fmt(a.napDb || 0)}</b> / ${fmt(keret)} cikk · ${dollar(a.napMikro)}`;
    if (a.fut) {
      const fej = a.szunet ? '⏸ Szünet' : a.netVar ? '📡 Nincs internet – várakozik' : '▶ Fut';
      box.className = 'box ok';
      box.innerHTML = `${fej} · ${esc(a.futCel === 'bm' ? 'bm.db' : 'hr.db')} · ${esc(a.modell || '')}<br>` +
        `Ez a futás: <b>${fmt(a.futKesz || 0)}</b> kész · ${fmt(a.futHibas || 0)} hibás · ${dollar(a.futMikro)} · ${esc(tartam(Date.now() - (a.kezdet || Date.now())))}` +
        (a.marad >= 0 ? `<br>Hátra: ${fmt(a.marad)}${a.temabol ? ` (🎯 témából: ${fmt(a.temabol)})` : ''}` : '') +
        `<br>${ma}` +
        (a.allapot && !/^Fut/.test(a.allapot) ? `<br>${esc(a.allapot)}` : '') +
        (a.most ? `<br><span class="tt-most">${esc(a.most).replace(/\n/g, '<br>')}</span>` : '');
    } else {
      let u = null; try { u = JSON.parse(a.utolso || 'null'); } catch { /* nincs */ }
      box.className = 'box' + (u && u.hiba ? ' no' : '');
      box.innerHTML = `⏹ Nem fut · ${ma}` + (u ? `<br>Legutóbb (${esc(mikor(u.kezdet))}, ${esc(u.cel)}): ${fmt(u.kesz)} kész · ${fmt(u.hibas)} hibás · ${dollar(u.mikro)} · ${esc(tartam(u.ms))}<br>${esc(u.ok || '')}` : '');
    }
    $('tt-start').style.display = a.fut ? 'none' : '';
    $('tt-futgombok').style.display = a.fut ? '' : 'none';
    $('tt-pause').textContent = a.szunet ? '▶ Tovább' : '⏸ Szünet';
    $('tt-start').disabled = nincsNativ();
    $('tt-proba-uj').disabled = $('tt-proba-ujra').disabled = probaFolyik || nincsNativ();
    paintNaplo();
    if (a.fut && env.isTabVisible() && !pollTimer) {
      pollTimer = setInterval(async () => {
        if (!env.isTabVisible()) { clearInterval(pollTimer); pollTimer = null; return; }
        await frissitAllapot();
        if (all && !all.fut) { clearInterval(pollTimer); pollTimer = null; refresh(); return; }
        paintFutas();
      }, 3000);
    }
  }

  function paintNaplo() {
    let l = []; try { l = JSON.parse((all && all.naplo) || '[]'); } catch { /* nincs */ }
    $('tt-naplo').innerHTML = l.slice(0, 30).map(x => `<div class="gy-row${x.j === '❌' || x.j === '⚠️' ? ' err' : ''}">` +
      `<span class="gy-n">${esc(x.j)} ${esc(x.c)}</span><span class="tt-ido">${esc(hhmm(x.t))}</span>` +
      (x.i ? `<span class="gy-t">${esc(x.i)}</span>` : '') + '</div>').join('');
  }

  function paintKoltseg() {
    const a = all || {};
    $('tt-koltseg').innerHTML =
      `Ma: <b>${dollar(a.napMikro)}</b> · ${fmt(a.napDb || 0)} cikk (${fmt(a.napHibas || 0)} hibás) · ${ezer(a.napBe)} / ${ezer(a.napKi)} token<br>` +
      `Összesen: <b>${dollar(a.osszMikro)}</b> · ${fmt(a.osszDb || 0)} cikk (${fmt(a.osszHibas || 0)} hibás) · ${ezer(a.osszBe)} / ${ezer(a.osszKi)} token` +
      (a.osszDb > 0 && a.osszMikro > 0 ? `<br>Átlag: ${dollar(a.osszMikro / a.osszDb)} / cikk · ${dollar(a.osszMikro / a.osszDb * 1000)} / 1000 cikk` : '');
  }

  function paintElozmeny() {
    let el = []; try { el = JSON.parse((all && all.elozmeny) || '[]'); } catch { /* nincs */ }
    $('tt-elozmeny').innerHTML = el.length ? el.slice(0, 12).map(o =>
      `${esc(mikor(o.kezdet))} · ${esc(o.cel)} · ${fmt(o.kesz)} kész · ${fmt(o.hibas)}✘ · ${dollar(o.mikro)} · ${esc(tartam(o.ms))} · ${esc(o.modell)}<br><span style="color:var(--txt3)">${esc(o.ok)}</span>`).join('<br>')
      : 'Még nincs.';
  }

  // ── a fül: beállítások ───────────────────────────────────────────────────────────────────────
  function paintAi() {
    const a = all || {};
    const ai = a.ai || 'openai';
    $('tt-ai').value = ai;
    const sel = $('tt-modell');
    const lista = [...MODELLEK[ai].map(x => x.m), ...egyeniModellek(ai).filter(m => !MODELLEK[ai].some(x => x.m === m))];
    const m = a.modell || MODELLEK[ai][0].m;
    if (!lista.includes(m)) lista.push(m);
    sel.innerHTML = lista.map(x => `<option value="${esc(x)}">${esc(x)}</option>`).join('') + `<option value="${EGYENI}">✏️ Egyéni modellnév…</option>`;
    sel.value = m;
    $('tt-egyeni-sor').style.display = 'none';
    const info = Object.values(MODELLEK).flat().find(x => x.m === m);
    $('tt-modell-info').textContent = info ? info.n : 'egyéni modell – az árát írd be lent';
    const k = (a.kulcsok || {})[ai] || '';
    $('tt-kulcs-info').innerHTML = k ? `✔ Mentett ${esc(AI_NEV[ai])}-kulcs: <span class="mono">${esc(k)}</span>` : `✘ Nincs mentett ${esc(AI_NEV[ai])}-kulcs`;
    $('tt-kulcs-info').className = 'box' + (k ? ' ok' : ' no');
    $('tt-kulcs-del').style.display = k ? '' : 'none';
    $('tt-kulcs').value = '';
    $('tt-ar-be').value = a.arBe != null ? String(+Number(a.arBe).toFixed(4)).replace('.', ',') : '';
    $('tt-ar-ki').value = a.arKi != null ? String(+Number(a.arKi).toFixed(4)).replace('.', ',') : '';
    $('tt-keret').value = a.napiKeret || 3000;
    $('tt-szal').value = a.szalak || 2;
    $('tt-korlat').value = a.szovegKorlat || 8000;
    if (document.activeElement !== $('tt-temak')) $('tt-temak').value = a.temak || '';
    const cel = a.cel || 'hr';
    $('tt-cel-hr').classList.toggle('on', cel === 'hr');
    $('tt-cel-bm').classList.toggle('on', cel === 'bm');
    $('tt-futas-info').style.display = a.fut ? '' : 'none';
  }

  async function paintCel() {
    const cel = (all && all.cel) || 'hr';
    const box = $('tt-cel-info');
    $('tt-hibas-db').textContent = env.dbFile(cel);
    if (!env.isDbOpen(cel)) { box.className = 'box no'; box.textContent = `A ${env.dbFile(cel)} nincs megnyitva az appban – a számok nem látszanak (a tartalomírás ettől még működik, ha a fájl megvan).`; szamlalo = null; return; }
    box.className = 'box'; box.textContent = 'Számolás…';
    try {
      const r = (await env.q(cel, `SELECT SUM(CASE WHEN ${FELTETEL[cel]} THEN 1 ELSE 0 END), ` +
        `SUM(CASE WHEN ${FELTETEL[cel]} AND COALESCE(decision, '') = '' THEN 1 ELSE 0 END), ` +
        "SUM(CASE WHEN ai_status = 'OK' THEN 1 ELSE 0 END), SUM(CASE WHEN ai_status LIKE 'HIBA%' THEN 1 ELSE 0 END), COUNT(*) FROM bookmarks"))[0] || [];
      szamlalo = { hatra: +r[0] || 0, eldontetlen: +r[1] || 0, ok: +r[2] || 0, hibas: +r[3] || 0, osszes: +r[4] || 0 };
      box.innerHTML = `Feldolgozandó: <b>${fmt(szamlalo.hatra)}</b> (ebből eldöntetlen: ${fmt(szamlalo.eldontetlen)})<br>` +
        `Kész: ${fmt(szamlalo.ok)} · hibás: ${fmt(szamlalo.hibas)} · összes cikk: ${fmt(szamlalo.osszes)}` +
        (szamlalo.hatra && all && all.napiKeret ? `<br>A napi ${fmt(all.napiKeret)} cikkes kerettel kb. ${fmt(Math.ceil(szamlalo.hatra / all.napiKeret))} nap` : '');
      $('tt-hibas').disabled = !szamlalo.hibas;
      $('tt-hibas').textContent = szamlalo.hibas ? `↻ A ${fmt(szamlalo.hibas)} hibás cikk vissza a sorba` : '↻ Nincs hibás cikk';
    } catch (e) { box.className = 'box no'; box.textContent = '❌ ' + errText(e); }
  }

  async function refresh() {
    if (nincsNativ()) { paintFutas(); return; }
    await beallit({});                      // az útvonalak (a ⚙️ 📂 Fájlok szerint)
    await frissitAllapot();
    paintAi(); paintFutas(); paintKoltseg(); paintElozmeny();
    await paintCel();
  }

  // ── vezérlők ────────────────────────────────────────────────────────────────────────────────
  $('tt-ai').onchange = async () => {
    const ai = $('tt-ai').value;
    const m = lsGet('ck_tt_modell_' + ai, '') || MODELLEK[ai][0].m;
    const [be, ki] = arModell(m);
    await beallit({ ai, modell: m, ...(be != null ? { arBe: be, arKi: ki } : {}) });
    paintAi();
    toast(`🤖 ${AI_NEV[ai]} · ${m}`, 2000);
  };
  async function modellValaszt(m) {
    const ai = $('tt-ai').value;
    lsSet('ck_tt_modell_' + ai, m);
    const [be, ki] = arModell(m);
    await beallit({ ai, modell: m, ...(be != null ? { arBe: be, arKi: ki } : {}) });
    paintAi();
    if (be == null) toast('💲 Ennek a modellnek az árát írd be lent ($ / 1 millió token)', 3500);
  }
  $('tt-modell').onchange = () => {
    if ($('tt-modell').value === EGYENI) { $('tt-egyeni-sor').style.display = ''; $('tt-egyeni').focus(); return; }
    modellValaszt($('tt-modell').value);
  };
  $('tt-egyeni-ok').onclick = async () => {
    const m = $('tt-egyeni').value.trim();
    if (!/^[A-Za-z0-9._:\-/]+$/.test(m)) { toast('⚠️ Írd be a modell pontos nevét (pl. gpt-4.1-mini)', 3000); return; }
    const ai = $('tt-ai').value;
    const l = egyeniModellek(ai); if (!l.includes(m)) { l.push(m); lsSet('ck_tt_egyeni_' + ai, JSON.stringify(l)); }
    $('tt-egyeni').value = '';
    await modellValaszt(m);
  };
  $('tt-kulcs-save').onclick = async () => {
    const k = $('tt-kulcs').value.trim();
    if (k.length < 10) { toast('⚠️ Ez nem tűnik API-kulcsnak', 2500); return; }
    await beallit({ kulcs: k, kulcsAi: $('tt-ai').value });
    paintAi(); toast('🔑 Kulcs elmentve (csak ezen a telefonon, az app saját tárhelyén)', 3000);
  };
  $('tt-kulcs-del').onclick = async () => {
    if (!confirm(`Törlöd a mentett ${AI_NEV[$('tt-ai').value]}-kulcsot?`)) return;
    await beallit({ kulcs: '', kulcsAi: $('tt-ai').value });
    paintAi(); toast('🗑 Kulcs törölve');
  };
  $('tt-ar-apply').onclick = async () => {
    const be = arVagy($('tt-ar-be').value), ki = arVagy($('tt-ar-ki').value);
    if (be == null || ki == null) { toast('⚠️ Két nemnegatív számot írj ($ / 1 millió token), pl. 0,40 és 1,60', 3500); return; }
    const m = $('tt-modell').value, a = arak(); a[m] = [be, ki]; lsSet('ck_tt_arak', JSON.stringify(a));
    await beallit({ arBe: be, arKi: ki }); paintAi(); paintKoltseg();
    toast(`💲 ${m}: ${String(be).replace('.', ',')} / ${String(ki).replace('.', ',')} $ / 1M token${all && all.fut ? ' (a következő indítástól)' : ''}`, 3000);
  };
  // −/+ léptetők (data-tt="mező:lépés"), a beírt érték a ✔ gombbal
  const LEPTETO = { keret: ['tt-keret', 1, 100000, 'napiKeret'], szal: ['tt-szal', 1, 4, 'szalak'], korlat: ['tt-korlat', 1000, 50000, 'szovegKorlat'] };
  document.querySelectorAll('[data-tt]').forEach(btn => btn.addEventListener('click', () => {
    const [mezo, lepes] = btn.dataset.tt.split(':');
    const [id, a, b] = LEPTETO[mezo];
    const v = egeszVagy($(id).value, a, b) ?? a;
    $(id).value = Math.max(a, Math.min(b, v + Number(lepes)));
  }));
  document.querySelectorAll('[data-tt-ok]').forEach(btn => btn.addEventListener('click', async () => {
    const [id, a, b, kulcs] = LEPTETO[btn.dataset.ttOk];
    const v = egeszVagy($(id).value, a, b);
    if (v == null) { toast(`⚠️ ${fmt(a)} és ${fmt(b)} közötti egész számot írj`, 3000); paintAi(); return; }
    await beallit({ [kulcs]: v }); paintAi(); paintCel();
    const elo = kulcs === 'szalak' && all && all.fut ? ' (a következő indítástól)' : '';
    toast(`✔ ${kulcs === 'napiKeret' ? 'Napi keret' : kulcs === 'szalak' ? 'Párhuzamos szálak' : 'Szövegkorlát'}: ${fmt(v)}${elo}`, 2500);
  }));
  $('tt-temak-apply').onclick = async () => {
    await beallit({ temak: $('tt-temak').value.trim() });
    paintAi();
    toast($('tt-temak').value.trim() ? `🎯 Témák mentve${all && all.fut ? ' – a futó sor is átrendeződik' : ''}` : '🎯 Témák törölve – véletlen sorrend', 3000);
  };
  for (const cel of ['hr', 'bm']) {
    $('tt-cel-' + cel).onclick = async () => {
      await beallit({ cel });
      paintAi(); await paintCel();
      if (all && all.fut && all.futCel !== cel) toast('A futó tartalomírás a ' + env.dbFile(all.futCel) + '-n marad – az új cél a következő indítástól', 3500);
    };
  }

  async function ertesitesKell() {
    try { const r = await NATIVE.ertesitesEngedely(); if (r && !r.granted) toast('🔔 Engedélyezd az értesítést – abban látod, hol tart', 3500); } catch { /* régi Android */ }
  }
  $('tt-start').onclick = async () => {
    if (nincsNativ()) return;
    const a = await beallit({});
    if (!a) return;
    if (!(a.kulcsok || {})[a.ai]) { toast(`🔑 Előbb mentsd el a ${AI_NEV[a.ai]}-kulcsot`, 3500); return; }
    await ertesitesKell();
    try {
      await NATIVE.tartalomIndit();
      toast(`📝 Tartalomírás indul: ${env.dbFile(a.cel)} · ${a.modell}`, 3000);
      setTimeout(() => frissitAllapot().then(paintFutas), 1500);
    } catch (e) { toast('⚠️ ' + errText(e), 4500); }
  };
  $('tt-pause').onclick = async () => {
    try { await NATIVE.tartalomSzunet({ be: !(all && all.szunet) }); await frissitAllapot(); paintFutas(); } catch (e) { toast('⚠️ ' + errText(e), 3000); }
  };
  $('tt-stop').onclick = async () => {
    try { await NATIVE.tartalomLeallit(); toast('⏹ Leáll: a folyamatban lévő cikkek után', 3000); } catch (e) { toast('⚠️ ' + errText(e), 3000); }
  };

  async function probaFuttat(ugyanaz) {
    if (nincsNativ()) return;
    const a = await beallit({});
    if (!a) return;
    if (!(a.kulcsok || {})[a.ai]) { toast(`🔑 Előbb mentsd el a ${AI_NEV[a.ai]}-kulcsot`, 3500); return; }
    const box = $('tt-proba-res');
    box.style.display = ''; box.className = 'box';
    box.innerHTML = `⏳ ${ugyanaz && proba ? 'Ugyanez a cikk' : 'Egy véletlen cikk'} · ${esc(a.modell)}…`;
    probaFolyik = true;
    $('tt-proba-uj').disabled = $('tt-proba-ujra').disabled = true;
    try {
      const r = await NATIVE.tartalomProba(ugyanaz && proba ? { url: proba.url, cim: proba.cim, forras: proba.forras } : {});
      proba = { url: r.url, cim: r.cim, forras: r.forras };
      const fej = `<b>${esc(r.cim || r.url)}</b><br><span class="mono" style="font-size:11px;word-break:break-all">${esc(r.url)}</span><br>` +
        `🤖 ${esc(r.modell)} · ${esc(tartam(r.ms || 0))}${r.tokenBe ? ` · ${fmt(r.tokenBe)} / ${fmt(r.tokenKi)} token · ${dollar(r.mikro)}` : ''}`;
      if (r.ok) {
        box.className = 'box ok';
        box.innerHTML = fej + `<div class="tt-pr"><b>Cím:</b> ${esc(r.eredetiCim)}<br><b>Dátum:</b> ${esc(r.pubDatum || '–')}<br><b>Kategória:</b> ${esc(r.kategoria)}<br>` +
          `<b>Címkék:</b> ${esc(r.cimkek)}<br><b>Összefoglaló:</b> ${esc(r.osszefoglalo)}</div>` +
          `<span style="color:var(--txt3);font-size:11px">Letöltés ${esc(tartam(r.msLetoltes || 0))} · AI ${esc(tartam(r.msAI || 0))} · ${fmt(r.szovegHossz || 0)} karakter szöveg · nincs elmentve</span>`;
      } else {
        box.className = 'box no';
        box.innerHTML = fej + `<br>${esc(r.hiba || 'hiba')}`;
      }
      $('tt-proba-ujra').style.display = '';
      await frissitAllapot(); paintKoltseg();
    } catch (e) { box.className = 'box no'; box.textContent = '❌ ' + errText(e); }
    probaFolyik = false;
    $('tt-proba-uj').disabled = $('tt-proba-ujra').disabled = false;
  }
  $('tt-proba-uj').onclick = () => probaFuttat(false);
  $('tt-proba-ujra').onclick = () => probaFuttat(true);

  $('tt-hibas').onclick = async () => {
    const cel = (all && all.cel) || 'hr';
    if (!env.isDbOpen(cel) || !szamlalo || !szamlalo.hibas) return;
    if (!confirm(`A ${env.dbFile(cel)} ${fmt(szamlalo.hibas)} hibás cikke (HIBA: …) visszakerül a sorba, és a következő futás újra megpróbálja őket.\n\nFolytatod?`)) return;
    try {
      const r = await env.run(cel, "UPDATE bookmarks SET ai_status = '', ai_date = '' WHERE ai_status LIKE 'HIBA%'");
      toast(`↻ ${fmt((r && r.changes) || szamlalo.hibas)} cikk vissza a sorba${all && all.fut ? ' – a következő indításkor kerülnek sorra' : ''}`, 3500);
      await paintCel();
    } catch (e) { toast('❌ ' + errText(e), 4000); }
  };

  const statEl = $('stat-tt');
  if (statEl) statEl.addEventListener('click', () => env.openTab('tartalom'));
  document.addEventListener('visibilitychange', () => { if (!document.hidden) frissitAllapot().then(() => { if (env.isTabVisible()) { paintFutas(); paintKoltseg(); } }); });

  return { refresh, frissitAllapot, paintStat };
}
