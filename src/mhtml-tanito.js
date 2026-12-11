// ═══════════════════════════════════════════════════════════════════════════════
// Cikkek – 👆 TANÍTÓ MÓD (v1.15), a ⚙️ 💾 MHTML fül 🧪 Próba része alatt.
//
// A natív MhtmlTanito megnyitja az oldalt a képernyő tetején, ugyanabban az asztali nézetben (1280×720), ahogy a
// mentés látja. Görgetni, csippentve nagyítani lehet; egy koppintás nem jut el az oldalhoz: az app megnézi, mi van
// az ujj alatt, körberajzolja, és ez a panel (alul) felajánlja:
//   👆 Kattintson rá – ha a gombnak rövid szövege van: „domain | Elfogadom” (a laptopos app is érti),
//      különben „domain | click | kijelölő”
//   🧹 Tüntesse el – „domain | css | kijelölő” (⬆ Nagyobb elem: a szülőre lép, pl. a teljes ablakig)
//   📍 Koordináta – „domain | coord | x, y” (végső eset: idegen keretben lévő gombhoz)
// A sor a rules.txt végére kerül, és a művelet rögtön le is fut, hogy lásd a hatását.
// ═══════════════════════════════════════════════════════════════════════════════

/** A kattintás-szabály: rövid szöveg → szöveges (laptop-kompatibilis), különben kijelölős. */
export function kattSzabaly(domain, info) {
  const t = String(info.katSzoveg || '').trim();
  if (t && t.length <= 40 && !t.includes('|')) return `${domain} | ${t}`;
  return `${domain} | click | ${info.kat || info.kijelolo}`;
}
export const elrejtSzabaly = (domain, info) => `${domain} | css | ${info.kijelolo}`;
export const koordSzabaly = (domain, info) => `${domain} | coord | ${info.x}, ${info.y}`;

