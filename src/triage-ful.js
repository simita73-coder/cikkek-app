// ═══════════════════════════════════════════════════════════════════════════════
// Cikkek – a ⚙️ 🧭 Triage fül (v1.8): a laptopos Hír Triage a telefonon.
//
// A munka a natív részben fut (android-extra/Triage.java + TriageSzolgaltatas.java), előtér-szolgáltatásként:
//   📊 profil a saját döntéseidből (hr, hb, bm, napló – jelölőkkel), adagonként, AI-nként
//   🤖 AI-javaslatok (és ❓ kérdések a bizonytalanokhoz) a kiválasztott fájlok eldöntetlen cikkeire
//   🗒 egymondatos megjegyzés a napló törölt cikkeihez
// Ez a fájl: a beállítások, a ❓ kérdések megválaszolása, a 🧩 saját szabályok szerkesztője
// (Cikkek/Triage/szabalyaim.txt), a 📈 pontosság és az eltérések.
// A kulcsok a 📝 Tartalom fülön vannak; az árak is onnan (modellenként).
// ═══════════════════════════════════════════════════════════════════════════════
import { MODELLEK } from './tartalom-ful.js';

// ── 🧩 a szabályfájl (a Java Triage.szabalyok() párja – a két feldolgozás ugyanazt adja) ─────────
export const foldHu = s => String(s ?? '').toLowerCase().normalize('NFKD').replace(/\p{M}/gu, '').replace(/[\s\-_/.+%]+/g, ' ');
const CSOP = { kell: '✅ kell', fugg: '⚖️ attól függ', nem: '🗑 nem kell' };
export const CSOPORT_NEV = CSOP;

