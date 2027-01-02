# Android 模型核对

核对时间为 2026-12-30。这里的「支持」表示代码中存在对应的模型身份和推理分支。2027-01-02 本地 ARM64 完整构建仅保留 LUTFormer 作为智能调色模型，共需 22 份 ONNX 文件。首次启动在本机校验并准备人像及蒙版文件，主体和自动调色直接从应用资源读取。手动删除的模型可离线恢复。

直连版变更见 [构建说明](STUDIO.md)。仅在用户确认后从上游取数。其余 21 项最终摘要与本地版一致。FiveK 使用同一份原权重及独立布局，运行图 SHA-256 为 `b8c2e2812cc63260e1703fde2182274d4fa52d347de231d4ee87f170ac23158a`。下文的内置说明适用于本地完整版。

## 本机人物匹配

[OpenCV Zoo SFace INT8](https://github.com/opencv/opencv_zoo/tree/48b10fa505aeb51fbd127fc60a5c660040e823b7/models/face_recognition_sface) 9,896,933 字节，SHA-256 前缀 2b0e941e6f16。权重、来源、NOTICE 和 Apache 2.0 许可位于 `assets/faceid282`。沿用 YuNet 五点，112×112 RGB 输入，128 维归一化输出。双向唯一匹配，余弦至少 0.50，竞争差距至少 0.10。这是本应用的保守阈值，无法保证不会漏选或误选。版本变化须重新录入，不自动复用旧特征。

## 人像精修

对照 [PixelMaster 的固定快照](https://huggingface.co/chocotan2026/pixelmaster/tree/6dd21f4312b677545e42dab4e2d396c8f03971c7/models/retouch)。下表摘要均为对应新文件 SHA-256 的前 12 位。已有旧版配方继续沿用原模型。仅核对了这六项，未把整个上游模型包纳入项目。

| 功能 | 上游文件 | SHA-256 前缀 | 当前 Android 支持 |
| --- | --- | --- | --- |
| 中性灰磨皮 | face_neutral_gray.onnx | eb3a6170e17d | 支持，现有 neutral_gray 同字节 |
| 面部匀肤 | face_skin_unify.onnx | a17883887ecf | 支持单独的 face_skin_affine187 实验入口，保留旧版 |
| 祛瑕 | face_blemish.onnx | 60bd3ea0c67f | 支持单独的 face_blemish 入口，保留旧版 |
| 质感磨皮 | face_textured_smooth.onnx | bdd00f8cbc5e | 支持固定 4×384×320 输入，保留旧动态 RGB |
| 面部祛皱 | face_wrinkles.onnx | be0686b2ef3a | 支持 1024 方图和四路输出，保留旧版 |
| 身体匀肤 | body_skin_unify.onnx | 05fa0b44b588 | 支持 body_skin_affine257，按人计算，归属不清的区域跳过，旧版仍限主脸 |

## 其他模块

- LUTFormer 通用版使用 [Retouching_FiveK_expertC.pth](https://github.com/Jinwon-Ko/LUTFormer/tree/a493a98402fec7692ec0d95cf213b17d17b0ba7d/LUTFormer_code/pretrained) 的本地 ONNX 转换。应用直接读取 assets/lutformer/lutformer_five.onnx，输入 256×256 RGB，每图生成一张 17³ 全局色表。仅总强度可调，为唯一智能调色模型。转换记录见同目录 PROVENANCE.json。未确认权重再分发许可，本地包未对外发布。
- [OpenCV YuNet](https://github.com/opencv/opencv_zoo/tree/main/models/face_detection_yunet) 支持 2026may 动态输入和 2023mar 固定输入，前者为动态尺寸重新导出。优先选择已安装的新版。
- [SegFormer-B0](https://github.com/yakhyo/face-parsing/releases/tag/weights) 发布件与本项目指纹相同。身体解析为 [MediaPipe Selfie Multiclass](https://ai.google.dev/edge/mediapipe/solutions/vision/image_segmenter) 的本地转换版本，官方 latest 与 v1 来源的长度和 MD5 一致。
- [LUMEN RAW 的 ai-models](https://github.com/hety0211/lumen-raw/releases/tag/ai-models) 中，主体、物体编码器和解码器与本项目指纹一致。背景复用主体。人物和天空为同一来源的量化版本，不能与原浮点版本互换。主体、物体双模型、人物和天空均随包。
