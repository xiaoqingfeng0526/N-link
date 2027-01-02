"""Rebuild N-Link main JNI libraries from local source dependencies. No downloads."""
from argparse import ArgumentParser
from concurrent.futures import ThreadPoolExecutor
from hashlib import sha256
import os
from pathlib import Path
import re
from subprocess import run
from tempfile import TemporaryDirectory

HERE = Path(__file__).resolve().parent
TARGETS = {"arm64-v8a": "aarch64-linux-android29", "x86_64": "x86_64-linux-android29"}


def build(a, abi):
    cpp = a.source_root.resolve() / "app/src/main/cpp"
    cv, raw = a.opencv.resolve(), a.libraw.resolve()
    ndk = a.ndk.resolve() / "toolchains/llvm/prebuilt"
    bins = [p / "bin" for p in ndk.iterdir() if (p / "bin").is_dir()]
    if len(bins) != 1:
        raise ValueError("Expected a single-host Android NDK")
    target = "--target=" + TARGETS[abi]
    dest = a.out.resolve() / abi
    dest.mkdir(parents=True, exist_ok=False)
    with TemporaryDirectory(dir=dest) as tmp:
        env = dict(os.environ, TEMP=tmp, TMP=tmp, TMPDIR=tmp)

        def call(tool, *args):
            exe = bins[0] / (tool + (".exe" if os.name == "nt" else ""))
            run([str(exe), *map(str, args)], cwd=tmp, env=env, check=True, timeout=300)

        def link(name, flags, *, c=False, strip=False, api=None, variant=None):
            so = (dest if variant is None else a.tests_out.resolve() / variant / abi) / ("libnlink" + name + ".so")
            so.parent.mkdir(exist_ok=True, parents=True)
            call("clang" if c else "clang++", target if api is None else target[:-2]+str(api), *flags, "-o", so)
            if strip:
                call("llvm-strip", "--strip-unneeded", so)
            print(abi, so.name, so.stat().st_size, sha256(so.read_bytes()).hexdigest(), flush=True)

        def ld(name):
            return ["-Wl,--no-undefined", "-Wl,-z,max-page-size=16384",
                    "-Wl,-soname,libnlink" + name + ".so"]

        text = (raw / "Makefile.am").read_text("utf-8")
        section = text.split("lib_libraw_a_SOURCES = ", 1)[1].split("\n\n", 1)[0]
        files = list(dict.fromkeys(re.findall(r"\bsrc/[\w/.-]+\.cpp\b", section)))
        if not 65 <= len(files) <= 85 or any(".." in Path(p).parts for p in files):
            raise ValueError("Unexpected LibRaw source manifest")
        rawdefs = ["-DNO_LCMS", "-DNO_JPEG", "-DLIBRAW_NODLL", "-I" + str(raw)]

        def compile_one(path):
            obj = Path(tmp) / (path.removesuffix(".cpp").replace("/", "_") + ".o")
            call("clang++", target, "-std=c++17", "-fPIC", "-fvisibility=hidden", "-O2",
                 *rawdefs, "-c", raw / path, "-o", obj)
            return obj

        with ThreadPoolExecutor(2) as pool:
            objs = list(pool.map(compile_one, files))
        archive = Path(tmp) / "libraw.a"
        call("llvm-ar", "rcs", archive, *objs)
        link("raw", ["-shared", "-static-libstdc++", "-O2", "-std=c++17", "-fvisibility=hidden",
                     *ld("raw"), *rawdefs, cpp / "nlink_raw.cpp", archive], strip=True)
        base = ["-std=c++17", "-fPIC", "-shared", "-static-libstdc++", "-O2", "-fvisibility=hidden"]
        third = cv / "3rdparty/libs" / abi
        libs = [cv / "staticlibs" / abi / ("libopencv_" + n + ".a")
                for n in ("photo", "imgproc", "core")]
        link("spatial", ["-I" + str(cv / "jni/include"), *base,
                         "-Wl,--no-undefined", "-Wl,--gc-sections", *ld("spatial")[1:],
                         cpp / "nlink_spatial.cpp", "-Wl,--start-group", *libs,
                         *sorted(third.glob("*.a"), key=lambda f: f.name), "-Wl,--end-group",
                         "-Wl,--exclude-libs,ALL", "-llog", "-lz", "-ldl", "-lm", "-landroid",
                         "-latomic", "-lEGL", "-lGLESv3", "-ljnigraphics"], strip=True)
        link("jpeg", [*base, *ld("jpeg"), cpp / "nlink_jpeg.cpp",
                      third / "liblibjpeg-turbo.a", "-Wl,--exclude-libs,ALL", "-lm"], strip=True)
        link("_adpf", [*base, *ld("_adpf"), cpp / "nlink_adpf.cpp",
                       "-landroid", "-lEGL", "-lGLESv3", "-ldl"], strip=True)
        if a.tests_out:
            link("11a_ahw", [*base, "-Wl,-z,max-page-size=16384",
                             HERE / "probes/nlink11a_ahw.cpp", "-landroid"], api=34, variant="androidTest")
        if abi != "arm64-v8a":
            return
        precise = ["-fPIC", "-ffp-contract=off", "-fno-fast-math", "-fvisibility=hidden", "-shared"]
        for name, src in [("aesguard12", cpp / "aes79/nlink-aes-exact-guard12.cpp"),
                          ("rawguide12", HERE / "nlink-basic-guide-accum12.cpp"),
                          ("rawprefix18", HERE / "raw18-direct-prefix-native.cpp")]:
            if name == "aesguard12" and not a.tests_out:
                continue
            extra = ld(name) if name == "rawprefix18" else []
            link(name, ["-O3", "-std=c++17", *precise, "-static-libstdc++", *extra, src],
                 variant="androidTest" if name == "aesguard12" else None)
        for name in ("guard15", "guard65", "photo19"):
            src = cpp / ("nlink_" + name + ".c")
            libs = ["-lm"]
            if name == "photo19":
                # Preserve the historical ELF source filename without altering project files.
                alias = Path(tmp) / "photo19.c"
                alias.write_bytes(src.read_bytes())
                src, libs = alias, []
            link(name, ["-O3", "-std=c17", *precise, *ld(name), src, *libs],
                 c=True, api=28)
        if a.tests_out:
            link("guard23", ["-O3", "-std=c17", *precise, *ld("guard23"),
                             cpp / "nlink_guard23.c", "-lm"], c=True, api=28, variant="debug")
            link("_coop08_probe", [*base, *ld("_coop08_probe"), HERE / "probes/Coop08Capabilities.cpp",
                                   "-ldl"], api=36, strip=True, variant="androidTest")
            link("rawargb15", ["-O2", "-std=c++17", "-fPIC", "-ffp-contract=off", "-fno-fast-math",
                               "-fno-exceptions", "-fno-rtti", "-fno-unwind-tables", "-fno-asynchronous-unwind-tables",
                               "-shared", "-static-libstdc++", *ld("rawargb15"),
                               HERE / "probes/raw12-direct-argb15-portable.cpp"], variant="androidTest")


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("--source-root", type=Path, default=HERE.parent)
    for opt in ("ndk", "opencv", "libraw", "out"):
        parser.add_argument("--" + opt, required=True, type=Path)
    parser.add_argument("--abi", choices=[*TARGETS, "both"], default="both")
    parser.add_argument("--tests-out", type=Path, help="Optional separate debug and instrumented probes")
    args = parser.parse_args()
    if args.tests_out:
        probes = args.tests_out.resolve()
        main = args.out.resolve()
        if probes == main or probes in main.parents or main in probes.parents:
            parser.error("Test and main outputs must be separate")
        probes.mkdir(parents=True, exist_ok=False)
    for arch in TARGETS if args.abi == "both" else [args.abi]:
        build(args, arch)
