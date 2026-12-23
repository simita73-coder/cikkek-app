// ═══════════════════════════════════════════════════════════════════════════════
// Cikkek – 💳 Egyenleg (v1.22.1, ⚙️ 🧠 AI-beállítások): egy-egy gomb az AI-k számlázási oldalához, a böngészőben.
// A linkek a Norbi/Cikkek/szamlazas.txt fájlban vannak, soronként „Név = https://…” – itt vagy szövegszerkesztőben is
// átírhatók, új sorral új gomb adható hozzá. (Az egyenleget a sima API-kulccsal nem lehet lekérdezni, ezért kell a weboldal.)
// ═══════════════════════════════════════════════════════════════════════════════
export const ALAP_SZAMLAZAS = `# Cikkek – 💳 az AI-k számlázási oldalai (⚙️ 🧠 AI-beállítások). Soronként: Név = webcím. Ahány sor, annyi gomb.
Claude = https://platform.claude.com/settings/billing
OpenAI (GPT) = https://platform.openai.com/settings/organization/billing/overview
Gemini = https://aistudio.google.com/billing
`;
/** → { lista: [{nev, url}], hibas: [sor] } */
export function parseSzamlazas(t) {
  const lista = [], hibas = [];
  for (const s of String(t || '').split(/\r?\n/)) {
    if (!s.trim() || s.trim().startsWith('#')) continue;
    const m = s.match(/^\s*([^=]+?)\s*=\s*(https?:\/\/\S+)\s*$/i);
    if (m) lista.push({ nev: m[1], url: m[2] }); else hibas.push(s.trim());
  }
  return { lista, hibas };
}

/** env: { $, NATIVE, toast, esc, errText, getPath } */
export function createSzamlazas({ $, NATIVE, toast, esc, errText, getPath }) {
  const ut = () => String(getPath('hr')).replace(/\/[^/]*$/, '') + '/szamlazas.txt';
  let szoveg = ALAP_SZAMLAZAS, olvashato = false;
  function paint() {
    const { lista } = parseSzamlazas(szoveg);
    $('sz-gombok').innerHTML = lista.map(x => `<button class="big-btn2" data-szurl="${esc(x.url)}">💳 ${esc(x.nev)}</button>`).join('') || '<div class="info">Nincs link – a ✏️ gombbal adhatsz hozzá.</div>';
  }
  async function refresh() {
    try {
      const r = await NATIVE.readText({ path: ut() });
      if (r && r.exists) szoveg = r.text; else { await NATIVE.writeText({ path: ut(), text: ALAP_SZAMLAZAS }); szoveg = ALAP_SZAMLAZAS; }
      olvashato = true;
    } catch { olvashato = false; }          // engedély nélkül is működnek az alap linkek
    paint();
  }
  $('sz-gombok').addEventListener('click', e => {
    const b = e.target.closest('[data-szurl]'); if (b) NATIVE.openUrl({ url: b.dataset.szurl }).catch(x => toast('❌ ' + errText(x), 4000));
  });
  $('sz-szerk').onclick = () => { const d = $('sz-szerk-doboz'), be = d.style.display === 'none'; d.style.display = be ? '' : 'none'; if (be) $('sz-szoveg').value = szoveg; };
  $('sz-ment').onclick = async () => {
    const t = $('sz-szoveg').value.trimEnd() + '\n', { hibas } = parseSzamlazas(t);
    if (hibas.length) { toast(`⚠️ Hibás sor: ${hibas[0].slice(0, 60)}\nÍgy kell: Név = https://…`, 5000); return; }
    if (!olvashato) { toast('⚠️ A szamlazas.txt nem írható', 3000); return; }
    try { await NATIVE.writeText({ path: ut(), text: t }); szoveg = t; paint(); $('sz-szerk-doboz').style.display = 'none'; toast('💾 Linkek mentve', 2000); }
    catch (e) { toast('❌ ' + errText(e), 4000); }
  };
  $('sz-alap').onclick = () => { $('sz-szoveg').value = ALAP_SZAMLAZAS; };
  return { refresh };
}
