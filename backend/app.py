"""One local API for the Android application and the workstation."""
from __future__ import annotations
import asyncio,base64,collections,contextlib,io,os,re,threading,urllib.parse,time,hmac,sys
from pathlib import Path
from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse,FileResponse,Response,StreamingResponse
from fastapi.staticfiles import StaticFiles
from fastapi.concurrency import run_in_threadpool
from .config import WEB,MEDIA,MAX_UPLOAD,TEMP,ROOT
from . import jobs, store as s, extensions as ext, library, media as local_media
from .model import model

_window=collections.defaultdict(collections.deque)
_guard=threading.Lock()
_dictation_slots=threading.BoundedSemaphore(2)
def throttle(key,limit,seconds=60):
    with _guard:
        q=_window[key]
        now=time.monotonic()
        while q and q[0]<now-seconds:q.popleft()
        s.need(len(q)<limit,'操作频繁，请稍后再试。',429)
        q.append(now)

def token(req):
    auth=req.headers.get('authorization','')
    return auth[7:] if auth.startswith('Bearer ') and len(auth)<350 else ''

def ident(req):
    with s.db() as c:return s.user(c,token(req))

def qr_image(content):
    import qrcode
    from qrcode.constants import ERROR_CORRECT_M
    qr=qrcode.QRCode(error_correction=ERROR_CORRECT_M,box_size=7,border=4)
    qr.add_data(content);qr.make(fit=True)
    img=qr.make_image(fill_color='#11243d',back_color='white')
    buf=io.BytesIO();img.save(buf,format='PNG')
    return 'data:image/png;base64,'+base64.b64encode(buf.getvalue()).decode('ascii')

def device_config():
    from .launcher import endpoints, fingerprint
    return {'addresses':endpoints(),'pin':fingerprint()}

