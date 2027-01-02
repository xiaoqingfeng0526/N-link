# Building the Android JNI libraries

The main sources are under `app/src/main/cpp`. This directory adds two standalone RAW band implementations and three optional instrumented test probes. It contains no prebuilt libraries or SDKs. Run from the repository root with Python 3.12. The script uses two compiler workers for LibRaw and otherwise builds one library at a time. It never invokes Gradle or contacts a device.

## Local inputs

* Android NDK r30, revision `30.0.16248370`. Pass its root with `toolchains/llvm/prebuilt`. The source set was checked with the Windows x86-64 toolchain.
* [LibRaw 0.22.3](https://www.libraw.org/data/LibRaw-0.22.3.tar.gz), archive SHA-256 `789f3c33466210a1a0907f747a97c715d21bbf4af712f257fcbbd90111b227e4`. Verify the archive, then pass the extracted directory containing `Makefile.am`. This recipe compiles the unmodified sources with `NO_LCMS`, `NO_JPEG` and `LIBRAW_NODLL`.
* [OpenCV Android SDK 5.1.0](https://github.com/opencv/opencv/releases/tag/5.1.0). Point to `sdk/native` with `jni/include`, `staticlibs` and `3rdparty/libs` intact. Keep the in-tree headers in `app/src/main/cpp/opencv_jpeg` matched to the SDK's libjpeg-turbo 3.1.2.
* Obtain and verify the above packages separately. Only use trusted local inputs. The script takes paths as supplied.

## Build

Choose fresh, separate output directories outside the repository. For example, given local environment variables for the dependency roots and staging directories, run this in a POSIX shell.

```sh
python3 native/rebuild.py --ndk "$NDK" --opencv "$OPENCV_NATIVE" --libraw "$LIBRAW" --out "$JNI_OUT" --tests-out "$PROBES_OUT"
```

PowerShell equivalent

```powershell
py -3.12 -B native/rebuild.py --ndk $env:NDK --opencv $env:OPENCV_NATIVE --libraw $env:LIBRAW --out $env:JNI_OUT --tests-out $env:PROBES_OUT
```

Omit `--tests-out` for production libraries alone. The default builds both ABIs. Select one with `--abi arm64-v8a` or `--abi x86_64`. When invoking from outside the tree, `--source-root` can specify a separate checkout containing `app/src/main/cpp`. A failed run can leave partial outputs. Only use a complete, successful run. Check the printed digests and exported JNI entry points before staging.

| Output | Source |
|---|---|
| Both ABIs, `libnlinkraw.so` | `nlink_raw.cpp` with LibRaw |
| Both ABIs, `libnlinkspatial.so` | `nlink_spatial.cpp` and included project headers with OpenCV photo, imgproc, core and SDK dependencies |
| Both ABIs, `libnlinkjpeg.so`, `libnlink_adpf.so` | `nlink_jpeg.cpp` with libjpeg-turbo, `nlink_adpf.cpp` with Android NDK APIs |
| ARM64 androidTest only, `libnlinkaesguard12.so` | `aes79/nlink-aes-exact-guard12.cpp` |
| ARM64, `libnlinkguard15.so`, `libnlinkguard65.so`, `libnlinkphoto19.so` | `nlink_guard15.c`, `nlink_guard65.c`, `nlink_photo19.c` |
| ARM64, `libnlinkrawguide12.so`, `libnlinkrawprefix18.so` | `native/nlink-basic-guide-accum12.cpp`, `native/raw18-direct-prefix-native.cpp` |
| Optional debug ARM64 | `nlink_guard23.c` and the separate Halide kernel described below |
| Optional androidTest | `native/probes`, hardware buffer probe on both ABIs, raw ARGB and cooperative scheduling probes on ARM64 |

For a local app build, stage only `JNI_OUT/<abi>/*.so` into `app/src/main/jniLibs/<abi>/`. Stage optional `PROBES_OUT/debug` and `PROBES_OUT/androidTest` by ABI in their respective `app/src/<variant>/jniLibs` folders. Only the historical ARM64 instrumentation probes use `libnlinkaesguard12.so`. The cooperative probe targets Android API 36 and the hardware-buffer probe API 34. Keep probes out of the main application.

For the optional debug ARM64 `libnlinkskin77.so` use the included `app/src/main/cpp/skin77/generate.py` on Windows with Python 3.12. Set `HALIDE_ROOT` to a staging folder containing Halide 22.1.0 Python packages, with `halide-bin` and `halide-runtime` installed under `bin` and `halide` under `tool`. Use an empty `HALIDE_OUT` directory. Only the resulting shared library goes into the debug ARM64 directory.

```powershell
py -3.12 -B app/src/main/cpp/skin77/generate.py $env:HALIDE_ROOT $env:NDK $env:HALIDE_OUT
```

## Distribution and compatibility

Retain the license and copyright notices under `app/src/main/assets/licenses` and in source headers. For LibRaw under CDDL 1.0, provide recipients the corresponding covered sources under that license and tell them how to obtain them. The upstream archive and digest above identify the exact unmodified version used here. Preserve the IJG attribution and libjpeg-turbo notices. Include the applicable OpenCV, SDK third-party and NDK C++ runtime notices for components actually redistributed. Check Halide separately for debug distribution. This source recipe does not grant rights to redistribute proprietary inference runtimes, weights, fonts or test media.

Previous x86_64 spatial binaries predate several current JNI entry points. Build the spatial library together with the corresponding Java/Kotlin checkout. Verify functionality and accuracy on intended Android hardware before distribution. A matching exported symbol list alone does not establish numerical equivalence.
