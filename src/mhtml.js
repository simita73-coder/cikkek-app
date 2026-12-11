// ═══════════════════════════════════════════════════════════════════════════════
// Cikkek – 💾 MHTML mentés a telefonon (v1.9).
//
// A natív rész (android-extra/MhtmlMento.java) egy láthatatlan böngészőben (WebView) tölti be a cikket, asztali
// nézetben, a laptopos URL_to_MHTML lépéseivel: várakozás → rules.txt → általános süti-gombok → maradék süti-sávok
// eltüntetése → lassú görgetés a képekért → mentés. Reklámszűrő: a reklámszolgáltatók kérései üres választ kapnak.
// A fájl neve és helye ugyanaz, mint a Vivaldi MHTML Mentőé (…_idHR<uid>_domain.mhtml), így a 📄 gomb megtalálja.
// Ez a fájl: a ⚙️ 💾 MHTML fül (v1.14 előtt a 📂 Fájlok fülön) beállításai, az egy- és a többcikkes mentés.
// A tömeges mentés (szűrők, fekete képernyő…): mhtml-tomeg.js.
// ═══════════════════════════════════════════════════════════════════════════════

export const MH_ALAP = { reklam: true, sutiSzolg: false, sutiGombok: true, tisztit: true, gorget: true, asztali: true, lathato: false, varasMp: 2, idokorlatMp: 45 };
const KAPCSOLOK = ['reklam', 'sutiSzolg', 'sutiGombok', 'tisztit', 'gorget', 'asztali', 'lathato'];
const LEPTETOK = { varasMp: [0, 60, 'Várakozás'], idokorlatMp: [10, 300, 'Időkorlát'] };

