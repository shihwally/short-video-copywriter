"""Plain, public post metadata. Shared by the desktop and the packaged Android interpreter.

The reader never evaluates page scripts. A thumbnail, embed URL, profile and login prompt
are not media. The actual transfers always use the host application's bounded reader.
"""
import json
import re
from urllib.parse import parse_qs, unquote, urljoin, urlsplit

LIMIT = 1 << 30
BLOCKED = '作品不允许保存，或需要在来源平台授权。请从来源应用导入已获准保存的文件。'
APP_ONLY = '这条笔记只允许在小红书 App 内查看。请在小红书使用「保存到相册」，再从这里导入。'
LOGIN = '来源平台要求登录或确认访问权限。请使用来源应用提供的下载功能，再导入本地视频。'
NO_VIDEO = '这条分享没有返回可下载的视频，请确认作品仍公开、允许保存，或从相册导入。'


class Restricted(ValueError):
    """Final response: do not fall through to another reader for restricted works."""


def match(url, providers):
    host = (urlsplit(url).hostname or '').lower().rstrip('.')
    if '微信视频号' in providers and host == 'weixin.qq.com' and urlsplit(url).path.startswith('/sph/'):
        return '微信视频号'
    for label, domains in providers.items():
        if any(host == d or host.endswith('.' + d) for d in domains):
            return label
    return ''


def one_url(text):
    found = re.search(r'''https?://[^<>\s"'　、。，【】「」『』《》“”‘’！；（）]+''', text or '', re.I)
    if not found:
        raise ValueError('没有找到网址，请粘贴完整分享链接。')
    return found[0].rstrip('.,;!！）):？】」》’”]')


def safe_source(raw, origin=''):
    if not isinstance(raw, str) or not raw or len(raw) > 4096:
        return ''
    raw = raw.strip()
    if re.search(r'[\x00-\x20\\]', raw):
        return ''
    try:
        if raw.startswith('//'):
            raw = 'https:' + raw
        url = urljoin(origin, raw) if origin else raw
        u = urlsplit(url)
        if not u.hostname or u.scheme not in ('http', 'https') or u.username is not None or u.password is not None:
            return ''
        if u.port is not None and u.port != (443 if u.scheme == 'https' else 80):
            return ''
        if u.scheme == 'http':
            url = 'https://' + u.netloc.removesuffix(':80') + (u.path or '/') + ('?' + u.query if u.query else '')
        return url.split('#', 1)[0]
    except (UnicodeError, ValueError):
        return ''


def plain(value, length=40000):
    return value.strip()[:length] if isinstance(value, str) else ''


def obj(x):
    return x if isinstance(x, dict) else {}


def array(x):
    return x[:360] if isinstance(x, list) else []


def num(x):
    try:
        return max(0, int(float(x)))
    except (ValueError, OverflowError, TypeError):
        return 0


def at(item, *keys):
    for k in keys:
        item = obj(item).get(k)
    return item


def check(*objects):
    for item in objects:
        if not isinstance(item, dict):
            continue
        if any(str(item.get(k)).lower() in ('true', '1', 'yes') for k in (
            'is_private', 'isPrivate', 'privateVideo', 'is_delete', 'isDeleted', 'is_block',
            'is_prohibited', 'is_drm', 'isDRM', 'has_drm', 'hasDRM', 'prevent_download',
            'preventDownload', 'disableDownload', 'downloadDisabled', 'forbidDownload',
            'noDownload', 'isPaid', 'paywall', 'is_pay', 'isLive', 'is_live', 'isLiveContentNow'
        )):
            raise Restricted(BLOCKED)
        if any(str(item.get(k)).lower() in ('false', '0', 'no') for k in (
            'can_download', 'allow_download', 'canDownload', 'allowDownload', 'downloadAllowed',
            'enableDownload', 'canSave', 'allowSave', 'allowSaveVideo', 'canSaveVideo'
        )):
            raise Restricted(BLOCKED)
        if item.get('availability') in ('private', 'subscriber_only', 'premium_only', 'needs_auth') or item.get('live_status') in ('is_live','is_upcoming'):
            raise Restricted(BLOCKED)


