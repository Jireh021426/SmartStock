(() => {
    const mobile = matchMedia('(max-width: 1099px)');
    const sales = document.querySelector('.dashboard-recent');
    const lowStock = document.querySelector('[data-dashboard-low-stock]');
    const drawer = document.querySelector('.ss-nav-drawer');

    if (document.body.id === 'admin-dashboard') {
        const navigation = document.querySelector('.ss-bottom-nav');
        const labels = { dashboard: 'Home', products: 'Stock', finance: 'Finance' };
        for (const link of navigation.querySelectorAll('a')) {
            const label = labels[link.dataset.destination];
            if (label) link.querySelector('span').textContent = label;
        }
        navigation.querySelector('button').hidden = false;
    }

    if (lowStock && drawer) {
        const health = document.createElement('div');
        health.className = 'ss-drawer-health';
        const title = document.createElement('strong');
        title.textContent = 'Inventory health';
        const count = document.createElement('p');
        const total = Number(lowStock.textContent);
        count.textContent = total === 1 ? '1 low-stock product' : total + ' low-stock products';
        health.append(title, count);
        drawer.parentElement.querySelector('.ss-sidebar').append(health);
    }

    if (!sales) return;
    const link = sales.querySelector('.dashboard-recent-link');
    const list = sales.querySelector('.dashboard-sale-list');
    const status = sales.querySelector('.dashboard-recent-status');

    function saleItem(row) {
        const read = selector => row.querySelector(selector).textContent.trim();
        const customer = read('[data-sale-customer]');
        const item = document.createElement('li');
        const receipt = document.createElement('a');
        receipt.href = new URL(row.querySelector('[data-sale-receipt]').getAttribute('href'), link.href);
        const avatar = document.createElement('span');
        avatar.className = 'dashboard-sale-avatar';
        avatar.setAttribute('aria-hidden', 'true');
        avatar.textContent = customer.split(/\s+/).slice(0, 2).map(word => Array.from(word)[0]).join('').toUpperCase();
        const copy = document.createElement('span');
        const name = document.createElement('strong');
        name.textContent = customer;
        const meta = document.createElement('small');
        meta.textContent = read('[data-sale-reference]') + ' \u00b7 ' + read('[data-sale-time]');
        copy.append(name, meta);
        const total = document.createElement('strong');
        total.textContent = read('[data-sale-total]');
        receipt.append(avatar, copy, total);
        item.append(receipt);
        return item;
    }

    async function loadSales() {
        if (!mobile.matches) return;
        mobile.removeEventListener('change', loadSales);
        status.textContent = 'Loading recent sales…';
        try {
            const response = await fetch(link.href, { cache: 'no-store' });
            if (!response.ok || response.redirected) throw new Error('Sales page unavailable');
            const doc = new DOMParser().parseFromString(await response.text(), 'text/html');
            if (!doc.querySelector('.sales-page')) throw new Error('Sales page unavailable');
            const rows = Array.from(doc.querySelectorAll('[data-recent-sale]')).slice(0, 3);
            list.replaceChildren(...rows.map(saleItem));
            list.hidden = rows.length === 0;
            status.hidden = rows.length > 0;
            status.textContent = rows.length ? '' : 'No sales recorded yet.';
        } catch {
            status.textContent = 'Recent sales are unavailable. Use View all to open Sales.';
        }
    }
    mobile.addEventListener('change', loadSales);
    loadSales();
})();
