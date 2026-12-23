"""Private SQLite data, device pairing, local accounts and revocable sessions."""
from __future__ import annotations
import base64, contextlib, hashlib, hmac, io, json, os, random, re, secrets
import sqlite3, time, threading
from pathlib import Path
from .config import ROOT, DB, MEDIA, TEMP, initialize, WEB

defaults={
 'brand':'短视频文案','personal':True, 'price30':0,'price365':0,'welcome':'',
 'algorithm':'本机使用 Qwen3-VL 撰稿与图片理解，SenseVoice 识别语音，PP-OCRv5 读取文字，Kokoro 合成声音。',
 'filing':'','contact':'在「我的」里提交问题，管理员可在本机管理页回复。',
 'share':'','words':[],'registration':False,'free_daily':10
}
def now():return int(time.time())
def uid():return secrets.token_hex(16)
def digest(text):return hashlib.sha256(text.encode()).hexdigest()
def dump(x):return json.dumps(x,ensure_ascii=False,separators=(',',':'))
def parse(s):return json.loads(s)
class Issue(ValueError):
    def __init__(self,message,status=400):
        super().__init__(message);self.status=status

def need(flag,msg,status=400):
    if not flag:raise Issue(msg,status)

def string(value,maxlen=100,required=False):
    need(isinstance(value,str),'请检查输入格式。')
    value=value.strip()
    need(not required or value,'请输入完整内容。')
    need(len(value)<=maxlen,'输入过长，最多 '+str(maxlen)+' 个字符。')
    return value

def new_password(pw):
    need(isinstance(pw,str) and 8<=len(pw)<=128,'密码须为 8 至 128 个字符。')
    salt=secrets.token_hex(16)
    return salt+':'+hashlib.scrypt(pw.encode(),salt=bytes.fromhex(salt),n=2**15,r=8,p=1,maxmem=64*1024**2).hex()

def matches(pw,pwh):
    if not pwh or not isinstance(pw,str) or len(pw)>128:return False
    salt,expected=pwh.split(':',1)
    return hmac.compare_digest(expected,hashlib.scrypt(pw.encode(),salt=bytes.fromhex(salt),n=2**15,r=8,p=1,maxmem=64*1024**2).hex())

@contextlib.contextmanager
def db(write=False):
    c=sqlite3.connect(DB,timeout=20)
    c.row_factory=sqlite3.Row
    c.execute('PRAGMA foreign_keys=ON')
    try:
        if write:c.execute('BEGIN IMMEDIATE')
        yield c
        c.commit()
    except BaseException:
        c.rollback();raise
    finally:c.close()

def one(c,sql,*args):
    r=c.execute(sql,args).fetchone()
    return dict(r) if r else None
def many(c,sql,*args):return [dict(r) for r in c.execute(sql,args)]
def audit(c,event,target=''):
    c.execute('INSERT INTO audit(event,target,created) VALUES(?,?,?)',(event,target,now()))
def settings(c):
    result=defaults.copy()
    for k,v in c.execute('SELECT name,val FROM config'):
        if k in result:result[k]=parse(v)
    return result

def prepare():
    initialize()
    with db() as c:
        c.executescript(Path(__file__).with_name('schema.sql').read_text('utf8'))
        c.execute("UPDATE jobs SET state='error', note='上次运行已中断，请重新提交。' WHERE state IN ('running','queued')")
        c.execute('DELETE FROM usage WHERE finished=0')
        c.execute('DELETE FROM sessions WHERE expires<?',(now(),))
        c.execute('DELETE FROM claims WHERE expires<?',(now(),))
        if not one(c,'SELECT * FROM users WHERE is_owner=1'):
            c.execute("INSERT INTO users(id,nickname,created,is_owner) VALUES(?,?,?,1)",(uid(),'我的工作室',now()))
        if not one(c,"SELECT 1 FROM config WHERE name='seeded'"):
            path=WEB/'materials.json'
            if path.exists():
                for i,m in enumerate(parse(path.read_text('utf8'))):
                    c.execute('INSERT OR IGNORE INTO materials VALUES(?,?,?,?,?)',(m['id'],m['category'],m['title'],m['body'],now()-i))
                c.execute("INSERT INTO config VALUES('seeded','true')")
    cleanup()

