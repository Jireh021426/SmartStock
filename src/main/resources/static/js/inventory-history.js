(() => {
    const form = document.getElementById('stock-history-filters');
    if (!form) return;

    form.elements.namedItem('size').addEventListener('change', () => form.requestSubmit());

    const mode = form.querySelector('[data-search-mode]');
    if (!mode) return;

    // The receipt search box shares the existing receipt filter in More filters.
    const product = form.elements.namedItem('product');
    const receipt = form.elements.namedItem('receipt');
    const receiptSearch = form.querySelector('[data-receipt-search]');

    function syncSearch() {
        const byReceipt = mode.value === 'receipt';
        product.closest('label').hidden = byReceipt;
        product.disabled = byReceipt;
        receiptSearch.closest('label').hidden = !byReceipt;
        receiptSearch.value = receipt.value;
    }

    if (receipt.value && !product.value) mode.value = 'receipt';
    mode.closest('.history-receipt-search').hidden = false;
    mode.addEventListener('change', syncSearch);
    receiptSearch.addEventListener('input', () => { receipt.value = receiptSearch.value; });
    receipt.addEventListener('input', () => { receiptSearch.value = receipt.value; });
    window.addEventListener('pageshow', syncSearch);
    syncSearch();
})();
