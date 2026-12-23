"""Import public links without using accounts, browser cookies or private network addresses."""
from __future__ import annotations
import html, http.client, ipaddress, json, re, socket, ssl, select, contextlib, os
from contextvars import ContextVar
from urllib.request import getproxies
import subprocess, threading, time
from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler
from urllib.parse import urlsplit,urljoin,quote
from pathlib import Path
from bs4 import BeautifulSoup
from .config import MAX_UPLOAD, RUNTIME, WEB
from .public_media import wenan_sources as platform
from .media import asr, run, probe, decode_text, ff, src

MIME={'video/mp4':'mp4','video/webm':'webm','video/quicktime':'mov','video/x-matroska':'mkv',
      'audio/mpeg':'mp3','audio/mp4':'m4a','audio/wav':'wav','audio/x-wav':'wav','audio/ogg':'ogg',
      'audio/webm':'webm','audio/flac':'flac','audio/aac':'aac','image/jpeg':'jpg','image/png':'png',
      'image/webp':'webp','image/gif':'gif'}
SITES=json.loads((WEB/'platforms.json').read_text('utf8'))
HOSTS=tuple(host for group in SITES.values() for host in group)
_site_proxy=ContextVar('wenan_site_proxy',default=None)

@contextlib.contextmanager
def site_connection():
    """Keep a public media request on the same configured route from page to last segment."""
    token=_site_proxy.set(loopback_proxy())
    try:yield
    finally:_site_proxy.reset(token)

def extract_url(text):
    return platform.one_url(text)

def parse(url):
    u=urlsplit(url)
    if (u.scheme not in ('http','https') or not u.hostname or u.username is not None or u.password is not None
            or len(url)>4096 or re.search(r'[\x00-\x20\\]',url) or '%' in u.hostname):
        raise ValueError('仅支持公开的 HTTP 或 HTTPS 网址。')
    port=u.port or (443 if u.scheme=='https' else 80)
    if port != (443 if u.scheme=='https' else 80):raise ValueError('仅支持标准网页端口。')
    return u

def loopback_proxy():
    """Only use an already configured local HTTP tunnel. Never use proxy credentials."""
    if os.getenv('WENAN_LOCAL_PROXY','auto').lower() in ('0','no','off'):return None
    try:
        proxy=urlsplit(getproxies().get('https',''))
        if (proxy.scheme=='http' and proxy.hostname in ('127.0.0.1','localhost','::1') and proxy.port and
                proxy.username is None and proxy.password is None and not proxy.query and proxy.path in ('','/')):
            return ('127.0.0.1' if proxy.hostname=='localhost' else proxy.hostname),proxy.port
    except (ValueError,OSError):pass
    return None

def proxy_connect(proxy,ip,timeout):
    # Tunnel only to a previously validated numeric address. The caller still
    # verifies the TLS certificate for the original domain name.
    conn=http.client.HTTPConnection(*proxy,timeout=timeout)
    try:
        conn.set_tunnel(ip,443)
        conn.connect()
        s=conn.sock;conn.sock=None
        return s
    finally:conn.close()

def connect_public(host,port,timeout=15,*,tls=False):
    if port not in (80,443) or '%' in host:raise ValueError('地址不支持。')
    choices=socket.getaddrinfo(host,port,type=socket.SOCK_STREAM)
    for _,_,_,_,addr in choices:
        ip=ipaddress.ip_address(addr[0])
        if not ip.is_global or ip.is_multicast or ip.is_reserved or ip.is_unspecified or (
                ip.version==6 and (ip.ipv4_mapped or ip.sixtofour or ip.teredo or ip in ipaddress.ip_network('64:ff9b::/96'))):
            raise ValueError('请使用公开链接。内网和本机地址不能作为在线素材。')
    ctx=ssl.create_default_context() if tls else None
    deadline=time.monotonic()+25
    # Some CDNs accept a socket connection and reset during TLS. Try the
    # next validated address, with a strict overall time limit.
    unique=list(dict.fromkeys(choices))
    chosen=_site_proxy.get() if port==443 else None
    proxy=chosen or (loopback_proxy() if port==443 else None)
    attempts=[(False,r) for r in (unique+unique[:1])[:4]]
    if chosen:attempts=[(True,r) for r in unique[:3]]
    elif proxy:attempts[1:1]=[(True,r) for r in unique[:2]]
    for via_proxy,(family,typ,proto,_,addr) in attempts:
        left=deadline-time.monotonic()
        if left<=0:break
        wait=min(timeout,left,6)
        s=None
        try:
            if via_proxy:s=proxy_connect(proxy,addr[0],wait)
            else:
                s=socket.socket(family,typ,proto);s.settimeout(wait)
                s.connect(addr)
            if tls:s=ctx.wrap_socket(s,server_hostname=host)
            s.settimeout(timeout)
            return s
        except ssl.SSLCertVerificationError:
            s.close();raise ValueError('链接证书校验未通过。')
        except (OSError,http.client.HTTPException):
            if s:s.close()
    raise ValueError('素材站点暂时无法连接。')

