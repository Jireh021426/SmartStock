(()=>{
 const el=id=>document.getElementById(id);
 const username=el('profile-user')?.value;
 if(!username)return;
 const key='smartstock.profile.v2:'+username;
 const name=el('profile-name'), file=el('profile-file'),save=el('profile-save');
 const note=text=>el('profile-note').textContent=text;
 let photo='';
 function render(label,picture,preview=false){
  const targets=[el('profile-avatar')];
  if(!preview){
   el('profile-label').textContent=label;
   targets.push(...document.querySelectorAll('.topbar-profile .ss-avatar'));
  }
  for(const target of targets){
   target.textContent=Array.from(label)[0].toUpperCase();
   if(picture){
    const img=new Image();img.alt='';img.src=picture;target.replaceChildren(img);
   }
  }
  el('profile-remove').hidden=!picture;
 }
 try{
  const data=JSON.parse(localStorage.getItem(key)||'{}');
  if(typeof data.label==='string'&&data.label.trim())name.value=data.label;
  if(typeof data.photo==='string'&&data.photo.startsWith('data:image/jpeg;base64,'))photo=data.photo;
 }catch{note('Browser storage unavailable.')}
 render(name.value||username,photo);
 el('profile-add').onclick=()=>file.click();
 el('profile-remove').onclick=()=>{photo='';render(name.value.trim()||username,photo,true);note('Save to remove your picture.')};
 file.onchange=async()=>{
  const f=file.files[0];if(!f)return;file.value='';
  if(!['image/png','image/jpeg','image/webp'].includes(f.type)||f.size>5242880)return note('Select a PNG, JPEG or WebP up to 5 MB.');
  const controls=[save,el('profile-add'),el('profile-remove')];
  controls.forEach(b=>b.disabled=true);
  try{
   const img=await createImageBitmap(f),c=document.createElement('canvas'),s=Math.min(img.width,img.height);
   c.width=c.height=192;c.getContext('2d').drawImage(img,(img.width-s)/2,(img.height-s)/2,s,s,0,0,192,192);
   img.close();photo=c.toDataURL('image/jpeg',.85);render(name.value.trim()||username,photo,true);note('Save to keep this picture in this browser.');
  }catch{note('Unable to read that picture.')}finally{controls.forEach(b=>b.disabled=false)}
 };
 save.onclick=()=>{
  const label=name.value.trim()||username;
  try{
   if(label===username&&!photo)localStorage.removeItem(key);
   else localStorage.setItem(key,JSON.stringify({label,photo}));
  }catch{return note('Could not save. Check browser storage.')}
  name.value=label;render(label,photo);note('Saved in this browser only.');
 };
})();
