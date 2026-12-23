"""One public post per request. Transfers stay within the existing public-network and media limits."""
from __future__ import annotations
import http.client
import shutil
import tempfile
import time
from pathlib import Path
from urllib.parse import urlsplit
from . import links, media
from .config import MAX_UPLOAD
from .public_media import wenan_sources as sources

_ERRORS = (ValueError, OSError, http.client.HTTPException)


def check_file(path, duration=0, audio=False, audio_only=False):
    if not 0 < path.stat().st_size <= MAX_UPLOAD:
        raise ValueError('素材超过 1 GB。')
    streams, seconds = media.probe(path)
    has_audio = any(s.get('codec_type') == 'audio' for s in streams)
    if (audio or audio_only) and not has_audio:
        raise ValueError('没有可用的音轨。')
    if duration and abs(seconds-duration) > max(2.5, duration*.025):
        raise ValueError('平台只返回了部分视频。')
    if not audio_only:
        if not any(s.get('codec_type') == 'video' and s.get('width') and s.get('height') for s in streams):
            raise ValueError('未取得视频画面。')
        media.ff(['-xerror', *media.src(path), '-map','0:v:0','-frames:v','1','-f','null','-'])
    return seconds


class Transfer:
    def __init__(self, work, progress, origin):
        self.work = work
        self.progress = progress
        self.tried = set()
        self.received = 0
        self.start = time.monotonic()
        self.origin = 'https://www.bilibili.com/' if links.platform.match(origin, links.SITES) == '哔哩哔哩' else origin
        self.reason = ''

    def budget(self):
        if time.monotonic()-self.start > 1800:
            raise ValueError('下载超时。')
        left = min(self.left, 2*MAX_UPLOAD-self.received)
        if left <= 0:
            raise ValueError('超过 1 GB 处理上限。')
        return left

    def read(self, url, slot, resource='track'):
        _, path, _ = links.get(url, self.tmp, slot, self.budget(), document=False, resource=resource,
                               referer=self.origin, progress=self.progress if resource=='track' else None)
        if not path:
            raise ValueError('没有取得文件。')
        size = path.stat().st_size
        self.left -= size
        self.received += size
        return path

    def manifest(self, url):
        self.budget()
        base, _, data = links.get(url,self.tmp,document=False,resource='playlist',referer=self.origin)
        return sources.playlist(base, data)

    def stream(self, manifest, name):
        parts = manifest.get('segments')
        if not parts:
            raise ValueError('播放列表没有完整的点播分段。')
        dst = self.tmp/(name+'.part')
        tick = 0
        with dst.open('wb') as output:
            for i, url in enumerate(parts,1):
                if i==len(parts) or time.monotonic()>=tick:
                    self.progress(15+int(56*i/len(parts)), f'正在下载第 {i} / {len(parts)} 段')
                    tick = time.monotonic()+.5
                p = self.read(url, 80, 'chunk')
                with p.open('rb') as fragment:
                    shutil.copyfileobj(fragment, output, 256*1024)
                p.unlink()
        return dst

    def mux(self, video, audio=None):
        self.progress(80, '正在合并声音和画面' if audio else '正在封装视频')
        dst=self.tmp/'result.mp4'
        media.ff([*media.src(video), *(media.src(audio) if audio else []),
                  '-map','0:v:0','-map','1:a:0' if audio else '0:a:0?', '-c:v','copy','-c:a','aac',
                  '-b:a','160k','-movflags','+faststart',dst])
        return dst

    def fetch(self, plan, expected, text):
        self.left = MAX_UPLOAD
        kind, url = plan['kind'], plan['url']
        audio = None
        if kind == 'pair':
            self.progress(14, '正在读取独立音轨')
            audio = self.read(plan['audio'], 1)
            media.probe(audio)
            path = self.mux(self.read(url, 2), audio)
        elif kind == 'hls':
            playlist = self.manifest(url)
            external = ''
            for _ in range(2):
                if not playlist.get('next'):
                    break
                external = playlist.get('audio') or external
                playlist = self.manifest(playlist['next'])
            expected = max(expected, playlist.get('duration', 0))
            picture = self.stream(playlist,'picture')
            if external:
                track = self.manifest(external)
                if track.get('next'):
                    track = self.manifest(track['next'])
                audio = self.stream(track, 'sound')
            path = self.mux(picture, audio)
        elif kind in ('audio','full'):
            path = self.read(url,0)
        else:
            raise ValueError('没有可用的下载格式。')
        self.progress(88,'校验音视频')
        check_file(path,expected,bool(audio) or text, audio_only=kind=='audio')
        name = '分享音频' if kind=='audio' else '分享视频'
        suffix = path.suffix if path.suffix in ('.mp4','.webm','.mov','.m4a','.mp3','.mkv','.aac','.ogg') else '.mp4'
        if kind=='audio' and suffix=='.mp4':
            suffix='.m4a'
        return path.replace(self.work/(name+suffix))

    def first(self, data, text):
        for p in sources.choices(data, text, MAX_UPLOAD):
            key = (p['kind'],p['url'],p['audio'])
            if key in self.tried:
                continue
            self.tried.add(key)
            try:
                with tempfile.TemporaryDirectory(dir=self.work,ignore_cleanup_errors=True) as folder:
                    self.tmp=Path(folder)
                    return self.fetch(p,sources.num(data.get('duration')),text)
            except sources.Restricted:
                raise
            except _ERRORS as e:
                if isinstance(e,ValueError) and any(x in str(e) for x in ('1 GB','超过','部分视频','超时','两小时')):
                    self.reason = str(e)
        return None


