(() => {
  const panel = document.querySelector('#aiChatPanel');
  if (!panel) return;
  const $ = selector => panel.querySelector(selector);
  const money = n => '₱' + n.toLocaleString('en-PH', {minimumFractionDigits: 2, maximumFractionDigits: 2});
  const kg = n => n.toLocaleString('en-PH', {maximumFractionDigits: 3}) + ' kg';
  const parse = doc => JSON.parse(doc.querySelector('#brief-data').textContent);
  const log = $('#chatMessages');
  const input = $('#chatInput');
  const fab = document.querySelector('#aiFabBtn');
  const hint = document.querySelector('#aiHint');
  const openButton = hint.querySelector('button');
  let pending;
  function message(text, user = false) {
    const bubble = document.createElement('div');
    bubble.className = user ? 'ai-user' : 'ai-reply';
    bubble.textContent = text;
    log.append(bubble);
    log.scrollTop = log.scrollHeight;
    return bubble;
  }

  // Nearest topic by cosine similarity, using binary word vectors.
  const examples = {
    margin: 'gross margin margins profit profits profitability cost costs cogs markup spread earnings',
    fifo: 'spoilage fifo expiry expired expiring expiration oldest age old lot lots waste risk spoil',
    locations: 'locations location stall stalls storage warehouse compare comparison branch branches versus vs',
    plan: 'restock reorder replenish demand forecast shortages shortfall shortage plan pricing price prices buy order',
    cash: 'expense expenses finance financial cash flow payable payables supplier suppliers invoices invoice remittance remittances verified unallocated deposits due',
    sales: 'sales sold revenue turnover best top selling sellers products product',
    stock: 'stock inventory discrepancy discrepancies transfer transfers audit audits counts low available quantity',
    utang: 'utang debts debt customers credit balances',
    brief: 'brief summary overview priorities actions highlights'
  };
  const words = text => new Set(text.toLowerCase().match(/[a-z]+/g) || []);
  const topics = Object.entries(examples).map(([topic, text]) => [topic, words(text)]);
  function classify(question) {
    const query = words(question);
    let best = 0, topic = null;
    for (const [name, tokens] of topics) {
      const hits = [...tokens].filter(t => query.has(t)).length;
      const score = hits / Math.sqrt(tokens.size * Math.max(1, query.size));
      if (score > best) { best = score; topic = name; }
    }
    return topic;
  }

  function analyze(d) {
    const {lots, stock, nextInvoice: bill, cash} = d.snapshot;
    const period = d.start + ' – ' + d.end;
    const sales = Object.entries(d.products).sort((a,b) => b[1] - a[1]);
    const prices = d.prices.filter(p => p.price > 0 && p.kg > 0)
      .sort((a,b) => (d.products[b.name] || 0) - (d.products[a.name] || 0) || b.kg - a.kg);
    const margin = d.revenue > 0 ? (100 * d.gross / d.revenue).toFixed(1) + '% gross margin' : 'No positive revenue';
    function pricing(p) {
      if (!p) return 'No priced stock on hand.';
      if (!p.cost) return p.name + ' needs a recorded cost before estimating margin.';
      return p.name + ' costs ' + money(p.cost) + '/kg against a list price of ' + money(p.price) +
        '/kg. A ₱10/kg increase would add ' + money(10 * p.kg) + ' if all ' + kg(p.kg) + ' sell at the higher price.';
    }
    const lotText = l => 'Lot #' + l.id + ' · ' + l.product + ' · ' + kg(l.kg) + ' at ' + l.location +
      ' · ' + l.age + ' days old' + (l.expiry ? ' · expiry ' + l.expiry : '');
    const flagged = new Set(lots.map(l => l.id)).size;
    const age = flagged ? flagged + (flagged === 1 ? ' lot needs review' : ' lots need review') : 'No tracked lots flagged';
    const fifo = 'Check expiry and condition before release. Use eligible stock oldest first.';
    const due = bill ? money(bill.amount) + ' due ' + bill.due : 'No open supplier invoices';
    const funds = money(cash) + ' in unallocated verified cash. ' + d.alerts.remittances + ' remittances awaiting verification.';
    const finance = (bill ? bill.supplier + (bill.number ? ' · Invoice ' + bill.number : '') + '. ' : '') + funds;
    const summary = period + ' · ' + money(d.revenue) + ' revenue less ' + money(d.cost) +
      ' cost of goods sold gives ' + money(d.gross) + ' gross profit. ' + margin + '.';
    const inventory = kg(d.stock) + ' currently on hand. Low-stock products: ' + d.low +
      '. Transfer discrepancies: ' + d.alerts.discrepancies + '. Pending audits: ' + d.alerts.audits + '.';
    const places = [...new Set([...Object.keys(stock), ...Object.keys(d.locations)])];
    const comparison = places.map(name => name + ' · ' + kg(stock[name] ?? 0) + ' on hand · ' +
      money(d.locations[name] ?? 0) + ' sales').join('\n');
    const demand = d.forecast.map(p => p.productName + ' · ' + kg(p.demandKg) + ' projected demand · ' +
      (p.shortfallKg > 0 ? kg(p.shortfallKg) + ' short. Check transfers before ordering.' : 'covered by stock.')).join('\n');
    return (topic, question = '') => {
      const product = prices.find(p => question.toLowerCase().includes(p.name.toLowerCase()));
      const price = pricing(product || prices[0]);
      const answers = {
        hello: ['Hi ' + panel.dataset.user + '! Here is your SmartStock overview for ' + period + '.',
          '• Revenue: ' + money(d.revenue) + ' · ' + margin,
          '• Stock: ' + kg(d.stock) + ' · ' + Object.keys(stock).length + ' locations',
          '• ' + age + (lots.length ? '. Oldest: ' + lotText(lots[0]) : ''),
          'What would you like me to check?'],
        utang: ['Retail customers with an outstanding balance: ' + d.utang + '.', due + '.'],
        brief: [summary, age + '. ' + (lots.length ? lotText(lots[0]) + '. ' + fifo : ''), price, due + '. ' + funds],
        margin: [summary, 'Current pricing', price],
        fifo: [age, ...lots.map(lotText), fifo],
        locations: [period, comparison || 'No location records available.'],
        plan: ['Next seven days', demand || 'Insufficient sales history for a demand forecast.', inventory, price],
        cash: ['Operating expenses: ' + money(d.expenses) + ' (' + d.entries + '). Estimated result: ' + money(d.result) + '.', due, finance, 'Total outstanding: ' + money(d.finance.payables) + '. Overdue invoices: ' + d.alerts.suppliers + '.'],
        sales: [summary, ...sales.map(([name, amount]) => name + ' · ' + money(amount))],
        stock: [inventory, ...(product ? [product.name + ' · ' + kg(product.kg)] : [])]
      };
      return answers[topic]?.join('\n') || 'Try asking about margin, sales, FIFO, locations, restocking, cash or stock discrepancies.';
    };
  }

  let answer = analyze(parse(document));
  const prompts = {
    margin: 'What explains my gross margin?',
    fifo: 'Which lots need a FIFO or spoilage check?',
    cash: 'Summarize remittances and payables.',
    plan: 'Suggest a restock plan for next week.'
  };
  const phone = matchMedia('(max-width: 767px)');
  const sheet = document.createElement('dialog');
  sheet.className = 'ios-sheet';
  sheet.setAttribute('aria-labelledby', 'aiTitle');
  panel.before(sheet);
  sheet.oncancel = event => { event.preventDefault(); show(false); };
  sheet.onclick = event => { if (event.target === sheet) show(false); };
  phone.addEventListener('change', () => show(false, false));
  function show(open, focus = true) {
    if (sheet.open) sheet.close();
    if (phone.matches && open) {
      sheet.append(panel);
      panel.hidden = false;
      sheet.showModal();
    } else if (sheet.contains(panel)) {
      sheet.after(panel);
    }
    panel.hidden = !open;
    fab.hidden = open;
    for (const button of [fab, openButton]) button.setAttribute('aria-expanded', String(open));
    if (open) log.scrollTop = log.scrollHeight;
    if (focus) (open ? input : fab).focus({preventScroll: true});
  }
  function send(question, topic = classify(question)) {
    message(question, true);
    const thinking = message('Thinking…');
    const reply = answer(topic, question);
    setTimeout(() => {
      if (!thinking.isConnected) return;
      thinking.textContent = reply;
      log.scrollTop = log.scrollHeight;
    }, 450);
  }
  hint.hidden = false;
  show(!phone.matches || location.hash === '#assistant', false);
  if (location.hash === '#assistant') history.replaceState(history.state, '', location.pathname + location.search);
  message(answer('hello'));
  fab.onclick = openButton.onclick = () => show(true);
  $('#closeChat').onclick = $('#minChat').onclick = () => show(false);
  document.addEventListener('keydown', e => {
    if (e.key === 'Escape' && !panel.hidden && !document.querySelector("dialog[open]") && !e.defaultPrevented) show(false);
  });
  $('#clearChat').onclick = () => {
    pending?.abort();
    log.replaceChildren();
    input.value = '';
    message('Chat cleared. Ask about inventory, sales, or finances.');
    input.focus();
  };
  panel.querySelectorAll('[data-topic]').forEach(button => {
    const topic = button.dataset.topic;
    button.onclick = () => send(prompts[topic], topic);
  });
  $('#brief-question').onsubmit = event => {
    event.preventDefault();
    const question = input.value.trim();
    if (!question) return;
    input.value = '';
    send(question);
  };
  $('#refresh-brief').onclick = async event => {
    const button = event.currentTarget;
    button.disabled = true;
    pending = new AbortController();
    const status = message('Refreshing brief…');
    try {
      const res = await fetch(location.href, {cache: 'no-store', redirect: 'error', mode: 'same-origin', signal: pending.signal});
      if (!res.ok) throw Error();
      const doc = new DOMParser().parseFromString(await res.text(), 'text/html');
      answer = analyze(parse(doc));
      status.textContent = answer('brief');
    } catch {
      status.textContent = 'Refresh failed. Answers still use the previous snapshot.';
    } finally {
      button.disabled = false;
      log.scrollTop = log.scrollHeight;
    }
  };
})();