def admin(op,b,secret,req):
    s.need(req.client and req.client.host in ('127.0.0.1','::1','testclient') and
           bool(secret) and hmac.compare_digest(token(req).encode(),secret.encode()),'仅限电脑端管理员。',403)
    now=s.now()
    ready=op=='overview' and (model.external or (model.proc is not None and model.proc.poll() is None)) and model.ready()
    with s.db(op not in ('overview','pair_status','library')) as c:
        if op=='shutdown':
            s.need(req.app.state.managed and b.get('confirm') is True,'请从本机管理页确认关闭。',403)
            s.need(not s.one(c,"SELECT 1 FROM jobs WHERE state IN ('running','queued')"),
                   '还有任务在处理，完成或取消后才能关闭工作室。',409)
            s.audit(c,'正常关闭工作室')
            jobs.DRAINING.set()
            return {'ok':True}
        if op=='import_materials':return library.import_entries(c,b.get('items'))
        if op=='library':return library.page(c,b)
        if op=='pair_status':
            code=s.string(b.get('code'),8,True)
            valid=s.one(c,"SELECT 1 FROM claims WHERE kind='pair' AND digest=? AND expires>?",s.digest('pair|'+code),now)
            return {'active':bool(valid)}
        if op=='cancel_pair':
            code=s.string(b.get('code'),8,True)
            c.execute("DELETE FROM claims WHERE kind='pair' AND digest=?",(s.digest('pair|'+code),))
            return {'ok':True}
        if op=='overview':
            return {'settings':s.settings(c),'counts':{name:c.execute('SELECT count(*) FROM '+name).fetchone()[0] for name in
                ('users','history','jobs','tickets','orders','materials')},
                'users':s.many(c,'SELECT id,login,nickname,is_owner,created,disabled,member_until FROM users ORDER BY created DESC LIMIT 500'),
                'tickets':s.many(c,'SELECT t.*,u.nickname FROM tickets t JOIN users u ON u.id=t.uid ORDER BY updated DESC LIMIT 200'),
                'orders':s.many(c,'SELECT o.*,u.nickname FROM orders o JOIN users u ON u.id=o.uid ORDER BY created DESC LIMIT 200'),
                'materials':s.many(c,'SELECT * FROM materials ORDER BY created DESC,rowid DESC LIMIT 40'),
                'audit':s.many(c,'SELECT * FROM audit ORDER BY id DESC LIMIT 80'),
                'model':ready,'connection':device_config(),
                'channels':{k:ext.enabled(k) for k in ('sms','carrier','pay')},
                'jobs':s.many(c,'SELECT state,count(*) AS n FROM jobs GROUP BY state'),
                'storage':s.one(c,'SELECT coalesce(sum(size),0) AS bytes FROM uploads')['bytes']}
        if op=='pair':
            owner=b.get('owner',True) is True
            code=s.create_pair(c,owner)
            config=device_config()
            host=b.get('address') or config['addresses'][0]
            s.need(host in config['addresses'],'请选择本机地址。')
            payload={'type':'wenan-auth-v1','server':host,'pin':config['pin'],'code':code}
            return {'data':payload,'qr':qr_image(s.dump(payload)),'expires':now+600}
        if op=='open':
            r=s.one(c,'SELECT * FROM users WHERE is_owner=1')
            return {'token':s.session(c,r['id']),'user':s.profile(c,r)}
        if op=='settings':
            cfg=b.get('values',{})
            s.need(isinstance(cfg,dict),'设置内容格式有误。')
            for k,val in cfg.items():
                s.need(k in s.defaults,'未知设置项。')
                sample=s.defaults[k]
                if type(sample) is bool:s.need(type(val) is bool,'开关类型错误。')
                elif type(sample) is int:s.need(type(val) is int and 0<=val<=9999999,'请输入有效数值。')
                elif k=='words':
                    s.need(isinstance(val,list) and len(val)<=400,'请限制在 400 个词以内。')
                    val=[s.string(v,32,True) for v in val]
                else:
                    val=s.string(val,40 if k=='brand' else 1200,k=='brand')
                    if k=='share' and val:ext.public_url(val)
                c.execute('INSERT OR REPLACE INTO config VALUES(?,?)',(k,s.dump(val)))
            s.audit(c,'修改设置')
        elif op=='reply':
            n=c.execute('UPDATE tickets SET answer=?,updated=? WHERE id=?',(s.string(b.get('answer'),3000,True),now,b.get('id')))
            s.need(n.rowcount,'找不到这条消息。')
            s.audit(c,'回复建议',b['id'])
        elif op in ('reset','disable','membership','revoke'):
            who=b.get('id')
            r=s.one(c,'SELECT * FROM users WHERE id=?',who)
            s.need(r,'账号不存在。')
            if op=='reset':
                s.need(r['login'],'此用户还没有设置账号。')
                c.execute("DELETE FROM claims WHERE kind='reset' AND value=?",(who,))
                code=s.issue(c,'reset',who,600,True)
                s.audit(c,'生成找回码',who)
                return {'code':code,'expires':now+600}
            if op=='disable':
                s.need(not r['is_owner'],'不能禁用机主账号。')
                c.execute('UPDATE users SET disabled=1-disabled WHERE id=?',(who,))
            if op in ('disable','revoke'):
                c.execute('DELETE FROM sessions WHERE uid=?',(who,))
            if op=='membership':
                days=int(b.get('days',0));s.need(0<=days<=3650,'期限无效。')
                c.execute('UPDATE users SET member_until=? WHERE id=?',((max(now,r['member_until'])+days*86400) if days else 0,who))
            s.audit(c,op,who)
        elif op=='confirm':
            order=s.one(c,"SELECT * FROM orders WHERE id=? AND channel='manual'",b.get('id'))
            s.need(order and order['state']=='pending','订单当前不能线下确认。')
            s.order_paid(c,order['id'],s.string(b.get('reference'),100,True),order['cents'])
        elif op=='material':
            key=b.get('id') or s.uid()
            s.need(re.fullmatch('[a-z0-9_-]{1,45}',key),'素材标识错误。')
            c.execute('INSERT OR REPLACE INTO materials VALUES(?,?,?,?,?)',(key,s.string(b.get('category'),20,True),
                s.string(b.get('title'),80,True),s.string(b.get('body'),10000,True),now))
            s.audit(c,'保存素材',key)
        elif op=='remove_material':
            c.execute('DELETE FROM materials WHERE id=?',(b.get('id'),))
            s.audit(c,'删除素材',b.get('id'))
        else:raise s.Issue('不支持此操作。',404)
    return {'ok':True}

def common_cfg(c):
    cfg=s.settings(c)
    return {**{k:v for k,v in cfg.items() if k!='words'},'sms':ext.enabled('sms'),'carrier':ext.enabled('carrier'),'pay':ext.enabled('pay')}

