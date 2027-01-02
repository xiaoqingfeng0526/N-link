# N-Link Android 摄影工作流

## 在图库中继续编辑

联机自动出片会保存来片当时实际采用的参数。图库打开成片时，应用会尽量回到对应的原件。单图调整只更新预览与本地编辑记录。拖动结束记为一步，可以撤销、重做，另存或批量导出时再生成副本。拍摄时开启的自动出片仍会按队列主动保存。

在图库的单图编辑器打开「照片操作」。

- **恢复拍摄时配方** 仅在存在拍摄记录时出现。它把首次拍摄的视觉参数作为一次可撤销调整，保留当前导出规格。预设后续被修改或删除不会改写原始数值。未留存拍摄快照的历史图不会凭名称生成记录。
- **还原原始状态** 清除单图的效果、版式、标注、选区及裁剪，保留输出规格、评分与收藏。RAW 使用默认显影。
- **下载 RAW 原片** 需要能验证 JPEG 与 NEF 的原件关联。已有 RAW 编辑优先。首次接续将当前可移植参数带到 RAW，另存拍摄时的初始值。两张底片的显影不同，相同参数不保证外观完全一致。
- 画笔、修复、单图选脸、仅限 JPEG 的塑形或底色等需在目标底片重选。对依赖画幅的调整检查方向和比例。自动语义蒙版传递参数，恢复时在目标原片上生成。缺失的素材或模型不能靠恢复记录重新下载。
- 人像分析与强度混合分离。当前预览可按已完成分析复用匹配的面部步骤，包括单项归零与恢复。修改目标人物、改变模型版本或缺少所需数据时仍需重新计算。编辑会话中的预览场不会充当原尺寸交付结果。

### ARM64 直连版和本地完整版

**线上直连版**使用独立包名 `com.nikonlink.app.debug.direct`，与本地 Preview 的相册记录、编辑历史、人物和模型目录分开。首次打开后点「连接并下载」，或稍后进入设置 → 照片编辑 → AI 模型管理。应用从 GitHub、Hugging Face 和 Google MediaPipe 直接下载固定版本的 22 个文件，合计 369,674,666 字节。预留至少 750 MB 用于下载、转换和保存本机恢复副本。失败后重试可跳过已校验的完整文件。未同意下载时仍可使用普通功能，缺模型的效果需要先完成准备。模型在本地运行，不向上游提交照片、特征或配方。请遵守各模型的使用条款，尤其是面部解析的非商业研究限制。下载不授予额外权利。

仓库缺少本地 FiveK ONNX 时默认选择直连构建，已有 FiveK 的本地工作树默认校验全量模型。发行时应始终显式指定构建模式。

直连版使用随 APK 固定的[上游清单](app/src/direct/assets/first-run/sources.tsv)，每行分别是标识、下载长度与摘要、目标长度与摘要、HTTPS 来源。四个布局文件只有空权重图和读取规则。LUTFormer 在设备上从固定 FiveK 文件读取张量，人物、天空执行逐通道量化，身体分割做布局转换。只读取已验证的字节区间，不执行下载的 Python 代码。其余 18 项与原文件一致。

**本地完整版**包含 22 份 ONNX 文件。智能调色仅保留 LUTFormer 通用版，支持调节总强度或关闭。仍启用旧调色模型的历史配方需手动替换或关闭后再出片。缺文件或校验不符会阻止打包。首次启动另需约 299 MB 空间用于准备文件型模型，无需联网下载。模型版本与兼容性见 [模型核对表](MODEL_VERSIONS.md)。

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

默认 Preview 和 Release 仅打包 `arm64-v8a`。Release 固定使用 ARM64。多架构 Preview 只供内部模拟器和兼容性检查，显式传入 `-PnlinkArm64Only=false`。两次 Preview 构建使用同一路径，请分开存放产物。两种模式的模型功能对应，直连 APK 不含权重。不同 ABI 的原生功能支持范围仍需分别验证。

```sh
# 直连版，发布前校验没有权重。其他本地 JNI、AAR 等材料仍需准备。
python tools/studio/local_inputs.py --direct
./gradlew -PnlinkDirect=true :app:assemblePreview :app:checkPreviewDuplicateClasses
python tools/studio/check_models.py app/build/outputs/apk/preview/app-preview.apk --expect-abi arm64-v8a --direct

# 将直连产物单独保存后，再构建本地完整版，不上传此包
./gradlew -PnlinkDirect=false :app:assemblePreview
python tools/studio/check_models.py app/build/outputs/apk/preview/app-preview.apk --expect-abi arm64-v8a
# 内部测试包
./gradlew -PnlinkArm64Only=false :app:assemblePreview
python tools/studio/check_models.py app/build/outputs/apk/preview/app-preview.apk --expect-abi arm64-v8a --expect-abi armeabi-v7a --expect-abi x86 --expect-abi x86_64
```

公开发布前请配置正式签名并验证原位升级。未配置发布密钥时，项目会回退到本地调试签名。

构建后可执行 `python tools/studio/check_runtime.py app/build/outputs/apk/preview/app-preview.apk app/libs/qnn-runtime-2.42.0.aar`。若依赖来自 Maven 缓存，第二个路径改为实际归档路径。脚本逐项验证 19 个 ARM64 QNN 库及两份声明，不对模型是否实际执行于 NPU 作判断。

## 自动出片按人物套用美颜

1. 在「自动出片」打开「按人物」，也可从编辑器的人像面板进入「人物管理」。初始关闭。
2. 确认本人同意后选清楚的照片。合照可点人脸框或底部小图，填名称，绑定当前面部效果、已有预设中的面部效果或轻度磨皮。每人保存一份快照，修改原预设不会改动人物绑定。可修改、停用、删除，最多 64 人。
3. 打开「按人物套用美颜」和「自动出片」，选择普通 SDR 输出。当前效果、固定预设、沿用上一张都保留整图调色与输出配置。原图模式不应用专属效果，样片不模拟身份匹配。专属效果可用标准面部磨皮、匀肤、祛皱与祛瑕，不含原尺度磨皮、身体匀肤、塑形或局部蒙版。
4. 识别和匹配均在设备上执行。合照中按新画面的脸框核验各自的参数。匹配不明确、未登记或不满足该人物最小脸占比的脸跳过专属美颜。所有人物停用或逐个删空时仍保持按人模式，不回退成全员美颜。关闭总开关或清空全部会恢复常规自动配方。
5. 入队后修改人物档案会使未完成的相关任务失效，保留原片，需按最新设置重新出片。重开已保存照片可以查看每张脸实际绑定的效果。切换手动面部参数前先移除本图专属层，人物档案不受影响。不会把本图人脸编号复制到其他照片。
6. 名称、特征和预设快照由 Android Keystore 保护并保存在本机不备份目录，录入照片由用户自行管理。清空档案不会删除既有输出或既有编辑参数。识别模型与使用边界见 [模型核对表](MODEL_VERSIONS.md)。
