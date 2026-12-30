/* Keep the same authorized navigation in the sidebar and mobile dialog. */
const shell = document.querySelector('.ss-shell');
const sidebar = shell.querySelector('.ss-sidebar');
const drawer = shell.querySelector('.ss-nav-drawer');
const toggle = shell.querySelector('.ss-menu-toggle');
const closeDrawer = shell.querySelector('.ss-drawer-close');
const mobile = window.matchMedia('(max-width: 1099px)');
const bottomNav = shell.querySelector('.ss-bottom-nav');
const more = bottomNav.querySelector('button');
const sidebarToggle = shell.querySelector('.ss-sidebar-toggle');
let drawerTrigger;

const profile = shell.querySelector('.topbar-profile');
if (profile) {
    document.addEventListener('click', event => {
        if (profile.open && !profile.contains(event.target)) profile.open = false;
    });
    document.addEventListener('keydown', event => {
        if (event.key !== 'Escape' || !profile.open) return;
        profile.open = false;
        profile.querySelector('summary').focus();
    });
}

const links = Array.from(sidebar.querySelectorAll('nav a'));
const currentPath = window.location.pathname.replace(/\/$/, '');
const active = links
    .filter(link => {
        const path = new URL(link.href).pathname;
        return currentPath === path || currentPath.startsWith(path + '/');
    })
    .sort((first, second) => second.pathname.length - first.pathname.length)[0];
const dashboard = links.find(link => link.pathname === currentPath + '/dashboard');
const current = active || dashboard;

if (current) {
    current.classList.add('active');
    current.setAttribute('aria-current', 'page');
}
const groups = Array.from(sidebar.querySelectorAll('.ss-nav-group'));
groups.forEach(group => {
    group.open = group.contains(current) || (!current && group === groups[0]);
});

const destinations = {
    dashboard: ['grid', 'Overview'], 'sales/new': ['cart', 'New Sale'],
    sales: ['receipt', 'Sales'], customers: ['users', 'Utang'],
    remittances: ['wallet', 'Remit'], audits: ['clipboard', 'Count'],
    'daily-closing': ['clock', 'Closing'], inventory: ['clock', 'History'],
    'inventory/stock-in': ['truck', 'Stock In'],
    'inventory/distribution': ['swap', 'Distribution'],
    'inventory/remaining': ['box', 'Remaining'],
    'inventory/new': ['truck', 'Stock In/Out'], transfers: ['swap', 'Transfers'],
    products: ['box', 'Inventory'], finance: ['peso', 'Reports'],
    locations: ['pin'], 'inventory-loss': ['clipboard'], 'historical-reconciliation': ['clock'],
    'independent-stalls': ['pin'], 'supplier-payables': ['wallet'], 'stock-lots': ['box'],
    suppliers: ['truck'], employees: ['users'], notifications: ['bell']
};
const priority = {
    management: ['dashboard', 'products', 'sales', 'finance'],
    cashier: ['sales/new', 'sales', 'customers', 'remittances'],
    audit: ['audits', 'daily-closing', 'remittances', 'inventory'],
    inventory: ['inventory/new', 'transfers', 'products', 'inventory']
};
// Resolve route keys from the already authorized links, including context paths.
const authorized = new Map();
links.forEach(link => {
    const key = Object.keys(destinations).find(path => link.pathname.endsWith('/' + path));
    if (!key) return;
    authorized.set(key, link);
    link.dataset.destination = key;
    const label = link.textContent.trim();
    link.setAttribute('aria-label', label);
    link.title = label;
    if (!link.querySelector('svg')) {
        const icon = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
        const use = document.createElementNS(icon.namespaceURI, 'use');
        icon.setAttribute('class', 'ss-nav-icon');
        icon.setAttribute('aria-hidden', 'true');
        use.setAttribute('href', '#i-' + destinations[key][0]);
        icon.append(use);
        link.prepend(icon);
    }
});
const tabbed = document.body.matches('.dashboard-screen, #stock-catalog, .mobile-workspace');
const shortcuts = (tabbed ? priority.management : priority[shell.dataset.workspace] || [])
    .filter(key => authorized.has(key));
const tabLabels = {dashboard: 'Home', products: 'Stock', sales: 'Sales', finance: 'Finance'};
shortcuts.forEach(key => {
    const link = authorized.get(key);
    const shortcut = link.cloneNode(true);
    shortcut.querySelector('span').textContent = tabbed ? tabLabels[key] : destinations[key][1];
    shortcut.removeAttribute('aria-label');
    bottomNav.insertBefore(shortcut, more);
});
more.hidden = !tabbed && shortcuts.length === 4;
more.classList.toggle('active', Boolean(current && !shortcuts.some(key => authorized.get(key) === current)));
bottomNav.hidden = false;
shell.classList.add('ss-nav-ready');
const title = document.title.split('|').map(part => part.trim()).find(part => part !== 'SmartStock');
shell.querySelector('.ss-current-page').textContent = title || 'SmartStock';
const notification = shell.querySelector('.ss-nav-alert');
if (current && current.pathname === notification.pathname) notification.setAttribute('aria-current', 'page');

function openDrawer(event) {
    drawerTrigger = event.currentTarget;
    drawer.append(sidebar);
    const activeLink = sidebar.querySelector('[aria-current]');
    if (activeLink) activeLink.closest('.ss-nav-group')?.setAttribute('open', '');
    drawer.showModal();
    toggle.setAttribute('aria-expanded', 'true');
    more.setAttribute('aria-expanded', 'true');
    closeDrawer.focus();
}
toggle.addEventListener('click', openDrawer);
more.addEventListener('click', openDrawer);
links.forEach(link => link.addEventListener('click', () => {
    if (drawer.open) drawer.close();
}));

