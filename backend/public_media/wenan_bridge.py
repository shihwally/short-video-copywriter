"""Android public metadata adapter. All transfers go through the app's guarded reader."""
import base64
import io
import json
import os
import sys
import time
from urllib.parse import urlsplit
from urllib.request import Request as CookieRequest
if __package__:
    from . import wenan_sources as sources
else:
    import wenan_sources as sources


def _emit(info, text, label=''):
    info = sources.supported(info)
    return json.dumps(dict(workId=sources.plain(info.get('id'), 80),
                           title=sources.plain(info.get('title'), 240),
                           description=sources.plain(info.get('description')),
                           images=info.get('images') or [],
                           plans=sources.choices(info, text), seconds=sources.num(info.get('duration')),
                           origin=label), ensure_ascii=False)


def page(label, url, html, text, article_video=''):
    try:
        info = sources.page_data(label, url, html, article_video)
        if 'articleChoices' in info:
            return json.dumps(dict(articleChoices=info['articleChoices']), ensure_ascii=False)
        if article_video and not info.get('formats'):
            raise sources.Restricted('原文中的这段视频暂不可用，请重新选择。')
        return _emit(info, text, 'page')
    except sources.Restricted as e:
        return json.dumps({'restricted':str(e)}, ensure_ascii=False)
    except (TypeError, ValueError, RecursionError, KeyError, OverflowError):
        if article_video:
            return json.dumps({'restricted':'无法核对选择的视频，未保存其他文件。'},ensure_ascii=False)
        return '{}'


def library(location):
    # This path is supplied by Java after verifying the packaged wheel, not by a document.
    if location not in sys.path:
        sys.path.insert(0, location)
    os.environ['YTDLP_NO_PLUGINS'] = '1'
    from yt_dlp import YoutubeDL
    from yt_dlp.networking import Request, Response
    from yt_dlp.networking.exceptions import HTTPError, TransportError
    return YoutubeDL, Request, Response, HTTPError, TransportError


class Quiet:
    def debug(self, *_): pass
    def warning(self, *_): pass
    def error(self, *_): pass


def discover(wheel, url, text, reader):
    """Use the embedded library to describe one public item. Never run a downloader."""
    YoutubeDL, Request, Response, HTTPError, TransportError = library(wheel)
    started = time.monotonic()

    class Public(YoutubeDL):
        def urlopen(self, request):
            if time.monotonic() - started > 55:
                raise TransportError('Metadata time limit')
            if isinstance(request, str):
                request = Request(request)
            if not isinstance(request, Request) or request.method not in ('GET', 'POST', 'HEAD'):
                raise TransportError('Unsupported public request')
            address = sources.safe_source(request.url)
            payload = request.data or b''
            if not address or not isinstance(payload, bytes) or len(payload) > (512 << 10):
                raise TransportError('Invalid metadata request')
            ct = request.headers.get('Content-Type', '')
            # Send no platform accounts, custom authorization, forwarded location or user cookies.
            try:
                guest = ''
                if request.method == 'GET' and urlsplit(address).hostname == 'www.toutiao.com':
                    guest = next((c.name+'='+c.value for c in self.cookiejar.get_cookies_for_url(address)
                                  if c.name == 'ttwid' and c.value), '')
                packed = reader.readPublic(request.method, address, ct, base64.b64encode(payload).decode('ascii'),
                                           str(request.headers.get('Referer') or ''), guest)
                data = json.loads(str(packed))
                response = Response(io.BytesIO(base64.b64decode(data['content'])),
                                    data['url'], data['headers'], data['status'])
                if 'Set-Cookie' in data['headers'] and address == 'https://ttwid.bytedance.com/ttwid/union/register/':
                    self.cookiejar.extract_cookies(response, CookieRequest(address))
            except Exception as ex:
                raise TransportError('Cannot read public metadata') from ex
            if not 200 <= response.status < 300:
                raise HTTPError(response)
            return response

    config = dict(quiet=True, no_warnings=True, logger=Quiet(), skip_download=True, noplaylist=True,
                  playlistend=1, socket_timeout=12, retries=0, extractor_retries=0, ignoreerrors=False,
                  geo_bypass=False, cachedir=False, cookiefile=None, cookiesfrombrowser=None, js_runtimes={}, remote_components=set(),
                  enable_file_urls=False, allowed_extractors=['default'], check_formats=False,
                  allow_unplayable_formats=False, compat_opts=set(), proxy='', extract_flat='in_playlist',
                  no_color=True, progress_hooks=[], postprocessors=[], ffmpeg_location='/nonexistent')
    try:
        with Public(config) as ydl:
            info = ydl.extract_info(url, download=False)
            if not isinstance(info, dict) or info.get('_type') in ('url', 'url_transparent'):
                return '{}'
            return _emit(info, text, 'platform')
    except sources.Restricted as e:
        return json.dumps({'restricted':str(e)}, ensure_ascii=False)
    except Exception as e:
        message=str(e).lower()
        if any(k in message for k in ('login required','sign in to','log in to','requires authentication','please log in','private video','not available in your country')):
            return json.dumps({'restricted':sources.LOGIN}, ensure_ascii=False)
        if 'drm protected' in message or 'drm-protected' in message:
            return json.dumps({'restricted':sources.BLOCKED}, ensure_ascii=False)
        # Keep every document, URL and transient query string out of logs and UI messages.
        return json.dumps({'unavailable':type(e).__name__})
