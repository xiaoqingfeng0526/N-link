"""Verify local dependencies or copy pinned files from an authorized project tree.

No network, deletes or overwrites. Run from any directory with Python 3.10+.
"""
import argparse
import hashlib
import json
from pathlib import Path
from shutil import copyfileobj

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]


def sha(path):
    checksum = hashlib.sha256()
    with path.open("rb") as file:
        for chunk in iter(lambda: file.read(1048576), b""):
            checksum.update(chunk)
    return checksum.hexdigest()


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--from-tree", type=Path, help="Authorized source tree, with app/ at its root")
    cli.add_argument("--direct", action="store_true", help="Skip offline model weights")
    options = cli.parse_args()
    missing = []
    files = json.loads((HERE / "local-inputs.json").read_text(encoding="utf-8"))
    if options.direct:
        files = {k:v for k,v in files.items() if not (k.startswith("app/src/main/assets/") and k.endswith(".onnx"))}
    for name, expected in files.items():
        rel = Path(name)
        if rel.parts[:2] not in (("app", "src"), ("app", "libs")) or ".." in rel.parts:
            raise ValueError(name)
        path = ROOT / rel
        if not path.resolve().is_relative_to(ROOT):
            raise ValueError(name)
        if not path.exists() and options.from_tree:
            other = options.from_tree / rel
            if other.is_file() and sha(other) == expected:
                path.parent.mkdir(parents=True, exist_ok=True)
                with other.open("rb") as source, path.open("xb") as dest:
                    copyfileobj(source, dest)
        if not path.is_file() or sha(path) != expected:
            missing.append(name)
    for name in missing:
        print("Missing or different:", name)
    print(f"Matched {len(files)-len(missing)} of {len(files)} pinned local files")
    return int(bool(missing))


if __name__ == "__main__":
    raise SystemExit(main())
