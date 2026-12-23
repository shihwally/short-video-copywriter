'use strict';
const guide=[
 ['如何获取视频链接？','在来源应用内找到「分享」，选择「复制链接」。回到首页打开链接转文字或视频提取，点「粘贴」。只有站点允许直接读取的内容才能提取。分享地址失效或需要登录时，请使用有权保存的本地文件。'],
 ['如何从微信或 QQ 读取文件？','打开聊天里的文件，点右上角菜单，用「另存为」或「用其他应用打开」保存到手机。回到「文件转文字」点文件类型，在系统选择器里按文件名搜索。也能从文件管理器分享给短视频文案。'],
 ['视频转文字与字幕','选择带声音的 MP4、MOV 或 MKV，点「开始转写」。可在「处理任务」中查看进度，完成后导出带时间轴的 SRT。导入剪辑软件时，将字幕起点对齐到视频起点。'],
 ['图片和手写识别','拍摄时让镜头正对纸面，减少阴影和反光。印刷材料选「通用文字」，手写稿选「手写识别」，对照原文校正姓名、日期和数字。'],
 ['我的电脑怎么连接？','电脑上打开「启动工作室.cmd」，在本机管理页生成一次性配对码。手机与电脑连同一局域网，在「我的」里选择「连接工作室」，扫描二维码。电脑休眠后需要唤醒并重新启动后台。'],
 ['如何连续处理文案？','在结果页先保存修改，再点「继续处理」，可以改写、翻译、提取关键词、生成摘要、检测风险词或者朗读。原结果仍在历史记录里。']
];
const policy={
 privacy:['隐私说明','手机离线模式把输入、生成内容和历史保存在手机上。电脑加速模式会把提交的素材发给已配对的工作室。自动切换模式会尝试使用配对电脑，成功时两端各保存一份结果。应用不会在后台读取剪贴板或扫描整个相册。','文字写作、识别和配音使用本机模型。导入公开链接时，当前处理任务的设备会访问你输入的来源站点。短信、号码认证和支付只有配置自有渠道后才可用，相关操作需向对应服务提交必要资料。','临时上传会在后续清理时移除。删除历史会同时删除其输出文件。注销账号会删除该账号的工作室数据。手机或电脑上另存的文件以及自行制作的备份需要另行管理。'],
 terms:['使用约定','请只处理自己拥有或获准使用的内容。录制和上传之前，请尊重相关人员的意愿。不要利用服务冒用身份、伪造评价或侵害他人权益。','写作结果为模型生成的草稿，可能有错漏。涉及事实、引用、专业判断以及发布要求时，请在使用前自行核对。','个人模式默认开放功能，不自动扣费。若管理者开放付费方案，以订单确认前显示的价格、期限和收款渠道为准。'],
 collect:['个人信息收集清单','连接设置与会话凭证用于连接你的工作室。注册时保存自选账号、加盐密码摘要、昵称和可选简介，号码认证启用时才保存已核验的手机号码。','选择的文件、文案和录音用于完成你发起的任务。任务状态、输出和创作表单参数保存在对应设备的历史目录。手机端反馈仅存本机，电脑模式的反馈与订单保存在工作室。'],
 sharing:['第三方信息共享清单','应用无广告。手机端的印刷体识别使用随包提供的 ML Kit 中文模型。文件选择、拍照、分享与下载使用系统组件。你发起链接提取后，当前处理设备会向公开站点请求内容。手机读取微博、今日头条时，可在本次任务中使用平台返回的临时访客信息，任务结束后舍弃。应用不会读取浏览器的登录资料。','如自行启用短信、运营商认证或支付连接器，相关手机号码、订单编号、金额或验证结果会交给你配置的服务商。管理者应先填写实际渠道和说明。'],
 algorithm:['算法及备案公示'],
 permissions:['权限与安全','相机仅在扫码或拍照时启用，麦克风仅用于主动录音。选择和保存文件使用系统授权的文件地址。','请保管配对二维码和登录信息，不要向陌生人展示。更换电脑时请重新配对。可在电脑管理页撤销设备会话。']
};
let captchaKey='',connectorChallenge='';
function welcomePage(){
  document.title='欢迎使用短视频文案';
  $('#app').innerHTML=`<main class="main welcome">
    <div class="sun"><div class="intro">短视频文案</div><span>从一段素材，写成一篇稿</span></div>
    <section class="panel"><h2>开始前，请了解你的数据存在哪里</h2>
    <div class="introline">${icon('device')}<span>手机离线模式可以直接创作。选择电脑加速或自动切换后，提交的内容可能会发送到你配对的电脑。</span></div>
    <div class="introline">${icon('shield')}<span>只有主动拍照、录音或选择文件时，才会使用相应权限。提取公开链接时，需要联网访问素材来源网站。</span></div>
    <p class="sm">${jump('terms','使用约定','plain')}　${jump('privacy','隐私说明','plain')}　${jump('permissions','权限说明','plain')}</p>
    ${btn('enterStudio','开始使用','primary full gap','check','home')}
    ${btn('enterStudio','先连接我的电脑','second full gap','qr','connect')}
    </section></main>`
}
function offlineHint(){
  return `<div class="alert reconnect"><span>电脑暂未连接，请确认工作室已启动。</span>${btn('reconnect','重新连接','outline small')}${env?btn('setMode','手机离线','second small','','phone'):''}</div>`
}
const appVersion='2.1.2';
const sponsors=[
  {id:'wechat',label:'微信支付',app:'微信',file:'sponsor-wechat.png'},
  {id:'alipay',label:'支付宝',app:'支付宝',file:'sponsor-alipay.jpg'}
];
function sponsorCard(item){
  return `<button type="button" class="sponsor-preview" data-act="sponsorOriginal" data-value="${item.id}" aria-label="查看${item.label}赞助码原图">
      <span class="sponsor-code ${item.id}"><img src="${item.file}" alt="${item.label}赞助码"></span>
      <span>查看原图 ${icon('next',13)}</span>
    </button>
    ${btn('sponsorSave','保存到相册','primary full','save',item.id)}
    <p class="hint">${'保存后，打开'+item.app+'「扫一扫」，从相册选取图片。'}</p>`
}
const projectHome='https://github.com/shihwally/short-video-copywriter';
function communityPanel(){
  return `<section class="panel community-panel">
    <h2>联系作者</h2>
    <p class="hint">在 GitHub 公开留言，作者和其他用户都能看到。请先移除私人信息。不会自动上传你的文件或记录。</p>
    <div class="actions">${btn('community','报告 Bug','primary','tip','bug')+btn('community','提问或建议','outline','chat','question')}</div>
    ${btn('community','查看留言与回复','plain full','','issues')}
  </section>`
}
async function communityAction(key,approved=false){
  const destinations=new Map([
    ['bug','/issues/new?template=bug.yml'],['question','/issues/new?template=question.yml'],
    ['issues','/issues'],['guide','/blob/main/docs/guide.md'],['repo',''],
    ['versions','/releases/latest'],['terms','/blob/main/THIRD_PARTY_NOTICES.md']
  ]);
  if(!destinations.has(key))return;
  const url=projectHome+destinations.get(key);
  if(!approved&&(key==='bug'||key==='question')){
    dialog(key==='bug'?'报告 Bug':'提问或建议',`<p class="hint">接下来会打开 GitHub。登录后填写表单，确认提交才会公开。请勿附上密码、验证码、私人作品或未遮盖的截图。</p>
      <p class="hint">当前版本 ${appVersion} · ${deviceLabel()}</p>
      <div class="actions">${btn('dismiss','取消','outline')+btn('communityOpen','前往 GitHub','primary','',key)}</div>`);
    return
  }
  return openUrl(url)
}
function aboutPage(){
  const enabled=env&&phoneState?.supportArt===true;
  const invitation=enabled?`<section class="panel sponsor">
      <h2>${icon('heart',20)}欢迎赞助</h2>
      <p class="hint">短视频文案是一款开源 App。<br>赞助完全自愿，不影响任何功能的使用。</p>
      <div class="sponsor-options" role="group" aria-label="赞助方式">
        ${sponsors.map((item,i)=>`<button type="button" data-act="sponsorSelect" data-value="${item.id}" aria-pressed="${i===0}" aria-controls="sponsor-card">${item.label}</button>`).join('')}
      </div>
      <div id="sponsor-card" aria-live="polite">${sponsorCard(sponsors[0])}</div>
    </section>`:'';
  page('关于本 App',`<div class="about-app">
    <div class="sun"><b>短视频文案</b><span>版本 ${appVersion} · 开源 App</span></div>
    ${invitation}
    ${communityPanel()}
    <div class="menu">${menuRow('guide','详细使用指南','doc','GitHub','community')+
      menuRow('repo','查看源码','create','MIT','community')+
      menuRow('versions','下载最新版本','save','GitHub','community')+
      menuRow('terms','第三方组件与许可','doc','','community')}</div>
  </div>`)
}
async function sponsorAction(action,id){
  const item=sponsors.find(entry=>entry.id===id);
  if(route!=='about'||!item||!env||!phoneState?.supportArt)return;
  if(action==='sponsorSelect'){
    for(const option of document.querySelectorAll('.sponsor-options button'))
      option.setAttribute('aria-pressed',String(option.dataset.value===id));
    $('#sponsor-card').innerHTML=sponsorCard(item);
    return
  }
  if(action==='sponsorOriginal'){
    dialog(item.label+' · 原图',`<img class="sponsor-original" src="${item.file}" alt="${item.label}赞助码原图">`);
    return
  }
  const path=item.file,name='短视频文案-'+item.app+'赞助码.'+path.split('.').pop();
  if(action==='sponsorFile'&&env){
    hide();
    await bridge('download',{path,name});
    return toast('原图已保存')
  }
  if(action!=='sponsorSave')return;
  try{
    await bridge('album',{path,name});
    toast(item.app+'赞助码已保存到相册')
  }catch(error){
    if(route!=='about')return;
    dialog('保存原图','<p class="hint">无法保存到相册。你可以选择文件夹保存'+item.app+'赞助码原图。</p>'+
      btn('sponsorFile','选择文件夹','primary full','save',id))
  }
}
function userMenu(){
  return `${offline?offlineHint():''}<div class="profile"><span class="avatar">${esc(me?.avatar||'文')}</span><div class="grow"><h2>${esc(me?.nickname||'登录我的工作室')}</h2>
    <div class="hint nogap">${esc(me?.bio||(me?(mobileLocal()?deviceLabel():me.is_owner?'机主账号':me.login||'已连接'):'扫码配对或用账号登录'))}</div></div>
    ${me?square('go','next','修改信息','profile'):jump('connect','连接','second small')}</div>
    <div class="member"><div class="between"><div><h2>${icon('crown',21)}${!me?'个人工作室':me.unlimited?'已开放全部功能':'会员与订单'}</h2>
     <p>${!me?'连接自己的电脑，免费使用创作工具':settings.personal?'个人模式，免费使用，不限次数':me.is_owner?'机主可使用全部工具':me.member_until>Date.now()/1000?'到期日 '+dateOnly(me.member_until):'查看可用方案和订单'}</p></div>
    ${me?jump('member','查看','small'):jump('connect','连接','small')}</div></div>
    <div class="menu">${menuRow('about','关于本 App','about',phoneState?.supportArt?'开源与赞助':'开源与反馈')}</div>
    <div class="menu">${menuRow('history','历史记录','history')+menuRow('favorite','我的收藏','favorite','','historyGroup')+menuRow('note','文案草稿','create','','historyGroup')+menuRow('jobs','处理任务','audio')}</div>
    <div class="menu">${env?menuRow('modes','运行模式','device',deviceLabel()):''}${mobileLocal()?menuRow('pair','连接工作室','qr',phoneState.paired?'已配对':'可选','phonePair'):menuRow('connect','连接工作室','device',me?'已连接':'未连接')}${menuRow('profile','修改信息','mine')+(mobileLocal()?menuRow('storage','手机存储空间','doc'):menuRow('password','设置或修改密码','unlock'))+menuRow('orders','会员订单','doc')}</div>
    <div class="menu">${menuRow('help','使用教程','tip')+menuRow('support','在线客服','contact')+menuRow('feedback','意见建议','chat')+menuRow('complaint','举报或投诉','shield')+menuRow('tickets','我的反馈','inbox')+menuRow('share','分享应用','share','','shareApp')+menuRow('settings','设置','settings')}</div>
    <p class="hint center">短视频文案 ${appVersion} · ${deviceLabel()}</p>`
}
function connectionPage(){
  const target=server||'';
  page('连接工作室',`${env?phoneBadge():''}${offline?offlineHint():''}<div class="panel"><h2>连接你自己的电脑</h2><p class="hint">在电脑上打开「启动工作室.cmd」，手机连到同一网络，然后扫描管理页里的配对二维码。</p>
    ${env?btn('scan','扫描电脑上的二维码','primary full','qr')+'<div class="actions">'+btn('qrImage','从相册识别','second','ocr')+btn('pairFile','导入连接文件','outline','doc')+'</div>':'<div class="hint">电脑端可在管理页点「打开创作台」，或在下方输入管理页显示的一次性配对码。</div>'}
    ${me?`<div class="banner-note">当前账号 · ${esc(me.nickname)}<br>${esc(target||'本机工作室')}</div>`:''}
    </div><div class="panel"><h3>手动连接</h3>${env?field('电脑地址',input('server','https://电脑地址:18742',target||'https://127.0.0.1:18742','url','autocomplete="off"'))+field('证书指纹',input('pin','从管理页复制 64 位指纹',currentQr?.pin||'','text','autocomplete="off" maxlength="64"'),'用于核对工作室身份'):''}
    ${field('一次性配对码',input('code','8 位数字','','text','inputmode="numeric" maxlength="8" autocomplete="one-time-code"'))}
    ${btn('pair','立即配对','primary full','device')}
    <div class="actions">${btn('connectLogin','账号登录','outline')+(settings.registration?btn('connectRegister','注册账号','second'):'')}</div>
    <p class="hint">扫码后会连接到二维码指定的工作室。请只使用自己信任的连接信息。</p></div>`)
}
function authPage(mode){
  const signup=mode==='register',login=mode==='login',reset=mode==='reset',change=mode==='password',sms=mode==='sms';
  const formTitle=signup?'注册账号':reset?'找回密码':change?'设置或修改密码':sms?'短信登录':'账号登录';
  let body='';
  if(sms)body=field('手机号码',input('phone1','请输入手机号','','tel'))+captchaControl()+field('短信验证码',input('smsCode','输入六位数字','','text','maxlength="6" inputmode="numeric"'))+btn('sendSms','获取短信验证码','second full');
  else{
    body=field('登录账号',input('login','手机号或自选账号',change?me?.login||'':'','text','autocomplete="username" maxlength="50"'));
    if(change&&me?.password)body+=field('当前密码',input('oldPass','输入当前密码','','password'));
    if(reset)body+=field('找回码',input('code','输入管理员生成的 8 位找回码','','text','inputmode="numeric" maxlength="8"'))+'<p class="hint">请在电脑管理页「用户」里为此账号生成一次性找回码。10 分钟内有效。</p>';
    body+=field(login?'密码':'新密码',input('pass','至少 8 位','','password','maxlength="128" autocomplete="'+(login?'current-password':'new-password')+'"'));
    if(!login)body+=field('确认密码',input('repeatPass','再次输入新密码','','password','autocomplete="new-password"'));
    if(signup)body+=captchaControl()
  }
  page(formTitle,`<div class="panel">${body}
    ${(signup||sms)?`<div class="row gap"><input id="accept" type="checkbox" aria-label="接受协议"><div class="sm">我已阅读并同意 ${jump('terms','使用约定','plain')} 和 ${jump('privacy','隐私说明','plain')}</div></div>`:''}
    ${btn('authenticate',login||sms?'登录':signup?'创建账号':'保存密码','primary full gap','',''+mode)}
    ${login?`<div class="between gap">${jump('reset','忘记密码','plain')+(settings.registration?jump('register','注册账号','plain'):'')}</div>
     <div class="actions">${jump('connect','扫码登录','second','qr')+(settings.sms?jump('sms','短信登录','outline'):'')}</div>${settings.carrier?btn('carrier','本机号码一键登录','plain full'):''}
     ${!settings.registration?'<p class="hint">首次使用请在电脑端生成配对码。连接后可在「我的」里设置账号和密码。</p>':''}`:''}
    ${sms&&!settings.sms?'<p class="alert">尚未配置短信服务。请使用账号密码或扫码登录。</p>':''}</div>`);
  if(signup||sms)later(refreshCaptcha())
}
function captchaControl(){return field('图片验证码',`<div class="row"><div class="grow">${input('captcha','图片中的字符','','text','maxlength="5"')}</div><button data-act="captcha" aria-label="换一张验证码"><img id="captchaPic" height="43" width="134" alt="点击刷新"></button></div>`)}
async function refreshCaptcha(){
  const d=await api('captcha');
  if($('#captchaPic')){$('#captchaPic').src=d.image;captchaKey=d.key;$('#captcha').value=''}
}
async function accountPage(snapshot){
  const k=route;
  if(k==='about'){aboutPage();return}
  if(k==='mine'){
    page('我的',userMenu(),jump('settings','设置','side','settings'));
    return
  }
  if(k==='connect'){connectionPage();return}
  if(k==='help'){
    page('使用教程',(env?'<section class="panel"><h3>不连接电脑也能使用</h3><p class="note">默认在手机创作，首次打开工具会从安装包准备对应模型。提取新视频链接需要网络，已有视频可从相册导入。点首页的模式栏，能切换到配对电脑或自动选择。</p></section>':'')+guide.map(([t,c])=>`<section class="panel"><h3>${esc(t)}</h3><p class="note">${esc(c)}</p></section>`).join(''));return
  }
  if(policy[k]){
    const [title,...lines]=policy[k];
    if(k==='algorithm')lines.push(settings.algorithm||'写作与看图使用本地语言模型，语音、图片和文档识别由手机或所选电脑执行。',settings.filing||'当前为自用版本，未填写备案信息。');
    page(title,`<section class="panel">${lines.map(t=>'<p class="note gap">'+esc(t)+'</p>').join('')}${k==='permissions'&&env?btn('permissions','打开系统权限设置','second full gap','settings'):''}</section>`);return
  }
  if(k==='settings'){
    page('设置',`${phoneBadge()}<div class="menu">${menuRow('about','关于本 App','about',phoneState?.supportArt?'开源与赞助':'开源与反馈')+menuRow('terms','使用约定','doc')+menuRow('privacy','隐私说明','shield')+menuRow('permissions','隐私设置与授权','settings')+
      menuRow('collect','个人信息收集清单','doc')+menuRow('sharing','第三方信息共享清单','share')+menuRow('algorithm','算法及备案公示','inbox')}</div>
      <div class="menu">${(mobileLocal()?menuRow('pair','连接工作室','qr',phoneState.paired?'已配对':'可选','phonePair'):menuRow('password','设置或修改密码','unlock')+menuRow('connect','工作室地址','device',server||'本机'))+(me?menuRow('storage',mobileLocal()?'手机存储空间':'工作室存储空间','doc'):'')+menuRow('clearLocal','清除本机偏好','trash','','clearLocal')}</div>
       ${mobileLocal()?btn('exportNotes','备份手机文案','second full gap','save'):me?btn('logout','退出登录','outline full gap')+jump('deleteAccount','注销账号','plain red full gap'):jump('connect','去登录','primary full gap')}
       <p class="hint center">${esc(settings.filing||'')}</p>`);return
  }
  if(['register','login','sms','reset'].includes(k)){authPage(k);return}
  if(!me){page('我的工作室',empty('请先连接工作室','账号和记录由你的电脑保存。',jump('connect','连接或登录','primary'),'device'));return}
  if(k==='password'){authPage(k);return}
  if(k==='storage'){
    const data=await api('stats');if(snapshot!==epoch)return;
    page(mobileLocal()?'手机存储空间':'工作室存储空间',`<section class="panel"><h3>${mobileLocal()?'临时文件':'临时上传'}</h3>
      <p class="note">${data.inputs.n} 份文件 · ${sizeOf(data.inputs.bytes)}${mobileLocal()?'':' / 5 GB'}</p>
      <p class="hint">用于重复处理相同的文件。${mobileLocal()?'可以在这里清理缓存，已保存的文案和历史附件都会保留。':'超过 48 小时的临时上传会定期清理。'}手机原件不受影响。</p>
      ${data.busy?'<p class="alert">请等待当前任务完成再清理。</p>':data.inputs.n?btn('askClearInputs','清理临时文件','outline full gap','trash'):''}</section>
      <section class="panel"><h3>历史附件</h3><p class="note">${data.outputs.n} 份文件 · ${sizeOf(data.outputs.bytes)}</p><p class="hint">删除对应历史记录时，会清理这些输出文件。</p>${jump('history','管理历史记录','second full gap','history')}</section>`,btn('retry','刷新','side'));return
  }
  if(k==='profile'){
    page('修改信息',`<section class="panel">${field('昵称',input('nickname','怎么称呼你',me.nickname,'text','maxlength="40"'))+field('头像文字',input('avatar','一个字或符号',me.avatar,'text','maxlength="4"'))+field('简介',textarea('bio','写下个人简介',me.bio||'',180))}
      ${btn('saveProfile','保存资料','primary full gap')}</section>`);return
  }
  if(k==='deleteAccount'){
    page('注销账号',`<div class="panel"><h2>永久移除这个账号</h2><p class="alert">将删除该账号的历史、关联文件、订单和反馈。已另存的文件不会随之删除。此操作无法撤销。</p>${me.password?field('账号密码',input('pass','输入账号密码','','password')):''}${field('手动确认',input('confirm','请输入「确认注销」'))+btn('askClose','注销账号','danger full')}</div>`);return
  }
  if(k==='member'){
    await updateMe();if(snapshot!==epoch)return;
    page(settings.personal?'个人工作室':'会员与续费',`<div class="member"><h2>${icon('crown')}${me.unlimited?'全部功能已开放':'选择使用期限'}</h2><p>${settings.personal?'工作室处于个人模式，所有工具均可使用，无需支付。':me.is_owner?'机主账号长期可用。':me.unlimited?'有效期至 '+dateOnly(me.member_until):'最近 24 小时还可使用 '+me.remaining+' / '+settings.free_daily+' 次模型任务。'}</p></div>
    ${!settings.personal&&!me.is_owner?`<section class="panel">${field('选择期限',choices('plan',['30 天 · ¥'+(settings.price30/100).toFixed(2),'365 天 · ¥'+(settings.price365/100).toFixed(2)]))}
    ${field('收款方式',choices('channel',settings.pay?['线下确认','微信支付','支付宝支付']:['线下确认']))}
    <p class="hint">${settings.pay?'线上支付将打开你配置的收款页。':'线上收款未配置，工作室管理员可核实实际收款后手动确认。'}</p>${btn('askOrder','确认方案','primary full')}</section>`:''}
    <div class="menu">${menuRow('orders','查看订单','doc')}</div>`);return
  }
  if(k==='orders'){
    const data=await api('orders');if(snapshot!==epoch)return;
    page('会员订单',data.items.map(o=>`<div class="panel"><div class="between"><h3>${esc(o.plan)}</h3><span class="badge">${({pending:'待确认',paid:'已开通',cancelled:'已取消'})[o.state]}</span></div><p class="hint mono">${esc(o.id)}</p>
      <div class="between">¥${(o.cents/100).toFixed(2)}<small>${date(o.created)}</small></div>${o.state==='pending'?`<div class="actions">${btn('cancelOrder','取消订单','outline','',''+o.id)}${o.channel==='manual'?jump('support','联系管理员','second'):btn('pay','打开收款页','primary','',o.id)}</div>`:''}</div>`).join('')||empty('还没有订单','个人模式可以直接使用全部功能。',jump('member','查看方案','second')),btn('retry','刷新','side','rewrite'));return
  }
  if(['feedback','complaint','report','support'].includes(k)){
    const t={feedback:'意见建议',complaint:'举报或投诉',report:'内容举报',support:'在线客服'}[k];
    page(t,`${k==='feedback'?communityPanel():''}<div class="panel"><h3>${k==='feedback'?'工作室本地留言':t}</h3><p class="hint">${esc(mobileLocal()?'当前为个人模式，消息只保存在手机。需要联系工作室管理员时，请切换到电脑加速。':settings.contact||'消息发给本机工作室管理员，请勿提交密码。')}</p>
      ${textarea('message','请描述遇到的情况',k==='report'&&latest?'记录编号 '+latest.id+'\n':'',4000)}
      ${btn('sendTicket',mobileLocal()?'保存到手机':'提交到工作室','primary full gap','inbox',t)}</div>${jump('tickets','查看消息和回复','plain full gap')}`);return
  }
  if(k==='tickets'){
    const data=await api('tickets');if(snapshot!==epoch)return;
    page('我的反馈',data.items.map(t=>`<section class="panel"><div class="between"><h3>${esc(t.kind)}</h3><small>${date(t.created)}</small></div>
     <p class="note gap">${esc(t.body)}</p><p class="banner-note">${esc(t.answer||(mobileLocal()?'仅保存在手机':'等待管理员回复'))}</p></section>`).join('')||empty('还没有消息','可以提交使用建议或反馈问题。',jump('feedback','写建议','second')),btn('retry','刷新','side','rewrite'));return
  }
  throw new Error('没有找到这个页面。')
}
