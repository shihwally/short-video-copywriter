"""A real Chromium exercise of the standalone dashboard and desktop/mobile UI.
Use only on a clean, isolated test directory. No external navigation is allowed.
"""
import sys,os,json,threading,time,uuid,contextlib,traceback,io,zipfile,hashlib,shutil
from pathlib import Path
from playwright.sync_api import sync_playwright
import uvicorn
from backend import store,launcher
from backend.app import make_app
from backend.config import DATA,ROOT
from backend.model import model
from backend.writing import FORMS
from run_catalog import sample
if '.qa' not in DATA.parts:raise RuntimeError('Set WENAN_DATA to a .qa directory.')
folder=ROOT/'.qa'/'browser'
folder.mkdir(parents=True,exist_ok=True)
secret=uuid.uuid4().hex
port=int(os.getenv('WENAN_TEST_PORT','18774'))
store.prepare();launcher.tls_setup()
url=f'http://127.0.0.1:{port}'
service=uvicorn.Server(uvicorn.Config(make_app(secret,True),host='127.0.0.1',port=port,log_level='warning',access_log=False,proxy_headers=False,ws='none'))
worker=threading.Thread(target=service.run,daemon=True)
worker.start()
for _ in range(100):
    if service.started:break
    time.sleep(.05)
assert service.started
errors=[];checks=[]
def passed(label):
    checks.append(label)
    print('PASS',label,flush=True)
def action(p,act,value=None):
    suffix='' if value is None else '[data-value="'+value+'"]'
    return p.locator('button[data-act="'+act+'"]'+suffix).first
def hit(p,act,value=None):
    action(p,act,value).click()
def shot(p,key):
    p.screenshot(path=folder/(key+'.png'),full_page=key not in ('desktop','creation'),animations='disabled')
def wait(p,selector,timeout=10000):p.wait_for_selector(selector,timeout=timeout)
def require_text(p,text):p.get_by_text(text,exact=True).first.wait_for(timeout=6000)
def load(p):
    p.set_default_timeout(4800)
    p.on('pageerror',lambda x:errors.append('script: '+str(x)))
    p.on('request',lambda x:errors.append('external origin') if not x.url.startswith((url+'/','data:','blob:','about:')) else None)
    p.on('response',lambda x:errors.append(f'HTTP {x.status} '+x.url.split('#')[0]) if x.status>=400 else None)
def no_overflow(p,name):
    dims=p.evaluate('()=>[document.documentElement.scrollWidth,document.documentElement.clientWidth]')
    assert dims[0]<=dims[1]+1,(name,dims)
