"""Validate device-only video downloads using Android UI reports and decoded media.

This command does not install, build, publish or contact anything. It returns nonzero
if public-link coverage or device-side evidence is incomplete. Raw QA content remains
private in .qa/direct. Tests never supply the grade or the platform name.
"""
from pathlib import Path
import hashlib
import json
import math
import re
from urllib.parse import urlsplit
from collections import defaultdict

ROOT = Path(__file__).resolve().parents[1]
QA = ROOT / '.qa' / 'direct'
PRIMARY = ('小红书', 'YouTube', '抖音', '快手', '哔哩哔哩', '微信视频号')
SITES = json.loads((ROOT / 'web' / 'platforms.json').read_text('utf-8-sig'))
VIDEO = [*PRIMARY, *(name for name in SITES if name not in PRIMARY and name != 'SoundCloud')]
AVDS = {'WenanIndependent', 'WenanMedia'}


def load(path):
    return Path(path).read_text(encoding='utf-8-sig')


def read(path):
    return json.loads(load(path))


def sha256(path):
    digest = hashlib.sha256()
    with Path(path).open('rb') as f:
        for block in iter(lambda: f.read(1024 * 1024), b''):
            digest.update(block)
    return digest.hexdigest()


def site_for(url):
    """Classify by the original share host. A third-party MP4 does not become a site download."""
    u = urlsplit(url)
    host = (u.hostname or '').lower().rstrip('.')
    if u.scheme not in ('https','http') or u.username is not None or u.password is not None:
        return ''
    if host == 'weixin.qq.com' and u.path.startswith('/sph/'):
        return '微信视频号'
    return next((name for name, domains in SITES.items()
                 if any(host == d or host.endswith('.' + d) for d in domains)), '')


def same_phone(env, row, artifact):
    if not isinstance(artifact,str) or not re.fullmatch('[0-9a-f]{64}',artifact):
        return False
    if env.get('onDevice') != artifact or env.get('installed',artifact) != artifact:
        return False
    if env.get('avd') not in AVDS or env.get('avd') != row.get('avd'):
        return False
    for state in (env, row):
        if (state.get('mode') != 'phone'
            or any(state.get(k) is not False for k in ('paired','endpointConfigured','systemProxy','adbReverse'))):
            return False
    return (row.get('network') is True and row.get('desktop') is False
            and row.get('submitted') is True and not row.get('uiProblem'))


def file_check(row, media, digest, size):
    """Require a pulled album file, exact digest/length, decodable frames and a completed decode."""
    if not isinstance(digest,str) or not re.fullmatch('[0-9a-f]{64}',digest) or size <= 0:
        return False
    if (row.get('textOnly') or row.get('failure') or row.get('uiProblem')
        or not all(row.get(k) is True for k in ('ok','phoneConfirmed','albumRead','hashMatch','video','fullDecode'))):
        return False
    if any(x.get('sha256')!=digest or x.get('size')!=size for x in (row,media)):
        return False
    return (media.get('fullDecode') is True and media.get('frames',0)>0
            and all(media.get(k,0)>0 and media[k]==row.get(k) for k in ('width','height'))
            and media.get('videoCodec')==row.get('codec') and media.get('duration',0)>0
            and math.isclose(row.get('duration',0),media['duration'],abs_tol=.01))


def has_signal(row, media):
    peak=media.get('maxDB')
    return (row.get('audio') is True and bool(media.get('audioCodec')) and media.get('channels',0)>0
            and isinstance(peak,(int,float)) and math.isfinite(peak) and peak>-90)


def result(env, row, artifact, movie, decode):
    independent=same_phone(env,row,artifact)
    if not independent:
        return 'unverified'
    if not row.get('ok'):
        return 'failed'
    if not movie.is_file() or not decode.is_file():
        return 'unverified'
    media=read(decode)
    if not file_check(row,media,sha256(movie),movie.stat().st_size):
        return 'unverified'
    return 'verified' if has_signal(row,media) else 'quiet'


def evaluate(rows):
    """Return counts by site. Multiple saves or retries of a URL never increase coverage."""
    counts={name:defaultdict(set) for name in VIDEO}
    for row in rows:
        if row['site'] not in counts:
            continue
        b=counts[row['site']]
        b[row['state']].add(row['sample'])
    stats={}
    for name,b in counts.items():
        good=b['verified']
        quiet=b['quiet']-good
        failed=b['failed']-good-quiet
        unknown=b['unverified']-failed-quiet-good
        stats[name]={'submitted':len(good|quiet|failed),'verified':len(good),'quiet':len(quiet),
                     'failed':len(failed),'unverified':len(unknown)}
    return stats


def release_ready(stats):
    # At least one end-to-end non-silent success for every video service. No unknown checks.
    return all(stats.get(name,{}).get('verified',0)>0 and not stats[name].get('unverified')
               and not stats[name].get('failed') for name in VIDEO)


def inspect(config,qa=QA):
    """Use a case catalog with only a public host/path category, never the original query string."""
    rows=[]
    for run,cases in config['runs'].items():
        if not re.fullmatch(r'[a-z0-9_]+',run):
            raise ValueError('Invalid QA run')
        folder=qa/('check-'+run)
        env=read(folder/'environment.json')
        for case,url in cases.items():
            if not re.fullmatch('[a-z0-9_]+',case):
                raise ValueError('Invalid case name')
            path=folder/'live'/(case+'.json')
            record=read(path)
            if record.get('case')!=case or record.get('runId')!=run:
                raise ValueError('Inconsistent ID '+case)
            h=record.get('sha256','')
            if h and not re.fullmatch('[0-9a-f]{64}',h):
                raise ValueError('Invalid media digest')
            state=result(env,record,config['artifact'],path.with_suffix('.mp4'),qa/'decode'/(h+'.json'))
            site=site_for(url)
            rows.append(dict(run=run,site=site,sample=case,state=state))
    return rows


if __name__=='__main__':
    import argparse
    parser=argparse.ArgumentParser(description='复核安卓手机独立下载。全平台未通过时退出码为 1。')
    parser.add_argument('--manifest',type=Path,default=QA/'selection.json')
    args=parser.parse_args()
    config=read(args.manifest)
    rows=inspect(config,args.manifest.parent)
    stats=evaluate(rows)
    for name,score in stats.items():
        print(name,score)
    print('通过有声样片的平台',sum(s['verified']>0 for s in stats.values()),'/',len(stats))
    ready=release_ready(stats)
    print('全部通过' if ready else '未达到全平台交付条件')
    raise SystemExit(0 if ready else 1)
