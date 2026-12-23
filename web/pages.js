'use strict';
const tools={
  link_text:['链接转文字',4],video:['视频转文字',2],audio:['音频转文字',1],
  ocr:['图片转文字',3],doc:['文件转文字',5],voice:['语音转文字',4],
  link_media:['视频提取',1],md5:['视频MD5修改',3],materials:['文案素材',5],
  rewrite:['文案改写',4],write:['智能写作',2],continue:['段落续写',1],
  tts:['文字转语音',3],censor:['违禁词检测',4],keywords:['关键词提取',5],
  translate:['文本翻译',1],compare:['文本比较',6],summary:['内容摘要',4],
  caption:['图片配文',2],audio_extract:['提取音频',3],trim:['视频剪辑',1],join:['视频拼接',4],watermark:['添加水印',5]
};
const kinds=['link_text','video','audio','ocr','doc','voice'];
const categories=['热门','全部','短视频','自媒体','营销','电商','写作','创意','办公','教育','生活','旅行','常用'];
const groups={短视频:'video',自媒体:'chat',营销:'tts',电商:'materials',写作:'create',创意:'write',办公:'doc',教育:'materials',生活:'home',旅行:'ocr'};
const hot=[140,14,73,94,95,138,104,113,65,119,133,60,45,141,3,108,80,51,82,88,125,57,24,17];
const langs='自动识别 简体中文 繁体中文 英语 日语 韩语 法语 德语 西班牙语 葡萄牙语 俄语 阿拉伯语 意大利语 泰语 越南语 印度尼西亚语 马来语 菲律宾语 缅甸语 粤语 文言文 荷兰语 印地语 瑞典语 丹麦语 波兰语 芬兰语 捷克语 乌克兰语 土耳其语 斯瓦希里语 希腊语 匈牙利语 冰岛语 罗马尼亚语 希伯来语 孟加拉语 波斯语 乌尔都语 挪威语 保加利亚语 尼泊尔语 高棉语 蒙古语 老挝语 克罗地亚语 斯洛伐克语 塞尔维亚语 哈萨克语 加泰罗尼亚语 爱沙尼亚语 乌兹别克语 拉脱维亚语 立陶宛语 拉丁语 爱尔兰语'.split(' ');
const accepts={video:'video/*',audio:'audio/*,video/*',voice:'audio/*',ocr:'image/*',caption:'image/*',doc:'.doc,.docx,.txt,.pdf,.srt,.csv,.md,.rtf',md5:'video/*',audio_extract:'video/*',trim:'video/*',join:'video/*',watermark:'video/*'};
const help={
 link_text:'复制公开分享链接或带网址的分享文字，支持直接音视频地址。需要登录或授权的内容，请保存到本地后再导入。',
 link_media:'支持公开分享、视频直链和图集。新链接需要联网，请只下载已获授权的作品。',
 video:'选择手机或电脑中的视频，时长不超过 2 小时。转写结果附 SRT 字幕。',
 audio:'支持 MP3、WAV、M4A、AAC、FLAC 等。可识别普通话、粤语、英语、日语和韩语。',
 voice:'录音结束后点开始转写，能用整段原音重新识别并生成 SRT 字幕。也可选择已有录音。',
 ocr:'尽量让文字占满画面，光线均匀。手写稿请拍清笔画，生成后对照检查。',
 caption:'根据画面生成三种配文。可以补充平台、语气和长度。',
 doc:'支持 Word、PDF、TXT、字幕和扫描版 PDF。受保护的文件需要先解除密码。单份文档不超过 150 MB。',
 md5:'为自有视频另存一份包含新元数据的 MP4 文件。原视频保留，画面和声音不重新编码。请勿用于绕过平台规则。',
 rewrite:'基础改写调整表达，高级改写会重组文章结构。使用有权编辑的内容，保留必要的来源。',
 tts:'支持中文与英文。本地合成后可试听，提供 MP3 和 WAV。',
 censor:'用内置风险词和自定词表标出原文中的匹配位置。检查范围限于词表，无法保证平台审核结果。',
 compare:'比较文字差异。删除内容会显示红色删除线，新增内容显示绿色。每篇最多 5 万字。',
 keywords:'按词频、长度筛选关键词。默认提取 5 个，可设置 1 至 30 个。',
 summary:'从原文选择具有代表性的句子，按原顺序排列。默认 1 条，最多 30 条。',
 translate:'可以搜索语言，或填写语言列表以外的目标。小语种的译文请再校对。',
 trim:'输入视频起点和终点，使用秒作为单位，可保留小数。',
 join:'按下方顺序拼接 2 到 8 个视频。不同尺寸会以第一段为基准补边。',
 watermark:'把文字加在视频右下角，原始素材不会被改动。',
 audio_extract:'从带有声音的视频中导出 MP3 文件。'
};
function grid(keys,cls=''){return `<div class="gridbox ${cls}">${keys.map(k=>`<button data-act="tool" data-value="${k}" class="tile c${tools[k][1]}"><span class="symbol">${icon(k,24)}</span><span>${tools[k][0]}</span></button>`).join('')}</div>`}
function home(){
  const list=Object.keys(tools);
  page('首页',`${offline?offlineHint():''}<button class="sun" data-act="tool" data-value="write"><b>${esc(settings.brand||'短视频文案')}</b><span>写一篇新稿 ${icon('right',17)}</span></button>${phoneBadge()}
    ${settings.welcome?'<p class="banner-note">'+esc(settings.welcome)+'</p>':''}
    ${head('提取文案',jump('help','使用说明','','tip'))}${grid(kinds,'extract')}
    ${head('文案工具',jump('complaint','举报或投诉'))}${grid(list.slice(6,18))}
    ${head('更多工具')}${grid(list.slice(18))}
    <div class="menu">${env?menuRow('modes','运行模式','device',deviceLabel()):menuRow('connect',me?'已连接工作室':'连接工作室','device',me?me.nickname:'扫码配对')}${menuRow('jobs','处理任务','history')}</div>`,
    jump('history','历史记录','side','history'))
}
function searchBar(placeholder,value=''){return `<label class="search">${icon('search',19)}${input('query',placeholder,value,'search','autocomplete="off"')}</label>`}
function creation(){
  page('创作',searchBar('搜索 152 个创作工具',searchText)+chips(categories,category,'category')+'<div id="formList"></div>',btn('historyGroup','创作历史','side','history','create'));
  refreshForms()
}
function refreshForms(){
  const q=val('query').trim().toLowerCase();searchText=q;
  let fs=forms;
  if(q)fs=forms.filter(f=>[f.title,f.group,...f.fields.map(x=>x.name),f.fields.find(x=>x.example)?.example].join(' ').toLowerCase().includes(q));
  else if(category==='热门')fs=hot.map(n=>forms[n-1]);
  else if(category==='常用')fs=JSON.parse(local.get('frequent','[]')).map(k=>forms.find(f=>f.key===k)).filter(Boolean);
  else if(category!=='全部')fs=forms.filter(f=>f.group===category);
  $('#formList').innerHTML=(!fs.length?empty(q?'没有找到相关工具':'还没有常用工具',q?'请换一个关键词。':'打开过的创作工具会留在这里。',btn('category','看全部工具','second','','全部'),'search'):
    `<p class="caption">${q?'匹配到':category} ${fs.length} 项</p><div class="form-grid">${fs.map(f=>
      `<button class="form-item" data-act="form" data-value="${esc(f.key)}"><span class="il c${1+categories.indexOf(f.group)%6}">${icon(groups[f.group],20)}</span><span><b>${esc(f.title)}</b><small>${f.group}</small></span></button>`).join('')}</div>`)
}
function formPage(key){
  const f=forms.find(t=>t.key===key);
  if(!f)throw new Error('该表单未找到');
  const used=JSON.parse(local.get('frequent','[]')).filter(v=>v!==key);local.set('frequent',JSON.stringify([key,...used].slice(0,30)));
  const seed=formValues[key]||{};
  const controls=f.fields.map((d,i)=>{
    const id='field'+i, old=seed[d.name]||'',label=d.name;
    if(d.type==='choice')return field(label,choices(id,d.options,old));
    if(d.type==='body')return `<div class="field"><div class="between"><div class="label">${esc(label)}</div>${btn('example','填入示例','plain','',String(i))}</div>
      ${textarea(id,'例如，'+d.example,old,d.limit)}<div class="toolbar">${btn('risk','敏感词检测','','censor',id)}</div></div>`;
    return field(label,d.type==='number'?input(id,'最多 '+d.limit,old,'number',`min="0.1" max="${d.limit}" step="any"`):
        input(id,'请输入'+label,old,'text',`maxlength="${d.limit}"`),'选填')
  }).join('');
  page(f.title,`<section class="panel">${controls}</section>
    <div class="actions">${btn('resetForm','清空内容','outline')}${btn('submitForm','开始生成','primary','write')}</div>
    <p class="hint">结果由本机 AI 生成，请核对事实与引用。</p>`,jump('report','举报','side'))
}
function formData(){
  const f=forms.find(t=>t.key===arg),values={};
  f.fields.forEach((d,i)=>{
    const id='field'+i;let v=d.type==='choice'?choice(id):val(id).trim();
    if((d.type==='body'||d.type==='choice')&&!v)throw new Error('请填写'+d.name);
    if(d.type==='number'&&v&&(Number(v)<=0||Number(v)>d.limit))throw new Error('请检查'+d.name+'，上限为 '+d.limit);
    if(v)values[d.name]=v
  });return values
}
let publicSites={};
function validPublicChoice(c){
  if(!c||typeof c.share!=='string')return false;
  if(c.service==='krypt-media-api.onrender.com')
    return !c.verifyWith&&c.mediaHost===c.service&&c.platform==='YouTube'&&
      validPublicChoice({...c,service:'downloader-api.bhwa233.com',mediaHost:'googlevideo.com'});
  if(c.service==='clipforge-production-c07ae792.up.railway.app')
    return !c.verifyWith&&c.mediaHost===c.service&&c.platform==='Vimeo'&&/^https:\/\/vimeo\.com\/[1-9][0-9]{4,11}$/.test(c.share);
  if(c.service==='save.brianrianrehan.com'&&c.mediaHost===c.service&&!c.verifyWith){
    if(!['YouTube','TikTok','Instagram','Pinterest','Facebook'].includes(c.platform))return false;
    const fb=c.platform==='Facebook';
    return validPublicChoice({...c,service:fb?'backend1.tioo.eu.org':'downloader-api.bhwa233.com',
      mediaHost:fb?'d.rapidcdn.app':c.platform==='YouTube'?'googlevideo.com':'downloader-api.bhwa233.com'})
  }
  if(c.service==='www.socialdownloader.space'&&c.mediaHost===c.service){
    const expected={X:'api.fxtwitter.com',Reddit:'dl-reddit.com',Dailymotion:'downloader-api.bhwa233.com'};
    return Object.prototype.hasOwnProperty.call(expected,c.platform)&&c.verifyWith===expected[c.platform]&&
      validPublicChoice({...c,verifyWith:'',service:c.verifyWith,mediaHost:c.platform==='X'?'video.twimg.com':c.verifyWith})
  }
  if(c.verifyWith)return false;
  if(c.service==='downloader-api.bhwa233.com'&&c.platform==='YouTube')
    return c.mediaHost==='googlevideo.com'&&/^https:\/\/(?:youtu\.be\/|www\.youtube\.com\/(?:watch\?v=|shorts\/))[a-zA-Z0-9_-]{11}$/.test(c.share);
  if(c.service==='downloader-api.bhwa233.com'&&c.mediaHost===c.service){
    const forms={
      Pinterest:/^https:\/\/www\.pinterest\.com\/pin\/[1-9][0-9]{7,23}\/$/,
      Instagram:/^https:\/\/www\.instagram\.com\/reel\/[A-Za-z0-9_-]{6,24}\/$/,
      Vimeo:/^https:\/\/vimeo\.com\/[1-9][0-9]{4,11}$/,
      Dailymotion:/^https:\/\/www\.dailymotion\.com\/video\/[A-Za-z0-9]{5,18}$/,
      Threads:/^https:\/\/www\.threads\.(?:com|net)\/@[A-Za-z0-9._]{1,32}\/post\/[A-Za-z0-9_-]{6,32}$/,
      Twitch:/^https:\/\/(?:www\.twitch\.tv\/[A-Za-z0-9_]{2,30}\/clip|clips\.twitch\.tv)\/[A-Za-z0-9_-]{6,113}$/,
      TikTok:/^https:\/\/www\.tiktok\.com\/@[A-Za-z0-9._]{1,32}\/video\/[1-9][0-9]{14,20}$/
    };
    return Object.prototype.hasOwnProperty.call(forms,c.platform)&&!c.share.includes('..')&&forms[c.platform].test(c.share)
  }
  if(c.service==='v.mtotech.com')return c.platform==='微信视频号'&&c.mediaHost==='finder.video.qq.com'&&/^https:\/\/weixin\.qq\.com\/sph\/[A-Za-z0-9_-]{4,128}$/.test(c.share);
  if(c.service==='dl-reddit.com')return c.platform==='Reddit'&&c.mediaHost===c.service&&/^https:\/\/www\.reddit\.com\/r\/[a-zA-Z0-9_]{2,40}\/comments\/[a-z0-9]{4,14}\/$/.test(c.share);
  if(c.service==='backend1.tioo.eu.org')return c.platform==='Facebook'&&c.mediaHost==='d.rapidcdn.app'&&/^https:\/\/www\.facebook\.com\/[a-zA-Z0-9][a-zA-Z0-9.]{1,63}\/videos\/[1-9][0-9]{6,24}\/$/.test(c.share);
  return c.service==='api.fxtwitter.com'&&c.platform==='X'&&c.mediaHost==='video.twimg.com'&&/^https:\/\/x\.com\/[a-zA-Z0-9_]{1,15}\/status\/[1-9][0-9]{10,21}$/.test(c.share)
}
function publicLabel(c){return c.platform==='微信视频号'?'视频号':c.platform}
// A share may contain a profile and a video, or two adjacent pasted links.
// Keep candidates in the input until a person chooses one. Never send the first by default.
function shareURLs(text){
  const raw=String(text||'').match(/https?:\/\/(?:(?!https?:\/\/)[^<>\s"'　、。，【】「」『』《》“”‘’！；（）：\u200b\ufeff])+/ig)||[];
  return [...new Set(raw.map(u=>u.replace(/[.,;!！）):？】」》’”\]]+$/,'')))];
}
function shareSite(text){
  const links=shareURLs(text);
  const str=links.length===1?links[0]:null;
  if(!str||str.length>4096||str.includes('\\'))return null;
  try{
    const u=new URL(str.replace(/[.,;!！）):？】」》’”\]]+$/,''));
    if(u.port||u.username||u.password||!['http:','https:'].includes(u.protocol))return null;
    const host=u.hostname.toLowerCase().replace(/\.$/,'');
    const label=host==='weixin.qq.com'&&u.pathname.startsWith('/sph/')?'微信视频号':
      Object.keys(publicSites).find(name=>publicSites[name].some(d=>host===d||host.endsWith('.'+d)));
    if(!label)return null;
    u.protocol='https:';
    return {url:u.href,label}
  }catch{return null}
}
function shareActions(text,compact=false){
  const urls=shareURLs(text);
  if(urls.length>1&&!compact){
    const panel=urls.slice(0,12).map((address,i)=>{
      const site=shareSite(address);
      let title=site?.label||'网址',id='';
      try{
        const u=new URL(address);
        if(!site&&!u.password&&!u.username)title=u.hostname.slice(0,36);
        const part=site?.label==='YouTube'&&u.pathname==='/watch'?u.searchParams.get('v'):u.pathname.split('/').filter(Boolean).pop();
        if(site&&/^[a-zA-Z0-9_-]{3,64}$/.test(part||''))id=' · '+(part.length>14?'…'+part.slice(-12):part);
      }catch{}
      return btn('pickShareURL',(i+1)+' · '+title+id,'second full gap','',String(i));
    }).join('');
    return '<div class="share-picker" role="group" aria-label="选择网址"><b>找到 '+urls.length+' 个网址，请选一条</b><p class="hint">'+
      (urls.length>12?'只显示前 12 条，其他网址请单独粘贴。':'选择后仍可核对，点下载才会提交。')+'</p>'+panel+'</div>';
  }
  const site=shareSite(text);
  if(!site)return compact?'':`<div class="sourcesHint">小红书 · YouTube · 抖音 · 哔哩哔哩等</div>`;
  const more=site.label==='YouTube'?btn('youtubeStudio','我的 YouTube 视频','plain small'):'';
  const single=!compact&&mobileLocal()&&phoneState.mode==='phone'&&phoneState.paired&&route==='tool'&&arg==='link_media';
  return `<div class="identified"><b>${esc(site.label)}</b><div>${btn('originalPost','打开原帖','plain small')}${more}</div></div>${single?btn('askSingleLink','仅这次用电脑下载','second full gap'):''}`
}
function sharingHelp(){
  const list=Object.keys(publicSites).map(name=>`<span>${esc(name)}</span>`).join('');
  dialog('如何复制链接',`<p>在原平台点「分享 → 复制链接」，把整段文字粘贴进来。小红书请保留分享短链和附带的参数。YouTube 可以粘贴单条视频、Shorts 或 youtu.be 地址。</p>
    <p>重新粘贴链接会替换输入框里的旧链接，可以点「撤销替换」还原。一次粘贴多个网址时，请选中作品对应的那一条。短链接只打开首页时，请从原作品重新分享。</p>
    <h3>可识别的分享来源</h3><div class="sourceList">${list}</div>
    <p class="hint">每条作品能否下载，取决于发布者许可和平台实际提供的文件。受限、加密、需登录的内容请用原平台提供的保存功能。</p>
    <p>自己的 YouTube 视频可在 Studio 的「内容」中找到对应作品，从更多选项下载，再导入本地视频。</p>
    ${btn('youtubeStudio','打开 YouTube Studio','second full')}`)
}
function toolPage(k){
  const title=tools[k]?.[0]||'文案工具',media=accepts[k],link=k.startsWith('link_');
  let panel='',settingsPanel='',label='开始处理';
  const text=currentEdit;currentEdit='';
  if(media){
    const image=media==='image/*';
    const button=({doc:'选择文件',audio:'选择音频',voice:'选择已有录音',ocr:'选择图片',caption:'选择图片',join:'添加视频'})[k]||'选择视频';
    const ext=k==='doc'?'Word · PDF · TXT · SRT':image?'JPG · PNG · WEBP':k==='audio'||k==='voice'?'MP3 · WAV · M4A':'MP4 · MOV · MKV';
    if(k==='ocr')panel+=field('识别模式',choices('ocrMode',['通用文字','手写识别']));
    if(k==='voice')panel+=`${me?.unlimited?'<label class="row"><input type="checkbox" id="liveMic">边录边显示文字</label><p class="hint">'+(mobileLocal()?'每隔几秒在手机识别一段。':'开启后每隔几秒把一段声音发给你的电脑。')+'整段录音保留到本次转写。</p>':''}
      <button data-act="record" class="primary full" id="record">${icon('voice')}开始录音</button><p id="recordTime" class="hint center">请在安静的地方录音</p>
      <div id="livePreview" hidden><textarea id="liveText" aria-label="分段听写文字" placeholder="这里将显示听写文字" readonly></textarea><p id="liveStatus" role="status" class="hint"></p>
        <button type="button" id="saveLive" data-act="saveLive" class="second full" disabled>复制并保存文案</button></div>`;
    panel+=`<button class="filezone" data-act="pick">${icon(image?'ocr':k==='doc'?'doc':'upload',35)}<b>${button}</b><span>${ext}</span></button>
      ${image?btn('camera','拍照','second full gap','camera'):''}${k==='doc'?btn('fileHelp','从微信、QQ 或文件管理器导入','plain gap','tip'):''}<div id="files"></div>`;
    if(k==='caption')settingsPanel+=field('写作偏好',input('style','例如，发朋友圈，简洁自然'));
    if(k==='trim')settingsPanel+=`<div class="row"><div class="grow">${field('开始秒数',input('from','0','','number','step="any" min="0"'))}</div><div class="grow">${field('结束秒数',input('to','默认到结尾','','number','step="any" min="0"'))}</div></div>`;
    if(k==='watermark')settingsPanel+=field('水印内容',input('mark','例如，短视频文案','','text','maxlength="36"'));
    if(k==='doc')settingsPanel+=field('按文件类型选择',`<div class="flow">${[['Word','.doc,.docx'],['PDF','.pdf'],['TXT','.txt']].map(([t,v])=>btn('pick',t,'second small','doc',v)).join('')}</div>`)+btn('folder','扫描选定的文件夹','outline full','search')+'<p class="hint" id="scanNote">只列出你选择的文件夹。点击提取后，文件将由'+(mobileLocal()?'当前模式':'配对电脑')+'处理。</p>';
    label=({ocr:'识别文字',caption:'生成配文',join:'开始拼接',trim:'导出片段',watermark:'添加水印',audio_extract:'提取音频',doc:'提取文字',md5:'生成新文件'})[k]||'开始转写'
  }else{
    if(k==='translate')panel+=`<div class="between" style="margin-bottom:14px">${btn('lang','自动识别','second grow','','source')+square('swap','swap','交换语言')+btn('lang','英语','second grow','','target')}</div>`;
    if(k==='rewrite')panel+=field('改写模式',choices('rewriteMode',['基础改写','高级改写']));
    if(link)panel+=`<div class="between"><h3>分享链接</h3>${btn('howLink','如何复制链接','plain','tip')}</div>`;
    panel+=textarea('sourceText',link?'在这里粘贴完整的分享文字或网址':k==='compare'?'输入原文':'在这里输入或粘贴文案',text,k==='tts'?12000:link?4096:k==='compare'?50000:['translate','rewrite'].includes(k)?40000:200000);
    if(link)panel+=`<div id="sharedSource" aria-live="polite">${shareActions(text)}</div>`;
    if(!link&&!['censor','compare'].includes(k))panel+=`<div class="toolbar">${btn('risk','敏感词检测','','censor','sourceText')}</div>`;
    if(k==='compare')settingsPanel=field('对比文案',textarea('secondText','输入修改后的版本','',50000));
    if(k==='keywords'||k==='summary')settingsPanel=field(k==='summary'?'摘要条数':'关键词数量',input('quantity',k==='summary'?'默认 1 条':'默认 5 个','','number','min="1" max="30"'),'选填');
    if(k==='censor')settingsPanel=field('自定义词表',input('customWords','多个词用逗号隔开',local.get('customWords')),'选填');
    if(k==='rewrite')settingsPanel=field('写作风格',choices('style',['自然','专业','口语化','幽默','简练','自定义']));
    if(k==='tts')settingsPanel=field('选择音色',choices('voice',['女声 · 清朗','女声 · 柔和','男声 · 沉稳','英语女声']))+
       field('语速',`<div class="row"><input type="range" aria-label="语速" min=".6" max="1.7" step=".05" value="1" id="speed"><strong id="speedVal">1.00×</strong></div>`);
    label=({link_text:'一键提取文案',link_media:'提取视频与图集',keywords:'提取关键词',summary:'生成摘要',rewrite:'开始改写',censor:'开始检测',translate:'开始翻译',compare:'比较文本',tts:'合成语音'})[k]||label
  }
  if(['video','voice','audio','link_text'].includes(k)){
    settingsPanel+=field('听写术语',input('asrTerms','例如，人工智能，自动驾驶','','text','maxlength="400"')+'<p class="hint">可填 4 至 16 个汉字的专有词，用逗号隔开。只校正相差一个同音字的词。分享链接也会参考话题词。</p>','选填')
  }
  page(title,`<section class="panel">${panel}</section>${settingsPanel?'<section class="panel">'+settingsPanel+'</section>':''}
    <div class="hint">${esc(help[k])}</div>${k==='link_media'&&mobileLocal()&&phoneState.mode==='phone'&&currentQr?.album!==false?
      btn('directAlbum','直接下载到相册','primary full gap','save')+btn('submitTool',label,'second full gap'):
      btn('submitTool',label,'primary full gap')}
    ${link?btn('switchLink',k==='link_media'?'用这个链接转文字':'用这个链接提取视频与图集','plain full gap',k==='link_media'?'link_text':'link_media',k==='link_media'?'link_text':'link_media'):''}
    ${link?`<div class="gallery-help"><b>视频已经存在相册？</b><p>${mobileLocal()?'新链接需要手机联网。已有视频可以断网读取，处理时保留原片。':'分享地址过期或站点需要登录时，可直接选择已保存的文件。'}</p>${mobileLocal()?btn('fromGallery',k==='link_media'?'从相册导入视频':'选择视频转成文字','second full','video',k):btn('tool','本地视频转文字','second full','video','video')}</div>`:''}
    <p class="hint center" id="uploading"></p>`,jump('history','历史','side','history'))
}
let docEntries=[],docQuery='',docGroup='全部',docInfo='',docLimit=40;
function showDocs(list,partial=false,skipped=0){
  docEntries=list.sort((a,b)=>b.time-a.time);docGroup='全部';docQuery='';docLimit=40;
  docInfo='找到 '+list.length+' 份文档'+(partial?'，达到扫描上限，请缩小文件夹范围。':'')+(skipped?'，跳过 '+skipped+' 个不可读的目录。':'');
  if(route==='documents')documentsPage();else if(route==='tool'&&arg==='doc')go('documents')
}
async function pickFolder(){
  const note=$('#scanNote');
  if(env){
    if(note)note.textContent='选择文件夹后在本地查找文档…';
    try{
      const results=await bridge('folder');
      showDocs(results.items,results.truncated,results.skipped)
    }finally{if(note)note.textContent='只在本机列出文件名，选择并提交后才会上传。'}
  }else{
    const el=$('#folderInput');el.value='';
    el.onchange=()=>{
      const all=Array.from(el.files).filter(f=>/\.(docx?|pdf|txt|srt|md|rtf|csv)$/i.test(f.name));
      showDocs(all.slice(0,1000).map((f,i)=>({name:f.name,size:f.size,folder:f.webkitRelativePath.slice(0,-f.name.length),time:f.lastModified/1000,ref:String(i),ext:f.name.split('.').pop().toLowerCase(),file:f})),all.length>1000)
    };
    el.click()
  }
}
function documentsPage(){
  page('选择文件',searchBar('在选定目录查找文件',docQuery)+chips(['全部','Word','PDF','TXT','其他'],docGroup,'groupDocs')+'<p class="hint">'+esc(docInfo)+'</p><div id="docList"></div>',btn('folder','换目录','side'));
  listDocs()
}
function listDocs(){
  docQuery=val('query');
  const docType=ext=>({doc:'Word',docx:'Word',pdf:'PDF',txt:'TXT'})[ext]||'其他';
  const rows=docEntries.filter(v=>(docGroup==='全部'||docGroup===docType(v.ext))&&(v.name+v.folder).toLowerCase().includes(docQuery.toLowerCase()));
  $('#docList').innerHTML=rows.length?`<div class="menu">${rows.slice(0,docLimit).map(v=>`<button class="entry" data-act="takeDoc" data-value="${esc(v.ref)}">${icon('doc',20)}<div class="grow"><b>${esc(v.name)}</b><span class="preview">${esc(v.folder||'当前目录')}</span><small>${v.size?sizeOf(v.size):'大小未知'} ${v.time?' · '+dateOnly(v.time):''}</small></div>${icon('next',16)}</button>`).join('')}</div>${rows.length>docLimit?btn('moreDocs','继续加载','second full'):''}`:empty('没有匹配的文件','请选择要导入的文件所在的文件夹。',btn('folder','选择文件夹','primary'))
}
function showFiles(){
  if(!$('#files'))return;
  clearPreviews();
  $('#files').innerHTML=chosenFiles.map((file,i)=>{
    const type=env?({ocr:'image',video:'video',audio:'audio'})[file.kind]:(file.type||'').split('/')[0];
    let preview='';
    if(['video','audio','image'].includes(type)){
      const url=env?'/picked/'+file.id:URL.createObjectURL(file);
      if(!env)localUrls.push(url);
      preview=previewTag(type,'local'+i,file.name,url,Number(file.size||0))
    }
    return `<div class="file">${icon(type==='video'?'video':type==='audio'?'audio':type==='image'?'ocr':'doc')}<div class="grow"><b>${esc(file.name)}</b><br><small>${file.size?sizeOf(file.size):'文件大小未知'}</small></div>${i?btn('upFile','上移','plain','',i):''}${square('dropFile','close','移除',i)}</div>${preview}`
  }).join('')
  if(arg==='voice'&&chosenFiles[0]?.recorded)$('#files').insertAdjacentHTML('beforeend',btn('keepVoice','保存原始录音','outline full gap','save'));
  for(const el of $$('#files [data-picked]'))later(mobilePreview(el,el.dataset.picked,Number(el.dataset.size)))
}
function previewTag(type,id,name,url,size=0){
  const frame=type==='video'?' data-frame="'+esc(id)+'"':'';
  const still=type!=='video'?'':env?btn('playLarge',currentQr?.album===false?'全屏播放':'全屏播放与截帧','plain full','video',id):btn('still','截帧并下载','plain full','save',id);
  if(env&&['audio','video'].includes(type)&&(!size||size>32*1024*1024)){
    const kind=type==='audio'?'音频':'视频';
    return `<button data-act="playLarge" data-value="${esc(id)}" class="player-open">
      ${icon(type,35)}<b>全屏播放${kind}</b><span>${url||mobileLocal()?'手机本地文件':'从电脑按需读取'}${size?' · '+sizeOf(size):''}${type==='video'&&currentQr?.album!==false?' · 可截帧':''}</span></button>`
  }
  if(env&&['audio','video'].includes(type)){
    const source=url?`data-picked="${esc(url)}" data-size="${size}"`:`data-preview="${esc(id)}"`;
    return `<div class="inline-player" data-item="${esc(id)}"><${type} class="visual"${frame} ${source} controls playsinline preload="metadata" aria-label="${esc(name)}"></${type}>${still}</div>`
  }
  const attr=url?'src="'+esc(url)+'"':'data-preview="'+esc(id)+'"';
  if(type==='image')return `<button class="image-open" data-act="openImage" data-value="${esc(id)}" aria-label="查看大图"><img class="visual" alt="${esc(name)}" ${attr}></button>`;
  return ['audio','video'].includes(type)?`<${type} class="visual"${frame} ${attr} controls playsinline preload="metadata" aria-label="${esc(name)}"></${type}>${still}`:''
}
function openImage(id){
  const images=$$('button.image-open'),index=images.findIndex(b=>b.dataset.value===id);
  if(index<0)return;
  const img=images[index].querySelector('img');
  if(!img?.src){toast('图片还在加载，请稍后再试。');return}
  const prev=images[(index+images.length-1)%images.length].dataset.value,next=images[(index+1)%images.length].dataset.value;
  $('#sheet').innerHTML=`<section class="lightbox" role="dialog" aria-label="图片详情" aria-modal="true">
    <div class="between"><span>${index+1} / ${images.length}</span><span class="image-title">${esc(img.alt)}</span>${square('dismiss','close','关闭')}</div>
    <div class="lightbody"><img src="${esc(img.src)}" alt="${esc(img.alt)}"></div>
    <div class="row">
      ${images.length>1?square('openImage','back','上一张',prev):''}
      ${btn('zoomImage','放大','small')}
      ${id.startsWith('local')?'':btn('saveFile',env?'保存文件':'下载','small','save',id)}
      ${!id.startsWith('local')&&env&&currentQr?.album!==false?btn('toAlbum','存相册','small','ocr',id):''}
      ${images.length>1?square('openImage','next','下一张',next):''}
    </div></section>`;
  const area=$('.lightbody');
  let sx,sy;
  area.ontouchstart=e=>{sx=e.touches[0].clientX;sy=e.touches[0].clientY};
  area.ontouchend=e=>{
    if(images.length===1||area.classList.contains('zoom')||e.touches.length)return;
    const dx=e.changedTouches[0].clientX-sx,dy=e.changedTouches[0].clientY-sy;
    if(Math.abs(dx)>56&&Math.abs(dx)>Math.abs(dy)*1.4)openImage(dx>0?prev:next)
  };
  area.ondblclick=()=>$('.lightbox [data-act="zoomImage"]').click()
}
let matSeq=0;
async function libraryPage(snapshot){
  page('文案素材',searchBar('搜索主题或句子')+(mobileLocal()?'<div class="toolbar librarytools">'+btn('editMaterial','添加素材','','create')+btn('importMaterials','批量导入','','upload')+btn('backupMaterials','导出','','save')+'</div>':'')+'<div id="materialGroups"></div><div id="cards"><progress></progress></div>');
  await renderMaterials()
}
async function renderMaterials(more=false){
  const seq=++matSeq,stamp=epoch,q=val('query').trim().slice(0,160);
  let groups,hasMore=false;
  if(me){
    const r=await api('library',{q,category:materialGroup==='全部'?'':materialGroup,offset:more?materials.length:0});
    if(seq!==matSeq||epoch!==stamp)return;
    groups=r.categories;materials=more?materials.concat(r.items):r.items;hasMore=r.more
  }else{
    groups=Array.from(new Set(stock.map(m=>m.category)));
    materials=stock.filter(i=>(materialGroup==='全部'||i.category===materialGroup)&&(i.title+i.body+i.category).includes(q))
  }
  $('#materialGroups').innerHTML=chips(['全部',...groups.filter(g=>g!=='全部')],materialGroup,'library');
  $('#cards').innerHTML=materials.map(m=>`<section class="panel"><div class="between"><h3>${esc(m.title)}</h3><span class="badge">${esc(m.category)}</span></div>
   <p class="note gap">${esc(m.body)}</p><div class="toolbar end">${btn('copyMat','复制','','copy',m.id)+btn('useMat','改写','','rewrite',m.id)+btn('keepMat','存为草稿','','save',m.id)+(mobileLocal()?btn('editMaterial','编辑','','create',m.id):'')}</div></section>`).join('')+(hasMore?btn('moreMaterials','加载更多','second full'):'')||empty('没找到素材','请换个关键词试试')
}
async function historyPage(snapshot){
  if(!me)return page('历史记录',empty('连接我的工作室','在自己的后台查看提取记录、创作和草稿。',jump('connect','去连接','primary'),'device'));
  const groups={all:'全部',extract:'提取记录',create:'创作历史',favorite:'收藏',note:'草稿'};
  page('历史记录',searchBar('搜索标题或正文')+`<div class="chips">${Object.entries(groups).map(([id,t])=>btn('historyGroup',t,'chip '+(id===histGroup?'on':''),'',id)).join('')}</div>
    <div class="flow">${btn('importNotes','批量导入','plain','upload')+btn('exportNotes','导出全部正文','plain','save')}</div>
    <div id="historyList"><progress></progress></div>`,jump('draft','新建','side','add'));
  historyOffset=0;await refreshHistory(snapshot)
}
let histSeq=0;
async function refreshHistory(snapshot=epoch){
  const request=++histSeq,q=val('query');
  const data=await api('history',{group:histGroup,offset:historyOffset,q});
  if(request!==histSeq||snapshot!==epoch)return;
  const container=$('#historyList');
  if(!historyOffset)items=[];
  items.push(...data.items);
  container.innerHTML=items.length?`<div class="menu">${items.map(m=>`<button class="entry" data-act="detail" data-value="${esc(m.id)}">
    <div class="grow"><div class="between"><b>${esc(m.title)}</b>${m.favorite?icon('favorite',17,true):''}</div><span class="preview">${esc(m.preview)}</span><small>${date(m.updated)} · ${m.length} 字</small></div>${icon('next',16)}</button>`).join('')}</div>
    ${data.more?btn('moreHist','加载更多','second full'):''}${!q?btn('clearHist','清空当前分类','plain red full gap','trash'):''}`:empty('暂无记录',q?'请换一个搜索词。':'完成提取或创作后，内容会自动保存在这里。',jump('draft','新建文案','second'))
}
function draftPage(){
  page('文案编辑',`<section class="panel">${field('标题',input('draftTitle','文案草稿','','text','maxlength="90"'))}${textarea('resultText','开始写第一句',currentEdit,200000,'text-result')}</section>${btn('saveDraft','保存草稿','primary full','save')}`);
  currentEdit=''
}
async function resultPage(snapshot){
  loading('文案详情');
  const item=await api('detail',{id:arg});if(snapshot!==epoch)return;
  latest=item;
  const d=item.details||{};
  let special='';
  if(d.matches){
    let last=0,out='',txt=Array.from(item.content);
    d.matches.forEach(m=>{if(m.start<last)return;out+=esc(txt.slice(last,m.start).join(''))+`<button type="button" data-act="locateWord" class="hit-word" data-value="${m.start},${m.end}"><mark>${esc(m.word)}</mark></button>`;last=m.end});
    out+=esc(txt.slice(last).join(''));
    special=`<section class="panel"><h3>${d.matches.length?'发现 '+d.matches.length+' 处匹配':'未命中当前词表'}</h3>
     <p class="hint">${d.matches.length?'点标红词可在下方修改。':''}${esc([...new Set(d.matches.map(x=>x.word+' · '+x.group))].slice(0,25).join('，')||'仅供文字自查，仍请核对发布平台的实际规则。')}</p><div class="note">${out}</div></section>`
  }
  if(d.diff)special=`<section class="panel"><h3>对比结果</h3><p class="hint">红色为删除，绿色为新增。</p><div class="note">${d.diff.map(([op,t])=>op===0?esc(t):op<0?'<del>'+esc(t)+'</del>':'<ins>'+esc(t)+'</ins>').join('')}</div></section>`;
  const files=item.files.map(f=>{
    const type=f.mime.split('/')[0],preview=previewTag(type,f.id,f.name,'',Number(f.size));
    return `<div class="panel">${preview}<div class="file"><div class="grow">${esc(f.name)} <small>${sizeOf(f.size)}</small></div>${btn('saveFile',env?'保存文件':'下载','second small','save',f.id)}</div>${env&&currentQr?.album!==false&&['image','video'].includes(type)?btn('toAlbum','保存到相册','plain full','ocr',f.id):''}${mobileLocal()&&type==='video'?'<div class="actions">'+btn('reuseVideo','转成文字','second','doc','video|'+f.id)+btn('reuseVideo','提取音频','second','audio','audio_extract|'+f.id)+'</div>':''}</div>`
  }).join('');
  const albumNote=mobileLocal()&&d.albumCount>0?`<p class="job-origin">${icon('check',15)}已保存到相册 · 短视频文案 · ${Number(d.albumCount)} 个文件</p>`:
    mobileLocal()&&d.albumProblem?'<div class="banner-note">'+esc(d.albumProblem)+'</div>':'';
  page(item.title,`${phoneHistoryNote(d)}${albumNote}${d.note?'<div class="banner-note">'+esc(d.note)+'</div>':''}${special}${files}
    <section class="panel"><div class="between"><small>${d.ai?'AI 生成，请核对内容':'可编辑正文'}</small>
    ${btn('star',item.favorite?'已收藏':'收藏','plain','favorite')}</div>${textarea('resultText','编辑正文',item.content,200000,'text-result')}
    <div class="actions">${btn('copyResult','复制结果','second','copy')+btn('saveEdit','保存修改','primary','save')}</div>
    ${['audio','video','voice','ocr','link_text','doc'].includes(item.kind)?btn('copySave','复制并保存文案','outline full','clipboard'):''}
    <div class="toolbar">${btn('export','导出','','save')+btn('shareResult','分享','','share')+btn('chain','继续处理','','rewrite')+btn('askDelete','删除','red','trash')}</div></section>
    ${item.request.key?btn('again','带上原参数，再写一版','second full','create'):''}
    ${d.matches?btn('againCensor','重新检测编辑后的内容','second full','censor'):''}`,jump('report','举报','side'));
  later(showMedia())
}
async function jobsPage(snapshot){
  if(!me)return page('处理任务',empty('请先连接工作室','连接后查看后台进度。',jump('connect','去连接','primary')));
  const data=await api('jobs');if(epoch!==snapshot)return;
  page('处理任务',data.items.length?`<div class="menu">${data.items.map(j=>menuRow(j.id,j.title,'history',j.note,'job')).join('')}</div>`:empty('暂无处理任务','新提交的任务会在这里显示。'),btn('retry','刷新','side','rewrite'))
}
function articleVideoChoices(job){
  const parts=job.articleChoices;
  if(!mobileLocal()||!Array.isArray(parts)||!parts.length)return '';
  return '<div class="articleChoices">'+parts.slice(0,30).map((p,n)=>{
    const t=Number(p.seconds),i=Number(p.number);
    if(!Number.isInteger(i)||i<1||i>30||!Number.isInteger(t)||t<0||t>7200)return '';
    return btn('chooseArticleVideo',`第 ${i} 段 · ${Math.floor(t/60)} 分 ${String(t%60).padStart(2,'0')} 秒`,'second full gap','video',String(n))
  }).join('')+'</div>'
}
async function progressPage(snapshot){
  page('处理任务','<section class="panel" id="progress"><progress></progress></section>'+jump('home','返回首页，后台继续处理','plain full gap'));
  async function poll(){
    const j=await api('job',{id:arg});if(snapshot!==epoch)return;
    if(j.state==='done'){pendingTask=null;go('result',j.history,true);return}
    const running=['running','queued'].includes(j.state);
    const exit=$('#progress').nextElementSibling;
    if(exit)exit.textContent=running?'返回首页，后台继续处理':'返回首页';
    $('#progress').innerHTML=`<h3>${esc(j.title)}</h3><p class="hint">${esc(j.note)}</p>${running?`<progress value="${j.pct}" max="100"></progress>${btn('cancelJob','取消任务','plain red full gap')}`:
       `<div class="actions">${btn('back','返回修改','outline')}${pendingTask&&pendingTask.id===j.id?btn('repeatTask',pendingTask.singleLink?'改用手机':'重试','primary'):mobileLocal()&&j.state==='error'?btn('retryPhone','重新处理','primary','',j.id):''}</div>${pendingTask?.id===j.id&&j.task.startsWith('link_')?shareActions(pendingTask.body.text,true):''}${mobileLocal()&&j.task.startsWith('link_')?btn('fromGallery','从相册导入视频','second full gap','video',j.task):''}`}`;
    if(j.state==='error'&&pendingTask?.id===j.id&&j.task.startsWith('link_')&&mobileLocal()&&
       (j.note?.includes('小红书返回了首页')||j.note?.includes('分享地址没有过期'))){
      const box=document.createElement('div');
      box.innerHTML='<p class="hint">在小红书打开原笔记，重新复制分享链接。粘贴后请核对作品，再点下载。</p>'+
        btn('replaceFailedShare','粘贴新分享链接','primary full gap','clipboard',j.id);
      $('#progress').insertBefore(box,$('#progress .actions'))
    }
    if(j.state==='error'&&j.onlinePreview&&mobileLocal()&&phoneState.mode==='phone'){
      const c=j.onlinePreview;
      if(validPublicChoice(c)){
        const box=document.createElement('div');
        box.innerHTML=`<p class="hint">可以仅查询这条公开分享。如果有可下载的完整视频，手机会从 ${esc(c.mediaHost)} 读取。需能连接该站点。</p>`+
          btn('askPublicVideo','查询'+publicLabel(c)+'公开链接','primary full gap','video',j.id);
        if(c.hd&&validPublicChoice(c.hd)&&c.share===c.hd.share&&c.platform===c.hd.platform&&c.hd.service==='krypt-media-api.onrender.com'){
          box.innerHTML='<p class="hint">短视频可试自动高清，文件可能更大。长片或节省流量可选 480p、720p 或 1080p。每次只用你确认的服务。</p>'+
            btn('askHdVideo','YouTube 自动高清下载','primary full gap','video',j.id)+
            btn('askPublicVideo','查询YouTube公开链接 · 选择画质','outline full gap','',j.id)
        }
        if(c.other&&validPublicChoice(c.other)&&c.share===c.other.share&&c.platform===c.other.platform){
          const label=c.other.service==='save.brianrianrehan.com'?'改用在线 MP4 任务':'选择另一种下载方式';
          box.insertAdjacentHTML('beforeend',btn('askOtherVideo',label,'outline full gap','',j.id))
        }
        $('#progress').insertBefore(box,$('#progress .actions'))
      }
    }
    if(!running&&j.state==='choose_video'&&j.articleChoices?.length){
      const choices=articleVideoChoices(j);
      if(choices)$('#progress').innerHTML=`<h3>选择原文视频</h3><p class="hint">按正文顺序排列，只列出可处理的视频。选择后由手机直接处理。</p>${choices}${btn('back','返回修改','plain full gap')}`;
    }
    if(running)timer=setTimeout(()=>poll().catch(e=>{if(epoch===snapshot)page('查询中断',empty('任务仍可在后台继续',e.message,btn('retry','重新查询','second')))}),1000)
  }
  await poll()
}
