"""Bounded job queue. Inputs and persisted exports are scoped to their creating account."""
from __future__ import annotations
import contextlib, mimetypes, shutil, tempfile, threading, time, uuid, os, io, html, json
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from . import writing, media, links, store as s
from .config import MAX_TEXT, MEDIA, TEMP, MAX_UPLOAD

LABELS={'link_text':'链接转文字','link_media':'视频提取','video':'视频转文字','audio':'音频转文字',
 'voice':'语音转文字','ocr':'图片转文字','doc':'文件转文字','caption':'图片配文','tts':'文字转语音',
 'md5':'视频 MD5 修改','join':'视频拼接','trim':'视频剪辑','watermark':'添加水印','audio_extract':'提取音频',
 'translate':'文本翻译','rewrite':'文案改写','keywords':'关键词提取','censor':'违禁词检测','summary':'内容摘要','compare':'文本比较'}
INPUTS={'ocr':media.IMAGE,'caption':media.IMAGE,'doc':media.DOC,
 'audio':media.AUDIO|media.VIDEO,'voice':media.AUDIO|media.VIDEO,'video':media.VIDEO,
 **{k:media.VIDEO for k in ('md5','trim','join','audio_extract','watermark')}}
CHARGE={'create','caption','tts','rewrite','translate','video','audio','voice','ocr','link_text','link_media'}
POOL=ThreadPoolExecutor(max_workers=3,thread_name_prefix='jobs')
SLOTS=threading.BoundedSemaphore(32)
DRAINING=threading.Event()
pdf_lock=threading.Lock()

def mimetype(name):
    return {'.srt':'application/x-subrip','.m4a':'audio/mp4','.wav':'audio/wav','.mp3':'audio/mpeg','.md':'text/plain','.ts':'video/mp2t'}.get(Path(name).suffix.lower()) or mimetypes.guess_type(name)[0] or 'application/octet-stream'

def file_info(c,who,key):
    r=s.one(c,'SELECT * FROM uploads WHERE uid=? AND id=?',who,key)
    s.need(r and s.media_path(r['path']).is_file(),'文件不存在或已过期，请重新选择。',404)
    return r

def store_file(c,who,path,name,hist=None):
    safe=Path(name).name[:180].replace('\r','').replace('\n','')
    ext=Path(safe).suffix.lower()
    s.need(ext in media.IMAGE|media.VIDEO|media.AUDIO|media.DOC,'文件格式暂不支持。')
    key=s.uid()
    dest=MEDIA/(key+ext)
    size=path.stat().st_size
    s.need(0<size<=MAX_UPLOAD,'文件为空或已超出 1 GB。')
    mime=mimetype(key+ext)
    path.replace(dest)
    c.execute('INSERT INTO uploads VALUES(?,?,?,?,?,?,?,?)',(key,who,safe,dest.name,mime,size,s.now(),hist))
    return dict(id=key,name=safe,size=size,mime=mime)

