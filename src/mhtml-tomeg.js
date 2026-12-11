// ═══════════════════════════════════════════════════════════════════════════════
// Cikkek – 💾 TÖMEGES MHTML-MENTÉS (v1.14), a ⚙️ 💾 MHTML fülön.
//
// Szűrők: 1) adatbázis (📰 HR · 📚 BM · 🏹 HB) · 2) állapot (🛡 védett · 📖 olvasni · 💙 menteni – ha egyik sincs
// bekapcsolva, nem indul: eldöntetlen cikket nem ment) · 3) domain és rovat (jelölőnégyzetek; a rovat az URL első,
// nem szám része, pl. origo.hu/tudomany/… → tudomany; ha nincs domain bejelölve, a rovatlista az összesből készül).
// Egy kör: N cikk (nincs alapérték), sorrend, szünet, leállási feltételek (töltő, akku %, adatkeret), fekete
// képernyő (OLED-kímélő), a hibásak újrapróbálása, a végleg hibásak listája a laptopos MHTML-appnak, napló,
// értesítés. A mentés maga: mhtml.js → mentCikk (a natív MhtmlMento) – az app közben előtérben marad.
// ═══════════════════════════════════════════════════════════════════════════════

export const MT_ALAP = {
  dbs: [], all: [], domainek: [], rovatok: [], darab: null, felulir: false, sorrend: 'uj', szunet: 3,
  toltes: false, akkuBe: false, akku: 20, adatBe: false, adat: 500, fekete: true, ujra: true, hang: true,
};
const ALLAPOT_SQL = { prot: 'protected = 1', read: "decision = 'olvasni'", saved: "decision = 'menteni'" };
const DB_SORREND = ['bm', 'hb', 'hr'];                       // több db-nél: előbb a megtartott (BM) cikkek
const NINCS_ROVAT = '';

/** Domain: a host kisbetűvel, „www.” nélkül. */
export function domainOf(url) {
  try { return new URL(url).hostname.toLowerCase().replace(/^www\./, ''); } catch { return ''; }
}
/** Rovat: az URL első olyan része, ami nem csak szám, és nem az utolsó (az a cikk neve) – pl. /tudomany/2026/… */
export function rovatOf(url) {
  try {
    const seg = new URL(url).pathname.split('/').filter(Boolean);
    for (let i = 0; i < seg.length - 1; i++) {
      let s = seg[i];
      try { s = decodeURIComponent(s); } catch { /* marad */ }
      s = s.toLowerCase();
      if (/^\d+$/.test(s)) continue;
      return s.length > 30 ? NINCS_ROVAT : s;
    }
  } catch { /* nincs rovat */ }
  return NINCS_ROVAT;
}
/** Sorrend: uj (legújabb elöl) · regi · felvalt (domainenként felváltva, mindegyiken belül a legújabb elöl). */
export function rendez(rows, mod) {
  const d = (a, b) => (a.datum < b.datum ? 1 : a.datum > b.datum ? -1 : 0);
  if (mod === 'regi') return [...rows].sort((a, b) => -d(a, b));
  const uj = [...rows].sort(d);
  if (mod !== 'felvalt') return uj;
  const csop = new Map();
  for (const r of uj) { if (!csop.has(r.domain)) csop.set(r.domain, []); csop.get(r.domain).push(r); }
  const sorok = [...csop.values()].sort((a, b) => b.length - a.length);
  const out = [];
  for (let i = 0; out.length < uj.length; i++) for (const s of sorok) if (i < s.length) out.push(s[i]);
  return out;
}

