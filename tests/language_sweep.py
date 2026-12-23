"""Run every translation target through a real isolated workstation. Semantic review stays separate."""
import json, os, re, ssl, sys, time
from pathlib import Path
import httpx
from backend.config import DATA, PORT, TLS_PORT, ROOT

def targets():
    js=(ROOT/'web/pages.js').read_text('utf8')
    names=re.search(r"const langs='([^']+)'",js).group(1).split()[1:]
    assert len(names)==len(set(names))==55
    return names

def example(name,second=False):
    en=name=='英语'
    if second:
        return dict(source='英语' if name in ('简体中文','繁体中文','粤语','文言文') else '简体中文',target=name,
                    text='The train leaves at 09:25. Please bring your ticket.' if name in ('简体中文','繁体中文','粤语','文言文') else '火车在 09:25 出发。请带上车票。')
    return dict(source='简体中文' if en else '英语',target=name,
                text='早上好，桌上有 3 本书。' if en else 'Good morning. There are 3 books on the table.')

def main():
    assert DATA.resolve().is_relative_to((ROOT/'.qa').resolve())
    second='--train' in sys.argv
    subset=[a for a in sys.argv[1:] if a!='--train']
    folder=DATA/('translations-train' if second else 'translations')
    folder.mkdir(parents=True,exist_ok=True)
    tls=ssl.create_default_context(cafile=str(DATA/'workstation.crt'))
    with httpx.Client(base_url=f'http://127.0.0.1:{PORT}/api/admin/',timeout=10,trust_env=False) as panel:
        auth={'Authorization':'Bearer '+(DATA/'panel.key').read_text('ascii').strip()}
        pair=panel.post('pair',json={'owner':False,'address':f'https://127.0.0.1:{TLS_PORT}'},headers=auth).raise_for_status().json()['data']
    with httpx.Client(base_url=f'https://127.0.0.1:{TLS_PORT}/api/',verify=tls,trust_env=False,timeout=30) as api:
        def post(op,**body):return api.post(op,json=body).raise_for_status().json()
        who=post('pair',code=pair['code'])
        assert who['user']['unlimited'] and not who['user']['is_owner']
        api.headers['Authorization']='Bearer '+who['token']
        failures=[]
        for num,name in enumerate(targets(),1):
            if subset and name not in subset:continue
            sample=example(name,second)
            start=time.monotonic()
            try:
                job=post('submit',task='translate',text=sample['text'],uploads=[],
                         options={'source':sample['source'],'target':name})['id']
                while time.monotonic()-start<240:
                    state=post('job',id=job)
                    if state['state']=='done':
                        r=post('detail',id=state['history'])
                        assert r['kind']=='translate'
                        sample['body']=r['content'].strip()
                        sample['model']=r['details'].get('model')
                        sample['note']=r['details'].get('note')
                        assert sample['model'] and sample['note']
                        assert sample['body'] and sample['body']!=sample['text'] and '<think>' not in sample['body']
                        break
                    if state['state'] in ('cancelled','error'):raise ValueError(state['note'])
                    time.sleep(.22)
                else:raise TimeoutError(name)
            except Exception as e:
                failures.append(name)
                sample['error']=str(e)[:100] or type(e).__name__
            sample['elapsed']=round(time.monotonic()-start,2)
            (folder/f'{num:02d}.json').write_text(json.dumps(sample,ensure_ascii=False),'utf8')
            print(num,name,sample.get('error','OK'),flush=True)
        assert not failures,failures

if __name__=='__main__':main()
