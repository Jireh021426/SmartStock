(() => {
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
