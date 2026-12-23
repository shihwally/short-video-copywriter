"""Exercise quality/quantity constraints against a real local model using synthetic material."""
import sys,json,time,re
from backend import writing
from backend.config import DATA,initialize
from backend.model import model
from run_catalog import sample
if '.qa' not in DATA.parts:raise RuntimeError('Use isolated test data.')
initialize()
cases={}
def form(key,**changes):return writing.generate(key,{**sample(writing.CATALOG[key]),**changes})
news='车站旁开了一家书店。书店每周六举办读书会。读书会不用买票。参加者可以带一本旧书和别人交换。'
def rewrite(mode,source=news):return writing.transform('rewrite',source,{'mode':mode,'style':'口语化'})['text']
cases['basic']=(lambda:rewrite('basic'),lambda s:'书店' in s and '周六' in s and '排队' not in s)
cases['advanced']=(lambda:rewrite('advanced'),lambda s:'书店' in s and '周六' in s and not any(x in s for x in ['排队','连锁','强制','图书馆']))
cases['numbers']=(lambda:rewrite('advanced','10月16日上午9点，林老师会在松山路23号和大家见面。现场只收15份报名表，报名免费。'),lambda s:sorted(re.findall(r'\d+',s))==['10','15','16','23','9'] and '免费' in s)
cases['title10']=(lambda:form('wananchi_title',标题风格='纪录片旁白',生成数量='10'),lambda s:len(set(re.sub(r'^\d+\. ','',x) for x in s.splitlines()))==10)
cases['title1']=(lambda:form('wananchi_title',生成数量='1'),lambda s:len(s.splitlines())==1)
cases['name30']=(lambda:form('give_name',字数='3',组数='30'),lambda s:len(set(re.findall(r'(?m)^\d+\. (林[\u3400-\u9fff]{2})',s)))==30)
cases['name1']=(lambda:form('give_name',字数='2',组数='1'),lambda s:len(s.splitlines())==1 and '林' in s)
cases['long']=(lambda:form('sequel_ai',续写字数='2500'),lambda s:1800<=len(s)<=3200)
cases['short']=(lambda:form('sequel_ai',续写字数='100'),lambda s:50<=len(s)<=170)
try:
    failed=[]
    report=[]
    for k,(run,verify) in cases.items():
        if sys.argv[1:] and k not in sys.argv[1:]:continue
        t=time.monotonic()
        try:
            ans=run();(DATA/(k+'.txt')).write_text(ans,'utf8')
            valid=verify(ans)
        except Exception as e:
            valid=False;ans='';print(k,type(e),str(e),flush=True)
        if not valid:failed.append(k)
        report.append(dict(name=k,ok=valid,chars=len(ans),seconds=round(time.monotonic()-t,2)))
        print(report[-1],ans[:100],flush=True)
        (DATA/'results.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),'utf8')
    if failed:raise SystemExit('failed '+str(failed))
finally:model.stop()
