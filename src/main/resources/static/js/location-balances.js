(() => {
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
        range.addEventListener('change', syncDates);
        from.addEventListener('input', syncDates);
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
            axisFormat: new Intl.NumberFormat('en-PH', { maximumFractionDigits: 3, notation: 'compact' }),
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
        const showEmpty = section.querySelector('[data-show-empty]');
        const emptyMessage = section.querySelector('[data-empty-message]');
        let page = 1;

        function render(focusPage = false) {
            const visible = rows.filter(row => row.dataset.empty !== 'true' || showEmpty?.checked);
            const perPage = Number(size?.value || 10);
            const total = Math.max(1, Math.ceil(visible.length / perPage));
            page = Math.max(1, Math.min(page, total));
            const start = (page - 1) * perPage;
            rows.forEach(row => { row.hidden = true; });
            visible.slice(start, start + perPage).forEach(row => { row.hidden = false; });
            footer.hidden = visible.length === 0;
            if (emptyMessage) emptyMessage.hidden = visible.length !== 0;
            info.textContent = `Showing ${start + 1} to ${Math.min(start + perPage, visible.length)} of ${visible.length}`;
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
        [size, showEmpty].forEach(control => control?.addEventListener('change', () => { page = 1; render(); }));
        render();
    });
})();
