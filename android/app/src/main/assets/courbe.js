// Habille le graphique de Google Trends aux couleurs de l'application. Les mots entre $ sont remplacés par Graphique.kt.
// Si Google change sa page, le graphique reprend simplement son aspect d'origine.
(() => {
  const style = new CSSStyleSheet();
  style.replaceSync(`
    html, body { background: $fond$ !important; overflow: hidden !important; }
    .trends-wrapper, .embed-container, .embed-content, .fe-line-chart-content-container, .fe-line-chart-legend, .fe-line-chart-legend-item,
    .line-chart-body-wrapper, .line-chart, .chart-cover { background: transparent !important; border: 0 !important; box-shadow: none !important; }
    .embed-header, .embed-footer, .embed-logo { display: none !important; }
    .fe-line-chart-legend { height: auto !important; padding: 0 16px !important; margin: 0 0 8px !important; }
    .fe-line-chart-legend-row { display: flex !important; flex-wrap: wrap; gap: 8px; }
    .fe-line-chart-legend-item { display: inline-flex !important; align-items: center; width: auto !important; max-width: 100%; height: auto !important; margin: 0 !important;
      padding: 5px 12px 5px 10px !important; border-radius: 99px !important; background: $pastille$ !important; box-sizing: border-box; }
    .fe-line-chart-legend-circle { flex: none; width: 9px !important; height: 9px !important; margin: 0 8px 0 0 !important; }
    .fe-line-chart-legend-text { margin: 0 !important; padding: 0 !important; font-size: 13px !important; line-height: 18px !important; color: $texte$ !important; }
    .fe-line-chart-legend-circle[style*="33, 150, 243"] { background-color: $premiere$ !important; }
    .fe-line-chart-legend-circle[style*="244, 67, 54"] { background-color: $seconde$ !important; }
    .line-chart-body-wrapper { margin: 0 !important; padding: 0 !important; }
    .line-chart > div { left: -15px; } /* la place des chiffres, retirés */
    svg { overflow: visible !important; }
    svg path[fill="none"] { stroke-width: 2.6; stroke-linecap: round; stroke-linejoin: round; }
    svg path[stroke="#2196f3"] { stroke: $premiere$; }
    svg path[stroke="#f44336"] { stroke: $seconde$; }
    svg rect[fill="#e0e0e0"], svg rect[fill="#9e9e9e"] { fill: $grille$; }
    svg text[fill="#bdbdbd"] { display: none; }
    svg text[fill="#9e9e9e"] { fill: $discret$; font-size: 11px; }
    svg .pic { fill: $texte$; font: 600 12px Roboto, Arial, sans-serif; paint-order: stroke; stroke: $fond$; stroke-width: 6px; stroke-linejoin: round; }
    .fe-line-chart-tooltip { background: $bulle$ !important; border: 0 !important; border-radius: 12px !important; box-shadow: 0 4px 16px rgba(0, 0, 0, .35) !important; }
    .fe-line-chart-tooltip * { color: $texte$ !important; }
  `);
  document.adoptedStyleSheets = [style];
  const couleurs = { '#2196f3': '$premiere$', '#f44336': '$seconde$' };
  const creer = (nom, valeurs) => {
    const e = document.createElementNS('http://www.w3.org/2000/svg', nom);
    for (const v in valeurs) e.setAttribute(v, valeurs[v]);
    e.classList.add('ajout');
    return e;
  };
  const embellir = () => {
    const svg = document.querySelector('.line-chart svg');
    const lignes = svg ? [...svg.querySelectorAll('path[fill="none"][d]')].filter(p => couleurs[p.getAttribute('stroke')]) : [];
    if (!lignes.length || svg.querySelector('.ajout')) return;
    const cadre = svg.querySelector('clipPath rect');
    const [haut, bas] = [+cadre.getAttribute('y'), +cadre.getAttribute('y') + +cadre.getAttribute('height')];
    let pic = null;
    lignes.forEach((ligne, n) => {
      const points = [...ligne.getAttribute('d').matchAll(/([\d.]+),([\d.]+)/g)].map(m => [+m[1], +m[2]]);
      if (points.length < 2) return;
      points.forEach(([x, y], rang) => { if (!pic || y < pic.y) pic = { x, y, rang, ligne }; });
      // L'aire sous la courbe, en dégradé.
      const fondu = creer('linearGradient', { id: 'aire' + n, x1: 0, x2: 0, y1: haut, y2: bas, gradientUnits: 'userSpaceOnUse' });
      for (const [place, force] of [[0, .42], [1, .02]]) fondu.append(creer('stop', { offset: place, 'stop-color': couleurs[ligne.getAttribute('stroke')], 'stop-opacity': force }));
      svg.append(fondu);
      ligne.before(creer('path', { d: `${ligne.getAttribute('d')}L${points.at(-1)[0]},${bas}L${points[0][0]},${bas}Z`, fill: `url(#aire${n})`, 'pointer-events': 'none' }));
    });
    // Trois repères suffisent : la base, le milieu et le haut.
    const reperes = [...svg.querySelectorAll('rect[fill="#e0e0e0"]')].sort((a, b) => a.getAttribute('y') - b.getAttribute('y'));
    if (reperes.length === 4) for (const i of [1, 3]) reperes[i].style.display = 'none';
    // « 28 déc. à 07:00 » devient « 28 déc. ».
    svg.querySelectorAll('text[fill="#9e9e9e"]').forEach(t => {
      const jour = t.textContent.match(/\d+ [^\s\d]+/);
      if (jour) t.textContent = jour[0];
      if (+t.getAttribute('x') < 45) { t.setAttribute('x', 30); t.setAttribute('text-anchor', 'start'); }
    });
    if (!pic) return;
    // Le moment où l'on a le plus cherché.
    const moment = (document.querySelectorAll('.line-chart table tbody tr')[pic.rang]?.cells[0]?.textContent || '').replace(/[\u202a-\u202e]/g, '');
    const quand = moment.match(/(\d+ [^\s\d]+)(?: à (\d+):\d+)?/);
    const largeur = +svg.getAttribute('width');
    svg.append(creer('circle', { cx: pic.x, cy: pic.y, r: 7, fill: couleurs[pic.ligne.getAttribute('stroke')], 'fill-opacity': .3 }));
    svg.append(creer('circle', { cx: pic.x, cy: pic.y, r: 3.6, fill: '$texte$' }));
    if (quand) {
      const droite = pic.x > largeur * .62;
      const texte = creer('text', { x: pic.x + (droite ? -12 : 12), y: pic.y + 5, 'text-anchor': droite ? 'end' : 'start', class: 'pic' });
      texte.textContent = `Pic : ${quand[1]}${quand[2] ? `, ${+quand[2]} h` : ''}`;
      texte.classList.add('ajout');
      svg.append(texte);
    }
  };
  embellir();
  // Google redessine quand on touche le graphique.
  new MutationObserver(embellir).observe(document.body, { childList: true, subtree: true });
})()
