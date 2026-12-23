"""Offline, deterministic tests. HTTP fixtures use isolated files. The media code runs real FFmpeg."""
import hashlib
import json
import shutil
import tempfile
from pathlib import Path
import pytest
from backend import links, media
from backend.config import ROOT
from backend.public_media import wenan_sources as src
from backend.public_download import check_file

RED_ID='6411cf99000000001300b6d9'
RED=f'https://www.xiaohongshu.com/explore/{RED_ID}'
YT='https://www.youtube.com/shorts/abcdefghijk'
CDN='https://cdn.example.test/'

def red_page(note, identifier=RED_ID):
    data={'note':{'noteDetailMap':{identifier:{'note':note}}},'other':None}
    return '<script>window.__INITIAL_STATE__ = '+json.dumps(data).replace('null','undefined')+'; otherCode()</script>'

def youtube_page(streams, status='OK'):
    data={'videoDetails':{'videoId':'abcdefghijk','title':'桥上看日出','lengthSeconds':'3'},
          'streamingData':streams,'playabilityStatus':{'status':status}}
    return '<script>var ytInitialPlayerResponse = '+json.dumps(data)+'; ignored();</script>'

def test_public_site_map_and_share_text():
    for provider,hosts in links.SITES.items():
        for host in hosts:
            assert src.match('https://'+host+'/video',links.SITES)==provider
            assert src.match('https://sub.'+host+'/x',links.SITES)==provider
            assert not src.match('https://'+host+'.example.org/video',links.SITES)
    red='http://xhslink.com/o/something?part=1&next=2'
    assert links.extract_url(f'今天的笔记 “{red}”复制后打开【小红书】')==red
    assert links.extract_url('这是合集 https://youtu.be/abcdefghijk?si=sample，查看精彩')=='https://youtu.be/abcdefghijk?si=sample'
    for raw in ['javascript:alert(123)','file:///x','ftp://f','https://name@cdn.test/v','https://media.test:5432/v','https://example.test/a\nx']:
        assert not src.safe_source(raw)

def test_red_note_only_primary_and_permitted():
    item={'title':'雨后的桥','desc':'undefined','type':'video','video':{'media':{'stream':{'h264':[
          {'masterUrl':CDN+'clip.mp4','backupUrls':['//cdn.example.test/b.mp4'],'height':720}]}}}}
    info=src.page_data('小红书',RED,red_page(item))
    assert [x['url'] for x in src.choices(info)]==[CDN+'clip.mp4',CDN+'b.mp4']
    assert info['description']=='undefined'
    assert not src.page_data('小红书',RED,red_page(item,'other'))['formats']
    gallery=src.page_data('小红书',RED,red_page({'type':'normal','imageList':[{'urlDefault':CDN+'1.jpg'},{'urlDefault':CDN+'2.jpg'}]}))
    assert gallery['images']==[CDN+'1.jpg',CDN+'2.jpg']
    assert not src.choices(src.page_data('小红书',RED,'<meta property="og:image" content="/cover.jpg">'))
    for flags in ({'isPrivate':True},{'canDownload':False},{'permissions':{'allowDownload':False}}, {'is_drm':True}):
        with pytest.raises(src.Restricted):
            src.page_data('小红书',RED,red_page({**item,**flags}))
    with pytest.raises(src.Restricted,match='首页'):
        src.page_data('小红书','https://www.xiaohongshu.com/','推广视频')
    with pytest.raises(src.Restricted,match='小红书 App'):
        src.page_data('小红书','https://www.xiaohongshu.com/404/xx','当前内容仅支持在小红书 APP 内查看')