/** A Vivaldi MHTML Mentő fájlneve (a Java MhtmlMento.fajlnev() párja). */
export function mhtmlFajlnev(datum, cim, id, url) {
  let host = '';
  try { host = new URL(url).hostname.toLowerCase().replace(/^www\./, '').slice(0, 30); } catch { /* üres */ }
  const d = datum && String(datum).length >= 10 ? String(datum).slice(0, 10) : new Date().toISOString().slice(0, 10);
  let c = String(cim || '').replace(/[<>:"/\\|?*\x00-\x1f]/g, '_').trim();
  if (c.length > 60) c = c.slice(0, 60).trim();
  if (c.length <= 2) c = 'cikk';
  return `${d}_${c}_id${id}_${host}.mhtml`;
}

const mb = b => (Number(b || 0) / 1048576).toLocaleString('hu-HU', { maximumFractionDigits: 1, minimumFractionDigits: 1 }) + ' MB';
const mp = ms => Math.round(Number(ms || 0) / 1000) + ' mp';

/** Egy mentés rövid összegzése (toast, lista). */
export function mhtmlOsszegzes(e) {
  if (!e.ok) return '❌ ' + (e.hiba || 'hiba');
  const x = [`✅ ${mb(e.bajt)}`, mp(e.ms)];
  if (e.blokkolt) x.push(`🚫 ${e.blokkolt}`);
  if (e.kattintas) x.push(`👆 ${e.kattintas}`);
  if (e.eltuntetett) x.push(`🧹 ${e.eltuntetett}`);
  if (e.http >= 400) x.push(`⚠️ HTTP ${e.http}`);
  if (e.idokorlat) x.push('⏱ időkorlát');
  return x.join(' · ');
}

export function createMhtml(env) {
  const { $, NATIVE, lsGet, lsSet, toast, esc, fmt, errText, getPath, rootDir, mhtmlIdOfUid, findOffline } = env;

  function beall() {
    try { return { ...MH_ALAP, ...JSON.parse(lsGet('ck_mh', '{}')) }; } catch { return { ...MH_ALAP }; }
  }
  function ment(v) { lsSet('ck_mh', JSON.stringify({ ...beall(), ...v })); }

  // ── a lépések kijelzése (a natív rész „mhtml” eseménye) ─────────────────────
  let fut = false, kijelzo = null;
  function esemeny(d) {
    if (!fut || !d || !d.lepes) return;
    if (kijelzo) kijelzo(d.lepes); else toast('💾 ' + d.lepes, 60000);
  }
  try { NATIVE.addListener('mhtml', esemeny); } catch { /* böngészőben nincs */ }
  const fut_e = () => fut;

  /**
   * Egy cikk mentése. r: a cikk (uid, url, title, orig_title, pub_date, add_date).
   * Ha már van MHTML-je, ugyanazt a fájlt írja felül (a régi név marad).
   */
  async function mentCikk(r, { meglevo = null, lepes = null, felul = null } = {}) {
    if (fut) throw new Error('Már fut egy MHTML mentés');
    const b = beall();
    const id = mhtmlIdOfUid(r.uid);
    let dir = getPath('mhtml'), fajlnev = mhtmlFajlnev(r.pub_date || r.add_date, r.orig_title || r.title, id, r.url);
    if (meglevo) { const i = meglevo.lastIndexOf('/'); dir = meglevo.slice(0, i); fajlnev = meglevo.slice(i + 1); }
    fut = true; kijelzo = lepes;
    try {
      const e = await NATIVE.mhtmlMent({ url: r.url, dir, fajlnev, rulesPath: rootDir() + '/rules.txt', reklamPath: rootDir() + '/reklam.txt', ...b, ...(felul || {}) });
      utolso(e, r.url);
      return e;
    } finally { fut = false; kijelzo = null; }
  }

  /** Több cikk egymás után (📚 ▾ „💾 MHTML + küldés”). allj(): igaz → a következő előtt megáll. */
  async function mentTobb(rows, { allj = () => false, halad = () => {} } = {}) {
    const s = { ok: 0, hibas: 0, bajt: 0, ms: 0, hibak: [], megallt: false };
    for (let i = 0; i < rows.length; i++) {
      if (allj()) { s.megallt = true; break; }
      const r = rows[i];
      halad(i, rows.length, r, '⏳');
      let e;
      try { e = await mentCikk(r, { lepes: l => halad(i, rows.length, r, l) }); }
      catch (x) { e = { ok: false, hiba: errText(x) }; }
      if (e.ok) { s.ok++; s.bajt += e.bajt || 0; s.ms += e.ms || 0; }
      else { s.hibas++; s.hibak.push({ domain: domainOf(r.url), cim: r.orig_title || r.title || r.url, hiba: e.hiba }); }
    }
    return s;
  }
  const domainOf = u => { try { return new URL(u).hostname.replace(/^www\./, ''); } catch { return ''; } };

  // ── ⚙️ 💾 MHTML fül: beállítások, rules.txt, 🧪 próba, az utolsó mentés naplója ──
  function utolso(e, url) {
    $('mh-naplo').textContent = `${url}\n${mhtmlOsszegzes(e)}${e.szabaly ? ` · 📜 ${e.szabaly} szabály illett` : ''}\n\n${e.naplo || ''}`;
  }
  function paint() {
    const b = beall();
    KAPCSOLOK.forEach(k => { $('mh-' + k).checked = !!b[k]; });
    Object.keys(LEPTETOK).forEach(k => { $('mh-' + k).value = b[k]; });
  }
  async function refresh() {
    paint();
    try {
      const r = await NATIVE.mhtmlSzabalyok({ rulesPath: rootDir() + '/rules.txt' });
      $('mh-rules').innerHTML = r.van
        ? `📜 rules.txt: <b>${fmt(r.db)}</b> szabály${r.domainek ? ' · ' + esc(r.domainek) : ''}`
        : '📜 Nincs rules.txt a Cikkek mappában (a laptopos URL_to_MHTML-ét ide másolhatod) – az általános süti-gombok így is működnek.';
    } catch (e) { $('mh-rules').textContent = '❌ ' + errText(e); }
  }
  KAPCSOLOK.forEach(k => { $('mh-' + k).onchange = () => { ment({ [k]: $('mh-' + k).checked }); toast('💾 Mentve'); }; });
  Object.entries(LEPTETOK).forEach(([k, [min, max, nev]]) => {
    const alk = v => {
      const n = Math.max(min, Math.min(max, Math.round(Number(v))));
      if (!Number.isFinite(n)) { toast('⚠️ Számot adj meg'); paint(); return; }
      ment({ [k]: n }); $('mh-' + k).value = n; toast(`✔ ${nev}: ${n} mp`);
    };
    document.querySelectorAll(`[data-mh="${k}"]`).forEach(btn => { btn.onclick = () => alk(Number($('mh-' + k).value || 0) + Number(btn.dataset.d)); });
    $('mh-ok-' + k).onclick = () => alk($('mh-' + k).value);
  });
  $('mh-proba-btn').onclick = async () => {
    const url = $('mh-proba-url').value.trim();
    if (!/^https?:\/\/\S+/i.test(url)) { toast('⚠️ Adj meg egy webcímet (https://…)'); return; }
    if (fut) { toast('⏳ Már fut egy mentés'); return; }
    const btn = $('mh-proba-btn'), out = $('mh-eredmeny');
    btn.disabled = true; out.style.display = ''; out.className = 'box'; out.textContent = '⏳ Indul…';
    fut = true; kijelzo = l => { out.textContent = '⏳ ' + l; };
    try {
      const d = new Date(), p = n => String(n).padStart(2, '0');
      const fajlnev = `proba_${domainOf(url) || 'oldal'}_${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}_${p(d.getHours())}${p(d.getMinutes())}${p(d.getSeconds())}.mhtml`;
      const e = await NATIVE.mhtmlMent({ url, dir: getPath('mhtml') + '/Proba', fajlnev, rulesPath: rootDir() + '/rules.txt', reklamPath: rootDir() + '/reklam.txt', ...beall() });
      utolso(e, url);
      out.className = 'box ' + (e.ok ? 'ok' : 'no');
      out.innerHTML = esc(mhtmlOsszegzes(e)) + (e.ok ? `<br><span class="mono">${esc(e.fajl)}</span>` : '');
      $('mh-proba-nyit').style.display = e.ok ? '' : 'none';
      $('mh-proba-nyit').dataset.path = e.ok ? e.fajl : '';
    } catch (e) { out.className = 'box no'; out.textContent = '❌ ' + errText(e); }
    finally { fut = false; kijelzo = null; btn.disabled = false; }
  };
  $('mh-proba-nyit').onclick = async () => {
    try { await NATIVE.openFile({ path: $('mh-proba-nyit').dataset.path }); } catch (e) { toast('❌ ' + errText(e), 4000); }
  };

  return { beall, mentCikk, mentTobb, refresh, fut: fut_e, findOffline };
}
