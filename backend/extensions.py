"""Optional user-operated SMS, carrier authentication and payment connector.

No credentials ship with this service. A connector is an explicitly configured HTTPS service.
"""
import os, time, hmac, hashlib, json, secrets, re, urllib.parse
from . import store as s
import httpx

def enabled(kind):
    return bool(os.getenv('WENAN_'+kind.upper()+'_URL') and len(os.getenv('WENAN_CONNECTOR_KEY',''))>=32)

def signature(ts,body):
    key=os.getenv('WENAN_CONNECTOR_KEY','')
    s.need(len(key)>=32,'没有配置连接器。',503)
    return hmac.new(key.encode(),str(ts).encode()+b'.'+body,hashlib.sha256).hexdigest()

def public_url(link):
    route=urllib.parse.urlsplit(link)
    s.need(route.scheme=='https' and route.hostname and not route.username and not route.password,'服务地址需要 HTTPS。')
    return link

def call(kind,data):
    s.need(enabled(kind),'尚未配置本机的第三方渠道。',503)
    endpoint=public_url(os.environ['WENAN_'+kind.upper()+'_URL'])
    encoded=s.dump(data).encode()
    stamp=str(s.now())
    try:
        res=httpx.post(endpoint,content=encoded,headers={'Content-Type':'application/json','X-Wenan-Time':stamp,
            'X-Wenan-Signature':signature(stamp,encoded)},trust_env=False,timeout=15)
        res.raise_for_status()
        result=res.json()
        s.need(result.get('ok') is True,'自有服务返回失败，请联系管理员。')
        return result
    except (httpx.HTTPError,KeyError,ValueError) as e:
        raise s.Issue('自有渠道暂时不可用，请稍后重试。',502) from e

def phone(value):
    s.need(isinstance(value,str) and re.fullmatch(r'\+?\d{7,15}',value),'请输入有效手机号码。')
    return value

def sms_send(body):
    s.verify_captcha(body)
    address=phone(body.get('phone'))
    code=f'{secrets.randbelow(1000000):06}'
    kind='sms-'+address
    with s.db(True) as c:
        s.need(not s.one(c,'SELECT 1 FROM claims WHERE kind=? AND expires>?',kind,s.now()+240),'请稍后再获取验证码。',429)
        c.execute('DELETE FROM claims WHERE kind=?',(kind,))
        c.execute('INSERT INTO claims VALUES(?,?,?,?)',(s.digest(kind+'|'+code),kind,'valid',s.now()+300))
    try:call('sms',{'phone':address,'code':code,'expires':300})
    except Exception:
        with s.db(True) as c:c.execute('DELETE FROM claims WHERE kind=?',(kind,))
        raise
    return {'ok':True}

def sms_login(body):
    address=phone(body.get('phone'))
    with s.db(True) as c:
        s.consume(c,'sms-'+address,body.get('code',''))
        return phone_session(c,address)

def phone_session(c,address):
    r=s.one(c,'SELECT * FROM users WHERE phone=?',address)
    if not r:
        s.need(s.settings(c)['registration'],'当前未开放注册。')
        who=s.uid()
        c.execute('INSERT INTO users(id,phone,nickname,created) VALUES(?,?,?,?)',(who,address,'手机用户',s.now()))
        r=s.one(c,'SELECT * FROM users WHERE id=?',who)
    s.need(not r['disabled'],'账号不可用。')
    return {'token':s.session(c,r['id']),'user':s.profile(c,r)}

def carrier_start():
    ref=s.uid()
    with s.db(True) as c:
        token=s.issue(c,'carrier',ref,300)
    info=call('carrier',{'action':'authorize','id':ref})
    return {'url':public_url(info['url']),'challenge':token}

def carrier_finish(body):
    code=s.string(body.get('challenge',''),160,True)
    with s.db() as c:
        obj=s.one(c,"SELECT value FROM claims WHERE digest=? AND kind='carrier' AND expires>?",s.digest('carrier|'+code),s.now())
        s.need(obj,'认证已过期，请重试。')
    info=call('carrier',{'action':'check','id':obj['value']})
    s.need(info.get('id')==obj['value'] and info.get('verified') is True,'尚未完成运营商认证。')
    address=phone(info.get('phone'))
    with s.db(True) as c:
        s.consume(c,'carrier',code)
        return phone_session(c,address)

def pay(order):
    if order['channel']=='manual':return {}
    info=call('pay',dict(id=order['id'],channel=order['channel'],amount_fen=order['cents'],description=order['plan']))
    return {'url':public_url(info.get('url',''))}

def paid(raw,headers):
    s.need(enabled('pay'),'未启用收款渠道。',403)
    stamp=headers.get('x-wenan-time','')
    s.need(stamp.isdigit() and len(stamp)<=12 and abs(s.now()-int(stamp))<300,'时间戳无效。',403)
    s.need(hmac.compare_digest(signature(stamp,raw),headers.get('x-wenan-signature','')),'回执签名无效。',403)
    b=json.loads(raw)
    s.need(isinstance(b,dict),'回执数据格式有误。')
    s.need(b.get('status')=='paid' and b.get('currency')=='CNY' and type(b.get('amount_fen')) is int,'收款未完成。')
    with s.db(True) as c:
        order=s.one(c,'SELECT * FROM orders WHERE id=?',s.string(b.get('id'),50,True))
        s.need(order and order['channel']!='manual' and order['channel']==b.get('channel'),'渠道不一致。')
        s.order_paid(c,order['id'],s.string(b.get('reference'),100,True),b['amount_fen'])
    return {'ok':True}