def client_action(op,b,r,auth):
    who=r['id'];now=s.now()
    if op=='dictate':
        throttle(('dictate',who),32)
        with s.db() as c:
            s.need(s.profile(c,r)['unlimited'],'边录边听写需要个人模式或有效会员。',403)
        s.need(not jobs.DRAINING.is_set(),'工作室正在关闭。',503)
        s.need(_dictation_slots.acquire(blocking=False),'听写繁忙，请用整段录音转写。',429)
        try:return local_media.dictate(b.get('pcm'))
        finally:_dictation_slots.release()
    if op=='submit':return jobs.submit(r,b)
    if op=='pay_link':
        with s.db() as c:
            order=s.one(c,"SELECT * FROM orders WHERE id=? AND uid=? AND state='pending'",b.get('id'),who)
        s.need(order,'订单不存在或状态已变更。')
        return ext.pay(order)
    files=[]
    with s.db(op not in ('profile','history','detail','job','jobs','orders','tickets','materials','stats','library','export_notes')) as c:
        if op=='stats':
            return {'inputs':s.one(c,'SELECT count(*) AS n,coalesce(sum(size),0) AS bytes FROM uploads WHERE uid=? AND history IS NULL',who),
                    'outputs':s.one(c,'SELECT count(*) AS n,coalesce(sum(size),0) AS bytes FROM uploads WHERE uid=? AND history IS NOT NULL',who),
                    'busy':bool(s.one(c,"SELECT 1 FROM jobs WHERE uid=? AND state IN ('running','queued')",who))}
        if op=='import_notes':return library.import_entries(c,b.get('items'),owner=who)
        if op=='export_notes':return library.export_notes(c,who,b)
        if op=='library':return library.page(c,b)
        if op=='profile':return {'user':s.profile(c,r),'settings':common_cfg(c)}
        if op=='edit_profile':
            c.execute('UPDATE users SET nickname=?,avatar=?,bio=? WHERE id=?',
               (s.string(b.get('nickname'),40,True),s.string(b.get('avatar','青'),4,True),s.string(b.get('bio',''),180),who))
            return {'user':s.profile(c,s.one(c,'SELECT * FROM users WHERE id=?',who))}
        if op=='password':return s.change_login(c,r,b)
        if op=='logout':
            c.execute('DELETE FROM sessions WHERE digest=?',(s.digest(auth),))
        elif op=='delete_account':
            files=s.delete_user(c,r,b)
        elif op=='materials':return {'items':s.many(c,'SELECT * FROM materials ORDER BY created DESC,rowid DESC LIMIT 40')}
        elif op=='orders':
            return {'items':s.many(c,'SELECT * FROM orders WHERE uid=? ORDER BY created DESC LIMIT 100',who)}
        elif op=='order':
            cfg=s.settings(c)
            days=int(b.get('days',0));channel=b.get('channel','manual')
            s.need(days in (30,365) and channel in ('wechat','alipay','manual'),'订单参数无效。')
            s.need(channel=='manual' or ext.enabled('pay'),'未配置线上收款，请选择线下确认。')
            cents=cfg['price'+str(days)]
            s.need(cents==b.get('cents') and not cfg['personal'],'价格或开放状态有变化，请刷新。')
            order=s.uid()
            c.execute("INSERT INTO orders VALUES(?,?,?,?,?,?,'pending',?,NULL,NULL)",(order,who,str(days)+' 天会员',days,cents,channel,now))
            if not cents:s.order_paid(c,order,'free-'+order,0)
            return s.one(c,'SELECT * FROM orders WHERE id=?',order)
        elif op=='cancel_order':
            k=c.execute("UPDATE orders SET state='cancelled' WHERE uid=? AND id=? AND state='pending'",(who,b.get('id')))
            s.need(k.rowcount,'该订单已处理。')
        elif op=='tickets':
            return {'items':s.many(c,'SELECT * FROM tickets WHERE uid=? ORDER BY updated DESC LIMIT 100',who)}
        elif op=='ticket':
            s.need(b.get('kind') in ('意见建议','举报或投诉','在线客服','内容举报'),'请选择反馈类型。')
            c.execute("INSERT INTO tickets VALUES(?,?,?,?,'',?,?)",(s.uid(),who,b['kind'],s.string(b.get('body'),4000,True),now,now))
        elif op=='job':
            row=s.one(c,'SELECT id,task,title,state,pct,note,updated,history FROM jobs WHERE id=? AND uid=?',b.get('id'),who)
            s.need(row,'未找到对应任务。',404)
            return row
        elif op=='jobs':
            return {'items':s.many(c,'SELECT id,task,title,state,pct,note,updated,history FROM jobs WHERE uid=? ORDER BY created DESC LIMIT 80',who)}
        elif op=='cancel':
            c.execute("UPDATE jobs SET state='cancelled',note='已取消',updated=? WHERE id=? AND uid=? AND state IN ('queued','running')",(now,b.get('id'),who))
            c.execute("DELETE FROM usage WHERE uid=? AND id=? AND finished=0",(who,b.get('id')))
        elif op=='history':
            group=b.get('group','all')
            q=s.string(b.get('q',''),150)
            offset=max(0,min(int(b.get('offset',0)),200000))
            filt={'all':'','create':" AND kind='create'",'extract':" AND kind IN ('doc','video','audio','voice','link_text','link_media','ocr')",
                'favorite':' AND favorite=1','note':" AND kind='note'"}.get(group)
            s.need(filt is not None,'历史分类有误。')
            rows=s.many(c,'SELECT id,kind,title,substr(content,1,125) AS preview,length(content) AS length,created,updated,favorite FROM history WHERE uid=? AND (instr(title,?)>0 OR instr(content,?)>0)'+filt+' ORDER BY updated DESC,rowid DESC LIMIT 51 OFFSET ?',who,q,q,offset)
            return {'items':rows[:50],'more':len(rows)>50}
        elif op=='detail':return s.history_detail(c,who,b.get('id'))
        elif op=='save':return jobs.save(c,who,b)
        elif op=='favorite':
            s.need(c.execute('UPDATE history SET favorite=1-favorite WHERE id=? AND uid=?',(b.get('id'),who)).rowcount,'记录不存在。')
        elif op=='delete':
            key=b.get('id')
            if key:ids=[key]
            else:
                s.need(b.get('confirm')=='清空','请确认要清空的记录。')
                group=b.get('group')
                condition={'all':'1','create':"kind='create'",'note':"kind='note'",'favorite':'favorite=1',
                  'extract':"kind IN ('doc','video','audio','voice','link_text','link_media','ocr')"}.get(group)
                s.need(condition,'请选择分类。')
                ids=[x[0] for x in c.execute('SELECT id FROM history WHERE uid=? AND '+condition,(who,))]
            files=s.purge(c,who,ids)
        elif op=='clear_inputs':
            s.need(b.get('confirm')=='清理','请先确认清理。')
            s.need(not s.one(c,"SELECT 1 FROM jobs WHERE uid=? AND state IN ('running','queued')",who),'有任务进行中，请稍后清理。')
            files=s.file_paths(c,who,inputs=True)
            c.execute('DELETE FROM uploads WHERE uid=? AND history IS NULL',(who,))
        elif op=='remove_input':
            s.need(not s.one(c,"SELECT 1 FROM jobs WHERE uid=? AND state IN ('running','queued')",who),'有任务进行中，请稍后清理。')
            rec=s.one(c,'SELECT path FROM uploads WHERE uid=? AND id=? AND history IS NULL',who,b.get('id'))
            if rec:
                c.execute('DELETE FROM uploads WHERE uid=? AND id=? AND history IS NULL',(who,b['id']))
                files=[s.media_path(rec['path'])]
        else:raise s.Issue('没有这个操作。',404)
    for p in files:
        with contextlib.suppress(OSError):p.unlink()
    return {'ok':True}