def test_youtube_complete_url_and_pair():
    fmt={'url':CDN+'main.mp4','mimeType':'video/mp4','height':720,'audioQuality':'medium'}
    split=[{'url':CDN+'video.mp4','height':1080,'mimeType':'video/mp4'},{'url':CDN+'audio.m4a','mimeType':'audio/mp4'}]
    html=youtube_page({'formats':[fmt],'adaptiveFormats':split})
    data=src.page_data('YouTube',YT,html)
    assert [p['kind'] for p in src.choices(data)]==['full','pair']
    assert src.choices(data,True)[0]['kind']=='audio'
    assert src.choices(data)[1]['audio']==CDN+'audio.m4a'
    assert not src.choices(src.page_data('YouTube',YT,youtube_page({'adaptiveFormats':split[:1]})))
    assert not src.choices(src.page_data('YouTube',YT.replace('abcdefghijk','abc11234567'),html))
    for status in ('LOGIN_REQUIRED','UNPLAYABLE','ERROR','AGE_CHECK_REQUIRED','LIVE_STREAM_OFFLINE'):
        with pytest.raises(src.Restricted):
            src.page_data('YouTube',YT,youtube_page({'formats':[fmt]},status))
    with pytest.raises(src.Restricted):
        src.page_data('YouTube',YT,youtube_page({'licenseInfos':[{}],'formats':[fmt]}))

@pytest.mark.parametrize('label,url,markup,expected',[
    ('哔哩哔哩','https://www.bilibili.com/video/BV1234567890', 'window.__playinfo__={"data":{"dash":{"video":[{"baseUrl":"https://cdn.example.test/v"}],"audio":[{"base_url":"https://cdn.example.test/a"}]}}}', 'pair'),
    ('TikTok','https://www.tiktok.com/@test/video/1234','<script id="__UNIVERSAL_DATA_FOR_REHYDRATION__">{"__DEFAULT_SCOPE__":{"webapp.video-detail":{"itemInfo":{"itemStruct":{"video":{"downloadAddr":"https://cdn.example.test/file.mp4"}}}}}}</script>', 'full'),
    ('快手','https://www.kuaishou.com/short-video/ab', 'window.__INITIAL_STATE__={"photo":{"caption":"春光","mainMvUrls":[{"url":"https://cdn.example.test/file.mp4"}]}}', 'full'),
    ('Vimeo','https://player.vimeo.com/video/111','window.playerConfig={"video":{"id":111,"privacy":"anybody"},"request":{"files":{"progressive":[{"url":"https://cdn.example.test/file.mp4"}]}}}', 'full'),
    ('AcFun','https://m.acfun.cn/v/?ac=1234','window.videoInfo = {"id":"1234"};var playInfo = {"streams":[{"playUrls":["https://cdn.example.test/first.m3u8"]}]}', 'hls'),
    ('知乎','https://www.zhihu.com/zvideo/1','<script type="application/ld+json">{"@type":"VideoObject","contentUrl":"https://cdn.example.test/v"}</script>', 'full')])
def test_structured_posts(label,url,markup,expected):
    data=src.page_data(label,url,markup)
    assert src.choices(data)[0]['kind']==expected

def test_restricted_or_misleading_formats():
    for field,value in [('is_live',True),('availability','private'),('is_private',True),('duration',8000),('allow_download',False),('has_drm',True)]:
        with pytest.raises(src.Restricted):
            src.choices({field:value,'formats':[{'url':CDN+'x'}]})
    assert not src.choices({'formats':[
        dict(url=CDN+'x',has_drm=True),dict(url=CDN+'y',ext='jpg'),
        dict(url=CDN+'z',filesize=src.LIMIT+1),dict(url=CDN+'a',vcodec='none'),
        dict(url='file:///x',ext='mp4'),dict(url=CDN+'s',protocol='mhtml')]})

def test_master_and_restrictions():
    p=src.playlist(CDN+'index.m3u8', '''#EXTM3U
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="snd",NAME="Main, stereo",DEFAULT=YES,URI="audio.m3u8"
#EXT-X-STREAM-INF:BANDWIDTH=1240000,RESOLUTION=1920x1080,AUDIO="snd"
rel/v.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=3200000,RESOLUTION=3840x2160
4k.m3u8''')
    assert p=={'next':CDN+'rel/v.m3u8','audio':CDN+'audio.m3u8'}
    body='#EXTM3U\n#EXTINF:1.04,\nchunk.ts\n#EXT-X-ENDLIST'
    assert src.playlist(CDN+'rel/file.m3u8',body)['segments']==[CDN+'rel/chunk.ts']
    for line in ('#EXT-X-KEY:METHOD=AES-128,URI="secret"','#EXT-X-SESSION-KEY:METHOD=SAMPLE-AES,URI="k"','#EXT-X-GAP','#EXT-X-BYTERANGE:80@0'):
        with pytest.raises(ValueError):
            src.playlist(CDN,body.replace('#EXTINF:',line+'\n#EXTINF:'))
    for variant in (body.replace('chunk.ts','file:///local'),body.replace('#EXT-X-ENDLIST',''),body.replace('1.04','999999'),body.replace('chunk.ts','')):
        with pytest.raises(ValueError):
            src.playlist(CDN,variant)