def values(page, expr):
    """Only the JSON payload which begins immediately after a known assignment."""
    decoder = json.JSONDecoder()
    for i, m in enumerate(re.finditer(expr, page, re.I)):
        if i >= 5:
            return
        src = page[m.end():].lstrip()
        if not src.startswith('{'):
            continue
        try:
            data, _ = decoder.raw_decode(src)
        except (ValueError, RecursionError):
            # Some state documents contain undefined where JSON expects null.
            # Never pass the document to a JS interpreter or replace text inside strings.
            if 'undefined' not in src:
                continue
            try:
                src = re.sub(r'"[^"\\]*(?:\\.[^"\\]*)*"|(?<=[\[,:])\s*undefined(?=\s*[,}\]])',
                             lambda x: x[0] if x[0].startswith('"') else 'null', src)
                data, _ = decoder.raw_decode(src)
            except (ValueError, RecursionError):
                continue
        if isinstance(data, dict):
            yield data


def empty():
    return dict(title='', description='', formats=[], images=[])


def offer(out, url, details=None, *, mode='both', origin='', ext='mp4', quality=0):
    details = obj(details)
    if details.get('has_drm') or details.get('drmFamilies') or details.get('drm') or details.get('drmTrackType'):
        return
    check(details)
    u = safe_source(url, origin)
    if not u or len(out['formats']) >= 100:
        return
    kind = 'm3u8_native' if '.m3u8' in urlsplit(u).path.lower() else 'https'
    if any(v['url'] == u for v in out['formats']):
        return
    out['formats'].append(dict(url=u, protocol=kind, ext=ext,
        vcodec='none' if mode == 'audio' else str(details.get('codecs') or details.get('videoCodec') or 'unknown')[:80],
        acodec='none' if mode == 'video' else 'unknown',
        height=num(details.get('height') or details.get('videoHeight') or quality),
        filesize=num(details.get('size') or details.get('contentLength') or details.get('fileSize')),
        tbr=num(details.get('bitrate') or details.get('bandwidth') or details.get('avgBitrate'))))


def red_note(url, page, out):
    path = urlsplit(url).path
    if path.startswith('/404/') or '当前内容仅支持在小红书' in page:
        raise Restricted(APP_ONLY if '仅支持在小红书' in page else '笔记无法公开访问，请确认分享地址没有过期。')
    if path in ('','/','/explore','/explore/') and not parse_qs(urlsplit(url).query).get('noteId'):
        raise Restricted('小红书返回了首页，没有找到原笔记。请重新复制完整的分享内容。')
    wanted = re.search(r'/(?:explore|discovery/item|notes?|user/profile/[^/]+)/([a-f0-9]{16,32})(?:/|$)', path, re.I)
    for data in values(page, r'(?:window\.)?__(?:INITIAL_STATE|INITIAL_SSR_STATE|INITIAL_DATA)__\s*=\s*'):
        details = obj(at(data, 'note', 'noteDetailMap'))
        current = (wanted[1] if wanted else str(at(data, 'note', 'currentNoteId') or at(data, 'note', 'firstNoteId') or ''))
        primary = details.get(current) if current else (next(iter(details.values())) if len(details) == 1 else {})
        for note in (at(primary, 'note'), at(data, 'noteData', 'data', 'noteData'),
                     at(data, 'noteData', 'note'), at(data, 'note', 'noteDetail'), data.get('noteData')):
            if not isinstance(note, dict) or not note:
                continue
            ident = str(note.get('noteId') or note.get('id') or '')
            if ident and current and ident.lower() != current.lower():
                continue
            video = obj(note.get('video'))
            media = obj(video.get('media'))
            check(note, note.get('interactInfo'), note.get('permissions'), video, video.get('consumer'), media)
            out.update(title=plain(note.get('title'), 240), description=plain(note.get('desc')))
            if video or note.get('type') in ('video', 'VIDEO'):
                for stream in (media.get('stream'), video.get('stream'), video.get('streamInfo')):
                    for codec in ('h264', 'h265', 'av1', 'h266'):
                        for spec in array(at(stream, codec)):
                            spec = obj(spec)
                            for u in [spec.get('masterUrl'), spec.get('url'), *array(spec.get('backupUrls'))[:3]]:
                                offer(out, u, spec)
                for bucket in (video, media):
                    for key in ('downloadUrl', 'playUrl', 'masterUrl', 'url'):
                        offer(out, bucket.get(key), bucket)
            elif note.get('type') in ('normal', 'image', 'IMAGE', 'NORMAL') or len(array(note.get('imageList'))) > 1:
                for img in array(note.get('imageList'))[:12]:
                    img = obj(img)
                    u = safe_source(img.get('urlDefault') or img.get('url') or img.get('urlPre'))
                    if u and u not in out['images']:
                        out['images'].append(u)
            if out['formats'] or out['images'] or out['title'] or out['description']:
                return


