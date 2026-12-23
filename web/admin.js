'use strict';
const sections={overview:['我的工作室','home'],devices:['连接手机','device'],users:['用户管理','mine'],materials:['文案素材','materials'],tickets:['客服与反馈','chat'],orders:['会员订单','doc'],config:['工作室设置','settings'],logs:['管理记录','history']};
const preferUsb=new URLSearchParams(location.search).get('usb')==='1';
const editor=location.hash.slice(1)||sessionStorage.getItem('panel');
if(location.hash){history.replaceState(null,'','/admin.html');sessionStorage.setItem('panel',editor)}
let view='overview',overview=null,conn=null,addr='',asOwner=true,tick=0,find='',librarySeq=0,filterTimer=0,codeTimer=0;
const renderTime=ts=>new Date(ts*1000).toLocaleString('zh-CN',{hour12:false});
const stamp=ts=>`<span class="hint">${esc(renderTime(ts))}</span>`;
const cash=cents=>'¥'+(cents/100).toFixed(2);
const action=(op,label,value='',style='second')=>btn(op,label,style+' small','',value);
const tab=(key,label)=>action('section',label,key,'outline');
const mark=(s,p=false)=>`<mark class="${p?'pending':''}">${esc(s)}</mark>`;
const section=(data,extra='')=>`<section class="panel ${extra}">${data}</section>`;
const line=(first,more='')=>`<div class="line ${more?'between':''}"><div>${first}</div>${more?'<div class="flow">'+more+'</div>':''}</div>`;
const topic=(title,actions='')=>`<div class="between"><h3>${esc(title)}</h3>${actions}</div>`;
const note=t=>`<p class="note">${esc(t)}</p>`;
const hint=t=>`<div class="hint">${esc(t)}</div>`;
const channelName={manual:'线下确认',wechat:'微信支付',alipay:'支付宝支付'};
async function control(op,payload={}){
  const resp=await fetch('/api/admin/'+op,{method:'POST',headers:{'Content-Type':'application/json',Authorization:'Bearer '+editor},body:JSON.stringify(payload)});
  const result=await resp.json();
  if(!resp.ok)throw new Error(resp.status===403?'请在电脑上重新双击启动脚本，打开新的管理页。':result.error||'管理操作未能完成。');
  return result
}
function devices(){
  const a=overview.connection.addresses;
  if(!addr&&preferUsb)addr=a.find(k=>k.startsWith('https://127.0.0.1:'))||'';
  if(!a.includes(addr))addr=a[0];
  const useCable=addr.startsWith('https://127.');
  return section(topic('连接手机',tab('users','管理用户'))+`<div class="pairgrid">
  <div id="qrcode" class="qrlayout"></div>
  <div><label>手机访问地址<select id="address">${a.map(k=>`<option ${addr===k?'selected':''} value="${esc(k)}">${esc(k)}${k.startsWith('https://127.')?' · USB':''}</option>`).join('')}</select></label>
   <label>登录身份<select id="identity"><option value="owner" ${asOwner?'selected':''}>我自己 · 同步我的记录</option><option value="new" ${asOwner?'':'selected'}>新用户 · 独立记录</option></select></label>
   <div class="hint gap">${asOwner?'仅供自己使用，二维码持有人可查看你的文案。':'连接后会新建一个账号。请让使用者设置登录密码。'}</div>
   <div class="flow gap">${btn('newCode',conn?'更换配对码':'生成配对码','primary small','qr')}${action('getCode','保存连接文件')}${conn?action('dropCode','立即作废','','outline'):''}</div>
  </div></div>
  <details class="gap"><summary>手动配对所需的证书指纹</summary><code class="pin gap">${esc(overview.connection.pin)}</code><div class="flow gap">${action('pin','复制指纹')+action('copyAddr','复制地址')}</div></details>
  ${useCable?note('使用数据线时，请先双击「USB连接手机.cmd」，保持手机连接。Wi-Fi 请用「启动工作室」启动，并选择与手机在同一网络的电脑地址。'):''}`)
}
function showCode(){
  clearInterval(tick);
  clearInterval(codeTimer);
  const qr=$('#qrcode');if(!qr)return;
  if(!conn){qr.innerHTML=`<div class="empty">${icon('qr',55)}<p>点击生成配对码<br>用手机扫码连接</p></div>`;return}
  qr.innerHTML=`<img alt="一次性配对二维码" src="${esc(conn.qr)}"><strong>${esc(conn.data.code.slice(0,4))} ${esc(conn.data.code.slice(4))}</strong><small id="remaining"></small>`;
  function countdown(){
    const t=conn?conn.expires-Math.floor(Date.now()/1000):0;
    if(t<1){conn=null;draw();return}
    $('#remaining').textContent='单次有效 · 还剩 '+Math.floor(t/60)+':'+String(t%60).padStart(2,'0')
  }
  codeTimer=setInterval(async()=>{
    const before=conn;
    if(!before||document.hidden)return;
    try{
      const response=await control('pair_status',{code:before.data.code});
      if(!response.active&&before===conn){conn=null;await reload();toast('配对码已使用或失效。需要再次连接时请重新生成。')}
    }catch{}
  },4000);
  tick=setInterval(countdown,1000);countdown()
}
function steps(){
  return section(`<h3>第一次连接</h3><ol class="steps">
  <li>在安卓手机安装「短视频文案」。可接入同一个可信网络，或用「USB连接手机.cmd」通过数据线连接。</li>
  <li>选择电脑地址和登录身份，点击「生成配对码」。</li>
  <li>在手机「我的 → 连接工作室」里扫码，核对电脑地址，确认连接。</li>
  <li>电脑保持开机。如果换了网络，请重新启动工作室并配对。</li></ol>`+hint('不方便扫码时，可以导入连接文件。配对信息在十分钟内有效，使用后即失效。'))
}
function statusBox(){
  const state={done:'已完成',queued:'排队中',running:'进行中',error:'未完成',cancelled:'已取消'};
  return section(topic('本机运行情况',tab('logs','查看记录'))+line('语言与图片模型',mark(overview.model?'已加载':'按需加载'))+
    line('文案与处理结果',mark(overview.counts.history+' 条'))+line('文件占用',mark(sizeOf(overview.storage)))+
    overview.jobs.map(x=>line(esc(state[x.state]||x.state),mark(x.n+' 项'))).join(''))
}
function overviewPage(){
  const c=overview.counts,unread=overview.tickets.filter(t=>!t.answer).length;
  return section(`<div class="status">本机后台运行中</div><h2>${esc(overview.settings.brand)}</h2><p>${overview.settings.personal?'个人模式已开启，创作工具不限次数。':'会员模式已开启，可管理用户额度和订单。'}<br>文案、素材和生成记录保存在这台电脑。</p>`,'banner')+
    `<div class="counters">${[['users','用户',c.users],['materials','素材',c.materials],['logs','处理任务',c.jobs],['tickets','待回复',unread],['orders','会员订单',c.orders]].map(([id,t,num])=>`<button data-act="section" data-value="${id}">${t}<b>${num}</b></button>`).join('')}</div>`+
    '<div class="sidepair">'+devices()+'<div class="stack">'+statusBox()+section(topic('连接指引',tab('devices','查看步骤'))+hint('手机和电脑连接到同一网络后，在手机的「我的」里扫描配对码。'))+'</div></div>'
}
function usersPage(){
  return section(topic('已登录或已配对的用户')+hint('撤销登录会让这个用户的所有设备退出。机主始终可从这台电脑重新登录。')+overview.users.map(u=>line(`<div class="detail"><b>${esc(u.nickname)}</b>${mark(u.is_owner?'机主':u.disabled?'已禁用':'正常',u.disabled)}${u.member_until>Date.now()/1000?mark('会员至 '+dateOnly(u.member_until)):''}</div>`+
    hint((u.login||'未设置账号')+' · '+u.id.slice(0,8)+' · '+dateOnly(u.created)+' 加入'),
    action('changeDays','会员',u.id)+(u.login?action('resetAsk','找回码',u.id):'')+action('revokeAsk','撤销登录',u.id,'outline')+(u.is_owner?'':action('disableAsk',u.disabled?'启用':'禁用',u.id,u.disabled?'second':'danger')))).join(''))
}
function materialsPage(){
  return section(topic('文案素材',btn('editMat','添加素材','primary small','create'))+hint('这里的内容会同步到手机「文案素材」。每个用户可以另存一份到自己的文案。')+
    '<div class="flow gap">'+action('importMats','批量导入')+action('exportMats','导出全部素材')+'</div>'+
    `<input type="search" id="find" placeholder="搜索分类、标题或正文" value="${esc(find)}"><div id="matches"></div>`)
}
async function renderMatches(more=false){
  const seq=++librarySeq;
  const r=await control('library',{q:find.slice(0,160),offset:more?overview.materials.length:0});
  if(seq!==librarySeq||view!=='materials')return;
  const list=overview.materials=more?overview.materials.concat(r.items):r.items;
  $('#matches').innerHTML=list.map(x=>line(`<div class="detail">${mark(x.category)}<b>${esc(x.title)}</b></div><div class="subbody">${esc(x.body)}</div>`,
    action('editMat','编辑',x.id)+action('rmAsk','删除',x.id,'danger'))).join('')+(r.more?btn('moreLib','加载更多','second full'):'')||empty('没有找到素材','可换个关键词，或添加新文案。')
}
function ticketsPage(){
  const table=overview.tickets.slice().sort((a,b)=>!!a.answer-!!b.answer);
  return table.map(t=>section(topic(t.kind,mark(t.answer?'已回复':'待回复',!t.answer))+hint(t.nickname+' · '+renderTime(t.updated))+`<div class="subbody">${esc(t.body)}</div>`+(t.answer?note(t.answer):'')+action('reply',t.answer?'修改回复':'回复',t.id))).join('')||section(empty('没有待处理的反馈','手机用户提交的建议、投诉和客服问题会出现在这里。','', 'chat'))
}
function ordersPage(){
  const labels={pending:'待支付',paid:'已支付',cancelled:'已取消'};
  return section(topic('会员订单',tab('config','价格和渠道'))+hint('线下订单请核实收款后再确认。线上订单只接受已签名的支付回执。')+
    (overview.orders.map(o=>line(`<div class="detail"><b>${esc(o.nickname)} · ${esc(o.plan)}</b>${mark(labels[o.state],o.state==='pending')}${cash(o.cents)}</div>`+
      hint(channelName[o.channel]+' · '+renderTime(o.created))+hint('订单 '+o.id)+(o.reference?hint('流水 '+o.reference):''),
      o.channel==='manual'&&o.state==='pending'?action('orderAsk','核实收款',o.id):'')).join('')||empty('还没有订单','个人模式无需购买会员。')))
}
function settingsPage(){
  const st=overview.settings;
  const lineIn=(k,t,m=1200)=>`<label>${t}${input(k,t,st[k],'text','maxlength="'+m+'"')}</label>`;
  const box=(k,text)=>`<label class="setting"><input type="checkbox" id="${k}" ${st[k]?'checked':''}>${text}</label>`;
  const num=(k,t,val,min=1)=>`<label>${t}${input(k,t,val,'number',`min="0" step="${min}"`)}</label>`;
  return '<div class="twocol"><div>'+section('<h3>使用方式</h3>'+box('personal','个人模式，所有用户均可免费使用')+box('registration','允许新用户在手机上自行注册')+
    hint('关闭注册后，仍可通过配对码新增用户。')+num('free_daily','普通账号每 24 小时可用额度',st.free_daily)+
    '<div class="twocol">'+num('price30','月费（元）',st.price30/100,0.01)+num('price365','年费（元）',st.price365/100,0.01)+'</div>'+hint('仅会员模式启用额度和价格。价格为 0 时订单自动生效。'))+
    section('<h3>外部渠道</h3>'+Object.entries({sms:'短信验证',carrier:'运营商认证',pay:'微信 / 支付宝收款'}).map(([k,l])=>line(l,mark(overview.channels[k]?'已配置':'未配置',!overview.channels[k]))).join('')+hint('使用自有服务的 HTTPS 地址和签名密钥启用。密钥只保存在服务端。'))+'</div><div>'+
    section('<h3>工作室信息</h3>'+lineIn('brand','工作室名称',40)+lineIn('welcome','欢迎语')+lineIn('contact','联系说明')+lineIn('algorithm','算法说明')+lineIn('filing','备案信息')+lineIn('share','安装包分享地址（HTTPS）'))+
    section('<h3>自定义检测词</h3>'+hint('最多 400 个，用换行或逗号分开。')+`<textarea id="words" aria-label="自定义检测词">${esc(st.words.join('\n'))}</textarea>`)+'</div></div>'+
    '<div class="between">'+btn('saveSettings','保存设置','primary','save')+btn('stopAsk','关闭工作室','outline')+'</div>'
}
function logsPage(){
  const labels={membership:'调整会员',revoke:'撤销登录',disable:'更改账号状态'};
  return '<div class="sidepair">'+section('<h3>最近的管理操作</h3>'+(overview.audit.map(x=>line(esc(labels[x.event]||x.event)+' '+(x.target?hint('关联编号 '+x.target):''),stamp(x.created))).join('')||empty('暂无操作记录')))+statusBox()+'</div>'
}
function draw(){
  $('#sectionTitle').textContent=sections[view][0];
  $('#sections').innerHTML=Object.entries(sections).map(([k,[name,ic]])=>btn('section',name,k===view?'on':'',ic,k)).join('');
  $('#deskActions').innerHTML=btn('refresh','刷新','outline small')+btn('launch','打开创作台','primary','create');
  $('#content').innerHTML=({overview:overviewPage,devices:()=>'<div class="sidepair">'+devices()+steps()+'</div>',users:usersPage,materials:materialsPage,tickets:ticketsPage,orders:ordersPage,config:settingsPage,logs:logsPage})[view]();
  showCode();
  if(view==='materials')later(renderMatches())
}
async function reload(){
  overview=await control('overview');
  draw()
}
async function issueCode(){
  conn=await control('pair',{address:addr,owner:asOwner});draw()
}
function editMaterial(item={}){
  dialog(item.id?'编辑素材':'添加素材',field('分类',input('mcat','如，视频开头',item.category,'text','maxlength="20"'))+field('标题',input('mtitle','请输入标题',item.title,'text','maxlength="80"'))+field('正文',`<textarea id="mbody" maxlength="10000">${esc(item.body)}</textarea>`)+btn('saveMat','保存素材','primary full','save',item.id||''))
}
function requestValue(label,tip,op,id,caption,extra=''){
  dialog(label,'<p>'+esc(tip)+'</p>'+extra+`<div class="actions">${btn('dismiss','取消','outline')+btn(op,caption,'primary','',id)}</div>`)
}
async function run(b){
  const a=b.dataset.act,v=b.dataset.value||'';
  const u=overview?.users.find(u=>u.id===v);
  switch(a){
    case 'dismiss':return hide();
    case 'stopAsk':return confirmAction('关闭电脑后台？','手机将暂时断开，已保存的文案会保留。再次双击「启动工作室.cmd」即可继续。','stopNow','','确认关闭');
    case 'stopNow':
      await control('shutdown',{confirm:true});clearInterval(codeTimer);clearInterval(tick);hide();
      sessionStorage.removeItem('panel');$('#sections').replaceChildren();$('#deskActions').replaceChildren();
      $('#sectionTitle').textContent='短视频文案';
      $('#content').innerHTML=section(empty('工作室正在关闭','数据已保存在本机。你可以关闭这个标签页，稍后双击「启动工作室.cmd」重新打开。'));return;
    case 'refresh':await reload();return toast('已刷新');
    case 'section':view=v;draw();window.scrollTo(0,0);return;
    case 'launch':{
      const win=window.open('about:blank','_blank');
      try{
        const url='/#session='+encodeURIComponent((await control('open')).token);
        if(win){win.opener=null;win.location.replace(url)}else location.assign(url)
      }catch(e){win?.close();throw e}return
    }
    case 'newCode':return issueCode();
    case 'dropCode':if(conn)await control('cancel_pair',{code:conn.data.code});conn=null;draw();return toast('配对码已失效');
    case 'moreLib':return renderMatches(true);
    case 'importMats':return migration.help(true);
    case 'pickImport':return migration.choose(true);
    case 'templateFile':return migration.template();
    case 'importNow':await migration.commit(b=>control('import_materials',b));find='';return reload();
    case 'exportMats':return migration.downloadAll(b=>control('library',b),'文案素材');
    case 'getCode':{
      if(!conn)await issueCode();
      const link=document.createElement('a');
      link.download='短视频文案-一次性连接.json';link.href=URL.createObjectURL(new Blob([JSON.stringify(conn.data)],{type:'application/json'}));
      link.click();setTimeout(()=>URL.revokeObjectURL(link.href),10000);return
    }
    case 'pin':return putClip(overview.connection.pin);
    case 'copyAddr':return putClip(addr);
    case 'editMat':return editMaterial(overview.materials.find(x=>x.id===v));
    case 'rmAsk':return confirmAction('删除这份素材？','个人另存的文案会继续保留。','remove_material',v,'删除');
    case 'saveMat':await control('material',{id:v,category:val('mcat'),title:val('mtitle'),body:val('mbody')});find='';break;
    case 'reply':{
      const t=overview.tickets.find(t=>t.id===v);
      return requestValue('回复 '+t.nickname,t.body,'saveReply',v,'保存回复',`<textarea class="gap" id="answer" maxlength="3000" placeholder="输入答复">${esc(t.answer)}</textarea>`)
    }
    case 'saveReply':await control('reply',{id:v,answer:val('answer')});break;
    case 'orderAsk':{
      const o=overview.orders.find(o=>o.id===v);
      return requestValue('确认收到 '+cash(o.cents)+'？',o.nickname+' 将获得 '+o.plan+'。请填写实际收款流水。','confirm',v,'确认已收款',input('receipt','收款流水号','','text','maxlength="100" class="gap"'))
    }
    case 'confirm':await control('confirm',{id:v,reference:val('receipt')});break;
    case 'resetAsk':return requestValue('生成一次性找回码？','请先核实 '+u.login+' 的身份。持码者可重设密码。','reset',v,'生成找回码');
    case 'reset':{
      const r=await control('reset',{id:v});
      dialog('一次性找回码',`<strong class="reset-code">${esc(r.code)}</strong>`+note('十分钟内有效。使用后旧密码和其他设备的登录都将失效。'));return
    }
    case 'revokeAsk':return confirmAction('撤销登录？',u.nickname+' 将在所有设备退出。','revoke',v,'撤销');
    case 'disableAsk':return confirmAction(u.disabled?'启用账号？':'禁用账号？',u.nickname+' 的登录状态将重置。','disable',v);
    case 'changeDays':return requestValue('调整会员有效期',u.nickname+' 的会员将顺延指定天数。填 0 会终止会员。','membership',v,'确认调整',input('days','新增天数','30','number','min="0" max="3650" class="gap"'));
    case 'membership':if(!val('days')||!Number.isInteger(Number(val('days'))))throw new Error('请输入整数天数。');await control(a,{id:v,days:Number(val('days'))});break;
    case 'remove_material':case 'revoke':case 'disable':await control(a,{id:v});break;
    case 'saveSettings':{
      const values={};
      for(const key of ['brand','welcome','contact','filing','share','algorithm'])values[key]=val(key);
      for(const key of ['personal','registration'])values[key]=$('#'+key).checked;
      for(const key of ['price30','price365','free_daily']){
        if(!val(key)||!$('#'+key).checkValidity())throw new Error('请检查价格和次数。');
        values[key]=Math.round(Number(val(key))*(key==='free_daily'?1:100))
      }
      values.words=val('words').split(/[\n,，]/).map(x=>x.trim()).filter(Boolean);
      await control('settings',{values});break
    }
    default:return
  }
  hide();await reload();toast('已保存')
}
document.addEventListener('click',async e=>{
  if(e.target===$('#sheet')){hide();return}
  const b=e.target.closest('button[data-act]');if(!b||b.disabled)return;
  b.disabled=true;try{await run(b)}catch(e){toast(e.message||'操作未完成')}finally{b.disabled=false}
});
document.addEventListener('change',e=>{
  if(['identity','address'].includes(e.target.id)){
    if(conn)later(control('cancel_pair',{code:conn.data.code}));
    addr=val('address');asOwner=val('identity')==='owner';conn=null;draw()
  }
});
document.addEventListener('input',e=>{if(e.target.id==='find'){find=e.target.value;clearTimeout(filterTimer);filterTimer=setTimeout(()=>later(renderMatches()),150)}});
document.addEventListener('keydown',e=>{if(e.key==='Escape')hide()});
reload().catch(e=>{$('#content').innerHTML=section(empty('需要本机管理员登录',e.message,btn('refresh','重新连接','primary'),'device'))});
