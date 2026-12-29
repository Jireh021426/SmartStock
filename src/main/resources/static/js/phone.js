(() => {
  const phone = matchMedia('(max-width:767px)');
  if (!phone.matches) return;
  const $ = (s, root = document) => root.querySelector(s);
  const chip = $('#phone-sync');
  const {user, pos, report, ticket} = chip.dataset;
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
      if (key === 'dark') $('meta[name=theme-color]').content = value ? '#0A1120' : '#FFFFFF';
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
    const quickSale = $('#portal-workspace .dashboard-desktop-actions a[href$="/sales/new"]') || $('.admin-actions a:first-child');
    if (quickSale) quickSale.onclick = e => { e.preventDefault(); sale(); };
    const sales = $('.sales-page');
    if (sales) {
      const launch = button('+ New Sale',() => sale(),'phone-sale');
      launch.hidden = true;
      $('.admin-hero').append(launch);
    }
    settings.append(button('New Sale',() => sale()));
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
        body.append(make('h3',security ? 'Logins & security' : 'Operations & inventory',security ? 'security-heading' : 'ops-heading'));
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
    if (ai.id === 'aiFabBtn') {
      const label = [...ai.childNodes].find(node => node.nodeType === 3 && node.textContent.trim());
      if (label) label.textContent = ' Ask SmartStock AI ';
    }
    if (ai.matches('a')) ai.textContent = '\u2726 Ask SmartStock AI';
  }
  const shortcuts = make('div','','phone-shortcuts');
  shortcuts.hidden = true;
  settings.before(shortcuts);
  const inbox = button('Notifications',bell.onclick);
  shortcuts.append(inbox);
  function unreadLabel() {
    const count = $('span',bell)?.textContent.trim();
    inbox.textContent = count ? 'Notifications \u00b7 ' + count + ' unread' : 'Notifications';
  }
  new MutationObserver(unreadLabel).observe(bell,{childList:true});
  unreadLabel();
  for (const [route,label,selector] of [
    ['stock-lots','Inventory & Lots'],['supplier-payables','Supplier Payables'],['suppliers','Suppliers'],
    ['audits','Physical Stock Count','.audit-count-panel form'],['remittances','Remittances','.rem-form']
  ]) {
    const target = $('.ss-sidebar [data-destination="' + route + '"]');
    if (!target) continue;
    const shortcut = link(label,target.href);
    if (selector) shortcut.onclick = e => { e.preventDefault(); entry(target.href,label,selector); };
    shortcuts.append(shortcut);
  }
  const profile = $('.topbar-profile summary');
  profile.onclick = event => {
    if (!phone.matches) return;
    event.preventDefault();
    $('.ss-bottom-nav button').click();
  };
  async function entry(href,name,selector) {
    const id = open(name);
    const full = link('Open full page',href);
    body.append(full,make('p','Loading...'));
    try {
      const doc = await page(href);
      if (id !== version) return;
      const form = $(selector,doc);
      body.replaceChildren(full);
      if (!form) {
        const notice = $('.notice-msg',doc);
        if (notice) body.prepend(make('p',notice.textContent.trim()));
        else location.assign(href);
        return;
      }
      if (selector === '#batchDeliveryForm') {
        const mode = make('nav','','phone-period');
        for (const type of ['STOCK_IN','STOCK_OUT']) {
          const url = new URL(href);
          url.searchParams.set('type',type);
          const choice = button(type === 'STOCK_IN' ? 'Stock In' : 'Stock Out',() => entry(url.href,name,selector));
          choice.classList.toggle('selected',form.elements.type.value === type);
          mode.append(choice);
        }
        body.prepend(mode);
        const compact = make('div','','phone-fields');
        for (const field of [...form.elements]) {
          if (field.type === 'hidden') compact.append(field);
          else if (field.matches('input,select,textarea')) {
            const label = field.closest('label');
            if (label) compact.append(label);
          }
        }
        const submit = make('button','Record movement');
        submit.type = 'submit';
        form.replaceChildren(compact,submit);
      }
      form.addEventListener('submit',() => { $('button[type=submit]',form).disabled = true; });
      body.append(form);
    } catch { if (id === version) body.replaceChildren(make('p','Could not load entry form.'),full); }
  }
  const tabs = [...document.querySelectorAll('.ss-bottom-nav > :is(a,button)')];
  const selected = tabs.find(tab => tab.classList.contains('active'));
  function highlight(tab) {
    if (!tab) return;
    const bar = tab.parentElement;
    bar.style.setProperty('--pill-x',tab.offsetLeft+'px');
    bar.style.setProperty('--pill-width',tab.offsetWidth+'px');
    for (const el of tabs) el.classList.toggle('phone-selected',el === tab);
  }
  highlight(selected);
  window.addEventListener("resize",() => highlight(selected));
  for (const tab of tabs) tab.addEventListener('click',() => highlight(tab));
  $('.ss-nav-drawer').addEventListener('close',() => highlight(selected));
  window.addEventListener('pageshow',() => highlight(selected));
  const wallet = $('.ios-wallet');
  if (wallet && !$('#portal-workspace')) {
    const date = $('.admin-hero p');
    const dates = $('.heading');
    const toggle = button(date.textContent + '  \u2304', () => {
      dates.classList.toggle('phone-collapsed');
      toggle.setAttribute('aria-expanded',String(!dates.classList.contains('phone-collapsed')));
    },'phone-dates');
    toggle.setAttribute('aria-controls','dashboard-dates');
    const collapsed = $('#dashboard-range-error').hidden;
    toggle.setAttribute('aria-expanded',String(!collapsed));
    dates.classList.toggle('phone-collapsed',collapsed);
    toggle.textContent = date.textContent;
    date.replaceWith(toggle);
    const preset = $('#quickRange');
    const picker = make('select','','phone-picker');
    picker.setAttribute('aria-label','Dashboard period');
    for (const option of preset.options) picker.add(new Option(option.text,option.value));
    picker.value = preset.value;
    picker.onchange = () => {
      if (!picker.value && dates.classList.contains('phone-collapsed')) toggle.click();
      preset.value = picker.value;
      preset.dispatchEvent(new Event('change',{bubbles:true}));
      if (picker.value) preset.form.requestSubmit();
    };
    preset.addEventListener('change',() => picker.value = preset.value);
    toggle.after(picker);
    const recent = $('.dashboard-recent-status');
    if (recent) {
      const loading = () => recent.classList.toggle('phone-loading',recent.textContent.startsWith('Loading'));
      new MutationObserver(loading).observe(recent,{childList:true});
      loading();
    }
    const alerts = $('.dashboard-stock-alerts');
    const snapshot = $('#brief-data');
    if (snapshot && alerts) {
      const count = new Set(JSON.parse(snapshot.textContent).snapshot.lots.map(lot => lot.id)).size;
      const summary = $('summary p',alerts);
      summary.textContent = count + ' lots flagged \u00b7 ' + $('[data-dashboard-low-stock]').textContent + ' low stock';
      const lots = $('.ss-sidebar [data-destination=stock-lots]');
      if (lots) alerts.append(link('Review inventory lots',lots.href));
    }
    for (const [index, name, selector] of [
      [2,'Stock In / Out','#batchDeliveryForm'],
      [3,'Physical Stock Count','.audit-count-panel form'],
      [4,'Remittances','.rem-form']
    ]) {
      const action = $('.admin-actions a:nth-child(' + index + ')');
      if (action) action.onclick = event => {
        event.preventDefault();
        entry(action.href,name,selector);
      };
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
    const search = $('#stock-search');
    const field = search.closest('label');
    const expand = button('',() => {
      const expanded = field.classList.toggle('expanded');
      expand.setAttribute('aria-expanded',String(expanded));
      if (expanded) search.focus();
      else {
        search.value = '';
        search.dispatchEvent(new Event('input',{bubbles:true}));
      }
    },'phone-search');
    expand.append($('svg',field).cloneNode(true));
    expand.setAttribute('aria-label','Toggle product search');
    expand.setAttribute('aria-controls',search.id);
    expand.setAttribute('aria-expanded',String(Boolean(search.value)));
    field.classList.add('phone-field');
    field.classList.toggle('expanded',Boolean(search.value));
    field.before(expand);
    const stock = $('.stock-actions');
    if (stock) {
      for (const action of stock.querySelectorAll('a[href*="/inventory/new"]')) {
        action.onclick = event => {
          event.preventDefault();
          entry(action.href,'Stock In / Out','#batchDeliveryForm');
        };
      }
    }
    [...filter.children].forEach((el,i) => el.textContent = ['All','Whole','Parts','Low'][i]);
    if (location.hash === '#low') $('[data-filter=low]',filter).click();
    for (const item of document.querySelectorAll('.stock-item')) {
      const sku = item.dataset.sku;
      const heart = button('\u2665',() => {
        const saved = new Set(read('favorites',[]));
        if (!saved.delete(sku)) saved.add(sku);
        if (write('favorites',[...saved])) heart.setAttribute('aria-pressed',String(saved.has(sku)));
      },'phone-heart');
      heart.setAttribute('aria-label','Favorite ' + item.dataset.product);
      heart.setAttribute('aria-pressed',String(read('favorites',[]).includes(sku)));
      $('.stock-line',item).append(heart);
      let start;
      item.addEventListener('pointerdown',e => {
        if (!e.target.closest('button,a,summary,input,select')) start = e.clientX;
      });
      item.addEventListener('pointermove',e => {
        if (start == null) return;
        const shift = Math.max(-16,Math.min(16,(e.clientX-start)*.2));
        item.style.transform = 'translateX('+shift+'px) rotate('+shift/4+'deg)';
      });
      for (const event of ['pointerup','pointerleave','pointercancel']) item.addEventListener(event,() => {
        start = null;
        item.style.transform = '';
      });
      const move = $('a[href*="/inventory/new"]',item);
      if (!move) continue;
      const adjust = button('Adjust stock',() => {
        open(item.dataset.product);
        body.append(make('p',$('.stock-line b',item).textContent + ' in stock'));
        for (const type of ['STOCK_OUT','STOCK_IN']) {
          const url = new URL(move.href);
          url.searchParams.set('type',type);
          body.append(button(type === 'STOCK_IN' ? 'Stock In' : 'Stock Out',
            () => entry(url.href,'Stock In / Out','#batchDeliveryForm')));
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
        if (controls) finance.append(controls);
        const expenses = $('#expenses',doc);
        if (expenses) {
          const trigger = $('.expense-trigger',expenses);
          const dialog = $('#expense-dialog',doc);
          if (trigger && dialog) {
            document.body.append(dialog);
            dialog.dispatchEvent(new Event('smartstock:expense-dialog', {bubbles:true}));
            trigger.onclick = () => dialog.showModal();
          }
          if (trigger && dialog) expenses.prepend(trigger);
          finance.append(expenses);
        }
      } else {
        for (const block of doc.querySelectorAll('#inventory-indicators,.forecast-panel')) $('.products-page').append(block);
      }
    }).catch(() => {});
  }
})();
