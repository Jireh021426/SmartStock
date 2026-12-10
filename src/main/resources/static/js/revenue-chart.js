(() => {
    const filters = document.getElementById('dashboard-dates');
    const preset = filters.querySelector('select[name="preset"]');
    const from = filters.querySelector('input[name="from"]');
    const to = filters.querySelector('input[name="to"]');
    const view = filters.querySelector('button[type="submit"]');
    const viewLabel = view.textContent;
    const error = document.getElementById('dashboard-range-error');

    // Keep bookmarked ranges fixed even when a relative preset was used.
    if (error.hidden) {
        const url = new URL(window.location.href);
        const appliedPreset = url.searchParams.get('preset');
        if (appliedPreset && Array.from(preset.options).some(option => option.value === appliedPreset)) {
            preset.value = appliedPreset;
        }
        url.search = new URLSearchParams({ from: filters.dataset.from, to: filters.dataset.to });
        window.history.replaceState(null, '', url);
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
        const custom = preset.value === '';
        [from, to].forEach(input => {
            input.closest('label').hidden = !custom;
            input.disabled = false;
        });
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
        syncPreset();
        validateRange();
        if (preset.value) fillPresetDates();
        else from.focus();
    });
    [from, to].forEach(input => input.addEventListener('change', validateRange));
    syncPreset();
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

    const chart = document.getElementById('trendChart');
    if (!chart) return;
    const trendNote = chart.parentElement.querySelector('.trend-note');

    const series = Array.from(document.querySelectorAll('#revenue-points tr'), row => ({
        label: row.cells[0].textContent,
        name: row.dataset.pointName || row.cells[0].textContent,
        value: Number(row.dataset.revenue),
        formatted: row.cells[1].textContent
    }));
    if (!series.length) return;

    const axisFormat = new Intl.NumberFormat('en-PH', {
        style: 'currency', currency: 'PHP', notation: 'compact', maximumFractionDigits: 2
    });
    const minimum = Math.min(0, ...series.map(point => point.value));
    const maximum = Math.max(0, ...series.map(point => point.value));
    const roughStep = (maximum - minimum) / 4;
    if (!Number.isFinite(roughStep) || roughStep === 0) return;

    const magnitude = 10 ** Math.floor(Math.log10(roughStep));
    const step = [1, 2, 2.5, 5, 10].find(factor => factor * magnitude >= roughStep) * magnitude;
    const bottom = Math.floor(minimum / step);
    const top = Math.ceil(maximum / step);
    const layout = { left: 66, right: 33, top: 14, bottom: 30 };
    const incompleteMonth = Number(chart.dataset.incompleteMonth ?? -1);
    const daily = chart.dataset.daily === 'true';
    let lastWidth = 0;

    function render() {
        const width = Math.round(chart.clientWidth);
        const height = chart.clientHeight;
        if (!width || width === lastWidth) return;
        lastWidth = width;
        const plotWidth = width - layout.left - layout.right;
        const plotHeight = height - layout.top - layout.bottom;
        const y = value => layout.top + plotHeight * (top - value / step) / (top - bottom);
        const points = series.map((point, index) => ({
            ...point,
            x: layout.left + plotWidth * (series.length === 1 ? .5 : index / (series.length - 1)),
            y: y(point.value)
        }));

        const secants = points.slice(1).map((point, index) =>
            (point.y - points[index].y) / (point.x - points[index].x));
        const tangent = index => {
            const left = secants[index - 1];
            const right = secants[index];
            if (left === undefined || right === undefined) return left ?? right;
            if (left * right <= 0) return 0;
            // Bound both control points so each cubic stays monotone between samples.
            return Math.sign(left) * Math.min(
                Math.abs(2 * left * right / (left + right)),
                1.5 * Math.min(Math.abs(left), Math.abs(right))
            );
        };
        const segments = points.slice(1).map((point, index) => {
            const previous = points[index];
            const third = (point.x - previous.x) / 3;
            return `C${previous.x + third} ${previous.y + tangent(index) * third} ${point.x - third} ${point.y - tangent(index + 1) * third} ${point.x} ${point.y}`;
        });
        const path = `M${points[0].x} ${points[0].y} ${segments.join(' ')}`;
        const dashIndex = incompleteMonth === 0 ? 0 : incompleteMonth - 1;
        const hasDashedSegment = dashIndex >= 0 && dashIndex < segments.length;
        const strokes = hasDashedSegment
            ? segments.map((segment, index) => `<path class="line${index === dashIndex ? ' line--incomplete' : ''}"
                d="M${points[index].x} ${points[index].y} ${segment}"/>`).join('')
            : `<path class="line" d="${path}"/>`;
        trendNote.hidden = !hasDashedSegment;

        let grid = '';
        for (let tick = bottom; tick <= top; tick++) {
            const row = y(tick * step);
            grid += `<line class="grid" x1="${layout.left}" y1="${row}" x2="${width - layout.right}" y2="${row}"/>
                <text x="${layout.left - 9}" y="${row + 4}" text-anchor="end">${axisFormat.format(tick * step)}</text>`;
        }

        const last = points[points.length - 1];
        const baseline = y(0);
        const area = `${path} L${last.x} ${baseline} L${points[0].x} ${baseline} Z`;
        const lastIndex = points.length - 1;
        const tickStep = daily ? (points.length <= 14 ? 2 : 5)
            : Math.max(1, Math.ceil(lastIndex / Math.max(1, Math.floor(plotWidth / 78))));
        chart.innerHTML = `<svg viewBox="0 0 ${width} ${height}" role="img" aria-label="${daily ? 'Daily' : 'Monthly'} revenue in Philippine pesos">
            <defs>
                <linearGradient id="trendStroke" gradientUnits="userSpaceOnUse" x1="${layout.left}" x2="${width - layout.right}">
                    <stop offset="0%" class="trend-stop-start"/>
                    <stop offset="100%" class="trend-stop-end"/>
                </linearGradient>
                <linearGradient id="trendFill" x2="0%" y2="100%">
                    <stop offset="0%" class="trend-stop-end" stop-opacity=".12"/>
                    <stop offset="100%" class="trend-stop-start" stop-opacity=".025"/>
                </linearGradient>
            </defs>
            ${grid}
            <path d="${area}" fill="url(#trendFill)"/>
            ${strokes}
            ${points.map((point, index) => {
                const label = index % tickStep === 0 || index === lastIndex;
                const marker = index === points.length - 1 ? 'dot' : 'trend-hit-area';
                const incomplete = index === incompleteMonth ? ' month--incomplete' : '';
                return `<circle class="${marker}${incomplete}" cx="${point.x}" cy="${point.y}" r="${marker === 'dot' ? 4 : 9}"><title></title></circle>
                    ${label ? `<text class="month-label" data-index="${index}" x="${point.x}" y="${height - 8}" text-anchor="middle"></text>` : ''}`;
            }).join('')}
        </svg>`;
        chart.querySelectorAll('circle title').forEach((title, index) => {
            const point = points[index];
            title.textContent = point.name + ': ' + point.formatted + (index === incompleteMonth ? ' (incomplete month)' : '');
        });
        chart.querySelectorAll('.month-label').forEach(label => {
            label.textContent = points[Number(label.dataset.index)].label;
        });
    }

    render();
    new ResizeObserver(render).observe(chart);
})();
