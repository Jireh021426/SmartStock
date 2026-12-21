(()=>{
const bell=document.querySelector('.ss-nav-alert');
if(!bell||!HTMLElement.prototype.showPopover||bell.hasAttribute('aria-controls'))return;
const url=new URL(bell.href);
if(url.origin!==location.origin)return;
const box=document.createElement('section');
box.id='ssInbox';box.setAttribute('popover','auto');box.setAttribute('aria-label','Notifications');
box.innerHTML='<div><strong>Notifications</strong><span></span><button type="button" aria-label="Close">×</button></div><div><button>All</button><button>Unread</button><button>Mark shown read</button></div><small role="status"></small><div class="entries"></div><footer><button>See previous notifications</button><a>View all notifications</a></footer>';
document.body.append(box);
const [close,all,unread,mark,more]=box.querySelectorAll('button'),list=box.querySelector('.entries'),msg=box.querySelector('small'),count=box.querySelector('span');
box.querySelector('a').href=url;
bell.setAttribute('aria-controls',box.id);
let busy=false,only=false,page=0,limit=5,rows=[],next=false;
function position(){
 const r=bell.getBoundingClientRect();
 box.style.top=Math.max(8,Math.min(r.bottom+10,innerHeight/3))+'px';
 box.style.right=Math.max(8,Math.min(innerWidth-r.right,innerWidth-box.offsetWidth-8))+'px';
}
function paint(){
 list.replaceChildren();let pending=[];
 for(const item of rows.slice(0,limit)){
 const a=item.querySelector('h2 a'),form=item.querySelector('.nt-read-form');
 if(!a)continue;
 const row=document.createElement('article'),link=document.createElement('a'),meta=document.createElement('small');
 const target=new URL(a.getAttribute('href'),url);
 if(target.origin===location.origin)link.href=target;
 link.textContent=a.textContent;
 meta.textContent=Array.from(item.querySelectorAll('.nt-meta span:not(.nt-key)'),s=>s.textContent.trim()).filter(s=>s&&s!=='-').join(' · ');
 row.append(link,meta);
 if(form){
 pending.push(form);row.className='fresh';
 const btn=document.createElement('button');btn.textContent='Mark as read';btn.disabled=busy;btn.onclick=()=>read([form]);row.append(btn);
 }
 list.append(row);
 }
 mark.disabled=busy||!pending.length;mark.onclick=()=>read(pending);
 more.hidden=limit>=rows.length&&!next;
 all.setAttribute('aria-pressed',!only);unread.setAttribute('aria-pressed',only);
 for(const btn of [more,all,unread])btn.disabled=busy;
 if(!busy&&!rows.length&&!msg.textContent)msg.textContent=only?'No unread notifications.':'No current notifications.';
}
async function request(u,opt){
 const res=await fetch(u,{cache:'no-store',mode:'same-origin',...opt});
 if(!res.ok||new URL(res.url).pathname!==url.pathname)throw Error();
 const doc=new DOMParser().parseFromString(await res.text(),'text/html');
 if(!doc.querySelector('.nt-list')||doc.querySelector('.nt-error'))throw Error();
 return doc;
}
async function load(p=0){
 if(busy)return;
 busy=true;msg.textContent='Loading…';paint();
 try{
 const u=new URL(url);u.searchParams.set('page',p);u.searchParams.set('unreadOnly',only);
 const doc=await request(u);
 const n=parseInt(doc.querySelector('.nt-count').textContent,10);
 count.textContent=n+' unread';bell.dataset.unread=n>0?'yes':'no';bell.setAttribute('aria-label','Notifications, '+n+' unread');
 rows=(p?rows:[]).concat([...doc.querySelectorAll('.nt-item')]);page=p;
 next=[...doc.querySelectorAll('.nt-pagination a')].some(a=>Number(new URL(a.getAttribute('href'),url).searchParams.get('page'))>p);
 if(p)limit+=5;msg.textContent='';
 }catch{msg.textContent='Could not load updates. Open the full list below.'}
 finally{busy=false;paint()}
}
async function read(forms){
 if(busy)return;
 busy=true;paint();msg.textContent='Updating…';
 let failed=false;
 try{
 for(const f of forms){
 const endpoint=new URL(f.getAttribute('action'),url);
 if(endpoint.href!==url.href+'/event')throw Error();
 const data=new URLSearchParams(new FormData(f));data.set('action','READ');
 await request(endpoint,{method:'POST',body:data});
 }
 }catch{failed=true}
 busy=false;limit=5;await load();
 if(failed)msg.textContent='Some updates failed. Check the full list.';
}
function reset(filter){if(busy)return;only=filter;rows=[];limit=5;next=false;list.scrollTop=0;load()}
all.onclick=()=>reset(false);unread.onclick=()=>reset(true);
more.onclick=()=>{if(limit<rows.length){limit+=5;paint()}else load(page+1)};
close.onclick=()=>{box.hidePopover();bell.focus()};
bell.onclick=e=>{
 if(e.ctrlKey||e.metaKey||e.shiftKey||e.altKey)return;
 e.preventDefault();document.querySelector('.topbar-profile')?.removeAttribute('open');
 box.togglePopover();position();if(box.matches(':popover-open')){reset(false);close.focus()}
};
box.ontoggle=()=>bell.setAttribute('aria-expanded',box.matches(':popover-open'));
window.addEventListener('resize',()=>{if(box.matches(':popover-open'))position()});
bell.setAttribute('aria-expanded','false');
if(bell.getBoundingClientRect().width)document.body.classList.add('ss-bell-ready');
if(document.body.matches('.dashboard-screen'))load();
})();
