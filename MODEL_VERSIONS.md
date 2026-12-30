# Android 模型核对

核对时间为 2026-12-30。这里的「支持」表示代码中存在对应的模型身份和推理分支。默认 APK 随附当前功能和旧配方所需的 21 份 ONNX 文件。首次启动在本机校验并准备人像及蒙版文件，主体和自动调色直接从应用资源读取。手动删除的模型可离线恢复。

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

- AesDistill 学生文件在 [项目固定版本](https://github.com/LouckXu/AesDistill/blob/314f59fab44aa6c4306afa68fc61997e9b48db16/weights/aesdistill_student.pt) 和 [核对时的上游版本](https://github.com/LouckXu/AesDistill/blob/edaa0922504c484457958ac6fa195e579fce0fee/weights/aesdistill_student.pt) 的 Git blob 均为 `c56a7c1b9eb84e5ebf53cb219b304e5cade4f539`。随包使用项目转换过的 ONNX，转换摘要在 assets/aesdistill/PROVENANCE.json。授权变化另见 [分发说明](OPEN_SOURCE_REVIEW.md)。
- [OpenCV YuNet](https://github.com/opencv/opencv_zoo/tree/main/models/face_detection_yunet) 支持 2026may 动态输入和 2023mar 固定输入，前者为动态尺寸重新导出。优先选择已安装的新版。
- [SegFormer-B0](https://github.com/yakhyo/face-parsing/releases/tag/weights) 发布件与本项目指纹相同。身体解析为 [MediaPipe Selfie Multiclass](https://ai.google.dev/edge/mediapipe/solutions/vision/image_segmenter) 的本地转换版本，官方 latest 与 v1 来源的长度和 MD5 一致。
- [LUMEN RAW 的 ai-models](https://github.com/hety0211/lumen-raw/releases/tag/ai-models) 中，主体、物体编码器和解码器与本项目指纹一致。背景复用主体。人物和天空为同一来源的量化版本，不能与原浮点版本互换。主体、物体双模型、人物和天空均随包。
