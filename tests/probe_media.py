from backend import media as m
from backend.config import ROOT
from pathlib import Path
import os, time, traceback, struct
from PIL import Image,ImageDraw,ImageFont
from docx import Document
from reportlab.pdfgen import canvas
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.cidfonts import UnicodeCIDFont
failures=[]
base=ROOT/'.qa'/'mediatest'
base.mkdir(parents=True,exist_ok=True)
text='春天来了，河边的柳树发芽了。今天我们一起去公园散步。'
(base/'sample.txt').write_text(text,encoding='utf8')
doc=Document();doc.add_paragraph(text);doc.add_table(1,1).cell(0,0).text='云朵';doc.save(base/'sample.docx')
pdfmetrics.registerFont(UnicodeCIDFont('STSong-Light'))
pdf=canvas.Canvas(str(base/'sample.pdf'))
pdf.setFont('STSong-Light',20);pdf.drawString(40,700,text);pdf.save()
im=Image.new('RGB',(920,310),'white')
pen=ImageDraw.Draw(im)
pen.text((50,45),'把喜欢的日子写下来',font=ImageFont.truetype('C:/Windows/Fonts/msyh.ttc',62),fill='#191919')
pen.text((50,147),'今天我们一起去公园散步。',font=ImageFont.truetype('C:/Windows/Fonts/msyh.ttc',52),fill='#191919')
im.save(base/'sample.png')
im.save(base/'scanned.pdf')
def check(name,func):
    work=base/name;work.mkdir(exist_ok=True)
    t=time.monotonic()
    try:
        info=func(work)
        if name in ('ocr','test-scanned.pdf'):assert info['text'].replace('\n','')=='把喜欢的日子写下来今天我们一起去公园散步。',info['text']
        if name in ('audio','video'):assert '柳树发芽了' in info['text'] and '公园散步' in info['text'],info['text']
        if name in ('test-sample.txt','test-sample.docx','test-sample.pdf'):assert text in info['text']
        print('PASS',name,round(time.monotonic()-t,2),repr(info['text'][:180]),[(f.name,f.stat().st_size) for f in info.get('outputs',[])],flush=True)
        return info
    except Exception as e:
        failures.append(name)
        print('FAIL',name,repr(e),flush=True);traceback.print_exc()
def nop(*a):pass
for name in ('sample.txt','sample.docx','sample.pdf','scanned.pdf'):
    check('test-'+name,lambda w:m.document(base/name,w,nop))
check('ocr',lambda w:m.picture(base/'sample.png','ocr',{},w))
r=check('tts',lambda w:m.tts(text,{'voice':1},w,nop))
check('tts-m',lambda w:m.tts(text,{'voice':3},w,nop))
if r:
    voice=r['outputs'][0]
    check('audio',lambda w:m.asr(voice,w,nop))
    movie=base/'sample.mp4'
    m.ff(['-f','lavfi','-i','testsrc2=size=640x360:rate=24',*m.src(voice),'-shortest','-c:v','libx264','-c:a','aac',movie])
    check('video',lambda w:m.asr(movie,w,nop))
    for kind in ('audio_extract','trim','md5','join','watermark'):
        check(kind,lambda w:m.edit([movie,movie],kind,{'mark':'短视频文案','from':.1,'to':2},w,nop))
assert not failures,failures
