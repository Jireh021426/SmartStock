(() => {
    const filters = document.getElementById('dashboard-dates');
    const { preset, revenueFrom, revenueTo } = filters.elements;
    const view = filters.querySelector('button[type="submit"]');
    const viewLabel = view.textContent;
    [revenueFrom, revenueTo].forEach(input => input.addEventListener('change', () => {
        preset.value = '';
    }));
    filters.addEventListener('submit', () => {
        const { date } = filters.elements;
        if (date.value !== date.defaultValue) filters.action = filters.action.split('#')[0];
        view.textContent = 'Loading…';
        view.disabled = true;
        filters.setAttribute('aria-busy', 'true');
    });
    window.addEventListener('pageshow', () => {
        view.textContent = viewLabel;
        view.disabled = false;
        filters.removeAttribute('aria-busy');
    });
    if (filters.dataset.customRange === 'false') {
        filters.addEventListener('formdata', event => {
            const { date, revenueFrom, revenueTo } = filters.elements;
            if (date.value !== date.defaultValue
                && revenueFrom.value === revenueFrom.defaultValue && revenueTo.value === revenueTo.defaultValue) {
                event.formData.delete('revenueFrom');
                event.formData.delete('revenueTo');
            }
        });
    }

    const chart = document.getElementById('trendChart');
    if (!chart) return;

    const months = Array.from(document.querySelectorAll('#revenue-months tr'), row => ({
        label: row.cells[0].textContent,
        name: row.dataset.monthName || row.cells[0].textContent,
        value: Number(row.dataset.revenue),
        formatted: row.cells[1].textContent
    }));
    if (!months.length) return;

    const axisFormat = new Intl.NumberFormat('en-PH', {
        style: 'currency', currency: 'PHP', notation: 'compact', maximumFractionDigits: 2
    });
    const minimum = Math.min(0, ...months.map(month => month.value));
    const maximum = Math.max(0, ...months.map(month => month.value));
    const roughStep = (maximum - minimum) / 4;
    if (!Number.isFinite(roughStep) || roughStep === 0) return;

    const magnitude = 10 ** Math.floor(Math.log10(roughStep));
    const step = [1, 2, 2.5, 5, 10].find(factor => factor * magnitude >= roughStep) * magnitude;
    const bottom = Math.floor(minimum / step);
    const top = Math.ceil(maximum / step);
    const layout = { left: 66, right: 33, top: 14, bottom: 30 };
    const incompleteMonth = Number(chart.dataset.incompleteMonth ?? -1);
    let lastWidth = 0;

    function render() {
        const width = Math.round(chart.clientWidth);
        const height = chart.clientHeight;
        if (!width || width === lastWidth) return;
        lastWidth = width;
        const plotWidth = width - layout.left - layout.right;
        const plotHeight = height - layout.top - layout.bottom;
        const y = value => layout.top + plotHeight * (top - value / step) / (top - bottom);
        const points = months.map((month, index) => ({
            ...month,
            x: layout.left + plotWidth * (months.length === 1 ? .5 : index / (months.length - 1)),
            y: y(month.value)
        }));

        const segments = points.slice(1).map((point, index) => {
            const previous = points[index];
            const midpoint = (point.x + previous.x) / 2;
            return `C${midpoint} ${previous.y} ${midpoint} ${point.y} ${point.x} ${point.y}`;
        });
        const path = `M${points[0].x} ${points[0].y} ${segments.join(' ')}`;
        const dashIndex = incompleteMonth === 0 ? 0 : incompleteMonth - 1;
        const strokes = dashIndex < 0 || dashIndex >= segments.length
            ? `<path class="line" d="${path}"/>`
            : segments.map((segment, index) => `<path class="line${index === dashIndex ? ' line--incomplete' : ''}"
                d="M${points[index].x} ${points[index].y} ${segment}"/>`).join('');

        let grid = '';
        for (let tick = bottom; tick <= top; tick++) {
            const row = y(tick * step);
            grid += `<line class="grid" x1="${layout.left}" y1="${row}" x2="${width - layout.right}" y2="${row}"/>
                <text x="${layout.left - 9}" y="${row + 4}" text-anchor="end">${axisFormat.format(tick * step)}</text>`;
        }

        const last = points[points.length - 1];
        const baseline = y(0);
        const area = `${path} L${last.x} ${baseline} L${points[0].x} ${baseline} Z`;
        const labelInterval = Math.max(1, Math.ceil((points.length - 1) / Math.max(1, Math.floor(plotWidth / 78))));
        chart.innerHTML = `<svg viewBox="0 0 ${width} ${height}" role="img" aria-label="Revenue by month in Philippine pesos">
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
                const label = index === points.length - 1 || index % labelInterval === 0
                    && index + labelInterval <= points.length - 1;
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
