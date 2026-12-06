// ═══════════════════════════════════════════════════════════════════════════════
// Cikkek – a ⚙️ 📡 Gyűjtés fül (v1.5): a Hír-Radar háttér-gyűjtő felülete.
//
// Maga a gyűjtés a natív részben fut (android-extra/Gyujto.java + GyujtoWorker.java, WorkManager) – akkor is,
// ha az app be van zárva. Ez a fájl csak:
//   • átadja a beállításokat (be/ki, gyakoriság, értesítés, a hr.db és a feeds.txt útvonala) – NATIVE.gyujtoBeallit
//   • „Lekérés most” / „Leállítás”, értesítési engedély, akkumulátorkímélő alóli kivétel
//   • megmutatja az állapotot, a legutóbbi kör eredményét forrásonként, és az előzményeket
//   • a statisztika-sorban: 📡 a legutóbbi kör ideje és az új cikkek száma (futás közben: hol tart)
// A beállítások a localStorage-ban is megvannak (ck_gy_be, ck_gy_orak, ck_gy_ert); indításkor szinkron().
// ═══════════════════════════════════════════════════════════════════════════════

const ORAK_ALAP = 2;
const pad = n => String(n).padStart(2, '0');
const hhmm = ms => { const d = new Date(ms); return `${pad(d.getHours())}:${pad(d.getMinutes())}`; };
function mikor(ms) {
  if (!ms) return '–';
  const d = new Date(ms), ma = new Date();
  const nap = d.toDateString() === ma.toDateString() ? 'ma' : `${d.getMonth() + 1}.${pad(d.getDate())}.`;
  return `${nap} ${hhmm(ms)}`;
}
const mb = b => (b / 1048576).toFixed(1).replace('.', ',') + ' MB';
const tartam = ms => { const s = Math.round(ms / 1000); return s >= 60 ? `${Math.floor(s / 60)} p ${s % 60} mp` : `${s} mp`; };
const parseOrak = v => { const n = Number(String(v ?? '').trim()); return Number.isInteger(n) && n >= 1 && n <= 12 ? n : null; };

/** A feeds.txt sorai (ugyanaz a szabály, mint a Gyujto.beolvas-ban): üres és #-es sor kimarad. */
export function forrasokSzama(text) {
  return String(text || '').replace(/^﻿/, '').split('\n')
    .map(l => l.replace(/\r/g, '')).filter(l => l.trim() && !l.trim().startsWith('#'))
    .filter(l => { const p = l.split('|'); return p.length >= 2 && p[1].trim(); }).length;
}

/**
 * env: { $, NATIVE, toast, fmt, esc, errText, lsGet, lsSet, lsDel, getPath, defaultFeedsPath, alapFeeds, isTabVisible, onUjCikkek, openTab }
 */
