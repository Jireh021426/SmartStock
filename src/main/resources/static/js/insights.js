(() => {
  const panel = document.querySelector('#ss-insights');
  if (!panel) return;
  const $ = selector => panel.querySelector(selector);
  const money = n => '₱' + n.toLocaleString('en-PH', {minimumFractionDigits: 2, maximumFractionDigits: 2});
  const kg = n => n.toLocaleString('en-PH', {maximumFractionDigits: 3}) + ' kg';
  const parse = doc => JSON.parse(doc.querySelector('#brief-data').textContent);
  const drawer = $('#brief-answer');
  const form = $('#brief-question');
  const respond = text => {
    drawer.hidden = false;
    $('#brief-answer p').textContent = text;
  };

  // Nearest topic by cosine similarity, using binary word vectors.
  const examples = {
    margin: 'gross margin margins profit profits profitability cost costs cogs markup spread earnings',
    fifo: 'spoilage fifo expiry expired expiring expiration oldest age old lot lots waste risk spoil',
    locations: 'locations location stall stalls storage warehouse compare comparison branch branches versus vs',
    plan: 'restock reorder replenish demand forecast shortages shortfall shortage plan pricing price prices buy order',
    cash: 'cash flow payable payables supplier suppliers invoices invoice remittance remittances verified unallocated deposits due',
    sales: 'sales sold revenue turnover best top selling sellers products product',
    stock: 'stock inventory discrepancy discrepancies transfer transfers audit audits counts low available quantity',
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
    const cards = [[margin, pricing(prices[0])], [age, (lots.length ? lotText(lots[0]) + '. ' : '') + fifo], [due, finance]];
    panel.querySelectorAll('article').forEach((el, i) => {
      el.querySelector('strong').textContent = cards[i][0];
      el.querySelector('p').textContent = cards[i][1];
    });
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
        brief: [summary, age + '. ' + (lots.length ? lotText(lots[0]) + '. ' + fifo : ''), price, due + '. ' + funds],
        margin: [summary, 'Current pricing', price],
        fifo: [age, ...lots.map(lotText), fifo],
        locations: [period, comparison || 'No location records available.'],
        plan: ['Next seven days', demand || 'Insufficient sales history for a demand forecast.', inventory, price],
        cash: [due, finance, 'Total outstanding: ' + money(d.finance.payables) + '. Overdue invoices: ' + d.alerts.suppliers + '.'],
        sales: [summary, ...sales.map(([name, amount]) => name + ' · ' + money(amount))],
        stock: [inventory, ...(product ? [product.name + ' · ' + kg(product.kg)] : [])]
      };
      return answers[topic]?.join('\n') || 'Try asking about margin, sales, FIFO, locations, restocking, cash or stock discrepancies.';
    };
  }

  let answer = analyze(parse(document));
  panel.hidden = false;
  $('#brief-answer button').onclick = () => { drawer.hidden = true; };
  panel.querySelectorAll('[data-topic]').forEach(button => {
    button.onclick = () => respond(answer(button.dataset.topic));
  });
  form.onsubmit = event => {
    event.preventDefault();
    const input = $('input');
    const question = input.value.trim();
    if (!question) return;
    respond(question + '\n' + answer(classify(question), question));
    input.value = '';
  };
  $('#refresh-brief').onclick = async event => {
    const button = event.currentTarget;
    button.disabled = true;
    respond('Refreshing the brief…');
    try {
      const res = await fetch(location.href, {cache: 'no-store', redirect: 'error', mode: 'same-origin'});
      if (!res.ok) throw Error();
      const doc = new DOMParser().parseFromString(await res.text(), 'text/html');
      answer = analyze(parse(doc));
      respond(answer('brief'));
    } catch {
      respond('Could not refresh. The previous brief is still displayed. Reload the dashboard to retry.');
    } finally { button.disabled = false; }
  };
})();