export function createMhtmlTanito(env) {
  const { $, NATIVE, toast, esc, errText, rootDir, lsGet } = env;
  let nyitva = false, domain = '', info = null, mentett = [];

  const beall = () => { try { return JSON.parse(lsGet('ck_mh', '{}')) || {}; } catch { return {}; } };
  const allapot = t => { $('tn-allapot').textContent = t; };

  function rajzInfo() {
    const box = $('tn-info');
    const gombok = ['tn-katt', 'tn-elrejt', 'tn-koord', 'tn-szulo'];
    if (!info) {
      box.innerHTML = 'Koppints a felugró ablak <b>bezáró gombjára</b> vagy az <b>„Elfogadom”</b> gombra.<br><small>Görgetni egy ujjal, nagyítani két ujjal lehet – a koppintás nem jut el az oldalhoz.</small>';
      gombok.forEach(id => { $(id).disabled = true; });
      return;
    }
    const t = info.szoveg ? `„${esc(info.szoveg.slice(0, 60))}${info.hossz > 60 ? '…' : ''}”` : '<i>(nincs szövege)</i>';
    box.innerHTML = `<b>&lt;${esc(info.tag)}&gt;</b> ${t} · ${esc(info.meret)}`
      + (info.keret ? '<br>⚠️ Ez egy idegen keret (iframe) – a belsejébe nem látok: a bezáráshoz 📍 koordináta, vagy 🧹 az egész keret eltüntetése.' : '')
      + (info.keretben ? '<br><small>(egy azonos eredetű kereten belül)</small>' : '')
      + `<br><span class="mono" style="font-size:11.5px">${esc(info.kijelolo)}</span>`
      + (info.kat && info.kat !== info.kijelolo ? `<br><small>kattintható: <span class="mono">${esc(info.kat)}</span>${info.katSzoveg ? ` „${esc(info.katSzoveg)}”` : ''}</small>` : '');
    const ks = String(info.katSzoveg || '').trim();
    $('tn-katt').textContent = ks && ks.length <= 40 ? `👆 Kattintson rá – „${ks}”` : '👆 Kattintson rá (kijelölővel)';
    $('tn-koord').textContent = `📍 Koordináta (${info.x}, ${info.y})`;
    gombok.forEach(id => { $(id).disabled = false; });
    $('tn-katt').disabled = !!info.keret;
  }
  function rajzMentett() {
    $('tn-mentett').innerHTML = mentett.length
      ? '✔ A rules.txt-be írva:<br>' + mentett.map(s => `<span class="mono" style="font-size:11.5px">${esc(s)}</span>`).join('<br>')
      : '';
    $('tn-mentett').style.display = mentett.length ? '' : 'none';
  }

  function esemeny(e) {
    if (!nyitva || !e) return;
    if (e.tipus === 'betoltve') {
      domain = String(e.adat || '').toLowerCase().replace(/^www\./, '');
      $('tn-domain').textContent = domain;
      allapot('✅ Betöltve – koppints az eltüntetendő ablak gombjára.');
      info = null; rajzInfo();
    } else if (e.tipus === 'valasztas') {
      try { info = JSON.parse(e.adat); } catch { info = null; }
      if (!info) { allapot('Ott nem találtam elemet – próbáld újra.'); return; }
      allapot('Kiválasztva (lila keret). Mi legyen vele?');
      rajzInfo();
    } else if (e.tipus === 'lepes') allapot(e.adat || '');
    else if (e.tipus === 'hiba') allapot('❌ ' + (e.adat || 'hiba'));
  }
  try { NATIVE.addListener('tanito', esemeny); } catch { /* böngészőben nincs */ }

  async function ir(sor) {
    await NATIVE.szabalyHozzaad({ path: rootDir() + '/rules.txt', sor });
    mentett.push(sor); rajzMentett();
    toast('✔ rules.txt: ' + sor, 3000);
    if (env.onSzabaly) env.onSzabaly();
  }
  async function muvelet(mit, kijelolo = '') {
    const r = await NATIVE.tanitoMuvelet({ mit, kijelolo });
    try { return JSON.parse(r && r.json); } catch { return null; }
  }

  async function nyit() {
    const url = $('mh-proba-url').value.trim();
    if (!/^https?:\/\/.+/i.test(url)) { toast('Írj be egy webcímet a 🧪 Próba mezőbe (https://…)'); return; }
    const b = beall();
    try {
      const r = await NATIVE.tanitoIndit({ url, reklam: b.reklam !== false, sutiSzolg: !!b.sutiSzolg, reklamPath: rootDir() + '/reklam.txt' });
      nyitva = true; info = null; mentett = []; domain = '';
      const p = $('tanito-panel');
      p.style.top = Math.max(120, (r && r.magassag) || 0) + 'px';
      p.style.display = 'flex';
      $('tn-domain').textContent = url.replace(/^https?:\/\/(www\.)?/i, '').split('/')[0];
      allapot('⏳ Betöltés…'); rajzInfo(); rajzMentett();
    } catch (e) { toast('❌ ' + errText(e), 4000); }
  }
  async function bezar() {
    if (!nyitva) return;
    nyitva = false;
    $('tanito-panel').style.display = 'none';
    try { await NATIVE.tanitoBezar(); } catch { /* már zárva */ }
    if (mentett.length) toast(`👆 ${mentett.length} új szabály a rules.txt-ben – próbáld ki a 🧪 Próba-mentéssel`, 4000);
  }
  const dom = () => domain || $('tn-domain').textContent;

  $('mh-tanito-btn').onclick = nyit;
  $('tn-bezar').onclick = bezar;
  $('tn-ujra').onclick = async () => { info = null; rajzInfo(); await muvelet('ujra').catch(() => null); };
  $('tn-szulo').onclick = async () => {
    const r = await muvelet('szulo').catch(e => { toast('❌ ' + errText(e)); return null; });
    if (r && r.vege) { toast('Ez már a legkülső elem'); return; }
    if (r) { info = r; rajzInfo(); allapot('⬆ Nagyobb elem kiválasztva.'); }
  };
  $('tn-katt').onclick = async () => {
    if (!info) return;
    const sajat = info;
    try {
      await ir(kattSzabaly(dom(), sajat));
      await muvelet('kattint');
      if (info === sajat) { info = null; rajzInfo(); allapot('👆 Kattintva – ha maradt még ablak, koppints arra is.'); }
    } catch (e) { toast('❌ ' + errText(e), 4000); }
  };
  $('tn-elrejt').onclick = async () => {
    if (!info) return;
    const sajat = info;
    try {
      await ir(elrejtSzabaly(dom(), sajat));
      const r = await muvelet('elrejt', sajat.kijelolo);
      if (info === sajat) { info = null; rajzInfo(); }
      allapot(`🧹 ${r && r.db != null ? r.db : '?'} elem eltüntetve.`);
    } catch (e) { toast('❌ ' + errText(e), 4000); }
  };
  $('tn-koord').onclick = async () => {
    if (!info) return;
    try { await ir(koordSzabaly(dom(), info)); allapot('📍 Koordináta mentve (a mentéskor oda koppint).'); } catch (e) { toast('❌ ' + errText(e), 4000); }
  };

  return { nyitva: () => nyitva, bezar };
}
