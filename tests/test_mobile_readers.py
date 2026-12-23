"""The release archive must match the reviewed on-device readers, including publisher metadata."""
import io
import zipfile
import pytest
from tools import mobile_bundle as bundle


def archive(change):
    data = io.BytesIO()
    source = bundle.ROOT / 'backend/public_media'
    readers = {p.name: p.read_bytes() for p in source.glob('wenan_*.py')}
    pub = 'wenan_publishers.py'
    if change == 'missing':
        del readers[pub]
    if change == 'modified':
        readers[pub] += b'\n'
    if change == 'extra':
        readers['unknown_module.py'] = b'pass'
    with zipfile.ZipFile(data, 'w') as handle:
        for path, contents in readers.items():
            handle.writestr(path, contents)
        if change == 'duplicate':
            with pytest.warns(UserWarning, match='Duplicate'):
                handle.writestr(pub, readers[pub])
    outer = io.BytesIO()
    with zipfile.ZipFile(outer, 'w') as apk:
        apk.writestr('assets/platforms.json', (bundle.ROOT / 'web/platforms.json').read_bytes())
        apk.writestr('assets/chaquopy/app.imy', data.getvalue())
    return zipfile.ZipFile(outer)


def test_full_reader_set():
    with archive(None) as apk:
        bundle.check_reader(apk)


@pytest.mark.parametrize('change', ['missing', 'modified', 'extra', 'duplicate'])
def test_refuse_unreviewed_reader_bundle(change):
    with archive(change) as apk, pytest.raises(AssertionError):
        bundle.check_reader(apk)
