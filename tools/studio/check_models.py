"""Check the full offline inventory in a built APK against pinned build inputs."""
import hashlib
import json
import argparse
import zipfile
from pathlib import Path


def verify(path, expected_abis=None):
    pins = json.loads(Path(__file__).with_name("local-inputs.json").read_bytes())
    prefix = "app/src/main/assets/"
    models = {
        "assets/" + key[len(prefix):]: digest
        for key, digest in pins.items()
        if key.startswith(prefix) and key.endswith(".onnx")
    }
    with zipfile.ZipFile(path) as apk:
        abis = {name.split("/")[1] for name in apk.namelist()
                if name.startswith("lib/") and name.endswith(".so")}
        if expected_abis is not None and abis != set(expected_abis):
            raise SystemExit(f"ABI mismatch: expected {sorted(expected_abis)}, got {sorted(abis)}")
        print("Native ABIs:", ", ".join(sorted(abis)))
        entries = [entry for entry in apk.infolist() if entry.filename.endswith(".onnx")]
        if len(models) != 22 or sorted(e.filename for e in entries) != sorted(models):
            raise SystemExit("Unexpected model inventory, missing file or duplicate entry")
        for entry in entries:
            h = hashlib.sha256()
            with apk.open(entry) as stream:
                for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                    h.update(chunk)
            if h.hexdigest() != models[entry.filename]:
                raise SystemExit(f"SHA-256 mismatch for {entry.filename}")
        print(f"{len(entries)} verified models, {sum(e.file_size for e in entries)} bytes, "
              f"{sum(e.compress_size for e in entries)} bytes packed, APK {path.stat().st_size} bytes")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--expect-abi", action="append", help="Repeat once per allowed ABI for an exact check")
    args = parser.parse_args()
    verify(args.apk, args.expect_abi)
