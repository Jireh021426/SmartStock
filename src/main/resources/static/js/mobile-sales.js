(() => {
    const mobile = matchMedia('(max-width: 1099px)');
    const link = document.querySelector('#sales-report-link');
    const container = document.querySelector('.mobile-comparisons');

    // Keep the dashboard's period, breakdown tables and chart calculations together.
    async function loadComparisons() {
        if (!mobile.matches) return;
        mobile.removeEventListener('change', loadComparisons);
        try {
            const url = new URL(link.href);
            const phone = matchMedia('(max-width:767px)').matches;
            const range = new URLSearchParams(location.search).get('range') === 'today' ? 'today' : 'month';
            if (phone) url.searchParams.set('preset',range);
            const response = await fetch(url);
            if (!response.ok || response.redirected) return;
            const page = new DOMParser().parseFromString(await response.text(), 'text/html');
            const charts = page.querySelector('#sales-comparisons');
            const period = page.querySelector('.dashboard-period');
            if (!charts || !period) return;
            const caption = document.createElement('strong');
            caption.textContent = period.textContent;
            if (phone) {
                const nav = document.createElement('nav');
                nav.className = 'phone-period';
                for (const key of ['today','month']) {
                    const a = document.createElement('a');
                    a.href = '?range=' + key;
                    a.textContent = key === 'today' ? 'Today' : 'This month';
                    if (key === range) a.className = 'selected';
                    nav.append(a);
                }
                const hero = document.createElement('section');
                hero.className = 'phone-revenue';
                const total = page.querySelector('.ios-wallet strong');
                const payments = page.querySelector('.dashboard-breakdown dl');
                if (total && payments) {
                    payments.lastElementChild.remove();
                    hero.append(caption,total,payments);
                    document.querySelector('.sales-page').prepend(nav,hero);
                }
                container.append(charts,page.querySelector('#revenue-trend'));
                await import('./trend-chart.js?v=2');
                const chart = document.querySelector('#trendChart');
                if (chart) window.renderStockTrend(chart,
                    Array.from(container.querySelectorAll('#revenue-points tr'), row => ({
                        label:row.cells[0].textContent, date:row.cells[0].textContent,
                        value:Number(row.dataset.revenue), formatted:row.cells[1].textContent
                    })), {axisFormat:new Intl.NumberFormat('en-PH',{notation:'compact'}),
                        description:'Daily revenue in pesos',daily:true,trendNote:container.querySelector('.trend-note')});
            } else container.append(caption, charts);
            await import('./dashboard-charts-reference.js?v=1');
        } catch {
            // The authorized report link and any loaded tables remain available.
        }
    }
    mobile.addEventListener('change', loadComparisons);
    loadComparisons();
})();
