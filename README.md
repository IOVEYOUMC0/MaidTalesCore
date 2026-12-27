# MaidTalesCore

[MaidTales](https://github.com/IOVEYOUMC0/MaidTales) 的 Paper / Folia 前置插件。它提供共享 API、资源安装器、模型和音效包管理、中国象棋及国际象棋服务。游戏逻辑由本体运行。项目基于车万女仆（Touhou Little Maid），素材、代码和手绘 GUI 图片分别授权。

## 安装

安装 CraftEngine、BetterModel 及同批的 `MaidTalesCore` 和 `MaidTales`。以本体的 [内容包锁](https://github.com/IOVEYOUMC0/MaidTales/blob/main/gradle/content-pack.lock.properties) 确认前置提交，按服务端版本选取文件名中 `-mc` 后缀相同的一对 JAR。替换插件前完整停服，替换后完整重启。首次安装后再重启一次，让 CraftEngine 和 BetterModel 读取生成资源。

| Minecraft | Paper API 构建参数 | 插件字节码 |
| --- | --- | --- |
| 26.4 | `26.4.build.71-alpha` | Java 25 |
| 26.3（默认） | `26.3.build.175-stable` | Java 25 |
| 26.2 | `26.2.build.135-stable` | Java 25 |
| 26.1.2 | `26.1.2.build.74-stable` | Java 25 |
| 1.21.5～1.21.11（逐版构建） | `<MC>-R0.1-SNAPSHOT` | Java 21 |

前置用 JDK 25 构建。运行时还要满足 CraftEngine 和 BetterModel 各自的版本要求，BetterModel 3.8.0 的 Paper 插件需要 Java 25。在 Paper 26.4-71 上，BetterModel 3.8.0 无法启用，隔离服使用的是 3.10.0-SNAPSHOT-566 开发版。以上为构建目标，未逐版完成 Paper 和 Folia 实机验收。

| 内容 | 服务器路径 |
| --- | --- |
| 模型和声音包配置 | `plugins/MaidTalesCore/model-assets.yml` |
| 外部声音包 | `plugins/MaidTalesCore/sound-packs/` |
| 运行时清单、动画及协议版本 | `plugins/MaidTalesCore/runtime/` |
| 内置附魔数据包 | `plugins/MaidTalesCore/datapacks/maid_enchantments/` |
| CraftEngine 内容 | `plugins/CraftEngine/resources/touhou_little_maid/` |
| BetterModel 模型 | `plugins/BetterModel/models/touhou_little_maid/` |

管理员可用 `/maidtalescore packs` 切换模型和声音包，改动在完整重启后生效。`/maidtalescore reload` 用于重新释放模型、运行时清单并请求 BetterModel 重载。保留 `/tlmlib` 和 `/xiaomenglib` 命令。授权节点为 `maidtalescore.admin`，原有 `xiaomengmaidlib.admin` 继续有效。两者默认授予 OP，任一节点被显式拒绝时均拒绝。

### 从旧版升级

1. 完整停服并备份世界、插件数据和自定义资源。
2. 移出旧插件 JAR。将 `plugins/XiaoMengMaidLib/` 改名为 `plugins/MaidTalesCore/`，将 `plugins/XiaoMengMaid/` 改名为 `plugins/MaidTales/`。若目标目录已存在，先核对两份数据，避免覆盖。
3. 保留 CraftEngine 和 BetterModel 中的 `touhou_little_maid` 目录、现有物品 ID、语言键和声音命名空间。若曾手动禁用附魔数据包，升级后核对 Paper 按新插件名注册的 `MaidTalesCore/maid_enchantments`。
4. 放入同批新 JAR，完整重启并检查协议、模型、声音和附魔包日志。外部插件的依赖声明及按名称查询的调用改用新插件名。原有 Java 包名保持不变，协议文件由前置生成，请勿手动改写。

## 附属接口

从 `26.3.0-alpha.8` 起使用内容协议 2。本体与前置需要同批升级。前置提供共享类型、Molang 运行时和手办预览服务，本体启用后向 Bukkit 注册 [MaidService](paper-api/src/main/java/io/github/tlm/folia/api/paper/MaidService.java)。只安装前置时查询该服务会返回空值。

只需工位、子命令、女仆快照和内置菜单的附属可以仅编译引用 `tlm-paper-api` 与 Paper API。运行时通过前置加载共享类，不要把接口打入附属 JAR。在附属的 `paper-plugin.yml` 中声明依赖。

```yaml
dependencies:
  server:
    MaidTalesCore: {load: BEFORE, required: true, join-classpath: true}
    MaidTales: {load: BEFORE, required: true, join-classpath: false}
```

```java
var service = Bukkit.getServicesManager().load(MaidService.class);
if (service == null || !service.hasCapability("workstation")) return;
var keys = service.workstationProviders();
```

在 `onEnable` 里取得服务，停用时调用 `service.unregisterAll(this)` 并丢弃引用。对工位的查询与存取必须在已加载方块的所属区域执行。模拟操作禁止改动库存，真实操作按返回数量结算。女仆视图为不可变快照，打开菜单时本体会重新检查实体、玩家、所有者和距离。手办预览服务会替换完整导入清单，只应由负责导入的本体在工作线程调用。

## 构建

在 [MaidTalesCore 仓库](https://github.com/IOVEYOUMC0/MaidTalesCore) 根目录使用 JDK 25。Windows 将以下命令的 `sh gradlew` 换为 `.\gradlew.bat`。

```sh
sh gradlew :tlm-folia-api:jar :tlm-paper-api:jar :molang:jar
sh gradlew :plugin:jar
sh gradlew :plugin:jar check -PmcVersion=26.4 -PpaperApiVersion=26.4.build.71-alpha
sh gradlew check
python -m unittest discover -s tools/tests
```

- 编译共享接口和运行时无需准备上游模组资源。Gradle 组为 `io.github.tlm.folia`，三个模块为纯 Java 接口 `tlm-folia-api`、Paper 接口 `tlm-paper-api` 和表达式运行时 `molang`。前置插件成品包含三者。
- 构建前置 JAR 需要同级的 `TouhouLittleMaid-26.1-gizmo_fix_26.2` 原模组源码目录。也可用 `-PtlmSource=<模型包根目录>` 指向 [gradle.properties](gradle.properties) 中所示的 `touhou_little_maid-1.0.0` 目录，包含默认模型及 `assets/littlemaid_peco/sounds/maid/` 音频。成品位于 `plugin/build/libs/MaidTalesCore-<version>-mc<MC>.jar`。默认 26.3 还会生成无后缀副本供旧脚本读取，只安装一份。
- `check` 的模型清单验证还需 Python 和本体的 `tools/check_model_manifest.py`。支持与本体同级检出或放在本体的 `Reference/` 下，其他路径通过 `-PmaidTalesRoot=<本体仓库根目录>` 指定。
- 协议和运行时路径见 [TLMContentContract](api/src/main/java/io/github/tlm/folia/api/TLMContentContract.java)。模型转换用法见 [转换器说明](converter/README.md)。

## 授权与致谢

| 组件 | 适用条件 |
| --- | --- |
| 源代码，包括 api、paper-api 共享接口和 molang | [GPL-2.0](LICENSE) |
| 上游转换素材 | [CC BY-NC-SA 4.0](LICENSE-ASSETS)，仅限非商业使用，须保留署名并按相同方式共享 |
| 手绘 GUI 图片 | [保留所有权利](LICENSE-GUI-IMAGES)，仅允许随未修改的官方发行包整体再分发 |
| 语音素材 | 同时受原作者授权条款约束，使用或分发前请核对 [第三方声明](THIRD-PARTY.md) |

上游来源和作者署名见 [THIRD-PARTY.md](THIRD-PARTY.md)。使用或分发包含素材的制品时，须遵守各组件的授权条件。
