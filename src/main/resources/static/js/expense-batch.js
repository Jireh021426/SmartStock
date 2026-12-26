(() => {
  function setup(dialog) {
    if (!dialog || dialog.dataset.ready) return;
    dialog.dataset.ready = 'true';
    const form = dialog.querySelector('form');
    const rows = form.querySelector('#batchRows');
    const add = form.querySelector('#addBatchRow');
    const submit = form.querySelector('[type=submit]');
    const blank = rows.firstElementChild.cloneNode(true);
    const currency = new Intl.NumberFormat('en-PH', {style:'currency', currency:'PHP'});
    function update() {
      let cents = 0;
      const count = rows.childElementCount;
      for (const row of rows.children) {
        const amount = row.querySelector('[name=amount]');
        if (amount.validity.valid) cents += Math.round(amount.valueAsNumber * 100);
        row.querySelector('[data-remove]').hidden = count === 1;
      }
      form.querySelector('output').value = count + (count === 1 ? ' entry' : ' entries') + ' · Batch total: ' + currency.format(cents / 100);
      submit.textContent = count === 1 ? 'Record expense' : 'Record ' + count + ' expenses';
    }
    add.hidden = false;
    add.onclick = () => {
      const row = blank.cloneNode(true);
      rows.append(row);
      update();
      row.querySelector('[name=amount]').focus();
    };
    rows.onclick = event => {
      if (!event.target.closest('[data-remove]') || rows.childElementCount === 1) return;
      event.target.closest('.batch-row').remove();
      update();
      add.focus();
    };
    form.oninput = update;
    form.onsubmit = () => { submit.disabled = true; };
    dialog.addEventListener('click', event => {
      if (event.target !== dialog) return;
      const box = dialog.getBoundingClientRect();
      if (event.clientX < box.left || event.clientX > box.right || event.clientY < box.top || event.clientY > box.bottom) dialog.close();
    });
    dialog.onclose = () => {
      rows.replaceChildren(blank.cloneNode(true));
      update();
    };
    window.addEventListener('pageshow', () => { submit.disabled = false; });
    update();
  }
  setup(document.getElementById('expense-dialog'));
  document.addEventListener('smartstock:expense-dialog', e => setup(e.target));
})();