def get(url,work,slot=0,cap=MAX_UPLOAD,document=True,progress=None,*,resource='',referer=''):
    for redirect in range(6):
        u=parse(url)
        host=u.hostname.encode('idna').decode()
        port=443 if u.scheme=='https' else 80
        conn=http.client.HTTPConnection(host,port,timeout=18)
        try:
            conn.sock=connect_public(host,port,tls=port==443)
            target=quote(u.path or '/',safe="/%:@-._~!$&'()*+,;=")
            if u.query:target+='?'+quote(u.query,safe="/%:@-._~!$&'()*+,;=?")
            headers={'User-Agent':'Mozilla/5.0 (Android 11; Mobile) Wenan/1.0',
                     'Accept-Encoding':'identity','Accept':'*/*','Connection':'close'}
            if referer and platform.match(referer,SITES):
                headers['Referer']='https://'+parse(referer).hostname.encode('idna').decode()+'/'
            conn.request('GET',target,headers=headers)
            r=conn.getresponse()
            if r.status in (301,302,303,307,308) and r.getheader('Location'):
                url=urljoin(url,r.getheader('Location'));continue
            if r.status!=200:raise ValueError('链接无法直接读取，可能需要授权或已失效。')
            content_type=r.getheader('Content-Type','').split(';')[0].strip().lower()
            if resource=='playlist' or (document and 'mpegurl' in content_type):
                raw=r.read((2<<20)+1)
                if len(raw)>2<<20:raise ValueError('播放列表过大。')
                text=raw.decode('utf-8-sig','replace')
                if not text.lstrip().startswith('#EXTM3U'):raise ValueError('未取得点播播放列表。')
                return url,None,text
            ext=MIME.get(content_type)
            if resource in ('chunk','track'):
                if content_type.startswith(('image/','text/')) or any(x in content_type for x in ('html','json','mpegurl')):
                    raise ValueError('平台没有提供媒体文件。')
                if resource=='chunk':ext='part'
                elif not ext:ext='mp4'
            if not ext and content_type in ('application/octet-stream','binary/octet-stream',''):
                possible=u.path.lower().rsplit('.',1)[-1]
                if possible in MIME.values():ext=possible
            if not ext:
                if document and content_type in ('text/html','application/xhtml+xml','text/plain'):
                    raw=r.read(4000001)
                    if len(raw)>4000000:raise ValueError('网页内容过大。')
                    return url,None,decode_text(raw)
                raise ValueError('目前无法读取此链接的媒体类型。')
            limit=min(cap,30000000 if ext in ('jpg','webp','gif','png') else MAX_UPLOAD)
            length=int(r.getheader('Content-Length') or 0)
            if length>limit:raise ValueError('素材超过可处理的文件大小。')
            path=work/f'link-{slot}.{ext}'
            size=0;start=time.monotonic();last=start-2
            with path.open('wb') as output:
                while block:=r.read(256*1024):
                    size+=len(block)
                    now=time.monotonic()
                    if size>limit or now-start>900:raise ValueError('下载超时或文件过大。')
                    output.write(block)
                    if progress and now-last>=1:
                        count=f'{size/1e6:.1f} MB'+(f' / {length/1e6:.1f} MB' if length else '')
                        progress(15+int(62*size/length) if length else 23,'正在保存分享视频 · '+count)
                        last=now
            if not size:raise ValueError('链接未返回有效素材。')
            if length and size!=length:raise ValueError('视频未下载完整，请检查网络再试。')
            return url,path,''
        finally:conn.close()
    raise ValueError('网址跳转过多，请贴入最终链接。')