closeDrawer.addEventListener('click', () => drawer.close());
drawer.addEventListener('click', event => {
    if (event.target !== drawer) return;
    const bounds = drawer.getBoundingClientRect();
    if (event.clientX >= bounds.right || event.clientX < bounds.left) drawer.close();
});
drawer.addEventListener('close', () => {
    drawer.before(sidebar);
    toggle.setAttribute('aria-expanded', 'false');
    more.setAttribute('aria-expanded', 'false');
    if (mobile.matches) drawerTrigger?.focus();
});

let openGroups = groups.map(group => group.open);
function collapseSidebar(collapsed) {
    const enabled = collapsed && !mobile.matches;
    document.body.classList.toggle('ss-sidebar-collapsed', enabled);
    sidebarToggle.setAttribute('aria-expanded', String(!enabled));
    sidebarToggle.setAttribute('aria-label', enabled ? 'Expand sidebar' : 'Collapse sidebar');
    groups.forEach((group, index) => { group.open = enabled || openGroups[index]; });
    if (!mobile.matches && current) {
        const nav = sidebar.querySelector('nav');
        const bounds = nav.getBoundingClientRect();
        const link = current.getBoundingClientRect();
        if (link.bottom > bounds.bottom) nav.scrollTop += link.bottom - bounds.bottom;
        else if (link.top < bounds.top) nav.scrollTop -= bounds.top - link.top;
    }
}
let collapsed = false;
try { collapsed = localStorage.getItem('ss.sidebar.collapsed') === 'true'; } catch {}
collapseSidebar(collapsed);
sidebarToggle.hidden = false;
sidebarToggle.addEventListener('click', () => {
    if (!collapsed) openGroups = groups.map(group => group.open);
    collapsed = !collapsed;
    collapseSidebar(collapsed);
    try { localStorage.setItem('ss.sidebar.collapsed', String(collapsed)); } catch {}
});
mobile.addEventListener('change', () => {
    if (!mobile.matches && drawer.open) drawer.close();
    if (!document.body.classList.contains('ss-sidebar-collapsed')) {
        openGroups = groups.map(group => group.open);
    }
    collapseSidebar(collapsed);
});

// Existing table wrappers retain their behavior. Give bare tables their own scroll area.
document.querySelectorAll('main table').forEach(table => {
    if (table.hasAttribute('data-record-cards')) {
        const header = table.tHead?.rows[0];
        const cells = Array.from(header?.cells || []);
        const records = Array.from(table.tBodies).flatMap(body => Array.from(body.rows));
        const simple = cells.length > 1 && table.tHead.rows.length === 1 && !table.tFoot
            && cells.every(cell => cell.colSpan === 1 && cell.rowSpan === 1)
            && records.every(row => row.cells.length === 1 || (row.cells.length === cells.length
                && Array.from(row.cells).every(cell => cell.colSpan === 1 && cell.rowSpan === 1)));
        if (simple) {
            table.classList.add('ss-record-table');
            table.setAttribute('role', 'table');
            table.querySelectorAll('thead, tbody').forEach(group => group.setAttribute('role', 'rowgroup'));
            Array.from(table.rows).forEach(row => row.setAttribute('role', 'row'));
            cells.forEach(cell => cell.setAttribute('role', 'columnheader'));
            records.forEach(row => Array.from(row.cells).forEach((cell, index) => {
                cell.setAttribute('role', cell.tagName === 'TH' ? 'rowheader' : 'cell');
                if (row.cells.length === cells.length) cell.dataset.recordLabel = cells[index].textContent.trim();
            }));
        }
    }
    if (table.closest('#revenue-trend')) return;
    for (let parent = table.parentElement; parent && parent.tagName !== 'MAIN'; parent = parent.parentElement) {
        if (/^(auto|scroll)$/.test(getComputedStyle(parent).overflowX)) return;
    }

    const wrapper = document.createElement('div');
    wrapper.className = 'ss-table-scroll';
    if (!table.classList.contains('ss-record-table')) {
        wrapper.tabIndex = 0;
        wrapper.setAttribute('role', 'region');
        wrapper.setAttribute('aria-label', table.caption?.textContent.trim() || 'Scrollable table');
    }
    table.before(wrapper);
    wrapper.append(table);
});

// Use the inbox's server-calculated count, including its role and resolution filters.
async function showUnread() {
    if (mobile.matches && !tabbed) return;
    mobile.removeEventListener('change', showUnread);
    let count = document.querySelector('.nt-count');
    if (!count) {
        try {
            const response = await fetch(notification.href);
            if (!response.ok || response.redirected) return;
            const inbox = new DOMParser().parseFromString(await response.text(), 'text/html');
            count = inbox.querySelector('.nt-count');
        } catch {
            return; // Keep the inbox link usable offline.
        }
    }
    const unread = Number.parseInt(count?.textContent, 10);
    if (unread > 0) {
        const badge = document.createElement('span');
        badge.hidden = true;
        badge.textContent = unread;
        notification.append(badge);
        notification.setAttribute('aria-label', 'Notifications, ' + unread + ' unread');
    }
}
if (tabbed || !mobile.matches) {
    mobile.addEventListener('change', showUnread);
    showUnread();
}