def app_flow(browser):
    context=browser.new_context(viewport={'width':1366,'height':860},locale='zh-CN',accept_downloads=True)
    control=context.new_page();load(control)
    control.goto(url+'/admin.html#'+secret)
    wait(control,'#qrcode');no_overflow(control,'admin');shot(control,'admin')
    assert not control.url.endswith(secret)
    cable=context.new_page();load(cable)
    # Give only this local test response a second listed interface. Do not bind a LAN socket.
    def with_lan(route):
        reply=route.fetch()
        data=reply.json()
        data['connection']['addresses'].insert(0,'https://192.168.2.125:18742')
        route.fulfill(response=reply,json=data)
    cable.route('**/api/admin/overview',with_lan)
    cable.goto(url+'/admin.html?usb=1#'+secret)
    wait(cable,'#address')
    assert cable.url==url+'/admin.html'
    assert cable.locator('#address').input_value().startswith('https://127.0.0.1:')
    cable.select_option('#address','https://192.168.2.125:18742')
    assert cable.locator('#address').input_value()=='https://192.168.2.125:18742'
    cable.close()
    passed('USB 助手优先回环地址、清除登录参数及手动切回局域网')
    assert control.evaluate("()=>fileDate(new Date(2026,11,19,0,5,0))")=='2026-12-19'
    hit(control,'newCode');wait(control,'#qrcode img')
    with control.expect_download() as dl:hit(control,'getCode')
    cfg=json.loads(dl.value.path().read_text('utf8'))
    assert cfg['type']=='wenan-auth-v1' and len(cfg['pin'])==64 and len(cfg['code'])==8
    passed('后台登录和生成一次性连接文件')
    hit(control,'section','materials');hit(control,'editMat')
    test_id=uuid.uuid4().hex[:8]
    for key,value in {'mcat':'随笔','mtitle':'阳光'+test_id,'mbody':'<img src=x onerror=alert(1)>窗外有阳光。'}.items():control.fill('#'+key,value)
    hit(control,'saveMat');require_text(control,'阳光'+test_id)
    assert control.locator('#matches img').count()==0
    passed('新增素材和纯文本渲染')
    seed=folder/'import.csv'
    seed.write_text('分类,标题,正文\r\n出发,旅途测试,"前一行,\r\n下行是""引号""。"\r\n出发,旅途测试,"前一行,\r\n下行是""引号""。"\r\n','utf-8-sig',newline='')
    hit(control,'importMats')
    with control.expect_file_chooser() as select:hit(control,'pickImport')
    select.value.set_files(seed);hit(control,'importNow')
    require_text(control,'旅途测试')
    with control.expect_download() as export:hit(control,'exportMats')
    imported=[x for x in json.loads(export.value.path().read_text('utf8'))['items'] if x['title']=='旅途测试']
    assert len(imported)==1 and imported[0]['body']=='前一行,\n下行是"引号"。'
    passed('工作室素材批量导入、带引号多行 CSV、去重和导出')
    parsed=control.evaluate("""()=>[
       migration.parse('标题\\t正文\\n路途\\tday 1, day 2','input.tsv')[0].body,
       migration.parse('甲\\n---\\n乙','稿件.md').map(x=>x.body),
       migration.parse('{"items":[{"标题":"旅行","正文":"村里"}]}','new.json')[0].title
    ]""")
    assert parsed==['day 1, day 2',['甲','乙'],'旅行']
    passed('TSV 保留英文逗号、Markdown 分篇与中文 JSON 字段')
    for sec in ['devices','users','orders','logs','tickets','config']:
        hit(control,'section',sec);no_overflow(control,sec)
    control.fill('#welcome','这里的记录只保存在自己的电脑。')
    control.fill('#words','野餐,桥头')
    hit(control,'saveSettings');control.wait_for_timeout(200)
    with context.expect_page() as popup:
        hit(control,'launch')
    p=popup.value;load(p)
    p.wait_for_load_state()
    wait(p,'.tile')
    require_text(p,'这里的记录只保存在自己的电脑。')
    assert p.locator('.tile').count()==23
    shot(p,'desktop')
    for w in [320,360,390,412,540,768,1100]:
        p.set_viewport_size({'width':w,'height':820});no_overflow(p,'home '+str(w))
    p.set_viewport_size({'width':390,'height':820})
    passed('管理页打开创作台及七种屏幕宽度')
    hit(p,'tool','link_media');wait(p,'#sourceText')
    for domain in ['www.xiaohongshu.com','xhslink.com','xhslink.cn','youtu.be','www.youtube.com','v.douyin.com','www.bilibili.com','weibo.com','www.tiktok.com']:
        query='分享文字 http://'+domain+'/topic/123?a=1&b=2。复制查看'
        p.fill('#sourceText',query)
        wait(p,'[data-act="originalPost"]')
        assert p.evaluate('()=>shareSite(val("sourceText")).url')=='https://'+domain+'/topic/123?a=1&b=2'
    assert p.evaluate("()=>Object.values(publicSites).flat().every(h=>shareSite('https://'+h+'/video')&&!shareSite('https://'+h+'.example.com/video'))")
    p.fill('#sourceText','https://youtube.com.example.org/path')
    assert p.locator('[data-act="originalPost"]').count()==0
    first='https://xhslink.com/o/Example'
    second='https://youtu.be/abcdefghijk?si=public'
    p.fill('#sourceText',first)
    p.evaluate("""newLink=>{
        const data=new DataTransfer();data.setData('text/plain',newLink);
        const el=document.querySelector('#sourceText');
        el.dispatchEvent(new ClipboardEvent('paste',{clipboardData:data,bubbles:true,cancelable:true}));
    }""",second)
    assert p.input_value('#sourceText')==second
    assert p.locator('#sharedSource b').inner_text()=='YouTube'
    hit(p,'undoShare')
    assert p.input_value('#sourceText')==first
    paired=first+'，视频 '+second
    p.fill('#sourceText',paired)
    assert p.locator('[data-act="pickShareURL"]').count()==2
    assert not p.locator('[data-act="originalPost"]').count()
    assert p.evaluate('value=>shareSite(value)===null',paired)
    assert p.evaluate('value=>shareURLs(value)',first+second)==[first,second]
    assert p.evaluate('value=>shareURLs(value)',first+'。'+first)==[first]
    assert p.evaluate('value=>shareURLs(value)','['+second+']\u200b。')==[second]
    for w in (320,390,768):
        p.set_viewport_size({'width':w,'height':830});no_overflow(p,'link picker '+str(w))
    hit(p,'submitTool')
    assert p.input_value('#sourceText')==paired and p.locator('[data-act="pickShareURL"]').count()==2
    hit(p,'pickShareURL','1')
    assert p.input_value('#sourceText')==second
    hit(p,'undoShare')
    assert p.input_value('#sourceText')==paired
    hit(p,'pickShareURL','0')
    assert p.input_value('#sourceText')==first
    p.fill('#sourceText','')
    assert not p.locator('[data-act="undoShare"]').count()
    passed('新链接替换、撤销、多网址选择、未选不提交及极窄屏输入')
    yt='从这里看 https://youtu.be/abcdefghijk?listId=sample，分享'
    p.fill('#sourceText',yt)
    for w in [320,360,390,412,540,768,1100]:
        p.set_viewport_size({'width':w,'height':820});no_overflow(p,'platform '+str(w))
    p.set_viewport_size({'width':390,'height':820})
    hit(p,'howLink')
    wait(p,'.sourceList');assert p.locator('.sourceList span').count()==len(json.loads((ROOT/'web/platforms.json').read_text('utf8')))
    no_overflow(p,'share help')
    p.keyboard.press('Escape')
    for k in ('link_text','link_media'):
        hit(p,'switchLink',k);wait(p,'#sourceText')
        assert p.locator('#sourceText').input_value()==yt
        wait(p,'[data-act="youtubeStudio"]')
    hit(p,'clear','sourceText')
    assert not p.locator('[data-act="originalPost"]').count()
    hit(p,'back');wait(p,'.tile')
    passed('视频下载识别来源、排除伪站、原帖入口、平台说明、保留整段分享、七档宽度')
    hit(p,'go','mine');require_text(p,'个人模式，免费使用，不限次数')
    hit(p,'go','about');require_text(p,'联系作者')
    assert not p.locator('.sponsor, .sponsor-code, [data-act="askOrder"]').count()
    assert p.locator('[data-act="community"]').count()==7
    for kind in ['bug','question']:
        hit(p,'community',kind)
        require_text(p,'前往 GitHub')
        hit(p,'dismiss')
    hit(p,'back');hit(p,'go','settings');hit(p,'go','about');require_text(p,'联系作者')
    hit(p,'back');hit(p,'back');require_text(p,'个人模式，免费使用，不限次数')
    passed('开源版关于页包含两个入口和反馈确认，不加载个人图片或自动提交')
    hit(p,'go','member');require_text(p,'全部功能已开放')
    assert not p.locator('button[data-act="askOrder"]').count()
    p.evaluate("()=>go('login')")
    assert not p.locator('[data-act="carrier"],[data-value="sms"],[data-value="register"]').count()
    p.evaluate("()=>go('home')")
    passed('个人模式不展示付费订单、短信、号码认证和关闭的注册入口')
    hit(p,'tool','ocr')
    with p.expect_file_chooser() as select:hit(p,'pick')
    select.value.set_files(ROOT/'.qa/mediatest/sample.png')
    wait(p,'.image-open img');hit(p,'openImage');wait(p,'.lightbody img')
    p.wait_for_function("()=>document.querySelector('.lightbody img').naturalWidth>0")
    hit(p,'zoomImage');wait(p,'.lightbody.zoom');no_overflow(p,'zoom')
    p.keyboard.press('Escape')
    assert not p.locator('.lightbox').count()
    hit(p,'dropFile');assert not p.locator('.image-open').count()
    hit(p,'back');wait(p,'.tile')
    passed('本地选图、查看大图、放大、退出与移除')
    # Decode an actual video, seek, download the displayed frame and compare it with FFmpeg.
    import subprocess
    from PIL import Image, ImageChops, ImageStat
    hit(p,'tool','video')
    media=ROOT/'.qa/mediatest/sample.mp4'
    ff=ROOT/'runtime/media/ffmpeg.exe'
    if not p.evaluate("""()=>document.createElement('video').canPlayType('video/mp4; codecs="avc1.42E01E"')"""):
        video=folder/'player.webm'
        subprocess.run([str(ff),'-nostdin','-v','error','-y','-i',str(media),'-t','4','-an','-c:v','libvpx','-threads','2','-deadline','realtime',str(video)],check=True)
        media=video
    with p.expect_file_chooser() as select:hit(p,'pick')
    select.value.set_files(media)
    wait(p,'video[data-frame]')
    p.locator('video[data-frame]').first.evaluate('(v)=>{v.currentTime=2}')
    p.wait_for_function("()=>{const v=document.querySelector('video[data-frame]');return v.readyState>=2&&!v.seeking&&v.currentTime>=1.98}",timeout=45000)
    with p.expect_download(timeout=15000) as grab:hit(p,'still')
    screen=grab.value
    assert screen.suggested_filename.endswith('2000ms.jpg')
    screen.save_as(folder/'frame.jpg')
    expected=subprocess.check_output([str(ff),'-nostdin','-v','error','-ss','2','-i',str(media),'-frames:v','1','-c:v','png','-f','image2pipe','-'])
    with Image.open(io.BytesIO(expected)) as expected_frame,Image.open(folder/'frame.jpg') as actual:
        assert actual.format=='JPEG' and actual.size==expected_frame.size
        diff=ImageStat.Stat(ImageChops.difference(expected_frame.convert('RGB'),actual.convert('RGB'))).mean
        assert max(diff)<10,(actual.size,diff)
        passed('视频截帧 '+media.suffix+' 00:02.000 '+str(actual.size)+' RGB 平均差 '+str([round(v,2) for v in diff]))
    hit(p,'dropFile');hit(p,'back');wait(p,'.tile')
    hit(p,'tool','materials');wait(p,'#cards .panel');p.fill('#query',test_id)
    p.wait_for_function("()=>document.querySelectorAll('#cards .panel').length===1")
    require_text(p,'阳光'+test_id)
    hit(p,'keepMat')
    p.fill('#draftTitle','我的草稿');hit(p,'saveDraft');wait(p,'button[data-act="saveEdit"]')
    assert '窗外' in p.input_value('#resultText')
    hit(p,'star');require_text(p,'已收藏')
    p.fill('#resultText','窗外的阳光洒在桥头。明天大家一起去野餐。')
    hit(p,'saveEdit');require_text(p,'已收藏')
    for fmt in ['txt','docx','pdf']:
        hit(p,'export')
        with p.expect_download() as doc:hit(p,'saveExport',fmt)
        result=doc.value.path().read_bytes()
        if fmt=='txt':assert '窗外' in result.decode('utf-8-sig')
        if fmt=='docx':
            with zipfile.ZipFile(io.BytesIO(result)) as z:assert '野餐' in z.read('word/document.xml').decode()
        if fmt=='pdf':
            import pypdfium2 as pdf
            with pdf.PdfDocument(result) as f:assert '野餐' in f[0].get_textpage().get_text_bounded()
    passed('素材另存、编辑、收藏、TXT / DOCX / PDF 导出并读回')
    hit(p,'chain');hit(p,'useText','censor')
    assert '野餐' in p.input_value('#sourceText')
    hit(p,'submitTool');wait(p,'#resultText')
    assert p.locator('mark').count()>=2
    hit(p,'locateWord')
    assert p.evaluate("()=>{const el=document.getElementById('resultText');return el.value.slice(el.selectionStart,el.selectionEnd)}")=='桥头'
    shot(p,'censor')
    passed('检测词和二次处理')
    p.goto(url+'/');wait(p,'.tile');hit(p,'go','create')
    hit(p,'category','全部')
    assert p.locator('.form-item').count()==152
    shot(p,'creation')
    p.fill('#query','短视频')
    assert p.locator('.form-item').count()>0
    hit(p,'category','热门')
    for row in FORMS:
        data=sample(row)
        got=p.evaluate("""([f,values])=>{
          go('form',f.key);
          const known={};
          const count=$$('.field').length;
          const test=[];
          f.fields.forEach((d,i)=>{
            let el=document.getElementById('field'+i),expected=values[d.name];
            if(!el)throw Error(f.key+' '+i);
            if(d.type==='choice'){
              for(const option of d.options){
                const b=Array.from(el.children).find(x=>x.dataset.value===option);
                b.click();
                if(option==='自定义')document.getElementById(el.id+'_extra').value='短小自然';
                test.push(choice(el.id)===(option==='自定义'?'短小自然':option));
              }
              const pick=Array.from(el.children).find(x=>x.dataset.value===expected);
              if(pick)choose(pick);else{choose(Array.from(el.children).find(x=>x.dataset.value==='自定义'));document.getElementById(el.id+'_extra').value=expected}
            }else{el.value=expected}
          });
          const state=[formData(),count,test.every(Boolean),document.documentElement.scrollWidth,document.documentElement.clientWidth];
          back();return state
        }""",[row,data])
        assert got[0]==data and got[1]==len(row['fields']) and got[2] and got[3]<=got[4]+1,(row['key'],got,data)
    passed('152 个创作页、全部输入框和所有可选项点击与参数读回')
    p.fill('#query','智能写作');hit(p,'form','write_universal');hit(p,'example','0');shot(p,'creative-tool')
    assert len(p.input_value('#field0'))>0
    hit(p,'go','report');p.fill('#message','测试入口和回复 '+test_id);hit(p,'sendTicket');require_text(p,'等待管理员回复')
    hit(control,'section','tickets');hit(control,'refresh');require_text(control,'测试入口和回复 '+test_id)
    hit(control,'reply');control.fill('#answer','已核对处理 '+test_id);hit(control,'saveReply')
    require_text(control,'已核对处理 '+test_id)
    hit(p,'retry');require_text(p,'已核对处理 '+test_id)
    passed('手机页面举报、电脑回复和刷新')
    p.goto(url+'/');wait(p,'.tile')
    hit(p,'tool','doc')
    with p.expect_file_chooser() as select:hit(p,'pick','.txt')
    select.value.set_files(ROOT/'.qa/mediatest/sample.txt')
    wait(p,'#files .file')
    hit(p,'submitTool');wait(p,'#resultText')
    assert '河边的柳树' in p.input_value('#resultText')
    passed('选择文件、上传、异步提取与保存')
    p.goto(url+'/');wait(p,'.tile')
    hit(p,'tool','doc')
    area=folder/'choose';area.mkdir(exist_ok=True)
    for name in ['sample.docx','sample.pdf','sample.txt','sample.png']:
        shutil.copy2(ROOT/'.qa/mediatest'/name,area/name)
    with p.expect_file_chooser() as select:hit(p,'folder')
    select.value.set_files(area)
    wait(p,'#docList .entry')
    assert p.locator('#docList .entry').count()==3
    hit(p,'groupDocs','Word');p.fill('#query','sample')
    assert p.locator('#docList .entry').count()==1
    hit(p,'takeDoc');wait(p,'#files .file')
    assert 'sample.docx' in p.locator('#files').inner_text()
    hit(p,'submitTool');wait(p,'#resultText')
    assert '云朵' in p.input_value('#resultText')
    passed('文件夹扫描、分类搜索、单个文档选择与导入')
    p.goto(url+'/');wait(p,'.tile');hit(p,'tool','compare')
    p.fill('#sourceText','她穿着白裙子。');p.fill('#secondText','她穿着蓝裙子。')
    hit(p,'submitTool');wait(p,'#resultText')
    assert '白' in p.locator('del').inner_text() and '蓝' in p.locator('ins').inner_text()
    passed('文本比较标出增删')
    p.goto(url+'/');require_text(p,'已连接工作室')
    hit(p,'go','history');wait(p,'#historyList .entry')
    hit(p,'historyGroup','favorite');wait(p,'#historyList .entry');require_text(p,'我的草稿')
    hit(p,'detail');wait(p,'#resultText');hit(p,'askDelete');hit(p,'delete');require_text(p,'暂无记录')
    passed('历史分类和删除')
    hit(p,'importNotes')
    with p.expect_file_chooser() as select:hit(p,'pickImport')
    select.value.set_files(seed);hit(p,'importNow');require_text(p,'旅途测试')
    with p.expect_download() as export:hit(p,'exportNotes')
    content=json.loads(export.value.path().read_text('utf8'))['items']
    assert any(x['title']=='旅途测试' and x['kind']=='note' and x['body']==imported[0]['body'] for x in content)
    passed('个人草稿批量导入和正文导出')
    for k in ['home','help','login','connect','register','sms','reset','password','settings','privacy','terms','permissions','algorithm','member','orders','profile','feedback','complaint','support','deleteAccount','jobs']:
        p.evaluate('(k)=>go(k)',k);p.wait_for_timeout(150);no_overflow(p,k)
        assert '暂时无法打开' not in p.locator('h1').inner_text(),k
    for k in p.evaluate('Object.keys(tools)'):
        p.evaluate('(v)=>openTool(v)',k);p.wait_for_timeout(80)
        no_overflow(p,k);assert '暂时无法打开' not in p.locator('h1').inner_text(),k
    passed('账号、设置、反馈、任务页和全部首页工具可访问')
    p.evaluate("()=>go('welcome')");wait(p,'.welcome');no_overflow(p,'welcome');hit(p,'go','privacy')
    hit(p,'back');wait(p,'.welcome');hit(p,'enterStudio','home');wait(p,'.tile')
    passed('首次使用、隐私说明和返回')
    hit(control,'section','materials');control.fill('#find',test_id)
    control.wait_for_function("()=>document.querySelectorAll('#matches .line').length===1")
    hit(control,'rmAsk');hit(control,'remove_material')
    require_text(control,'没有找到素材')
    passed('删除测试素材')
    # This is the same JSON structure as the on-device backup.
    control.fill('#find','')
    control.wait_for_function("()=>document.querySelectorAll('#matches .line').length>1",timeout=20000)
    rows=[{'title':f'恢复测试{i:04}','category':'复原','body':f'第一行,{i}\n第二行"引号"'} for i in range(628)]
    big=folder/'restore.json'
    big.write_text(json.dumps({'version':1,'items':rows},ensure_ascii=False),'utf8')
    for _ in range(2):
        hit(control,'importMats')
        with control.expect_file_chooser() as select:hit(control,'pickImport')
        select.value.set_files(big)
        control.get_by_text('将自动分为 2 批导入',exact=False).wait_for(timeout=16000)
        hit(control,'importNow')
        control.wait_for_function("()=>!document.querySelector('[data-act=importNow]')",timeout=55000)
        with control.expect_download(timeout=30000) as out:hit(control,'exportMats')
        saved=json.loads(out.value.path().read_text('utf8'))['items']
        restored=[dict((k,r[k]) for k in ('title','category','body')) for r in saved if r['category']=='复原']
        assert restored==rows,(len(restored),restored[:1])
    passed('628 条备份自动分批导入两次，核对顺序、去重、换行和引号')
    flags=control.evaluate("""async()=>{
      const input=a=>[new File([JSON.stringify({items:a})],"test.json")];
      const row=(i,n=1)=>({title:"测试"+i,body:"字".repeat(n)});
      const sizes=[];
      await migration.prepare(input(Array.from({length:70},(_,i)=>row(i,10000))),true);
      await migration.commit(async b=>{sizes.push(new Blob([JSON.stringify(b)]).size);return {added:b.items.length,skipped:0}});
      const mixed=Array.from({length:501},(_,i)=>row(i));
      mixed[500].body="";
      let rejected=false,called=false,interrupted=false,retry=[];
      try{await migration.prepare(input(mixed),true)}catch{rejected=true}
      try{await migration.commit(()=>{called=true})}catch{}
      mixed[500].body="末行";
      await migration.prepare(input(mixed),true);
      try{await migration.commit(async b=>{if(b.items.length>1)throw Error("打断");return {added:1,skipped:0}})}catch{interrupted=true}
      await migration.commit(async b=>{retry.push(b.items.length);return {added:b.items.length,skipped:0}});
      return {sizes,rejected,called,interrupted,retry}
    }""")
    assert len(flags['sizes'])==2 and max(flags['sizes'])<1600000 and flags['rejected'] and not flags['called'] and flags['interrupted'] and flags['retry']==[500],flags
    passed('浏览器内分批逻辑检查，超长分包、末条有误阻止写入、模拟中断后只重试未完成部分')
    hit(control,'section','config');hit(control,'stopAsk');require_text(control,'关闭电脑后台？')
    hit(control,'dismiss')
    hit(control,'refresh');require_text(control,'已刷新')
    passed('管理页取消关闭后工作室仍可用')
    context.close()
    assert not errors,errors
    passed('无脚本错误、外部加载请求或 HTTP 错误')
try:
    with sync_playwright() as pw:
        browser=pw.chromium.launch(headless=True,executable_path=os.getenv('WENAN_BROWSER'),args=['--disable-background-networking','--disable-gpu','--disable-sync'])
        try:app_flow(browser)
        except Exception:
            print('errors',errors)
            for ctx in browser.contexts:
                for i,page in enumerate(ctx.pages):
                    with contextlib.suppress(Exception):
                        print('page',i,page.title(),page.locator('#toast').inner_text(timeout=300))
                        shot(page,'failure'+str(i))
            raise
        finally:browser.close()
finally:
    (folder/'checks.json').write_text(json.dumps(dict(passed=checks,errors=errors),ensure_ascii=False,indent=2),'utf8')
    service.should_exit=True;worker.join(3);model.stop()
