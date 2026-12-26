(() => {
  const paid = document.querySelector('#paidAtSale');
  if (paid) {
    const amount = Number(paid.dataset.cash) + Number(paid.dataset.gcash);
    const total = amount + Number(paid.dataset.credit);
    if (total > 0) paid.style.setProperty('--paid', Math.max(0, Math.min(100, amount / total * 100)) + '%');
  }
  const margin = document.querySelector('.overview-margin');
  if (margin && Number(margin.dataset.sales) > 0) {
    const ratio = Number(margin.dataset.result) / Number(margin.dataset.sales);
    margin.querySelector('strong').textContent = (ratio * 100).toFixed(2) + '%';
    margin.classList.toggle('negative', ratio < 0);
    margin.hidden = false;
  }
  const peak = [...document.querySelectorAll('#revenue-points [data-revenue]')]
    .reduce((best, row) => Number(row.dataset.revenue) > Number(best?.dataset.revenue || 0) ? row : best, null);
  const total = document.querySelector('#revenue-trend .portal-total');
  if (peak && total) total.textContent = 'Peak: ' + peak.cells[0].textContent.trim() + ' | ' + total.textContent;

  const bar = document.querySelector('.smart-topbar .topbar-right');
  if (!bar) return;
  const search = document.createElement('div');
  search.className = 'overview-search';
  search.innerHTML = '<input type="search" placeholder="Quick search..." aria-label="Search navigation"><div hidden></div>';
  const [input, list] = search.children;
  const desktop = matchMedia('(min-width: 1100px)');
  const mount = () => desktop.matches ? bar.prepend(search) : search.remove();
  desktop.addEventListener('change', mount);
  mount();
  function find() {
    const query = input.value.trim().toLowerCase();
    list.replaceChildren();
    for (const link of document.querySelectorAll('#ss-sidebar nav a[href]')) {
      const label = link.textContent.trim();
      if (!label || !label.toLowerCase().includes(query)) continue;
      const match = document.createElement('a');
      match.href = link.href;
      match.textContent = label;
      list.append(match);
      if (list.childElementCount === 8) break;
    }
    if (!list.childElementCount) list.textContent = 'No matching pages';
    list.hidden = false;
  }
  input.oninput = input.onfocus = find;
  search.onfocusout = e => { if (!search.contains(e.relatedTarget)) list.hidden = true; };
  search.onkeydown = e => {
    if (e.key === 'Escape') { input.focus(); list.hidden = true; }
    if (e.key === 'Enter' && e.target === input && !list.hidden) list.firstElementChild?.click();
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      if (list.hidden) find();
      (e.target === input ? list.firstElementChild : e.target.nextElementSibling)?.focus();
    }
  };
})();