def submit(r,b):
    kind=b.get('task')
    who=r['id']
    s.need(isinstance(kind,str) and (kind in LABELS or kind=='create'),'请选择可用工具。')
    title=LABELS.get(kind,'')
    opts=b.get('options',{})
    text=s.string(b.get('text',''),MAX_TEXT)
    s.need(isinstance(opts,dict) and len(s.dump(opts))<=250000,'参数过长或格式不正确。')
    if kind=='create':
        key=b.get('key','')
        s.need(isinstance(key,str),'请选择表单。')
        writing.form_prompt(key,b.get('fields'),b.get('tone',''))
        title=writing.CATALOG[key]['title']
    if kind not in INPUTS and kind!='create':s.need(text,'请输入内容。')
    handles=b.get('uploads',[])
    s.need(isinstance(handles,list) and all(isinstance(x,str) for x in handles),'文件选择无效。')
    if kind in INPUTS:
        s.need(2<=len(handles)<=8 if kind=='join' else len(handles)==1,'请选择合适数量的文件。')
    else:s.need(not handles,'当前功能无需上传文件。')
    job=s.uid()
    s.need(SLOTS.acquire(blocking=False),'后台任务较多，请稍后重试。',429)
    try:
        with s.db(True) as c:
            s.need(not DRAINING.is_set(),'工作室正在关闭。请启动后再提交。',503)
            cfg=s.settings(c)
            cnt=s.one(c,"SELECT count(*) AS n FROM jobs WHERE uid=? AND state IN ('queued','running')",who)['n']
            s.need(cnt<6,'已有多个任务处理中，请稍后再试。',429)
            if kind in CHARGE and not s.profile(c,r)['unlimited']:
                s.need(s.used(c,who)<cfg['free_daily'],'最近 24 小时的创作额度已用完，请联系管理员。',402)
                c.execute('INSERT INTO usage(id,uid,created) VALUES(?,?,?)',(job,who,s.now()))
            paths=[]
            for handle in handles:
                row=file_info(c,who,handle)
                p=s.media_path(row['path'])
                s.need(p.suffix in INPUTS[kind],'所选文件类型不匹配。')
                paths.append(p)
            if kind=='censor':
                custom=opts.get('custom',[])
                s.need(isinstance(custom,list) and len(custom)<=350 and all(isinstance(v,str) and len(v)<=32 for v in custom),'自定义词表上限为 350 个词，每词最多 32 个字符。')
                opts['custom']=list(cfg['words'])+custom
            c.execute("INSERT INTO jobs(id,uid,task,title,state,note,created,updated) VALUES(?,?,?,?,'queued','已排队',?,?)",
                      (job,who,kind,title,s.now(),s.now()))
        POOL.submit(work,job,who,kind,title,paths,text,opts,b)
        return {'id':job}
    except BaseException:
        SLOTS.release();raise

def perform(kind,paths,text,opts,b,folder,progress):
    if kind=='create':
        return {'text':writing.generate(b['key'],b['fields'],b.get('tone','')),'ai':True}
    if kind in ('link_text','link_media'):return links.import_link(text,kind,folder,progress,terms=opts.get('terms',''))
    if kind in ('video','audio','voice'):return media.asr(paths[0],folder,progress,terms=opts.get('terms',''))
    if kind in ('ocr','caption'):return media.picture(paths[0],kind,opts,folder)
    if kind=='doc':
        with pdf_lock:return media.document(paths[0],folder,progress)
    if kind in ('join','trim','watermark','audio_extract','md5'):return media.edit(paths,kind,opts,folder,progress)
    if kind=='tts':return media.tts(text,opts,folder,progress)
    return writing.transform(kind,text,opts,progress)

class Cancelled(Exception):pass

def work(job,who,kind,title,paths,text,opts,b):
    def progress(pct,note):
        with s.db(True) as c:
            change=c.execute("UPDATE jobs SET state='running',pct=?,note=?,updated=? WHERE id=? AND state IN ('queued','running')",
                             (pct,note,s.now(),job))
            if not change.rowcount:raise Cancelled()
    try:
        progress(5,'本机模型处理中' if kind in ('create','caption','rewrite','translate') else '正在处理')
        with tempfile.TemporaryDirectory(dir=TEMP,prefix='task-',ignore_cleanup_errors=True) as tmp:
            folder=Path(tmp)
            result=perform(kind,paths,text,opts,b,folder,progress)
            progress(96,'保存结果')
            content=result.pop('text')
            outputs=result.pop('outputs',[])
            s.need(content.strip() and len(content)<=MAX_TEXT,'没有产生可保存的内容，或内容超过 20 万字。')
            key=s.uid()
            # Keep enough of the creation request for a useful second edit.
            req={k:b[k] for k in ('key','fields','tone') if k in b} if kind=='create' else {}
            if kind in ('caption','rewrite','translate'):result['ai']=True
            with s.db(True) as c:
                if not s.one(c,"SELECT 1 FROM jobs WHERE id=? AND state='running'",job):raise Cancelled()
                c.execute('INSERT INTO history VALUES(?,?,?,?,?,?,?,?,?,0)',(key,who,kind,title,content,s.dump(result),s.dump(req),s.now(),s.now()))
                for path in outputs:
                    if path.parent!=folder:raise ValueError('输出位置错误。')
                    store_file(c,who,path,path.name,key)
                c.execute("UPDATE jobs SET state='done',note='已完成',pct=100,updated=?,history=? WHERE id=?",(s.now(),key,job))
                c.execute('UPDATE usage SET finished=1 WHERE id=?',(job,))
    except Cancelled:pass
    except Exception as exc:
        msg=str(exc) if isinstance(exc,ValueError) and re_safe(str(exc)) else '处理没有完成。请确认文件、输入和本机运行环境后重试。'
        with s.db(True) as c:
            c.execute("UPDATE jobs SET state='error',note=?,updated=? WHERE id=? AND state NOT IN ('cancelled','done')",
                      (msg[:250],s.now(),job))
            s.audit(c,'任务失败 '+kind+' '+type(exc).__name__,job)
    finally:
        try:
            with s.db(True) as c:c.execute('DELETE FROM usage WHERE id=? AND finished=0',(job,))
        finally:SLOTS.release()

