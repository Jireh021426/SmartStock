(()=>{
 const $=id=>document.getElementById(id);
 const form=$('saleEntryForm'),select=$('productId'),find=$('posFind'),grid=$('posProducts'),cash=$('posTender');
 if(!form||!select||!find||!cash)return;
 const choices=Array.from(select.options).filter(o=>o.value&&!o.disabled&&!o.hidden);
 let category='';
 function button(parent,label,fn){
  const b=document.createElement('button');b.type='button';b.textContent=label;b.onclick=fn;parent.append(b);return b;
 }
 for(const cat of ['',...new Set(choices.map(o=>o.dataset.category).filter(Boolean))]){
  const b=button($('posCategories'),cat||'All',()=>{category=cat;render()});b.dataset.cat=cat;
 }
 const peso=new Intl.NumberFormat('en-PH',{style:'currency',currency:'PHP'});
 function render(){
  grid.replaceChildren();
  for(const b of $('posCategories').children)b.setAttribute('aria-pressed',b.dataset.cat===category);
  for(const o of choices){
   const d=o.dataset;
   if((category&&category!==d.category)||!(o.text+' '+d.sku).toLowerCase().includes(find.value.trim().toLowerCase()))continue;
   const b=button(grid,d.productName,()=>{
    select.value=o.value;select.dispatchEvent(new Event('change',{bubbles:true}));$('weightKg').focus();
   });
   const price=document.createElement('strong');price.textContent=peso.format(Number(d.price))+'/kg';b.append(price);
   b.setAttribute('aria-pressed',o.selected);
  }
  if(!grid.childElementCount)grid.textContent='No matching products';
 }
 find.oninput=render;select.addEventListener('change',render);
 find.onkeydown=e=>{if(e.key==='Enter')e.preventDefault()};
 function cents(s){
  if(!/^\d{1,14}(\.\d{1,2})?$/.test(s))return null;
  const [a,b='']=s.split('.');return BigInt(a)*100n+BigInt(b.padEnd(2,'0'));
 }
 const due=()=>cents($('summaryTotal').textContent.replace(/[₱,\s]/g,''));
 function decimal(n){return String(n/100n)+'.'+String(n%100n).padStart(2,'0')}
 function update(){
  const active=form.elements.paymentMethod.value==='CASH';
  $('posCash').hidden=!active;cash.disabled=!active;
  const total=due(),paid=cents(cash.value.trim());
  let error='',text='';
  if(active&&cash.value){
   if(paid===null)error='Enter cash with up to two decimal places.';
   else if(total!==null){
    if(paid<total)error='Short by ₱'+decimal(total-paid);
    else text='Change ₱'+decimal(paid-total);
   }
  }
  cash.setCustomValidity(error);$('posChange').textContent=error||text;
  $('posChange').classList.toggle('short',!!error);
 }
 for(const v of [0,50,100,500,1000])button($('posQuick'),v?'+'+v:'Exact',()=>{
  const n=v?(cents(cash.value)||0n)+BigInt(v)*100n:due();
  if(n!==null){cash.value=decimal(n);cash.dispatchEvent(new Event('input',{bubbles:true}))}
 });
 form.addEventListener('input',update,true);form.addEventListener('change',update,true);
 new MutationObserver(()=>{update();cash.dispatchEvent(new Event('change',{bubbles:true}))}).observe($('summaryTotal'),{childList:true,characterData:true,subtree:true});
 render();$('posCatalog').hidden=false;update();
})();
