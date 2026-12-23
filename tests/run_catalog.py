"""Submit each of the 152 independent form prompts to the real local model."""
import time,json,os,sys,hashlib
from pathlib import Path
import argparse
from backend import writing
from backend.model import model
from backend.config import ROOT,initialize
EXTRA={'年龄':'31','身高（CM）':'168','当前体重（KG）':'67','目标体重（KG）':'64','客服类型':'书店客服','叙述人称':'第三人称',
       '专业':'数学','产品功效':'便于携带，晴雨两用','产品特点':'轻便，可放进小包','活动周期':'一天','回复角色':'店长','回复内容关键词':'已确认场地，展板周四到','餐厅特点':'菜品丰富，排队较久',
       '周期时间':'两天','内容描述/关键词':'感谢一起筹备的伙伴','周期':'两天','关键词':'江边，老街','内容描述':'初次徒步需准备哪些东西',
       '内容关键词':'背包，雨衣','内容要求':'列三件适合短途徒步的物品','产品描述/关键词':'实木桌椅，定制尺寸','组数':'2','生成数量':'3','学习周期(天)':'3'}
def sample(f):
    d={}
    for field in f['fields']:
        n=field['name']
        d[n]=field.get('example') or EXTRA.get(n) or (field['options'][0] if field['type']=='choice' else '120')
    if f['key']=='agreement':d['分类']='租赁合同'
    if f['key']=='translate':d['语言']='中文'
    return d
if __name__=='__main__':
    ap=argparse.ArgumentParser()
    ap.add_argument('--only',default='')
    ap.add_argument('--brief',action='store_true')
    opts=ap.parse_args()
    initialize()
    out=ROOT/'.qa/generated'
    out.mkdir(exist_ok=True,parents=True)
    t=time.monotonic()
    records=[]
    try:
        for f in writing.FORMS:
            k=f['key']
            if opts.only and k not in opts.only.split(','):continue
            values=sample(f)
            p=out/(k+'.json')
            ts=time.monotonic()
            error=''
            try:
                response=writing.generate(k,values,'本次只写精简示例，不超过180字。' if opts.brief else '')
                if len(response)<2 or '<think>' in response:raise ValueError('No usable output')
            except Exception as e:
                response='';error=type(e).__name__+':'+str(e)
                if not records:raise
            info=dict(key=k,number=f['number'],title=f['title'],seconds=round(time.monotonic()-ts,2),
                      length=len(response),error=error,sha256=hashlib.sha256(response.encode()).hexdigest())
            records.append(info)
            p.write_text(json.dumps(dict(**info,fields=values,text=response),ensure_ascii=False,indent=2),'utf8')
            print(f['number'],k,info['length'],info['seconds'],error,flush=True)
    finally:
        model.stop()
        print('seconds',time.monotonic()-t,flush=True)
        (out/'results.json').write_text(json.dumps(records,ensure_ascii=False,indent=2),'utf8')