def re_safe(message):
    return bool(message) and any('\u3400'<=x<='\u9fff' for x in message) and not any(w in message for w in ('\\','://','<html'))

def save(c,who,b):
    ident=b.get('id')
    text=s.string(b.get('text'),MAX_TEXT,True)
    title=s.string(b.get('title',''),90) or '文案草稿'
    if ident:
        item=s.history_detail(c,who,ident)
        details=item['details']
        if text!=item['content']:
            for k in ('matches','terms','diff'):details.pop(k,None)
        c.execute('UPDATE history SET title=?,content=?,details=?,updated=? WHERE uid=? AND id=?',
                  (title,text,s.dump(details),s.now(),who,ident))
    else:
        ident=s.uid()
        c.execute('INSERT INTO history VALUES(?,?,?,?,?,?,?,?,?,0)',(ident,who,'note',title,text,'{}','{}',s.now(),s.now()))
    return s.history_detail(c,who,ident)

def export(item,fmt):
    out=io.BytesIO()
    text=item['content']
    if fmt=='txt':return text.encode('utf-8-sig')
    if fmt=='docx':
        from docx import Document
        from docx.shared import Pt
        from docx.oxml.ns import qn
        document=Document()
        n=document.styles['Normal']
        n.font.name='Microsoft YaHei';n.font.size=Pt(11)
        n.element.rPr.rFonts.set(qn('w:eastAsia'),'微软雅黑')
        document.add_heading(item['title'],0)
        for line in text.splitlines():document.add_paragraph(line)
        document.save(out)
    elif fmt=='pdf':
        from reportlab.pdfbase import pdfmetrics
        from reportlab.pdfbase.ttfonts import TTFont
        from reportlab.lib.styles import ParagraphStyle
        from reportlab.platypus import Paragraph,SimpleDocTemplate,Spacer
        with pdf_lock:
            if 'Wenan' not in pdfmetrics.getRegisteredFontNames():
                pdfmetrics.registerFont(TTFont('Wenan',str(media.FONT),subfontIndex=0))
            doc=SimpleDocTemplate(out,title=item['title'],rightMargin=47,leftMargin=47,topMargin=50,bottomMargin=45)
            style=ParagraphStyle('text',fontName='Wenan',fontSize=11.5,leading=20,wordWrap='CJK',spaceAfter=6)
            title=ParagraphStyle('head',parent=style,fontSize=19,leading=28,spaceAfter=14)
            body=[Paragraph(html.escape(item['title']),title)]
            for line in text.splitlines():
                body.append(Paragraph(html.escape(line),style) if line.strip() else Spacer(1,10))
            doc.build(body)
    else:raise ValueError('不支持这个导出格式。')
    return out.getvalue()
