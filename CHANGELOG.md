# Changelog

## 2026-05-26

### Fixed — NotificationCountProvider Binder IPC 渲染线程阻塞

**问题：** `NotificationCountProvider.refresh()` 每帧调用 `NotificationManager.getActiveNotifications()`，这是一个跨进程 Binder IPC。当用户配置弧段数据源为"通知"时，该调用在渲染线程每帧执行，在通知数量较多时可能导致丢帧。

**影响范围：** 仅当弧段数据源配置为"通知"（id=4）时触发。慢转模式（animation_mode=1）下影响更显著。

**修复：** 在 `NotifProvider` 内部添加 5000ms 节流检查。`refresh()` 仍可由调用方每帧自由调用，但实际的 Binder IPC 仅在距上次刷新超过 5 秒时执行。节流期间返回最近一次的 `count` 值。

**破坏性：** 无。API 签名不变，调用方代码无需修改。通知计数最多延迟 5 秒更新，对用户体验无感知影响。

### Improved — EarthGles shader 编译失败防御

**问题：** `mkShaders()` 中如果 shader 编译或链接失败，`progEarth = 0`，后续 `glUseProgram(0)` 和 `glUniform*` 调用产生 GL 错误，地球渲染为全黑/全透明但无崩溃提示。

**修复：** `mkShaders()` 在 `progEarth == 0` 时记录错误日志并提前返回，跳过后续 uniform 查询。`render()` 入口增加 `progEarth == 0` 检查，避免在无效状态下调用 GL 命令。

**破坏性：** 无。正常设备上 shader 不会编译失败，此修改仅影响极端情况下的错误处理路径。

### Improved — EarthGles sunDir 零向量除零防御

**问题：** `render()` 中对 `sunDir` 做归一化时，如果输入为零向量（理论上不可能），`slen = 0` 导致除零产生 NaN。

**修复：** 归一化前检查 `slen > 0f`，为零时跳过除法，保留原始方向值。

**破坏性：** 无。`SunCalculator` 数学公式保证输出非零向量，此修改仅为防御性编程。

### Improved — Rim 光晕 alpha 修正

**问题：** 交互模式下 rim 三层光晕的 alpha 计算公式 `((2 - k) * 10 / 2)` 在 `k=2` 时结果为 0，第三层完全透明，等于无效绘制。

**修复：** 改为 `(10 - k * 3)`，三层 alpha 分别为 10、7、4，均可见，形成从内到外逐渐消失的光晕效果。

**破坏性：** 视觉变化极微小（第三层从不可见变为极淡），整体 rim 光晕效果更完整。

### Improved — 太阳方向 UTC+3:30 偏移耦合注释

**问题：** `EarthRenderer.render()` 中给 UTC 时间加 3h30m 偏移的意图不明确，且与 `CHINA_RY` 值强耦合，修改一方可能导致另一方失效。

**修复：** 在偏移代码上方添加详细注释，说明偏移目的（让晨昏线出现在可见半球）和与 `CHINA_RY` 的耦合关系。

**破坏性：** 无。仅添加注释，未修改逻辑。

### Improved — 代码一致性清理

- `WeatherFetcher.kt`：移除未使用的 `Geocoder` 和 `JSONArray` import。
- `EarthWatchFaceService.kt`：统一 4 个 Complication Slot 的 `defaultDataSourcePolicy` 写法，全部使用 `defaultPolicy()` 辅助函数。
- `EarthRenderer.kt`：`drawClouds()` 中 `cloudTex` lazy 触发添加 `/* trigger lazy init */` 注释，明确语义。

**破坏性：** 无。均为代码风格/一致性修改，不影响运行时行为。
