function setupTicket(f) {
 const q=s=>f.querySelector(s),all=s=>[...f.querySelectorAll(s)];
 const {cashierId:clerk,locationId:stall,customerId:customer,paymentMethod:method}=f.elements;
 const paid=q('#paid'),finish=q('#finish'),note=q('#notice'),cart=new Map(),stock=new Map();
 let mode='All',sum=0n,busy=false;
 const cents=v=>/^\d{1,16}(\.\d{1,2})?$/.test(v)?BigInt(v.split('.')[0])*100n+BigInt((v.split('.')[1]||'').padEnd(2,'0')):null;
 const money=n=>'₱'+(n/100n).toLocaleString('en-US')+'.'+String(n%100n).padStart(2,'0');
 const grams=v=>/^\d{1,11}(\.\d{1,3})?$/.test(v)?Math.round(Number(v)*1000):0;
 for(const a of q('#balances').content.children)for(const b of a.children)stock.set(a.dataset.stall+'/'+b.dataset.id,Number(b.textContent));
 const available=t=>stock.get(stall.value+'/'+t.dataset.id)||0;
 function filter(){
  const term=q('[type=search]').value.trim().toLowerCase();let shown=0;
  for(const t of all('.tile')){
   const whole=t.dataset.category.toLowerCase().includes('whole');
   t.hidden=(mode!=='All'&&whole!==(mode==='Whole'))||!(t.querySelector('b').textContent+' '+t.querySelector('code').textContent).toLowerCase().includes(term);
   if(!t.hidden)shown++;
   t.querySelector('small').textContent=whole?'WHOLE':'PART';
   t.querySelector('em').textContent=stall.value?available(t)+' kg':'—';
   t.disabled=!!stall.value&&available(t)<=0;
  }
  q('#noMatches').hidden=!!shown;
 }
 function update(){
  sum=0n;let weight=0,valid=cart.size>0&&!!stall.value;
  for(const {t,w,row} of cart.values()){
   const g=grams(w.value),price=cents(t.dataset.price);
   const amount=(BigInt(g)*price+500n)/1000n;
   row.querySelector('strong').textContent=money(amount);
   const error=!g?'Enter a positive weight (up to 3 decimals).':g>Math.round(available(t)*1000)?'Only '+available(t)+' kg available.':'';
   row.querySelector('small').textContent=error;
   if(error)valid=false;
   sum+=amount;weight+=g;
  }
  q('#empty').hidden=!!cart.size;q('#count').textContent=cart.size+(cart.size===1?' item':' items');
  q('#kg').textContent=(weight/1000).toFixed(3)+' kg';q('#total').textContent=money(sum);
  const cash=method.value==='CASH',credit=method.value==='CREDIT';
  q('.total b').textContent=credit?'Amount on credit':'Total to Collect';
  q('#cash').hidden=paid.disabled=!cash;
  customer.hidden=customer.disabled=!credit;
  q('[data-gcash-trigger]').hidden=method.value!=='GCASH';
  const n=cents(paid.value),delta=(n??0n)-sum,short=paid.value!==''&&delta<0n;
  q('#due').textContent=short?'Short by':'Change Due';
  q('#change').textContent=money(!paid.value?0n:short?-delta:delta);
  q('#change').classList.toggle('short',short);
  finish.disabled=busy||!valid||(cash&&(n===null||delta<0n))||(credit&&!customer.value);
 }
 function add(t){
  if(!stall.value){(clerk||stall).focus();note.textContent='Select a cashier and stall first.';return}
  note.textContent='';
  if(cart.has(t)){cart.get(t).w.select();return}
  if(cart.size>=50){note.textContent='Maximum 50 products per ticket.';return}
  const row=document.createElement('article');
  row.innerHTML='<div class="row"><b></b><strong></strong></div><div class="row"><span></span><button type="button">Remove</button></div><div class="weights"><input inputmode="decimal" required> kg <button type="button">+0.5</button><button type="button">+1</button><button type="button">−0.5</button></div><small></small>';
  const title=t.querySelector('b').textContent,w=row.querySelector('input');
  row.querySelector('b').textContent=title;row.querySelector('span').textContent=money(cents(t.dataset.price))+' / kg';
  w.value=Math.min(1,available(t)).toFixed(3);w.setAttribute('aria-label',title+' kg');
  row.querySelector('button').onclick=()=>{cart.delete(t);row.remove();update()};
  row.querySelectorAll('.weights button').forEach((b,i)=>b.onclick=()=>{w.value=(Math.max(0,grams(w.value)+[500,1000,-500][i])/1000).toFixed(3);update()});
  if (f.closest('.phone-sheet')) {
   const weights=row.querySelector('.weights');
   for(const node of [...weights.childNodes])if(node.nodeType===3)node.remove();
   weights.prepend(Object.assign(document.createElement('span'),{textContent:'Weight (kg)'}));
   for (const [label,delta] of [['+2',2000],['Clear',0]]) {
    const button=document.createElement('button');
    button.type='button';button.textContent=label;
    button.onclick=()=>{w.value=delta?((grams(w.value)+delta)/1000).toFixed(3):'';update()};
    row.querySelector('.weights').append(button);
   }
  }
  cart.set(t,{row,w,t});q('.lines').append(row);update();w.select();
 }
 for(const t of all('.tile')){
  t.querySelector('strong').textContent=money(cents(t.dataset.price));t.onclick=()=>add(t);
 }
 q('#clear').onclick=()=>{for(const x of cart.values())x.row.remove();cart.clear();paid.value='';customer.value='';note.textContent='';update()};
 for(const b of all('.tabs button'))b.onclick=()=>{mode=b.textContent;for(const a of all('.tabs button'))a.setAttribute('aria-pressed',a===b);filter()};
 for(const b of all('.quick button'))b.onclick=()=>{paid.value=money(b.textContent==='Exact'?sum:(cents(paid.value)||0n)+BigInt(b.textContent.slice(1))*100n).replace(/[₱,]/g,'');update()};
 function sync(){if(clerk){stall.value=clerk.selectedOptions[0]?.dataset.stall||'';for(const opt of stall.options)opt.disabled=opt.value!==stall.value}filter();update()}
 if(clerk)clerk.onchange=sync;
 q('[type=search]').oninput=filter;
 f.oninput=update;f.onchange=update;
 f.onkeydown=e=>{if(e.key==='Enter'&&e.target.tagName==='INPUT')e.preventDefault()};
 f.onsubmit=async e=>{
  e.preventDefault();update();if(finish.disabled)return;
  const data=new FormData(f);
  if (f.closest('.phone-sheet') && !navigator.onLine) {
   note.textContent='Offline. Save a draft on this phone instead.';return;
  }
  for(const {t,w} of cart.values()){data.append('ids',t.dataset.id);data.append('weights',w.value);data.append('prices',t.dataset.price)}
  busy=true;finish.disabled=true;f.inert=true;note.textContent='Saving ticket…';
  try{
   const r=await fetch(f.action,{method:'POST',body:new URLSearchParams(data),redirect:'error',mode:'same-origin'});
   const result=await r.json();
   if(r.status===400&&result.error){f.dispatchEvent(new CustomEvent('ticket-rejected'));note.textContent=result.error;busy=false;f.inert=false;update();return}
   if(!r.ok||!Array.isArray(result.receipts)||result.receipts.length!==cart.size)throw Error();
   f.dispatchEvent(new CustomEvent('ticket-saved'));
   note.textContent='Saved · Receipts '+result.receipts.map(n=>'#'+n).join(', ');
   finish.textContent='New Sale';finish.type='button';finish.disabled=false;finish.onclick=()=>location.reload();f.inert=false;
   q('.catalog').inert=q('.lines').inert=true;
   for(const el of all('input,select,button'))if(el!==finish)el.disabled=true;f.oninput=f.onchange=null;
  }catch{note.textContent='Save status unknown. Check Sales History before retrying.';for(const el of all('input,select,button'))if(el!==finish)el.disabled=true;finish.textContent='Check Sales History';finish.disabled=false;finish.type='button';finish.onclick=()=>location.assign(document.querySelector('.ticket-page>a').href);f.inert=false;f.oninput=f.onchange=null;f.onsubmit=e=>e.preventDefault()}
 };
 sync();
 return () => Array.from(cart.values(), ({t,w}) => ({
  id:t.dataset.id, name:t.querySelector('b').textContent, weight:w.value, price:t.dataset.price
 }));
}
if (document.querySelector('#ssTicket')) setupTicket(document.querySelector('#ssTicket'));