class PublicTunnel(BaseHTTPRequestHandler):
    """Allow the metadata-only extractor to use HTTPS tunnels to public servers."""
    def log_message(self,*a):pass
    def do_CONNECT(self):
        route=_site_proxy.set(getattr(self.server,'site_proxy',None))
        try:
            host,port=self.path.rsplit(':',1)
            if port!='443':raise ValueError()
            remote=connect_public(host.strip('[]'),443)
        except Exception:
            self.send_error(403);return
        finally:
            _site_proxy.reset(route)
        with remote:
            self.send_response(200,'Connection Established');self.end_headers()
            sockets=(remote,self.connection)
            until=time.monotonic()+70
            size=0
            while time.monotonic()<until and size<36000000:
                ready,_,_=select.select(sockets,[],[],12)
                if not ready:return
                for s in ready:
                    try:
                        chunk=s.recv(65536)
                        if not chunk:return
                        size+=len(chunk)
                        sockets[s is remote].sendall(chunk)
                    except OSError:return

@contextlib.contextmanager
def tunnel():
    with ThreadingHTTPServer(('127.0.0.1',0),PublicTunnel) as proxy:
        proxy.site_proxy=_site_proxy.get()
        thread=threading.Thread(target=proxy.serve_forever,daemon=True);thread.start()
        try:yield 'http://127.0.0.1:'+str(proxy.server_port)
        finally:proxy.shutdown();thread.join(timeout=2)

def metadata(url,work):
    # Only ask yt-dlp for public metadata and direct media URLs. Download via the bounded reader above.
    host=parse(url).hostname.lower()
    if not any(host==h or host.endswith('.'+h) for h in HOSTS):return {}
    try:
        with tunnel() as proxy:
            result=run([RUNTIME/'media/yt-dlp.exe','--ignore-config','--no-plugin-dirs','--no-cache-dir',
                '--no-remote-components','--no-geo-bypass','--no-playlist','--playlist-end','1','--no-warnings','--skip-download',
                '--proxy',proxy,'--js-runtimes','node:'+str(RUNTIME/'media/node.exe'),'--retries','1',
                '--socket-timeout','12','--dump-single-json','--',url],cwd=work,timeout=65,name='链接分析')
        return json.loads(result)
    except (ValueError,OSError):return {}

def douyin_host(url):
    name=(urlsplit(url).hostname or '').lower().rstrip('.')
    return any(name==domain or name.endswith('.'+domain) for domain in ('douyin.com','iesdouyin.com'))

def shared_item(base,markup):
    """Read structured data shipped in the public share document. Never evaluate its scripts."""
    if not douyin_host(base):return None
    wanted=re.search(r'/(?:video|note|slides)/([0-9]+)(?:/|$)',urlsplit(base).path)
    for marker in re.finditer(r'(?:window\.)?_ROUTER_DATA\s*=\s*',markup):
        try:
            data,_=json.JSONDecoder().raw_decode(markup,marker.end())
            pages=data['loaderData'].values()
        except (KeyError,TypeError,ValueError,AttributeError,RecursionError):continue
        for page in pages:
            if not isinstance(page,dict):continue
            body=page.get('videoInfoRes') or page.get('noteInfoRes') or {}
            if not isinstance(body,dict):continue
            entries=body.get('item_list')
            if not isinstance(entries,list):continue
            for item in entries[:12]:
                if not isinstance(item,dict) or (wanted and str(item.get('aweme_id',''))!=wanted[1]):continue
                v=item.get('video') or {}
                if not isinstance(v,dict):v={}
                for obj in (item,v,item.get('video_control'),item.get('risk_infos')):
                    if not isinstance(obj,dict):continue
                    if (any(obj.get(k) in (True,1,'1','true') for k in
                            ('is_private','is_delete','prevent_download','is_prohibited','is_drm','has_drm','is_block'))
                            or any(obj.get(k) in (False,0,'0','false') for k in ('allow_download','can_download'))):
                        raise ValueError('该作品限制保存。请使用你有权处理的本地文件。')
                def public_addresses(key):
                    if not isinstance(key,dict) or not isinstance(key.get('url_list'),list):return []
                    return [x for x in key['url_list'][:6] if isinstance(x,str) and x.startswith('https://') and len(x)<=4096]
                videos=public_addresses(v.get('download_addr')) or public_addresses(v.get('play_addr'))
                imgs=item.get('images') or item.get('image_infos') or []
                pictures=[]
                for img in imgs[:12] if isinstance(imgs,list) else []:
                    if not isinstance(img,dict):continue
                    choices=public_addresses(img) or public_addresses(img.get('display_image'))
                    if choices:pictures.append(choices[0])
                desc=str(item.get('desc') or '').strip()[:40000]
                if pictures or videos or desc:
                    return desc,videos,pictures
    return None