def youtube(url, page, out):
    u = urlsplit(url)
    wanted = (parse_qs(u.query).get('v') or [''])[0]
    short = re.match(r'/(?:shorts/|embed/|live/)?([\w-]{11})/?$', u.path)
    if short:
        wanted = short[1]
    for data in values(page, r'(?:window\.)?ytInitialPlayerResponse\s*=\s*'):
        video = obj(data.get('videoDetails'))
        if wanted and video.get('videoId') and wanted != video['videoId']:
            continue
        status = obj(data.get('playabilityStatus'))
        if status.get('status') in ('LOGIN_REQUIRED','AGE_CHECK_REQUIRED','CONTENT_CHECK_REQUIRED'):
            raise Restricted(LOGIN)
        if status.get('status') and status.get('status') != 'OK':
            raise Restricted('YouTube 提示这个视频当前不可播放，请检查链接、地区及访问权限。')
        check(video, status)
        out.update(title=plain(video.get('title'), 240), description=plain(video.get('shortDescription')))
        streams = obj(data.get('streamingData'))
        if streams.get('licenseInfos'):
            raise Restricted(BLOCKED)
        # Use only complete URLs that the public document explicitly includes.
        for group in ('formats', 'adaptiveFormats'):
            for f in array(streams.get(group)):
                f = obj(f)
                mime = str(f.get('mimeType', ''))
                if not f.get('url') or not mime.startswith(('video/', 'audio/')):
                    continue
                audio = mime.startswith('audio/')
                mode = 'audio' if audio else ('both' if group == 'formats' and f.get('audioQuality') else 'video')
                offer(out, f['url'], f, mode=mode, ext='webm' if 'webm' in mime else ('m4a' if audio else 'mp4'))
        offer(out, streams.get('hlsManifestUrl'))
        out['duration'] = num(video.get('lengthSeconds'))
        return


