// ═══════════════════════════════════════════════════════════════════════════════
// Cikkek – a ⚙️ Beállítások fülei (v1.3).
// A HTML-ben: <div id="set-tabs"> gombok data-tab="…" · a tartalom <div class="set-page" data-page="…">.
// A legutóbb nézett fül megmarad (localStorage: ck_set_tab). Fülváltáskor a lap tetejére ugrik, és szól
// (onShow), hogy az adott fül adatai frissüljenek – így a lassabb számolások csak akkor futnak, ha kellenek.
// ═══════════════════════════════════════════════════════════════════════════════

export function createSettingsTabs({ $, lsGet, lsSet, onShow }) {
  const tabs = [...document.querySelectorAll('#set-tabs .st-tab')];
  const pages = [...document.querySelectorAll('#settings-modal-overlay .set-page')];
  const names = tabs.map(t => t.dataset.tab);
  let cur = names.includes(lsGet('ck_set_tab')) ? lsGet('ck_set_tab') : names[0];

  function show(name, quiet) {
    if (!names.includes(name)) name = names[0];
    cur = name; lsSet('ck_set_tab', name);
    tabs.forEach(t => t.classList.toggle('on', t.dataset.tab === name));
    pages.forEach(p => { p.style.display = p.dataset.page === name ? '' : 'none'; });
    const body = $('settings-body'); if (body) body.scrollTop = 0;
    if (!quiet && onShow) onShow(name);
  }
  tabs.forEach(t => t.addEventListener('click', () => show(t.dataset.tab)));
  show(cur, true);

  return { show, current: () => cur };
}