def parse_page(base,markup):
    embedded=shared_item(base,markup)
    if embedded:
        desc,videos,images=embedded
        return '',desc,videos,images
    page=BeautifulSoup(markup,'html.parser')
    def find(*names):
        for tag in page.find_all('meta'):
            if str(tag.get('property') or tag.get('name') or '').lower() in names and tag.get('content'):
                return tag['content'].strip()
        return ''
    media=[];images=[]
    for t in page.find_all(['audio','video','source']):
        if t.name=='source' and t.find_parent('picture'):continue
        if t.get('src'):media.append(t['src'])
    for t in page.find_all('meta'):
        key=str(t.get('property','')).lower()
        if key in ('og:video','og:video:url','og:video:secure_url','og:audio') and t.get('content'):media.append(t['content'])
        if key in ('og:image','og:image:url') and t.get('content'):images.append(t['content'])
    article=page.find('article') or page.find('main')
    if article:
        for t in article.find_all('img'):
            link=t.get('data-src') or t.get('data-original') or t.get('src')
            if link:images.append(link)
    tx=article.get_text('\n',strip=True) if article else ''
    desc=find('og:description','description','twitter:description')
    title=find('og:title','twitter:title') or (page.title.get_text(strip=True) if page.title else '')
    def urls(seq):
        return list(dict.fromkeys(urljoin(base,html.unescape(x)) for x in seq if x and not x.startswith('data:')))[:12]
    return title, (tx or desc or (page.get_text(' ',strip=True) if '<' not in markup else ''))[:40000],urls(media),urls(images)

def joined_format(formats,work,progress):
    video=[f for f in formats if f.get('vcodec') not in (None,'none') and f.get('acodec')=='none']
    audio=[f for f in formats if f.get('acodec') not in (None,'none') and f.get('vcodec')=='none']
    if not video or not audio:return None
    video.sort(key=lambda f:(f.get('ext')=='mp4',str(f['vcodec']).startswith('avc'),min(2160,f.get('height') or 0)),reverse=True)
    audio.sort(key=lambda f:(f.get('ext')=='m4a',f.get('abr') or 0),reverse=True)
    progress(18,'正在读取独立音轨')
    _,a,_=get(audio[0]['url'],work,101,MAX_UPLOAD,document=False)
    if not a or not any(x['codec_type']=='audio' for x in probe(a)[0]):return None
    remaining=MAX_UPLOAD-a.stat().st_size
    for track in video[:3]:
        if (track.get('filesize') or 0)>remaining:continue
        progress(42,'正在读取独立视频轨')
        try:
            _,v,_=get(track['url'],work,102,remaining,document=False)
            if not v or not any(x['codec_type']=='video' for x in probe(v)[0]):continue
            progress(76,'正在合并声音和画面')
            output=work/'提取视频.mp4'
            ff([*src(v),*src(a),'-map','0:v:0','-map','1:a:0','-c:v','copy','-c:a','aac',
                '-b:a','192k','-movflags','+faststart',output])
            if output.stat().st_size<=MAX_UPLOAD and {'video','audio'}<={s['codec_type'] for s in probe(output)[0]}:return output
        except (ValueError,OSError,http.client.HTTPException):continue
    return None

