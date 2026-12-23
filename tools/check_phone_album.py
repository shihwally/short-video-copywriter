"""Strict checks for phone-mode download to MediaStore and subsequent offline playback.

Run from the project root with python -m tools.check_phone_album <manifest>.
The test runner writes private files under .qa/direct. A manifest names a single build,
its acquisition runs (each sample with a public host/category only), and a mapping
from acquisition run to flight-mode replay run. Debug evidence is never a release.
"""
from pathlib import Path
from datetime import datetime
import json
import math
import re

from tools import check_direct_downloads as direct

FILES = 'downloader-api.bhwa233.com'
JOB = 'save.brianrianrehan.com'
HD = 'krypt-media-api.onrender.com'
VIMEO = 'clipforge-production-c07ae792.up.railway.app'
JOB_SITES = {'YouTube', 'TikTok', 'Facebook', 'Instagram', 'Pinterest'}
POST_FILES = 'www.socialdownloader.space'
DOUBLE_CHECK = {'X': 'api.fxtwitter.com', 'Reddit': 'dl-reddit.com', 'Dailymotion': FILES}
SERVICES = {
    '微信视频号': ('v.mtotech.com', 'finder.video.qq.com'),
    'Facebook': ('backend1.tioo.eu.org', 'd.rapidcdn.app'),
    'Reddit': ('dl-reddit.com', 'dl-reddit.com'),
    'X': ('api.fxtwitter.com', 'video.twimg.com'),
    'YouTube': (FILES, 'googlevideo.com'),
    **{name: (FILES, FILES) for name in ('Threads', 'TikTok', 'Pinterest', 'Instagram', 'Twitch', 'Vimeo', 'Dailymotion')},
}


def valid_route(site, row):
    if row.get('autoSaveConfirmed') is not True or row.get('manualSaveClicked') is not False:
        return False
    if row.get('route') == 'direct-to-album':
        return not any(row.get(k) for k in ('provider', 'mediaHost', 'approved', 'providerConfirmed',
                                              'also', 'secondaryConfirmed', 'temporaryFileNotice', 'selectedHD', 'omegaNotice'))
    if row.get('route') != 'public-link-assist' or site not in SERVICES:
        return False
    if not all(row.get(k) is True for k in ('permissionScreen', 'approved', 'providerConfirmed')):
        return False
    if row.get('directPreviewOnly' if site == '微信视频号' else 'connectionFailure') is not True:
        return False
    pair = (row.get('provider'), row.get('mediaHost'))
    if pair != (HD, HD) and (row.get('omegaNotice') or row.get('selectedHD')):
        return False
    if pair == (POST_FILES, POST_FILES):
        return (site in DOUBLE_CHECK and row.get('also') == DOUBLE_CHECK[site]
                and row.get('secondaryConfirmed') is True and row.get('canonicalChecked') is True
                and not row.get('temporaryFileNotice'))
    if row.get('also') or row.get('secondaryConfirmed'):
        return False
    if pair == (HD, HD):
        return (site == 'YouTube' and row.get('canonicalChecked') is True
                and row.get('temporaryFileNotice') is True and row.get('omegaNotice') is True
                and row.get('selectedHD') is True and not row.get('quality'))
    if pair == (VIMEO, VIMEO):
        return (site == 'Vimeo' and row.get('canonicalChecked') is True
                and row.get('temporaryFileNotice') is True)
    if pair == (JOB, JOB):
        return (site in JOB_SITES and row.get('canonicalChecked') is True
                and row.get('temporaryFileNotice') is True)
    return SERVICES[site] == pair and not row.get('temporaryFileNotice')


def valid_playback(row, playback, restored, artifact):
    if not isinstance(artifact, str) or not re.fullmatch('[a-f0-9]{64}', artifact):
        return False
    if not re.fullmatch('[a-f0-9]{64}', str(row.get('sha256', ''))):
        return False
    if (playback.get('source') != 'MediaStore' or playback.get('build') != artifact
            or playback.get('run') != row.get('runId') or playback.get('sample') != row.get('case')
            or playback.get('sha256') != row['sha256'] or row.get('avd') not in direct.AVDS
            or playback.get('avd') != row['avd'] or restored.get('avd') != row['avd']
            or restored.get('restored') is not True):
        return False
    if any(playback.get(k) is not True for k in ('passed', 'offline', 'offlineAtEnd',
                                                 'albumHashMatch', 'seekAdvanced')):
        return False
    try:
        times = [datetime.fromisoformat(t) for t in (row['finishedAt'], playback['startedAt'],
                                                      playback['finishedAt'], restored['at'])]
        if not all(t.tzinfo for t in times) or times != sorted(times):
            return False
        duration = row['duration']
        start, seek, end, label = (playback[k] for k in ('firstSeconds', 'positionAfterSeek',
                                                        'afterResume', 'durationLabel'))
        if not all(type(x) in (float, int) and math.isfinite(x) for x in (duration, start, seek, end, label)):
            return False
        return (duration > 0 and abs(duration - label) < 2 and 0 <= start < seek < end <= duration + 2
                and .4 * duration <= seek <= .85 * duration + 1)
    except (KeyError, ValueError, TypeError, OverflowError):
        return False


def inspect(config, qa=direct.QA):
    artifact = config['artifact']
    if not isinstance(artifact, str) or not re.fullmatch('[a-f0-9]{64}', artifact):
        raise ValueError('Missing app digest')
    rows = direct.inspect(config, qa)
    for record in rows:
        run, sample = record['run'], record['sample']
        folder = qa / ('check-' + run)
        env = direct.read(folder / 'environment.json')
        row = direct.read(folder / 'live' / (sample + '.json'))
        record['download'] = record['state']
        record['offline'] = False
        record['debug'] = any(s.get('debug') is not False for s in (env, row))
        if any(s.get('usesWindowsNetworking') or s.get('eligible') is False for s in (env, row)):
            record['state'] = 'unverified'
        if record['state'] not in ('verified', 'quiet'):
            continue
        if not valid_route(record['site'], row):
            record['state'] = 'unverified'
            continue
        replay = config.get('replay', {}).get(run, '')
        if not re.fullmatch('[a-z0-9_]+', replay):
            record['state'] = 'unverified'
            continue
        folder = qa / ('check-' + replay)
        play, reset = folder / (sample + '.json'), folder / '_restored.json'
        if play.is_file() and reset.is_file():
            record['offline'] = valid_playback(row, direct.read(play), direct.read(reset), artifact)
        if not record['offline']:
            record['state'] = 'unverified'
    return rows


def release_ready(rows):
    return (bool(rows) and all(r.get('debug') is False and r['site'] in direct.VIDEO for r in rows)
            and direct.release_ready(direct.evaluate(rows)))


if __name__ == '__main__':
    import argparse
    parser = argparse.ArgumentParser(description='校验单一版本的独立下载、相册读回和飞行模式播放记录')
    parser.add_argument('manifest', type=Path)
    args = parser.parse_args()
    result = inspect(direct.read(args.manifest))
    eligible = release_ready(result)
    print(json.dumps({'releaseReady': eligible, 'platforms': direct.evaluate(result)}, ensure_ascii=False, indent=2))
    raise SystemExit(0 if eligible else 1)
