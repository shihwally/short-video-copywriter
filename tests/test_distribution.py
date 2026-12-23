"""Invariants for the public source tree and optional model restoration."""
from pathlib import Path
import json
import re

BASE=Path(__file__).resolve().parents[1]


def test_public_source_does_not_require_private_inputs():
    assert not any((BASE/'web').glob("sponsor-*"))
    cfg=(BASE/'android/app/build.gradle').read_text("utf8")
    assert "WENAN_SUPPORT_ASSETS" in cfg and "if (privateArt)" in cfg
    assert "web/sponsor-*" in (BASE/'.gitignore').read_text("utf8")


def test_version_and_optional_model():
    android=(BASE/'android/app/build.gradle').read_text("utf8")
    ver=re.search(r'versionName "([.0-9]+)"',android)[1]
    assert f"const appVersion='{ver}'" in (BASE/'web/account.js').read_text("utf8")
    index=json.loads((BASE/'android/app/src/main/assets/mobile_models.json').read_text("utf8"))
    assert index['translate/madlad.gguf']==[1858129696,'fa4f14073b53bdadfa843cd986dc7e778cff2d65298fdb83b1fb5c6dcd0085d6']
    assert f"/releases/download/v{ver}/madlad400-3b-mt-q4_k_m.gguf" in (BASE/'web/phone.js').read_text('utf8')


def test_community_form_paths():
    js=(BASE/'web/account.js').read_text("utf8")
    assert "https://github.com/shihwally/short-video-copywriter" in js
    assert js.count('/issues/new?template=')==2
    for name in ('bug.yml','question.yml'):
        assert '/issues/new?template='+name in js
        assert 'assignees:' in (BASE/'.github/ISSUE_TEMPLATE'/name).read_text('utf8')
