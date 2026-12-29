(() => {
  const el = id => document.getElementById(id);
  const flow = el('flow');
  const form = el('batchDeliveryForm');
  el('entrySlot').append(form);
  const tabs = [...flow.querySelectorAll('header button')];
  const rows = [...el('batches').querySelectorAll('[data-batch]')];
  const product = el('flowProduct'), source = el('flowLocation');
  const own = el('ownKg'), other = el('otherKg');
  const key = 'stock-flow:' + flow.dataset.user + ':' + flow.dataset.day;
  const notice = text => el('flowNotice').textContent = text;
  const grams = kg => Math.round(Number(kg || 0) * 1000);
  const kg = g => (g / 1000).toLocaleString('en-PH',{minimumFractionDigits:3,maximumFractionDigits:3}) + ' kg';
  const sum = (items, fn) => items.reduce((total,item) => total + fn(item),0);
  const label = field => field.selectedOptions[0]?.textContent || '';
  const time = () => new Date().toLocaleTimeString('en-GB',{timeZone:'Asia/Manila',hour:'2-digit',minute:'2-digit'});
  const latest = rows[0]?.dataset.batch;
  const count = new Set(rows.map(row => row.dataset.batch)).size;
  el('received').textContent = kg(sum(rows,r => grams(r.dataset.kg)));
  el('vendor').textContent = rows[0]?.querySelector('b').textContent || '—';
  el('valueIn').textContent = sum(rows,r => Number(r.dataset.cost || 0)).toLocaleString('en-PH',{style:'currency',currency:'PHP'});
  el('finishFlow').disabled = !count;
  let state = {plans:[],counts:[]};
  try { state = JSON.parse(localStorage.getItem(key)) || state; }
  catch { notice('Device storage unavailable.'); }
  function save(changes) {
    const next = {...state,...changes};
    try {
      localStorage.setItem(key,JSON.stringify(next));
      state = next;
      return true;
    } catch { notice('Could not save on this device.'); return false; }
  }
  if (state.batch !== latest || !latest || form.querySelector('.batch-error') || new URLSearchParams(location.search).has('productId')) state.finished = null;
  if (flow.dataset.saved === 'true') {
    notice('Delivery saved. Backdated deliveries appear in Stock History.');
  }
  let manual = false, available = null, request = 0;
  function preview() {
    const left = available - grams(own.value) - grams(other.value);
    el('balance').textContent = available == null ? 'Balance unavailable' :
      manual ? 'Computed remaining: ' + kg(available) :
      'Available: ' + kg(available) + ' · Unallocated: ' + kg(left);
    el('prefill').disabled = available == null;
    el('saveSplit').disabled = !manual && (available == null || left < 0);
  }
  async function refresh() {
    const id = ++request;
    available = null;
    preview();
    if (!source.value || !product.value) return;
    const url = new URL(form.dataset.stockUrl,location.href);
    url.searchParams.set('locationId',source.value);
    try {
      const response = await fetch(url,{cache:'no-store',redirect:'error'});
      if (!response.ok) throw Error();
      const stock = await response.json();
      if (id !== request) return;
      const allocated = sum(state.plans.filter(p => p.product === product.value && p.source === source.value),p => p.a + p.b);
      available = Math.max(0,grams(stock[product.value]) - allocated);
      preview();
    } catch { if (id === request) notice('Could not load stock. Reselect the location to retry.'); }
  }
  function metric(id,title,value) {
    const number = document.createElement('strong');
    number.textContent = value;
    el(id).replaceChildren(title,number);
  }
  function list() {
    const field = manual ? 'counts' : 'plans';
    const items = state[field];
    metric('firstMetric',manual ? 'Total listed remaining' : 'Planned for own stall',kg(sum(items,i => i.a)));
    metric('secondMetric',manual ? 'Listed entries' : 'Planned for other stalls',manual ? items.length : kg(sum(items,i => i.b)));
    const box = el('flowList');
    box.replaceChildren();
    if (!items.length) box.textContent = 'No entries yet today.';
    items.forEach((item,index) => {
      const row = document.createElement('div');
      row.className = 'line';
      const name = document.createElement('b');
      name.textContent = item.name;
      const remove = document.createElement('button');
      remove.type = 'button';
      remove.textContent = 'Remove';
      remove.onclick = () => {
        if (save({[field]:items.filter((_,i) => i !== index)})) { list(); refresh(); }
      };
      row.append(name,item.location + ' · ' + item.time,manual ? kg(item.a) : 'Own: ' + kg(item.a) + ' · Other: ' + kg(item.b),remove);
      box.append(row);
    });
  }
  function show(index) {
    if (index && !state.finished) return notice('Finish stock in first.');
    tabs.forEach((tab,i) => {
      tab.setAttribute('aria-pressed',String(i === index));
      tab.setAttribute('aria-disabled',String(i > 0 && !state.finished));
    });
    el('phase').textContent = state.finished ? 'Stock in finished · Distribution unlocked' : 'Stock in pending';
    el('completed').hidden = !state.finished;
    el('finishedAt').textContent = 'Finished at ' + state.finished + ' · ' + count + (count === 1 ? ' batch' : ' batches');
    el('entrySlot').hidden = el('finishFlow').hidden = !!state.finished;
    el('receive').hidden = !!index;
    el('allocation').hidden = !index;
    if (!index) return;
    manual = index === 2;
    el('splitTitle').textContent = manual ? 'List remaining stocks of the day' : 'Divide & distribute stock';
    el('locationTitle').textContent = manual ? 'Stall / Location' : 'Source location';
    el('weightTitle').textContent = manual ? 'Remaining (kg)' : 'Own stall (kg)';
    el('otherField').hidden = manual;
    el('prefill').hidden = !manual;
    el('saveSplit').textContent = manual ? '+ Add remaining' : 'Save distribution plan';
    el('listTitle').textContent = manual ? 'Remaining stock list' : 'Today’s distribution plans';
    own.value = other.value = '';
    list();
    refresh();
  }
  tabs.forEach((tab,i) => tab.onclick = () => { notice(''); show(i); });
  el('finishFlow').onclick = () => {
    if (!latest) return;
    if ([...form.querySelectorAll('input[name$=".weightKg"]')].some(i => Number(i.value)>0)) return notice('Save or clear the pending delivery first.');
    if (save({finished:time(),batch:latest})) { notice(''); show(1); }
  };
  el('reopen').onclick = () => { if (save({finished:null})) show(0); };
  el('continueFlow').onclick = () => show(1);
  source.onchange = product.onchange = refresh;
  own.oninput = other.oninput = preview;
  el('prefill').onclick = () => { own.value = (available/1000).toFixed(3); };
  el('split').onsubmit = event => {
    event.preventDefault();
    const a = grams(own.value), b = grams(other.value);
    if (!state.finished || (manual ? !own.value : available == null || a+b <= 0 || a+b > available)) return notice('Check the entered weight.');
    const item = {a,b,product:product.value,source:source.value,name:label(product),location:label(source),time:time()};
    const field = manual ? 'counts' : 'plans';
    if (save({[field]:[item,...state[field]]})) {
      notice(manual ? 'Remaining count saved.' : 'Plan saved. No stock has been dispatched.');
      own.value = other.value = '';
      list();
      refresh();
    }
  };
  show(0);
})();
