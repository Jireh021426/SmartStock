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
})();
