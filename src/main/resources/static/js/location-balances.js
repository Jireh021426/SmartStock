(() => {
    document.querySelectorAll('[data-confirm-deactivate]').forEach(form => {
        form.addEventListener('submit', event => {
            if (!window.confirm('Deactivate this location?')) event.preventDefault();
        });
    });
    const emptyToggle = document.querySelector('[data-toggle-location-zeros]');
    if (emptyToggle) {
        const emptyProducts = document.querySelectorAll('[data-zero-location-product]');
        emptyToggle.hidden = false;
        emptyToggle.addEventListener('click', () => {
            const show = emptyToggle.getAttribute('aria-pressed') !== 'true';
            emptyToggle.setAttribute('aria-pressed', String(show));
            emptyProducts.forEach(product => { product.hidden = !show; });
        });
    }

    const filters = document.querySelector('[data-history-filters]');
    if (filters) {
        const range = filters.elements.namedItem('range');
        const from = filters.elements.namedItem('from');
        const to = filters.elements.namedItem('to');
        function syncDates() {
            const custom = range.value === 'custom';
            from.closest('.location-history-dates').hidden = !custom;
            from.disabled = to.disabled = !custom;
            to.min = custom ? from.value : '';
        }
        range.addEventListener('change', () => {
            syncDates();
            if (range.value === 'custom') from.focus();
            else filters.requestSubmit();
        });
        from.addEventListener('input', syncDates);
        filters.addEventListener('change', event => {
            if (event.target !== range) filters.requestSubmit();
        });
        window.addEventListener('pageshow', syncDates);
        syncDates();
    }

    const chart = document.querySelector('[data-location-trend]');
    if (chart) {
        const kg = new Intl.NumberFormat('en-PH', { minimumFractionDigits: 3, maximumFractionDigits: 3 });
        const rows = Array.from(chart.closest('section').querySelectorAll('[data-closing]')).reverse();
        window.renderStockTrend(chart, rows.map(row => ({
            label: row.dataset.tick,
            date: row.querySelector('.balance-date').textContent,
            value: Number(row.dataset.closing),
            formatted: kg.format(Number(row.dataset.closing)) + ' kg'
        })), {
            axisFormat: new Intl.NumberFormat('en-PH', { maximumFractionDigits: 3 }),
            minimumStep: 0.001,
            description: 'Daily closing balance in kilograms',
            daily: true
        });
    }

    document.querySelectorAll('[data-balance-pager]').forEach(section => {
        const rows = Array.from(section.querySelectorAll('[data-balance-row]'));
        const footer = section.querySelector('[data-pages]');
        const info = footer.querySelector('[data-page-info]');
        const numbers = footer.querySelector('[data-page-numbers]');
        const previous = footer.querySelector('[data-previous]');
        const next = footer.querySelector('[data-next]');
        const size = footer.querySelector('[data-page-size]');
        let page = 1;

        function render(focusPage = false) {
            const perPage = Number(size?.value || 10);
            const total = Math.max(1, Math.ceil(rows.length / perPage));
            page = Math.max(1, Math.min(page, total));
            const start = (page - 1) * perPage;
            rows.forEach((row, index) => { row.hidden = index < start || index >= start + perPage; });
            footer.hidden = rows.length <= 10;
            previous.hidden = next.hidden = numbers.hidden = total === 1;
            info.textContent = `Showing ${start + 1} to ${Math.min(start + perPage, rows.length)} of ${rows.length}`;
            previous.disabled = page === 1;
            next.disabled = page === total;
            numbers.replaceChildren();
            const choices = [...new Set([1, page - 1, page, page + 1, total])]
                .filter(number => number >= 1 && number <= total).sort((a, b) => a - b);
            choices.forEach((number, index) => {
                if (index && number > choices[index - 1] + 1) numbers.append('…');
                const button = document.createElement('button');
                button.type = 'button';
                button.className = 'page-button';
                button.textContent = number;
                button.setAttribute('aria-label', 'Page ' + number);
                if (number === page) button.setAttribute('aria-current', 'page');
                button.addEventListener('click', () => { page = number; render(true); });
                numbers.append(button);
            });
            if (focusPage) numbers.querySelector('[aria-current="page"]')?.focus();
        }

        previous.addEventListener('click', () => { page--; render(true); });
        next.addEventListener('click', () => { page++; render(true); });
        size?.addEventListener('change', () => { page = 1; render(); });
        render();
    });
})();
