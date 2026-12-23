"""Regression coverage for real mobile layouts. All fixtures below are synthetic, never counted as downloads."""
import json

import pytest

from backend.public_media import wenan_sources as sites

CDN = 'https://cdn.example.org/'
KWAI = 'https://v.m.chenzhongtech.com/fw/photo/abc?shareObjectId=7744'
BILI = 'https://m.bilibili.com/video/BV1abcde1234'
HAOKAN = 'https://haokan.baidu.com/v?pd=test&vid=42421'


def page(name, value):
    return 'window.' + name + ' = ' + json.dumps(value) + ';anotherCall();'


def kwai(photo=None, recs=None):
    actual = {'photoId':'7744','photoStatus':0, 'caption':'海岸日落','duration':20233,
              'height':720, 'mainMvUrls':[{'url':CDN+'main.mp4'}], **(photo or {})}
    return page('INIT_STATE', {
        'a':{'result':1,'feeds':recs or [{'photoId':'7744','mainMvUrls':[{'url':CDN+'other.mp4'}]}]},
        'b':{'result':1,'photo':actual}, 'c':{'result':1,'photo':{**actual,'photoId':'1122'}}})


def test_kuaishou_single_shared_id_and_duration():
    data = sites.page_data('快手',KWAI,kwai())
    assert [x['url'] for x in sites.choices(data)] == [CDN+'main.mp4']
    assert data['duration'] == pytest.approx(20.233)
    assert data['description'] == '海岸日落'
    for address in (KWAI.replace('7744','5555'),KWAI.split('?')[0]):
        assert not sites.page_data('快手',address,kwai())['formats']
    assert not sites.page_data('快手',KWAI,kwai({'mainMvUrls':[]}))['formats']
    assert not sites.page_data('快手',KWAI,kwai({'singlePicture':True}))['formats']


@pytest.mark.parametrize('flag', [
    {'photoStatus':1}, {'isPreview':True}, {'permissions':{'canSave':False}},
    {'videoControl':{'allowDownload':False}}, {'manifest':{'hasDRM':True}}])
def test_kuaishou_no_disabled_content(flag):
    with pytest.raises(sites.Restricted):
        sites.page_data('快手',KWAI,kwai(flag))


def bili(rights=None, number=1, length=91322, override=None):
    view = {'bvid':'BV1abcde1234','aid':112, 'cid':800+number, 'duration':2069,
            'pages':[{'page':1,'cid':801,'duration':91},{'page':2,'cid':802,'duration':1978}],
            'rights':{'download':1,'pay':0, **(rights or {})}, **(override or {})}
    return page('__INITIAL_STATE__',{'video':{
        'p':number, 'viewInfo':view,
        'related':{'playUrlInfo':[{'url':CDN+'trailer.mp4'}]},
        'playUrlInfo':[{'url':CDN+'show.mp4','length':length,'backup_url':[CDN+'mirror.mp4']}]}})


def test_bili_uses_exact_episode_and_valid_backups():
    data = sites.page_data('哔哩哔哩',BILI,bili())
    assert [x['url'] for x in sites.choices(data)] == [CDN+'show.mp4',CDN+'mirror.mp4']
    assert data['duration'] == 91
    assert sites.page_data('哔哩哔哩',BILI+'?p=2',bili(number=2,length=1978000))['duration']==1978
    first_cid = bili(number=2, length=1978000, override={'cid':801})
    assert sites.page_data('哔哩哔哩',BILI+'?p=2',first_cid)['duration']==1978
    for mismatch in (first_cid.replace('1978000','91000'), first_cid.replace('1978000','0'),
                     first_cid.replace('"playUrlInfo":','"cid":801, "playUrlInfo":')):
        with pytest.raises(sites.Restricted):
            sites.page_data('哔哩哔哩',BILI+'?p=2',mismatch)
    assert sites.page_data('哔哩哔哩',BILI.replace('BV1abcde1234','av112'),bili())['formats']
    for addr in (BILI+'?p=2',BILI.replace('BV1','BV2')):
        with pytest.raises(sites.Restricted):
            sites.page_data('哔哩哔哩',addr,bili())