def gallery(addresses, work, progress, origin):
    from PIL import Image
    result = []
    left = MAX_UPLOAD
    for i,u in enumerate(addresses[:12]):
        progress(20+int(55*i/max(1,len(addresses))),f'正在读取图集 {i+1} / {len(addresses)}')
        try:
            _,p,_=links.get(u,work,100+i,left,document=False,referer=origin)
            if not p or p.suffix not in ('.jpg','.png','.webp','.gif'):
                continue
            with Image.open(p) as img:
                if img.width*img.height > 42000000:
                    continue
                img.verify()
            result.append(p)
            left-=p.stat().st_size
        except _ERRORS:
            continue
    return result


def process(content,url,label,kind,work,progress,terms='',initial=None):
    from .captions import terms_from_tags
    reading=kind=='link_text'
    page=sources.empty()
    meta=sources.empty()
    video=None
    images=[]
    root=url
    base=url
    doc=''
    headline=description=''
    if not initial and not urlsplit(url).path.lower().endswith('.m3u8'):
        try:
            initial=links.get(url,work,progress=progress)
        except _ERRORS as e:
            if isinstance(e,ValueError) and any(k in str(e) for k in ('超过','内网','公开链接','证书')):
                raise
    if initial:
        base, video, doc = initial
        if links.platform.match(base,links.SITES):
            label=links.platform.match(base,links.SITES)
            root=base
        if video:
            check_file(video,audio=reading)
        elif doc and not doc.lstrip().startswith('#EXTM3U'):
            progress(10, '正在读取'+(label or '视频')+'作品信息')
            page=sources.page_data(label,base,doc)
            title,desc,media_urls,_=links.parse_page(base,doc)
            headline=page.get('title') or title
            description=page.get('description') or desc
            if label not in ('YouTube','小红书') and not page.get('formats'):
                for candidate in media_urls:
                    if candidate != url and urlsplit(candidate).path.lower().endswith(('.mp4','.m4v','.webm','.m3u8','.mov')):
                        sources.offer(page,candidate)
    is_playlist=urlsplit(url).path.lower().endswith('.m3u8') or doc.lstrip().startswith('#EXTM3U')
    if is_playlist:
        page['formats']=[dict(protocol='m3u8_native',url=base,ext='mp4')]
    task=Transfer(work,progress,base)
    if not video:
        video=task.first(page,reading)
    if not video and not reading and page.get('images'):
        images=gallery(page['images'],work,progress,base)
    if not video and not images and not page.get('images') and not is_playlist:
        progress(12,'正在核对'+(label or '平台')+'公开下载格式')
        meta=sources.supported(links.metadata(root,work))
        video=task.first(meta,reading)
        headline=sources.plain(meta.get('title'),240) or headline
        description=sources.plain(meta.get('description')) or description
    if reading and video:
        key=(str(terms)[:500]+' '+terms_from_tags(content+'\n'+headline+'\n'+description)).strip()
        return media.asr(video,work,progress,terms=key) if key else media.asr(video,work,progress)
    if reading and not video and description and not page.get('formats') and not meta.get('formats'):
        return {'text':description,'note':'只提取了网页正文或说明，没有可用音轨。'}
    files=[video] if video else images
    if not files:
        raise ValueError(task.reason or ((label+' · ' if label else '')+sources.NO_VIDEO))
    body='\n'.join(dict.fromkeys(x for x in (headline,description) if x))
    note='部分图片未取得。' if images and len(images)<len(page['images']) else ''
    return dict(text=body or f'已保存 {len(files)} 个文件。', outputs=files, platform=label, note=note)
