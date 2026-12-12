(() => {
    const filters = document.getElementById('dashboard-dates');
    const preset = document.getElementById('quickRange');
    const customDates = document.getElementById('customDates');
    if (!filters || !preset || !customDates) return;
    const from = filters.querySelector('input[name="from"]');
    const to = filters.querySelector('input[name="to"]');
    const view = filters.querySelector('button[type="submit"]');
    const viewLabel = view.textContent;
    const error = document.getElementById('dashboard-range-error');

    const url = new URL(window.location.href);
    const appliedPreset = url.searchParams.get('preset');
    if (error.hidden && appliedPreset && Array.from(preset.options).some(option => option.value === appliedPreset)) {
        preset.value = appliedPreset;
    }

    function fillPresetDates() {
        // Use Manila's calendar date, then do calendar arithmetic in UTC.
        const parts = new Intl.DateTimeFormat('en', {
            timeZone: 'Asia/Manila', year: 'numeric', month: 'numeric', day: 'numeric'
        }).formatToParts(new Date());
        const datePart = type => Number(parts.find(part => part.type === type).value);
        const year = datePart('year');
        const month = datePart('month') - 1;
        const day = datePart('day');
        const isoDate = (m, d) => new Date(Date.UTC(year, m, d)).toISOString().slice(0, 10);
        const starts = {
            today: [month, day],
            yesterday: [month, day - 1],
            last7: [month, day - 6],
            month: [month, 1],
            last3months: [month - 2, 1],
            last6months: [month - 5, 1]
        };
        from.value = isoDate(...starts[preset.value]);
        to.value = preset.value === 'yesterday' ? from.value : isoDate(month, day);
    }

    function syncPreset() {
        const isCustom = preset.value === '';
        customDates.hidden = !isCustom;
        from.disabled = false;
        to.disabled = false;
        return isCustom;
    }

    function validateRange() {
        const reversed = !preset.value && from.value && to.value && from.value > to.value;
        error.textContent = reversed ? 'From must be on or before To.' : '';
        error.hidden = !reversed;
        if (reversed) to.setAttribute('aria-invalid', 'true');
        else to.removeAttribute('aria-invalid');
        return !reversed;
    }

    preset.addEventListener('change', () => {
        const isCustom = syncPreset();
        validateRange();
        if (isCustom) from.focus();
        else fillPresetDates();
    });
    [from, to].forEach(input => input.addEventListener('change', validateRange));
    syncPreset();
    // Register the controls before updating the shareable URL.
    if (error.hidden) {
        url.search = new URLSearchParams({ from: filters.dataset.from, to: filters.dataset.to });
        window.history.replaceState(null, '', url);
    }
    filters.addEventListener('submit', event => {
        if (!validateRange()) {
            event.preventDefault();
            to.focus();
            return;
        }
        view.textContent = 'Loading…';
        view.disabled = true;
        filters.setAttribute('aria-busy', 'true');
    });
    filters.addEventListener('formdata', event => {
        if (!preset.value) event.formData.delete('preset');
    });
    window.addEventListener('pageshow', () => {
        syncPreset();
        view.textContent = viewLabel;
        view.disabled = false;
        filters.removeAttribute('aria-busy');
    });

    const paidAtSale = document.getElementById('paidAtSale');
    const cash = parseFloat(paidAtSale.dataset.cash) || 0;
    const gcash = parseFloat(paidAtSale.dataset.gcash) || 0;
    const credit = parseFloat(paidAtSale.dataset.credit) || 0;
    const total = cash + gcash + credit;
    if (total > 0) paidAtSale.textContent = Math.round((cash + gcash) / total * 100) + '%';

    document.querySelectorAll('.metric-comparison').forEach(row => {
        const percentage = row.firstElementChild;
        const change = Number(row.dataset.change);
        const cost = row.dataset.cost === 'true';
        const amountSign = Number(row.dataset.amountSign);
        // The report exposes the rounded change, rather than the raw baseline.
        const isNew = row.dataset.change == null || change * amountSign > 9900;
        row.querySelector('.comparison-period').hidden = isNew;
        const rounded = Math.sign(change) * Math.round(Math.abs(change));
        percentage.textContent = isNew ? 'New' : rounded > 999 ? '+999%+'
            : (rounded > 0 ? '+' : '') + rounded.toLocaleString('en-PH') + '%';
        if (isNew || rounded === 0) return;
        if (cost && rounded < 0) percentage.classList.add('comparison-cost-decrease');
        if (!cost) percentage.classList.add(rounded > 0 ? 'comparison-positive' : 'comparison-negative');
    });

    const chart = document.getElementById('trendChart');
    if (!chart) return;
    const trendNote = chart.parentElement.querySelector('.trend-note');

    const series = Array.from(document.querySelectorAll('#revenue-points tr'), row => ({
        label: row.cells[0].textContent,
        date: row.cells[0].textContent,
        value: Number(row.dataset.revenue),
        formatted: row.cells[1].textContent
    }));
    window.renderDashboardBars(chart, series, {
        axisFormat: new Intl.NumberFormat('en-PH', {
            style: 'currency', currency: 'PHP', notation: 'compact', maximumFractionDigits: 2
        }),
        description: chart.dataset.daily === 'true' ? 'Daily revenue in Philippine pesos' : 'Monthly revenue in Philippine pesos',
        daily: chart.dataset.daily === 'true',
        trendNote
    });
})();