@pytest.fixture()
def isolated():
    with tempfile.TemporaryDirectory(dir=ROOT/'.qa',ignore_cleanup_errors=True) as d:
        yield Path(d)

def test_full_xhs_and_youtube_download_and_probe(monkeypatch,isolated):
    source=isolated/'scene.mp4'
    media.ff(['-y','-f','lavfi','-i','testsrc2=size=320x180:rate=24:duration=3',
              '-f','lavfi','-i','sine=frequency=550:duration=3','-c:v','libx264','-g','24','-c:a','aac',source])
    v=isolated/'v.mp4';a=isolated/'a.m4a'
    media.ff([*media.src(source),'-an','-c:v','copy',v])
    media.ff([*media.src(source),'-vn','-c:a','copy',a])
    page=isolated/'master.m3u8'
    media.ff([*media.src(source),'-c','copy','-hls_time','1','-hls_list_size','0','-f','hls',page])
    assert page.read_text().count('#EXTINF:')>=3
    red=red_page({'noteId':RED_ID,'title':'城里的桥','type':'video','video':{'playUrl':CDN+'scene.mp4'}})
    yt=youtube_page({'adaptiveFormats':[{'url':CDN+'v.mp4','mimeType':'video/mp4'},{'url':CDN+'a.m4a','mimeType':'audio/mp4'}]})
    def get(url,work,*args,**kw):
        if url==RED:return RED,None,red
        if url==YT:return YT,None,yt
        if url==CDN+'master.m3u8':return url,None,page.read_text('utf8')
        assert url.startswith(CDN)
        srcfile=isolated/url.split('/')[-1]
        dest=work/srcfile.name
        shutil.copyfile(srcfile,dest)
        return url,dest,''
    monkeypatch.setattr(links,'get',get)
    def must_not_use(*args):raise AssertionError('unnecessary network access')
    monkeypatch.setattr(links,'metadata',must_not_use)
    for name,link in [('red',RED),('youtube',YT),('segments',CDN+'master.m3u8')]:
        work=isolated/name;work.mkdir()
        r=links.import_link('试试这个 '+link+'，复制链接','link_media',work,lambda *a:None)
        assert len(r['outputs'])==1
        output=r['outputs'][0]
        assert abs(check_file(output,3,True)-3)<.15
        media.ff(['-xerror',*media.src(output),'-map','0:v:0','-map','0:a:0','-f','null','-'])
        if name=='red':
            assert hashlib.sha256(source.read_bytes()).digest()==hashlib.sha256(output.read_bytes()).digest()
    with pytest.raises(ValueError,match='没有可用的音轨'):check_file(v,3,True)
    with pytest.raises(ValueError,match='部分视频'):check_file(source,92)
    with pytest.raises(ValueError,match='未取得视频'):check_file(a,3)

@pytest.mark.parametrize('address',[RED,YT,'https://www.bilibili.com/video/BV1234567890','https://weibo.com/888/post'])
def test_never_treat_social_cover_as_download(monkeypatch,isolated,address):
    def get(url,*a,**kw):
        assert url==address
        return url,None,'<title>登录</title><meta property="og:image" content="/cover.jpg">'
    monkeypatch.setattr(links,'get',get)
    monkeypatch.setattr(links,'metadata',lambda *a:{})
    with pytest.raises(ValueError,match='没有返回可下载'):
        links.import_link(address,'link_media',isolated,lambda *a:None)
    assert not list(isolated.iterdir())