def bili_mobile(url, page, out):
    """m.bilibili.com supplies one URL list and the duration of the selected episode."""
    u = urlsplit(url)
    ident = re.search(r'/video/(BV[a-zA-Z0-9]+|av\d+)(?:/|$)', u.path, re.I)
    if not ident:
        return
    wanted = ident[1]
    page_num = num((parse_qs(u.query).get('p') or [1])[0])
    for state in values(page, r'(?:window\.)?__INITIAL_STATE__\s*=\s*'):
        video = obj(state.get('video'))
        view = obj(video.get('viewInfo') or state.get('videoData'))
        if not view:
            continue
        bvid = str(view.get('bvid') or video.get('bvid') or '')
        aid = str(view.get('aid') or video.get('avid') or '')
        if wanted != bvid and wanted.lower() != 'av' + aid:
            raise Restricted('网页返回了其他作品，已停止保存。请重新复制这一条视频的分享链接。')
        rights = obj(view.get('rights'))
        check(video, view, rights, view.get('permissions'))
        if str(rights.get('download', 1)).lower() in ('false','0','no') or any(
                str(rights.get(k, 0)).lower() in ('1','true') for k in (
                    'pay','ugc_pay','ugc_pay_preview','arc_pay','no_download','vip_only')):
            raise Restricted(BLOCKED)
        if any(video.get(k) or view.get(k) for k in ('isPreview', 'is_preview', 'isTrial', 'needLogin')):
            raise Restricted('该视频只提供试看或需要登录，未保存不完整的片段。')
        if video.get('p') and num(video.get('p')) != page_num:
            raise Restricted('网页返回的分集与分享地址不符，已停止保存。')
        pages = array(view.get('pages'))
        episode = next((obj(p) for p in pages if num(obj(p).get('page')) == page_num), {})
        if page_num < 1 or (page_num > 1 and not episode):
            raise Restricted('没有找到分享链接指定的分集。')
        duration = num(episode.get('duration') or view.get('duration'))
        out.update(title=plain(view.get('title'),240),description=plain(view.get('desc')),duration=duration)
        urls = array(video.get('playUrlInfo'))
        if len(urls) != 1:
            continue
        item = obj(urls[0])
        check(item)
        if item.get('drmType') or item.get('drm_tech_type'):
            raise Restricted(BLOCKED)
        seconds = num(item.get('length'))/1000
        # On a multi-part mobile page, viewInfo.cid may describe the whole post's
        # first part. Require the actual selection and its length if that happens.
        cid = str(episode.get('cid') or '')
        stream_cid = str(item.get('cid') or video.get('cid') or '')
        if cid and stream_cid and stream_cid != cid:
            raise Restricted('播放器没有返回指定的分集，已停止保存。')
        if cid and view.get('cid') and str(view['cid']) != cid:
            first = obj(pages[0]) if pages else {}
            if not (page_num > 1 and str(view['cid']) == str(first.get('cid'))
                    and num(video.get('p')) == page_num and duration and seconds):
                raise Restricted('未返回指定分集的正片，已停止保存。')
        if duration and seconds and abs(seconds-duration) > max(2.5,duration*.025):
            raise Restricted('平台只返回了部分视频，已停止保存。')
        for source in [item.get('url'), *array(item.get('backup_url'))[:3]]:
            offer(out, source, item)
        if out['formats']:
            return


def bilibili(page, out):
    for data in values(page, r'(?:window\.)?__playinfo__\s*=\s*'):
        info = obj(data.get('data') or data.get('result'))
        check(info)
        if info.get('is_preview') or info.get('isPreview'):
            raise Restricted('该视频仅返回试看内容，未保存不完整的片段。')
        dash = obj(info.get('dash'))
        for group in ('video', 'audio'):
            for f in array(dash.get(group)):
                f = obj(f)
                if f.get('drm_tech_type') or f.get('drmType'):
                    continue
                for url in [f.get('baseUrl') or f.get('base_url'), *array(f.get('backupUrl') or f.get('backup_url'))[:1]]:
                    offer(out, url, f, mode=group, ext='mp4' if group=='video' else 'm4a')
        durl = array(info.get('durl'))
        if len(durl) == 1:
            offer(out, obj(durl[0]).get('url'), durl[0])
        if out['formats']:
            out['duration'] = num(dash.get('duration') or num(info.get('timelength'))/1000)
            return


def kuaishou_share(url, page, out):
    """Mobile shares put a single primary photo in INIT_STATE alongside feed suggestions."""
    u = urlsplit(url)
    query = parse_qs(u.query)
    wanted = str((query.get('shareObjectId') or query.get('photoId') or [''])[0])
    for state in values(page, r'(?:window\.)?\bINIT_STATE\s*=\s*'):
        hits = []
        for record in list(state.values())[:60]:
            if not isinstance(record, dict) or record.get('result') not in (1, '1', None):
                continue
            photo = obj(record.get('photo'))
            if not photo:
                continue
            actual = str(photo.get('photoId') or '')
            if not actual or (wanted and actual != wanted):
                continue
            if not wanted and actual not in u.path.split('/'):
                continue
            hits.append((record, photo))
        if len(hits) != 1:
            continue
        record, photo = hits[0]
        check(record, photo, photo.get('permissions'), photo.get('videoControl'), photo.get('manifest'))
        if photo.get('photoStatus') not in (0, '0', None) or photo.get('isPreview'):
            raise Restricted(BLOCKED)
        if photo.get('singlePicture') or photo.get('photoType') in ('IMAGE','ATLAS'):
            return
        out.update(description=plain(photo.get('caption')),duration=num(photo.get('duration'))/1000)
        for spec in array(photo.get('mainMvUrls')):
            spec = obj(spec)
            offer(out, spec.get('url'), spec, quality=num(photo.get('height')))
        if out['formats']:
            return


