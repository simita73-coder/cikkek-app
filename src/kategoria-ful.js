// ═══════════════════════════════════════════════════════════════════════════════
// Cikkek – 🗂 KATEGÓRIÁK (v1.21): zárt szólista, cikkenként legfeljebb 3.
//
// A lista a Norbi/Cikkek/kategoriak.txt fájlban van; csak a felhasználó bővíti, az AI soha. Az adatbázisban:
//   kat = „|Történelem|Régészet|”  ·  kat_ki = 'en' (te – semmi nem írja felül) | 'ai' | 'szo' (kulcsszó) | '-' (nem talált) | '' (új)
// Itt: a lista beolvasása / mentése, a ⚙️ 🗂 fül (darabszám, szerkesztés, átnevezés, összevonás, törlés, 🔎 besorolás)
// és a kártya kategória-választója. A besorolás natív: android-extra/Kategoria.java.
// ═══════════════════════════════════════════════════════════════════════════════

import { createKategoriaAi } from './kategoria-ai.js';
import { parseSzabalyok, szabalyokSzoveg, foldHu } from './triage-ful.js';

export const KAT_MAX = 3;
export const katLista = s => String(s || '').split('|').map(x => x.trim()).filter(Boolean);
export const katSzoveg = l => (l.length ? '|' + l.join('|') + '|' : '');
const tisztaNev = s => String(s || '').replace(/[|,[\]\r\n]/g, ' ').replace(/\s+/g, ' ').trim();
const CSOPORT_JEL = { 'Tudomány': '🔬', 'Természet': '🌿', 'Egészség': '❤️', 'Technológia': '💻', 'Közlekedés': '🚗', 'Emberek': '👥', 'Kultúra': '🎭', 'Mindennapok': '🏠' };
export const csoportCim = c => `${CSOPORT_JEL[c] || '🗂'} ${c || 'Egyéb'}`;
const egySor = s => String(s || '').replace(/[\r\n]+/g, ' ').replace(/\s+/g, ' ').trim();

// v1.23: a felhasználó döntése az egész kategóriáról
export const KAT_DONTES = { '': '◻️', kell: '✅', nem: '🗑', vegyes: '⚖️' };
const DONTES_NEV = { '': '◻️ nincs döntés', kell: '✅ kell', nem: '🗑 nem kell', vegyes: '⚖️ vegyes' };
const DONTES_KOR = ['', 'nem', 'kell', 'vegyes'];
const dontesOlv = v => { const x = foldHu(v).trim(); return x.startsWith('nem') ? 'nem' : x.startsWith('kell') ? 'kell' : x.startsWith('vegyes') ? 'vegyes' : ''; };
const szavak = v => [...new Set(egySor(v).split(',').map(x => x.trim()).filter(Boolean))];
const DONTES_FEJ = `#   döntés: kell | nem | vegyes – a te döntésed az egész témáról (kell: nem törlődik és az AI sem kapja meg · nem: ingyen törlésre
#           javasolható · vegyes: cikkenként az AI dönt). Csak a ✋ / 🤖 kategóriájú cikkekre számít.
#   kivételek: vesszővel – ha ilyen szó van a „nem kell” cikkben, az AI nézi meg
#   indok: egy-két mondat, ezt az AI is megkapja`;

/** v1.23: melyik szabályt melyik kategória veheti át: [{ szabaly, katok, dontes }] */
export function szabalyAtvetel(szabalyok, lista) {
  const van = n => lista.filter(k => foldHu(k.nev).trim() === n);
  const out = [];
  for (const s of szabalyok) {
    if (s.atveve) continue;
    const n = foldHu(s.nev).trim();
    let katok = van(n);
    if (!katok.length && n === 'tudomany') katok = lista.filter(k => k.csoport === 'Tudomány');
    if (!katok.length && /^etel/.test(n)) katok = van('etelek');
    if (!katok.length && /^egeszseg/.test(n)) katok = [...van('betegsegek'), ...van('gyogyaszat')];
    katok = katok.filter(k => !k.dontes);
    if (!katok.length) continue;
    out.push({ szabaly: s, katok, dontes: s.csoport === 'kell' ? 'kell' : s.csoport === 'nem' || s.kivetelek.length ? 'nem' : 'vegyes' });
  }
  return out;
}

