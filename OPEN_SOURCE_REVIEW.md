# Android 分支的许可证与分发边界

本次提交保留仓库的 [MIT 许可](LICENSE) 和 Wan Tianhao 的版权声明。以下为工程依赖清单和分发建议，未对仓库整体换证，也不构成可直接分发所有二进制的许可结论。

## 可以考虑 Apache-2.0 的范围

有完整授权、可独立许可的自研增量可以选择 [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0)。要保留 [MIT](https://opensource.org/license/mit) 上游原有的版权与许可文本，标明由谁、对哪些文件、从哪个提交起采用新条款。发布前先复核贡献来源和文件边界。上游原件、第三方修改、素材、驱动和模型仍按各自条款处理。

## 代码和数据

| 组件 | 本分支的处理 |
| --- | --- |
| 原 N-Link、LUMEN RAW、LightCraft、RAWmakase | 保留 MIT 文本和相应来源。第三方说明见 [licenses](app/src/main/assets/licenses)。 |
| OpenEmulsion | [OpenEmulsionOptics.kt](app/src/main/java/com/nikonlink/app/camera/gallery/studio/finish/OpenEmulsionOptics.kt) 保留 MPL-2.0 文件声明、来源和修改后的源码。分发应用时一并指明对应源码获取方式。参见 [Mozilla FAQ](https://www.mozilla.org/en-US/MPL/2.0/FAQ/)。 |
| Lensfun | 镜头 XML 数据单独保留 [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/) 及来源说明，修改数据时保留适用的同许可义务。 |
| LibRaw 0.22.3 | 本地构建采用 CDDL 路线。提交保留版权与 CDDL。二进制发布须另备与实际构建一致的受覆盖源码和获取说明，包含适用修改。参见 [LibRaw](https://www.libraw.org/about)。 |
| OpenCV、libjpeg-turbo、Miuix、Compose、ORT 等 | 保留原有组件说明。发布 APK 前应按实际依赖和静态链接情况汇总许可证和通知，并补核编译器运行库。 |

## 模型和运行时

- LUTFormer 通用版（2027-01-01 本地构建）按 [固定提交](https://github.com/Jinwon-Ko/LUTFormer/tree/a493a98402fec7692ec0d95cf213b17d17b0ba7d) 的 FiveK Expert C 权重转换。该仓库未见明确授权将权重或转换文件对外再分发。本地 APK 含此文件，未加入 Git。公开发布前应先确认权限。
- [PixelMaster 模型卡](https://huggingface.co/chocotan2026/pixelmaster) 标示 GPL-3.0，第三方预训练材料另有条款。此分支提供 Android 适配代码，不附上游模型包。发布前对照具体版本，复核推理前后处理实现来源与模型权利。人物、天空、物体、主体和检测模型也须逐个核对。
- 高通 QNN、ONNX Runtime 的具体 AAR、JNI 构建产物、字体和照片等均由本地提供。[清单](tools/studio/local-inputs.json) 仅用于文件核验。[QNN Runtime 2.42.0](https://central.sonatype.com/artifact/com.qualcomm.qti/qnn-runtime/2.42.0) 随附的 AI Stack License 第 1 条 (iv) 在满足协议的条件下允许集成到应用中按目标代码形式分发，不允许作为单独运行库分发。构建将该 AAR 内的 LICENSE.pdf 与 NOTICE.txt 一起置于应用 assets/licenses/qnn-runtime-2.42.0。其他组件的许可独立核实。
- Android 当前使用的人像入口是本地人像模块。此分支未附小米图库和 OPPO 私有美颜引擎。MiSans 字体引用、Miuix UI、ROM 兼容和 USB 连接提示各有独立用途。

### 按人物美颜

本机匹配使用 OpenCV Zoo SFace INT8。APK 中的 `assets/faceid282` 包含权重来源和对应许可。人物档案由用户明确选择照片并确认授权后创建，保存在排除常规系统备份的应用私有目录，密钥由 Android Keystore 管理。不能把用户的档案、样片或特征作为仓库、共享预设或日志内容提交。
