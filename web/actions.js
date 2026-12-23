'use strict';
let docFilter='',recordTimer,recordingAt=0,activeStream,cachedUpload=new WeakMap(),loginReturn=null;
const fileNameBase=s=>s.replace(/[\\/:*?"<>|\r\n]/g,'_').slice(0,68)||'短视频文案';
function selectFiles(files){
  const arr=Array.from(files);
  if(!arr.length)return;
  if(arg==='join')chosenFiles=chosenFiles.concat(arr).slice(0,8);
  else chosenFiles=arr.slice(0,1);
  showFiles()
}
async function pickFiles(camera=false,filter=''){
  if(env){
    const files=await bridge(camera?'camera':'pick',{type:filter||accepts[arg],multi:arg==='join'});
    selectFiles(files);return
  }
  const picker=$('#picker');
  picker.value='';picker.accept=filter||accepts[arg];picker.multiple=arg==='join';
  if(camera)picker.setAttribute('capture','environment');else picker.removeAttribute('capture');
  picker.onchange=()=>selectFiles(picker.files);
  picker.click()
}
async function recordAudio(){
  const el=$('#record'),status=$('#recordTime');
  if(!recording){
    if(dictation.ready()&&!checkAuth())return;
    const options=dictation.begin();if(!options)return;
    recording=true;
    try{
      if(env)await bridge('recordStart',options);
      else{
        if(!navigator.mediaDevices?.getUserMedia||!window.MediaRecorder)throw new Error('此浏览器不支持录音，请使用手机录音或导入音频。');
        const stream=activeStream=await navigator.mediaDevices.getUserMedia({audio:true});
        if(options.live)await dictation.pipe(stream);
        const mic=recorder=new MediaRecorder(stream),chunks=[];
        mic.ondataavailable=e=>{if(e.data.size)chunks.push(e.data)};
        mic.onstop=()=>{
          stream.getTracks().forEach(t=>t.stop());
          const ext=mic.mimeType.includes('mp4')?'m4a':mic.mimeType.includes('ogg')?'ogg':'webm';
          if(el.isConnected&&mic===recorder)selectFiles([Object.assign(new File(chunks,'我的录音.'+ext,{type:mic.mimeType}),{recorded:true})])
        };
        mic.start(500)
      }
    }catch(e){
      recording=false;activeStream?.getTracks().forEach(t=>t.stop());await dictation.end(true);throw e
    }
    recording=true;recordingAt=Date.now();
    el.textContent='结束录音';el.classList.replace('primary','danger');
    status.textContent='正在录音 0:00';
    recordTimer=setInterval(()=>{
      const s=Math.floor((Date.now()-recordingAt)/1000);
      status.textContent='正在录音 '+Math.floor(s/60)+':'+String(s%60).padStart(2,'0');
      if(s>=7200)later(recordAudio())
    },400)
  }else{
    recording=false;clearInterval(recordTimer);
    el.textContent='重新录音';el.classList.replace('danger','primary');status.textContent='录音已结束';
    try{if(env)selectFiles([await bridge('recordStop')]);else recorder.stop()}
    finally{await dictation.end()}
  }
}
async function upload(f){
  if(cachedUpload.has(f))return cachedUpload.get(f);
  let file;
  if(env)file=await bridge('upload',{id:f.id});
  else{
    const result=await fetch('/api/upload',{method:'POST',body:f,headers:{'Content-Type':'application/octet-stream','X-Filename':encodeURIComponent(f.name),...sessionHeaders()}});
    file=await result.json();if(!result.ok)throw new Error(file.error||'上传失败。')
  }
  cachedUpload.set(f,file.id);return file.id
}
window.recordingEnded=file=>{
  recording=false;clearInterval(recordTimer);
  later(dictation.end());
  const el=$('#record'),status=$('#recordTime');
  if(el){el.textContent='重新录音';el.classList.replace('danger','primary')}
  if(status)status.textContent=file?'已停止录音，录音已保留':'录音未保存，请重试';
  if(file)selectFiles([file])
};
async function submit(b,savedFiles=[],singleLink=false){
  if(!checkAuth())return;
  if(busy)return toast('上个任务正在提交，请稍等。');
  if(recording)return toast('请先结束录音。');
  busy=true;const here=epoch;
  try{
    if(savedFiles.length){
      b.uploads=[];
      for(const file of savedFiles){
        if($('#uploading'))$('#uploading').textContent=mobileLocal()?'正在读取手机文件…':'正在发送到工作室…';
        b.uploads.push(await upload(file))
      }
    }
    const job=singleLink?await api('single_link',{text:b.text}):await api('submit',b);
    pendingTask={id:job.id,body:b,singleLink};
    if(here===epoch)go('task',job.id,route==='task');
    else toast('任务已提交，可以到「我的」查看进度。')
  }finally{busy=false;if($('#uploading'))$('#uploading').textContent=''}
}
// Scope undo to this one input. Do not keep clipboard text in history or local storage.
const previousShare=new WeakMap();
function isShareInput(el){
  return el&&el.id==='sourceText'&&route==='tool'&&(arg==='link_media'||arg==='link_text')&&$('#sharedSource');
}
function replaceShare(el,text){
  if(el.maxLength>0&&text.length>el.maxLength){toast('分享内容过长，请单独复制完整网址。');return}
  const old=el.value;
  if(old===text)return;
  el.value=text;
  el.dispatchEvent(new Event('input',{bubbles:true}));
  if(old.trim()){
    previousShare.set(el,old);
    $('#sharedSource').insertAdjacentHTML('afterbegin',btn('undoShare','撤销替换','plain small'));
  }
}
function pasteShare(el,text){
  if(!isShareInput(el))return false;
  if(el.maxLength>0&&text.length>el.maxLength){
    toast('分享内容过长，请单独复制完整网址。');return true;
  }
  if(!shareURLs(text).length)return false;
  if(shareURLs(el.value).length){
    replaceShare(el,text);
    return true;
  }
  if(el.maxLength>0&&el.value.length-el.selectionEnd+el.selectionStart+text.length>el.maxLength){
    toast('分享内容过长，请先清空或单独复制完整网址。');return true;
  }
  return false;
}
function runTool(toAlbum=false){
  const k=arg;
  const data={task:k,text:val('sourceText'),options:{}},o=data.options;
  if((k==='link_media'||k==='link_text')&&shareURLs(data.text).length>1){
    const first=$('#sharedSource [data-act="pickShareURL"]');
    first?.focus();
    $('#sharedSource')?.scrollIntoView({block:'center'});
    throw new Error('分享里有多个网址，请先选择要处理的那一条。');
  }
  if(toAlbum===true){
    if(k!=='link_media'||!mobileLocal()||phoneState.mode!=='phone')throw new Error('请切换到手机模式。');
    o.toAlbum=true
  }
  if($('#asrTerms'))o.terms=val('asrTerms').trim();
  if(accepts[k]&&!chosenFiles.length)throw new Error('请先选择文件。');
  if(k==='join'&&chosenFiles.length<2)throw new Error('请选择至少两个视频。');
  if(!accepts[k]&&!data.text.trim())throw new Error('请先输入内容。');
  switch(k){
    case 'ocr':o.mode=choice('ocrMode')==='手写识别'?'hand':'normal';break;
    case 'caption':o.style=val('style');break;
    case 'tts':o.voice=({'女声 · 清朗':1,'女声 · 柔和':2,'男声 · 沉稳':3,'英语女声':0})[choice('voice')];o.speed=val('speed');break;
    case 'trim':o.from=val('from');o.to=val('to');break;
    case 'watermark':o.mark=val('mark');break;
    case 'keywords':case 'summary':o.count=val('quantity');break;
    case 'translate':
      o.source=$('[data-value="source"]').textContent;o.target=$('[data-value="target"]').textContent;break;
    case 'compare':o.second=val('secondText');break;
    case 'rewrite':o.mode=choice('rewriteMode')==='基础改写'?'basic':'advanced';o.style=choice('style');break;
    case 'censor':local.set('customWords',val('customWords'));o.custom=val('customWords').split(/[,，、\s]+/).filter(Boolean);break
  }
  return submit(data,chosenFiles.slice())
}
function openTool(k,text=''){
  hide();currentEdit=text;
  if(k==='materials'){go('materials');return}
  if(k==='write'||k==='continue'){
    const key=k==='write'?'write_universal':'sequel_ai';
    const row=forms.find(a=>a.key===key);
    if(text)formValues[key]={[row.fields.find(d=>d.type==='body').name]:text};
    currentEdit='';go('form',key)
  }else go('tool',k)
}
function language(field){
  dialog('选择语言',`<input id="langSearch" placeholder="搜索或输入语言名称" aria-label="搜索语言"><div id="languageList" class="flow gap"></div>`);
  const renderList=()=>{
    const q=val('langSearch').trim().slice(0,30);
    const list=langs.filter(v=>(field==='source'||v!=='自动识别')&&v.includes(q));
    if(q&&!list.includes(q)&&q!=='自动识别')list.unshift(q);
    $('#languageList').innerHTML=list.map(v=>btn('pickLanguage',v,'choice','',field+'|'+v)).join('')
  };
  $('#langSearch').oninput=renderList;renderList()
}
function clearUser(){
  me=null;latest=null;items=[];stack=[];formValues={};pendingTask=null;cachedUpload=new WeakMap();chosenFiles=[];currentEdit='';
  offline=false;docEntries=[];settings={};materials=stock;materialGroup='全部';histGroup='all';
  local.drop('token');local.drop('customWords');local.drop('frequent');local.drop('autosave')
}
function signedIn(destination){
  pairReturnMode='';requestedAuto=false;
  const r=loginReturn;loginReturn=null;
  if(!r)return go(destination);
  stack=[];route=r.route;arg=r.arg;chosenFiles=r.files||[];hide();render(r);
  toast('连接成功，已保留刚才的输入，请核对后提交。')
}
function useSession(user){
  if(me&&me.id!==user.id){
    const session=local.get('token'),config=settings;
    clearUser();settings=config;
    if(!env&&session)local.set('token',session)
  }
  me=user;offline=false
}
async function applyServer(cfg,alsoPair=true){
  if(alsoPair&&!/^[0-9]{8}$/.test(String(cfg.code)))throw new Error('请输入管理页显示的 8 位配对码。');
  if(env){
    const target=await bridge('connect',{server:cfg.server,pin:cfg.pin});
    if(me&&!target.connected)clearUser();
    server=target.server;currentQr=target
  }
  settings=await api('config');
  if(alsoPair){
    const info=await api('pair',{code:String(cfg.code)});
    useSession(info.user);
    if(await afterPair())return;
    toast('配对成功');signedIn('home')
  }
}
function pairingInfo(o){
  if(!o||o.type!=='wenan-auth-v1'||!o.pin||!o.server||!o.code)throw new Error('请扫描工作室管理页里的连接码。');
  currentQr=o;dialog('核对连接地址',`<p>只连接由你控制或信任的工作室。</p><p class="note gap">${esc(o.server)}</p>
    <p class="hint mono">证书 · ${esc(o.pin.slice(0,16))}…${esc(o.pin.slice(-8))}</p>
    <div class="actions">${btn('dismiss','取消','outline')+btn('confirmQr','连接并配对','primary')}</div>`)
}
async function authenticate(mode){
  const body={login:val('login').trim(),password:val('pass'),old_password:val('oldPass'),code:val('code'),captcha_key:captchaKey,captcha:val('captcha')};
  if(['sms','register'].includes(mode)&&!$('#accept')?.checked)throw new Error('请先阅读并决定是否同意使用约定和隐私说明。');
  if(!['login','sms'].includes(mode)&&body.password!==val('repeatPass'))throw new Error('两次输入的密码不同。');
  if(mode==='sms'){body.phone=val('phone1');body.code=val('smsCode')}
  try{
    const r=await api(mode==='sms'?'sms_login':mode,body);
    if(r.user)useSession(r.user);
    await updateMe();if(await afterPair())return;
    toast(mode==='password'?'密码已保存':'已登录');signedIn('mine')
  }catch(e){if(mode==='register')later(refreshCaptcha());throw e}
}
function confirmOrder(){
  const days=choice('plan').startsWith('30 ')?30:365, cents=settings['price'+days],channel=choice('channel');
  dialog('确认新订单',`<p>${days} 天会员，¥${(cents/100).toFixed(2)}，${esc(channel)}。不会自动续费。</p><div class="actions">${btn('dismiss','取消','outline')+btn('order','创建订单','primary','',days)}</div>`)
}
async function saveResult(newDraft=false){
  if(!checkAuth())return;
  const body={text:val('resultText'),title:newDraft?val('draftTitle'):latest.title};
  if(!newDraft)body.id=latest.id;
  latest=await api('save',body);
  if(newDraft)go('result',latest.id,true);else await render();
  toast('已保存')
}
function inlineVideo(id){
  return Array.from($$('video[data-frame]')).find(el=>el.dataset.frame===id)
}
async function downloadFrame(id){
  const el=inlineVideo(id);
  if(!el||el.readyState<2||el.seeking||!el.videoWidth||!el.videoHeight)throw new Error('请先播放视频，画面出现后再截帧。');
  el.pause();
  const ms=Math.round(el.currentTime*1000);
  const canvas=document.createElement('canvas');
  const scale=Math.min(1,3840/Math.max(el.videoWidth,el.videoHeight));
  canvas.width=Math.max(1,Math.round(el.videoWidth*scale));
  canvas.height=Math.max(1,Math.round(el.videoHeight*scale));
  const ctx=canvas.getContext('2d');
  if(!ctx)throw new Error('暂时无法读取画面，请关闭其他视频再试。');
  ctx.drawImage(el,0,0,canvas.width,canvas.height);
  const file=await new Promise(resolve=>canvas.toBlob(resolve,'image/jpeg',.96));
  canvas.width=canvas.height=1;
  if(!file)throw new Error('无法保存当前画面，请先播放再试。');
  const a=document.createElement('a'),url=URL.createObjectURL(file);
  a.download='视频截帧-'+ms+'ms.jpg';a.href=url;document.body.appendChild(a);a.click();a.remove();
  setTimeout(()=>URL.revokeObjectURL(url),60000);
  toast('已开始下载当前画面')
}
async function act(button){
  const a=button.dataset.act, v=button.dataset.value||'';
  if(env&&phoneActions.has(a))return phoneAction(a,v,button);
  switch(a){
    case 'community':return communityAction(v);
    case 'communityOpen':hide();return communityAction(v,true);
    case 'sponsorSelect':case 'sponsorOriginal':case 'sponsorSave':case 'sponsorFile':
      return sponsorAction(a,v);
    case 'still':return downloadFrame(v);
    case 'playLarge':{
      const local=v.startsWith('local');
      const file=local?chosenFiles[Number(v.slice(5))]:latest.files.find(f=>f.id===v);
      if(!file)throw new Error('文件不可用，请重新选择。');
      for(const media of $$('audio.visual,video.visual'))media.pause();
      const view=inlineVideo(v);
      const at=view?.currentTime>0&&!view.ended?Math.round(view.currentTime*1000):-1;
      return bridge('play',{local,id:file.id,name:file.name,size:file.size,at})
    }
    case 'openImage':return openImage(v);
    case 'zoomImage':{
      const box=$('.lightbody'),zoom=box.classList.toggle('zoom');
      button.textContent=zoom?'还原':'放大';
      if(zoom){box.scrollLeft=(box.scrollWidth-box.clientWidth)/2;box.scrollTop=(box.scrollHeight-box.clientHeight)/2}
      return
    }
    case 'enterStudio':
      local.set('intro','1');go('home');if(v==='connect')go('connect');else if(env)await window.handleShared();return;
    case 'reconnect':await updateMe();if(route==='connect')return signedIn('home');toast('已连接工作室');return render();
    case 'folder':return pickFolder();
    case 'groupDocs':docGroup=v;docLimit=40;return documentsPage();
    case 'moreDocs':docLimit+=40;return listDocs();
    case 'takeDoc':{
      const file=env?await bridge('takeDocument',{ref:v}):docEntries.find(row=>row.ref===v)?.file;
      if(file&&route==='documents'){back();selectFiles([file])}return
    }
    case 'locateWord':{
      const el=$('#resultText'),chars=Array.from(latest.content),[lo,hi]=v.split(',').map(Number),word=chars.slice(lo,hi).join('');
      let start=chars.slice(0,lo).join('').length;
      if(el.value.slice(start,start+word.length)!==word)start=el.value.indexOf(word);
      if(start<0)return toast('这个词已修改，保存后可以再次检测。');
      el.focus();el.setSelectionRange(start,start+word.length);el.scrollIntoView({block:'center'});return
    }
    case 'go':
      if(v==='connect'&&mobileLocal())return go('modes');
      if(v==='history')histGroup='all';
      if(v==='create')searchText='';
      return go(v);
    case 'back':return back();
    case 'retry':return render();
    case 'dismiss':return hide();
    case 'tool':return openTool(v);
    case 'switchLink':
      if(route==='tool'&&arg.startsWith('link_')&&['link_media','link_text'].includes(v)){
        currentEdit=val('sourceText');go('tool',v,true)
      }
      return;
    case 'category':
      category=v;searchText='';creation();
      document.querySelector('.chips .on')?.scrollIntoView({inline:'center',block:'nearest'});return;
    case 'form':formValues[v]={};return go('form',v);
    case 'choose':return choose(button);
    case 'example':{
      const d=forms.find(f=>f.key===arg).fields[Number(v)];
      const e=document.getElementById('field'+v);e.value=d.example;count(e);return
    }
    case 'resetForm':formValues[arg]={};return formPage(arg);
    case 'submitForm':{
      const fields=formData();formValues[arg]=fields;return submit({task:'create',key:arg,fields})
    }
    case 'risk':return submit({task:'censor',text:val(v),options:{custom:local.get('customWords').split(/[,，、\s]+/).filter(Boolean)}});
    case 'clear':{const e=document.getElementById(v);e.value='';e.dispatchEvent(new Event('input',{bubbles:true}));e.focus();return}
    case 'paste':{
      const e=document.getElementById(v);const txt=await getClip();
      if(!e?.isConnected)return;
      if(!txt)return toast('剪贴板没有可粘贴的文字。');
      if(pasteShare(e,txt))return;
      e.setRangeText(txt,e.selectionStart,e.selectionEnd,'end');if(e.maxLength>0)e.value=e.value.slice(0,e.maxLength);e.dispatchEvent(new Event('input',{bubbles:true}));return
    }
    case 'pickShareURL':{
      const e=$('#sourceText');
      if(!isShareInput(e)||!/^\d+$/.test(v))return;
      const address=shareURLs(e.value)[Number(v)];
      if(address)replaceShare(e,address);
      return
    }
    case 'replaceFailedShare':{
      if(route!=='task'||arg!==v||pendingTask?.id!==v||!mobileLocal())return;
      const job=pendingTask.body;
      if(!['link_media','link_text'].includes(job.task))return;
      const txt=await getClip();
      if(route!=='task'||arg!==v||pendingTask?.id!==v)return;
      if(!txt||!shareURLs(txt).length)return toast('请先在原笔记里复制新的分享链接。');
      if(txt.length>4096)return toast('分享内容过长，请单独复制完整网址。');
      if(shareURLs(txt).length===1&&shareSite(txt)?.url===shareSite(job.text)?.url)
        return toast('这还是刚才的链接，请在原作品里重新复制。');
      return openTool(job.task,txt)
    }
    case 'undoShare':{
      const e=$('#sourceText');
      if(!isShareInput(e)||!previousShare.has(e))return;
      e.value=previousShare.get(e);
      e.dispatchEvent(new Event('input',{bubbles:true}));return
    }
    case 'pick':return pickFiles(false,v);
    case 'camera':return pickFiles(true);
    case 'record':return recordAudio();
    case 'saveLive':return dictation.save();
    case 'keepVoice':{
      const f=chosenFiles[0];
      if(!f?.recorded)throw new Error('这段录音已经失效。');
      const name='录音-'+fileDate()+'-'+String(Date.now()).slice(-6)+'.'+f.name.split('.').pop();
      if(env){await download('recording/'+f.id,name);return toast('原始录音已保存')}
      const a=document.createElement('a');a.href=URL.createObjectURL(f);a.download=name;
      document.body.appendChild(a);a.click();a.remove();
      setTimeout(()=>URL.revokeObjectURL(a.href),20000);return toast('正在保存原始录音')
    }
    case 'dropFile':chosenFiles.splice(Number(v),1);showFiles();return;
    case 'upFile':{const i=Number(v);[chosenFiles[i-1],chosenFiles[i]]=[chosenFiles[i],chosenFiles[i-1]];showFiles();return}
    case 'fileHelp':return dialog(guide[1][0],'<p>'+esc(guide[1][1])+'</p>');
    case 'howLink':return sharingHelp();
    case 'originalPost':{
      const site=shareSite(route==='task'&&pendingTask?.id===arg?pendingTask.body.text:val('sourceText'));
      if(!site)throw new Error('请检查完整的分享链接。');
      return openUrl(site.url)
    }
    case 'youtubeStudio':return openUrl('https://studio.youtube.com/');
    case 'askSingleLink':case 'approveSingleLink':{
      if(!mobileLocal()||phoneState.mode!=='phone'||!phoneState.paired||route!=='tool'||arg!=='link_media')return;
      const site=shareSite(val('sourceText'));
      if(!site)throw new Error('请粘贴完整的平台分享链接。');
      if(a==='askSingleLink')return dialog('仅这次用电脑下载？',`<p>把这条${esc(site.label)}网址发给已配对的电脑。电脑和手机各保留一份结果，其他任务仍在手机处理。</p>
        <div class="actions">${btn('dismiss','取消','outline')}${btn('approveSingleLink','发送这条网址','primary')}</div>`);
      hide();
      return submit({task:'link_media',text:site.url,options:{}},[],true)
    }
    case 'keepSharedVideo':{
      if(!mobileLocal()||arg!=='video'||chosenFiles.length!==1)return;
      return submit({task:'local_media',text:'',options:{}},chosenFiles.slice())
    }
    case 'submitTool':return runTool();
    case 'directAlbum':return runTool(true);
    case 'job':return go('task',v);
    case 'cancelJob':await api('cancel',{id:arg});return back();
    case 'askHdVideo':case 'askOtherVideo':case 'askPublicVideo':{
      if(busy||!mobileLocal()||phoneState.mode!=='phone'||route!=='task'||v!==arg)return;
      const here=epoch, j=await api('job',{id:v});
      if(epoch!==here)return;
      const c=a==='askHdVideo'?j.onlinePreview?.hd:a==='askOtherVideo'?j.onlinePreview?.other:j.onlinePreview;
      const hd=c?.service==='krypt-media-api.onrender.com';
      if(hd!==(a==='askHdVideo'))throw new Error('请重新确认高清下载方式。');
      if(!validPublicChoice(c)||!validPublicChoice(j.onlinePreview)||c.share!==j.onlinePreview.share||c.platform!==j.onlinePreview.platform)
        throw new Error('确认已失效，请重新打开分享链接。');
      return dialog('仅查询这条'+publicLabel(c)+'链接？',`<p><strong>${esc(c.author)}</strong></p><p style="overflow-wrap:anywhere">${esc(c.share)}</p>
        <p style="overflow-wrap:anywhere">第三方服务 ${c.verifyWith?esc(c.verifyWith)+' 和 ':''}${esc(c.service)} 会收到这条公开链接或编号和网络地址。不会发送分享文案、登录信息或相册内容。</p>
        ${hd?'<p>自动高清会由 Krypt Media 及其视频处理方 OmegaTech 处理公开网址。对方可能临时存放视频。原片清晰度和文件大小由服务决定，超过 1 GB 时会停止。需要指定画质请取消重选。</p>':''}
        ${['save.brianrianrehan.com','clipforge-production-c07ae792.up.railway.app'].includes(c.service)?'<p>服务会临时存放视频。取消后手机停止接收，已提交的任务可能继续运行。</p>':''}
        ${c.service==='save.brianrianrehan.com'&&c.platform==='YouTube'?'<label class="album-quality">优先清晰度<select id="albumQuality" aria-label="优先清晰度"><option value="480p">480p · 节省流量</option><option value="720p" selected>720p · 高清</option><option value="1080p">1080p · 文件较大</option></select></label>':''}
        ${c.verifyWith?'<p>先核对原帖，再由第二个服务提供文件。两项只用于上面这条作品。</p>':''}
         ${c.service==='dl-reddit.com'?'<p>若视频和声音分开，手机还会向 v.redd.it 请求这条作品的原始音轨，并在本机合并。</p>':''}
        <p class="hint">请确认你有权保存，且平台允许下载。每条链接单独确认。</p>
        <div class="actions album-approval">${btn('dismiss','取消','outline')}${btn('approvePublicVideo','同意发送并下载','primary','',JSON.stringify({id:v,share:c.share,service:c.service,verifyWith:c.verifyWith||'',...(hd?{omegaNotice:true}:{})}))}</div>`)
    }
    case 'approvePublicVideo':{
      if(busy||!mobileLocal()||phoneState.mode!=='phone'||route!=='task')return;
      const request=JSON.parse(v);
      const quality=document.querySelector('#sheet #albumQuality');
      if(quality&&request.service==='save.brianrianrehan.com')request.quality=quality.value;
      if(request.id!==arg||!['v.mtotech.com','dl-reddit.com','api.fxtwitter.com','backend1.tioo.eu.org','downloader-api.bhwa233.com','www.socialdownloader.space','save.brianrianrehan.com','clipforge-production-c07ae792.up.railway.app','krypt-media-api.onrender.com'].includes(request.service))return;
      busy=true;const here=epoch;
      try{
        hide();
        const next=await api('resolve_once',request);
        if(epoch===here){pendingTask=null;go('task',next.id,true)}
      }finally{busy=false}
      return
    }
    case 'chooseArticleVideo':{
      if(busy||!mobileLocal()||route!=='task'||!/^\d{1,2}$/.test(v))return;
      busy=true;const here=epoch;
      try{
        const next=await api('retry_job',{id:arg,articleIndex:Number(v)});
        if(epoch===here){pendingTask=null;go('task',next.id,true)}
      }finally{busy=false}
      return
    }
    case 'repeatTask':return submit(pendingTask.body);
    case 'lang':return language(v);
    case 'pickLanguage':{
      const [field,...rest]=v.split('|');$('[data-value="'+field+'"]').textContent=rest.join('|');return hide()
    }
    case 'swap':{
      const src=$('[data-value="source"]'),dst=$('[data-value="target"]'),prev=src.textContent;
      src.textContent=dst.textContent;dst.textContent=prev==='自动识别'?'简体中文':prev;return
    }
    case 'library':materialGroup=v;return renderMaterials();
    case 'moreMaterials':return renderMaterials(true);
    case 'importNotes':importingMaterials=false;return migration.help(false);
    case 'pickImport':return migration.choose(importingMaterials);
    case 'templateFile':return migration.template();
    case 'importNow':
      await migration.commit(data=>api(importingMaterials?'import_materials':'import_notes',data));
      if(importingMaterials)materialGroup='全部';else histGroup='note';
      importingMaterials=false;return render();
    case 'exportNotes':return download('notes.json','我的文案-'+fileDate()+'.json');
    case 'copyMat':return putClip(materials.find(m=>m.id===v).body);
    case 'useMat':return openTool('rewrite',materials.find(m=>m.id===v).body);
    case 'keepMat':currentEdit=materials.find(m=>m.id===v).body;return go('draft');
    case 'detail':return go('result',v);
    case 'historyGroup':histGroup=v;return route==='history'?render():go('history');
    case 'moreHist':historyOffset+=50;return refreshHistory();
    case 'clearHist':return confirmAction('清空当前分类','此分类下的历史和关联文件都会删除，操作无法撤销。','purgeHist',histGroup,'清空');
    case 'purgeHist':hide();await api('delete',{group:v,confirm:'清空'});return render();
    case 'saveDraft':return saveResult(true);
    case 'saveEdit':return saveResult(false);
    case 'star':await api('favorite',{id:arg});latest.favorite=!latest.favorite;button.textContent=latest.favorite?'已收藏':'收藏';return;
    case 'copyResult':return putClip(val('resultText'));
    case 'copySave':{
      const text=val('resultText');if(!text.trim())throw new Error('请先填写文案。');
      await putClip(text);await saveResult();toast('已复制并保存');return
    }
    case 'shareResult':return shareText(val('resultText'));
    case 'export':return dialog('导出当前文案','<p class="hint">将先保存本次编辑。</p><div class="stack gap">'+['txt','docx','pdf'].map(ext=>btn('saveExport','导出 '+ext.toUpperCase(),'second','save',ext)).join('')+'</div>');
    case 'saveExport':{
      hide();if(latest.content!==val('resultText'))await saveResult();
      return download('export/'+latest.id+'/'+v,fileNameBase(latest.title)+'.'+v)
    }
    case 'saveFile':return download('media/'+v,latest.files.find(f=>f.id===v).name);
    case 'toAlbum':await bridge('album',{path:'media/'+v,name:latest.files.find(f=>f.id===v).name});return toast('已保存到相册');
    case 'askDelete':return confirmAction('删除这条记录？','同时移除关联的后台输出文件。','delete',arg,'删除');
    case 'delete':hide();await api('delete',{id:v});toast('已删除');return back();
    case 'chain':return dialog('选择下一步','<div class="flow">'+['rewrite','continue','keywords','summary','translate','censor','tts'].map(k=>btn('useText',tools[k][0],'second small',k,k)).join('')+'</div>');
    case 'useText':return openTool(v,val('resultText'));
    case 'again':formValues[latest.request.key]=latest.request.fields;return go('form',latest.request.key);
    case 'againCensor':return openTool('censor',val('resultText'));
    case 'scan':case 'qrImage':case 'pairFile':{
      const text=await bridge(a);
      let info;try{info=JSON.parse(text)}catch{throw new Error('不能识别连接信息，请重新选择。')}
      return pairingInfo(info)
    }
    case 'confirmQr':hide();return applyServer(currentQr);
    case 'pair':return applyServer({server:val('server'),pin:val('pin'),code:val('code')});
    case 'connectLogin':case 'connectRegister':
      if(env)await applyServer({server:val('server'),pin:val('pin')},false);
      return go(a==='connectLogin'?'login':'register');
    case 'captcha':return refreshCaptcha();
    case 'sendSms':
      if(!settings.sms)return toast('请先在电脑上配置短信渠道。');
      await api('sms_send',{phone:val('phone1'),captcha_key:captchaKey,captcha:val('captcha')});return toast('验证码已请求发送。');
    case 'carrier':{
      if(!settings.carrier)return toast('尚未开通运营商认证，可用扫码或密码登录。');
      const info=await api('carrier_start');connectorChallenge=info.challenge;await openUrl(info.url);
      dialog('运营商认证',btn('carrierFinish','已授权，继续登录','primary full'));return
    }
    case 'carrierFinish':await api('carrier_finish',{challenge:connectorChallenge});await updateMe();if(await afterPair())return;return signedIn('mine');
    case 'authenticate':return authenticate(v);
    case 'saveProfile':me=(await api('edit_profile',{nickname:val('nickname'),avatar:val('avatar'),bio:val('bio')})).user;toast('资料已保存');return go('mine');
    case 'askOrder':return confirmOrder();
    case 'order':{
      const channel=({'线下确认':'manual','微信支付':'wechat','支付宝支付':'alipay'})[choice('channel')];
      await api('order',{days:Number(v),cents:settings['price'+v],channel});hide();return go('orders')
    }
    case 'pay':return openUrl((await api('pay_link',{id:v})).url);
    case 'cancelOrder':return confirmAction('取消这个订单？','已在线上付款的订单请先向管理员核实结果。','doCancelOrder',v,'取消订单');
    case 'doCancelOrder':hide();await api('cancel_order',{id:v});return render();
    case 'sendTicket':await api('ticket',{kind:v,body:val('message')});toast(mobileLocal()?'已保存到手机':'已提交给工作室');return go('tickets','',true);
    case 'permissions':return bridge('permissions');
    case 'shareApp':
      if(settings.share)return shareText('短视频文案 · '+settings.share);
      if(env)return bridge('shareApk');
      return toast('请在管理页配置分享链接，或从手机分享安装包。');
    case 'logout':return confirmAction('退出当前账号？','配对账号可通过工作室重新连接。','doLogout','','退出登录');
    case 'doLogout':await api('logout');if(env)await bridge('forget');clearUser();return env?changeMode('phone'):go('mine');
    case 'askClose':return confirmAction('确认永久注销？','此操作无法撤销。','closeAccount','','永久注销');
    case 'closeAccount':await api('delete_account',{confirm:val('confirm'),password:val('pass')});if(env)await bridge('forget');clearUser();toast('账号已注销');return env?changeMode('phone'):go('mine');
    case 'clearLocal':local.drop('customWords');local.drop('frequent');return toast('已清除本机词表和常用记录。')
    case 'askClearInputs':return confirmAction('清理所有临时上传？','保留手机原件和历史结果。下次处理相同文件时需重新上传。','clearInputs','','清理');
    case 'clearInputs':await api('clear_inputs',{confirm:'清理'});cachedUpload=new WeakMap();hide();toast('临时上传已清理。');return render();
  }
}
let queryTimer;
document.addEventListener('error',e=>{
  const el=e.target;
  if(!el.matches?.('video.visual,audio.visual')||!el.isConnected||!el.getAttribute('src'))return;
  if(el.nextElementSibling?.classList.contains('preview-error'))return;
  const hint=document.createElement('p');hint.className='hint preview-error';
  hint.textContent='此设备无法直接播放这个文件，仍可保存或继续处理。';
  el.after(hint)
},true);
document.addEventListener('click',async e=>{
  if(e.target===$('#sheet')){hide();return}
  const b=e.target.closest('button[data-act]');
  if(!b||b.disabled)return;
  b.disabled=true;
  try{await act(b)}
  catch(err){if(err.message!=='用户取消'&&err.name!=='AbortError')toast(err.message||'操作失败，请重试。')}
  finally{b.disabled=false}
});
document.addEventListener('paste',e=>{
  if(!e.defaultPrevented&&e.clipboardData&&isShareInput(e.target)&&pasteShare(e.target,e.clipboardData.getData('text/plain')))e.preventDefault();
});
document.addEventListener('input',e=>{
  const el=e.target;
  if(el.tagName==='TEXTAREA')count(el);
  if(el.id==='sourceText'&&$('#sharedSource')){
    previousShare.delete(el);
    $('#sharedSource').innerHTML=shareActions(el.value);
  }
  if(el.id==='speed')$('#speedVal').textContent=Number(el.value).toFixed(2)+'×';
  if(el.id==='query'){
    if(route==='create')refreshForms();
    if(route==='documents'){docLimit=40;listDocs()}
    if(route==='materials'){
      clearTimeout(queryTimer);const stamp=epoch;
      queryTimer=setTimeout(()=>{if(epoch===stamp)later(renderMaterials())},160)
    }
    if(route==='history'){
      clearTimeout(queryTimer);const stamp=epoch;
      queryTimer=setTimeout(()=>{if(epoch===stamp){historyOffset=0;later(refreshHistory())}},250)
    }
  }
});
document.addEventListener('keydown',e=>{
  if($('.lightbox')&&['ArrowRight','ArrowLeft'].includes(e.key)){
    const label=e.key==='ArrowRight'?'下一张':'上一张';
    $('.lightbox [aria-label="'+label+'"]')?.click();return
  }
  if(e.key==='Escape')back()
});
window.handleShared=async()=>{
  if(!env)return;
  const r=await bridge('incoming');
  if(!r)return;
  if(r.text){
    if(/https?:\/\//i.test(r.text)){
      const name=shareSite(r.text)?.label;
      openTool(name&&!['微信公众号','SoundCloud'].includes(name)?'link_media':'link_text',r.text)
    }
    else{currentEdit=r.text;go('draft')}
  }else if(r.id){
    openTool(r.kind||'doc');selectFiles([r]);
    if(r.kind==='video'&&mobileLocal()){
      $('[data-act="submitTool"]')?.insertAdjacentHTML('beforebegin',btn('keepSharedVideo','保存原视频到文案库','second full gap','save'))
    }
  }
};
async function start(){
  const [catalog,library,sites]=await Promise.all(['catalog.json','materials.json','platforms.json'].map(n=>fetch(n).then(r=>r.json())));
  forms=catalog;materials=library;stock=library;publicSites=sites;
  if(!env&&location.hash.startsWith('#session=')){
    local.set('token',decodeURIComponent(location.hash.slice(9)));history.replaceState({},'','/')
  }
  let connected=!!local.get('token');
  if(env){
    const current=await bridge('status');setPhoneStatus(current);connected=current.connected;
    if(mobileLocal()){
      await updateMe();await render();await window.handleShared();return
    }
    if(!connected&&!server)route='connect'
  }
  await render();
  if(connected){
    try{
      const response=await api('profile');me=response.user;settings=response.settings;
      if(['mine','home','connect'].includes(route))await render()
    }catch(e){if(e.status!==401){offline=true;if(['home','mine','connect'].includes(route))await render();toast('后台暂时无法连接，请检查电脑端工作室。')}}
  }else if(!env){try{settings=await api('config')}catch{}}
  if(env)await window.handleShared()
}
start().catch(e=>{page('启动检查',empty('无法加载工作室',e.message,btn('retry','返回首页','primary'),'device'))})
