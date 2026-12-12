# 出片流水线

原始骨架在交接目录。工程内的实现按下列入口维护。

- `FinishRecipe` 用色彩、版式、标注、导出四层描述成片，`FinishJson` 用 org.json 读写，`RecipeScope` 控制导入范围。
- `FinishFiles` 导入本地素材。JSON 只记录内容哈希引用。迁移到另一台设备时先导入原文件，缺少字体时使用系统字体。
- `FinishIo` 负责解码、方向校正、缩放和 JPEG 发布。NEF 只读内嵌 JPEG。编辑预览与出片共用 `PreviewShareExporter.renderRecipe`。
- `ColorPipeline` 先应用一种色彩源，再调整亮度、对比度和饱和度。NP3 只使用真实曲线，禁用亮度与对比度。接着由现有版式引擎合成画布，最后由 `MarkComposer` 绘制标注。
- `TransferManager` 下载完成后交给 `FinishPipeline`。单线程最多接收 24 张，按配方和拍摄身份去重。成片以待发布状态写入 Pictures/NLinkStudio，失败仅清理新副本。
- `FinishStore` 持有设置、最近处理记录和队列状态。入口在「处理」页，分享默认值单独维护。

自动出片默认关闭。联机拍摄、断线恢复、实际内存与栅格化观感仍须真机验收。
