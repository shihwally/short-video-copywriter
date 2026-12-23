"""These fixtures test the classifier. They supply no live download evidence."""
import pytest

from tools import check_direct_downloads as gate


H='c'*64
ENV=dict(mode='phone', paired=False, endpointConfigured=False, systemProxy=False, adbReverse=False,
         avd='WenanIndependent', onDevice=H, installed=H)
ROW=dict(**ENV, network=True, desktop=False, submitted=True, ok=True, phoneConfirmed=True, albumRead=True,
         hashMatch=True, video=True, audio=True, fullDecode=True, sha256=H, width=640, height=360,
         duration=3.1, codec='h264', size=42000)
MEDIA=dict(sha256=H, width=640, height=360, videoCodec='h264', audioCodec='aac', maxDB=-11,
           frames=90, channels=2, duration=3.1, size=42000, fullDecode=True)


def test_platform_host_must_identify_the_real_service():
    assert len(gate.PRIMARY)==6 and len(gate.VIDEO)==24
    assert gate.site_for('https://weixin.qq.com/sph/example')=='微信视频号'
    assert gate.site_for('https://mp.weixin.qq.com/s/example')=='微信公众号'
    assert gate.site_for('https://www.youtube.com/shorts/abcdefghijk')=='YouTube'
    assert gate.site_for('https://youtu.be/abcdefghijk')=='YouTube'
    for s in ('https://youtu.be.evil.example/a','https://weixin.qq.com/other',
              'https://svs.gsfc.nasa.gov/file.mp4','https://weixin.qq.com.evil.example/sph/example'):
        assert not gate.site_for(s)


def test_exact_phone_build_and_source_are_mandatory():
    assert gate.same_phone(ENV, ROW, H)
    for delta in (dict(mode='auto'), dict(avd='WenanNetworkControl'), dict(systemProxy=True),
                  dict(endpointConfigured=True), dict(paired=True), dict(adbReverse=True)):
        assert not gate.same_phone({**ENV,**delta}, ROW, H)
        assert not gate.same_phone(ENV,{**ROW,**delta},H)
    for delta in (dict(onDevice='b'*64), dict(installed='a'*64)):
        assert not gate.same_phone({**ENV,**delta}, ROW,H)
    for delta in (dict(network=False), dict(desktop=True), dict(submitted=False), dict(uiProblem='interrupted')):
        assert not gate.same_phone(ENV,{**ROW,**delta},H)


@pytest.mark.parametrize('key', ['ok','albumRead','phoneConfirmed','fullDecode','video','hashMatch'])
def test_partial_success_never_passes(key):
    assert gate.file_check(ROW,MEDIA,H,42000)
    assert not gate.file_check({**ROW,key:False},MEDIA,H,42000)
    assert not gate.file_check(ROW,{**MEDIA,'frames':0},H,42000)
    assert not gate.file_check(ROW,{**MEDIA,'duration':1.87},H,42000)
    assert not gate.file_check(ROW,MEDIA,'d'*64,42000)
    assert not gate.file_check(ROW,MEDIA,H,41999)


def test_quiet_files_have_a_separate_classification():
    assert gate.has_signal(ROW, MEDIA)
    for delta in (dict(audioCodec=None),dict(channels=0),dict(maxDB=-91),dict(maxDB=None)):
        assert not gate.has_signal(ROW,{**MEDIA,**delta})


def test_scope_and_repeat_count():
    full=[dict(site=s,sample='demo',state='verified') for s in gate.VIDEO]
    assert gate.release_ready(gate.evaluate(full))
    assert not gate.release_ready(gate.evaluate(full[:6]))
    repeated=[*full,*full,dict(site='小红书',sample='demo',state='failed')]
    assert gate.evaluate(repeated)['小红书']==dict(submitted=1,verified=1,quiet=0,failed=0,unverified=0)
    for k in ('quiet','unverified','failed'):
        other=[dict(site='YouTube',sample='other',state=k)]
        no_youtube=[r for r in full if r['site']!='YouTube']
        assert not gate.release_ready(gate.evaluate(no_youtube+other))
    assert not gate.release_ready(gate.evaluate(full+[dict(site='快手',sample='missing',state='failed')]))
