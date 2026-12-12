# Oleland

Oleland 是一个纯客户端的 Fabric 模组。按一下快捷键，它把你周围已经加载的世界冻结成一份快照，交给客户端进程里的一个本地原版服务端运行。在快照里你是创造模式，可以随意搭建、试验、引爆任何东西；退出时一切丢弃，真实世界分毫未动。在多人服务器上，服务器照常运行，你的角色在服务器看来只是站着不动。

> **状态：开发中，尚未发布。** 目前只实现了 Minecraft 1.21.11，完成了里程碑 M0（脚手架与自测骨架）和 M1（快照与本地服务端），其余里程碑还在进行中。

## 现在能用到哪一步

M1 交付的是内核的进入与返回主路径，只在**多人服务器**上可用：

1. 在“选项 → 控制 → 按键设置”的 **Oleland** 分类下有一个默认不绑定的按键“进入或离开沙盒”，先把它绑到一个键。
2. 在服务器的世界里按它：以你为中心 9×9 个区块的已加载世界被冻结成快照，你以创造模式进入由本地原版服务端运行的沙盒，出生在原来站的那一格。
3. 再按一次：回到真实世界，位置不变，沙盒和它的临时世界目录一起删除。在服务器那边，你的角色一直停在原地。

这条路径由自测的 `sandbox` 场景把关：连着测试服进入、退出 20 轮，每轮比对快照和沙盒里的方块，还要确认服务器那边本体的坐标始终不变，说明见 [`selftest/README.md`](selftest/README.md)。

下面这些还没有，对应后面的里程碑：

- **单人世界**暂不支持，按键后会提示需要连接服务器（M4）。
- 沙盒期间，真实服务器的聊天和系统消息还没有隐藏；长时间停留也还没有验证（M2）。
- 自定义标签和组件还没有按连接隔离，目前只适合在原版服务器上使用（M2）。
- 背包、生命值、实体、时间和天气还没有复制，沙盒里的你是一个空背包的创造模式玩家（M3）。
- 退出弹窗、`.litematic` 导出、Litematica 投影来源和屏幕上的“沙盒中”标识都还没有，现在再按一次按键就是直接放弃（M5–M7）。

## 计划中的功能

- **一个内核，两种内容**。快照可以来自真实世界，也可以来自 Litematica 投影（作为可选依赖）。
- **单人和多人共用同一套内核。**
- **沙盒里是纯原版逻辑。** 红石、TNT、流体、实体都由本地服务端按原版规则运行，可以用原版命令。
- **不惊动服务器。** 沙盒期间不向服务器发送任何操作，本体的位置不变。
- **导出**。退出时可以选择把改动或整个快照区域导出为 `.litematic` 文件，也可以放弃。

## 操作方式（计划）

1. 按快捷键进入沙盒；快捷键默认不绑定，未绑定时改为打开设置界面。`/oleland` 打开设置界面。
2. 在沙盒里像在原版创造模式里一样游玩。屏幕上会有“沙盒中”的标识。
3. 退出时在窗口里选择：导出改动 / 导出整个快照区域 / 放弃 / 继续编辑。

## 构建

需要 JDK 21（1.21.11 节点）和网络连接。Gradle 由仓库里的 wrapper 提供，不用单独安装。

```bash
./gradlew :1.21.11:build :1.21.11:buildAndCollect
```

产物在 `build/libs/<模组版本>/`：`oleland-<模组版本>+1.21.11.jar` 和对应的源码 jar。

工程用 [Stonecutter](https://stonecutter.kikugie.dev/) 管理多个 Minecraft 版本。`src/` 里始终是“当前激活版本”的源码，目前是 1.21.11；`versions/` 下的另外两个节点（26.2、26.3）还没有实现。

| 任务 | 作用 |
|---|---|
| `./gradlew :<版本>:buildAndCollect` | 构建某一个版本 |
| `./gradlew "Set active project to <版本>"` | 把 `src/` 切换成另一个版本的写法 |
| `./gradlew "Reset active project"` | 切回提交时使用的版本，提交前运行 |
| `./gradlew :<版本>:runClient` | 启动开发客户端 |

每个版本的模组元数据和依赖版本在 `stonecutter.properties.toml` 里。

## 自测

仓库带一套全自动自测，不依赖手工试玩，说明见 [`selftest/README.md`](selftest/README.md)。

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File selftest\run-selftest.ps1
```

## 目录结构

| 路径 | 内容 |
|---|---|
| `src/main/java/io/github/kelemiao/oleland/` | 模组源码 |
| `src/main/resources/` | `fabric.mod.json`、mixin 配置、图标、语言文件 |
| `selftest/` | 自测框架：启动器脚本和只在自测时编译的测试入口 |
| `docs/design.md` | 设计文档，以及之后追加的核实结果和变更 |
| `docs/porting-1.21.11.md` | 内核从 26.2 移植到 1.21.11 时，每个挂载点的核对记录 |
| `settings.gradle.kts`、`stonecutter.gradle.kts`、`build.gradle.kts` | Stonecutter 配置和各版本共用的构建脚本 |

## 借鉴与致谢

Oleland 的沙盒内核移植自 **[Simulatica](https://github.com/hotpad100c/simulatica)**（MIT 许可，Copyright © 2026 Ryan100C）的“工作间”内核。Simulatica 已经在 26.2 上解决了本构想最难的部分：

- 在客户端进程内运行一个本地服务端，并通过原版的内存通道登录进去，同时保持与真实服务器的连接存活；
- 在真实会话和本地会话之间切换客户端的世界、玩家和游戏模式；
- 用数据包闸门和任务重定域，防止两个世界的数据互相串入；
- 为每条连接分别保存注册表标签和服务器资源包的归属，并隔离 Fabric API 客户端网络模块的单例。

Oleland 把这套内核移植到 Minecraft 1.21.11，并把内容来源从 Litematica 投影换成了真实世界的快照，另外加入了单人支持、`.litematic` 导出和自测框架。文件对照见 [`docs/porting-1.21.11.md`](docs/porting-1.21.11.md)，Simulatica 的许可全文见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)。

## 许可证

[MIT](LICENSE)。由 Simulatica 衍生的部分同时受其 MIT 许可约束，声明随模组 jar 一同分发。
