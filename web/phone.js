'use strict';
// Only Android advertises a phone mode. The workstation in a browser keeps its own account.
let phoneState=null,importingMaterials=false,requestedAuto=false,pairReturnMode='';
const modeName={phone:'手机离线',desktop:'电脑加速',auto:'自动切换'};
const mobileLocal=()=>env&&!!phoneState&&phoneState.mode!=='desktop';
const deviceLabel=()=>modeName[phoneState?.mode]||'电脑工作室';
function setPhoneStatus(s){
  phoneState=s;currentQr=s;server=s.server||'';
}
function phoneBadge(){
  if(!env||!phoneState)return '';
  const standalone=phoneState.mode==='phone'&&phoneState.paired===false&&phoneState.server===''&&phoneState.pin==='';
  const sub=mobileLocal()?((phoneState.usePlus?'4B 增强':'2B 内置')+(standalone?' · 未配对电脑':'')):phoneState.paired?'已配对':'待配对';
  return `<button class="modeLine" data-act="go" data-value="modes"><span class="modeDot"></span><b>${deviceLabel()}</b><small>${sub}</small><span class="grow"></span><span>切换</span>${icon('next',14)}</button>`
}
async function modesPage(snapshot){
  if(!env)return go('home');
  const state=await bridge('status');if(snapshot!==epoch)return;
  setPhoneStatus(state);
  const cards=[
    ['phone','手机离线','写作、识别和剪辑都在手机完成。新分享链接需要手机联网，已保存的素材可以断网用。','device'],
    ['desktop','电脑加速','连接自己的工作室，使用电脑模型、电脑素材库和历史。断开后随时可以切回手机。','qr'],
    ['auto','自动切换','优先交给已配对的电脑，无法连接时由手机处理。加速时所选材料会发给电脑，结果在两端各留一份。','rewrite']
  ];
  const options=cards.map(([key,name,copy,ico])=>`<button class="modeChoice${state.mode===key?' chosen':''}" data-act="setMode" data-value="${key}" aria-pressed="${state.mode===key}">
    <span class="modeIcon">${icon(ico,22)}</span><span class="grow"><b>${name}</b><span class="modeCopy">${copy}</span></span><span class="modeSelect">${state.mode===key?icon('check',18):''}</span></button>`).join('');
  page('运行模式',`<section class="modeStack">${options}</section>
    <p class="hint gap">手机离线和自动切换共用手机历史。切到电脑加速后可以查看原来的工作室记录，切换不会清空内容。</p>
    ${head('配对电脑')}
    <div class="menu">${menuRow('pair','连接工作室','qr',state.paired?'已配对':'可选','phonePair')+ (state.server?menuRow('disconnect','忘记这台电脑','unlock','','askForget'):'')}</div>
    ${state.server?'<p class="hint gap">'+esc(state.server)+'</p>':''}
    ${head('离线写作与看图')}
    <section class="panel"><h3>${state.usePlus?'4B 增强模型':'2B 内置模型'}</h3>
    <p class="hint">已内置写作、看图、听写和配音模型，首次使用时自动准备。选装 4B 可增强写作和看图，需另留约 3.5 GB。</p>
    ${state.plus?btn('toggleModel',state.usePlus?'切换到内置 2B':'使用增强 4B','second full','rewrite'):btn('importPlus','从手机导入 4B 增强包','second full','folder')}
    </section>
    ${head('离线翻译')}
    <section class="panel"><h3>${state.translation?'已启用 MADLAD-400':'使用内置模型'}</h3>
      <p class="hint">${state.translation?'专用翻译模型已通过校验。简繁转换使用本机词典。':'无需额外下载即可用内置模型翻译。也可以从 GitHub 下载专用翻译模型（1.86 GB），完成后点「导入翻译模型」选取下载的 GGUF 文件。请预留 4 GB 空间。'}</p>
      ${state.translation?'':'<div class="actions">'+btn('getTranslation','下载模型','outline','save')+btn('importTranslation','导入翻译模型','second','folder')+'</div>'}
    </section><p class="hint center" id="plusState" role="status"></p>`);
}
window.modelProgress=text=>{const el=$('#plusState');if(el)el.textContent=text};
async function changeMode(mode,pair=false){
  if(!env||busy)return;
  if(recording)throw new Error('请先停止录音。');
  const status=await bridge('mode',{mode});
  const same=mobileLocal()&&mode!=='desktop';
  if(!same){
    me=null;settings={};formValues={};currentEdit='';pendingTask=null;docEntries=[];latest=null;
    cachedUpload=new WeakMap();items=[];materials=stock;materialGroup='全部';histGroup='all';
    migration.clear();loginReturn=null;chosenFiles=[];importingMaterials=false
  }
  setPhoneStatus(status);offline=false;stack=[];hide();
  if(pair||!status.connected){go('connect', '',true);return}
  if(mode==='desktop'){
    go('home');toast('正在连接配对电脑');
    try{await updateMe();setPhoneStatus(await bridge('status'));toast('已切换到电脑加速')}
    catch(e){if(e.status!==401){offline=true;toast('电脑没有响应，点「手机离线」即可继续使用。')}}
    if(['home','mine','connect'].includes(route))return render();
    return
  }
  await updateMe();go('home');toast('已切换到'+deviceLabel())
}
async function afterPair(){
  if(!env)return false;
  setPhoneStatus(await bridge('status'));pairReturnMode='';
  if(requestedAuto){requestedAuto=false;await changeMode('auto');return true}
  return false
}
async function phoneAction(a,v,button){
  switch(a){
    case 'setMode':requestedAuto=false;pairReturnMode=mobileLocal()&&v==='desktop'&&!phoneState.paired?phoneState.mode:'';return changeMode(v);
    case 'phonePair':pairReturnMode=mobileLocal()?phoneState.mode:'';requestedAuto=pairReturnMode==='auto';return changeMode('desktop',true);
    case 'askForget':return confirmAction('忘记配对电脑？','手机里的文案和电脑上的文件都会保留。','forgetPc','','忘记');
    case 'forgetPc':await bridge('forget');requestedAuto=false;pairReturnMode='';return changeMode('phone');
    case 'getTranslation':
      return openUrl(projectHome+'/releases/download/v2.1.2/madlad400-3b-mt-q4_k_m.gguf');
    case 'importTranslation':
      window.modelProgress('请选择 madlad400-3b-mt-q4_k_m.gguf');
      try{
        setPhoneStatus(await bridge('importTranslation'));
        toast('翻译模型校验成功，已经启用');
        if(route==='modes')return render()
      }finally{window.modelProgress('')}
      return;
    case 'toggleModel':setPhoneStatus(await bridge('model',{enhanced:!phoneState.usePlus}));toast('已切换，下次创作生效');return render();
    case 'importPlus':
      button.disabled=true;window.modelProgress('请选择完整的增强模型 ZIP 文件');
      try{setPhoneStatus(await bridge('importPlus'));toast('增强模型校验成功，已经启用');return render()}
      finally{button.disabled=false;window.modelProgress('')}
    case 'fromGallery':{
      const selected=await bridge('pick',{type:'video/*',multi:false});
      if(!selected.length)return;
      return submit({task:v==='link_media'?'local_media':'video',text:'',options:{terms:val('asrTerms')}},selected)
    }
    case 'reuseVideo':{
      const [task,id]=v.split('|'),options={};
      if(task==='video'&&latest?.kind==='link_media'){
        const source=val('resultText').slice(0,5000);
        options.terms=Array.from(source.matchAll(/[#＃]\s*([\u4e00-\u9fff]{4,16})(?![\u4e00-\u9fff])/g),m=>m[1]).slice(0,24).join(' ')
      }
      return submit({task,uploads:[id],text:'',options})
    }
    case 'retryPhone':{
      const result=await api('retry_job',{id:v});return go('task',result.id,true)
    }
    case 'importMaterials':importingMaterials=true;return migration.help(true);
    case 'editMaterial':{
      const m=materials.find(x=>x.id===v)||{};
      return dialog(v?'编辑素材':'添加素材',field('分类',input('matGroup','例如，旅行',m.category||'我的素材','text','maxlength="20"'))+
        field('标题',input('matTitle','素材标题',m.title||'','text','maxlength="80"'))+
        field('正文',textarea('matBody','记录一个场景或想法',m.body||'',10000))+
        '<div class="actions">'+(v?btn('askRemoveMat','删除','plain red','trash',v):btn('dismiss','取消','outline'))+btn('saveMaterial','保存','primary','save',v)+'</div>')
    }
    case 'saveMaterial':
      await api('material',{id:v,category:val('matGroup'),title:val('matTitle'),body:val('matBody')});hide();materialGroup='全部';toast('已存入手机素材库');return render();
    case 'askRemoveMat':return confirmAction('删除素材？','已存为草稿的内容会保留。','removeMaterial',v,'删除');
    case 'removeMaterial':await api('remove_material',{id:v});hide();materialGroup='全部';return render();
    case 'backupMaterials':return download('library.json','手机素材-'+fileDate()+'.json');
  }
}
const phoneActions=new Set(['setMode','phonePair','askForget','forgetPc','toggleModel','importPlus','getTranslation','importTranslation','fromGallery','reuseVideo','retryPhone','importMaterials','editMaterial','saveMaterial','askRemoveMat','removeMaterial','backupMaterials']);
function phoneHistoryNote(d){
  if(!mobileLocal()||!d.engine)return '';
  const label=d.engine==='desktop'?'配对电脑加速完成，文件已保存到手机':d.fallback||((d.model?d.model+' · ':'')+'已在手机完成');
  return '<p class="job-origin">'+icon('check',15)+esc(label)+'</p>'
}
