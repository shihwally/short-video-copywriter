"""Publisher metadata for single, public works. No script evaluation or credential handling."""
import html
import json
import re
from html.parser import HTMLParser
from urllib.parse import parse_qs, unquote, urlsplit

if __package__:
    from . import wenan_sources as src
else:
    import wenan_sources as src


class Article(HTMLParser):
    """Locate real article frames. Ignore sidebars, thumbnails, commented examples and Channels cards."""
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.depth = 0
        self.frames = []
        self.cards = False

    def handle_starttag(self, tag, attrs):
        info = dict(attrs)
        if tag == 'div' and (self.depth or info.get('id') == 'js_content'):
            self.depth += 1
        if not self.depth:
            return
        if tag == 'mp-common-videosnap':
            self.cards = True
        if tag == 'iframe' and info.get('data-mpvid'):
            vid = info['data-mpvid']
            dest = src.safe_source(info.get('data-src'), 'https://mp.weixin.qq.com/')
            u = urlsplit(dest)
            if (not re.fullmatch(r'[\w-]{6,70}', vid, re.ASCII) or u.hostname != 'mp.weixin.qq.com'
                    or u.path != '/mp/readtemplate' or parse_qs(u.query).get('vid') != [vid]):
                raise src.Restricted('文章中的视频编号不匹配，请重新复制原文链接。')
            if vid not in self.frames:
                self.frames.append(vid)

    def handle_endtag(self, tag):
        if tag == 'div' and self.depth:
            self.depth -= 1


# Only accept the publisher's data literals. The protocol-normalization expression is a
# static suffix of a literal. Anything executable or an unknown expression rejects the list.
_LITERAL = re.compile(
    r"""\s*(?:([{}\[\],:])|([a-zA-Z_]\w{0,60})(?=\s*:)|"""
    r"""'((?:[^'\\]|\\.)*)'(?:\s*\*\s*1\s*\|\|\s*0|\s*\|\|\s*'')?|"""
    r"""\(\s*'((?:[^'\\]|\\.)*)'\s*\)\.replace\(\s*/\^http\(s\?\):/\s*,\s*location\.protocol\s*\))""")
_ESCAPED = re.compile(r"""\\(?:x([0-9a-fA-F]{2})|u([0-9a-fA-F]{4})|(['"\\/]))""")


def _literal(text):
    result = []
    pos = depth = 0
    for _ in range(16000):
        match = _LITERAL.match(text, pos)
        if not match:
            return []
        pos = match.end()
        symbol, key, field, address = match.groups()
        if symbol:
            if symbol in ']}':
                if result and result[-1] == ',':
                    result.pop()
                depth -= 1
            if symbol in '[{':
                depth += 1
                if depth > 7:
                    return []
            result.append(symbol)
            if not depth:
                if symbol != ']' or not re.match(r'\s*;', text[pos:]):
                    return []
                def unique(entries):
                    data = dict(entries)
                    if len(data) != len(entries):
                        raise src.Restricted('文章视频信息重复，请重新打开原文。')
                    return data
                return src.array(json.loads(''.join(result), object_pairs_hook=unique))
        else:
            value = key if key is not None else (address if address is not None else field)
            if len(value) > 16384:
                return []
            value = _ESCAPED.sub(lambda m: m[3] or chr(int(m[1] or m[2], 16)), value)
            result.append(json.dumps(value))
    return []