def haokan(url, page, out):
    u = urlsplit(url)
    wanted = (parse_qs(u.query).get('vid') or [u.path.rstrip('/').rsplit('/',1)[-1]])[0]
    if not wanted.isdigit():
        return
    for data in values(page, r'(?:window\.)?__PRELOADED_STATE__\s*=\s*'):
        video = obj(data.get('curVideoMeta'))
        if str(video.get('id') or '') != wanted:
            continue
        check(video, video.get('videoInfoExt'), video.get('permissions'))
        if (video.get('status') not in (0,'0',None) or video.get('ugc_status') not in ('publish','',None)
                or any(video.get(k) not in (None,'',False,0,'0') for k in (
                    'is_pay_column','live_type','rmb_isStopOnline','limitPlayType','video_rejectType'))
                or video.get('is_free') in (False,0,'0')):
            raise Restricted(BLOCKED)
        out.update(title=plain(video.get('title'),240), description=plain(video.get('description')),
                   duration=num(video.get('duration')))
        for fmt in array(video.get('clarityUrl')):
            fmt = obj(fmt)
            offer(out, fmt.get('url'), fmt, quality=num(fmt.get('rank')))
        for name in ('html5_playurl','playurl'):
            offer(out, video.get(name), video)
        if out['formats']:
            return


def short_posts(url, page, platform, out):
    if platform == 'TikTok':
        for data in values(page, r"""<script\b[^>]*\bid=["']__UNIVERSAL_DATA_FOR_REHYDRATION__["'][^>]*>"""):
            item = obj(at(data, '__DEFAULT_SCOPE__', 'webapp.video-detail','itemInfo','itemStruct'))
            video = obj(item.get('video'))
            check(item, video, item.get('videoControl'))
            out['description'] = plain(item.get('desc'))
            offer(out, video.get('downloadAddr') or video.get('playAddr'), video)
    if platform == '快手':
        kuaishou_share(url, page, out)
        if out['formats']:
            return
        for data in values(page, r'(?:window\.)?__(?:APOLLO_STATE|INITIAL_STATE)__\s*=\s*'):
            detail = obj(data.get('defaultClient') or data)
            targets = [at(data, 'photo', 'photo'), data.get('photo'), at(data, 'visionVideoDetail', 'photo')]
            for k, v in list(detail.items())[:150]:
                if k.startswith('VisionVideoDetailGraphQl:') or k.startswith('VideoDetail:'):
                    targets.append(at(v, 'photo'))
                if k.startswith('VideoPhoto:') and k.split(':')[-1] in urlsplit(url).path.split('/'):
                    targets.append(v)
            for photo in targets:
                photo = obj(photo)
                if not photo:
                    continue
                check(photo)
                out['description'] = plain(photo.get('caption'))
                for key in ('photoUrl', 'playUrl', 'videoUrl'):
                    offer(out, photo.get(key), photo)
                for spec in array(photo.get('mainMvUrls')):
                    offer(out, obj(spec).get('url'), spec)
                if out['formats']:
                    return


def acfun(url, page, out):
    info = next(values(page, r'window\.videoInfo\s*=\s*'), {})
    expected = re.search(r'(?:/ac|[?&]ac=)(\d+)',url,re.I)
    if not info or (expected and info.get('id') and str(info['id']) != expected[1]):
        return
    check(info, info.get('currentVideoInfo'))
    out.update(title=plain(info.get('title'),240),description=plain(info.get('des') or info.get('description')))
    for data in values(page, r'(?:(?:window\.)|\b(?:var|let|const)\s+)playInfo\s*=\s*'):
        check(data)
        for stream in array(data.get('streams')):
            stream=obj(stream)
            check(stream)
            if num(stream.get('durationMillis')):
                out['duration'] = num(stream['durationMillis']) / 1000
            for address in array(stream.get('playUrls'))[:3]:
                offer(out,address,stream)
        if out['formats']:
            return


