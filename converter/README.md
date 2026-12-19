# YSMParser 导出模型转换

从 MaidTalesCore 仓库根目录执行，输出目录建议放在 `build/` 下：

```powershell
.\gradlew.bat :converter:run '--args=--ysm "<YSMParser导出目录>" "<输出目录>" <模型名>'
```

转换要求导出目录包含 `models/main.json` 和 `textures/default.png`。工具生成 BetterModel 可读取的 `model.bbmodel` 和 TLM 可读取的 `gecko.json`。如果 YSMParser 把 WebP 纹理数据写进 `.png` 文件，转换器会按文件签名解码并把实际像素嵌入 BBModel。

把 `model.bbmodel` 与 `gecko.json` 一起放进 `plugins/MaidTales/model-imports/<导入名>/`，然后执行 `/tlm model import <导入名>`。单模型导入器会把侧车文件登记到 TLM 运行时清单。

转换器回归由 `:converter:test` 执行，包含 YSM 样例转换、生成内容布局和物品文本样式检查。从 MaidTalesCore 仓库根目录执行：

```powershell
.\gradlew.bat :converter:test
```

YSM 动画控制器、变量驱动的状态切换以及依赖外部模组的动作不由本工具转换。YSM 动画文件中的关键帧和 Molang 表达式会被保存在 `gecko.json`，实际播放效果取决于 TLM 运行时对对应变量和表达式的支持。
