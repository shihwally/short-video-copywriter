"""Managed local multimodal model. No remote model fallback."""
from __future__ import annotations
import base64, io, json, os, secrets, subprocess, threading, time
from pathlib import Path
from urllib.request import Request, build_opener, ProxyHandler
from .config import DATA, RUNTIME, MODEL_PORT, MODEL_URL, initialize

class Model:
    def __init__(self):
        self.proc = None
        self.guard = threading.RLock()
        self.serial = threading.Lock()
        self.http = build_opener(ProxyHandler({}))
        self.key = secrets.token_urlsafe(32)
        self.env_key = os.getenv('WENAN_EXISTING_MODEL_KEY','')
        self.external = bool(self.env_key)
        if self.external:
            self.key = self.env_key

    def request(self,path,body=None,timeout=3):
        req=Request(MODEL_URL+path,
            data=json.dumps(body,ensure_ascii=False).encode() if body else None,
            headers={'Content-Type':'application/json','Authorization':'Bearer '+self.key})
        with self.http.open(req,timeout=timeout) as r:
            return json.load(r)

    def ready(self):
        try:
            return 'data' in self.request('/v1/models',timeout=1)
        except Exception:
            return False

    def start(self):
        with self.guard:
            if self.external:
                if not self.ready(): raise ValueError('本机推理服务未就绪，请在电脑端检查。')
                return
            if self.proc and self.proc.poll() is None and self.ready():return
            initialize()
            exe=RUNTIME/'llama/llama-server.exe'
            llm=RUNTIME/'qwen/text.gguf'
            proj=RUNTIME/'qwen/vision.gguf'
            if not all(p.is_file() for p in [exe,llm,proj]):raise ValueError('本机缺少语言或视觉模型，请先安装运行包。')
            if not self.proc or self.proc.poll() is not None:
                keyfile=DATA/'model.key'
                keyfile.write_text(self.key+'\n',encoding='ascii')
                args=[str(exe),'-m',str(llm),'--mmproj',str(proj),'--alias','wenan',
                      '--host','127.0.0.1','--port',str(MODEL_PORT),'--api-key-file',str(keyfile),
                      '--offline','--no-webui','-c',os.environ.get('WENAN_CONTEXT','16384'),
                      '-ngl',os.environ.get('WENAN_GPU','auto'),'-np','1','-t','6','--no-warmup','--log-disable']
                with open(DATA/'model-start.log','ab') as out:
                    self.proc=subprocess.Popen(args,stdin=subprocess.DEVNULL,stdout=out,stderr=out,
                        creationflags=getattr(subprocess,'CREATE_NO_WINDOW',0),cwd=exe.parent)
            for _ in range(240):
                if self.proc.poll() is not None:
                    raise ValueError('本地模型进程退出，请检查运行包、端口或可用内存。')
                if self.ready():return
                time.sleep(.5)
            self.stop()
            raise ValueError('本地模型启动超时，请检查电脑可用内存。')

    def stop(self):
        with self.guard:
            if self.proc and self.proc.poll() is None:
                self.proc.terminate()
                try:self.proc.wait(timeout=8)
                except subprocess.TimeoutExpired:
                    self.proc.kill()
                    self.proc.wait(timeout=5)
            self.proc=None
            keyfile=DATA/'model.key'
            if not self.external and keyfile.exists() and keyfile.read_text('ascii').strip()==self.key:
                keyfile.unlink(missing_ok=True)

    def chat(self,system,prompt,max_tokens=1300,image:Path|None=None,temperature=.55):
        if len(system)+len(prompt)>12500:raise ValueError('单次输入过长，请分段处理。')
        with self.serial:
            self.start()
            content=prompt
            if image:
                from PIL import Image, ImageOps
                with Image.open(image) as im:
                    if im.width*im.height>42000000:raise ValueError('图片分辨率过高，请压缩后重试。')
                    im=ImageOps.exif_transpose(im).convert('RGB')
                    im.thumbnail((1400,1400))
                    buf=io.BytesIO()
                    im.save(buf,'JPEG',quality=91)
                pic=base64.b64encode(buf.getvalue()).decode('ascii')
                content=[{'type':'image_url','image_url':{'url':'data:image/jpeg;base64,'+pic}},
                         {'type':'text','text':prompt}]
            payload={'model':'wenan','messages':[{'role':'system','content':system},
                 {'role':'user','content':content}],'temperature':temperature,'max_tokens':max_tokens,
                 'top_p':.92,'repeat_penalty':1.12,'repeat_last_n':512,'stream':False}
            try:
                raw=self.request('/v1/chat/completions',payload,timeout=480)
                answer=raw['choices'][0]['message']['content'].split('</think>')[-1].strip()
            except Exception as e:
                raise ValueError('本地推理未完成，请缩短内容或稍后重试。') from e
            if raw['choices'][0].get('finish_reason')=='length' or not answer:
                raise ValueError('生成的内容过长或不完整，请缩小范围或分段生成。')
            return answer

model=Model()