def import_link(content,kind,work,progress,*,terms=''):
    url=extract_url(content);parse(url)
    progress(6,'正在读取公开链接')
    label=platform.match(url,SITES)
    if (label and label not in ('抖音','SoundCloud')) or urlsplit(url).path.lower().endswith('.m3u8'):
        from .public_download import process
        with site_connection():
            return process(content,url,label,kind,work,progress,terms)
    share=douyin_host(url)
    info={} if share else metadata(url,work)
    title=str(info.get('title') or '')[:240]
    desc=str(info.get('description') or '')[:40000]
    files=[];images=[];videos=[]
    formats=[x for x in (info.get('formats') or []) if isinstance(x,dict) and x.get('protocol') in ('https','http')
             and x.get('url') and not x.get('has_drm') and (x.get('filesize') or 0)<=MAX_UPLOAD]
    choices=formats
    if kind=='link_text':
        choices=[x for x in choices if x.get('acodec')!='none']
        choices.sort(key=lambda x:(x.get('vcodec')=='none',x.get('abr') or 0),reverse=True)
    else:
        choices=[x for x in choices if x.get('vcodec')!='none' and x.get('acodec')!='none']
        choices.sort(key=lambda x:(x.get('ext')=='mp4',x.get('height') or 0),reverse=True)
    for fmt in choices[:3]:
        try:
            _,path,_=get(fmt['url'],work,0,document=False)
            if path:files.append(path);break
        except (ValueError,OSError,http.client.HTTPException):continue
    if not files and kind=='link_media':
        try:
            combined=joined_format(formats,work,progress)
            if combined:files.append(combined)
        except (ValueError,OSError,http.client.HTTPException):pass
    if not files:
        try:
            base,p,markup=get(url,work)
        except (OSError,http.client.HTTPException,ValueError):
            if not desc:raise ValueError('此链接不可直接访问。请使用公开直链，或把有权处理的文件保存后导入。')
        else:
            if p:files=[p]
            else:
                if markup.lstrip().startswith('#EXTM3U') or (platform.match(base,SITES) not in ('','抖音','SoundCloud')):
                    from .public_download import process
                    with site_connection():
                        return process(content,base,platform.match(base,SITES),kind,work,progress,terms,initial=(base,None,markup))
                share=share or douyin_host(base)
                newtitle,newdesc,videos,images=parse_page(base,markup)
                title=title or newtitle;desc=desc or newdesc
                if share and not videos and not shared_item(base,markup):
                    # A social preview is a cover, not an extracted video or an album.
                    images=[]
    if share and videos:progress(14,'已找到作品，正在读取视频')
    remaining=MAX_UPLOAD-sum(f.stat().st_size for f in files)
    last_error=''
    for i,u in enumerate(videos[:3]+images[:12]):
        if remaining<1000:break
        if u in videos and files:continue
        if kind=='link_text' and u in images:continue
        try:
            if share and u in videos:
                _,p,_=get(u,work,i+1,remaining,document=False,progress=progress)
                if not p or not any(s['codec_type']=='video' for s in probe(p)[0]):
                    raise ValueError('平台未返回能播放的视频。')
                dest=work/('分享视频'+p.suffix)
                p.replace(dest);p=dest
            else:_,p,_=get(u,work,i+1,remaining,document=False)
            if p:
                files.append(p);remaining-=p.stat().st_size
        except (ValueError,OSError,http.client.HTTPException) as e:
            if share and u in videos and isinstance(e,ValueError):last_error=str(e)
    if share and not files and (kind=='link_media' or videos):
        if '大小' in last_error:raise ValueError('该视频超过单个文件 1 GB 的处理上限。')
        raise ValueError('抖音没有返回可用视频或图集。请检查链接是否有效，或在抖音保存获准的视频后从相册导入。')
    if kind=='link_text':
        if files:
            if files[0].suffix in ('.jpg','.png','.gif','.webp'):
                from .media import picture
                return picture(files[0],'ocr',{},work)
            from .captions import terms_from_tags
            vocab=(str(terms)[:500]+' '+terms_from_tags(content+'\n'+title+'\n'+desc)).strip()
            return asr(files[0],work,progress,terms=vocab) if vocab else asr(files[0],work,progress)
        if desc:return {'text':desc,'note':'提取的是网页正文或简介，未取得可转写的音轨。'}
        raise ValueError('没有找到可用音轨或正文。请改用本地视频或音频。')
    if not files and not desc:raise ValueError('没有可提取的视频、图集或文案。需要登录的媒体请用本地导入。')
    return {'text':'\n'.join(s for s in (title,desc) if s) or f'已提取 {len(files)} 个文件。',
            'outputs':files,'note':'仅取得网页文字，没有可直接下载的媒体。' if not files else ''}