export function createMhtmlTomeg(env) {
  const { $, NATIVE, DBS, q, lsGet, lsSet, toast, esc, fmt, errText, getPath, rootDir, mhtml, mhtmlIdOfUid, stamp, onKesz } = env;

  const beall = () => { try { return { ...MT_ALAP, ...JSON.parse(lsGet('ck_mt', '{}')) }; } catch { return { ...MT_ALAP }; } };
  const ment = v => lsSet('ck_mt', JSON.stringify({ ...beall(), ...v }));

  let sorok = [];             // a db + állapot szűrő cikkei: { id, uid, url, cim, datum, domain, rovat, db }
  let van = {};               // MHTML id → fájl útvonala
  let tok = 0, fut = false, allj = false, elonezetNyitva = false;

  // ── adatok: a kiválasztott állapotú cikkek mindhárom nyitott db-ből (a gombok számlálójához is) ─────────────
  async function betolt() {
    const t = ++tok, b = beall();
    const felt = b.all.filter(k => ALLAPOT_SQL[k]).map(k => ALLAPOT_SQL[k]);
    const uj = [];
    if (felt.length) {
      const latott = new Set();
      for (const db of DB_SORREND) {
        if (!DBS[db] || !DBS[db].open) continue;
        const rows = await q(db, `SELECT uid, url, COALESCE(NULLIF(orig_title, ''), title, ''), COALESCE(NULLIF(pub_date, ''), add_date, '') FROM bookmarks WHERE COALESCE(url, '') <> '' AND COALESCE(uid, '') <> '' AND COALESCE(decision, '') <> 'torolni' AND (${felt.join(' OR ')})`);
        for (const [uid, url, cim, datum] of rows) {
          const id = mhtmlIdOfUid(uid);
          if (latott.has(id)) continue;
          latott.add(id);
          uj.push({ id, uid, url, cim: cim || url, datum: String(datum || ''), domain: domainOf(url), rovat: rovatOf(url), db });
        }
      }
    }
    let v = {};
    if (uj.length) {
      const r = await NATIVE.findMhtml({ dir: getPath('mhtml'), ids: uj.map(x => x.id), refresh: true }).catch(() => null);
      v = (r && r.found) || {};
    }
    if (t !== tok) return false;
    sorok = uj; van = v;
    return true;
  }

  // ── szűrés ───────────────────────────────────────────────────────────────────────────────────────────────────
  const dbSorok = b => sorok.filter(r => b.dbs.includes(r.db));
  const domainSzurt = (b, rows) => (b.domainek.length ? rows.filter(r => b.domainek.includes(r.domain)) : rows);
  const rovatSzurt = (b, rows) => (b.rovatok.length ? rows.filter(r => b.rovatok.includes(r.rovat)) : rows);
  const szurt = b => rovatSzurt(b, domainSzurt(b, dbSorok(b)));
  const hianyzik = r => !van[r.id];
  /** A következő kör cikkei, sorrendben (a darabszám nélkül). */
  function jeloltek(b = beall()) {
    const rows = szurt(b).filter(r => b.felulir || hianyzik(r));
    return rendez(rows, b.sorrend);
  }
  function csoport(rows, kulcs) {
    const m = new Map();
    for (const r of rows) {
      const k = r[kulcs];
      if (!m.has(k)) m.set(k, { k, n: 0, hiany: 0 });
      const g = m.get(k); g.n++; if (hianyzik(r)) g.hiany++;
    }
    return [...m.values()].sort((a, b) => b.n - a.n || (a.k < b.k ? -1 : 1));
  }

  // ── kirajzolás ───────────────────────────────────────────────────────────────────────────────────────────────
  function sorHtml(cls, k, felirat, g, be) {
    return `<div class="check-row"><input type="checkbox" class="${cls}" data-k="${esc(k)}"${be ? ' checked' : ''} id="${cls}-${esc(k) || 'x'}"><label for="${cls}-${esc(k) || 'x'}" style="font-size:14px">${felirat} <small style="color:var(--txt3)">· ${fmt(g.n)}${g.hiany ? ` · <b style="color:var(--amber)">${fmt(g.hiany)} hiányzik</b>` : ' · ✅ mind megvan'}</small></label></div>`;
  }
  function paint() {
    const b = beall();
    // 1) adatbázis + darabszám a gombon
    document.querySelectorAll('.mt-db').forEach(btn => {
      const db = btn.dataset.db, nyitva = DBS[db] && DBS[db].open;
      btn.disabled = !nyitva || fut;
      btn.classList.toggle('on', nyitva && b.dbs.includes(db));
      const n = sorok.filter(r => r.db === db && hianyzik(r)).length;
      $('mt-n-' + db).textContent = !nyitva ? 'nincs nyitva' : !b.all.length ? '–' : `${fmt(n)} hiányzik`;
    });
    // 2) állapot
    document.querySelectorAll('.mt-all').forEach(btn => { btn.classList.toggle('on', b.all.includes(btn.dataset.all)); btn.disabled = fut; });
    // 3) domain és rovat
    const dRows = dbSorok(b);
    const dCs = csoport(dRows, 'domain');
    const dLet = new Set(dCs.map(g => g.k));
    const domainek = b.domainek.filter(d => dLet.has(d));
    $('mt-domainek').innerHTML = dCs.length ? dCs.map(g => sorHtml('mt-dom', g.k, esc(g.k || '(ismeretlen)'), g, domainek.includes(g.k))).join('') : '<div class="info">Nincs cikk ezekkel a szűrőkkel.</div>';
    $('mt-dom-sum').textContent = domainek.length ? `${domainek.length} bejelölve` : 'nincs bejelölve = mind';
    const rCs = csoport(domainSzurt({ ...b, domainek }, dRows), 'rovat');
    const rLet = new Set(rCs.map(g => g.k));
    const rovatok = b.rovatok.filter(r => rLet.has(r));
    const szo = $('mt-rovat-szuro').value.trim().toLowerCase();
    const latszik = rCs.filter(g => !szo || rovatok.includes(g.k) || (g.k || '(nincs rovat)').includes(szo));
    $('mt-rovatok').innerHTML = latszik.length ? latszik.map(g => sorHtml('mt-rov', g.k, g.k ? esc(g.k) : '<i>(nincs rovat)</i>', g, rovatok.includes(g.k))).join('') : '<div class="info">Nincs ilyen rovat.</div>';
    $('mt-rov-sum').textContent = rovatok.length ? `${rovatok.length} bejelölve` : 'nincs bejelölve = mind';
    if (domainek.length !== b.domainek.length || rovatok.length !== b.rovatok.length) ment({ domainek, rovatok });
    // összegzés
    const b2 = beall(), sz = szurt(b2), hiany = sz.filter(hianyzik).length, kor = jeloltek(b2).length;
    let uzenet = '', ok = false;
    if (!b2.dbs.length) uzenet = '⚠️ Válassz adatbázist: 📰 / 📚 / 🏹';
    else if (!b2.all.length) uzenet = '⚠️ Válassz: 🛡 / 📖 / 💙 – eldöntetlen cikket nem ment';
    else if (!b2.darab) uzenet = `Ezzel a szűrővel: ${fmt(sz.length)} cikk, ebből ${fmt(hiany)}-nek nincs MHTML-je.<br>⚠️ Add meg, egy kör hány cikket mentsen.`;
    else {
      uzenet = `Ezzel a szűrővel: <b>${fmt(sz.length)}</b> cikk, ebből <b>${fmt(hiany)}</b>-nek nincs MHTML-je.<br>A következő kör: <b>${fmt(Math.min(kor, b2.darab))}</b> cikk${b2.felulir ? ' (a meglévőket is újramenti)' : ''}.`;
      ok = kor > 0;
    }
    $('mt-sum').innerHTML = uzenet;
    $('mt-indit').disabled = fut || !ok;
    $('mt-stop').style.display = fut ? '' : 'none';
    $('mt-indit').style.display = fut ? 'none' : '';
    $('mt-elonezet').disabled = fut || !b2.dbs.length || !b2.all.length;
    // beállítások
    $('mt-darab').value = b2.darab == null ? '' : b2.darab;
    ['szunet', 'akku', 'adat'].forEach(k => { $('mt-' + k).value = b2[k]; });
    ['felulir', 'toltes', 'akkuBe', 'adatBe', 'fekete', 'ujra', 'hang'].forEach(k => { $('mt-' + k).checked = !!b2[k]; });
    document.querySelectorAll('input[name="mt-sorrend"]').forEach(i => { i.checked = i.value === b2.sorrend; });
    if (elonezetNyitva) rajzElonezet();
  }
  function rajzElonezet() {
    const b = beall(), l = jeloltek(b), n = b.darab ? Math.min(l.length, b.darab) : l.length, max = Math.min(n, 300);
    $('mt-lista').style.display = '';
    $('mt-lista').innerHTML = !n ? 'Nincs mentendő cikk.'
      : `<b>${fmt(n)}</b> cikk ebben a körben${n > max ? ` (az első ${max})` : ''}:<br>` + l.slice(0, max).map((r, i) =>
        `<div style="padding:3px 0;border-bottom:1px solid var(--border);font-size:12.5px">${i + 1}. ${van[r.id] ? '♻️ ' : ''}<span style="color:var(--txt3)">${esc(r.datum.slice(0, 10))} · ${esc(r.domain)}${r.rovat ? '/' + esc(r.rovat) : ''}</span><br>${esc(r.cim)}</div>`).join('');
  }

  async function refresh() {
    $('mt-sum').textContent = 'Számolás…';
    try { if (await betolt()) paint(); } catch (e) { $('mt-sum').textContent = '❌ ' + errText(e); }
    const u = lsGet('ck_mt_utolso', '');
    if (u && !fut) { $('mt-eredmeny').style.display = ''; $('mt-eredmeny').innerHTML = u; }
  }

  // ── események ────────────────────────────────────────────────────────────────────────────────────────────────
  const valt = (lista, k) => (lista.includes(k) ? lista.filter(x => x !== k) : [...lista, k]);
  document.querySelectorAll('.mt-db').forEach(btn => { btn.onclick = () => { ment({ dbs: valt(beall().dbs, btn.dataset.db) }); paint(); }; });
  document.querySelectorAll('.mt-all').forEach(btn => { btn.onclick = async () => { ment({ all: valt(beall().all, btn.dataset.all) }); await refresh(); }; });
  $('mt-domainek').addEventListener('change', e => { if (e.target.classList.contains('mt-dom')) { ment({ domainek: valt(beall().domainek, e.target.dataset.k) }); paint(); } });
  $('mt-rovatok').addEventListener('change', e => { if (e.target.classList.contains('mt-rov')) { ment({ rovatok: valt(beall().rovatok, e.target.dataset.k) }); paint(); } });
  $('mt-rovat-szuro').addEventListener('input', paint);
  $('mt-dom-ki').onclick = () => { ment({ domainek: [] }); paint(); };
  $('mt-rov-ki').onclick = () => { ment({ rovatok: [] }); $('mt-rovat-szuro').value = ''; paint(); };
  ['felulir', 'toltes', 'akkuBe', 'adatBe', 'fekete', 'ujra', 'hang'].forEach(k => { $('mt-' + k).onchange = () => { ment({ [k]: $('mt-' + k).checked }); paint(); }; });
  document.querySelectorAll('input[name="mt-sorrend"]').forEach(i => { i.onchange = () => { ment({ sorrend: i.value }); paint(); }; });
  const LEPTETOK = { darab: [1, 5000, 'Egy kör', 'cikk'], szunet: [0, 120, 'Szünet', 'mp'], akku: [5, 95, 'Akku-határ', '%'], adat: [50, 20000, 'Adatkeret', 'MB'] };
  Object.entries(LEPTETOK).forEach(([k, [min, max, nev, egys]]) => {
    const alk = v => {
      const n = Math.round(Number(v));
      if (String(v).trim() === '' || !Number.isFinite(n)) { toast('⚠️ Számot adj meg'); paint(); return; }
      const x = Math.max(min, Math.min(max, n));
      ment({ [k]: x }); toast(`✔ ${nev}: ${fmt(x)} ${egys}`); paint();
    };
    document.querySelectorAll(`[data-mt="${k}"]`).forEach(btn => {
      btn.onclick = () => { const cur = Number($('mt-' + k).value); alk((Number.isFinite(cur) && $('mt-' + k).value !== '' ? cur : 0) + Number(btn.dataset.d)); };
    });
    $('mt-ok-' + k).onclick = () => alk($('mt-' + k).value);
  });
  $('mt-elonezet').onclick = () => {
    elonezetNyitva = !elonezetNyitva;
    $('mt-elonezet').textContent = elonezetNyitva ? '👁 Előnézet bezárása' : '👁 Előnézet – mely cikkek jönnek';
    if (elonezetNyitva) rajzElonezet(); else $('mt-lista').style.display = 'none';
  };

  // ── 🌑 fekete képernyő (OLED-kímélő): fekete lap, minimális fényerő, percenként máshová ugró halvány sor ────────
  let feketeIdo = null;
  function feketeSor(t) { $('mt-sotet-sor').textContent = t; }
  function ugrat() {
    const s = $('mt-sotet-sor');
    s.style.top = (8 + Math.random() * 78) + '%';
    s.style.left = (4 + Math.random() * 40) + '%';
  }
  function feketeBe() {
    $('mt-sotet-lap').style.display = 'block'; ugrat();
    clearInterval(feketeIdo); feketeIdo = setInterval(ugrat, 60000);
    NATIVE.fenyero({ ertek: 0.01 }).catch(() => {});
  }
  function feketeKi() {
    $('mt-sotet-lap').style.display = 'none';
    clearInterval(feketeIdo); feketeIdo = null;
    NATIVE.fenyero({ ertek: -1 }).catch(() => {});
  }
  $('mt-sotet-lap').onclick = feketeKi;
  $('mt-sotet').onclick = () => { if (fut) feketeBe(); };

  // ── a futás ──────────────────────────────────────────────────────────────────────────────────────────────────
  const mb = b => (b / 1048576).toLocaleString('hu-HU', { maximumFractionDigits: 1, minimumFractionDigits: 1 }) + ' MB';
  const tartam = ms => { const m = Math.round(ms / 1000); return m >= 60 ? `${Math.floor(m / 60)} p ${m % 60} mp` : `${m} mp`; };
  const alszik = async ms => { const veg = Date.now() + ms; while (!allj && Date.now() < veg) await new Promise(r => setTimeout(r, Math.min(250, veg - Date.now()))); };
  async function feltetel(b, s) {
    if (b.adatBe && s.bajt >= b.adat * 1048576) return `📶 elérte az adatkeretet (${fmt(b.adat)} MB)`;
    if (!b.toltes && !b.akkuBe) return '';
    let e = null;
    try { e = await NATIVE.eszkozAllapot(); } catch { return ''; }
    if (b.toltes && e && !e.tolt) return '🔌 nincs töltőn';
    if (b.akkuBe && e && e.akku >= 0 && e.akku < b.akku) return `🔋 az akku ${e.akku}% (határ: ${b.akku}%)`;
    return '';
  }
  function allapot(t) { $('mt-allapot').style.display = ''; $('mt-allapot').textContent = t; feketeSor(t.split('\n')[0]); }

  async function indit() {
    if (fut) return;
    if (mhtml.fut()) { toast('⏳ Már fut egy MHTML mentés'); return; }
    const b = beall();
    const lista = jeloltek(b).slice(0, b.darab || 0);
    if (!lista.length) { toast('Nincs mentendő cikk'); return; }
    const s = { ok: 0, hibas: 0, bajt: 0, hibak: [], leallas: '', t0: Date.now() };
    const elso = await feltetel(b, s);
    if (elso) { toast('⛔ Nem indul: ' + elso, 4000); return; }
    fut = true; allj = false; paint();
    $('mt-eredmeny').style.display = 'none';
    if (b.fekete) feketeBe();
    NATIVE.mhtmlNaplo({ dbPath: getPath('hr'), sorok: [`${new Date().toLocaleString('hu-HU')} | ▶ INDUL | ${lista.length} cikk | ${b.dbs.join('+')} · ${b.all.join('+')}${b.domainek.length ? ' · ' + b.domainek.join(', ') : ''}${b.rovatok.length ? ' · rovat: ' + b.rovatok.map(r => r || '(nincs)').join(', ') : ''} · ${b.sorrend}`] }).catch(() => {});
    const kor = async (rows, ujra) => {
      for (let i = 0; i < rows.length; i++) {
        if (allj) { s.leallas = '⏹ leállítva'; return; }
        const ok = await feltetel(b, s);
        if (ok) { s.leallas = ok; return; }
        const r = rows[i], fej = `💾 ${ujra ? '↻ újra ' : ''}${i + 1}/${rows.length} · ✅ ${s.ok} · ❌ ${s.hibas} · ${mb(s.bajt)}`;
        allapot(`${fej}\n${r.domain} · ${r.cim}\n⏳ indul…`);
        let e;
        try {
          e = await mhtml.mentCikk({ uid: r.uid, url: r.url, title: r.cim, pub_date: r.datum },
            { meglevo: van[r.id] || null, felul: b.fekete ? { lathato: false } : null, lepes: l => allapot(`${fej}\n${r.domain} · ${r.cim}\n${l}`) });
        } catch (x) { e = { ok: false, hiba: errText(x) }; }
        if (e.ok) {
          s.ok++; s.bajt += e.bajt || 0; if (e.fajl) van[r.id] = e.fajl;
          if (ujra) { s.hibas--; s.hibak = s.hibak.filter(h => h.r.id !== r.id); }
        } else if (!ujra) { s.hibas++; s.hibak.push({ r, hiba: e.hiba || 'hiba' }); }
        else { const h = s.hibak.find(x => x.r.id === r.id); if (h) h.hiba = e.hiba || h.hiba; }
        if (i < rows.length - 1 && b.szunet > 0) await alszik(b.szunet * 1000);
      }
    };
    try {
      await kor(lista, false);
      if (!s.leallas && b.ujra && s.hibak.length) await kor(s.hibak.map(h => h.r), true);
    } catch (x) { s.leallas = '❌ ' + errText(x); }
    await zar(b, s);
  }

  async function zar(b, s) {
    const ms = Date.now() - s.t0;
    const fo = `✅ ${s.ok} kész · ❌ ${s.hibas} hibás · ${mb(s.bajt)} · ${tartam(ms)}${s.leallas ? ' · megállt: ' + s.leallas : ''}`;
    let listaFajl = '';
    if (s.hibak.length) {
      const tiszta = t => String(t).replace(/[|\r\n\t]+/g, ' ').replace(/\s+/g, ' ').trim();
      const text = s.hibak.map(h => `${h.r.id}|${h.r.datum.slice(0, 10)}|${tiszta(h.r.cim)}|${String(h.r.url).trim()}`).join('\n') + '\n';
      listaFajl = `${rootDir()}/mhtml_hibak_${stamp()}.txt`;
      try { await NATIVE.writeText({ path: listaFajl, text }); } catch (e) { listaFajl = '❌ ' + errText(e); }
    }
    // ❌ hibák domainenként (melyikhez kell rules.txt-szabály)
    const dm = new Map();
    for (const h of s.hibak) {
      if (!dm.has(h.r.domain)) dm.set(h.r.domain, { n: 0, hiba: new Map() });
      const g = dm.get(h.r.domain); g.n++; g.hiba.set(h.hiba, (g.hiba.get(h.hiba) || 0) + 1);
    }
    const dmSor = [...dm.entries()].sort((a, b2) => b2[1].n - a[1].n).map(([d, g]) => {
      const gyak = [...g.hiba.entries()].sort((a, b2) => b2[1] - a[1])[0];
      return { d, n: g.n, hiba: gyak ? gyak[0] : '' };
    });
    const html = `<b>${esc(fo)}</b>`
      + (dmSor.length ? '<br><br>❌ Hibák domainenként:<br>' + dmSor.map(x => `• <b>${esc(x.d)}</b> · ${x.n} · <span style="color:var(--txt3)">${esc(x.hiba.slice(0, 90))}</span>`).join('<br>') : '')
      + (listaFajl ? `<br><br>📄 A hibásak listája a laptopos MHTML-appnak:<br><span class="mono">${esc(listaFajl)}</span>` : '');
    const box = $('mt-eredmeny');
    box.style.display = ''; box.className = 'box ' + (s.hibas || s.leallas ? 'no' : 'ok'); box.innerHTML = html;
    lsSet('ck_mt_utolso', `<span style="color:var(--txt3)">Az utolsó kör (${esc(new Date().toLocaleString('hu-HU'))}):</span><br>` + html);
    $('mt-allapot').style.display = 'none';
    feketeSor(fo + ' – érintsd meg');
    const ido = new Date().toLocaleString('hu-HU');
    NATIVE.mhtmlNaplo({ dbPath: getPath('hr'), sorok: [`${ido} | 💾 KÉSZ | ${fo}`, ...s.hibak.map(h => `    ❌ ${h.r.domain} | ${String(h.hiba).replace(/\s+/g, ' ').slice(0, 160)} | ${h.r.url}`)] }).catch(() => {});
    NATIVE.mhtmlErtesit({ cim: s.leallas ? '💾 MHTML – megállt' : '💾 MHTML – kész', szoveg: fo, hang: b.hang }).catch(() => {});
    fut = false; allj = false;
    if (feketeIdo == null) NATIVE.fenyero({ ertek: -1 }).catch(() => {});
    toast('💾 ' + fo, 5000);
    paint();
    if (onKesz) onKesz();
  }
  $('mt-indit').onclick = indit;
  $('mt-stop').onclick = () => { if (fut) { allj = true; toast('⏹ Megáll az épp mentett cikk után'); } };

  return { refresh, paint, fut: () => fut, jeloltek };
}
