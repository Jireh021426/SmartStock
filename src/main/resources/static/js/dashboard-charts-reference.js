(() => {
const money = new Intl.NumberFormat('en-PH',{style:'currency',currency:'PHP'});
const compact = new Intl.NumberFormat('en-PH',{style:'currency',currency:'PHP',notation:'compact',maximumFractionDigits:1});
const el=(tag,cls,txt)=>{const n=document.createElement(tag);if(cls)n.className=cls;if(txt!==undefined)n.textContent=txt;return n;};
function bars(target,series){
 if(!target||!series.length)return;
 const max=Math.max(0,...series.map(p=>p.value)), min=Math.min(0,...series.map(p=>p.value));
 const range=max-min||1; const zero=max/range*100;
 target.replaceChildren();target.hidden=false;target.classList.add('ss-new-bars');
 const axis=el('div','ss-bar-axis');for(let i=0;i<=4;i++)axis.append(el('span','',compact.format(max-range*i/4)));
 const scroll=el('div','ss-bar-scroll'), plot=el('div','ss-bar-plot');plot.style.gridTemplateColumns=`repeat(${series.length},minmax(32px,1fr))`;
 for(const p of series){const col=el('div','ss-bar-col');const b=el('div','ss-bar-mark');b.style.top=(p.value>=0?zero-p.value/range*100:zero)+'%';b.style.height=Math.abs(p.value)/range*100+'%';b.tabIndex=0;b.setAttribute('aria-label',p.label+': '+money.format(p.value));b.append(el('span','ss-bar-tip',money.format(p.value)));col.append(b,el('span','ss-bar-label',p.label));plot.append(col);}
 scroll.append(plot);target.append(axis,scroll);
}
window.renderDashboardBars=(target,series)=>bars(target,series);
const rows=id=>Array.from(document.querySelectorAll('#'+id+' tr'),r=>({label:r.cells[0].textContent,value:Number(r.dataset.value)})).filter(p=>Number.isFinite(p.value));
function init(){bars(document.getElementById('locationBars'),rows('locationChartRows'));const target=document.getElementById('productDonut'),data=rows('productChartRows');if(!target||!data.length)return;const total=data.reduce((a,p)=>a+p.value,0);if(total<=0||data.some(p=>p.value<0))return;const colors=['#1746a2','#0b7285','#4b86e8','#9cc2fb','#64748b','#166a4a','#a16207'];let offset=0;const stops=[];const legend=el('div','ss-donut-legend');data.forEach((p,i)=>{const color=colors[i%colors.length],end=offset+p.value/total*100;stops.push(`${color} ${offset}% ${end}%`);offset=end;const row=el('div','ss-donut-row');const dot=el('span','ss-donut-dot');dot.style.background=color;row.append(dot,el('span','',p.label),el('strong','',money.format(p.value)),el('span','', (p.value/total*100).toFixed(1)+'%'));legend.append(row);});const ring=el('div','ss-donut-ring');ring.style.background=`conic-gradient(${stops.join(',')})`;const center=el('div','ss-donut-center');center.append(el('span','','Total'),el('strong','',compact.format(total)));ring.append(center);target.append(ring,legend);target.hidden=false;}
if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',init);else init();
})();