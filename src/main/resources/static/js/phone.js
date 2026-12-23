(() => {
  const phone = matchMedia('(max-width:767px)');
  if (!phone.matches) return;
  const $ = (s, root = document) => root.querySelector(s);
  const chip = $('#phone-sync');
  const {user, pos, report, ticket} = chip.dataset;
  if ($('.ios-wallet') && !location.search && !location.hash) {
    location.replace($('.phone-period a').href);
    return;
  }
  const prefix = 'smartstock.phone.' + encodeURIComponent(user) + '.';
  const read = (k, fallback) => {
    try { return JSON.parse(localStorage.getItem(prefix + k)) ?? fallback; }
    catch { return fallback; }
  };
  function write(k, value) {
    try { localStorage.setItem(prefix + k, JSON.stringify(value)); return true; }
    catch { alert('Phone storage unavailable. Changes were not saved.'); return false; }
  }
  function make(tag, text, cls) {
    const el = document.createElement(tag);
    if (text) el.textContent = text;
    if (cls) el.className = cls;
    return el;
  }
  function button(text, fn, cls) {
    const b = make('button', text, cls);
    b.type = 'button';
    b.onclick = fn;
    return b;
  }
  function link(text, href) {
    const a = make('a', text);
    a.href = href;
    return a;
  }
  async function page(url) {
    const res = await fetch(url, {cache:'no-store', mode:'same-origin', redirect:'error'});
    if (!res.ok) throw Error();
    const doc = new DOMParser().parseFromString(await res.text(), 'text/html');
    if ($('#phone-sync',doc)?.dataset.user !== user) throw Error();
    return doc;
  }
  const root = document.documentElement;
  const settings = make('div', '', 'phone-settings');
  settings.hidden = true;
  $('.mobile-account').after(settings);
  const switches = {};
  let cached;
  async function prepare() {
    if (!pos) return;
    const doc = await page(pos);
    cached = $('.ticket-page',doc);
    if (!cached) throw Error();
  }
  for (const [key,label,initial] of [
    ['dark','Dark mode',matchMedia('(prefers-color-scheme:dark)').matches],
    ['large','Larger text',false], ['offline','Offline sales drafts',false]
  ]) {
    if (key === 'offline' && !pos) continue;
    const control = button(label, async () => {
      const next = !enabled(key);
      if (key === 'offline' && next && !cached) {
        try { await prepare(); }
        catch { alert('Connect once to load the product catalog.'); return; }
      }
      if (write(key,next)) { apply(next); status(); }
    });
    switches[key] = control;
    control.setAttribute('role','switch');
    settings.append(control);
    function apply(value) {
      root.classList.toggle('phone-' + key, value);
      control.setAttribute('aria-checked', String(value));
      if (key === 'dark') $('meta[name=theme-color]').content = value ? '#0A1120' : '#F2F5F9';
    }
    apply(read(key,initial));
  }
  function enabled(key) { return switches[key]?.getAttribute('aria-checked') === 'true'; }
  const drafts = () => read('sales',[]);
  const offline = () => enabled('offline') || !navigator.onLine;
  const saved = button('Saved on this phone', sync);
  if (pos) settings.append(saved);
  function status() {
    const count = drafts().length;
    chip.textContent = (offline() ? 'Offline' : count ? 'Drafts' : 'Online') + (count ? ' · ' + count : '');
    chip.classList.toggle('pending', offline() || count > 0);
    saved.textContent = 'Saved on this phone · ' + count;
  }
  chip.onclick = sync;
  for (const event of ['online','offline','storage']) addEventListener(event,status);
  status();
  const modal = make('dialog','','phone-sheet');
  document.body.append(modal);
  const title = make('h2');
  title.id = 'phone-title';
  modal.setAttribute('aria-labelledby',title.id);
  const header = make('header');
  const close = button('Close', () => { if (!$('#ssTicket[inert]',modal)) modal.close(); });
  header.append(title,close);
  const body = make('div','','phone-content');
  modal.append(header,body);
  let version = 0;
  function open(text) {
    title.textContent = text;
    body.replaceChildren();
    body.scrollTop = 0;
    if (!modal.open) modal.showModal();
    return ++version;
  }
  modal.oncancel = e => { if ($('#ssTicket[inert]',modal)) e.preventDefault(); };
  modal.onclose = () => { version++; body.replaceChildren(); };
  let start;
  header.ontouchstart = e => start = e.touches[0].clientY;
  header.ontouchend = e => { if (e.changedTouches[0].clientY - start > 80) close.click(); };
  modal.onclick = e => { if (e.target === modal && e.clientY < modal.getBoundingClientRect().top) close.click(); };

  function remove(id) {
    const ok = write('sales', drafts().filter(d => d.id !== id));
    status();
    return ok;
  }
  function sync() {
    open('Sync & offline');
    body.append(make('p',navigator.onLine ? 'Browser online' : 'No network connection'));
    if (!pos) return;
    body.append(make('p','Drafts stay on this phone. Review each sale online before posting. Prices and stock are checked again.'));
    if (enabled('offline')) body.append(button('Leave offline mode',async () => {
      await switches.offline.onclick(); sync();
    }));
    if (!drafts().length) body.append(make('p','No pending drafts.'));
    for (const d of drafts()) {
      const box = make('section');
      box.append(make('strong',d.lines.map(l => l.name + ' · ' + l.weight + ' kg').join(', ')),
        make('p',new Date(d.time).toLocaleString() + ' · ' + d.method));
      if (d.check) box.append(make('p','Check Sales History before retrying. The server may already have received this sale.'),link('Sales History',$('.ss-sidebar [data-destination=sales]').href));
      else if (!offline()) box.append(button('Review sale',() => sale(d)));
      box.append(button('Discard',() => {
        if (!remove(d.id)) return;
        sync();
        body.prepend(button('Draft discarded · Undo',() => {
          write('sales',[...drafts(),d]); status(); sync();
        }));
      }));
      body.append(box);
    }
  }
  let script;
  function loadTicket() {
    if (!script) script = new Promise((resolve,reject) => {
      const js = make('script');
      js.src = ticket;
      js.onload = resolve;
      js.onerror = () => { script = null; reject(Error()); };
      document.head.append(js);
    });
    return script;
  }
  if (pos) {
    const launch = button('+ New Sale',() => sale(),'phone-sale');
    launch.hidden = true;
    document.body.append(launch);
    loadTicket().catch(() => {});
    if (navigator.onLine) prepare().catch(() => {});
  }
  async function sale(draft) {
    if (draft && draft.check) return;
    const id = open(draft ? 'Review sale' : 'New Sale');
    body.textContent = 'Loading products…';
    try {
      await loadTicket();
      if (!offline()) await prepare();
      if (id !== version) return;
      const box = cached.cloneNode(true);
      const f = $('#ssTicket',box);
      body.replaceChildren(box);
      const lines = setupTicket(f);
      const fields = f.elements;
      if (draft) {
        if (fields.cashierId) {
          fields.cashierId.value = draft.clerk;
          fields.cashierId.dispatchEvent(new Event('change'));
        }
        if (fields.locationId.value !== draft.stall) throw Error();
        for (const item of draft.lines) {
          const tile = [...f.querySelectorAll('.tile')].find(t => t.dataset.id === item.id);
          if (!tile || tile.disabled) throw Error();
          tile.click();
          $('.lines article:last-child input',f).value = item.weight;
        }
        fields.paymentMethod.value = draft.method;
        fields.customerId.value = draft.customer;
        f.dispatchEvent(new Event('input'));
        box.prepend(make('p','Confirm current prices, payment and available stock before posting.'));
      }
      const finish = $('#finish',f);
      const save = button('Save draft on phone',() => {
        const items = lines();
        if (!items.length || items.some(i => !(Number(i.weight)>0) || !Number.isFinite(Number(i.weight)))) {
          $('#notice',f).textContent = 'Choose a product and enter a positive weight.'; return;
        }
        const d = {id:draft?.id || crypto.randomUUID(),time:Date.now(),lines:items,
          clerk:fields.cashierId?.value,stall:fields.locationId.value,
          method:fields.paymentMethod.value,customer:fields.customerId.value};
        if (write('sales',[...drafts().filter(x => x.id !== d.id),d])) { status(); sync(); }
      });
      finish.after(save);
      if (offline()) {
        finish.hidden = true;
        box.prepend(make('p','Offline draft only. Stock and prices may have changed.'));
      }
      f.addEventListener('submit',e => {
        if (finish.disabled) return;
        const queue = drafts();
        const pending = queue.find(d => d.id === draft?.id);
        if (offline() || finish.hidden || (draft && (!pending || pending.check))) {
          e.preventDefault(); e.stopImmediatePropagation();
          $('#notice',f).textContent = 'Save a draft or reopen the sync list to review online.';
          return;
        }
        // Lock a reviewed draft before sending. A lost response requires a history check.
        if (pending) {
          pending.check = true;
          if (!write('sales',queue)) { e.preventDefault(); e.stopImmediatePropagation(); }
        }
      },true);
      f.addEventListener('ticket-rejected',() => {
        if (draft) write('sales',drafts().map(d => d.id === draft.id ? {...d,check:false} : d));
      });
      f.addEventListener('ticket-saved',() => {
        save.remove();
        if (draft) remove(draft.id);
        modal.addEventListener('close',() => location.reload(),{once:true});
      });
      $('[data-gcash-trigger]',f).onclick = () => {
        const img = make('img');
        img.alt = 'Merchant QR unavailable. Use the full POS to check QR settings.';
        img.src = new URL('../images/gcash-merchant-qr.png',new URL(ticket,location.href));
        $('[data-gcash-trigger]',f).replaceChildren(img);
      };
    } catch {
      if (id === version) body.replaceChildren(make('p','Could not load this sale. Check your connection, cashier and stock.'),link('Open full POS',pos));
    }
  }

  const bell = $('.ss-nav-alert');
  bell.onclick = async e => {
    e.preventDefault();
    const id = open('Notifications');
    body.append(link('Full inbox',bell.href));
    try {
      const doc = await page(bell.href);
      if (id !== version) return;
      const rows = [...doc.querySelectorAll('.nt-item')];
      for (const security of [false,true]) {
        body.append(make('h3',security ? 'Logins & security' : 'Operations'));
        const group = rows.filter(row => /security:/i.test($('.nt-key',row)?.textContent) === security);
        const unread = group.map(row => $('.nt-read-form',row)).filter(Boolean);
        if (unread.length) {
          const mark = button('Mark displayed as read',async () => {
            mark.disabled = true;
            try {
              const data = new URLSearchParams(new FormData(unread[0]));
              data.delete('key');
              for (const form of unread) data.append('keys', form.elements.key.value);
              const response = await fetch(new URL('read',unread[0].action),{
                method:'POST',body:data,mode:'same-origin',redirect:'error'
              });
              if (!response.ok || typeof (await response.json()).updated !== 'number') throw Error();
              if (version === id) location.reload();
            } catch { mark.disabled=false; mark.textContent='Could not update. Retry'; }
          });
          body.append(mark);
        }
        if (!group.length) body.append(make('p','No entries on this page.'));
        for (const row of group) {
          const section = make('section');
          section.append($('.nt-item-title a',row),$('.nt-meta',row));
          const form = $('.nt-read-form',row);
          if (form) section.append(form);
          body.append(section);
        }
      }
    } catch { if (id === version) body.append(make('p','Could not refresh notifications.')); }
  };
  const ai = $('#aiFabBtn, .ios-assistant');
  if (ai) {
    ai.setAttribute('aria-label','Ask SmartStock AI');
    ai.textContent = '✦ AI';
  }
  const wallet = $('.ios-wallet');
  if (wallet) {
    const dates = $('.heading');
    const toggle = $('.phone-period button');
    function expand(show) {
      dates.classList.toggle('phone-collapsed',!show);
      toggle.setAttribute('aria-expanded',String(show));
    }
    expand(!['month','today'].includes(wallet.dataset.period) || !$('#dashboard-range-error').hidden);
    toggle.onclick = () => expand(dates.classList.contains('phone-collapsed'));
    if (['month','today'].includes(wallet.dataset.period)) {
      const other = wallet.dataset.period === 'today' ? 'month' : 'today';
      page(report + '?preset=' + other).then(doc => {
        const total = $('.ios-wallet strong',doc);
        if (total) wallet.append(make('p',(other === 'month' ? 'Month so far' : 'Today') + ' \u00b7 ' + total.textContent));
      }).catch(() => {});
    }
    if (!$('.dashboard-review-grid')) return;
    $('#dashboard-review-heading').textContent = 'Action required';
    const reviewLink = $('.dashboard-review-head a');
    reviewLink.textContent = 'Review';
    reviewLink.onclick = bell.onclick;
    const review = $('.dashboard-review-grid');
    for (const row of [...review.children]) {
      if ($('.dashboard-review-count',row)?.textContent.trim() === '0') row.remove();
    }
    const low = $('[data-dashboard-low-stock]')?.textContent;
    const stockLink = $('.ss-sidebar [data-destination=products]');
    if (Number(low) && stockLink) {
      const li = make('li');
      li.append(link('Low stock · ' + low + ' products',stockLink.href+'#low'));
      review.append(li);
    }
    if (!review.children.length) review.append(make('li','No pending actions.'));
  }
  const filter = $('.stock-filters');
  if (filter) {
    $('.admin-hero h1').textContent = 'Stock';
    [...filter.children].forEach((el,i) => el.textContent = ['All','Whole','Parts','Low'][i]);
    if (location.hash === '#low') $('[data-filter=low]',filter).click();
    for (const item of document.querySelectorAll('.stock-item')) {
      const move = $('a[href*="/inventory/new"]',item);
      if (!move) continue;
      const adjust = button('Adjust stock',() => {
        open(item.dataset.product);
        body.append(make('p',$('.stock-line b',item).textContent + ' in stock'));
        for (const type of ['STOCK_OUT','STOCK_IN']) {
          const url = new URL(move.href);
          url.searchParams.set('type',type);
          body.append(link(type === 'STOCK_IN' ? 'Stock In' : 'Stock Out',url));
        }
      });
      $('details',item).before(adjust);
    }
  }
  const finance = $('.erp-finance');
  if (report && (filter || finance)) {
    const url = new URL(report, location.href);
    if (finance) {
      url.searchParams.set('from',$('[name=from]',finance).value);
      url.searchParams.set('to',$('[name=through]',finance).value);
    }
    page(url).then(doc => {
      if (finance) {
        const controls = $('.dashboard-controls',doc);
        if (controls) finance.prepend(controls);
        const expenses = $('#expenses',doc);
        if (expenses) {
          const trigger = $('.expense-trigger',expenses);
          const dialog = $('#expense-dialog',doc);
          if (trigger && dialog) {
            document.body.append(dialog);
            trigger.onclick = () => dialog.showModal();
          }
          $('.erp-metrics',finance).parentElement.after(expenses);
        }
      } else {
        for (const block of doc.querySelectorAll('#inventory-indicators,.forecast-panel')) $('.products-page').append(block);
      }
    }).catch(() => {});
  }
})();
