"""Opt-in public test samples for link import and legacy .doc import. No personal data or accounts."""
import json,os,tempfile,sys,time,urllib.request
from pathlib import Path
from backend import media,links
from backend.config import ROOT
base=ROOT/'.qa/public-test'
base.mkdir(parents=True,exist_ok=True)
cases=[
 ('mp4','https://developer.mozilla.org/shared-assets/videos/flower.mp4','link_media'),
 ('audio','https://raw.githubusercontent.com/ggml-org/whisper.cpp/master/samples/jfk.wav','link_text'),
 ('doc','https://raw.githubusercontent.com/apache/poi/trunk/test-data/document/simple.doc','document')]
report={}
for k,url,op in cases:
    folder=base/k;folder.mkdir(exist_ok=True)
    print('Testing',k,flush=True)
    try:
        if op=='document':
            with urllib.request.urlopen(url,timeout=20) as r:data=r.read(500000)
            assert data[:4]==b'\xd0\xcf\x11\xe0'
            path=folder/'test.doc'
            path.write_bytes(data)
            info=media.document(path,folder,lambda *args:None)
            assert info['text']=='This is a simple file created with Word 97-SR2.',len(info['text'])
            result={'chars':len(info['text'])}
        else:
            info=links.import_link('分享给好友 '+url+'。',op,folder,lambda *args:None)
            if k=='audio':
                assert any(x in info['text'].lower() for x in ('country','fellow','american')),len(info['text'])
                assert info['outputs'][0].suffix=='.srt'
                result={'chars':len(info['text']),'seconds':info['duration']}
            else:
                stream,secs=media.probe(info['outputs'][0]);assert any(x['codec_type']=='video' for x in stream)
                result={'seconds':secs,'bytes':info['outputs'][0].stat().st_size}
        print('PASS',k,result,flush=True);report[k]={'url':url,'result':result}
    except Exception as e:
        print('FAIL',k,repr(e),flush=True);report[k]={'url':url,'error':str(e)}
(base/'results.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),'utf-8')
if any('error' in v for v in report.values()):sys.exit(1)