def cleanup():
    with db(True) as c:
        c.execute('DELETE FROM claims WHERE expires<?',(now(),))
        c.execute('DELETE FROM sessions WHERE expires<?',(now(),))
        c.execute('DELETE FROM usage WHERE finished=1 AND created<=?',(now()-86400,))
        c.execute("""DELETE FROM uploads WHERE history IS NULL AND created<?
                     AND uid NOT IN (SELECT uid FROM jobs WHERE state IN ('running','queued'))""",(now()-86400*2,))
        c.execute("DELETE FROM jobs WHERE state IN ('error','cancelled') AND updated<?",(now()-86400*3,))
        alive={s[0] for s in c.execute('SELECT path FROM uploads')}
    for p in MEDIA.iterdir():
        if re.fullmatch(r'[a-f0-9]{32}\.[a-z0-9]{1,8}',p.name) and p.name not in alive:
            with contextlib.suppress(OSError):
                if p.is_file() and p.stat().st_mtime<time.time()-3600:p.unlink()

def used(c,who):
    return one(c,'SELECT count(*) AS n FROM usage WHERE uid=? AND created>?',who,now()-86400)['n']

def session(c,user):
    token=secrets.token_urlsafe(40)
    c.execute('INSERT INTO sessions VALUES(?,?,?)',(digest(token),user,now()+90*86400))
    return token

def user(c,token):
    r=one(c,'SELECT u.* FROM users u JOIN sessions s ON u.id=s.uid WHERE s.digest=? AND s.expires>? AND u.disabled=0',
          digest(token),now())
    need(r,'登录已过期，请重新登录或配对。',401)
    return r

def profile(c,r):
    st=settings(c)
    return {**{k:r[k] for k in ('id','login','nickname','bio','avatar','member_until','created','is_owner')},
            'password':bool(r['pw']),'phone':('••••'+r['phone'][-4:]) if r['phone'] else '',
            'unlimited': bool(st['personal'] or r['is_owner'] or r['member_until']>now()),
            'remaining':max(0,st['free_daily']-used(c,r['id']))}

def issue(c,kind,value='',seconds=300,digits=False):
    token=f'{secrets.randbelow(10**8):08d}' if digits else secrets.token_urlsafe(32)
    c.execute('INSERT INTO claims VALUES(?,?,?,?)',(digest(kind+'|'+token),kind,value,now()+seconds))
    return token
def consume(c,kind,code):
    key=digest(kind+'|'+string(code,256,True))
    r=one(c,'SELECT value FROM claims WHERE digest=? AND kind=? AND expires>?',key,kind,now())
    need(r,'验证码无效或已过期。')
    c.execute('DELETE FROM claims WHERE digest=?',(key,))
    return r['value']

def create_pair(c,owner=True):
    owner_id=one(c,'SELECT id FROM users WHERE is_owner=1')['id'] if owner else ''
    c.execute("DELETE FROM claims WHERE kind='pair' AND value=?",(owner_id,))
    return issue(c,'pair',owner_id,600,True)

def captcha(c):
    from PIL import Image,ImageDraw,ImageFont
    val=''.join(secrets.choice('23456789ABCDEFGHJKMNPQRSTUVWXYZ') for _ in range(5))
    k=issue(c,'captcha',digest(val),180)
    im=Image.new('RGB',(224,72),'#eff6fb')
    d=ImageDraw.Draw(im)
    font=ImageFont.truetype('C:/Windows/Fonts/arialbd.ttf',42) if os.name=='nt' else ImageFont.load_default(38)
    for i,ch in enumerate(val):
        d.text((16+i*40,random.randint(5,16)),ch,font=font,fill=random.choice(['#184098','#263057','#007d77']))
    for _ in range(7):d.line((0,random.randint(0,72),224,random.randint(0,72)),fill='#a7c8de',width=1)
    b=io.BytesIO();im.save(b,format='PNG')
    return {'key':k,'image':'data:image/png;base64,'+base64.b64encode(b.getvalue()).decode()}

def verify_captcha(body):
    # Burn a challenge even when the answer is wrong.
    with db(True) as c:expected=consume(c,'captcha',body.get('captcha_key',''))
    need(hmac.compare_digest(expected,digest(string(body.get('captcha',''),10).upper())),'图片验证码不正确。')

def login_name(value):
    value=string(value,50,True)
    need(re.fullmatch(r'[\u3400-\u9fffA-Za-z0-9_@.+-]{3,50}',value),'账号需 3 至 50 位，可用手机号码、汉字、字母和数字。')
    return value

def change_login(c,r,body):
    name=login_name(body.get('login',''))
    if r['pw']:need(matches(body.get('old_password'),r['pw']),'当前密码不正确。')
    other=one(c,'SELECT id FROM users WHERE login=? AND id<>?',name,r['id'])
    need(not other,'该账号已使用。')
    c.execute('UPDATE users SET login=?,pw=? WHERE id=?',(name,new_password(body.get('password')),r['id']))
    c.execute('DELETE FROM sessions WHERE uid=?',(r['id'],))
    return {'token':session(c,r['id'])}

