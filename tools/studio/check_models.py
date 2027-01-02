"""Check a weight-free direct APK or the full offline inventory in a built APK against pinned build inputs."""
import hashlib
import json
import argparse
import zipfile
from pathlib import Path


def verify(path, expected_abis=None, direct=False):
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
        catalog = "assets/first-run/sources.tsv"
        if direct:
            if any(n.lower().endswith((".onnx", ".pth", ".tflite", ".nlmodel", ".ort")) for n in apk.namelist()):
                raise SystemExit("Direct APK contains model files")
            pins_dir = Path(__file__).resolve().parents[2] / "app/src/direct/assets/first-run"
            rows = [line.split("\t") for line in apk.read(catalog).decode().splitlines()]
            if len(rows)!=22 or len({r[0] for r in rows})!=22:
                raise SystemExit("Bad direct model catalog")
            for name in ["sources.tsv"] + [r[0]+".layout.bin" for r in rows if r[2]!=r[4]]:
                if apk.read("assets/first-run/"+name)!=(pins_dir/name).read_bytes():
                    raise SystemExit("Direct model layout mismatch: "+name)
            print(f"Direct: 0 bundled weights, 22 pinned sources, {sum(int(r[1]) for r in rows)} download bytes, APK {path.stat().st_size} bytes")
            return
        if catalog in apk.namelist():
            raise SystemExit("Unexpected direct catalog in offline build")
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
    parser.add_argument("--direct", action="store_true", help="Require the direct-download edition")
    args = parser.parse_args()
    verify(args.apk, args.expect_abi, args.direct)
