/* Keep the same authorized navigation in the sidebar and mobile dialog. */
const shell = document.querySelector('.ss-shell');
const sidebar = shell.querySelector('.ss-sidebar');
const drawer = shell.querySelector('.ss-nav-drawer');
const toggle = shell.querySelector('.ss-menu-toggle');
const closeDrawer = shell.querySelector('.ss-drawer-close');
const mobile = window.matchMedia('(max-width: 1099px)');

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

toggle.addEventListener('click', () => {
    drawer.append(sidebar);
    drawer.showModal();
    toggle.setAttribute('aria-expanded', 'true');
    closeDrawer.focus();
});

closeDrawer.addEventListener('click', () => drawer.close());
drawer.addEventListener('click', event => {
    if (event.target !== drawer) return;
    const bounds = drawer.getBoundingClientRect();
    if (event.clientX >= bounds.right || event.clientX < bounds.left) drawer.close();
});
drawer.addEventListener('close', () => {
    drawer.before(sidebar);
    toggle.setAttribute('aria-expanded', 'false');
    if (mobile.matches) toggle.focus();
});
mobile.addEventListener('change', () => {
    if (!mobile.matches && drawer.open) drawer.close();
});

// Existing table wrappers retain their behavior. Give bare tables their own scroll area.
document.querySelectorAll('main table').forEach(table => {
    if (table.closest('#revenue-trend')) return;
    for (let parent = table.parentElement; parent && parent.tagName !== 'MAIN'; parent = parent.parentElement) {
        if (/^(auto|scroll)$/.test(getComputedStyle(parent).overflowX)) return;
    }

    const wrapper = document.createElement('div');
    wrapper.className = 'ss-table-scroll';
    table.before(wrapper);
    wrapper.append(table);
});
