"""Build one Android arm64-v8a library. No Gradle, device or product path required."""
from pathlib import Path
import hashlib, os, sys, subprocess, argparse, tempfile
here = Path(__file__).resolve().parent
source = here / 'nlink-aes-exact-guard12.cpp'
flags = ['--target=aarch64-linux-android29', '-O3', '-std=c++17', '-fPIC',
         '-ffp-contract=off', '-fno-fast-math', '-fvisibility=hidden', '-shared', '-static-libstdc++']
def digest(p):
    return hashlib.sha256(p.read_bytes()).hexdigest()
def build(bin, src, out):
    tmpenv = dict(os.environ, TEMP=str(out.parent), TMP=str(out.parent), TMPDIR=str(out.parent))
    subprocess.run([str(bin / ('clang++.exe' if os.name=='nt' else 'clang++')), *flags, str(src), '-o', str(out)],
                   cwd=out.parent, env=tmpenv, check=True)
    print(digest(out), out.name)
if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('--ndk', type=Path, required=True, help="Android NDK r30 (16248370)")
    p.add_argument('--out', type=Path, required=True, help="new output directory or scratch directory")
    a=p.parse_args()
    ndk=a.ndk.resolve()
    assert '16248370' in (ndk/'source.properties').read_text(), 'Expected NDK r30 build 16248370'
    folder = 'windows-x86_64' if os.name=='nt' else 'darwin-x86_64' if sys.platform=='darwin' else 'linux-x86_64'
    tool = ndk/'toolchains/llvm/prebuilt'/folder/'bin'
    dst=a.out.resolve()
    dst.mkdir(exist_ok=True, parents=True)
    lib=dst/'libnlinkaesguard12.so'
    if lib.exists(): raise SystemExit('Specify an empty location. Refusing to overwrite existing library.')
    build(tool,source,lib)