def make_app(admin_secret='',desktop=False,managed=False):
    app=FastAPI(openapi_url=None,docs_url=None,redoc_url=None)
    app.state.managed=managed
    @app.middleware('http')
    async def restrict(req,call_next):
        if desktop and req.url.hostname not in ('localhost','127.0.0.1','::1','testserver'):
            return JSONResponse({'error':'仅允许本机访问。'},403)
        origin=req.headers.get('origin')
        if origin and origin!=str(req.base_url).rstrip('/'):
            return JSONResponse({'error':'来源不匹配。'},403)
        if req.method=='POST':
            try:size=int(req.headers.get('content-length','-1'))
            except ValueError:size=-1
            if not 0<=size<=(MAX_UPLOAD if req.url.path=='/api/upload' else 1800000):
                return JSONResponse({'error':'请检查文件大小或请求长度。'},413)
        res=await call_next(req)
        res.headers['X-Content-Type-Options']='nosniff'
        res.headers['Cache-Control']='no-store'
        res.headers['Referrer-Policy']='no-referrer'
        res.headers['X-Frame-Options']='DENY'
        res.headers['Content-Security-Policy']="default-src 'self'; frame-ancestors 'none'; style-src 'self' 'unsafe-inline'; script-src 'self'; font-src 'self'; img-src 'self' data: blob:; media-src 'self' blob:; connect-src 'self'; object-src 'none'; base-uri 'none'"
        return res
    @app.exception_handler(s.Issue)
    async def issue(req,exc):return JSONResponse({'error':str(exc)},exc.status)
    @app.exception_handler(RequestValidationError)
    async def invalid(req,exc):return JSONResponse({'error':'请求内容格式错误。'},400)
    @app.exception_handler(ValueError)
    async def value(req,exc):return JSONResponse({'error':str(exc) if jobs.re_safe(str(exc)) else '请输入有效的参数。'},400)
    @app.exception_handler(Exception)
    async def unexpected(req,exc):
        return JSONResponse({'error':'本机后台未完成请求，请检查输入和运行环境。'},500)
    @app.get('/api/health')
    def health():
        return {'ok':True,'service':'wenan','version':'1.0','forms':len(jobs.writing.CATALOG)}
    @app.post('/api/upload')
    async def upload(req:Request):
        r=ident(req)
        throttle(('upload',r['id']),36)
        name=urllib.parse.unquote(req.headers.get('x-filename',''))
        s.need(0<len(name)<181 and '/' not in name and '\\' not in name,'请确认文件名称。')
        tmp=TEMP/s.uid()
        size=0
        try:
            with tmp.open('wb') as f:
                async for chunk in req.stream():
                    size+=len(chunk);s.need(size<=MAX_UPLOAD,'单个文件上限为 1 GB。',413)
                    f.write(chunk)
            with s.db(True) as c:
                query=s.one(c,'SELECT coalesce(sum(size),0) AS n FROM uploads WHERE uid=? AND history IS NULL',r['id'])
                s.need(query['n']+size<=5*MAX_UPLOAD,'临时素材已达到 5 GB，请清理待处理文件。')
                return jobs.store_file(c,r['id'],tmp,name)
        finally:tmp.unlink(missing_ok=True)
    @app.get('/api/media/{key}')
    def media(req:Request,key:str):
        r=ident(req)
        with s.db() as c:row=jobs.file_info(c,r['id'],key)
        return FileResponse(s.media_path(row['path']),filename=row['name'],media_type=row['mime'])
    @app.get('/api/notes.json')
    def notes(req:Request):
        r=ident(req)
        throttle(('notes',r['id']),10)
        return StreamingResponse(library.stream_notes(r['id']),media_type='application/json',
            headers={'Content-Disposition':'attachment; filename="wenan-notes.json"'})
    @app.get('/api/template.csv')
    def template(req:Request):
        ident(req)
        sample='分类,标题,正文\r\n旅行,清晨的车站,"列车进站时，天刚好亮起来。"\r\n'
        return Response(sample.encode('utf-8-sig'),media_type='text/csv',
            headers={'Content-Disposition':'attachment; filename="wenan-template.csv"'})
    @app.get('/api/export/{key}/{fmt}')
    def export(req:Request,key:str,fmt:str):
        r=ident(req)
        throttle(('export',r['id']),30)
        with s.db() as c:item=s.history_detail(c,r['id'],key)
        return Response(jobs.export(item,fmt),media_type=jobs.mimetype('text.'+fmt),
            headers={'Content-Disposition':'attachment; filename="wenan.'+fmt+'"'})
    @app.post('/api/channel/paid')
    async def paid(req:Request):return ext.paid(await req.body(),req.headers)
    if desktop:
        @app.get('/api/instance/{challenge}')
        def instance(challenge:str):
            s.need(bool(admin_secret) and re.fullmatch(r'[0-9a-f]{48}',challenge),'请重新打开工作室。',400)
            return {'proof':hmac.digest(admin_secret.encode(),('wenan-instance:'+challenge).encode(),'sha256').hex()}
        @app.post('/api/admin/{op}')
        def management(req:Request,op:str,b:dict):
            validate_body(b)
            return admin(op,b,admin_secret,req)
    @app.post('/api/{op}')
    def api(req:Request,op:str,b:dict):
        validate_body(b)
        client=req.client.host if req.client else 'local'
        if op=='config':
            with s.db() as c:return common_cfg(c)
        if op in ('captcha','pair','register','login','reset','sms_send','sms_login','carrier_start','carrier_finish'):
            throttle(('auth',client,op),8 if op!='captcha' else 20)
            if op in ('captcha','pair','register','login','reset'):return s.auth(op,b)
            if op=='sms_send':return ext.sms_send(b)
            if op=='sms_login':return ext.sms_login(b)
            if op=='carrier_start':return ext.carrier_start()
            if op=='carrier_finish':return ext.carrier_finish(b)
        r=ident(req)
        if op in ('ticket','password','order','pay_link'):throttle(('change',r['id'],op),10)
        return client_action(op,b,r,token(req))
    if desktop:app.mount('/',StaticFiles(directory=WEB,html=True),name='app')
    return app

def validate_body(b):
    for field in ('id','group','kind','key','channel','category','task','name','login','password','code'):
        if field in b:s.need(isinstance(b[field],str) and len(b[field])<=300,'请检查输入格式。')
    for field in ('offset','days','cents'):
        if field in b:s.need(type(b[field]) is int and 0<=b[field]<=100000000,'数字参数无效。')
