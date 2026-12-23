// ═══════════════════════════════════════════════════════════════════════════════
// Cikkek – 🤖 BESOROLÁS AI-VAL (v1.22) a ⚙️ 🗂 fülön: a Claude a cím, a webcím és
// (v1.22.1, választhatóan) a címkék és a tartalom alapján, csak a zárt listáról választ;
// tartalom nem készül. Egyszerre egy kiválasztott adatbázis, a beírt darabszámig (a legújabbtól visszafelé).
//   🧪 próba: 500 véletlen cikk azonnal, a kulcsszavas és az AI-s eredmény egymás mellett; beírás csak kérésre
//   ▶ éles:  kötegben (fél ár); az eredményt a KotegWorker negyedóránként nézi és írja be, bezárt appnál is
// A munka natív: android-extra/KategoriaAI.java
// ═══════════════════════════════════════════════════════════════════════════════
import { katLista } from './kategoria-ful.js';
import { MODELLEK, dollar } from './tartalom-ful.js';

// amíg nincs mért fogyasztás: óvatos becslés (token / cikk, 50 cikk egy kérésben, a listával együtt)
// – adatbázisonként és fokozatonként: a hr.db-ben alig van tartalom, a bm / hb cikkeinek nagy részénél van
const ALAP_BE = { hr: [140, 143, 148], bm: [140, 175, 310], hb: [140, 175, 310] }, ALAP_KI = 20;
const PROBA_DB = 500, LEPES = 1000, MAX_DB = 1000000;
const arSz = m => (m == null ? 'ismeretlen ár' : m < 1000 ? '< $0,001' : dollar(m));
const MIT_NEV = ['cím', 'cím + címkék', 'cím + címkék + tartalom'];
const pad = n => String(n).padStart(2, '0');
const mikor = ms => { const d = new Date(ms); return ms ? `${d.getMonth() + 1}.${pad(d.getDate())}. ${pad(d.getHours())}:${pad(d.getMinutes())}` : '–'; };

/** Egy próba-sor besorolása: ugyanaz | reszben | mas | nincs (az AI nem adott / „egyik sem illik”) */
export function probaTipus(s) {
  if (s.uj === '?' || !s.uj) return 'nincs';
  const a = katLista(s.regi), b = katLista(s.uj), kozos = b.filter(x => a.includes(x)).length;
  return kozos === a.length && kozos === b.length ? 'ugyanaz' : kozos ? 'reszben' : 'mas';
}