def vimeo(url, page, out):
    entry = next(values(page, r'window\.playerConfig\s*=\s*'), {})
    info, request = obj(entry.get('video')),obj(entry.get('request'))
    check(entry, info, request, at(entry, 'embed', 'buttons'))
    if not info or (info.get('id') and str(info['id']) not in urlsplit(url).path.split('/')):
        return
    if info.get('privacy') not in (None, 'anybody') or info.get('live_event') or info.get('download') is False:
        raise Restricted(BLOCKED)
    out.update(title=plain(info.get('title'),240), duration=num(info.get('duration')))
    for part in array(at(request,'files','progressive')):
        offer(out,at(part,'url'),part)
    hls=obj(at(request,'files','hls'))
    u=at(hls,'cdns',hls.get('default_cdn'),'url')
    if u and '.m3u8' in u:
        offer(out,u)


def toutiao_item(url, page, out):
    """The mobile document can contain one item with an explicit media list."""
    u = urlsplit(url)
    match_id = re.fullmatch(r'/video/(\d{8,24})/?',u.path)
    if not match_id or u.hostname not in ('m.toutiao.com','www.toutiao.com'):
        return
    m = re.search(r"""<script\b[^>]*\bid=["']RENDER_DATA["'][^>]*>([^<]+)</script\s*>""",page,re.I)
    if not m:
        return
    try:
        data = obj(json.loads(unquote(m[1].strip())))
    except (ValueError, RecursionError):
        return
    item = obj(data.get('articleInfo'))
    if not item:
        return
    if str(item.get('gid') or '') != match_id[1]:
        raise Restricted('头条没有返回原作品，请重新复制完整分享链接。')
    control = obj(item.get('diversionControlV2'))
    check(item, control, item.get('permissions'))
    if control.get('singleRiskControl') or item.get('isUnplayable') or item.get('isPreview'):
        raise Restricted(BLOCKED)
    out.update(title=plain(item.get('title'),240), duration=num(item.get('videoDuration')))
    for entry in array(item.get('playUrlList')):
        if isinstance(entry,str):
            offer(out,entry)
        else:
            entry=obj(entry)
            offer(out,entry.get('url') or entry.get('playUrl'),entry)


def zhihu_item(url, page, out):
    """Read the metadata for one Zvideo. Do not follow cards, authors or related works."""
    u = urlsplit(url)
    match_id = re.fullmatch(r'/(?:api/v4/zvideos|zvideo)/(\d{1,24})/?',u.path)
    if not match_id or (u.hostname or '').lower() not in ('www.zhihu.com','zhihu.com'):
        return
    if not page.lstrip().startswith('{'):
        return
    meta = obj(json.loads(page))
    if str(meta.get('id') or '') != match_id[1]:
        raise Restricted('知乎没有返回这条作品，请核对分享地址。')
    video = obj(meta.get('video'))
    check(meta, video, meta.get('permissions'),video.get('permissions'))
    out.update(title=plain(meta.get('title'),240),description=plain(meta.get('excerpt') or meta.get('description')),
               duration=num(video.get('duration')))
    for spec in list(obj(video.get('playlist')).values())[:24]:
        spec = obj(spec)
        offer(out,spec.get('url') or spec.get('play_url'),spec)


