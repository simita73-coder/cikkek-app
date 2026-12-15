// ═══════════════════════════════════════════════════════════════════════════════
// Cikkek – 🔄 modellek lekérdezése (v1.19): a szolgáltató aktuális, szöveges modelljei egy listában
// (NATIVE.modellLista – a 📝 Tartalom fülön mentett kulccsal). Koppintásra választ; ha a modell ára
// nem ismert, bekéri ($ / 1 millió token: be / ki), és a többi árral együtt megjegyzi (ck_tt_arak).
// Használja a 📝 Tartalom és a 🧭 Triage fül.
// ═══════════════════════════════════════════════════════════════════════════════
import { MODELLEK } from './tartalom-ful.js';

const AI_NEV = { openai: 'GPT', claude: 'Claude', gemini: 'Gemini' };
const arSzoveg = n => '$' + String(+Number(n).toFixed(4)).replace('.', ',');
const arVagy = v => { const t = String(v ?? '').trim().replace(',', '.'); if (t === '') return null; const n = Number(t); return Number.isFinite(n) && n >= 0 ? n : null; };

export function createModellLista({ $, NATIVE, toast, esc, errText, lsGet, lsSet, showModal, closeModal }) {
  const sajatArak = () => { try { return JSON.parse(lsGet('ck_tt_arak', '{}')) || {}; } catch { return {}; } };
  function ar(m) {
    const a = sajatArak()[m];
    if (a && a.length === 2) return a;
    for (const l of Object.values(MODELLEK)) { const x = l.find(y => y.m === m); if (x) return [x.be, x.ki]; }
    return null;
  }
  let akt = null;            // { ai, celok, onValaszt, jelenlegi }
  let varo = null;           // { m, cel } – az ára még kell

  function rajzol(modellek) {
    const box = $('ml-lista');
    box.innerHTML = modellek.map(x => {
      const a = ar(x.id);
      const most = (akt.jelenlegi || []).includes(x.id);
      return `<div class="ml-sor${most ? ' most' : ''}"><div class="ml-n"><b class="mono">${esc(x.id)}</b>${most ? ' ✔' : ''}` +
        `<div class="ml-i">${x.nev && x.nev !== x.id ? esc(x.nev) + ' · ' : ''}${a ? `${arSzoveg(a[0])} / ${arSzoveg(a[1])}` : '💲 ár még nincs'}</div></div>` +
        `<div class="ml-g">${akt.celok.map(c => `<button class="tg-mini" data-m="${esc(x.id)}" data-cel="${esc(c.k)}">${esc(c.nev)}</button>`).join('')}</div></div>`;
    }).join('') || '<div class="info">Nincs szöveges modell a listában.</div>';
  }

  async function valaszt(ai, celok, onValaszt, jelenlegi = []) {
    if (typeof NATIVE.modellLista !== 'function') { toast('Ehhez az új (v1.19) APK kell', 3000); return; }
    akt = { ai, celok, onValaszt, jelenlegi }; varo = null;
    $('ml-cim').textContent = `🔄 ${AI_NEV[ai] || ai} modellek`;
    $('ml-ar').style.display = 'none';
    $('ml-lista').innerHTML = '<div class="info">⏳ Lekérdezés…</div>';
    $('ml-fej').textContent = 'A szolgáltató aktuális, szöveges modelljei (a kép-, hang- és beágyazó modellek nélkül).';
    showModal('ml-overlay');
    try {
      const r = await NATIVE.modellLista({ ai });
      const l = (r && r.modellek) || [];
      $('ml-fej').textContent = `${l.length} szöveges modell · koppints a választott mező gombjára. Az ár nélkülieknél megkérdezem az árat.`;
      rajzol(l);
    } catch (e) { $('ml-lista').innerHTML = `<div class="box no">❌ ${esc(errText(e))}</div>`; }
  }

  async function kesz(m, cel) {
    const a = akt; closeModal('ml-overlay');
    try { await a.onValaszt(m, cel); } catch (e) { toast('❌ ' + errText(e), 4000); }
  }

  $('ml-lista').addEventListener('click', ev => {
    const b = ev.target.closest('[data-m]'); if (!b || !akt) return;
    const m = b.dataset.m, cel = b.dataset.cel;
    if (ar(m)) { kesz(m, cel); return; }
    varo = { m, cel };
    $('ml-ar-nev').textContent = m;
    $('ml-ar-be').value = ''; $('ml-ar-ki').value = '';
    $('ml-ar').style.display = '';
    $('ml-ar').scrollIntoView({ block: 'nearest' });
    $('ml-ar-be').focus();
  });
  $('ml-ar-ok').onclick = () => {
    if (!varo) return;
    const be = arVagy($('ml-ar-be').value), ki = arVagy($('ml-ar-ki').value);
    if (be == null || ki == null) { toast('⚠️ Két nemnegatív számot írj ($ / 1 millió token), pl. 0,40 és 1,60', 3500); return; }
    const a = sajatArak(); a[varo.m] = [be, ki]; lsSet('ck_tt_arak', JSON.stringify(a));
    toast(`💲 ${varo.m}: ${arSzoveg(be)} / ${arSzoveg(ki)} (1M token)`, 2500);
    kesz(varo.m, varo.cel);
  };
  $('ml-ar-megse').onclick = () => { varo = null; $('ml-ar').style.display = 'none'; };

  return { valaszt, ar };
}