/** env: { $, NATIVE, toast, fmt, esc, errText, lsGet, lsSet, getPath, openDbs, act, DB_FILES, DB_NAMES, listaUt, var(db), isTabVisible, showModal, closeModal, onValtozas, frissit } */
export function createKategoriaAi(env) {
  const { $, NATIVE, toast, fmt, esc, errText, lsGet, lsSet, getPath, openDbs, DB_FILES, DB_NAMES } = env;
  let all = null, db = '', proba = null, nezet = 'elter', uzenet = '', uzHiba = false;
  const nincsNativ = () => typeof NATIVE.kategoriaAiIndit !== 'function';
  const darab = () => { const n = Math.round(Number(String($('kai-darab').value).replace(/\s/g, ''))); return Number.isFinite(n) && n >= 1 && n <= MAX_DB ? n : null; };
  const kotegek = () => { try { return JSON.parse((all && all.kotegek) || '[]') || []; } catch { return []; } };
  const futKoteg = k => ['in_progress', 'canceling', 'ended'].includes(k.statusz);

  // ── modell és ár (ugyanaz a megjegyzett ár, mint a 📝 / 🧭 fülön) ──
  const sajat = () => { try { return JSON.parse(lsGet('ck_tt_arak', '{}')) || {}; } catch { return {}; } };
  function modellek() {
    let e = []; try { e = JSON.parse(lsGet('ck_tt_egyeni_claude', '[]')) || []; } catch { /* nincs */ }
    return [...new Set([...MODELLEK.claude.map(x => x.m), ...e])];
  }
  const modell = () => { const m = lsGet('ck_kai_modell', ''); return modellek().includes(m) ? m : MODELLEK.claude[0].m; };
  function ar(m) {
    const a = sajat()[m]; if (a && a.length === 2) return a.map(Number);
    const x = MODELLEK.claude.find(y => y.m === m); return x ? [x.be, x.ki] : null;
  }
  // mit kapjon meg az AI: 0 = csak cím · 1 = + címkék · 2 = + címkék és tartalom
  const mit = () => { const n = Number(lsGet('ck_kai_mit', '1')); return [0, 1, 2].includes(n) ? n : 1; };
  const mert = () => { const a = all && all.atlag && all.atlag[db + mit()]; const x = a ? String(a).split('|').map(Number) : []; return x.length === 2 && x[0] > 0 ? x : null; };
  /** Becsült ár mikrodollárban; koteg = fél ár. null: nem ismert a modell ára. */
  function becsles(n, koteg) {
    const a = ar(modell()); if (!a) return null;
    const [be, ki] = mert() || [(ALAP_BE[db] || ALAP_BE.hr)[mit()], ALAP_KI];
    return n * (be * a[0] + ki * a[1]) / (koteg ? 2 : 1);
  }

  async function refresh() {
    if (!openDbs().includes(db)) db = openDbs().includes(lsGet('ck_kai_db', '')) ? lsGet('ck_kai_db', '') : env.act();
    if (!$('kai-darab').value) $('kai-darab').value = lsGet('ck_kai_darab', '1000');
    $('kai-biz').checked = lsGet('ck_kai_biz') === '1';
    if (!nincsNativ()) { try { all = await NATIVE.kategoriaAiAllapot(); } catch { /* marad */ } }
    paint();
  }
  function paint() {
    $('kai-db').innerHTML = openDbs().map(k => `<button data-kai="${k}" class="${k === db ? 'on' : ''}">${DB_NAMES[k]}</button>`).join('');
    $('kai-modell').innerHTML = modellek().map(m => `<option value="${esc(m)}">${esc(m)}</option>`).join('');
    $('kai-modell').value = modell();
    const a = all || {}, fut = !!a.fut, var_ = env.var(db), var2 = kotegek().some(k => futKoteg(k) && k.cel === db);
    document.querySelectorAll('#kai-mit [data-kaim]').forEach(b => b.classList.toggle('on', Number(b.dataset.kaim) === mit()));
    $('kai-mit-info').textContent = ['A legolcsóbb, de a cím néha félrevezető.', 'A címkék röviden a lényeget adják. Ahol nincs címke, de van tartalom, ott a tartalom elejét kapja meg.', 'A legpontosabb alap, de a legdrágább is: az összefoglaló eleje is kimegy.'][mit()];
    paintBecsles();
    $('kai-proba').disabled = fut; $('kai-indit').disabled = fut || var2;
    $('kai-indit').textContent = var2 ? '⏳ Már dolgozik ezen egy köteg' : '▶ Indítás';
    $('kai-stop').style.display = fut ? '' : 'none';
    const b = $('kai-allapot');
    const sz = fut ? `⏳ ${a.most || 'Indul…'}` : uzenet || (a.kulcs === false ? '🔑 Nincs mentett Claude-kulcs (⚙️ 🧠 AI-beállítások).' : '');
    b.style.display = sz ? '' : 'none'; b.className = 'box' + (!fut && uzHiba ? ' no' : ''); b.textContent = sz;
    $('kai-var').textContent = var_ == null ? '' : `${DB_FILES[db]}: az AI még nem látta ${fmt(var_)} cikket.`;
    $('kai-eredm').style.display = a.proba ? '' : 'none';
    const l = kotegek();
    $('kai-kotegek').innerHTML = l.slice(0, 10).map(k => `<div class="gy-row tt-hk${k.statusz === 'hiba' ? ' err' : ''}"><span class="gy-n">📦 ${esc(mikor(k.kuldve))} · ${esc(DB_FILES[k.cel] || k.cel)} · ${fmt(k.db)} cikk</span>` +
      `<span class="gy-u">${futKoteg(k) ? '⏳' : k.statusz === 'feldolgozva' ? '✅' : '❌'}</span>` + (k.statusz === 'in_progress' ? `<button class="tt-hk-btn" data-kail="${esc(k.id)}" title="Lemondás">✖</button>` : '<span></span>') +
      `<span class="gy-t">${k.statusz === 'feldolgozva' ? `${fmt(k.kesz)} besorolva · ${fmt(k.vissza)} kimaradt · ${dollar(k.mikro)}` : k.statusz === 'canceling' ? 'lemondás folyamatban' : k.statusz === 'hiba' ? 'hiba' : 'a Claude dolgozik rajta'}${k.uzenet ? ' · ' + esc(k.uzenet) : ''}</span></div>`).join('');
    $('kai-ell').style.display = l.some(futKoteg) ? '' : 'none';
  }
  function paintBecsles() {
    const n = darab(), v = env.var(db);
    if (!n) { $('kai-becs').textContent = `⚠️ Írj be egy számot 1 és ${fmt(MAX_DB)} között`; return; }
    const m = v == null ? n : Math.min(n, v), b = becsles(m, true);
    $('kai-becs').innerHTML = `Becslés: <b>${fmt(m)}</b> cikk ≈ <b>${esc(arSz(b))}</b> · próba ≈ ${esc(arSz(becsles(PROBA_DB, false)))}` +
      `<br><small>${mert() ? 'A mért fogyasztás alapján.' : 'Előzetes becslés – a próba után a mért fogyasztással számol.'}</small>`;
  }

  // ── beállítások ──
  $('kai-db').addEventListener('click', e => { const b = e.target.closest('[data-kai]'); if (b) { db = b.dataset.kai; lsSet('ck_kai_db', db); uzenet = ''; paint(); } });
  $('kai-mit').addEventListener('click', e => { const b = e.target.closest('[data-kaim]'); if (b) { lsSet('ck_kai_mit', b.dataset.kaim); paint(); } });
  $('kai-modell').onchange = () => { lsSet('ck_kai_modell', $('kai-modell').value); paint(); };
  $('kai-biz').onchange = () => { lsSet('ck_kai_biz', $('kai-biz').checked ? '1' : '0'); };
  const darabMent = () => { const n = darab(); if (n) lsSet('ck_kai_darab', String(n)); paintBecsles(); };
  $('kai-darab').addEventListener('input', darabMent);
  document.querySelectorAll('[data-kai-l]').forEach(b => { b.onclick = () => {
    const n = darab() || 0, d = Number(b.dataset.kaiL);
    // mindig kerek ezresre lép: 1500 → 2000 / 1000
    $('kai-darab').value = Math.max(LEPES, Math.min(MAX_DB, d > 0 ? (Math.floor(n / LEPES) + 1) * LEPES : (Math.ceil(n / LEPES) - 1) * LEPES));
    darabMent();
  }; });

  // ── indítás ──
  async function indit(o) {
    const a = ar(modell());
    if (!a) { toast('⚠️ Ennek a modellnek nincs megadva az ára (⚙️ 📝 Tartalom fül)', 4000); return; }
    if (!openDbs().includes(db)) { toast('⚠️ Nincs megnyitva az adatbázis', 3000); return; }
    uzenet = ''; uzHiba = false;
    try {
      await NATIVE.kategoriaAiIndit({ db, path: getPath(db), lista: env.listaUt(), modell: modell(), arBe: a[0], arKi: a[1], bizonytalan: $('kai-biz').checked, mit: mit(), ...o });
      all = { ...(all || {}), fut: true, most: '' }; paint();
    } catch (e) { uzenet = '❌ ' + errText(e); uzHiba = true; paint(); }
  }
  $('kai-proba').onclick = () => {
    if (proba && !proba.beirva && all && all.proba && !confirm('Az előző próba eredménye elvész. Mehet az új próba?')) return;
    indit({ proba: true });
  };
  $('kai-indit').onclick = () => {
    const n = darab(); if (!n) { toast('⚠️ Írd be, hány cikket soroljon be', 3000); return; }
    const v = env.var(db), m = v == null ? n : Math.min(n, v), b = becsles(m, true);
    if (!m) { toast('Nincs olyan cikk, amit az AI még nem látott', 3000); return; }
    if (!confirm(`🤖 ${fmt(m)} cikk besorolása AI-val\n\nAdatbázis: ${DB_FILES[db]}\nModell: ${modell()}\nAmit megkap: ${MIT_NEV[mit()]}\nBecsült ár: ${arSz(b)}${$('kai-biz').checked ? '\nCsak a bizonytalan cikkek' : ''}\n\nIndulhat?`)) return;
    indit({ proba: false, darab: n });
  };
  $('kai-stop').onclick = () => { NATIVE.kategoriaAiLeallit().catch(() => {}); toast('⏹ Megáll – ami már elment kötegben, az elkészül', 3000); };
  $('kai-ell').onclick = async () => {
    const b = $('kai-ell'); b.disabled = true;
    try { await NATIVE.kotegEllenoriz(); } catch (e) { toast('❌ ' + errText(e), 4000); }
    b.disabled = false; env.frissit();
  };
  $('kai-kotegek').addEventListener('click', async e => {
    const b = e.target.closest('[data-kail]'); if (!b || !confirm('Lemondod ezt a köteget?\n\nAmi már elkészült, azt ki kell fizetni, és az be is íródik.')) return;
    try { await NATIVE.kotegLemond({ id: b.dataset.kail }); toast('✖ Lemondva', 2500); } catch (x) { toast('❌ ' + errText(x), 4000); }
    refresh();
  });

  function esemeny(ev) {
    if (!ev) return;
    if (ev.tipus === 'aiHalad') { all = { ...(all || {}), fut: true, most: `${ev.szoveg}: ${fmt(ev.kesz)} / ${fmt(ev.ossz)}` }; if (env.isTabVisible()) paint(); return; }
    if (ev.tipus !== 'aiVege') return;
    all = { ...(all || {}), fut: false }; uzHiba = !!ev.hiba;
    uzenet = ev.hiba ? '❌ ' + ev.hiba : ev.proba ? '✅ A próba kész' : ev.kuldve ? `📤 ${fmt(ev.kuldve)} cikk elküldve (${fmt(ev.koteg)} köteg). Az eredmény általában egy órán belül kész, bezárt appnál is beíródik.` : 'Nem volt besorolható cikk.';
    toast(ev.kuldve ? `📤 ${fmt(ev.kuldve)} cikk elküldve` : uzenet, 4000);
    if (env.isTabVisible()) { refresh(); if (ev.proba && !ev.hiba) nyitProba(); }
  }
  try { NATIVE.addListener('kategoria', esemeny); } catch { /* böngészőben nincs */ }
  // a KotegWorker ellenőrzött: ha közben lezárult egy kategória-köteg, a számok és a kártya is frissülnek
  try {
    NATIVE.addListener('tartalom', async ev => {
      if (!ev || ev.tipus !== 'koteg') return;
      const volt = kotegek().filter(futKoteg).length;
      if (!volt && !env.isTabVisible()) return;
      try { all = await NATIVE.kategoriaAiAllapot(); } catch { return; }
      if (kotegek().filter(futKoteg).length < volt) { env.onValtozas(); if (env.isTabVisible()) env.frissit(); } else if (env.isTabVisible()) paint();
    });
  } catch { /* böngészőben nincs */ }

  // ── 📋 a próba eredménye ──
  async function nyitProba() {
    try { const r = await NATIVE.kategoriaAiProba({ muvelet: 'olvas' }); proba = r.json ? JSON.parse(r.json) : null; } catch (e) { toast('❌ ' + errText(e), 4000); return; }
    if (!proba) { toast('Nincs próba-eredmény'); return; }
    paintProba(); env.showModal('kai-modal-overlay');
  }
  function paintProba() {
    const db_ = { ugyanaz: 0, reszben: 0, mas: 0, nincs: 0 };
    for (const s of proba.sorok) db_[s.t = probaTipus(s)]++;
    $('kai-p-info').innerHTML = `${esc(DB_FILES[proba.db] || proba.db)} · ${esc(proba.modell)} · ${MIT_NEV[proba.mit || 0]} · ${fmt(proba.sorok.length)} cikk · ${dollar(proba.mikro)}${proba.beirva ? ' · ✅ beírva' : ''}` +
      (proba.hiba ? `<br>⚠️ Félbeszakadt: ${esc(proba.hiba)}` : '') +
      `<br>Ugyanaz: <b>${fmt(db_.ugyanaz)}</b> · részben más: <b>${fmt(db_.reszben)}</b> · egészen más: <b>${fmt(db_.mas)}</b> · az AI nem adott: <b>${fmt(db_.nincs)}</b>`;
    document.querySelectorAll('#kai-p-nezet [data-kpn]').forEach(b => b.classList.toggle('on', b.dataset.kpn === nezet));
    const l = proba.sorok.filter(s => nezet === 'mind' || (nezet === 'mas' ? s.t === 'mas' : s.t !== 'ugyanaz'));
    const nev = (k, ures) => esc(katLista(k).join(', ')) || `<i>${ures}</i>`;
    $('kai-p-lista').innerHTML = l.length ? l.map((s, i) => `<div class="kai-sor" data-url="${esc(s.url)}"><div class="kai-c">${i + 1}. ${esc(s.cim)}</div>${s.cimkek ? `<div class="kai-r">🏷 ${esc(s.cimkek)}</div>` : s.tartalom ? '<div class="kai-r">📝 a tartalom eleje alapján</div>' : ''}<div class="kai-r">🔎 ${nev(s.regi, 'nincs')}</div><div class="kai-u">🤖 ${s.uj === '?' ? '<i>nem adott érvényes választ</i>' : nev(s.uj, 'egyik sem illik')}</div></div>`).join('') : '<div class="info">Ebben a nézetben nincs cikk.</div>';
    $('kai-p-beir').disabled = !!proba.beirva; $('kai-p-beir').textContent = proba.beirva ? '✅ Beírva' : '💾 Beírom az AI-sat';
  }
  $('kai-eredm').onclick = nyitProba;
  $('kai-p-nezet').addEventListener('click', e => { const b = e.target.closest('[data-kpn]'); if (b) { nezet = b.dataset.kpn; paintProba(); $('kai-p-lista').scrollTop = 0; } });
  $('kai-p-lista').addEventListener('click', e => { const s = e.target.closest('.kai-sor'); if (s && s.dataset.url) NATIVE.openUrl({ url: s.dataset.url }).catch(x => toast('❌ ' + errText(x), 4000)); });
  $('kai-p-beir').onclick = async () => {
    if (!openDbs().includes(proba.db)) { toast(`⚠️ Nincs megnyitva: ${DB_FILES[proba.db]}`, 3000); return; }
    $('kai-p-beir').disabled = true;
    try {
      const r = await NATIVE.kategoriaAiProba({ muvelet: 'beir', path: getPath(proba.db) });
      proba.beirva = true; paintProba(); toast(`💾 ${fmt(r.db)} cikk kategóriája beírva`, 3000); env.onValtozas(); env.frissit();
    } catch (e) { $('kai-p-beir').disabled = false; toast('❌ ' + errText(e), 4000); }
  };
  $('kai-p-torol').onclick = async () => {
    if (!proba.beirva && !confirm('Eldobod a próba eredményét?')) return;
    try { await NATIVE.kategoriaAiProba({ muvelet: 'torol' }); proba = null; env.closeModal('kai-modal-overlay'); refresh(); } catch (e) { toast('❌ ' + errText(e), 4000); }
  };

  return { refresh, paint };
}
