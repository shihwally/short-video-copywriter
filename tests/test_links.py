"""Controlled HTML and local binary fixtures for multi-asset and separate-track extraction."""
from pathlib import Path
import io,shutil,tempfile,os
import pytest
from PIL import Image
from backend import links,media
from backend.config import ROOT

@pytest.fixture()
def work():
    with tempfile.TemporaryDirectory(dir=ROOT/'.qa',ignore_cleanup_errors=True) as tmp:
        yield Path(tmp)

def test_page_gallery_and_animated_file(monkeypatch,work):
    src='https://example.test/post'
    markup=('<html><title>回家</title><meta property="og:image" content="/cover.png">'
            '<article>天还没黑，窗户已经亮了。<picture><source src="not-video"><img data-src="/cover.png"></picture>'
            '<img data-original="/street.gif"><video src="/street.mp4"></video></article></html>')
    def get(url,*args,**kwargs):
        if url==src:return url,None,markup
        filename=url.split('/')[-1]
        p=work/filename
        if filename=='street.mp4':
            media.ff(['-f','lavfi','-i','color=blue:size=160x90:rate=10:duration=0.6','-pix_fmt','yuv420p',p])
        elif filename=='cover.png':Image.new('RGB',(20,20),'white').save(p)
        elif filename=='street.gif':
            a,b=[Image.new('RGB',(20,20),c) for c in ['blue','teal']]
            a.save(p,save_all=True,append_images=[b],duration=190,loop=0)
        else:raise AssertionError('unexpected import')
        return url,p,''
    monkeypatch.setattr(links,'get',get)
    r=links.import_link(src,'link_media',work,lambda *args:None)
    assert r['text']=='回家\n天还没黑，窗户已经亮了。'
    assert [p.suffix for p in r['outputs']]==['.mp4','.png','.gif']
    with Image.open(r['outputs'][2]) as gif:assert gif.n_frames==2
    assert media.probe(r['outputs'][0])[1]>.45

def test_split_tracks(monkeypatch,work):
    v=work/'source.mp4';a=work/'source.m4a'
    media.ff(['-f','lavfi','-i','color=teal:size=160x90:rate=20:duration=2','-pix_fmt','yuv420p',v])
    media.ff(['-f','lavfi','-i','sine=frequency=220:duration=2','-c:a','aac',a])
    items={'v':v,'a':a}
    def get(url,*args,**kwargs):return url,items[url.split('/')[-1]],''
    url='https://example.test'
    info={'title':'片段','formats':[
        dict(protocol='https',url=url+'/locked',ext='mp4',vcodec='avc',acodec='aac',has_drm=True),
        dict(protocol='https',url=url+'/v',ext='mp4',vcodec='avc',acodec='none'),
        dict(protocol='https',url=url+'/a',ext='m4a',vcodec='none',acodec='aac')]}
    monkeypatch.setattr(links,'metadata',lambda *args:info)
    monkeypatch.setattr(links,'get',get)
    r=links.import_link(url,'link_media',work,lambda *args:None)
    assert r['text']=='片段' and len(r['outputs'])==1
    st,d=media.probe(r['outputs'][0])
    assert {s['codec_type'] for s in st}=={'video','audio'} and abs(d-2)<.1
    assert all(f.is_file() for f in (v,a))

def test_streaming_webm_without_container_duration(work):
    source=work/'voice.webm'
    media.ff(['-f','lavfi','-i','sine=frequency=450:duration=3.25','-c:a','libopus','-live','1',source])
    before=source.read_bytes()
    streams,duration=media.probe(source)
    assert streams[0]['codec_type']=='audio' and abs(duration-3.25)<.1
    assert source.read_bytes()==before

def test_article_and_unavailable(monkeypatch,work):
    def fixture(url,*args,**kwargs):return url,None,'<main>第一行。<p>第二行。</p></main>'
    monkeypatch.setattr(links,'get',fixture)
    result=links.import_link('分享 https://example.test/p/67。','link_text',work,lambda *args:None)
    assert result['text']=='第一行。\n第二行。' and '正文' in result['note']
    def fail(*args,**kwargs):raise ValueError('unable to fetch')
    monkeypatch.setattr(links,'get',fail)
    with pytest.raises(ValueError,match='不可直接访问'):links.import_link('https://example.test','link_media',work,lambda *a:None)
