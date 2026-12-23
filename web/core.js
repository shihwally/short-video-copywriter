'use strict';
const $=s=>document.querySelector(s), $$=s=>Array.from(document.querySelectorAll(s));
const esc=v=>String(v==null?'':v).replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const val=id=>document.getElementById(id)?.value||'';
const env=Boolean(window.Workstation?.post);
const pending=new Map();
let seq=0,epoch=0,items=[],timer=0,route='home',arg='',stack=[],forms=[],materials=[],stock=[],chosenFiles=[],recording=false,recorder=null,server='',me=null,settings={},category='热门',histGroup='all',materialGroup='全部',historyOffset=0,searchText='',latest=null,currentEdit='',pendingTask=null,formValues={},busy=false,currentQr=null,offline=false;
const localName=k=>'yg.'+(env&&['customWords','frequent','autosave'].includes(k)&&mobileLocal()?'phone.':'')+k;
const local={get:(k,fb='')=>localStorage.getItem(localName(k))??fb,
  set:(k,v)=>localStorage.setItem(localName(k),v),
  drop:k=>localStorage.removeItem(localName(k))};
const authorized=()=>!!me;
let toastTimer;
function toast(txt){clearTimeout(toastTimer);$('#toast').textContent=txt;toastTimer=setTimeout(()=>$('#toast').textContent='',3800)}
function bridge(action,data={}){
  return new Promise((ok,fail)=>{
    const id=++seq;pending.set(id,{ok,fail});
    try{window.Workstation.post(JSON.stringify({id,action,data}))}catch(err){pending.delete(id);fail(err)}
  })
}
window.nativeReply=function(id,response){
  const p=pending.get(id);if(!p)return;
  pending.delete(id);
  if(response.error){const err=new Error(response.error);err.status=response.status||0;p.fail(err)}
  else p.ok(response.data);
};
window.nativeProgress=(pct)=>{const p=$('#uploading');if(p)p.textContent=(mobileLocal()?'正在读取手机文件 ':'上传到你的电脑 ')+pct+'%'};
function sessionHeaders(){
  const key=local.get('token');
  return key?{'Authorization':'Bearer '+key}:{};
}
async function api(op,data={}){
  try{
    if(env)return await bridge('api',{op,body:data});
    const resp=await fetch('/api/'+op,{method:'POST',headers:{'Content-Type':'application/json',...sessionHeaders()},body:JSON.stringify(data)});
    const result=await resp.json();
    if(!resp.ok){const e=new Error(result.error||'后台没有完成请求');e.status=resp.status;throw e}
    if(result.token)local.set('token',result.token);
    return result;
  }catch(err){
    if(err.status===401){
      if(['form','tool','draft'].includes(route))loginReturn=saveView();
      clearUser();if(route!=='connect'&&route!=='login')go('connect')
    }
    if(err.name==='TypeError'&&/fetch/i.test(err.message))throw new Error('无法连接工作室，请确认电脑后台已启动。');
    throw err;
  }
}
async function updateMe(){
  const data=await api('profile');
  useSession(data.user);settings=data.settings;return me;
}
function checkAuth(){
  if(me)return true;
  if(env&&mobileLocal()){later(updateMe().then(()=>render()));return false}
  if(['form','tool','draft'].includes(route))loginReturn=saveView();
  go('connect');return false;
}
async function openUrl(url){
  if(!/^https:\/\//i.test(url))throw new Error('请使用 HTTPS 链接。');
  if(env)return bridge('open',{url});
  window.open(url,'_blank','noopener,noreferrer');
}
async function putClip(text){
  if(!text.trim())return toast('没有可复制的内容');
  if(env)await bridge('copy',{text});
  else await navigator.clipboard.writeText(text);
  toast('已复制');
}
async function getClip(){
  try{return env?(await bridge('paste')).text:await navigator.clipboard.readText()}
  catch{throw new Error('请长按输入框，选择粘贴。')}
}
async function shareText(text){
  if(env)return bridge('share',{text});
  if(navigator.share)return navigator.share({text});
  await putClip(text)
}
const localUrls=[];
let previewRequest=new AbortController();
function clearPreviews(){
  previewRequest.abort();previewRequest=new AbortController();
  for(const elem of $$('audio.visual,video.visual')){elem.pause();elem.removeAttribute('src');elem.load()}
  while(localUrls.length)URL.revokeObjectURL(localUrls.pop())
}
async function mobilePreview(el,url,size){
  const signal=previewRequest.signal;
  if(env&&['VIDEO','AUDIO'].includes(el.tagName)){
    // A playing file can still fail in the embedded browser's blob decoder.
    // Retry the app's range reader, then keep the same native playback action.
    const frame=el.closest('.inline-player');
    if(frame){
      let retried=false;
      const recover=()=>{
        if(signal.aborted||!el.isConnected||!el.getAttribute('src'))return;
        if(!retried&&el.src.startsWith('blob:')){
          retried=true;
          el.src=url;
          el.load();
          return
        }
        el.removeEventListener('error',recover);
        const key=frame.dataset.item;
        const label=el.getAttribute('aria-label')||'播放';
        frame.innerHTML=previewTag(el.tagName.toLowerCase(),key,label,url,0)
      };
      el.addEventListener('error',recover,{signal})
    }
  }
  if(size<=0||size>32*1024*1024||el.tagName==='IMG'){el.src=url;return}
  try{
    const r=await fetch(url,{signal,cache:'no-store'});
    if(!r.ok)throw new Error('无法读取媒体。');
    const file=await r.blob();
    if(file.size!==size)throw new Error('文件未完整传入。');
    if(signal.aborted||!el.isConnected)return;
    const src=URL.createObjectURL(file);localUrls.push(src);el.src=src
  }catch(e){if(!signal.aborted&&el.isConnected)el.src=url}
}
async function binary(path){
  const r=await fetch('/api/'+path,{headers:sessionHeaders()});
  if(!r.ok)throw new Error('无法读取文件，请重试。');
  const url=URL.createObjectURL(await r.blob());localUrls.push(url);return url
}
async function download(path,name){
  if(env)return bridge('download',{path,name});
  const a=document.createElement('a');a.href=await binary(path);a.download=name;
  document.body.appendChild(a);a.click();a.remove();toast('已开始下载')
}
async function showMedia(){
  const snapshot=epoch;
  for(const el of $$('[data-preview]')){
    if(snapshot!==epoch)return;
    const key=el.dataset.preview;
    try{
      if(env)await mobilePreview(el,'/stream/'+key,Number(latest.files.find(f=>f.id===key)?.size||0));
      else el.src=await binary('media/'+key)
    }
    catch{el.replaceWith('预览失败，可下载后查看。')}
  }
}
function btn(action,label,cls='',ico='',value=''){
  return `<button type="button" data-act="${esc(action)}" data-value="${esc(value)}" class="${cls}">${ico?icon(ico,18):''}${esc(label)}</button>`
}
const jump=(page,label,cls='',ico='')=>btn('go',label,cls,ico,page);
const shortcut=(key,label,cls='',ico='')=>btn('tool',label,cls,ico,key);
const square=(act,ico,label,value='',cls='')=>`<button type="button" class="square ${cls}" data-act="${act}" data-value="${esc(value)}" aria-label="${esc(label)}" title="${esc(label)}">${icon(ico)}</button>`;
const field=(label,body,tip='')=>`<div class="field"><div class="label">${esc(label)}${tip?'<small>'+esc(tip)+'</small>':''}</div>${body}</div>`;
const input=(id,ph='',v='',type='text',ext='')=>`<input type="${type}" id="${id}" placeholder="${esc(ph)}" aria-label="${esc(ph||id)}" value="${esc(v)}" ${ext}>`;
function textarea(id,ph,v='',limit=200000,cls=''){
  return `<textarea id="${id}" class="${cls}" maxlength="${limit}" placeholder="${esc(ph)}" aria-label="${esc(ph)}" spellcheck="false">${esc(v)}</textarea>
  <div class="toolbar">${btn('paste','粘贴','','clipboard',id)}${btn('clear','清空','','',id)}
    <span class="count" data-count="${id}">${v.length} / ${limit}</span></div>`
}
function choices(id,opts,selected,multiline=false){
  let cur=selected||opts[0],custom=opts.includes('自定义')&&!opts.includes(cur);
  return `<div class="picks" id="${id}" data-current="${esc(custom?'自定义':cur)}">${opts.map(v=>btn('choose',v,'choice '+((custom?v==='自定义':v===cur)?'on':''),'',v)).join('')}</div>`+
   (opts.includes('自定义')?`<div class="custom" ${custom||cur==='自定义'?'':'hidden'}>${input(id+'_extra','请输入自定义选项',custom?cur:'','text','maxlength="20"')}</div>`:'')
}
function choice(id){const v=document.getElementById(id)?.dataset.current;return v==='自定义'?val(id+'_extra').trim():v}
const date=v=>new Date(v*1000).toLocaleString('zh-CN',{month:'short',day:'numeric',hour:'2-digit',minute:'2-digit',hour12:false});
const dateOnly=v=>new Date(v*1000).toLocaleDateString('zh-CN');
function fileDate(d=new Date()){
  return [d.getFullYear(),String(d.getMonth()+1).padStart(2,'0'),String(d.getDate()).padStart(2,'0')].join('-')
}
const sizeOf=n=>n<1048576?(n/1024).toFixed(1)+' KB':(n/1048576).toFixed(1)+' MB';
function menuRow(key,title,ico='next',value='',op='go'){
  return `<button class="listrow" data-act="${op}" data-value="${esc(key)}">${icon(ico,20)}<span class="grow">${esc(title)}</span>${value?'<span class="value">'+esc(value)+'</span>':''}${icon('next',15)}</button>`
}
const head=(title,side='')=>`<div class="hgroup"><h2>${esc(title)}</h2>${side}</div>`;
const empty=(label,tip='',action='',ico='inbox')=>`<div class="empty">${icon(ico,35)}<h3>${esc(label)}</h3><p>${esc(tip)}</p>${action}</div>`;
const chips=(values,current,action)=>`<div class="chips">${values.map(k=>btn(action,k,'chip '+(current===k?'on':''),'',k)).join('')}</div>`;
function dialog(title,body){$('#sheet').innerHTML=`<section class="dialog" role="dialog" aria-modal="true" aria-label="${esc(title)}"><div class="between"><h2>${esc(title)}</h2>${square('dismiss','close','关闭')}</div>${body}</section>`}
function confirmAction(title,note,op,value='',yes='确认'){
  dialog(title,`<p>${esc(note)}</p><div class="actions">${btn('dismiss','取消','outline')}${btn(op,yes,'danger','',value)}</div>`)
}
function hide(){$('#sheet').replaceChildren()}
function page(title,body,side=''){
  const tab=['home','create','mine'].includes(route);
  const dock=tab?`<nav class="footnav" aria-label="功能导航">${[['home','首页'],['create','创作'],['mine','我的']].map(([id,t])=>`<button data-act="go" data-value="${id}" class="${id===route?'selected':''}">${icon(id,23)}${t}</button>`).join('')}</nav>`:'';
  $('#app').innerHTML=`<header class="top ${tab?'home':''}"><div>${tab?'':square('back','back','返回','','back')}</div><h1>${esc(title)}</h1><div>${side}</div></header><main class="main">${body}</main>${dock}`;
  document.title=title+' · 短视频文案'
}
function saveView(){
  const v={};
  for(const e of $$('#app textarea,#app input:not([type=file]):not([type=password]),#app select')){
    if(e.id&&e.type!=='password'&&!['code','pin','captcha','phone1'].includes(e.id))v[e.id]=e.value
  }
  return {route,arg,y:scrollY,v,choices:Object.fromEntries($$('#app .picks').map(el=>[el.id,el.dataset.current])),languages:Object.fromEntries($$('#app [data-act="lang"]').map(el=>[el.dataset.value,el.textContent])),files:chosenFiles}
}
function restoreView(record){
  if(!record)return;
  for(const [id,v] of Object.entries(record.choices)){
    const e=document.getElementById(id);
    if(e){const b=Array.from(e.children).find(t=>t.dataset.value===v);if(b)choose(b)}
  }
  for(const [id,value] of Object.entries(record.v)){
    const e=document.getElementById(id);if(e){e.value=value;count(e)}
  }
  for(const [id,value] of Object.entries(record.languages||{})){
    const el=$('[data-act="lang"][data-value="'+id+'"]');if(el)el.textContent=value
  }
  if($('#speedVal'))$('#speedVal').textContent=Number(val('speed')).toFixed(2)+'×';
  if(route==='create')refreshForms();
  if(route==='materials'&&val('query'))later(renderMaterials());
  if(route==='history'&&val('query')){historyOffset=0;later(refreshHistory())}
  if(record.files?.length&&$('#files')){chosenFiles=record.files;showFiles()}
  window.scrollTo(0,record.y||0)
}
function go(name,parameter='',replace=false){
  if(recording&&name!==route){toast('请先结束录音。');return}
  hide();
  if(['home','create','mine'].includes(name)){stack=[];loginReturn=null}
  else if(!replace&&route!=='loading')stack.push(saveView());
  if(stack.length>16)stack.shift();
  route=name;arg=parameter;chosenFiles=[];render()
}
function back(){
  if($('#sheet').children.length){hide();return true}
  if(recording){toast('请先结束录音。');return true}
  if(!stack.length&&route==='connect'&&pairReturnMode){
    const mode=pairReturnMode;pairReturnMode='';requestedAuto=false;later(changeMode(mode));return true
  }
  if(!stack.length){if(route!=='home'){go('home');return true}return false}
  const last=stack.pop();route=last.route;arg=last.arg;chosenFiles=last.files||[];render(last);return true
}
window.wenanBack=()=>back();
function later(task){task.catch(e=>{if(e.name!=='AbortError')toast(e.message||'操作失败，请重试。')})}
function count(e){if(!e?.id)return;const out=document.querySelector(`[data-count="${e.id}"]`);if(out)out.textContent=e.value.length+' / '+e.maxLength}
function choose(button){
  const p=button.parentElement;
  for(const item of p.children)item.classList.toggle('on',item===button);
  p.dataset.current=button.dataset.value;
  if(p.nextElementSibling?.classList.contains('custom'))p.nextElementSibling.hidden=p.dataset.current!=='自定义'
}
function loading(title='正在加载'){page(title,'<section class="panel"><progress></progress></section>')}
async function render(record){
  const snapshot=++epoch;
  clearTimeout(timer);clearPreviews();window.scrollTo(0,0);
  try{
    switch(route){
      case 'home':home();break;
      case 'create':creation();break;
      case 'form':formPage(arg);break;
      case 'tool':toolPage(arg);break;
      case 'documents':documentsPage();break;
      case 'welcome':welcomePage();break;
      case 'modes':await modesPage(snapshot);break;
      case 'materials':await libraryPage(snapshot);break;
      case 'jobs':await jobsPage(snapshot);break;
      case 'task':await progressPage(snapshot);break;
      case 'history':await historyPage(snapshot);break;
      case 'result':await resultPage(snapshot);break;
      case 'draft':draftPage();break;
      default:await accountPage(snapshot);
    }
    if(snapshot===epoch)restoreView(record)
  }catch(e){
    if(snapshot!==epoch)return;
    page('暂时无法打开',empty(mobileLocal()?'处理遇到问题':'请检查连接',e.message,btn('retry','重试','primary')+' '+(env?jump('modes','运行模式','second'):jump('connect','连接工作室','second')),'device'))
  }
}
