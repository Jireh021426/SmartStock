(() => {
  const bell = document.querySelector('.ss-nav-alert');
  if (!bell || !HTMLElement.prototype.showPopover || bell.hasAttribute('aria-controls')) return;
  const url = new URL(bell.href);
  if (url.origin !== location.origin) return;

  const box = document.createElement('section');
  box.id = 'ssInbox';
  box.setAttribute('popover', 'auto');
  box.setAttribute('aria-label', 'Notifications');
  box.innerHTML = `
    <div><strong>Notifications</strong><span></span><button aria-label="Close notifications">×</button></div>
    <div class="filters"><nav aria-label="Notification category">
      <button>All</button><button>Operations</button><button>Logins / Security</button>
    </nav><button>Mark all read</button></div>
    <small role="status"></small><div class="entries"></div>
    <footer><button>See previous notifications</button><a>View all notifications</a></footer>`;
  document.body.append(box);
  const [close, all, operations, security, mark, more] = box.querySelectorAll('button');
  const tabs = [all, operations, security];
  const list = box.querySelector('.entries');
  const msg = box.querySelector('small');
  const count = box.querySelector('span');
  box.querySelector('a').href = url;
  bell.setAttribute('aria-controls', box.id);
  bell.setAttribute('aria-expanded', 'false');
  let category = 0, limit = 5, busy = false, feed, rows = [];
  const isSecurity = row => row.dataset.key.startsWith('security:');
  const unread = row => row.classList.contains('fresh');

  function position() {
    const r = bell.getBoundingClientRect();
    box.style.top = Math.max(8, Math.min(r.bottom + 10, innerHeight / 3)) + 'px';
    box.style.right = Math.max(8, Math.min(innerWidth - r.right, innerWidth - box.offsetWidth - 8)) + 'px';
  }

  function paint() {
    const scroll = list.scrollTop;
    list.replaceChildren();
    tabs.forEach((tab, i) => tab.setAttribute('aria-pressed', category === i));
    mark.disabled = busy || !rows.some(unread);
    more.hidden = true;
    for (const group of [1, 2]) {
      if (category && category !== group) continue;
      const items = rows.filter(row => isSecurity(row) === (group === 2));
      if (!items.length) continue;
      const head = document.createElement('h3');
      head.textContent = group === 2 ? 'Logins & Security' : 'Operations & Inventory';
      head.classList.toggle('security', group === 2);
      const total = document.createElement('em');
      total.textContent = items.filter(unread).length + ' unread';
      head.append(total);
      list.append(head);
      for (const row of items.slice(0, limit)) {
        const button = row.querySelector('button');
        if (button) {
          button.disabled = busy;
          button.onclick = () => refresh([row]);
        }
        list.append(row);
      }
      if (items.length > limit) more.hidden = false;
    }
    list.scrollTop = scroll;
    if (!busy && !msg.textContent && !list.childElementCount) msg.textContent = 'No current notifications.';
  }

  async function refresh(selected = []) {
    if (busy) return;
    busy = true;
    msg.textContent = selected.length ? 'Updating…' : 'Loading…';
    paint();
    const options = {cache: 'no-store', mode: 'same-origin', redirect: 'error'};
    try {
      if (selected.length) {
        const body = new URLSearchParams(new FormData(feed));
        selected.forEach(row => body.append('keys', row.dataset.key));
        const result = await fetch(url.href + '/read', {...options, method: 'POST', body});
        if (!result.ok) throw Error();
        await result.json();
      }
      const response = await fetch(url.href + '?inbox=true', options);
      if (!response.ok) throw Error();
      feed = new DOMParser().parseFromString(await response.text(), 'text/html').querySelector('.inbox-feed');
      if (!feed) throw Error();
      rows = [...feed.querySelectorAll('article')];
      for (const row of rows) {
        const link = row.querySelector('a');
        const target = new URL(link.getAttribute('href'), url);
        if (target.origin !== location.origin) link.removeAttribute('href');
        if (isSecurity(row)) {
          row.classList.add('security');
          row.querySelector('small').append(' · ' + row.dataset.key);
          if (row.dataset.level === 'INFORMATION') row.querySelector('b').textContent = 'Security';
        }
      }
      const n = rows.filter(unread).length;
      count.textContent = n + ' unread';
      bell.dataset.unread = n ? String(n) : '';
      bell.setAttribute('aria-label', 'Notifications, ' + count.textContent);
      msg.textContent = '';
    } catch {
      rows = [];
      msg.textContent = 'Could not refresh notifications. Open the full list below.';
    } finally {
      busy = false;
      paint();
    }
  }

  function select(i) {
    category = i;
    limit = 5;
    list.scrollTop = 0;
    msg.textContent = '';
    paint();
  }
  tabs.forEach((tab, i) => tab.onclick = () => select(i));
  mark.onclick = () => refresh(rows.filter(unread));
  more.onclick = () => { limit += 5; paint(); };
  close.onclick = () => { box.hidePopover(); bell.focus(); };
  function toggle(event) {
    if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    document.querySelector('.topbar-profile')?.removeAttribute('open');
    box.togglePopover();
    if (box.matches(':popover-open')) {
      select(0);
      position();
      close.focus();
      refresh();
    }
  }
  bell.onclick = toggle;
  const investigate = document.querySelector('.dashboard-screen main a[href="' + url.pathname + '"].button.ghost');
  if (investigate && bell.getBoundingClientRect().width) investigate.onclick = toggle;
  box.ontoggle = () => bell.setAttribute('aria-expanded', box.matches(':popover-open'));
  window.addEventListener('resize', () => { if (box.matches(':popover-open')) position(); });
  if (bell.getBoundingClientRect().width) document.body.classList.add('ss-bell-ready');
  if (document.body.matches('.dashboard-screen')) refresh();
})();
