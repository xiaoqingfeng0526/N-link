# N-Link Android 摄影工作流

## 在图库中继续编辑

联机自动出片会保存来片当时实际采用的参数。图库打开成片时，应用会尽量回到对应的原件。单图调整只更新预览与本地编辑记录。拖动结束记为一步，可以撤销、重做，另存或批量导出时再生成副本。拍摄时开启的自动出片仍会按队列主动保存。

在图库的单图编辑器打开「照片操作」。

- **恢复拍摄时配方** 仅在存在拍摄记录时出现。它把首次拍摄的视觉参数作为一次可撤销调整，保留当前导出规格。预设后续被修改或删除不会改写原始数值。未留存拍摄快照的历史图不会凭名称生成记录。
- **还原原始状态** 清除单图的效果、版式、标注、选区及裁剪，保留输出规格、评分与收藏。RAW 使用默认显影。
- **下载 RAW 原片** 需要能验证 JPEG 与 NEF 的原件关联。已有 RAW 编辑优先。首次接续将当前可移植参数带到 RAW，另存拍摄时的初始值。两张底片的显影不同，相同参数不保证外观完全一致。
- 画笔、修复、单图选脸、仅限 JPEG 的塑形或底色等需在目标底片重选。对依赖画幅的调整检查方向和比例。自动语义蒙版传递参数，恢复时在目标原片上生成。缺失的素材或模型不能靠恢复记录重新下载。
- 人像分析与强度混合分离。当前预览可按已完成分析复用匹配的面部步骤，包括单项归零与恢复。修改目标人物、改变模型版本或缺少所需数据时仍需重新计算。编辑会话中的预览场不会充当原尺寸交付结果。

默认构建为 ARM64，包含全部 21 份 ONNX 文件，覆盖当前功能和历史配方。缺文件或校验不符会阻止打包。首次启动另需约 299 MB 空间用于准备文件型模型，无需联网下载。模型版本与兼容性见 [模型核对表](MODEL_VERSIONS.md)。

## 源码构建

仓库仅提供源码和依赖说明，未附可安装包及第三方二进制。任选已有合规构建树或自行准备本地材料。请先阅读 [分发说明](OPEN_SOURCE_REVIEW.md)。

1. 准备 JDK 21、Android SDK 35、Python 3.10 或更新版本。使用仓库 Gradle Wrapper。
2. 参考 [原生构建](native/README.md) 生成 JNI 库。按 [校验清单](tools/studio/local-inputs.json) 放置其余本地文件。生产 ARM64 使用与 Gradle 中摘要匹配的 ONNX Runtime QNN 1.24.3 和 QNN 2.42.0。其他 ABI 使用同版本 ORT 的对应 JNI。UI 引入 Miuix 0.4.6 及 Compose resources 1.8.1。QNN 和 ORT 优先读取 `app/libs` 的指定文件。若缺失，则由 Gradle 从 Maven Central 解析相同版本并验证 SHA-256，构建前请阅读并确认相应许可。Miuix 与 Compose resources 仍使用本地 AAR。QNN 以应用组件随包交付，安装后无需另装运行库。其他目标路径在清单中，模型、照片、字体和测试材料需自行取得许可。
3. 执行 `python tools/studio/local_inputs.py` 对照固定构建。可选参数 `--from-tree <已获授权的项目根目录>` 仅复制缺失且 SHA-256 吻合的文件，不会联网或覆盖现有文件。清单也列出仪器测试和开发构建材料。自行重编后摘要不同应单独核实，尤其是 x86_64 空间处理库。
4. 在项目根目录执行以下命令。Windows 使用 `gradlew.bat`。

```sh
./gradlew --max-workers=2 '-Dorg.gradle.jvmargs=-Xmx6144m -Dfile.encoding=UTF-8' \
  -Pkotlin.compiler.execution.strategy=in-process \
  :app:assemblePreview :app:checkPreviewDuplicateClasses :app:testPreviewUnitTest
```

图库手动编辑、拍摄时快照及补 RAW 的相关验证位于 `app/src/test/java/com/nikonlink/app/camera/gallery/studio/finish`。重点查看 CaptureRecipe256Test、CaptureContinuation256Test、CaptureMapping256Test、PortraitGate202Test 和 PortraitStrength256Test。离线测试覆盖的是来源核验、保存、撤销和预览复用规则。相机实拍、同图真机显示和导出的端到端复核仍需配套硬件。

### 安装包选择

默认 Preview 和 Release 仅打包 `arm64-v8a`。Release 固定使用 ARM64。多架构 Preview 只供内部模拟器和兼容性检查，显式传入 `-PnlinkArm64Only=false`。两次 Preview 构建使用同一路径，请分开存放产物。所有版本都包含相同的模型。不同 ABI 的原生功能支持范围仍需分别验证。

```sh
# 默认包验收
python tools/studio/check_models.py app/build/outputs/apk/preview/app-preview.apk --expect-abi arm64-v8a
# 内部测试包
./gradlew -PnlinkArm64Only=false :app:assemblePreview
python tools/studio/check_models.py app/build/outputs/apk/preview/app-preview.apk --expect-abi arm64-v8a --expect-abi armeabi-v7a --expect-abi x86 --expect-abi x86_64
```

公开发布前请配置正式签名并验证原位升级。未配置发布密钥时，项目会回退到本地调试签名。

构建后可执行 `python tools/studio/check_runtime.py app/build/outputs/apk/preview/app-preview.apk app/libs/qnn-runtime-2.42.0.aar`。若依赖来自 Maven 缓存，第二个路径改为实际归档路径。脚本逐项验证 19 个 ARM64 QNN 库及两份声明，不对模型是否实际执行于 NPU 作判断。