export function createGyujtoTab(env) {
  const { $, NATIVE, toast, fmt, esc, errText, lsGet, lsSet } = env;
  let all = null;              // a legutóbbi gyujtoAllapot válasz
  let halad = '';              // futás közben: „12/107 · HVG”
  let pollTimer = null;
  const nincsNativ = () => typeof NATIVE.gyujtoAllapot !== 'function';
  const beall = () => ({
    be: lsGet('ck_gy_be', '0') === '1',
    orak: parseOrak(lsGet('ck_gy_orak', '')) ?? ORAK_ALAP,
    ertesites: lsGet('ck_gy_ert', '1') === '1',
  });

  // ── beállítások átadása a natív résznek ──────────────────────────────────────
  async function szinkron(ujra) {
    if (nincsNativ()) return null;
    const b = beall();
    try {
      all = await NATIVE.gyujtoBeallit({ ...b, hrPath: env.getPath('hr'), feedsPath: env.getPath('feeds'), ujra: !!ujra });
      paintStat();
      return all;
    } catch (e) { toast('⚠️ Gyűjtés beállítása: ' + errText(e), 4000); return null; }
  }

  // ── események a háttér-gyűjtőtől (csak ha az app épp nyitva van) ───────────────
  function esemeny(ev) {
    if (!ev) return;
    if (ev.tipus === 'kezd') { halad = 'indul…'; if (all) all.fut = true; }
    else if (ev.tipus === 'halad') halad = `${ev.i}/${ev.n} · ${ev.nev}`;
    else if (ev.tipus === 'vege') {
      halad = '';
      let o = null;
      try { o = JSON.parse(ev.osszesito || 'null'); } catch { /* hibás */ }
      if (all) { all.fut = false; if (ev.osszesito) all.utolso = ev.osszesito; }
      if (o) toast(o.hiba ? `📡 Gyűjtés: ${o.hiba}` : `📡 ${fmt(o.uj)} új cikk · ${o.forrasok} forrás${o.hibas ? ` · ${o.hibas} hibás` : ''}`, 3500);
      if (o && o.uj > 0 && env.onUjCikkek) env.onUjCikkek(o.uj);
      if (env.isTabVisible()) refresh(); else frissitAllapot();
    }
    paintStat(); paintFut();
  }
  try { NATIVE.addListener('gyujtes', esemeny); } catch { /* böngészőben nincs */ }

  async function frissitAllapot() {
    if (nincsNativ()) return null;
    try { all = await NATIVE.gyujtoAllapot(); } catch { /* marad a régi */ }
    paintStat();
    return all;
  }

  // ── statisztika-sor: 📡 ─────────────────────────────────────────────────────
  function paintStat() {
    const el = $('stat-gy'); if (!el) return;
    if (!all) { el.textContent = ''; return; }
    if (all.fut) { el.innerHTML = `📡 <b>${esc(halad.split(' · ')[0] || 'fut')}</b>`; return; }
    let o = null; try { o = JSON.parse(all.utolso || 'null'); } catch { /* nincs */ }
    if (o) el.innerHTML = `📡 ${hhmm(o.kezdet)} <b>+${fmt(o.uj)}</b>`;
    else el.textContent = all.be ? '📡 –' : '';
  }

  // ── a fül ────────────────────────────────────────────────────────────────────
  function paintFut() {
    const fut = !!(all && all.fut);
    $('gy-most').disabled = fut || nincsNativ();
    $('gy-most').textContent = fut ? `📡 Fut… ${halad || all.allapot || ''}` : '📡 Lekérés most';
    $('gy-stop').style.display = fut ? '' : 'none';
    if (fut && env.isTabVisible() && !pollTimer) {
      pollTimer = setInterval(async () => {
        if (!env.isTabVisible()) { clearInterval(pollTimer); pollTimer = null; return; }
        await frissitAllapot();
        if (all && !all.fut) { clearInterval(pollTimer); pollTimer = null; refresh(); return; }
        if (all && all.allapot && !halad) halad = all.allapot;
        paintFut();
      }, 3000);
    }
  }

  function paintStatus() {
    const b = beall();
    const box = $('gy-status');
    if (nincsNativ()) { box.className = 'box no'; box.textContent = 'A háttér-gyűjtéshez az új (v1.5) APK kell.'; return; }
    const kov = all && all.be && all.kovetkezo ? `következő kör: ${all.pontos ? '' : 'kb. '}<b>${esc(mikor(all.kovetkezo))}</b>${all.pontos ? ' ⏰' : ''}` : '';
    box.className = 'box' + (b.be ? ' ok' : '');
    box.innerHTML = (b.be ? `✔ Bekapcsolva · ${b.orak} óránként` : '⏸ Kikapcsolva – csak a „Lekérés most” gyűjt') +
      (kov ? '<br>' + kov : '') +
      (all && all.fut ? `<br>⏳ Fut: ${esc(halad || all.allapot || '')}` : '') +
      (b.ertesites && all && !all.ertesitesEngedely ? '<br>⚠️ Az értesítés nincs engedélyezve – kapcsold ki-be az „Értesítés” jelölőt.' : '');
  }

  const INDOK = { kezi: 'kézi', potlas: 'pótlás', idozitett: 'időzített' };
  const indokNev = (i) => INDOK[i] || 'időzített';

  function paintUtolso() {
    let o = null; try { o = JSON.parse((all && all.utolso) || 'null'); } catch { /* nincs */ }
    const box = $('gy-utolso'), list = $('gy-reszlet');
    if (!o) { box.textContent = 'Még nem volt gyűjtés.'; list.innerHTML = ''; return; }
    box.className = 'box' + (o.hiba ? ' no' : '');
    box.innerHTML = o.hiba ? `❌ ${esc(mikor(o.kezdet))}: ${esc(o.hiba)}`
      : `${esc(mikor(o.kezdet))} · ${indokNev(o.indok)} · ${tartam(o.ms)}<br>` +
        `<b>${fmt(o.uj)}</b> új cikk (talált: ${fmt(o.talalt)}) · ${o.forrasok} forrás` +
        (o.hibas ? ` · <span class="gy-err">${o.hibas} hibás</span>` : '') + ` · ${mb(o.bajt)}` +
        (o.idokorlat ? '<br>⚠️ Az időkorlát (8,5 perc) miatt lezárva – a maradék forrás a következő körben jön.' : o.leallitva ? '<br>⏹ Leállítva' : '');
    const rows = (o.reszlet || []).slice().sort((a, b) => (!!b.e - !!a.e) || (b.u - a.u) || String(a.n).localeCompare(String(b.n), 'hu'));
    list.innerHTML = rows.map(r => `<div class="gy-row${r.e ? ' err' : ''}"><span class="gy-n">${esc(r.n)}</span>` +
      `<span class="gy-u">${r.e ? '✘' : '+' + fmt(r.u)}</span><span class="gy-t">${r.e ? esc(r.e) : `${fmt(r.t)} talált · ${r.m === 'html' ? 'weboldal' : 'RSS'} · ${(r.b / 1024).toFixed(0)} kB`}</span></div>`).join('');
  }

  function paintElozmeny() {
    let el = []; try { el = JSON.parse((all && all.elozmeny) || '[]'); } catch { /* nincs */ }
    $('gy-elozmeny').innerHTML = el.length ? el.slice(0, 15).map(o =>
      `${esc(mikor(o.kezdet))} · ${o.hiba ? '❌ ' + esc(o.hiba) : `+${fmt(o.uj)} · ${o.forrasok} forrás${o.hibas ? ` · ${o.hibas}✘` : ''} · ${mb(o.bajt)} · ${tartam(o.ms)}`}${o.indok === 'kezi' || o.indok === 'potlas' ? ' · ' + indokNev(o.indok) : ''}`).join('<br>')
      : 'Még nincs.';
  }

  async function paintFeeds() {
    const path = env.getPath('feeds');
    $('gy-feeds-path').value = path;
    const box = $('gy-feeds-info'), alapBtn = $('gy-feeds-alap');
    try {
      const r = await NATIVE.readText({ path });
      if (r && r.exists) {
        box.className = 'box ok'; box.innerHTML = `✔ <b>${forrasokSzama(r.text)}</b> forrás<br><span class="mono">${esc(path)}</span>`;
        alapBtn.style.display = 'none';
      } else {
        box.className = 'box no'; box.innerHTML = `✘ Nincs forráslista: <span class="mono">${esc(path)}</span><br>Hozd létre az alap listával (az asztali Hír-Radaré), vagy másold ide a laptopról a feeds.txt-t.`;
        alapBtn.style.display = '';
      }
    } catch (e) { box.className = 'box no'; box.textContent = '❌ ' + errText(e); }
  }

  function paintAkku() {
    const box = $('gy-akku-info');
    if (!all) { box.textContent = '–'; return; }
    box.className = 'box' + (all.akkuKivetel ? ' ok' : '');
    box.innerHTML = (all.akkuKivetel ? '✔ Az akkumulátorkímélő nem korlátozza a Cikkeket.' : '⚠️ Az akkumulátorkímélő korlátozhatja a háttér-gyűjtést.') +
      `<br>Értesítés: ${all.ertesitesEngedely ? '✔ engedélyezve' : '✘ nincs engedélyezve'}` +
      (all.pontosEngedely === undefined ? '' : `<br>⏰ Pontos időzítés: ${all.pontosEngedely ? '✔ engedélyezve' : '✘ nincs engedélyezve (a kör néhány percet csúszhat)'}`);
    $('gy-pontos').style.display = all.pontosEngedely === false ? '' : 'none';
    // v1.11: a legutóbbi kimaradt kör(ök) – 3 napig látszik
    if (all.kimaradt && all.kimaradtIdo && Date.now() - all.kimaradtIdo < 3 * 86400e3) {
      box.className = 'box no';
      box.innerHTML += `<br>⚠️ Kimaradt: ${esc(all.kimaradt)}<br>(pótolva; a részletek a Naplok/gyujtes_….txt fájlban)`;
    }
    // v1.11: a tipp a telefon gyártója szerint
    const gy = String(all.gyarto || '').toLowerCase();
    $('gy-tipp').textContent = /honor|huawei/.test(gy)
      ? 'Honoron (MagicOS) a rendszer a háttérmunkát leállíthatja. Beállítások → Akkumulátor → Alkalmazásindítás → Cikkek: az „Automatikus kezelés” KI, alatta mindhárom BE (automatikus indítás, másodlagos indítás, futás a háttérben). Alacsony töltöttségnél az energiatakarékos mód is leállíthatja a gyűjtést.'
      : /xiaomi|redmi|poco/.test(gy)
        ? 'Xiaomin (HyperOS) a rendszer a háttérmunkát késleltetheti vagy kihagyhatja. Az app rendszerbeállításaiban kapcsold be az „Automatikus indítás”-t, és az Akkumulátornál válaszd a „Nincs korlátozás”-t. A legutóbbi appok listájában a Cikkek kártyáját zárd le (lakat).'
        : 'Néhány gyártó (Honor, Xiaomi, Samsung…) energiakezelése leállíthatja a háttérmunkát: az app rendszerbeállításaiban engedélyezd az automatikus indítást és a háttérben futást, az akkumulátornál a „Nincs korlátozás”-t.';
  }

  async function refresh() {
    const b = beall();
    $('gy-be').checked = b.be; $('gy-orak').value = b.orak; $('gy-ert').checked = b.ertesites;
    await frissitAllapot();
    paintStatus(); paintFut(); paintUtolso(); paintElozmeny(); paintAkku();
    await paintFeeds();
  }

  async function ertesitesKell() {
    if (!beall().ertesites || nincsNativ()) return;
    try { const r = await NATIVE.ertesitesEngedely(); if (r && !r.granted) toast('🔔 Engedélyezd az értesítést a felugró ablakban', 3500); } catch { /* régi Android */ }
  }

  // ── vezérlők ─────────────────────────────────────────────────────────────────
  $('gy-be').onchange = async () => {
    lsSet('ck_gy_be', $('gy-be').checked ? '1' : '0');
    if ($('gy-be').checked) await ertesitesKell();
    await szinkron(true);
    toast($('gy-be').checked ? `📡 Automatikus gyűjtés: ${beall().orak} óránként` : '⏸ Automatikus gyűjtés kikapcsolva', 2500);
    refresh();
  };
  document.querySelectorAll('[data-gy]').forEach(btn => btn.addEventListener('click', () => {
    const v = Math.max(1, Math.min(12, (parseOrak($('gy-orak').value) ?? ORAK_ALAP) + Number(btn.dataset.gy)));
    $('gy-orak').value = v;
  }));
  $('gy-orak-apply').onclick = async () => {
    const v = parseOrak($('gy-orak').value);
    if (v == null) { toast('⚠️ 1 és 12 közötti egész számot írj (óra)', 3000); $('gy-orak').value = beall().orak; return; }
    lsSet('ck_gy_orak', String(v));
    await szinkron(true);
    toast(`📡 Gyűjtés ${v} óránként`, 2000);
    refresh();
  };
  $('gy-ert').onchange = async () => {
    lsSet('ck_gy_ert', $('gy-ert').checked ? '1' : '0');
    if ($('gy-ert').checked) await ertesitesKell();
    await szinkron(false);
    refresh();
  };
  $('gy-most').onclick = async () => {
    if (nincsNativ()) return;
    try {
      await szinkron(false);                       // a friss útvonalakkal
      await NATIVE.gyujtoMost();
      halad = 'indul…'; if (all) all.fut = true;
      toast('📡 Gyűjtés indul (amint van internet)', 2500);
      paintStatus(); paintFut(); paintStat();
    } catch (e) { toast('⚠️ ' + errText(e), 3500); }
  };
  $('gy-stop').onclick = async () => {
    try { await NATIVE.gyujtoLeallit(); toast('⏹ Leállítás: az épp futó forrás után áll meg', 3000); } catch (e) { toast('⚠️ ' + errText(e), 3000); }
  };
  $('gy-feeds-save').onclick = async () => {
    const v = $('gy-feeds-path').value.trim().replace(/\/+$/, '');
    if (v && v !== env.defaultFeedsPath) lsSet('ck_path_feeds', v); else env.lsDel('ck_path_feeds');
    await szinkron(false);
    toast('💾 A forráslista útvonala mentve'); paintFeeds();
  };
  $('gy-feeds-alap').onclick = async () => {
    const path = env.getPath('feeds');
    try {
      const r = await NATIVE.readText({ path });
      if (r && r.exists) { toast('Már van forráslista – nem írom felül'); paintFeeds(); return; }
      await NATIVE.writeText({ path, text: env.alapFeeds });
      toast(`📄 Forráslista létrehozva: ${forrasokSzama(env.alapFeeds)} forrás`, 3000);
      paintFeeds();
    } catch (e) { toast('❌ ' + errText(e), 4000); }
  };
  $('gy-akku').onclick = async () => { try { await NATIVE.akkuKivetel(); } catch (e) { toast('⚠️ ' + errText(e), 3000); } };
  $('gy-pontos').onclick = async () => {
    try {
      const r = await NATIVE.pontosRiasztasEngedely();
      if (r && r.granted) toast('⏰ A pontos időzítés engedélyezve', 2500);
      else toast('⏰ Kapcsold be a „Riasztások és emlékeztetők” engedélyt, majd lépj vissza', 4000);
    } catch (e) { toast('⚠️ ' + errText(e), 3000); }
  };
  $('gy-appbeall').onclick = async () => { try { await NATIVE.appBeallitasok(); } catch (e) { toast('⚠️ ' + errText(e), 3000); } };
  document.addEventListener('visibilitychange', () => { if (!document.hidden) { frissitAllapot().then(() => { if (env.isTabVisible()) refresh(); }); } });
  const statEl = $('stat-gy');
  if (statEl) statEl.addEventListener('click', () => env.openTab('gyujtes'));

  return { refresh, szinkron, frissitAllapot, paintStat };
}
