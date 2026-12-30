"""Check ARM64 QNN packaging on a normal N-Link APK against the pinned AAR."""
from argparse import ArgumentParser
from hashlib import sha256
from pathlib import Path
from zipfile import ZipFile
import json


def digest(z, name):
    with z.open(name) as src:
        h = sha256()
        for chunk in iter(lambda: src.read(1024 * 1024), b""):
            h.update(chunk)
        return h.hexdigest()


def check(apk, aar):
    if sha256(aar.read_bytes()).hexdigest() != "ecb69bd6a7b1be4717ef10805199fb49ec6b60ca3f481d3068ed9605fba91d5b":
        raise ValueError("Unexpected QNN AAR")
    with ZipFile(apk) as app, ZipFile(aar) as upstream:
        names = app.namelist()
        files = {src: src.replace("jni/", "lib/", 1) for src in upstream.namelist()
                 if src.startswith("jni/arm64-v8a/") and src.endswith(".so")}
        if len(files) != 19 or names.count("lib/arm64-v8a/libonnxruntime.so") != 1:
            raise ValueError("Unexpected native runtime set")
        files.update({name: "assets/licenses/qnn-runtime-2.42.0/" + name
                      for name in ("LICENSE.pdf", "NOTICE.txt")})
        verified = {}
        for src, dst in files.items():
            if names.count(dst) != 1 or digest(upstream, src) != digest(app, dst):
                raise ValueError(f"Missing, duplicate or changed: {dst}")
            verified[dst] = digest(upstream, src)
    return verified


if __name__ == "__main__":
    args = ArgumentParser(description=__doc__)
    args.add_argument("apk", type=Path)
    args.add_argument("aar", type=Path)
    options = args.parse_args()
    print(json.dumps(check(options.apk, options.aar), indent=2))
