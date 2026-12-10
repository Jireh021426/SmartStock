window.renderStockTrend = function (chart, series, { axisFormat, description, daily, trendNote, minimumStep = 0 }) {
    if (!series.length) return;

    const minimum = Math.min(0, ...series.map(point => point.value));
    const maximum = Math.max(0, ...series.map(point => point.value));
    const roughStep = (maximum - minimum) / 4 || 1;
    if (!Number.isFinite(roughStep)) return;

    const magnitude = 10 ** Math.floor(Math.log10(roughStep));
    const tickFactors = minimumStep ? [1, 2, 5, 10] : [1, 2, 2.5, 5, 10];
    const step = Math.max(minimumStep, tickFactors.find(factor => factor * magnitude >= roughStep) * magnitude);
    const bottom = Math.floor(minimum / step);
    const top = Math.ceil(maximum / step) || (minimum === 0 ? 1 : 0);
    const layout = { left: 66, right: 33, top: 14, bottom: 30 };
    const incompleteMonth = Number(chart.dataset.incompleteMonth ?? -1);
    let lastWidth = 0;

    function render() {
        const width = Math.round(chart.clientWidth);
        const height = chart.clientHeight;
        if (width <= layout.left + layout.right || width === lastWidth) return;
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
        if (trendNote) trendNote.hidden = !hasDashedSegment;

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
        const tickStep = Math.max(points.length === 10 && daily ? 3 : 2,
            Math.ceil(60 * lastIndex / plotWidth));
        const peak = points.reduce((highest, point) => point.value > highest.value ? point : highest);
        chart.innerHTML = `<svg viewBox="0 0 ${width} ${height}" role="img" aria-label="${description}">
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
            <circle class="dot" cx="${peak.x}" cy="${peak.y}" r="4"/>
            <text class="trend-peak-label" x="${Math.min(width - 36, Math.max(36, peak.x))}" y="${Math.max(11, peak.y - 9)}" text-anchor="middle"></text>
            ${points.map((point, index) => (lastIndex - index) % tickStep === 0
                ? `<text class="month-label" data-index="${index}" x="${point.x}" y="${height - 8}" text-anchor="middle"></text>` : '').join('')}
            <g class="trend-hover" hidden>
                <circle class="dot" r="4"/>
                <rect width="176" height="25" rx="5"/>
                <text text-anchor="middle"></text>
            </g>
            <rect class="trend-hit-area" x="${layout.left - 10}" y="0" width="${plotWidth + 20}" height="${height - 20}"/>
        </svg>`;
        chart.querySelector('.trend-peak-label').textContent = axisFormat.format(peak.value);
        const hover = chart.querySelector('.trend-hover');
        const hitArea = chart.querySelector('.trend-hit-area');
        const svg = chart.querySelector('svg');
        hitArea.addEventListener('pointermove', showPoint);
        hitArea.addEventListener('pointerdown', showPoint);
        hitArea.addEventListener('pointerleave', event => {
            if (event.pointerType !== 'touch') hover.setAttribute('hidden', '');
        });
        function showPoint(event) {
            const x = event.clientX - svg.getBoundingClientRect().left;
            const point = points.reduce((nearest, item) =>
                Math.abs(item.x - x) < Math.abs(nearest.x - x) ? item : nearest);
            const left = Math.max(0, Math.min(width - 176, point.x - 88));
            const top = point.y >= 36 ? point.y - 34 : point.y + 10;
            const dot = hover.querySelector('circle');
            dot.setAttribute('cx', point.x);
            dot.setAttribute('cy', point.y);
            hover.querySelector('rect').setAttribute('transform', `translate(${left} ${top})`);
            const tooltip = hover.querySelector('text');
            tooltip.setAttribute('x', left + 88);
            tooltip.setAttribute('y', top + 17);
            tooltip.textContent = point.date + ' · ' + point.formatted;
            hover.removeAttribute('hidden');
        }
        chart.querySelectorAll('.month-label').forEach(label => {
            label.textContent = points[Number(label.dataset.index)].label;
        });
    }

    render();
    new ResizeObserver(render).observe(chart);
};