def auth(action,body):
    if action=='register':verify_captcha(body)
    with db(True) as c:
        if action=='captcha':return captcha(c)
        if action=='pair':
            who=consume(c,'pair',body.get('code',''))
            if not who:
                who=uid()
                c.execute('INSERT INTO users(id,nickname,created) VALUES(?,?,?)',(who,'新用户',now()))
        elif action=='register':
            need(settings(c)['registration'],'当前未开放注册。')
            name=login_name(body.get('login',''))
            need(not one(c,'SELECT id FROM users WHERE login=?',name),'账号已注册。')
            who=uid()
            c.execute('INSERT INTO users(id,login,pw,nickname,created) VALUES(?,?,?,?,?)',
                (who,name,new_password(body.get('password')),string(body.get('nickname',''),40) or '新用户',now()))
        elif action=='login':
            name=login_name(body.get('login',''))
            r=one(c,'SELECT * FROM users WHERE login=?',name)
            need(r and matches(body.get('password'),r['pw']),'账号或密码不正确。')
            who=r['id']
        elif action=='reset':
            who=consume(c,'reset',body.get('code',''))
            r=one(c,'SELECT * FROM users WHERE id=? AND login=?',who,login_name(body.get('login','')))
            need(r,'验证码与账号不匹配。')
            c.execute('UPDATE users SET pw=? WHERE id=?',(new_password(body.get('password')),who))
            c.execute('DELETE FROM sessions WHERE uid=?',(who,))
        else:raise Issue('不支持的登录方式。')
        r=one(c,'SELECT * FROM users WHERE id=? AND disabled=0',who)
        need(r,'账号不可用。')
        return {'token':session(c,who),'user':profile(c,r)}

def history_detail(c,who,key):
    item=one(c,'SELECT * FROM history WHERE uid=? AND id=?',who,key)
    need(item,'没有找到这条记录。',404)
    item['details']=parse(item['details']);item['request']=parse(item['request'])
    item['files']=many(c,'SELECT id,name,size,mime FROM uploads WHERE uid=? AND history=? ORDER BY rowid',who,key)
    return item

def media_path(name):
    need(isinstance(name,str) and re.fullmatch(r'[a-f0-9]{32}\.[a-z0-9]{1,8}',name),'附件索引有误。')
    path=MEDIA/name
    need(not path.is_symlink() and path.resolve().parent==MEDIA.resolve(),'附件位置有误。')
    return path

def file_paths(c,who,*,inputs=False,history=None):
    sql='SELECT path FROM uploads WHERE uid=?'
    args=[who]
    if inputs:sql+=' AND history IS NULL'
    if history is not None:
        sql+=' AND history=?'
        args.append(history)
    return [media_path(row['path']) for row in c.execute(sql,args)]

def purge(c,who,ids):
    files=[]
    for key in ids:
        files.extend(file_paths(c,who,history=key))
        c.execute('DELETE FROM uploads WHERE uid=? AND history=?',(who,key))
        c.execute('DELETE FROM history WHERE uid=? AND id=?',(who,key))
    return files

def delete_user(c,r,b):
    need(b.get('confirm')=='确认注销','请输入「确认注销」。')
    if r['pw']:need(matches(b.get('password'),r['pw']),'请核对账号密码。')
    who=r['id']
    files=file_paths(c,who)
    c.execute('DELETE FROM claims WHERE value=?',(who,))
    c.execute('DELETE FROM users WHERE id=?',(who,))
    if r['is_owner']:
        c.execute('INSERT INTO users(id,nickname,created,is_owner) VALUES(?,?,?,1)',(uid(),'我的工作室',now()))
    return files

def order_paid(c,key,reference,cents):
    order=one(c,'SELECT * FROM orders WHERE id=?',key)
    need(order and order['cents']==cents,'订单或金额不一致。')
    if order['state']=='paid':
        need(order['reference']==reference,'订单已处理。');return
    need(order['state']=='pending','订单无法收款。')
    need(not one(c,'SELECT id FROM orders WHERE reference=?',reference),'该流水号已处理。')
    c.execute("UPDATE orders SET state='paid',paid=?,reference=? WHERE id=?",(now(),reference,key))
    c.execute('UPDATE users SET member_until=MAX(member_until,?)+? WHERE id=?',(now(),order['days']*86400,order['uid']))
    audit(c,'确认订单',key)