export function parseKategoriak(text) {
  const fej = [], lista = [];
  let a = null;
  for (const sor of String(text || '').replace(/\r/g, '').split('\n')) {
    if (!sor.trim() || sor.trim().startsWith('#')) { if (!lista.length && sor.trim()) fej.push(sor); continue; }
    const f = sor.match(/^\s*\[(.+)]\s*$/);
    if (f) { a = { nev: tisztaNev(f[1]), csoport: '', leiras: '', tartalek: false, kulcs: [], dontes: '', kivetelek: [], indok: '' }; if (a.nev && !lista.some(k => k.nev === a.nev)) lista.push(a); continue; }
    const m = sor.match(/^\s*([^:#]{2,20}):\s*(.*)$/);
    if (!a || !m) continue;
    const k = m[1].trim().toLowerCase().normalize('NFD').replace(/\p{M}/gu, ''), v = m[2].trim();
    if (k === 'csoport') a.csoport = v;
    else if (k === 'leiras') a.leiras = v;
    else if (k === 'tartalek') a.tartalek = /^i/i.test(v);
    else if (k === 'dontes') a.dontes = dontesOlv(v);
    else if (k === 'kivetelek') a.kivetelek = szavak(v);
    else if (k === 'indok') a.indok = v;
    else if (k === 'kulcsszavak') a.kulcs.push(...v.split(',').map(x => x.trim()).filter(Boolean));
  }
  return { fej, lista };
}
export function kategoriakSzoveg({ fej, lista }) {
  const f = lista.some(k => k.dontes) && !fej.some(x => /döntés:/.test(x)) ? [...fej, DONTES_FEJ] : fej;
  return f.join('\n') + '\n\n' + lista.map(k => `[${k.nev}]\ncsoport: ${k.csoport}\nleírás: ${k.leiras}\n${k.tartalek ? 'tartalék: igen\n' : ''}${k.dontes ? `döntés: ${k.dontes}\n` : ''}${(k.kivetelek || []).length ? `kivételek: ${k.kivetelek.join(', ')}\n` : ''}${k.indok ? `indok: ${k.indok}\n` : ''}kulcsszavak: ${k.kulcs.join(', ')}\n`).join('\n');
}

/**
 * env: { $, NATIVE, toast, fmt, esc, errText, getPath, openDbs, act, DB_FILES, DB_NAMES, alap, isTabVisible,
 *        lsGet, lsSet, regiVan(db), regiTorol(db), showModal, closeModal, onValtozas(), mutat(db, kategória), ment(rec, {kat, kat_ki}), aktualis() }
 */
export function createKategoriaTab(env) {
  const { $, NATIVE, toast, fmt, esc, errText, getPath, openDbs, DB_FILES, DB_NAMES } = env;
  let adat = { fej: [], lista: [] }, betoltve = false;
  let darab = {};                 // fájlonként: { '#ossz':…, 'Régészet':… }
  let nezet = '';                 // melyik fájl számai látszanak
  let szerk = null;               // a szerkesztett kategória neve ('' = új), null = zárva
  let fut = false, futKezdet = 0;
  let szab = [];                  // v1.23: a 🧭 saját szabályok (az átvételhez)
  const szabUt = () => String(getPath('hr')).replace(/\/[^/]*$/, '') + '/Triage/szabalyaim.txt';
  const listaUt = () => String(getPath('hr')).replace(/\/[^/]*$/, '') + '/kategoriak.txt';
  const fajlok = () => Object.fromEntries(openDbs().map(k => [k, getPath(k)]));
  const nincsNativ = () => typeof NATIVE.kategoriaIndit !== 'function';
  // v1.22: 🤖 besorolás AI-val
  const ai = createKategoriaAi({ ...env, listaUt, frissit: () => refresh(),
    var: k => { const d = darab[k]; return d ? Math.max(0, d['#ossz'] - (d['#kesz'] || 0)) : null; } });

  // ── a lista ──────────────────────────────────────────────────────────────────
  async function betolt() {
    try {
      const r = await NATIVE.readText({ path: listaUt() });
      let t = r && r.exists ? r.text : '';
      if (!r || !r.exists) { t = env.alap; await NATIVE.writeText({ path: listaUt(), text: t }); }
      adat = parseKategoriak(t); betoltve = true;
    } catch (e) { adat = parseKategoriak(env.alap); betoltve = false; toast('⚠️ kategoriak.txt: ' + errText(e), 4000); }
    return adat.lista;
  }
  async function mentLista() {
    if (!betoltve) throw new Error('A kategoriak.txt nem olvasható – nem írom felül');
    await NATIVE.writeText({ path: listaUt(), text: kategoriakSzoveg(adat) });
  }
  const lista = () => adat.lista;
  const csoportok = () => [...new Set(adat.lista.map(k => k.csoport))];

  // ── ⚙️ 🗂 fül ─────────────────────────────────────────────────────────────────
  async function refresh() {
    await betolt();
    try { const r = await NATIVE.readText({ path: szabUt() }); szab = parseSzabalyok(r && r.exists ? r.text : ''); } catch { szab = []; }
    if (!openDbs().includes(nezet)) nezet = env.act();
    paint(); ai.refresh();
    if (nincsNativ() || !openDbs().length) { $('kat-info').textContent = 'Nincs megnyitott adatbázis.'; return; }
    try {
      const r = await NATIVE.kategoriaDarab(fajlok());
      darab = r.fajlok || {}; fut = !!r.fut;
    } catch (e) { $('kat-info').textContent = '❌ ' + errText(e); return; }
    paint(); ai.paint();
  }
  function paint() {
    const d = darab[nezet];
    $('kat-db').innerHTML = openDbs().map(k => `<button data-kdb="${k}" class="${k === nezet ? 'on' : ''}">${DB_NAMES[k]}</button>`).join('');
    $('kat-info').innerHTML = !d ? '⏳ Számolás…'
      : `${esc(DB_FILES[nezet])}: <b>${fmt(d['#ossz'])}</b> cikk (a 🗑 jelöltek nélkül)<br>✋ te: <b>${fmt(d['#en'])}</b> · 🤖 AI: <b>${fmt(d['#ai'])}</b> · 🔎 kulcsszó: <b>${fmt(d['#szo'])}</b><br>Még nem vizsgált: <b>${fmt(d['#uj'])}</b>`;
    const ujDb = Object.values(darab).reduce((s, x) => s + (x['#uj'] || 0), 0);
    $('kat-uj').textContent = `🔎 Az új cikkek besorolása (${fmt(ujDb)})`;
    // 🧹 régi kategóriák: fájlonként, amíg van mit törölni
    $('kat-regi').innerHTML = openDbs().map(k => env.regiVan(k) ? `<button class="big-btn2" data-kregi="${k}">🧹 ${esc(DB_FILES[k])} – a régi kategóriák törlése</button>` : `<div class="box ok">${esc(DB_FILES[k])}: a régi kategóriák már törölve ✔</div>`).join('');
    $('kat-uj').disabled = fut || !ujDb; $('kat-mind').disabled = fut; $('kat-stop').style.display = fut ? '' : 'none';
    paintDontes();
    const dontes = Object.fromEntries(adat.lista.map(k => [k.nev, k.dontes]));
    const sor = (nev, n, cim) => `<div class="kat-sor">${nev in dontes ? `<button class="kat-szerk kat-dont" data-kdont="${esc(nev)}" title="A döntésed">${KAT_DONTES[dontes[nev]]}</button>` : '<span class="kat-szerk"></span>'}<button class="kat-nev" data-kmut="${esc(nev)}"><span>${esc(cim || nev)}</span><b>${d ? fmt(n || 0) : '…'}</b></button>` +
      (cim ? '<span class="kat-szerk"></span>' : `<button class="kat-szerk" data-kszerk="${esc(nev)}" title="Szerkesztés">✏️</button>`) + '</div>';
    const ismert = new Set(adat.lista.map(k => k.nev));
    const idegen = [...new Set(Object.values(darab).flatMap(x => Object.keys(x)))].filter(k => !k.startsWith('#') && !ismert.has(k));
    $('kat-lista').innerHTML = csoportok().map(c => `<div class="kat-csop">${esc(csoportCim(c))}</div>` +
      adat.lista.filter(k => k.csoport === c).map(k => sor(k.nev, d && d[k.nev])).join('')).join('') +
      (idegen.length ? '<div class="kat-csop">❔ Nincs a listán (átnevezhető, összevonható, törölhető)</div>' + idegen.map(k => sor(k, d && d[k])).join('') : '') +
      `<div class="kat-csop">∅</div>${sor('', d && d['#nincs'], 'Nincs kategóriája')}`;
  }
  $('kat-db').addEventListener('click', e => { const b = e.target.closest('[data-kdb]'); if (b) { nezet = b.dataset.kdb; paint(); } });
  // ── v1.23: ✅ / 🗑 / ⚖️ a döntésed kategóriánként ───────────────────────────────
  function paintDontes() {
    const nevek = d => adat.lista.filter(k => k.dontes === d).map(k => esc(k.nev));
    const sorok = ['nem', 'kell', 'vegyes'].map(d => [d, nevek(d)]).filter(x => x[1].length).map(([d, l]) => `${DONTES_NEV[d]}: <b>${l.join(', ')}</b>`);
    $('kat-dontesek').innerHTML = sorok.length ? sorok.join('<br>') : 'Még egy kategóriáról sem döntöttél.';
    const at = szabalyAtvetel(szab, adat.lista), box = $('kat-atvetel');
    box.style.display = at.length ? '' : 'none';
    if (at.length) $('kat-atvetel-lista').innerHTML = '↪ <b>A 🧭 Triage szabályaidból átvehető:</b><br>' + at.map(x => `${esc(x.szabaly.nev)} → ${KAT_DONTES[x.dontes]} ${x.katok.map(k => esc(k.nev)).join(', ')}` +
      (x.dontes === 'nem' && x.szabaly.kivetelek.length ? ` <i>(kivéve: ${esc(x.szabaly.kivetelek.join(', '))})</i>` : '')).join('<br>');
  }
  let mentSor = Promise.resolve();            // a gyors egymás utáni koppintások mentése sorban
  const mentSorban = () => (mentSor = mentSor.catch(() => {}).then(mentLista));
  async function dontesValt(nev) {
    const k = adat.lista.find(x => x.nev === nev); if (!k) return;
    const regi = k.dontes;
    k.dontes = DONTES_KOR[(DONTES_KOR.indexOf(k.dontes) + 1) % DONTES_KOR.length];
    paint();
    try { await mentSorban(); toast(`${k.nev}: ${DONTES_NEV[k.dontes]}`, 1500); }
    catch (e) { k.dontes = regi; paint(); toast('❌ ' + errText(e), 5000); }
  }
  $('kat-atvesz').onclick = async () => {
    const at = szabalyAtvetel(szab, adat.lista); if (!at.length) return;
    $('kat-atvesz').disabled = true;
    try {
      for (const { szabaly: s, katok, dontes } of at) {
        const indok = [s.indoklas, s.igen && `Kell, ha: ${s.igen}`, s.nem && `Nem kell, ha: ${s.nem}`, ...s.peldak.map(p => `Példa (${p.jo ? 'kell' : 'nem kell'}): ${p.cim}`)].filter(Boolean).join(' · ');
        for (const k of katok) Object.assign(k, { dontes, kivetelek: dontes === 'nem' ? [...s.kivetelek] : [], indok: egySor(indok) });
      }
      await mentSorban();
      for (const x of at) x.szabaly.atveve = x.katok.map(k => k.nev).join(', ');
      await NATIVE.writeText({ path: szabUt(), text: szabalyokSzoveg(szab) });
      if (env.szabalyValtozott) await env.szabalyValtozott();
      toast(`↪ ${at.length} szabály átvéve`, 3000);
    } catch (e) { toast('❌ ' + errText(e), 5000); }
    $('kat-atvesz').disabled = false;
    paint();
  };
  $('kat-lista').addEventListener('click', e => {
    const dt = e.target.closest('[data-kdont]'); if (dt) { dontesValt(dt.dataset.kdont); return; }
    const s = e.target.closest('[data-kszerk]'); if (s) { nyitSzerk(s.dataset.kszerk); return; }
    const m = e.target.closest('[data-kmut]'); if (m) env.mutat(nezet, m.dataset.kmut);
  });

  // ── 🧹 a régi („Fő - Al”) kategóriák törlése ─────────────────────────────────
  $('kat-regi').addEventListener('click', async e => {
    const b = e.target.closest('[data-kregi]'); if (!b) return;
    if (fut) { toast('⚠️ Fut a besorolás – várd meg a végét', 3000); return; }
    const k = b.dataset.kregi;
    if (!confirm(`🧹 ${DB_FILES[k]}: a régi kategóriák törlése minden cikkről\n\nAz új 🗂 kategóriák maradnak. Előbb biztonsági mentés készül a Mentes mappába.\n\nA 🔎 kulcsszavas besorolás a régi kategóriát is nézi – ha AI-val is akarsz besorolni, előbb azt érdemes. Mehet a törlés?`)) return;
    b.disabled = true; b.textContent = '⏳ Mentés és törlés…';
    try { const n = await env.regiTorol(k); toast(`🧹 ${DB_FILES[k]}: ${fmt(n)} cikk régi kategóriája törölve`, 4000); }
    catch (x) { toast('❌ ' + errText(x), 6000); }
    paint(); env.onValtozas();
  });

  // ── 🔎 kulcsszavas besorolás ──────────────────────────────────────────────────
  async function indit(mind) {
    try {
      fut = true; futKezdet = Date.now(); paint();
      const b = $('kat-futas'); b.style.display = ''; b.className = 'box'; b.textContent = '🔎 Indul…';
      await NATIVE.kategoriaIndit({ ...fajlok(), lista: listaUt(), mind });
    } catch (e) { fut = false; paint(); $('kat-futas').className = 'box no'; $('kat-futas').textContent = '❌ ' + errText(e); }
  }
  function esemeny(ev) {
    if (!ev) return;
    const b = $('kat-futas'); b.style.display = '';
    if (ev.tipus === 'halad') {
      fut = true;
      b.className = 'box';
      b.innerHTML = `🔎 ${esc(DB_FILES[ev.db] || ev.db)}: <b>${fmt(ev.kesz)}</b> / ${fmt(ev.ossz)} (${ev.ossz ? Math.floor(100 * ev.kesz / ev.ossz) : 100}%)<br>Kategóriát kapott: ${fmt(ev.talalt)}`;
      return;
    }
    if (ev.tipus !== 'vege') return;
    fut = false;
    const mp = Math.round((ev.ms || (Date.now() - futKezdet)) / 1000);
    b.className = 'box ' + (ev.hiba ? 'no' : 'ok');
    b.innerHTML = ev.hiba ? '❌ ' + esc(ev.hiba)
      : `${ev.leallitva ? '⏹ Megállítva' : '✅ Kész'} – ${fmt(ev.vizsgalt)} cikk, kategóriát kapott: <b>${fmt(ev.talalt)}</b>, változott: ${fmt(ev.valtozott)} (${mp >= 60 ? Math.floor(mp / 60) + ' perc ' : ''}${mp % 60} mp)`;
    if (!ev.hiba) toast(`🗂 ${ev.leallitva ? 'Megállítva' : 'Besorolás kész'}: ${fmt(ev.talalt)} cikk`, 3500);
    env.onValtozas();
    if (env.isTabVisible()) refresh();
  }
  try { NATIVE.addListener('kategoria', esemeny); } catch { /* böngészőben nincs */ }
  $('kat-uj').onclick = () => indit(false);
  $('kat-mind').onclick = () => { if (confirm('Minden cikk kulcsszavas besorolása újra, a mostani lista szerint?\n\nAmit te (✋) vagy az AI (🤖) adott, az marad.')) indit(true); };
  $('kat-stop').onclick = () => NATIVE.kategoriaLeallit().catch(() => {});

  // ── ✏️ szerkesztés, ➕ új, 🔀 összevonás, 🗑 törlés ────────────────────────────
  function nyitSzerk(nev) {
    const k = adat.lista.find(x => x.nev === nev);
    szerk = nev;
    const uj = nev === '', idegen = !uj && !k;
    $('kat-sz-cim').textContent = uj ? '➕ Új kategória' : `✏️ ${nev}`;
    $('kat-sz-nev').value = nev;
    $('kat-sz-csop').innerHTML = csoportok().map(c => `<option value="${esc(c)}">${esc(csoportCim(c))}</option>`).join('') + '<option value="+">➕ új csoport…</option>';
    $('kat-sz-csop').value = k ? k.csoport : (csoportok().includes('Mindennapok') ? 'Mindennapok' : csoportok()[0] || '+');
    $('kat-sz-ujcsop').value = ''; csopValt();
    $('kat-sz-leiras').value = k ? k.leiras : '';
    $('kat-sz-kulcs').value = k ? k.kulcs.join(', ') : '';
    $('kat-sz-tart').checked = !!(k && k.tartalek);
    dontesGomb(k ? k.dontes : ''); $('kat-sz-kiv').value = k ? k.kivetelek.join(', ') : ''; $('kat-sz-indok').value = k ? k.indok : '';
    $('kat-sz-ossze').innerHTML = '<option value="">– válassz –</option>' + adat.lista.filter(x => x.nev !== nev).map(x => `<option value="${esc(x.nev)}">${esc(x.nev)}</option>`).join('');
    $('kat-sz-tobbi').style.display = uj ? 'none' : '';
    $('kat-sz-ment').textContent = idegen ? '💾 Felvétel a listára' : '💾 Mentés';
    env.showModal('katszerk-modal-overlay');
  }
  const zarSzerk = () => { szerk = null; env.closeModal('katszerk-modal-overlay'); };
  const csopValt = () => { $('kat-sz-ujcsop').style.display = $('kat-sz-csop').value === '+' ? '' : 'none'; };
  $('kat-sz-csop').onchange = csopValt;
  const dontesGomb = d => { document.querySelectorAll('#kat-sz-dontes button').forEach(b => b.classList.toggle('on', b.dataset.kd === d)); $('kat-sz-kivdoboz').style.display = d === 'nem' ? '' : 'none'; };
  $('kat-sz-dontes').addEventListener('click', e => { const b = e.target.closest('[data-kd]'); if (b) dontesGomb(b.classList.contains('on') ? '' : b.dataset.kd); });
  $('kat-ujkat').onclick = async () => { if (!betoltve) await betolt(); nyitSzerk(''); };
  async function cserel(regi, uj) {
    const r = await NATIVE.kategoriaCsere({ ...fajlok(), regi, uj });
    return r.db || 0;
  }
  // egy módosítás: a gombok addig tiltva, a végén minden szám és a kártya frissül
  async function muvelet(fn) {
    if (fut) { toast('⚠️ Fut a besorolás – várd meg a végét', 3000); return; }
    const gombok = ['kat-sz-ment', 'kat-sz-osszebtn', 'kat-sz-torol'].map($);
    gombok.forEach(g => { g.disabled = true; });
    try { const uz = await fn(); if (uz) { zarSzerk(); toast(uz, 4000); env.onValtozas(); await refresh(); } }
    catch (e) { toast('❌ ' + errText(e), 5000); }
    finally { gombok.forEach(g => { g.disabled = false; }); }
  }
  $('kat-sz-ment').onclick = () => muvelet(async () => {
    const nev = tisztaNev($('kat-sz-nev').value);
    const cs = $('kat-sz-csop').value === '+' ? egySor($('kat-sz-ujcsop').value) : $('kat-sz-csop').value;
    if (!nev) { toast('⚠️ Írj nevet a kategóriának', 3000); return null; }
    if (!cs) { toast('⚠️ Írd be az új csoport nevét', 3000); return null; }
    if (nev !== szerk && adat.lista.some(k => k.nev.toLocaleLowerCase('hu') === nev.toLocaleLowerCase('hu') && k.nev !== szerk)) { toast('⚠️ Ilyen kategória már van – az összevonáshoz lent válaszd ki', 4000); return null; }
    let k = adat.lista.find(x => x.nev === szerk);
    const atnevez = szerk && nev !== szerk;
    const n = atnevez ? await cserel(szerk, nev) : 0;
    if (!k) { k = {}; const i = adat.lista.map(x => x.csoport).lastIndexOf(cs); adat.lista.splice(i < 0 ? adat.lista.length : i + 1, 0, k); }
    Object.assign(k, { nev, csoport: cs, leiras: egySor($('kat-sz-leiras').value), tartalek: $('kat-sz-tart').checked,
      dontes: (document.querySelector('#kat-sz-dontes button.on') || { dataset: { kd: '' } }).dataset.kd, kivetelek: szavak($('kat-sz-kiv').value), indok: egySor($('kat-sz-indok').value),
      kulcs: [...new Set(egySor($('kat-sz-kulcs').value).split(',').map(x => x.trim()).filter(Boolean))] });
    await mentLista();
    return szerk === '' ? `➕ ${nev} felvéve – a 🔁 gomb viszi rá a meglévő cikkekre` : atnevez ? `✏️ ${szerk} → ${nev}: ${fmt(n)} cikken átírva` : '💾 Mentve';
  });
  $('kat-sz-osszebtn').onclick = () => muvelet(async () => {
    const cel = $('kat-sz-ossze').value;
    if (!cel) { toast('⚠️ Válaszd ki, melyikbe olvadjon', 3000); return null; }
    if (!confirm(`A(z) „${szerk}” beolvad ebbe: „${cel}”?\n\nMinden cikken átíródik, a kulcsszavai is átkerülnek. Nem vonható vissza.`)) return null;
    const n = await cserel(szerk, cel);
    const k = adat.lista.find(x => x.nev === szerk), c = adat.lista.find(x => x.nev === cel);
    if (k) { c.kulcs = [...new Set([...c.kulcs, ...k.kulcs])]; adat.lista = adat.lista.filter(x => x !== k); await mentLista(); }
    return `🔀 ${szerk} → ${cel}: ${fmt(n)} cikk`;
  });
  $('kat-sz-torol').onclick = () => muvelet(async () => {
    if (!confirm(`Törlöd a(z) „${szerk}” kategóriát?\n\nLekerül minden cikkről; a cikkek megmaradnak. Nem vonható vissza.`)) return null;
    const n = await cserel(szerk, '');
    if (adat.lista.some(x => x.nev === szerk)) { adat.lista = adat.lista.filter(x => x.nev !== szerk); await mentLista(); }
    return `🗑 ${szerk} törölve (${fmt(n)} cikkről lekerült)`;
  });

  // ── a kártya kategória-választója ─────────────────────────────────────────────
  let valasztott = [], cikk = null;
  function paintValaszto() {
    $('kat-v-kiv').innerHTML = valasztott.length ? valasztott.map(n => `<button class="kat-chip on" data-kv="${esc(n)}">${esc(n)} ✕</button>`).join('') : '<span class="info">Nincs kiválasztva – lent koppints 1–3 szóra</span>';
    $('kat-v-lista').innerHTML = csoportok().map(c => `<div class="kat-csop">${esc(csoportCim(c))}</div><div class="kat-chips">` +
      adat.lista.filter(k => k.csoport === c).map(k => `<button class="kat-chip${valasztott.includes(k.nev) ? ' on' : ''}" data-kv="${esc(k.nev)}">${esc(k.nev)}</button>`).join('') + '</div>').join('');
  }
  async function valaszto(rec) {
    if (!rec) { toast('⚠️ Nincs aktuális cikk'); return; }
    if (!adat.lista.length) await betolt();
    cikk = rec; valasztott = katLista(rec.kat);
    $('kat-v-cim').textContent = rec.orig_title || rec.title || rec.url || '';
    $('kat-v-ki').textContent = { en: '✋ Te adtad', ai: '🤖 Az AI adta', szo: '🔎 Kulcsszavak alapján', '-': '🔎 A kulcsszavak nem találtak kategóriát' }[rec.kat_ki] || 'Még nem volt besorolva';
    paintValaszto();
    env.showModal('kat-modal-overlay');
  }
  $('kat-modal-overlay').addEventListener('click', e => {
    const b = e.target.closest('[data-kv]'); if (!b) return;
    const n = b.dataset.kv;
    if (valasztott.includes(n)) valasztott = valasztott.filter(x => x !== n);
    else if (valasztott.length >= KAT_MAX) { toast(`⚠️ Legfeljebb ${KAT_MAX} – előbb vegyél ki egyet`, 2500); return; }
    else valasztott.push(n);
    paintValaszto();
  });
  async function mentCikk(kat, ki, uz) {
    const r = cikk; if (!r) return;
    try { await env.ment(r, { kat, kat_ki: ki }); env.closeModal('kat-modal-overlay'); toast(uz, 2000); }
    catch (e) { toast('❌ ' + errText(e), 4000); }
  }
  $('kat-v-ment').onclick = () => mentCikk(katSzoveg(valasztott), 'en', valasztott.length ? '✋ Kategória mentve' : '✋ Kategória nélkül mentve');
  $('kat-v-auto').onclick = async () => { const k = await egy(cikk); await mentCikk(k.kat, k.kat_ki, k.kat ? '🔎 ' + katLista(k.kat).join(', ') : '🔎 A kulcsszavak nem találtak kategóriát'); };

  /** Egy cikk kulcsszavas besorolása (megosztott új cikkhez is). */
  async function egy(r) {
    try {
      const k = await NATIVE.kategoriaEgy({ lista: listaUt(), cim: r.orig_title || r.title || '', cimkek: r.custom_tags || '', regi: `${r.category || ''} ${r.source || ''}`, url: r.url || '' });
      return { kat: k.kat || '', kat_ki: k.ki || '' };
    } catch { return { kat: '', kat_ki: '' }; }
  }

  return { betolt, refresh, lista, csoportok, valaszto, egy, dontesek: () => adat.lista.filter(k => k.dontes) };
}
