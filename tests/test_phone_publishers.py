"""Regressions for the public article and publisher routes. Fixtures do not count as downloads."""
import json
from urllib.parse import quote
import pytest

from backend.public_media import wenan_publishers as publishers
from backend.public_media.wenan_bridge import page

WX = 'https://mp.weixin.qq.com/s/Example'
ID = '12345678901234567'
FRAME = ('<iframe data-mpvid="TestVideo90" '
         'data-src="https://mp.weixin.qq.com/mp/readtemplate?vid=TestVideo90"></iframe>')
BLOCK = r"""var videoPageInfos = [
  {video_id:'TestVideo90' || '', is_mp_video:'1' * 1 || 0,
   is_mp_video_delete:'0',mp_video_overseas_limit:'0',is_mp_video_forbid:'0',
   is_mp_video_urgent_state:'0',is_appmsg_unauthorized:'0',is_mp_video_waiting:'0',
   mp_video_trans_info: [{
     width:'1280' * 1 || 0, height:'720' * 1 || 0,
     duration_ms:'32000' * 1 || 0,filesize:'5273880' * 1 || 0,
     url:('http://mpvideo.qpic.cn/main.mp4?a=1\x26amp;b=2').replace(/^http(s?):/, location.protocol),
   },],},
];"""
HTML = '<div id="js_content"><div>'+FRAME+'</div></div><script>'+BLOCK+'</script>'


def parse(content=HTML, url=WX):
    return json.loads(page('微信公众号',url,content,False))


def test_wechat_public_video_not_a_card_or_an_ad():
    data = parse(FRAME.replace('TestVideo90','AnotherVID') + HTML)
    assert data['plans'] == [dict(kind='full',url='https://mpvideo.qpic.cn/main.mp4?a=1&b=2',
                                  height=720,audio='')]
    assert data['seconds']==32
    assert not parse(HTML, WX.replace('.qq.com','.qq.com.example.org'))['plans']
    assert not parse(HTML.replace(FRAME,'<mp-common-videosnap></mp-common-videosnap>'))['plans']
    assert not parse(HTML.replace('js_content','ad'))['plans']


@pytest.mark.parametrize('bad',[
    HTML.replace("is_mp_video_delete:'0'","is_mp_video_delete:'1'"),
    HTML.replace("is_appmsg_unauthorized:'0'","is_appmsg_unauthorized:'1'"),
    HTML.replace("is_mp_video_forbid:'0'","is_mp_video_forbid:'1'"),
    HTML.replace("mp_video_overseas_limit:'0'","mp_video_overseas_limit:'1'"),
    HTML.replace("is_mp_video_waiting:'0'","is_mp_video_waiting:'1'"),
    HTML.replace("is_mp_video_urgent_state:'0'","is_mp_video_urgent_state:'1'"),
    HTML.replace("is_mp_video_delete:'0',",""),
    HTML.replace('data-mpvid="TestVideo90"', 'data-mpvid="OtherId89"'),
    HTML.replace('video_id:',"video_id:'AnotherVID',video_id:"),
    HTML+'<script>var is_paid = 1;</script>',
])
def test_wechat_no_restricted_or_ambiguous_download(bad):
    assert parse(bad).get('restricted')


@pytest.mark.parametrize('bad',[
    HTML.replace("video_id:'TestVideo90'", "video_id:'AnotherVID'"),
    HTML.replace('location.protocol','unsafe()'),
    HTML.replace("'720'","f(1)"),
    HTML.replace('mpvideo.qpic.cn','other.example.org'),
    HTML.replace('mpvideo.qpic.cn','mpvideo.qpic.cn.evil.invalid'),
    HTML.replace('mpvideo.qpic.cn','mpvideo.qpic.cn:8010'),
    HTML.replace('main.mp4','cover.png'),
    HTML.replace('http://','http://user@'),
    HTML.replace('5273880','1073741825'),
    HTML.replace('32000','0'),
    HTML.replace('32000','7205000'),
])
def test_wechat_skip_unusable_renditions(bad):
    assert not parse(bad).get('plans')


def test_article_menu_does_not_guess_on_missing_or_reordered_items():
    mixed = HTML.replace(FRAME, FRAME.replace('TestVideo90','AnotherVID') + FRAME)
    prompt = parse(mixed)
    assert not prompt.get('plans')
    assert prompt['articleChoices']==[{'id':'TestVideo90','number':2,'seconds':32}]
    second = BLOCK.split('[',1)[1].rsplit(']',1)[0].replace('TestVideo90','AnotherVID')
    second = second.replace('main.mp4','intro.mp4').replace('32000','65000')
    both = mixed.replace('];', second+'];')
    parts = parse(both)['articleChoices']
    assert [item['seconds'] for item in parts]==[65,32]
    selected=lambda text, clip:json.loads(page('微信公众号',WX,text,False,clip))
    assert 'intro.mp4' in selected(both,parts[0]['id'])['plans'][0]['url']
    assert 'main.mp4' in selected(both,parts[1]['id'])['plans'][0]['url']
    assert 'restricted' in selected(HTML,'AnotherVID')
    assert 'restricted' in selected(mixed,'AnotherVID')
    disabled=both.replace("is_mp_video_delete:'0'","is_mp_video_delete:'1'",1)
    assert parse(disabled)['articleChoices']==parts[:1]
    assert 'restricted' in selected(disabled,parts[1]['id'])
    assert 'restricted' in selected(both.replace('videoPageInfos','changed'),parts[1]['id'])
    assert 'restricted' in selected(both.replace('js_content','page'),parts[1]['id'])


def match(a=None,b=None):
    xigua={'gid':ID,'title':'一分钟看星空','duration':60.95, **(a or {})}
    news={'gid':ID,'title':'一分钟看星空','videoDuration':60, **(b or {})}
    markup='window._SSR_DATA='+json.dumps({'data':{'storeState':{'detail':{'videoData':{'result':xigua}}}}})
    other='<script id="RENDER_DATA">'+quote(json.dumps({'articleInfo':news}))+'</script>'
    return json.loads(publishers.corresponding_news(ID,markup,other))


def test_news_matching_checks_id_title_duration_and_permissions():
    assert match()=={'workId':ID,'title':'一分钟看星空','duration':60.95}
    for value in [{'gid':'12345678901234001'},{'title':'同标题续集'},{'title':''}]:
        assert match(a=value)=={} and match(b=value)=={}
    for value in [{'isPreview':True},{'is_pay':1},{'permissions':{'canDownload':False}},
                  {'needLogin':True},{'allow_download':False}]:
        assert 'restricted' in match(a=value) and 'restricted' in match(b=value)
    assert 'restricted' in match(b={'diversionControlV2':{'singleRiskControl':1}})
    assert not match(a={'duration':1900})
    assert not match(a={'duration':0})
    assert not match(b={'videoDuration':59})
    assert not match(b={'videoDuration':'NaN'})
    assert not match(a={'duration':7221},b={'videoDuration':7221})
    assert not match(a={'duration':float('inf')})
    assert not match(a={'duration':'broken'})
    assert publishers.corresponding_news('123', '', '')=='{}'
