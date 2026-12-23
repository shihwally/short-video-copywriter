"""Acquire the pinned Android build dependencies. Never extract unrelated APK assets."""
import argparse
import hashlib
from pathlib import Path
import tempfile
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parents[1]
LIBS = ROOT / "android/app/libs"
NATIVE = ROOT / "android/app/src/main/jniLibs"
DEPENDENCIES = {
    "ffmpeg-kit-audio-6.0.1.aar": (
        37261319, "9d87c166e5738fdfedad884e878494943e63f8a0c8232d9369e4c2ea1a5a3487",
        "https://repo.maven.apache.org/maven2/io/github/maxrave-dev/ffmpeg-kit-audio/6.0.1/ffmpeg-kit-audio-6.0.1.aar"),
    "sherpa-onnx-2.0.3.aar": (
        52411426, "4c766e2e74c9d33d595338c21fe3b305c73ba45d47e96a235675c33142a2ec50",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.3/sherpa-onnx-2.0.3.aar"),
    "yt_dlp-2026.12.12-py3-none-any.whl": (
        3201786, "76b13e5485f34841bf10807be1103bb9d8e0551c0aef9aedbfd0e8eb69d9d974",
        "https://files.pythonhosted.org/packages/c8/b0/648ddb4e9c0a03af66f85e363f8034def1ca281c48e73118238e00676299/yt_dlp-2026.12.12-py3-none-any.whl"),
}
JNI = {
    "arm64-v8a": (3851784, "0b1c5f27f1dc153a34c327853c8f6f5592d90f0658a2e088aa25fcc57b71b143"),
    "x86_64": (4463192, "08a69347cd991f7ac8cba8f09e0fd42777aa6433fefb1476bb1e078f90c2fe3c"),
}


def verified(path, size, sha):
    if not path.exists():
        return False
    with path.open("rb") as stream:
        if path.stat().st_size != size or hashlib.file_digest(stream, "sha256").hexdigest() != sha:
            raise ValueError(f"{path.name} already exists with unexpected content. Move it aside to retry.")
    return True


def store_verified(stream, destination, size, sha):
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=destination.parent) as tmp:
        path = Path(tmp) / destination.name
        with path.open("wb") as out:
            remaining = size
            while True:
                block = stream.read(min(remaining + 1, 1024 * 1024))
                if not block:
                    break
                remaining -= len(block)
                if remaining < 0:
                    raise ValueError("Input larger than the pinned size")
                out.write(block)
        if remaining != 0:
            raise ValueError(f"Incomplete input for {destination.name}")
        verified(path, size, sha)
        if not verified(destination, size, sha):
            path.replace(destination)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, help="Restore the two native JNI files from the matching official APK.")
    parser.add_argument("--offline", action="store_true", help="Only check files already available locally and in --apk.")
    args = parser.parse_args()
    for name, (size, sha, url) in DEPENDENCIES.items():
        dest = LIBS / name
        if not verified(dest, size, sha):
            if args.offline:
                raise FileNotFoundError(name)
            print("Fetching", name)
            with urllib.request.urlopen(url, timeout=180) as response:
                if not response.geturl().startswith("https://"):
                    raise ValueError("Non-HTTPS response")
                store_verified(response, dest, size, sha)
        print("Verified", name)
    if args.apk:
        with zipfile.ZipFile(args.apk) as archive:
            for abi, (size, sha) in JNI.items():
                dest = NATIVE / abi / "libwenan_llm.so"
                if not verified(dest, size, sha):
                    with archive.open(f"lib/{abi}/libwenan_llm.so") as stream:
                        store_verified(stream, dest, size, sha)
                print("Verified JNI", abi)
    else:
        print("If needed, build JNI with tools/build_native.py --abi both or restore it with --apk.")


if __name__ == "__main__":
    main()