def wechat_article(url, page, out, selected_id=''):
    u = urlsplit(url)
    if u.hostname != 'mp.weixin.qq.com' or not re.fullmatch(r'/s(?:/[\w-]+)?/?', u.path):
        return
    # A Channels link card is not the embedded article video itself.
    if 'data-mpvid' not in page or 'videoPageInfos' not in page:
        return
    article = Article()
    article.feed(page)
    article.close()
    if not article.frames or article.cards:
        return
    if re.search(r"""\b(?:is_paid|is_pay|is_preview|disable_download|no_download)\b['"]?\s*[:=]\s*['"]?(?:1|true)\b""", page, re.I):
        raise src.Restricted(src.BLOCKED)
    markers = list(re.finditer(r'\b(?:var\s+|window\.)videoPageInfos\s*=\s*(?=\[)', page))
    if len(markers) != 1:
        return
    records = _literal(page[markers[0].end():][:262144])
    if selected_id and selected_id not in article.frames:
        raise src.Restricted('原文中的视频已变更，请重新选择。')
    if len(article.frames) > 1 and not selected_id:
        if len(article.frames)>30:
            raise src.Restricted('单篇文章最多选择 30 段视频，请分享单独一段。')
        options = []
        for index, video_id in enumerate(article.frames, 1):
            one = src.empty()
            try:
                article_item(records, video_id, one)
                if src.choices(one):
                    options.append(dict(id=video_id, number=index, seconds=round(one['duration'])))
            except src.Restricted:
                continue
        if not options:
            raise src.Restricted('文章中没有可保存的独立视频。')
        out['articleChoices'] = options
        return
    article_item(records, selected_id or article.frames[0], out)
    if selected_id and not out['formats']:
        raise src.Restricted('原文中的这段视频暂不可用，请重新选择。')


def article_item(records, video_id, out):
    selected = [v for v in records if src.at(v, 'video_id') == video_id]
    if len(selected) != 1:
        return
    item = selected[0]
    src.check(item)
    if item.get('is_mp_video') != '1' or any(item.get(k) != '0' for k in (
            'is_mp_video_delete', 'mp_video_overseas_limit', 'is_mp_video_forbid',
            'is_mp_video_urgent_state', 'is_appmsg_unauthorized', 'is_mp_video_waiting')):
        raise src.Restricted(src.BLOCKED)
    for rendition in src.array(item.get('mp_video_trans_info')):
        data = src.obj(rendition)
        src.check(data)
        address = src.safe_source(html.unescape(src.plain(data.get('url'), 4097)))
        host = urlsplit(address)
        length = src.num(data.get('duration_ms')) / 1000
        size = src.num(data.get('filesize'))
        if (host.hostname != 'mpvideo.qpic.cn' or not host.path.endswith('.mp4')
                or length <= 0 or size <= 0 or not src.num(data.get('height'))):
            continue
        if out['formats'] and abs(out['duration'] - length) > 1:
            raise src.Restricted('文章视频的各清晰度时长不一致，无法确认正片。')
        out['duration'] = length
        src.offer(out, address, {'size':size,'height':data['height']})


def corresponding_news(identity, source_html, mobile_html):
    """Check the public publisher pair before asking for a rendition of that item.
    No third-party search, title-only lookup, or use of opaque player payloads.
    """
    try:
        if not re.fullmatch(r'[1-9]\d{14,21}', identity, re.ASCII):
            return '{}'
        state = next(src.values(source_html, r'window\._SSR_DATA\s*=\s*'), {})
        video = src.obj(src.at(state, 'data', 'storeState', 'detail', 'videoData', 'result'))
        element = re.search(r"""<script\b[^>]*\bid=["']RENDER_DATA["'][^>]*>([^<]+)</script\s*>""",
                            mobile_html, re.I)
        if not element or str(video.get('gid')) != identity:
            return '{}'
        news = src.obj(src.at(json.loads(unquote(element[1].strip())), 'articleInfo'))
        control = src.obj(news.get('diversionControlV2'))
        if str(news.get('gid')) != identity:
            return '{}'
        src.check(video, video.get('permissions'), news, news.get('permissions'), control)
        if (control.get('singleRiskControl') or video.get('hide_type') or
                any(src.obj(x).get(k) for x in (video, news) for k in
                    ('isUnplayable','isPreview','is_preview','isBlocked','needLogin','isPay','pay_info'))):
            raise src.Restricted(src.BLOCKED)
        title = src.plain(video.get('title'), 240)
        duration = float(video.get('duration') or 0)
        if (title != src.plain(news.get('title'), 240) or not title or not 0 < duration <= 7200
                or not 0 < float(news.get('videoDuration') or 0) <= 7200
                or abs(float(news['videoDuration']) - duration) > 1.05):
            return '{}'
        return json.dumps({'workId':identity,'title':title,'duration':duration},ensure_ascii=False)
    except src.Restricted as error:
        return json.dumps({'restricted':str(error)}, ensure_ascii=False)
    except (TypeError, ValueError, KeyError, OverflowError, RecursionError):
        return '{}'
