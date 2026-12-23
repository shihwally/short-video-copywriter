"""Only structured public media, no injected script execution and no cover-only false success."""
import json
from pathlib import Path
import tempfile
import pytest
from backend import links
from backend.config import ROOT

BASE='https://www.iesdouyin.com/share/video/1523456789012/?region=test'
MEDIA='https://media.example.test/aweme/v1/playwm/?id=sample&line=1'
def share(**opts):
    item={'aweme_id':'1523456789012','desc':'今天的日出','video':{'play_addr':{'url_list':[MEDIA]}},**opts}
    data={'loaderData':{'video_(id)/page':{'videoInfoRes':{'item_list':[item]}}},'errors':{}}
    return '<meta property="og:image" content="/cover.jpg"><script>window._ROUTER_DATA = '+json.dumps(data).replace('/','\\u002F')+'; otherScript()</script>'

def test_public_douyin_structure():
    assert links.parse_page(BASE,share())==('','今天的日出',[MEDIA],[])
    assert links.extract_url('长文 #人工智能 https://v.douyin.com/Example/ 复制此链接')=='https://v.douyin.com/Example/'
    assert links.shared_item('https://douyin.com.example.com/',share()) is None
    assert links.shared_item(BASE,share(aweme_id='other')) is None
    assert links.shared_item(BASE,'window._ROUTER_DATA = notJSON()') is None
    assert links.shared_item(BASE,share(images=[{'url_list':['https://media.example.test/img1.jpg']}],video={}))==('今天的日出',[],['https://media.example.test/img1.jpg'])

@pytest.mark.parametrize('kwargs',[{'video_control':{'allow_download':False}},{'is_private':True},{'video':{'is_drm':True}},{'prevent_download':1}])
def test_declared_restrictions(kwargs):
    with pytest.raises(ValueError,match='限制保存'):links.parse_page(BASE,share(**kwargs))

def test_share_does_not_save_preview_as_video(monkeypatch):
    monkeypatch.setattr(links,'get',lambda *a,**k:(BASE,None,'<meta property="og:image" content="/cover.jpg"><title>登录</title>'))
    with pytest.raises(ValueError,match='没有返回可用视频'):links.import_link(BASE,'link_media',Path('.'),lambda *a:None)

def test_direct_media_preserved_and_probed(monkeypatch):
    with tempfile.TemporaryDirectory(dir=ROOT/'.qa') as tmp:
        root=Path(tmp)
        calls=[]
        def fetch(url,*args,**kw):
            calls.append(url)
            if url==BASE:return BASE,None,share()
            assert url==MEDIA
            video=root/'sample.mp4'
            video.write_bytes(b'unchanged public stream')
            return url,video,''
        monkeypatch.setattr(links,'get',fetch)
        monkeypatch.setattr(links,'probe',lambda path:([{'codec_type':'video'}],2.0))
        result=links.import_link(BASE,'link_media',root,lambda *args:None)
        assert result['outputs'][0].read_bytes()==b'unchanged public stream'
        assert calls==[BASE,MEDIA]
        monkeypatch.setattr(links,'probe',lambda path:([{'codec_type':'audio'}],2.0))
        with pytest.raises(ValueError,match='没有返回可用视频'):links.import_link(BASE,'link_media',root,lambda *a:None)
