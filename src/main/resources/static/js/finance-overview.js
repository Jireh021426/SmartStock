(() => {
  const form = document.querySelector('#allocation-form');
  if (!form) return;
  const badge = document.querySelector('#funds-available');
  const feedback = document.querySelector('#allocation-feedback');
  const source = form.elements.source;
  const php = new Intl.NumberFormat('en-PH', {style:'currency', currency:'PHP'});
  function updateBadge() {
    const cash = source.value === 'CASH';
    badge.textContent = 'Available ' + (cash ? 'cash' : 'GCash') + ': ' +
      php.format(cash ? badge.dataset.cash : badge.dataset.gcash);
  }
  source.addEventListener('change', updateBadge);
  form.addEventListener('reset', () => queueMicrotask(() => {
    updateBadge();
    form.querySelector('.ss-option-search')?.dispatchEvent(new Event('input'));
  }));
  updateBadge();
  const dates = document.querySelector('.finance-period form');
  dates.addEventListener('input', () => {
    const start = dates.elements.from.value;
    const end = dates.elements.through;
    end.setCustomValidity(start && end.value && start > end.value ? 'End date must be on or after start date.' : '');
  });
  function show(message, error = false) {
    feedback.hidden = false;
    feedback.classList.toggle('failed', error);
    feedback.textContent = message;
    feedback.focus();
  }
  form.addEventListener('submit', async event => {
    if (event.defaultPrevented) return;
    event.preventDefault();
    if (form.hasAttribute('aria-busy')) return;
    const body = new URLSearchParams(new FormData(form));
    const controls = [...form.elements].filter(field => !field.disabled);
    form.setAttribute('aria-busy', 'true');
    controls.forEach(field => field.disabled = true);
    let uncertain = false;
    try {
      const response = await fetch(form.action, {method:'POST', body, mode:'same-origin', cache:'no-store'});
      if (!response.ok) throw Error();
      const doc = new DOMParser().parseFromString(await response.text(), 'text/html');
      const error = doc.querySelector('.erp-finance > [role=alert]');
      if (error) return show(error.textContent, true);
      const notice = doc.querySelector('.erp-finance > [role=status]');
      const balances = doc.querySelector('.finance-balances .erp-metrics');
      const history = doc.querySelector('.finance-history');
      const funds = doc.querySelector('#funds-available');
      if (!notice || !balances || !history || !funds) throw Error();
      document.querySelector('.finance-balances .erp-metrics').replaceWith(balances);
      document.querySelector('.finance-history').replaceWith(history);
      Object.assign(badge.dataset, funds.dataset);
      form.reset();
      show(notice.textContent);
      const table = history.querySelector('table');
      table.classList.add('ss-record-table');
      for (const row of table.tBodies[0].rows) {
        [...row.cells].forEach((cell,i) => cell.dataset.recordLabel = table.tHead.rows[0].cells[i].textContent);
      }
      table.dispatchEvent(new Event('smartstock:table-added', {bubbles:true}));
    } catch {
      uncertain = true;
      show('Could not confirm the allocation. Reload Finance and check allocation history before retrying.', true);
    } finally {
      form.removeAttribute('aria-busy');
      controls.forEach(field => field.disabled = uncertain && field.type === 'submit');
    }
  });
})();