def page_data(platform, url, page, article_video=''):
    result = empty()
    page = page[:6 << 20]
    if platform == '小红书':
        red_note(url, page, result)
    elif platform == 'YouTube':
        youtube(url, page, result)
    elif platform == '哔哩哔哩':
        bili_mobile(url, page, result)
        if not result['formats']:
            bilibili(page, result)
    elif platform == '好看视频':
        haokan(url, page, result)
    elif platform == '知乎':
        zhihu_item(url, page, result)
    elif platform == '今日头条':
        toutiao_item(url, page, result)
    elif platform == '微信公众号':
        if __package__:
            from .wenan_publishers import wechat_article
        else:
            from wenan_publishers import wechat_article
        wechat_article(url, page, result, article_video)
        if result.get('articleChoices') or article_video:
            return result
    elif platform == 'AcFun':
        acfun(url, page, result)
    elif platform == 'Vimeo':
        vimeo(url, page, result)
    elif platform in ('快手', 'TikTok'):
        short_posts(url, page, platform, result)
    if platform in ('Facebook','Instagram') and any(s in urlsplit(url).path for s in ('/accounts/login','/login/','/checkpoint/')):
        raise Restricted(LOGIN)
    if not result['formats'] and not result['images']:
        # Only a single main VideoObject can unambiguously identify a shared video.
        entries = []
        for chunk in re.findall(r"""<script\b[^>]*\btype=["']application/ld\+json["'][^>]*>(.*?)</script\s*>""",page,re.I|re.S)[:14]:
            try:
                data = json.loads(chunk)
            except (ValueError, RecursionError):
                continue
            for block in array(data) or [data]:
                for entry in [block, at(block, 'mainEntity'), at(block,'video'), *array(at(block,'@graph'))]:
                    if at(entry, '@type') == 'VideoObject' and entry.get('contentUrl'):
                        entries.append(entry)
        if len(entries) == 1:
            item = entries[0]
            check(item)
            if item.get('isAccessibleForFree') in (False, 'False', 'false'):
                raise Restricted(BLOCKED)
            offer(result, item.get('contentUrl'), item, origin=url)
            result['title'] = result['title'] or plain(item.get('name'), 240)
            result['description'] = result['description'] or plain(item.get('description'))
    return result


def supported(info):
    info = obj(info)
    check(info)
    if info.get('_type') in ('playlist','multi_video'):
        raise Restricted('请粘贴单个视频的分享地址，暂不批量下载整个频道或播放列表。')
    if num(info.get('duration')) > 7200:
        raise Restricted('一次最多处理两小时的视频。')
    return info


def choices(info, text=False, limit=LIMIT):
    """Return bounded, ordered, complete transfer plans. Never emit a bare adaptive video track."""
    info = supported(info)
    tracks = {'full':[], 'video':[], 'audio':[], 'hls':[]}
    seen = set()
    for f in array(info.get('formats')):
        f = obj(f)
        u = safe_source(f.get('url'))
        ext = str(f.get('ext') or '').lower()
        proto = f.get('protocol', 'https')
        if (not u or u in seen or f.get('has_drm') or f.get('is_drm') or f.get('drm') or
                f.get('fragments') and proto not in ('m3u8','m3u8_native') or f.get('is_live') or f.get('language_preference') == -10):
            continue
        if ext in ('mhtml','jpg','webp','png','gif','html','vtt','json') or f.get('format_note') == 'storyboard':
            continue
        if proto not in ('https','http','m3u8','m3u8_native'):
            continue
        size = num(f.get('filesize') or f.get('filesize_approx'))
        if size > limit:
            continue
        v, a = f.get('vcodec') != 'none', f.get('acodec') != 'none'
        if not v and not a:
            continue
        hls = proto.startswith('m3u8') or urlsplit(u).path.lower().endswith('.m3u8')
        kind = 'hls' if hls else 'full' if v and a else 'video' if v else 'audio'
        if hls and (not v or not a):
            continue
        seen.add(u)
        codec = str(f.get('vcodec') or '').lower()
        height = num(f.get('height'))
        rating = (ext in ('mp4','m4a','m4s'),height <= 1080, min(1080,height),
                  codec.startswith(('avc','h264')), num(f.get('tbr') or f.get('abr')))
        tracks[kind].append((rating, u, size))
    for v in tracks.values():
        v.sort(key=lambda x:x[0], reverse=True)
    plans = []
    def save(kind, x, audio=''):
        plans.append({'kind':kind,'url':x[1],'audio':audio,'height':x[0][2]})
    if text:
        for q in tracks['audio'][:2]:
            save('audio', q)
    for q in tracks['full'][:2]:
        save('full', q)
    if not text and tracks['audio']:
        for v in tracks['video'][:3]:
            audio = next((t for t in tracks['audio'] if t[2] + v[2] <= limit), None)
            if audio:
                save('pair',v,audio[1])
    for q in tracks['hls'][:2]:
        save('hls',q)
    for q in tracks['full'][2:4]:
        save('full',q)
    return plans[:7]


