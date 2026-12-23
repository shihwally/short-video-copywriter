"""Synthetic negative tests for the gate. Do not count these as downloaded samples."""
import pytest
from tools import check_phone_album as album

def test_hd_youtube_requires_dedicated_consent_and_an_exact_provider():
    hd = dict(ROW, route='public-link-assist', permissionScreen=True, approved=True, provider=album.HD,
              mediaHost=album.HD, providerConfirmed=True, connectionFailure=True, selectedHD=True,
              omegaNotice=True, temporaryFileNotice=True, canonicalChecked=True)
    assert album.valid_route('YouTube', hd)
    for site in ['Facebook', 'Vimeo', '微信视频号', 'TikTok']:
        assert not album.valid_route(site, hd)
    for key in ('permissionScreen', 'approved', 'providerConfirmed', 'selectedHD', 'omegaNotice', 'temporaryFileNotice',
                'autoSaveConfirmed', 'canonicalChecked', 'connectionFailure'):
        assert not album.valid_route('YouTube', {**hd, key: False})
    for change in (dict(mediaHost='other.example'), dict(provider=album.JOB), dict(also=album.JOB),
                   dict(provider=album.JOB, mediaHost=album.JOB), dict(quality='480p'), dict(manualSaveClicked=True)):
        assert not album.valid_route('YouTube', {**hd, **change})


H = 'b' * 64
ROW = dict(avd='WenanMedia', case='example', runId='trial', sha256='c'*64, duration=24.0,
           finishedAt='2026-12-20T13:00:00+08:00', route='direct-to-album',
           autoSaveConfirmed=True, manualSaveClicked=False)
PLAY = dict(avd=ROW['avd'], run='trial', sample='example', sha256=ROW['sha256'], build=H,
            source='MediaStore', passed=True, offline=True, albumHashMatch=True, offlineAtEnd=True,
            firstSeconds=3, positionAfterSeek=13, afterResume=16, durationLabel=24,
            seekAdvanced=True, startedAt='2026-12-20T13:01:00+08:00', finishedAt='2026-12-20T13:02:00+08:00')
END = dict(avd=ROW['avd'], restored=True, at='2026-12-20T13:03:00+08:00')


def test_only_automatic_album():
    assert album.valid_route('抖音', ROW)
    for delta in (dict(autoSaveConfirmed=False), dict(manualSaveClicked=True), dict(approved=True),
                  dict(provider='unexpected'), dict(route='desktop'), dict(route='public-link-assist')):
        assert not album.valid_route('抖音', {**ROW, **delta})


@pytest.mark.parametrize('name', list(album.SERVICES))
def test_link_approval(name):
    provider, host = album.SERVICES[name]
    row = dict(ROW, route='public-link-assist', permissionScreen=True, provider=provider,
               mediaHost=host, approved=True, providerConfirmed=True, connectionFailure=True, directPreviewOnly=True)
    assert album.valid_route(name, row)
    for delta in (dict(approved=False), dict(mediaHost='wrong.domain'), dict(providerConfirmed=False),
                  dict(permissionScreen=False), dict(provider='other'), dict(autoSaveConfirmed=False),
                  dict(connectionFailure=False, directPreviewOnly=False)):
        assert not album.valid_route(name, {**row, **delta})


@pytest.mark.parametrize('delta', [
    dict(avd='WenanNetworkControl'), dict(run='other'), dict(sample='other'), dict(build='d'*64),
    dict(sha256='d'*64), dict(source='cache'), dict(source='web'), dict(offline=False),
    dict(offlineAtEnd=False), dict(albumHashMatch=False), dict(passed=False), dict(durationLabel=3),
    dict(afterResume=13), dict(afterResume=100), dict(positionAfterSeek=4), dict(firstSeconds=18),
    dict(seekAdvanced=False), dict(startedAt='2026-12-20T12:59:00+08:00'), dict(startedAt='invalid'),
    dict(finishedAt='2026-12-20T13:03:01+08:00'), dict(durationLabel=float('nan')),
])
def test_played_same_album_file_in_airplane_mode(delta):
    assert album.valid_playback(ROW, PLAY, END, H)
    assert not album.valid_playback(ROW, {**PLAY, **delta}, END, H)
    assert not album.valid_playback(ROW, PLAY, {**END, 'restored': False}, H)


def test_never_distribute_a_debug_build():
    sample = [dict(site=s, sample='one', debug=False, state='verified') for s in album.direct.VIDEO]
    assert album.release_ready(sample)
    assert not album.release_ready(sample[1:])
    assert not album.release_ready([{**r, 'debug': True} for r in sample])
    assert not album.release_ready([*sample, dict(site='YouTube', sample='two', debug=False, state='failed')])
    assert not album.release_ready([{**r, 'state': 'quiet'} for r in sample])


def test_vimeo_attachment_requires_user_permission_and_exact_one_recipient():
    row = dict(approved(album.VIMEO), temporaryFileNotice=True)
    assert album.valid_route('Vimeo', row)
    for site in ('YouTube', 'Dailymotion', 'Twitch', '微信视频号'):
        assert not album.valid_route(site, row)
    for delta in (dict(temporaryFileNotice=False), dict(canonicalChecked=False), dict(approved=False),
                  dict(also=album.JOB), dict(secondaryConfirmed=True), dict(connectionFailure=False),
                  dict(mediaHost=album.FILES), dict(provider=album.FILES), dict(manualSaveClicked=True)):
        assert not album.valid_route('Vimeo', dict(row, **delta))


def approved(provider):
    return dict(ROW, route='public-link-assist', provider=provider, mediaHost=provider,
                approved=True, permissionScreen=True, providerConfirmed=True,
                canonicalChecked=True, connectionFailure=True)


@pytest.mark.parametrize('name', sorted(album.JOB_SITES))
def test_bound_download_service(name):
    proof = dict(approved(album.JOB), temporaryFileNotice=True)
    assert album.valid_route(name, proof)
    assert not album.valid_route('微信视频号', proof)
    for change in (dict(temporaryFileNotice=False), dict(mediaHost='elsewhere'), dict(approved=False),
                   dict(canonicalChecked=False), dict(also='unexpected'), dict(secondaryConfirmed=True),
                   dict(connectionFailure=False), dict(route='direct-to-album')):
        assert not album.valid_route(name, {**proof, **change})


@pytest.mark.parametrize('name, verifier', list(album.DOUBLE_CHECK.items()))
def test_each_disclosed_recipient(name, verifier):
    proof = dict(approved(album.POST_FILES), also=verifier, secondaryConfirmed=True)
    assert album.valid_route(name, proof)
    assert not album.valid_route('YouTube', proof)
    for change in (dict(secondaryConfirmed=False), dict(also=''), dict(also=album.JOB),
                   dict(canonicalChecked=False), dict(approved=False), dict(connectionFailure=False),
                   dict(autoSaveConfirmed=False), dict(mediaHost=verifier), dict(providerConfirmed=False)):
        assert not album.valid_route(name, {**proof, **change})
