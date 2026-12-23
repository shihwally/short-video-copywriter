"""Operator library and account-owned manuscript migration. No remote fetches or embedded markup."""
from __future__ import annotations
import hashlib,io,zipfile,json
from . import store as s
from .config import MAX_TEXT
LIMIT=500

def normalize(rows,material):
    s.need(isinstance(rows,list) and 1<=len(rows)<=LIMIT,'每批请选择 1 至 500 条。')
    result=[]
    for i,row in enumerate(rows,1):
        s.need(isinstance(row,dict),'第 '+str(i)+' 行不是有效的记录。')
        try:
            title=s.string(row.get('title',''),80 if material else 90,True)
            content=s.string(row.get('body',''),10000 if material else MAX_TEXT,True)
            category=s.string(row.get('category') or '导入素材',20,True) if material else ''
            result.append((category,title,content))
        except s.Issue as e:
            raise s.Issue('第 '+str(i)+' 行，'+str(e)) from e
    return result

def import_entries(c,rows,*,owner=None):
    material=owner is None
    batch=normalize(rows,material)
    added=0
    now=s.now()
    if material:
        existing={s.digest(s.dump((r['category'],r['title'],r['body']))) for r in c.execute('SELECT category,title,body FROM materials')}
    else:
        existing={s.digest(s.dump(('',r['title'],r['content']))) for r in c.execute('SELECT title,content FROM history WHERE uid=?',(owner,))}
    for category,title,body in reversed(batch):
        key=s.digest(s.dump((category,title,body)))
        if key in existing:continue
        existing.add(key)
        if material:
            c.execute('INSERT INTO materials VALUES(?,?,?,?,?)',(s.uid(),category,title,body,now))
        else:
            c.execute("INSERT INTO history VALUES(?,?,'note',?,?,'{}','{}',?,?,0)",(s.uid(),owner,title,body,now,now))
        added+=1
    if material:s.audit(c,'批量导入素材 '+str(added)+' 条')
    return {'added':added,'skipped':len(batch)-added}

def page(c,b):
    group=s.string(b.get('category',''),20)
    query=s.string(b.get('q',''),160)
    offset=b.get('offset',0)
    s.need(type(offset) is int and 0<=offset<=1000000,'分页位置无效。')
    args=(group,group,query,query,query)
    where=" WHERE (?='' OR category=?) AND (instr(title,?)>0 OR instr(body,?)>0 OR instr(category,?)>0)"
    page_size=40
    data=s.many(c,'SELECT * FROM materials'+where+' ORDER BY created DESC,rowid DESC LIMIT ? OFFSET ?',*args,page_size+1,offset)
    categories=[r[0] for r in c.execute('SELECT category FROM materials GROUP BY category ORDER BY max(created) DESC,category')]
    return {'items':data[:page_size],'more':len(data)>page_size,'categories':categories,
            'total':s.one(c,'SELECT count(*) AS n FROM materials'+where,*args)['n']}

def export_notes(c,who,b):
    off=b.get('offset',0)
    s.need(type(off) is int and 0<=off<=1000000,'导出位置无效。')
    data=s.many(c,'SELECT title,content as body,kind,created,updated,favorite FROM history WHERE uid=? ORDER BY updated DESC,rowid DESC LIMIT 11 OFFSET ?',who,off)
    return {'items':data[:10],'more':len(data)>10}

def stream_notes(who):
    """Keep one consistent, read-only snapshot, even if a new task finishes while exporting."""
    with s.db() as c:
        cur=c.execute('SELECT title,content as body,kind,created,updated,favorite FROM history WHERE uid=? ORDER BY updated DESC,rowid DESC',(who,))
        yield b'{"version":1,"items":['
        for i,r in enumerate(cur):
            yield ((',' if i else '')+s.dump(dict(r))).encode('utf8')
        yield b']}'
