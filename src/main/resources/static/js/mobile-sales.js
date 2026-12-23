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
                const total = document.createElement('strong');
                const amount = page.querySelector('.ios-wallet')?.dataset.sales;
                total.textContent = '\u20b1' + amount;
                caption.textContent = 'Total sales';
                const payments = page.querySelector('.dashboard-breakdown dl');
                if (amount && payments) {
                    const currency = new Intl.NumberFormat('en-PH',{style:'currency',currency:'PHP'});
                    const values = payments.querySelector('#paidAtSale').dataset;
                    ['cash','gcash','credit'].forEach((key,index) => {
                        payments.children[index].querySelector('dd').textContent = currency.format(Number(values[key]));
                    });
                    const breakdown = payments.parentElement.cloneNode(true);
                    const paid = breakdown.querySelector('#paidAtSale');
                    const cash = Number(paid.dataset.cash) + Number(paid.dataset.gcash);
                    const sales = cash + Number(paid.dataset.credit);
                    paid.textContent = sales ? new Intl.NumberFormat('en-PH',{style:'percent',maximumFractionDigits:1}).format(cash / sales) : '\u2014';
                    const products = document.createElement('section');
                    products.className = 'panel phone-products';
                    const heading = document.createElement('h3');
                    heading.textContent = 'Sales by product';
                    products.append(heading);
                    for (const row of charts.querySelectorAll('#productChartRows tr')) {
                        const item = document.createElement('div');
                        const value = document.createElement('strong');
                        value.textContent = row.cells[1].textContent;
                        item.append(row.cells[0].textContent,value);
                        products.append(item);
                    }
                    if (products.children.length === 1) products.append('No sales in this range.');
                    document.querySelector('.sales-page').prepend(products,breakdown);
                    payments.lastElementChild.remove();
                    payments.className = 'payment-summary';
                    ['Cash','GCash','Utang'].forEach((label,index) => {
                        payments.children[index].querySelector('dt').textContent = label;
                    });
                    hero.append(caption,total,payments);
                    document.querySelector('.sales-page').prepend(hero);
                    container.before(nav);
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