export function parseSzabalyok(text) {
  const out = []; let akt = null;
  for (const sor0 of String(text || '').split('\n')) {
    const sor = sor0.replace(/\r/g, '');
    if (!sor.trim() || sor.trim().startsWith('#')) continue;
    const f = sor.match(/^\s*\[(.+)]\s*$/);
    if (f) { akt = { nev: f[1].trim(), csoport: 'kell', kulcsszavak: [], kivetelek: [], indoklas: '', igen: '', nem: '', peldak: [] }; out.push(akt); continue; }
    const m = sor.match(/^\s*([^:#]{2,20}):\s*(.*)$/);
    if (!akt || !m) continue;
    const nyers = m[1].trim(), k = foldHu(nyers).trim(), v = m[2].trim();
    if (k === 'csoport') { const c = foldHu(v); akt.csoport = /^(nem|soha|tor)/.test(c) ? 'nem' : /^(fugg|atto|eset)/.test(c) ? 'fugg' : 'kell'; }
    else if (k === 'kulcsszavak' || k === 'kulcsszo') akt.kulcsszavak = v.split(',').map(x => x.trim()).filter(Boolean);
    else if (k === 'kivetelek' || k === 'kivetel' || k === 'kivetel szavak') akt.kivetelek = v.split(',').map(x => x.trim()).filter(Boolean);
    else if (k === 'indoklas' || k === 'indok') akt.indoklas = v;
    else if (k === 'igen' || k === 'kell ha') akt.igen = v;
    else if (k === 'nem' || k === 'nem kell ha') akt.nem = v;
    else if (k.startsWith('pelda')) { const i = v.lastIndexOf(' | '); akt.peldak.push({ jo: !nyers.endsWith('-'), cim: i > 0 ? v.slice(0, i).trim() : v, url: i > 0 ? v.slice(i + 3).trim() : '' }); }
  }
  return out;
}

const FEJLEC = `# Cikkek – saját szabályaim (🧭 Triage). Az AI-k ezt kapják elsőként: erősebb a profilnál és a korábbi döntéseknél is.
# Egy szabály a [Név] sortól a következő [ ]-ig tart. A mezők (a név kivételével mind elhagyható):
#   csoport: kell | függ | nem
#   kulcsszavak: vesszővel – a címben, a címkékben, a kategóriában és a webcímben keres (kis/nagybetű, ékezet mindegy)
#   kivételek: vesszővel – ha ilyen szó van a címben / címkékben / webcímben, az AI-hoz megy; ha nincs, a 🗑 tömeges törlés törölheti
#   indoklás: egy mondat – döntéskor ez kerül a cikkhez, ha nem írsz sajátot (a 🧭 Triage fülön kapcsolható)
#   igen: mikor kell (főleg a „függ” csoportnál)
#   nem: mikor nem kell
#   példa+: Cím | webcím      ← ilyen kell
#   példa-: Cím | webcím      ← ilyen nem kell
# A telefonon a 🧭 Triage fülön szerkeszthető, a laptopon bármilyen szövegszerkesztővel.
`;

export function szabalyokSzoveg(l) {
  const cs = { kell: 'kell', fugg: 'függ', nem: 'nem' };
  return FEJLEC + l.map(s => [`\n[${s.nev}]`, `csoport: ${cs[s.csoport] || 'kell'}`,
    s.kulcsszavak.length ? `kulcsszavak: ${s.kulcsszavak.join(', ')}` : '', (s.kivetelek || []).length ? `kivételek: ${s.kivetelek.join(', ')}` : '', s.indoklas ? `indoklás: ${s.indoklas}` : '',
    s.igen ? `igen: ${s.igen}` : '', s.nem ? `nem: ${s.nem}` : '',
    ...s.peldak.map(p => `példa${p.jo ? '+' : '-'}: ${p.cim}${p.url ? ' | ' + p.url : ''}`)].filter(Boolean).join('\n')).join('\n') + '\n';
}

/** Az illő szabályok: valamelyik kulcsszó benne van a címben, a címkékben, a kategóriában vagy (v1.16) a webcímben. */
export function illoSzabalyok(l, cim, cimkek, kat, url = '') {
  const hol = ' ' + foldHu(`${cim || ''} ${cimkek || ''} ${kat || ''} ${url || ''}`) + ' ';
  return (l || []).filter(s => s.kulcsszavak.some(k => { const f = foldHu(k).trim(); return f && hol.includes(f); }));
}

/** Döntéskor a cikkhez kerülő indoklás az illő szabályokból (csak a döntéssel összeillők); '' ha nincs. */
export function szabalyIndok(l, dontes, cim, cimkek, kat, url = '') {
  const tor = dontes === 'torolni';
  return illoSzabalyok(l, cim, cimkek, kat, url).filter(s => s.csoport === 'fugg' || (tor ? s.csoport === 'nem' : s.csoport === 'kell'))
    .map(s => `🧩 ${s.nev}${s.csoport === 'fugg' ? (tor ? ' (nem kell)' : ' (kell)') : ''}: ${(s.csoport === 'fugg' ? (tor ? s.nem : s.igen) : '') || s.indoklas || ''}`.replace(/: $/, ''))
    .join(' · ');
}

/**
 * v1.16: SQLite LIKE-előszűrő egy kulcsszóhoz (a Java Triage.likeMinta párja): összehajtva, a magánhangzók és a nem-ASCII
 * betűk helyén „_”, az elválasztók helyén „%” – így az ékezetes, a nagybetűs és a webcímbeli (ékezet nélküli) alak is átmegy.
 */
export function foldMinta(t) {
  let o = '%';
  for (const ch of Array.from(foldHu(t).trim())) {
    if (ch === ' ') { if (!o.endsWith('%')) o += '%'; } else if (ch.charCodeAt(0) > 127 || 'aeiou'.includes(ch)) o += '_';
    else if (/[%_\\]/.test(ch)) o += '\\' + ch; else o += ch;
  }
  return o.endsWith('%') ? o : o + '%';
}

const AI = ['openai', 'claude', 'gemini'];
const AI_NEV = { openai: 'GPT', claude: 'Claude', gemini: 'Gemini' };
const normD = d => (String(d || '').toLowerCase().startsWith('t') ? 'torolni' : d ? 'olvasni' : '');
const pad = n => String(n).padStart(2, '0');
const mikor = ms => { if (!ms) return '–'; const d = new Date(ms); return `${d.getMonth() + 1}.${pad(d.getDate())}. ${pad(d.getHours())}:${pad(d.getMinutes())}`; };
const dollar = mikro => { const v = Number(mikro || 0) / 1e6; return '$' + (v < 0.01 && v > 0 ? v.toFixed(4) : v.toFixed(2)).replace('.', ','); };
// v1.18: 5 szint (a régi, %-os vélemények sávonként)
const SZ_MIN = [0, 0, 55, 70, 80, 90];
const szintBol = p => { const n = Number(p); for (let s = 5; s > 1; s--) if (n >= SZ_MIN[s]) return s; return 1; };
const vSzint = v => (Number(v.s) >= 1 && Number(v.s) <= 5 ? Math.round(Number(v.s)) : v.p != null ? szintBol(v.p) : null);
const tartam = ms => { const s = Math.round(ms / 1000); return s >= 3600 ? `${Math.floor(s / 3600)} ó ${Math.floor(s % 3600 / 60)} p` : s >= 60 ? `${Math.floor(s / 60)} p ${s % 60} mp` : `${s} mp`; };
const egeszVagy = (v, a, b) => { const n = Number(String(v ?? '').trim()); return Number.isInteger(n) && n >= a && n <= b ? n : null; };
const tsNow = () => { const d = new Date(); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`; };

/**
 * env: { $, NATIVE, toast, fmt, esc, errText, lsGet, lsSet, getPath, q, run, isDbOpen(db), dbFile(db), isTabVisible,
 *        openTab, onValtozas }
 */
export function createTriageTab(env) {
  const { $, NATIVE, toast, fmt, esc, errText, lsGet, lsSet } = env;
  let all = null;
  let szab = [];                 // a betöltött szabályok
  let szabBetoltve = false;
  let szerk = -1;                // a szerkesztett szabály indexe (-1: új)
  let pelda = null;              // 📌 a kártyáról: { cim, url, jo }
  let szamok = null;             // v1.16: szabályonként [eldöntetlen, vár javaslatra]
  let tartJelolt = null;         // v1.16: a 📝 lista: [{ cel, ids }]
  let tartKulcs = null;          // a legutóbbi számolás kijelölése (ugyanarra nem számol újra)
  let lepcsoDb = 0;              // v1.17: 🪜 a 2. körre váró cikkek
  let torles = null;             // v1.17: 🗑 a tömeges törlés állapota (szöveg), amíg fut
  let torMinta = null;           // v1.17: { ids: {hr: [...]}, n } – a minta után ezt törli
  let kerdesek = [];             // a nyitott kérdések
  let kIdx = 0;
  const nincsNativ = () => typeof NATIVE.triageAllapot !== 'function';
  const dirOf = p => String(p || '').replace(/\/[^/]*$/, '');
  const tDir = () => dirOf(env.getPath('hr')) + '/Triage';
  const szabPath = () => tDir() + '/szabalyaim.txt';

  // ── az árak a 📝 Tartalom fül szerint (modellenként megjegyezve) ─────────────────────────────
  function arak() {
    let sajat = {}; try { sajat = JSON.parse(lsGet('ck_tt_arak', '{}')) || {}; } catch { /* nincs */ }
    const o = {};
    for (const l of Object.values(MODELLEK)) for (const x of l) o[x.m] = [x.be, x.ki];
    return { ...o, ...sajat };
  }
  async function beallit(o) {
    if (nincsNativ()) return null;
    try {
      all = await NATIVE.triageBeallit({ hrPath: env.getPath('hr'), hbPath: env.getPath('hb'), bmPath: env.getPath('bm'),
        naploPath: env.getPath('naplo'), triageDir: tDir(), arak: JSON.stringify(arak()), ...o });
      return all;
    } catch (e) { toast('⚠️ ' + errText(e), 4000); return null; }
  }
  async function frissitAllapot() {
    if (nincsNativ()) return null;
    try { all = await NATIVE.triageAllapot(); } catch { /* marad */ }
    return all;
  }

  function esemeny(ev) {
    if (!ev) return;
    all = ev;
    if (ev.tipus === 'vege') {
      toast(`🧭 Triage vége: ${ev.ok || ''}`, 5000);
      if (env.onValtozas) env.onValtozas();
      if (env.isTabVisible()) refresh();
      return;
    }
    if (env.isTabVisible()) { paintFutas(); paintNaplo(); }
  }
  try { NATIVE.addListener('triage', esemeny); } catch { /* böngészőben nincs */ }

  // ── 🧩 szabályok betöltése / mentése ─────────────────────────────────────────────────────────
  async function szabalyBetolt() {
    try { const r = await NATIVE.readText({ path: szabPath() }); szab = parseSzabalyok(r && r.exists ? r.text : ''); }
    catch { szab = []; }
    szabBetoltve = true;
    return szab;
  }
  async function szabalyMent() {
    await NATIVE.writeText({ path: szabPath(), text: szabalyokSzoveg(szab) });
    if (env.onValtozas) env.onValtozas();
  }

  // ── állapot ──────────────────────────────────────────────────────────────────────────────────
  const FELADAT = { profil: '📊 Profilkészítés', javaslat: '🤖 AI-javaslatok', megjegyzes: '🗒 Megjegyzések', szabaly: '🧩 AI-javaslatok a kijelölt szabályokra',
    masodik: '🪜 2. kör: a bizonytalanok a többi AI-nak' };
  function paintFutas() {
    const box = $('tg-status');
    if (nincsNativ()) { box.className = 'box no'; box.textContent = 'A Triage-hoz az új (v1.8) APK kell.'; return; }
    const a = all || {};
    if (a.fut) {
      box.className = 'box ok tt-fix';
      const sor = h => `<div class="tt-sor">${h || '&nbsp;'}</div>`;
      box.innerHTML = sor(`▶ ${esc(FELADAT[a.feladat] || a.feladat)} · ${esc(tartam(Date.now() - (a.kezdet || Date.now())))}`) +
        sor(a.futOssz ? `<b>${fmt(a.futDb || 0)}</b> / ${fmt(a.futOssz)}${a.futKerdes ? ` · ❓ ${fmt(a.futKerdes)}` : ''}${a.futLepcso ? ` · 🪜 ${fmt(a.futLepcso)}` : ''}${a.futUj ? ` · 🆕 ${fmt(a.futUj)}` : ''}${a.futHibas ? ` · ⚠️ ${fmt(a.futHibas)}` : ''}` : '&nbsp;') +
        sor(`Költség: ${dollar(a.futMikro)}`) + sor(esc(a.allapot || ''));
    } else {
      let u = null; try { u = JSON.parse(a.utolso || 'null'); } catch { /* nincs */ }
      box.className = 'box' + (u && u.hiba ? ' no' : '');
      box.innerHTML = '⏹ Nem fut' + (u ? `<br>Legutóbb (${esc(mikor(u.kezdet))}): ${esc(FELADAT[u.feladat] || u.feladat)} · ${esc(u.ok || '')} · ${dollar(u.mikro)} · ${esc(tartam(u.ms || 0))}` : '');
    }
    for (const id of ['tg-profil', 'tg-javaslat', 'tg-megj']) { $(id).style.display = a.fut ? 'none' : ''; $(id).disabled = nincsNativ(); }
    $('tg-masodik').disabled = !!a.fut || !lepcsoDb; $('tg-kij-masodik').disabled = !!a.fut || !lepcsoDb;
    paintKijFutas();
    $('tg-stop').style.display = a.fut ? '' : 'none';
    $('tg-koltseg').innerHTML = `Összesen: <b>${dollar(a.osszMikro)}</b> (profil, javaslat, megjegyzés)`;
  }
  function paintNaplo() {
    let l = []; try { l = JSON.parse((all && all.naplo) || '[]'); } catch { /* nincs */ }
    $('tg-naplo').innerHTML = l.slice(0, 30).map(x => `<div class="gy-row${['⛔', '⚠️'].includes(x.j) ? ' err' : ''}">` +
      `<span class="gy-n">${esc(x.j)} ${esc(x.c)}</span><span class="tt-ido">${esc(mikor(x.t).slice(-5))}</span>` +
      (x.i ? `<span class="gy-t">${esc(x.i)}</span>` : '') + '</div>').join('');
  }

  // ── beállítások ──────────────────────────────────────────────────────────────────────────────
  const JELOLOK = { 'tg-forr-hr': 'forr_hr', 'tg-forr-hb': 'forr_hb', 'tg-forr-bm': 'forr_bm', 'tg-forr-naplo': 'forr_naplo',
    'tg-d-indok': 'd_indok', 'tg-d-nelkul': 'd_nelkul', 'tg-d-aiok': 'd_aiok', 'tg-cel-hr': 'cel_hr', 'tg-cel-hb': 'cel_hb', 'tg-cel-bm': 'cel_bm',
    'tg-csak-tart': 'csakTartalom', 'tg-veletlen': 'veletlen', 'tg-dontottek': 'dontottekIs', 'tg-lepcsos': 'lepcsos' };
  const LEPTETO = { adag: ['tg-adag', 100, 50000, 'Adag mérete'], db: ['tg-db', 1, 500000, 'Cikkek száma'], hasonlo: ['tg-hasonlo', 0, 20, 'Hasonló döntések'],
    kerdesSzint: ['tg-khatar', 1, 5, '❓ Kérdés-határ (szint)'], kerdesMax: ['tg-kmax', 0, 1000, 'Kérdések futásonként'], megjMax: ['tg-megjmax', 1, 100000, 'Megjegyzések futásonként'],
    lepcsoSzint: ['tg-lhatar', 1, 5, '🪜 Lépcsős határ (szint)'] };
  function paintBeall() {
    const a = all || {};
    for (const [id, k] of Object.entries(JELOLOK)) $(id).checked = !!a[k];
    for (const [k, [id]] of Object.entries(LEPTETO)) if (a[k] != null) $(id).value = a[k];
    $('tg-db-label').textContent = a.veletlen ? 'véletlenszerűen kiválasztott cikk' : 'a legújabb cikkek közül';
    $('tg-lepcso-be').style.display = a.lepcsos ? '' : 'none';
    $('tg-auto-indok').checked = autoIndokBe();
    const aik = a.aik || {};
    $('tg-aik').innerHTML = AI.map(ai => {
      const x = aik[ai] || {};
      return `<div class="tg-ai"><div class="check-row" style="border-bottom:none"><input type="checkbox" id="tg-ai-${ai}"${x.be !== false ? ' checked' : ''}>` +
        `<label for="tg-ai-${ai}"><b>${AI_NEV[ai]}</b> ${x.kulcs ? '🔑' : '<span class="gy-err">✘ nincs kulcs (📝 Tartalom fül)</span>'}</label>` +
        `${x.kulcs ? `<button class="tg-mini" data-lek="${ai}" style="margin-left:auto">🔄 Modellek</button>` : ''}</div>` +
        `<div class="tt-row"><input type="text" class="txt-input mono" id="tg-m-${ai}" value="${esc(x.m || '')}" placeholder="besorolás" autocapitalize="off" spellcheck="false">` +
        `<input type="text" class="txt-input mono" id="tg-pm-${ai}" value="${esc(x.pm || '')}" placeholder="profil" autocapitalize="off" spellcheck="false"></div>` +
        `<div class="info" style="margin-top:2px">${x.profil ? `📊 profil: ${esc(mikor(x.profilIdo))} · ${fmt(x.profilDb || 0)} döntésből <button class="tg-mini" data-profil="${ai}">👁 megnéz</button>` : '📊 még nincs profil'}</div></div>`;
    }).join('');
    for (const ai of AI) $('tg-ai-' + ai).onchange = async () => { await beallit({ ['ai_' + ai]: $('tg-ai-' + ai).checked }); toast(`${AI_NEV[ai]}: ${$('tg-ai-' + ai).checked ? 'be' : 'ki'}`, 1500); };
  }

  async function paintSzamok() {
    // a profil óta hozott új döntések, a nyitott kérdések, a megjegyzésre várók
    const a = all || {};
    let uj = 0;
    try {
      for (const db of ['hr', 'hb', 'bm']) if (env.isDbOpen(db)) uj += Number((await env.q(db, "SELECT COUNT(*) FROM bookmarks WHERE COALESCE(decision, '') <> '' AND COALESCE(decided_by, '') IN ('en', '')"))[0][0]) || 0;
    } catch { /* nem végzetes */ }
    const kul = a.profilKeszult ? uj - (a.profilDontesek || 0) : 0;
    $('tg-profil-info').innerHTML = a.profilKeszult
      ? `Legutóbbi profil: <b>${esc(mikor(a.profilKeszult))}</b> · ${fmt(a.profilDontesek || 0)} döntésből` + (kul >= 500 ? `<br>💡 Azóta kb. ${fmt(kul)} új döntésed van – érdemes új profilt készíteni.` : '')
      : 'Még nincs profil – előbb ezt készítsd el.';
    try {
      const n = env.isDbOpen('naplo') ? Number((await env.q('naplo', 'SELECT COUNT(*) FROM naplo WHERE megj_kell = 1'))[0][0]) || 0 : null;
      $('tg-megj-info').textContent = n == null ? 'A napló nincs megnyitva.' : n ? `${fmt(n)} törölt cikk vár megjegyzésre.` : 'Nincs megjegyzésre váró cikk.';
    } catch { $('tg-megj-info').textContent = '–'; }
  }

  // ── ❓ kérdések ──────────────────────────────────────────────────────────────────────────────
  const KERDES_SQL = "SELECT id, COALESCE(NULLIF(orig_title, ''), title, ''), COALESCE(url, ''), COALESCE(note, ''), COALESCE(ai_detail, ''), " +
    "COALESCE(ai_decision, ''), ai_score, COALESCE(NULLIF(domain, ''), source, ''), COALESCE(category, ''), COALESCE(NULLIF(TRIM(custom_tags), ''), tags, '') " +
    "FROM bookmarks WHERE COALESCE(decision, '') = '' AND COALESCE(ai_detail, '') LIKE '%\"kerdes\":1%' ORDER BY ai_score LIMIT 200";
  async function kerdesBetolt() {
    kerdesek = [];
    for (const db of ['hr', 'hb', 'bm']) {
      if (!env.isDbOpen(db)) continue;
      try {
        for (const r of await env.q(db, KERDES_SQL)) {
          let det = {}; try { det = JSON.parse(r[4]); } catch { /* sérült */ }
          kerdesek.push({ db, id: r[0], cim: r[1], url: r[2], note: r[3], det, d: r[5], p: r[6], dom: r[7], kat: r[8], cimkek: r[9] });
        }
      } catch { /* régi felépítés */ }
    }
    kerdesek.sort((a, b) => (a.p ?? 0) - (b.p ?? 0));
    if (kIdx >= kerdesek.length) kIdx = 0;
    paintKerdes();
  }
  function paintKerdes() {
    const box = $('tg-kerdes');
    $('tg-kerdes-info').textContent = kerdesek.length ? `${fmt(kerdesek.length)} nyitott kérdés – a legbizonytalanabbak elöl` : 'Nincs nyitott kérdés. (A bizonytalan cikkekhez az AI-javaslatok futása közben készülnek.)';
    if (!kerdesek.length) { box.innerHTML = ''; return; }
    const k = kerdesek[kIdx];
    const ai = AI.filter(x => k.det[x]).map(x => {
      const v = k.det[x];
      return `<div class="ai-row">${normD(v.d) === 'torolni' ? '🗑' : normD(v.d) ? '📖' : '⚠️'} <b>${AI_NEV[x]}</b> ${vSzint(v) != null ? vSzint(v) + '. szint' : ''}` +
        (v.q ? `<div class="tg-q">❓ ${esc(v.q)}</div>` : v.r ? `<div class="ai-why">${esc(v.r)}</div>` : '') + '</div>';
    }).join('');
    box.innerHTML = `<div class="tg-kartya"><div class="tg-kfej">${kIdx + 1} / ${kerdesek.length} · ${esc(env.dbFile(k.db))} · ${esc(k.dom)}${k.kat ? ' · ' + esc(k.kat) : ''}</div>` +
      `<div class="tg-kcim">${esc(k.cim)}</div>${k.note ? `<div class="ai-note">${esc(k.note)}</div>` : ''}` +
      `<div class="tri-box ai">${ai}<div class="ai-row ai-sum">Közös: ${k.d === 'torolni' ? '🗑 törölni' : '📖 olvasni'} ${k.p != null ? `<b>${szintBol(k.p)}. szint</b>` : ''}</div></div>` +
      `<textarea id="tg-valasz" class="txt-input" rows="3" placeholder="✍️ A válaszod (indoklás) – ebből tanul a következő profil"></textarea>` +
      `<div class="tt-row"><button class="big-btn2" id="tg-k-kell">📖 Kell</button><button class="big-btn2" id="tg-k-nem">🗑 Nem kell</button></div>` +
      `<div class="tt-row"><button class="big-btn2" id="tg-k-tovabb">⏭ Később</button><button class="big-btn2" id="tg-k-szab">➕ Szabálynak</button><button class="big-btn2" id="tg-k-nyit">🌐 Cikk</button></div></div>`;
    $('tg-k-kell').onclick = () => kerdesValasz('olvasni');
    $('tg-k-nem').onclick = () => kerdesValasz('torolni');
    $('tg-k-tovabb').onclick = () => { kIdx = (kIdx + 1) % kerdesek.length; paintKerdes(); };
    $('tg-k-nyit').onclick = async () => { try { await NATIVE.openUrl({ url: k.url }); } catch (e) { toast('❌ ' + errText(e), 3000); } };
    $('tg-k-szab').onclick = () => {
      const v = $('tg-valasz').value.trim();
      szerkeszt(-1, { nev: '', csoport: 'kell', kulcsszavak: [], kivetelek: [], indoklas: v, igen: '', nem: '', peldak: [{ jo: true, cim: k.cim, url: k.url }] });
      toast('🧩 Új szabály a válaszodból – add meg a nevét és a kulcsszavakat', 3500);
    };
  }
  async function kerdesValasz(dontes) {
    const k = kerdesek[kIdx]; if (!k) return;
    const v = $('tg-valasz').value.trim();
    if (!v && !confirm('Indoklás nélkül döntesz? (A válaszodból tanul a következő profil.)')) return;
    try {
      const t = tsNow();
      await env.run(k.db, 'UPDATE bookmarks SET decision = ?, decided_by = ?, decided_at = ?, reason = ?, updated_at = ? WHERE id = ?', [dontes, 'en', t, v, t, k.id]);
      toast(`${dontes === 'torolni' ? '🗑 Nem kell' : '📖 Kell'}${v ? ' + indoklás' : ''}`, 1800);
      kerdesek.splice(kIdx, 1);
      if (kIdx >= kerdesek.length) kIdx = 0;
      paintKerdes();
      if (env.onValtozas) env.onValtozas();
    } catch (e) { toast('❌ ' + errText(e), 4000); }
  }

  // ── 🧩 szabályok: lista, szerkesztő, szöveges mód ─────────────────────────────────────────────
  function paintSzabalyok() {
    const l = $('tg-szab-lista');
    $('tg-pelda-info').style.display = pelda ? '' : 'none';
    if (pelda) $('tg-pelda-info').innerHTML = `📌 Melyik szabály példája legyen: <b>${esc(pelda.cim)}</b>? Koppints a ✔ (kell) vagy a ✘ (nem kell) gombra. <button class="tg-mini" id="tg-pelda-megse">Mégse</button>`;
    l.innerHTML = szab.length ? szab.map((s, i) => `<div class="gy-row tt-hk"><label class="gy-n tg-kij-n"><input type="checkbox" class="tg-kij-chk" data-kij="${i}"${kijelolt().includes(s.nev) ? ' checked' : ''}> ${esc(CSOP[s.csoport].split(' ')[0])} ${esc(s.nev)}</label>` +
      `<span class="gy-u">${s.peldak.length ? '📌' + s.peldak.length : ''}</span>` +
      (pelda ? `<span><button class="tt-hk-btn" data-pj="${i}">✔</button><button class="tt-hk-btn" data-pr="${i}">✘</button></span>` : `<button class="tt-hk-btn" data-sz="${i}" title="Szerkesztés">✏️</button>`) +
      `<span class="gy-t">${esc(s.kulcsszavak.join(', ') || '(nincs kulcsszó)')}${(s.kivetelek || []).length ? ` <i>· 🔎 kivéve: ${esc(s.kivetelek.join(', '))}</i>` : ''}${s.indoklas ? ' — ' + esc(s.indoklas) : ''}` +
      `<br><b class="tg-szam">${szamok ? (szamok[s.nev] ? szamSor(szamok[s.nev]) : '–') : '⏳ számolás…'}</b></span></div>`).join('')
      : '<div class="info" style="padding:8px">Még nincs szabály. ➕ Új szabály, vagy 📝 Szövegként (beillesztheted az egészet).</div>';
    if (pelda) $('tg-pelda-megse').onclick = () => { pelda = null; paintSzabalyok(); };
    paintKij();
  }
  /** v1.17: [eldöntetlen, AI-ra vár, törölhető] */
  const szamSor = x => `${fmt(x[0])} eldöntetlen · 🤖 ${fmt(x[1])} AI-ra vár` + (x[2] ? ` · 🗑 ${fmt(x[2])} törölhető` : '');
  function szerkeszt(i, s) {
    szerk = i;
    const x = s || szab[i];
    $('tg-szab-edit').style.display = '';
    $('tg-sz-nev').value = x.nev; $('tg-sz-kulcs').value = x.kulcsszavak.join(', '); $('tg-sz-kiv').value = (x.kivetelek || []).join(', ');
    $('tg-sz-indok').value = x.indoklas; $('tg-sz-igen').value = x.igen; $('tg-sz-nem').value = x.nem;
    $('tg-sz-peldak').value = x.peldak.map(p => `${p.jo ? '+' : '-'} ${p.cim}${p.url ? ' | ' + p.url : ''}`).join('\n');
    document.querySelectorAll('#tg-sz-csop button').forEach(b => b.classList.toggle('on', b.dataset.cs === x.csoport));
    $('tg-sz-torol').style.display = i >= 0 ? '' : 'none';
    $('tg-szab-edit').scrollIntoView({ block: 'nearest' });
  }
  $('tg-szab-lista').addEventListener('click', async ev => {
    const b = ev.target.closest('[data-sz],[data-pj],[data-pr]'); if (!b) return;
    if (b.dataset.sz != null) { szerkeszt(Number(b.dataset.sz)); return; }
    const i = Number(b.dataset.pj ?? b.dataset.pr), jo = b.dataset.pj != null;
    szab[i].peldak.push({ jo, cim: pelda.cim, url: pelda.url });
    try { await szabalyMent(); toast(`📌 Példa (${jo ? 'kell' : 'nem kell'}) → ${szab[i].nev}`, 2500); } catch (e) { toast('❌ ' + errText(e), 4000); }
    pelda = null; paintSzabalyok();
  });
  document.querySelectorAll('#tg-sz-csop button').forEach(b => b.addEventListener('click', () =>
    document.querySelectorAll('#tg-sz-csop button').forEach(x => x.classList.toggle('on', x === b))));
  $('tg-szab-uj').onclick = () => szerkeszt(-1, { nev: '', csoport: 'kell', kulcsszavak: [], kivetelek: [], indoklas: '', igen: '', nem: '', peldak: [] });
  $('tg-sz-megse').onclick = () => { $('tg-szab-edit').style.display = 'none'; };
  $('tg-sz-ment').onclick = async () => {
    const nev = $('tg-sz-nev').value.trim().replace(/[[\]]/g, '');
    if (!nev) { toast('⚠️ Adj nevet a szabálynak', 2500); return; }
    const egysor = v => v.replace(/\s*\n\s*/g, ' ').trim();
    const s = { nev, csoport: (document.querySelector('#tg-sz-csop button.on') || {}).dataset?.cs || 'kell',
      kulcsszavak: $('tg-sz-kulcs').value.split(',').map(x => x.trim()).filter(Boolean),
      kivetelek: $('tg-sz-kiv').value.split(',').map(x => x.trim()).filter(Boolean),
      indoklas: egysor($('tg-sz-indok').value), igen: egysor($('tg-sz-igen').value), nem: egysor($('tg-sz-nem').value),
      peldak: $('tg-sz-peldak').value.split('\n').map(x => x.trim()).filter(Boolean).map(x => {
        const jo = !x.startsWith('-'); const t = x.replace(/^[+-]\s*/, ''); const i = t.lastIndexOf(' | ');
        return { jo, cim: i > 0 ? t.slice(0, i).trim() : t, url: i > 0 ? t.slice(i + 3).trim() : '' };
      }) };
    if (szerk >= 0) szab[szerk] = s; else szab.push(s);
    try { await szabalyMent(); toast(`🧩 Mentve: ${nev}`, 2000); $('tg-szab-edit').style.display = 'none'; paintSzabalyok(); szabalySzamol().then(paintSzabalyok); }
    catch (e) { toast('❌ ' + errText(e), 4000); }
  };
  $('tg-sz-torol').onclick = async () => {
    if (szerk < 0 || !confirm(`Törlöd ezt a szabályt: ${szab[szerk].nev}?`)) return;
    szab.splice(szerk, 1);
    try { await szabalyMent(); toast('🗑 Szabály törölve', 2000); $('tg-szab-edit').style.display = 'none'; paintSzabalyok(); }
    catch (e) { toast('❌ ' + errText(e), 4000); }
  };
  $('tg-szab-szoveg').onclick = async () => {
    const r = $('tg-szab-raw');
    if (r.style.display === 'none') {
      try { const f = await NATIVE.readText({ path: szabPath() }); $('tg-raw').value = f && f.exists ? f.text : szabalyokSzoveg(szab); }
      catch { $('tg-raw').value = szabalyokSzoveg(szab); }
      r.style.display = '';
    } else r.style.display = 'none';
  };
  $('tg-raw-ment').onclick = async () => {
    const t = $('tg-raw').value;
    try {
      await NATIVE.writeText({ path: szabPath(), text: t.endsWith('\n') ? t : t + '\n' });
      szab = parseSzabalyok(t); paintSzabalyok(); $('tg-szab-raw').style.display = 'none';
      toast(`🧩 Mentve: ${szab.length} szabály`, 2500);
      if (env.onValtozas) env.onValtozas();
    } catch (e) { toast('❌ ' + errText(e), 4000); }
  };
  const autoIndokBe = () => lsGet('ck_tg_auto_indok', '1') === '1';
  $('tg-auto-indok').onchange = () => { lsSet('ck_tg_auto_indok', $('tg-auto-indok').checked ? '1' : '0'); toast($('tg-auto-indok').checked ? '🧩 A szabály indoka a cikkhez kerül' : '🧩 Kikapcsolva', 2000); };

  // ── 📈 pontosság és eltérés ──────────────────────────────────────────────────────────────────
  async function paintPontossag() {
    const box = $('tg-pontos');
    box.textContent = 'Számolás…';
    const st = Object.fromEntries(AI.map(a => [a, { n: 0, ok: 0, elt: 0, h: 0 }]));
    try {
      for (const db of ['hr', 'hb', 'bm']) {
        if (!env.isDbOpen(db)) continue;
        for (const [dec, by, det0] of await env.q(db, "SELECT COALESCE(decision, ''), COALESCE(decided_by, ''), ai_detail FROM bookmarks WHERE COALESCE(ai_detail, '') LIKE '{%' ORDER BY id DESC LIMIT 30000")) {
          let det; try { det = JSON.parse(det0); } catch { continue; }
          const v = Object.fromEntries(AI.filter(a => det[a] && normD(det[a].d)).map(a => [a, normD(det[a].d)]));
          if (dec && (by === 'en' || by === '')) for (const [a, d] of Object.entries(v)) { st[a].n++; if (d === (dec === 'torolni' ? 'torolni' : 'olvasni')) st[a].ok++; }
          const ks = Object.keys(v);
          if (ks.length === 3) for (const a of ks) { st[a].h++; const mas = ks.filter(x => x !== a); if (v[mas[0]] === v[mas[1]] && v[a] !== v[mas[0]]) st[a].elt++; }
        }
      }
      const pct = (a, b) => (b ? Math.round(a * 100 / b) + '%' : '–');
      box.innerHTML = '<table class="tg-tabla"><tr><th>AI</th><th>Egyezik veled</th><th>Eltér a másik kettőtől</th></tr>' +
        AI.map(a => `<tr><td>${AI_NEV[a]}</td><td><b>${pct(st[a].ok, st[a].n)}</b> <small>(${fmt(st[a].n)})</small></td><td>${pct(st[a].elt, st[a].h)} <small>(${fmt(st[a].h)})</small></td></tr>`).join('') +
        '</table>';
    } catch (e) { box.textContent = '❌ ' + errText(e); }
  }

  // ── gombok ───────────────────────────────────────────────────────────────────────────────────
  async function indit(feladat) {
    if (nincsNativ()) return;
    const a = await beallit({});
    if (!a) return;
    try { const r = await NATIVE.ertesitesEngedely(); if (r && !r.granted) toast('🔔 Engedélyezd az értesítést – abban látod, hol tart', 3500); } catch { /* régi */ }
    try {
      await NATIVE.triageIndit({ feladat });
      toast(`🧭 ${FELADAT[feladat]} indul`, 2500);
      setTimeout(() => frissitAllapot().then(() => { paintFutas(); paintNaplo(); }), 1200);
    } catch (e) { toast('⚠️ ' + errText(e), 4500); }
  }
  $('tg-profil').onclick = () => indit('profil');
  $('tg-javaslat').onclick = () => indit('javaslat');
  $('tg-megj').onclick = () => indit('megjegyzes');
  $('tg-masodik').onclick = () => indit('masodik');
  $('tg-kij-masodik').onclick = () => indit('masodik');
  $('tg-stop').onclick = async () => { try { await NATIVE.triageLeallit(); toast('⏹ Leáll a folyamatban lévő kérés után', 2500); } catch (e) { toast('⚠️ ' + errText(e), 3000); } };
  for (const [id, k] of Object.entries(JELOLOK)) $(id).onchange = async () => { await beallit({ [k]: $(id).checked }); paintBeall(); };
  document.querySelectorAll('[data-tg]').forEach(btn => btn.addEventListener('click', () => {
    const [mezo, lepes] = btn.dataset.tg.split(':'); const [id, a, b] = LEPTETO[mezo];
    const v = egeszVagy($(id).value, a, b) ?? a; $(id).value = Math.max(a, Math.min(b, v + Number(lepes)));
  }));
  document.querySelectorAll('[data-tg-ok]').forEach(btn => btn.addEventListener('click', async () => {
    const k = btn.dataset.tgOk; const [id, a, b, nev] = LEPTETO[k];
    const v = egeszVagy($(id).value, a, b);
    if (v == null) { toast(`⚠️ ${fmt(a)} és ${fmt(b)} közötti egész számot írj`, 3000); paintBeall(); return; }
    await beallit({ [k]: v }); paintBeall(); toast(`✔ ${nev}: ${fmt(v)}`, 2000);
  }));
  $('tg-modell-ment').onclick = async () => {
    const o = {}; for (const ai of AI) { o['m_' + ai] = $('tg-m-' + ai).value.trim(); o['pm_' + ai] = $('tg-pm-' + ai).value.trim(); }
    await beallit(o); paintBeall(); toast('✔ Modellek mentve (az árakat a 📝 Tartalom fülön állíthatod)', 3000);
  };
  $('tg-aik').addEventListener('click', async ev => {
    const lek = ev.target.closest('[data-lek]');
    if (lek) {   // v1.19: 🔄 a szolgáltató aktuális modelljei → besorolás / profil mező, mentéssel
      const ai = lek.dataset.lek;
      env.modellValaszto(ai, [{ k: 'm', nev: '➜ besorolás' }, { k: 'pm', nev: '➜ profil' }], async (m, cel) => {
        $(`tg-${cel}-${ai}`).value = m;
        $('tg-modell-ment').click();
      }, [$('tg-m-' + ai).value.trim(), $('tg-pm-' + ai).value.trim()]);
      return;
    }
    const b = ev.target.closest('[data-profil]'); if (!b) return;
    const view = $('tg-profil-view');
    try {
      const r = await NATIVE.readText({ path: `${tDir()}/profil_${b.dataset.profil}.txt` });
      view.textContent = r && r.exists ? r.text : '(nincs profil)'; view.style.display = '';
      view.scrollIntoView({ block: 'nearest' });
    } catch (e) { toast('❌ ' + errText(e), 3000); }
  });
  $('tg-pontos-btn').onclick = paintPontossag;
  $('tg-kerdes-btn').onclick = kerdesBetolt;

  // ── v1.16: 🧩 a kijelölt szabályokra – 👁 megnézem, 🧭 Triage, 📝 tartalom majd Triage ─────────────────────
  const kijelolt = () => String((all && all.szabalySzuro) || '').split('\n').filter(n => n && szab.some(s => s.nev === n));
  const celok = () => ['hr', 'hb', 'bm'].filter(c => all && all['cel_' + c] && env.isDbOpen(c));
  const kijKulcs = () => [...new Set(szab.filter(s => kijelolt().includes(s.nev)).flatMap(s => s.kulcsszavak.map(k => k.trim()).filter(Boolean)))];
  const tartAi = () => lsGet('ck_tg_tart_ai', 'koteg');

  async function szabalySzamol() {
    szamok = null;
    if (nincsNativ() || typeof NATIVE.triageSzabalySzamok !== 'function') return;
    try { const r = await NATIVE.triageSzabalySzamok(); szamok = (r && r.szamok) || {}; } catch { szamok = {}; }
  }
  /** A szabályhoz illő azonosítók egy fájlban (ékezetfüggetlen, a címben, címkékben, kategóriában, webcímben). */
  async function illoIdk(db, kulcsok, felt) {
    if (!kulcsok.length) return [];
    const cols = ["COALESCE(NULLIF(orig_title, ''), title, '')", "COALESCE(custom_tags, '') || ' ' || COALESCE(tags, '')", "COALESCE(category, '')", "COALESCE(url, '')"];
    const mintak = kulcsok.map(foldMinta);
    const w = mintak.flatMap(() => cols.map(c => `${c} LIKE ? ESCAPE '\\'`)).join(' OR ');
    const r = await NATIVE.searchIds({ db, sql: `SELECT id, ${cols.join(', ')} FROM bookmarks WHERE ${felt} AND (${w})`,
      params: mintak.flatMap(m => cols.map(() => m)), needle: kulcsok[0], needles: kulcsok, fold: true, word: false, shuffle: false });
    return String((r && r.csv) || '').split(',').filter(Boolean).map(Number);
  }
  /** A 📝 jelöltjei: eldöntetlen, nincs tartalma, a tartalomírás még nem próbálta, és a javaslat „olvasni” vagy bizonytalan. */
  async function tartalomJeloltek() {
    const kulcs = kijKulcs(), hatar = env.aiLimit ? env.aiLimit() : 70, out = [];
    for (const c of celok()) {
      const tf = c === 'hr' ? "COALESCE(ai_status, '') = ''" : "COALESCE(ai_status, '') NOT LIKE 'HIBA%' AND COALESCE(ai_status, '') NOT LIKE 'KÖTEG%'";
      const felt = `COALESCE(decision, '') = '' AND COALESCE(url, '') <> '' AND TRIM(COALESCE(note, '')) = '' AND ${tf}`
        + ` AND (ai_decision = 'olvasni' OR (COALESCE(ai_decision, '') <> '' AND COALESCE(ai_score, 0) < ${Number(hatar) || 70}))`;
      const ids = await illoIdk(c, kulcs, felt);
      if (ids.length) out.push({ cel: c, ids });
    }
    return out;
  }
  async function paintKij() {
    const box = $('tg-kij-info'); if (!box) return;
    const k = kijelolt();
    document.querySelectorAll('#tg-kij-ai button').forEach(b => b.classList.toggle('on', b.dataset.ai === tartAi()));
    const fut = !!(all && all.fut);
    ['tg-kij-mutat', 'tg-kij-triage', 'tg-kij-tartalom'].forEach(id => { $(id).disabled = !k.length || fut; });
    const torN = k.reduce((a, x) => a + (szamok && szamok[x] ? (szamok[x][2] || 0) : 0), 0);
    const vanKiv = szab.some(s => k.includes(s.nev) && (s.kivetelek || []).length);
    $('tg-kij-torol').disabled = !vanKiv || fut || !!torles || (szamok != null && !torN);
    $('tg-kij-torol').textContent = !vanKiv ? '🗑 Tömeges törlés (a kijelölt szabálynak nincs kivétel-szava)' : `🗑 Tömeges törlés – kivétel-szó nélküliek${szamok ? ` (${fmt(torN)})` : ''}`;
    if (!k.length) { box.innerHTML = 'Jelölj ki egy vagy több szabályt a négyzettel (fent).'; $('tg-kij-tart').textContent = '–'; paintLanc(); return; }
    const n = k.reduce((a, x) => a + (szamok && szamok[x] ? szamok[x][1] : 0), 0);
    box.innerHTML = `Kijelölve: <b>${k.map(esc).join(', ')}</b>${szamok ? ` · <b>${fmt(n)}</b> cikk vár javaslatra` : ''} (${celok().map(c => env.dbFile(c)).join(', ') || 'nincs cél-fájl'})`
      + `<br><small>Egy futás legfeljebb ${fmt((all && all.db) || 1000)} cikk (fent: „Egy futás”) – a 3 AI a cím alapján javasol, tartalom nélkül is.</small>`;
    const kulcs = k.join('|') + '#' + celok().join(',') + '#' + tartAi();
    if (kulcs === tartKulcs && tartJelolt) { paintLanc(); return; }       // ugyanaz a kijelölés: nem számol újra
    tartKulcs = kulcs;
    $('tg-kij-tart').textContent = '⏳ számolás…';
    try {
      tartJelolt = await tartalomJeloltek();
      const m = tartJelolt.reduce((a, x) => a + x.ids.length, 0);
      $('tg-kij-tart').innerHTML = m ? `<b>${fmt(m)}</b> cikk vár tartalomra (olvasásra javasolt vagy bizonytalan, még nincs összefoglalója)` + (tartJelolt.length > 1 ? ': ' + tartJelolt.map(x => `${env.dbFile(x.cel)} ${fmt(x.ids.length)}`).join(', ') : '')
        : 'Nincs olyan cikk, amihez tartalom kellene – előbb a 🧭 Triage javasoljon.';
      $('tg-kij-tartalom').disabled = !m || fut;
    } catch (e) { $('tg-kij-tart').textContent = '❌ ' + errText(e); }
    paintLanc();
  }
  $('tg-szab-lista').addEventListener('change', async ev => {
    const c = ev.target.closest('.tg-kij-chk'); if (!c) return;
    const nev = szab[Number(c.dataset.kij)].nev;
    const k = new Set(kijelolt()); if (c.checked) k.add(nev); else k.delete(nev);
    await beallit({ szabalySzuro: [...k].join('\n') });
    paintKij();
  });
  $('tg-kij-ai').addEventListener('click', ev => { const b = ev.target.closest('[data-ai]'); if (!b) return; lsSet('ck_tg_tart_ai', b.dataset.ai); paintKij(); });
  $('tg-kij-mutat').onclick = () => {
    const c = celok(); if (!c.length) { toast('Nincs kijelölt cél-fájl a javaslatokhoz (fent: „Melyik fájlok cikkeire”)'); return; }
    const kulcs = kijKulcs(); if (!kulcs.length) { toast('A kijelölt szabályoknak nincs kulcsszava'); return; }
    env.szabalyMutat(c.includes(env.act ? env.act() : 'hr') ? (env.act ? env.act() : 'hr') : c[0], kulcs, kijelolt().join(', '));
  };
  $('tg-kij-triage').onclick = () => indit('szabaly');

  // a lánc (📝 → 📦 köteg → 🧭): localStorage-ban, hogy az app bezárása után is folytatódjon
  const lancOlv = () => { try { return JSON.parse(lsGet('ck_tg_lanc', 'null')); } catch { return null; } };
  const lancIr = l => lsSet('ck_tg_lanc', l ? JSON.stringify(l) : 'null');
  function paintLanc() {
    const l = lancOlv(), box = $('tg-lanc'); if (!box) return;
    box.style.display = l ? '' : 'none'; $('tg-lanc-stop').style.display = l ? '' : 'none';
    if (!l) return;
    const ossz = l.lepesek.reduce((a, x) => a + x.ids.length, 0);
    box.innerHTML = `⛓ <b>${esc(l.nevek)}</b>: ` + (l.allapot === 'tartalom' ? `📝 tartalomírás (${esc(env.dbFile(l.lepesek[l.i].cel))}, ${fmt(l.lepesek[l.i].ids.length)} cikk)`
      : l.allapot === 'koteg' ? `📦 a köteg feldolgozására vár (${fmt(ossz)} cikk) – ha visszajött, magától indul a 🧭 Triage` : '…') + ' → utána 🧭 Triage';
  }
  async function lancTartalom(l) {
    const lp = l.lepesek[l.i], ai = l.ai === 'koteg' ? 'claude' : l.ai;
    let ar = {}; try { ar = JSON.parse(lsGet('ck_tt_arak', '{}')) || {}; } catch { /* nincs */ }
    const modell = lsGet('ck_tt_modell_' + ai, '') || (MODELLEK[ai] && MODELLEK[ai][0].m) || '';
    const x = ar[modell] || ((MODELLEK[ai] || []).find(y => y.m === modell) || {});
    const be = Array.isArray(x) ? x[0] : x.be, ki = Array.isArray(x) ? x[1] : x.ki;
    await NATIVE.tartalomLista({ cel: lp.cel, ids: lp.ids, ai, modell, kotegelt: l.ai === 'koteg', ...(be != null ? { arBe: be, arKi: ki } : {}) });
  }
  $('tg-kij-tartalom').onclick = async () => {
    if (!tartJelolt || !tartJelolt.length) return;
    const l = { lepesek: tartJelolt, i: 0, ai: tartAi(), allapot: 'tartalom', nevek: kijelolt().join(', '), kezdet: Date.now() };
    try {
      await lancTartalom(l); lancIr(l);
      toast(`📝 Tartalom indul: ${fmt(tartJelolt.reduce((a, x) => a + x.ids.length, 0))} cikk · ${l.ai === 'koteg' ? '📦 Claude kötegelt' : AI_NEV[l.ai]} – utána 🧭 Triage`, 3500);
    } catch (e) { toast('❌ ' + errText(e), 4500); }
    paintLanc();
  };
  $('tg-lanc-stop').onclick = () => { lancIr(null); paintLanc(); toast('⛓ A lánc megszakítva (a futó tartalomírás megy tovább, a 🧭 nem indul magától)', 3500); };
  /** A lánc következő lépése: a tartalomírás vége után a következő fájl, majd (köteg esetén a visszaérkezés után) a 🧭. */
  async function lancTovabb(tartalomVege) {
    const l = lancOlv(); if (!l) return;
    if (l.allapot === 'tartalom' && tartalomVege) {
      if (l.i + 1 < l.lepesek.length) { l.i++; lancIr(l); try { await lancTartalom(l); } catch (e) { toast('❌ ' + errText(e), 4000); lancIr(null); } paintLanc(); return; }
      l.allapot = l.ai === 'koteg' ? 'koteg' : 'triage'; lancIr(l);
    }
    if (l.allapot === 'koteg') {
      let uton = 0;
      for (const lp of l.lepesek) {
        for (let i = 0; i < lp.ids.length; i += 900) {
          const r = await env.q(lp.cel, `SELECT COUNT(*) FROM bookmarks WHERE id IN (${lp.ids.slice(i, i + 900).map(Number).join(',')}) AND COALESCE(ai_status, '') LIKE 'KÖTEG%'`).catch(() => [[1]]);
          uton += Number(r[0][0]) || 0;
        }
      }
      if (uton > 0) { paintLanc(); return; }
      l.allapot = 'triage'; lancIr(l);
    }
    if (l.allapot === 'triage') {
      await frissitAllapot();
      if (all && all.fut) return;                  // fut egy másik Triage: majd legközelebb
      lancIr(null);
      toast(`⛓ A tartalom kész – indul a 🧭 Triage: ${l.nevek}`, 3500);
      await indit('szabaly');
    }
    paintLanc();
  }
  try { NATIVE.addListener('tartalom', ev => { if (ev && ev.tipus === 'vege') setTimeout(() => lancTovabb(true), 1500); else if (ev && ev.tipus === 'koteg') setTimeout(() => lancTovabb(false), 1500); }); } catch { /* böngészőben nincs */ }
  setInterval(() => { if (lancOlv()) lancTovabb(false); }, 5 * 60 * 1000);
  document.addEventListener('visibilitychange', () => { if (!document.hidden && lancOlv()) lancTovabb(false); });

  // ── v1.17: futásállapot a 🧩 gombok alatt, 🪜 2. kör, 🗑 tömeges törlés ─────────────────────────
  function paintKijFutas() {
    const box = $('tg-kij-futas'); if (!box) return;
    if (torles) { box.className = 'box ok'; box.innerHTML = torles; return; }
    const a = all || {};
    if (a.fut) {
      box.className = 'box ok';
      box.innerHTML = `▶ ${esc(FELADAT[a.feladat] || a.feladat)} · ${a.futOssz ? `<b>${fmt(a.futDb || 0)}</b> / ${fmt(a.futOssz)}` : '…'}` +
        `${a.futKerdes ? ` · ❓ ${fmt(a.futKerdes)}` : ''}${a.futLepcso ? ` · 🪜 ${fmt(a.futLepcso)}` : ''} · ${dollar(a.futMikro)} · ${esc(tartam(Date.now() - (a.kezdet || Date.now())))}` +
        (a.allapot ? `<br><small>${esc(a.allapot)}</small>` : '');
      return;
    }
    let u = null; try { u = JSON.parse(a.utolso || 'null'); } catch { /* nincs */ }
    box.className = 'box' + (u && u.hiba ? ' no' : '');
    box.innerHTML = u ? `⏹ Legutóbb (${esc(mikor(u.kezdet))}): ${esc(FELADAT[u.feladat] || u.feladat)}<br>${esc(u.ok || '')} · ${dollar(u.mikro)} · ${esc(tartam(u.ms || 0))}` : '⏹ Még nem futott';
  }

  const MASODIK_SQL = "SELECT COUNT(*) FROM bookmarks WHERE COALESCE(decision, '') = '' AND (COALESCE(ai_detail, '') LIKE '%\"lepcso\":1%' OR COALESCE(ai_detail, '') LIKE '%\"lepcso\": 1%')";
  async function lepcsoSzamol() {
    let n = 0;
    for (const c of celok()) { try { n += Number((await env.q(c, MASODIK_SQL))[0][0]) || 0; } catch { /* régi felépítés */ } }
    lepcsoDb = n;
    const t = n ? `🪜 2. kör: ${fmt(n)} bizonytalan → GPT + Gemini` : '🪜 2. kör: nincs bizonytalan cikk';
    $('tg-masodik').textContent = t; $('tg-kij-masodik').textContent = t;
    $('tg-kij-masodik').style.display = n ? '' : 'none';
    $('tg-masodik').disabled = $('tg-kij-masodik').disabled = !n || !!(all && all.fut);
  }

  const mintaBox = () => $('tg-kij-minta');
  function mintaZar() { torMinta = null; mintaBox().style.display = 'none'; mintaBox().innerHTML = ''; }
  async function mintaMutat() {
    const m = torMinta; if (!m) return;
    const parok = Object.entries(m.ids).flatMap(([c, l]) => l.map(id => [c, id]));
    for (let i = parok.length - 1; i > 0 && i >= parok.length - 20; i--) { const j = Math.floor(Math.random() * (i + 1)); [parok[i], parok[j]] = [parok[j], parok[i]]; }
    const valaszt = parok.slice(-20);
    const sorok = [];
    for (const c of [...new Set(valaszt.map(x => x[0]))]) {
      const ids = valaszt.filter(x => x[0] === c).map(x => Number(x[1]));
      try {
        for (const r of await env.q(c, `SELECT COALESCE(NULLIF(orig_title, ''), title, ''), COALESCE(NULLIF(domain, ''), source, '') FROM bookmarks WHERE id IN (${ids.join(',')})`))
          sorok.push(`<div class="gy-row"><span class="gy-n">${esc(r[0])}</span><span class="gy-t">${esc(env.dbFile(c))} · ${esc(r[1])}</span></div>`);
      } catch (e) { sorok.push(`<div class="gy-row err">❌ ${esc(errText(e))}</div>`); }
    }
    const box = mintaBox();
    box.style.display = '';
    box.innerHTML = `<div class="tg-kcim">🗑 ${fmt(m.n)} cikk törölhető</div>` +
      `<div class="tg-kfej">${Object.entries(m.ids).map(([c, l]) => `${esc(env.dbFile(c))}: ${fmt(l.length)}`).join(' · ')} · kijelölve: ${esc(kijelolt().join(', '))}</div>` +
      `<div class="info">Véletlen minta (${valaszt.length}) – ha van köztük olyan, ami kell, add a szót a szabály kivétel-szavaihoz, és kérj új listát.</div>` +
      `<div class="tg-lista">${sorok.join('')}</div>` +
      `<div class="tt-row"><button class="big-btn2" id="tg-minta-uj">🔄 Új minta</button><button class="big-btn2" id="tg-minta-megse">Mégse</button></div>` +
      `<button class="big-btn danger" id="tg-minta-torol">🗑 Mind a ${fmt(m.n)} cikk törlése</button>`;
    $('tg-minta-uj').onclick = mintaMutat;
    $('tg-minta-megse').onclick = mintaZar;
    $('tg-minta-torol').onclick = tomegesTorles;
    box.scrollIntoView({ block: 'nearest' });
  }
  $('tg-kij-torol').onclick = async () => {
    if (typeof NATIVE.triageTorolhetok !== 'function') { toast('Ehhez az új (v1.17) APK kell', 3000); return; }
    if (env.naploNyitva && !env.naploNyitva()) { toast('❌ A napló (naplo.db) nincs megnyitva – a törlés most nem lehetséges', 4500); return; }
    const box = mintaBox(); box.style.display = ''; box.innerHTML = '⏳ A törölhető cikkek összegyűjtése…';
    try {
      const r = await NATIVE.triageTorolhetok();
      const ids = {};
      for (const [c, csv] of Object.entries((r && r.ids) || {})) { const l = String(csv || '').split(',').filter(Boolean).map(Number); if (l.length && env.isDbOpen(c)) ids[c] = l; }
      const n = Object.values(ids).reduce((a, l) => a + l.length, 0);
      if (!n) { mintaZar(); toast('Nincs törölhető cikk (csak a kivétel-szavas szabályoknál lehet)', 3500); return; }
      torMinta = { ids, n };
      await mintaMutat();
    } catch (e) { mintaZar(); toast('❌ ' + errText(e), 4500); }
  };
  async function tomegesTorles() {
    const m = torMinta; if (!m || torles) return;
    const nevek = kijelolt().join(', ');
    if (!confirm(`Véglegesen törlöd mind a ${fmt(m.n)} cikket (🧩 ${nevek}, kivétel-szó nélkül)?\n\nElőtte biztonsági mentés készül, a cikkek a naplóba kerülnek („törölni”, a szabály nevével). A profilt nem befolyásolják. Nem vonható vissza.`)) return;
    mintaZar();
    let kesz = 0;
    const ok = `🧩 ${nevek}: tömeges törlés (nincs kivétel-szó)`;
    try {
      for (const [c, l] of Object.entries(m.ids)) {
        torles = `🗑 Törlés: ${esc(env.dbFile(c))} – biztonsági mentés…`; paintKijFutas(); paintKij();
        kesz += await env.tomegesTorles(c, l, ok, (i, n) => { torles = `🗑 Törlés: ${esc(env.dbFile(c))} · <b>${fmt(i)}</b> / ${fmt(n)}`; paintKijFutas(); });
      }
      toast(`🗑 Tömegesen törölve: ${fmt(kesz)} cikk (a naplóba)`, 4000);
    } catch (e) { toast(`❌ ${errText(e)}${kesz ? ` – addig ${fmt(kesz)} cikk törlődött` : ''}`, 6000); }
    torles = null;
    tartKulcs = null;
    paintKijFutas();
    szabalySzamol().then(paintSzabalyok);
    if (env.onValtozas) env.onValtozas();
  }

  async function refresh() {
    if (nincsNativ()) { paintFutas(); return; }
    await beallit({});
    paintFutas(); paintNaplo(); paintBeall();
    tartKulcs = null;
    await szabalyBetolt(); paintSzabalyok();
    szabalySzamol().then(() => paintSzabalyok());
    await paintSzamok();
    await kerdesBetolt();
    await lepcsoSzamol();
  }

  /** 📌 a kártyáról: a cikk egy szabály példája lesz (a 🧭 fülön kell kiválasztani, melyiké). */
  async function peldaKartyarol(r) {
    pelda = { cim: r.orig_title || r.title || r.url, url: r.url || '' };
    if (!szabBetoltve) await szabalyBetolt();
    env.openTab('triage');
    setTimeout(() => { paintSzabalyok(); const l = $('tg-szab-lista'); if (l) l.scrollIntoView({ block: 'center' }); }, 400);
  }

  // indításkor a szabályok (a kártya 🧩 sorához és az automatikus indokláshoz)
  szabalyBetolt().then(() => { if (env.onValtozas) env.onValtozas(true); });
  setTimeout(() => { if (lancOlv()) lancTovabb(false); }, 8000);     // indításkor: a lánc folytatása (pl. visszajött a köteg)

  return { refresh, frissitAllapot, szabalyok: () => szab, autoIndokBe, peldaKartyarol };
}