@pytest.mark.parametrize('malformed', [
    bili({'download':0}), bili({'pay':1}), bili({'ugc_pay':1}), bili({'ugc_pay_preview':1}),
    bili(length=30000),bili(override={'cid':804}),bili(override={'isPreview':True})])
def test_bili_cannot_fall_through_to_other_readers(malformed):
    with pytest.raises(sites.Restricted):
        sites.page_data('哔哩哔哩',BILI,malformed+'window.__playinfo__={"data":{"durl":[{"url":"https://example.org/preview.mp4"}]}};')


def test_haokan_selected_video():
    def markup(**flags):
        return page('__PRELOADED_STATE__',{'curVideoMeta':{
            'id':'42421','title':'今天的天气','html5_playurl':CDN+'a.mp4','playurl':CDN+'a.mp4',
            'duration':283,'poster':CDN+'p.jpg','clarityUrl':[{'rank':2,'url':CDN+'b.mp4'}],**flags}})
    data = sites.page_data('好看视频',HAOKAN,markup())
    assert data['duration'] == 283 and data['title']=='今天的天气'
    assert [x['url'] for x in sites.choices(data)] == [CDN+'b.mp4',CDN+'a.mp4']
    assert not sites.page_data('好看视频',HAOKAN,markup(id=42))['formats']
    for disabled in ({'is_free':0},{'is_pay_column':'1'},{'status':9},{'permissions':{'allowSave':False}}):
        with pytest.raises(sites.Restricted):
            sites.page_data('好看视频',HAOKAN,markup(**disabled))


def test_only_wechat_video_share_has_short_domain():
    labels={'微信视频号':['channels.weixin.qq.com'],'微信公众号':['mp.weixin.qq.com']}
    assert sites.match('https://weixin.qq.com/sph/PublicClip',labels)=='微信视频号'
    assert not sites.match('https://weixin.qq.com/other/',labels)
    assert not sites.match('https://weixin.qq.com.evil.test/sph/PublicClip',labels)
    assert sites.match('https://mp.weixin.qq.com/s/article',labels)=='微信公众号'


def test_zhihu_json_episode_check():
    url='https://www.zhihu.com/zvideo/30500?share=a'
    item={'id':'30500','title':'流星雨','video':{'duration':53.07, 'playlist':{'sd':{'play_url':CDN+'x.mp4'}}}}
    data=sites.page_data('知乎',url,json.dumps(item))
    assert data['duration']==53 and data['title']=='流星雨' and data['formats'][0]['url']==CDN+'x.mp4'
    for changes in ({'id':'31000'},{'permissions':{'canDownload':False}},{'isPrivate':True}):
        with pytest.raises(sites.Restricted):
            sites.page_data('知乎',url,json.dumps({**item,**changes}))
    assert not sites.page_data('知乎',url.replace('zhihu.com','zhihu.com.test'),json.dumps(item))['formats']


def test_news_share_selects_only_the_requested_article():
    from urllib.parse import quote
    u = 'https://m.toutiao.com/video/1234567890111/'
    def markup(**attrs):
        d = {'articleInfo':{'gid':'1234567890111','videoDuration':13,
             'playUrlList':[{'url':CDN+'clip.mp4'}], **attrs},'relatedInfo':{'playUrlList':[CDN+'wrong.mp4']}}
        return '<script id="RENDER_DATA" type="application/json">'+quote(json.dumps(d))+'</script>'
    assert [f['url'] for f in sites.page_data('今日头条',u,markup())['formats']]==[CDN+'clip.mp4']
    assert not sites.page_data('今日头条',u,markup(playUrlList=None))['formats']
    for flags in ({'gid':'2'}, {'isUnplayable':True}, {'permissions':{'canSave':False}},
                  {'diversionControlV2':{'singleRiskControl':True}}):
        with pytest.raises(sites.Restricted):
            sites.page_data('今日头条',u,markup(**flags))
