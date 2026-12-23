"""Build phone metadata from the exact shared form catalog. No account or signing data."""
from pathlib import Path
import hashlib, json, os, sys, zipfile, shutil
ROOT=Path(__file__).resolve().parents[1]
sys.path[:0]=[str(ROOT),str(ROOT/'.deps')]
from backend import writing, jobs, media
STAGE=Path(os.environ.get('WENAN_MOBILE',ROOT/'.qa/mobile2'))
ASSETS=ROOT/'android/app/src/main/assets'
MODELS={'translate/madlad.gguf':ROOT/'runtime/translate/madlad.gguf',
        'write/text.gguf':STAGE/'Qwen3VL-2B-Instruct-Q4_K_M.gguf',
        'vision/vision.gguf':STAGE/'mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf'}
EXPECTED={'translate/madlad.gguf':'fa4f14073b53bdadfa843cd986dc7e778cff2d65298fdb83b1fb5c6dcd0085d6',
'write/text.gguf':'089d75c52f4b7ffc56ba998ffc50aae89fcafc755f9e7208aacca281dca6c2ae',
'vision/vision.gguf':'f9a68fabba69c3b81e153367b2c7521030b0fa8bb0de400c9599c8e6725f9c82'}
ASR=STAGE/'sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17'
for item in ['model.int8.onnx','tokens.txt','LICENSE']: MODELS['asr/'+item]=ASR/item
VOICE=ROOT/'runtime/voice'
for f in sorted(VOICE.rglob('*')):
    if f.is_file() and f.suffix.lower() not in {'.dll','.exe'}:
        MODELS['voice/'+f.relative_to(VOICE).as_posix()]=f
def sha(p):
    with p.open('rb') as fi:return hashlib.file_digest(fi,'sha256').hexdigest()
def put(path,data):
    text=json.dumps(data,ensure_ascii=False,separators=(',',':'))
    if not path.is_file() or path.read_text('utf8')!=text:
        path.parent.mkdir(exist_ok=True,parents=True)
        path.write_text(text,'utf8')
def prepare():
    lexicon=VOICE/'lexicon-zh.txt'
    codepath=ROOT/'backend'/'term_codes.json'
    if lexicon.exists():
        phonemes={};table={}
        for line in lexicon.read_text('utf-8-sig').splitlines():
            t=line.split()
            if len(t)<2 or len(t[0])!=1 or not '\u4e00'<=t[0]<='\u9fff':continue
            sounds=tuple(i for i in t[1:] if not i.isdigit())
            if sounds:table.setdefault(t[0],phonemes.setdefault(sounds,len(phonemes)+1))
        if len(table)<5000:raise ValueError('Missing Chinese lexicon')
        put(codepath,table)
    put(ASSETS/'term_codes.json',json.loads(codepath.read_text('utf8')))
    put(ASSETS/'mobile_rules.json',dict(base=writing.BASE,system=writing.SYSTEM,tasks=writing.TASKS,
        risk=writing.RISK,stop=sorted(writing.STOP),reports=sorted(writing.REPORTS),work=sorted(writing.WORK_REPORTS),recovery=writing.RECOVERY,careful=sorted(writing.CAREFUL),
        facts=writing.FACTS.pattern,labels=jobs.LABELS,extensions={k:sorted(v) for k,v in jobs.INPUTS.items()},
        video=sorted(media.VIDEO),audio=sorted(media.AUDIO),image=sorted(media.IMAGE),doc=sorted(media.DOC)))
    manifest={}
    existing=ASSETS/'mobile_models.json'
    if existing.is_file() and not all(f.exists() for f in MODELS.values()):
        return json.loads(existing.read_text('utf8'))
    assert 'voice/model.int8.onnx' in MODELS and 'voice/voices.bin' in MODELS
    for name,p in MODELS.items():
        digest=sha(p)
        if name in EXPECTED and EXPECTED[name]!=digest: raise ValueError(f'Unexpected SHA-256 for {name}')
        manifest[name]=[p.stat().st_size,digest]
    for key in ['text','vision']:
        p=ROOT/f'runtime/qwen/{key}.gguf'
        if p.exists(): manifest['plus/'+p.name]=[p.stat().st_size,sha(p)]
    put(existing,manifest)
    print(len(manifest),'files,',sum(v[0] for k,v in manifest.items() if not k.startswith('plus/')),'bundled bytes')
    return manifest
def sources():
    manifest=json.loads((ASSETS/'mobile_models.json').read_text('utf8'))
    for k,(size,digest) in manifest.items():
        if k.startswith('plus/') or k=='translate/madlad.gguf':continue
        p=STAGE/'restored'/k
        if not p.is_file():p=MODELS.get(k,p)
        if not p.is_file() or p.stat().st_size!=size or sha(p)!=digest:raise ValueError('Incorrect model '+k)
        yield k,p
def restore(apk):
    manifest=json.loads((ASSETS/'mobile_models.json').read_text('utf8'))
    with zipfile.ZipFile(apk) as z:
        for k,(size,digest) in manifest.items():
            if k.startswith('plus/') or k=='translate/madlad.gguf':continue
            info=z.getinfo('assets/offline/'+k)
            if info.file_size!=size:raise ValueError(k)
            path=STAGE/'restored'/k
            path.parent.mkdir(parents=True,exist_ok=True)
            tmp=path.with_suffix('.partial')
            with z.open(info) as inf,tmp.open('wb') as out:shutil.copyfileobj(inf,out,1048576)
            if sha(tmp)!=digest:raise ValueError(k)
            tmp.replace(path)
if __name__=='__main__':
    if len(sys.argv)>1:restore(Path(sys.argv[1]))
    else:prepare()