def playlist(base, text):
    """Select one unencrypted on-demand HLS rendition or enumerate its complete segments."""
    if len(text) > 2097152:
        raise ValueError('播放列表过大。')
    lines = [l.strip() for l in text.lstrip('\ufeff').splitlines() if l.strip()]
    if not lines or lines[0] != '#EXTM3U':
        raise ValueError('不是有效的点播播放列表。')
    variants, segments, audio = [], [], {}
    pending, seconds, ready = None, 0., False
    def url(value):
        result=safe_source(value,base)
        if not result:
            raise ValueError('分段链接无效。')
        return result
    def attrs(s):
        return {k:v.strip('"') for k,v in re.findall(r'([A-Z0-9-]+)=("[^"]*"|[^,]*)',s.partition(':')[2])}
    for line in lines[1:]:
        if line.startswith(('#EXT-X-KEY:', '#EXT-X-SESSION-KEY:')):
            if attrs(line).get('METHOD') != 'NONE':
                raise Restricted('该播放列表受保护，不能直接下载。请使用原平台提供的下载功能。')
        elif line.startswith(('#EXT-X-BYTERANGE:', '#EXT-X-PART:', '#EXT-X-GAP','#EXT-X-SKIP:', '#EXT-X-I-FRAMES-ONLY')):
            raise ValueError('这个播放列表缺少可直接合并的完整片段。')
        elif line.startswith('#EXT-X-MEDIA:'):
            entry = attrs(line)
            if entry.get('TYPE') == 'AUDIO' and entry.get('URI') and entry.get('GROUP-ID'):
                group=entry['GROUP-ID']
                if group not in audio or entry.get('DEFAULT') == 'YES':
                    audio[group] = url(entry['URI'])
        elif line.startswith('#EXT-X-STREAM-INF:'):
            pending = attrs(line)
        elif line.startswith('#EXT-X-MAP:'):
            entry=attrs(line)
            if 'BYTERANGE' in entry or not entry.get('URI') or segments:
                raise ValueError('该视频的分段格式暂不支持。')
            segments.append(url(entry['URI']))
        elif line.startswith('#EXTINF:'):
            sec = float(line.split(':',1)[1].split(',',1)[0])
            if not 0 < sec <= 7200:
                raise ValueError('无效的片段长度。')
            seconds += sec
            ready=True
        elif not line.startswith('#'):
            if pending is not None:
                height = num(pending.get('RESOLUTION','').rpartition('x')[-1])
                variants.append(((height<=1080, min(1080,height), num(pending.get('BANDWIDTH'))),url(line),pending.get('AUDIO','')))
                pending=None
            elif ready:
                segments.append(url(line))
                ready=False
            else:
                raise ValueError('无法识别的播放列表。')
        if len(segments)>2049 or seconds>7200.1 or len(variants)>150:
            raise ValueError('视频分段或时长超过本机处理上限。')
    if variants and not segments:
        best=max(variants,key=lambda x:x[0])
        return {'next':best[1], 'audio':audio.get(best[2],'')}
    if not segments or seconds<=0 or ready or pending is not None or variants or '#EXT-X-ENDLIST' not in lines:
        raise ValueError('仅支持已结束、分段完整的公开点播视频。')
    return dict(segments=segments,duration=round(seconds,3))


def hls_json(base, page):
    try:
        data=playlist(base,page)
    except (ValueError, OverflowError) as e:
        data={'error':str(e) if isinstance(e,Restricted) else '播放列表不完整、超出上限或格式不支持。','restricted':isinstance(e,Restricted)}
    return json.dumps(data,ensure_ascii=False)
