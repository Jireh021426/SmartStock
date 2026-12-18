(() => {
    const mobile = matchMedia('(max-width: 1099px)');
    const cards = [...document.querySelectorAll('.stock-item')];
    const search = document.querySelector('#stock-search');
    const filters = document.querySelector('.stock-filters');
    const history = document.querySelector('.stock-history');
    const locations = document.querySelector('#stock-locations');

    function filterProducts() {
        const filter = filters.querySelector('[aria-pressed=true]').dataset.filter;
        const query = search.value.trim().toLowerCase();
        let count = 0;
        for (const card of cards) {
            const { product, sku, category, low } = card.dataset;
            const matches = filter === 'all' || category === filter || (filter === 'low' && low === 'true');
            card.hidden = !matches || ![product, sku].some(value => value.toLowerCase().includes(query));
            if (!card.hidden) count++;
        }
        document.querySelector('#stock-count').textContent = count ? 'Showing ' + count + ' of ' + cards.length : 'No matching products';
    }
    search.addEventListener('input', filterProducts);
    filters.addEventListener('click', event => {
        if (!event.target.matches('button')) return;
        for (const button of filters.children) button.setAttribute('aria-pressed', button === event.target);
        filterProducts();
    });

    function element(tag, text) {
        const node = document.createElement(tag);
        node.textContent = text;
        return node;
    }

    // Read only the views linked for this role. Keep returned markup out of the live page.
    async function readPage(link, selector) {
        const response = await fetch(link.href, { cache: 'no-store', redirect: 'error' });
        if (!response.ok) throw Error('Request failed');
        const page = new DOMParser().parseFromString(await response.text(), 'text/html');
        const content = page.querySelector(selector);
        if (!content) throw Error('Unexpected view');
        return content;
    }

    async function loadLocations() {
        const list = document.querySelector('#location-cards');
        list.textContent = 'Loading balances...';
        try {
            const page = await readPage(locations, '.locations-page');
            const byProduct = new Map();
            const names = new Map();
            for (const card of cards) {
                const name = card.dataset.product;
                names.set(name, (names.get(name) || 0) + 1);
            }
            list.replaceChildren();
            for (const location of page.querySelectorAll('.location-stock')) {
                const name = location.querySelector('h2').textContent.trim();
                const total = location.querySelector('.location-total dd').textContent.trim();
                const balances = location.querySelectorAll('.location-product-balances > div:not([hidden])');
                const legacy = location.classList.contains('location-stock-legacy');
                const label = legacy ? name + ' (unverified)' : name;
                const tile = document.createElement('div');
                tile.append(element('strong', label), element('b', total),
                    element('small', balances.length + (balances.length === 1 ? ' product' : ' products')));
                list.append(tile);
                for (const row of balances) {
                    const product = row.querySelector('dt').textContent.trim();
                    if (!byProduct.has(product)) byProduct.set(product, []);
                    byProduct.get(product).push(label + ' ' + row.querySelector('dd').textContent.trim());
                }
            }
            if (!list.children.length) list.textContent = 'No active locations.';
            for (const card of cards) {
                const name = card.dataset.product;
                card.querySelector('.product-locations').textContent = names.get(name) > 1
                    ? 'Shared product name — check locations'
                    : byProduct.get(name)?.join(' · ') || 'No location balance';
            }
        } catch {
            list.textContent = 'Balances unavailable. Open View all to check locations.';
        }
    }

    history?.addEventListener('toggle', async () => {
        if (!history.open) return;
        const list = document.querySelector('#stock-transactions');
        list.textContent = 'Loading transactions...';
        try {
            const page = await readPage(history.querySelector('a'), '.inventory-history');
            list.replaceChildren();
            for (const transaction of [...page.querySelectorAll('.history-transaction')].slice(0, 5)) {
                const header = transaction.querySelector('summary');
                const weight = header.querySelectorAll('.ss-list-number')[1].textContent.trim();
                const entry = document.createElement('details');
                const title = element('summary', header.querySelector('.ss-movement-pill').textContent.trim() + ' · ' + weight + ' kg');
                const fields = [...header.children].slice(2, -1);
                const source = fields.slice(0, fields.findIndex(field => field.classList.contains('ss-list-number')))
                    .map(field => field.textContent.trim()).filter(Boolean);
                entry.append(title, element('p', [header.querySelector('.history-date').textContent, ...source].join(' · ')));
                for (const row of transaction.querySelectorAll('tbody tr')) {
                    entry.append(element('p', row.querySelector('strong').textContent + ' · ' +
                        row.querySelector('.ss-list-number').textContent.trim() + ' kg'));
                }
                list.append(entry);
            }
            if (!list.children.length) list.textContent = 'No stock movements recorded.';
        } catch {
            list.textContent = 'History unavailable. Open all transactions to retry.';
        }
    });

    async function loadBell() {
        const bell = document.querySelector('.ss-nav-alert');
        try {
            const count = await readPage(bell, '.nt-count');
            const unread = parseInt(count.textContent, 10);
            if (unread > 0) {
                const badge = element('span', unread);
                badge.hidden = true;
                bell.append(badge);
                bell.setAttribute('aria-label', 'Notifications, ' + unread + ' unread');
            }
        } catch {
            // The notification link still opens the complete inbox.
        }
    }

    function initialize() {
        if (!mobile.matches) return;
        mobile.removeEventListener('change', initialize);
        const nav = document.querySelector('.ss-bottom-nav');
        const routes = ['dashboard', 'products', 'sales', 'finance'];
        const labels = ['Home', 'Stock', 'Sales', 'Finance'];
        const menu = nav.querySelector('button');
        nav.querySelectorAll('a').forEach(link => link.remove());
        for (const key of routes) {
            const authorized = document.querySelector('.ss-sidebar a[data-destination="' + key + '"]');
            if (!authorized) continue;
            const link = authorized.cloneNode(true);
            link.querySelector('span').textContent = labels[routes.indexOf(key)];
            link.removeAttribute('aria-label');
            if (key === 'products') {
                link.classList.add('active');
                link.setAttribute('aria-current', 'page');
            }
            nav.insertBefore(link, menu);
        }
        menu.hidden = false;
        menu.classList.remove('active');
        filterProducts();
        loadBell();
        if (locations) loadLocations();
    }
    mobile.addEventListener('change', initialize);
    initialize();
})();
