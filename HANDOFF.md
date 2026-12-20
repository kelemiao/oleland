# Oleland 项目交接

> 更新时间：2026-12-20（Asia/Shanghai）  
> 仓库：`C:\IdeaProjects\oleland`  
> 当前分支：`wip/sync-features`  
> HEAD：本文件随本轮的最后一个提交一起入库，提交号以 `git log -1` 为准；它之前的三个提交见“Git”一节。  
> 当前版本字段：`0.3.37`。工作区在提交之后是干净的。

本文件记录当前进度、用户累计目标、已有证据和交接步骤。开始下一轮工作时先检查源码与 Git 状态，并 `git fetch origin`；不要假定上游没有更新（协作者会直接往 `main` 推功能）。

## 当前状态摘要

- 上一份交接里悬着的三件事都有了结果。Lithium 随机刻空指针：在用户同版的 Lithium、C2ME、ModernFix 都在场的环境里运行时确认修好了。TNT 复制机：有了端到端的自测场景 `tntdupe`，它照出来并修掉了两个接管时的毛病，其中最要紧的一个是“切换落在活塞行程中间，被推的方块丢失”（另一个是晚到一步的红石线让中继器永远不再判定）。红石锁漏斗、普通漏斗、Servux 容器：`sync` 里各有检查，全过。
- 新增场景 `pistonclock`（64 格内、永不停歇的活塞钟），照出来并修掉了另外三件事：切在一串包的中间、冻结期间积压的方块事件解冻后删方块、收尾的补写取消了还在路上的方块实体数据。
- 回归里另有一个和本轮改动无关的失败（`export` 读到写了一半的文件），两头都修了。
- 交付物在桌面：`C:\Users\kelemiao\Desktop\oleland-0.3.37+1.21.11.jar`，SHA-256 `b1a348fbb13b761fb4bb5325ff74e99e4f492c18c23016d60c8fe86a0c0203d9`。
- 还没做的只有一件要紧的：**用户自己的真机验收**。用户的 `mods` 目录里装的仍是 `oleland-0.3.30+1.21.11.jar`；换上新 jar、到真实服务器上试自己的 TNT 复制机，由用户来做，代理不动用户的游戏目录。

## 用户目标

### 上一轮列的问题和结果

1. 服务器传送命令后，沙盒坐标与服务器落点逐位一致。**已完成**（`docs/design.md` 第 24.46 节；`sync` 里落点误差平方为 0）。
2. 传送到新区时，Servux 方块实体 NBT 先于地形发布。**已完成**（第 24.46 节；213 个新区块 0 个没同步完就发布）。
3. 用户 1.21.11 客户端进沙盒报错、大量实体进不去。**已完成**：Lithium 的空指针（第 24.46 节）、Lithium 与 C2ME 一起在场时服务端的线程停在半路（第 24.51 节）、高实体负载下的进入（第 24.46 节）。运行时验证见“最近验证记录”。
4. 漏斗等红石元件必须继续工作，重点是 TNT 复制机。**开发环境里完成**：`tntdupe` 端到端；接管窗口这一块的工作在第 24.45、24.49、24.52、24.54 节。用户真机上那台机器没有试过。

### 前序累计目标（不变）

- 沙盒按单人世界方式运行本地服务端，保留真实服务器连接与画面；进入时准确复制地形、实体、时间、天气、难度和方块实体状态，接管之后机器从真实服务器当时的状态接着走。
- 大实体、大区块的进入性能；退出后没有幽灵方块。
- Servux 同步实体、容器和传送后的新区；Xaero 小地图沿用真实服务器的地图。
- 设置里可以关顶部“沙盒中”的标识。
- Carpet 由玩家自己装，Oleland 不内嵌；任意模组的绝对兼容需要按具体组合验证，不能未经测试承诺。
- 最终 jar 放桌面并推送 GitHub。本轮已做。

## Git

本轮的提交（旧到新）：

| 提交 | 内容 |
|---|---|
| `1aa0420` | POI：快照区块与补丁区块的兴趣点延后登记并限速（修 `POI data mismatch: never registered`）。 |
| `da0d01f` | 合入 `origin/main`（0.3.36），版本升到 0.3.37。 |
| `b246883` | POI：离玩家近的区块先登记，每拍最多 32 个；`sync` 增加入口区块的 POI 检查。 |
| 本文件所在的提交 | 接管窗口与活塞行程（第 24.45、24.49、24.52、24.54 节）、新场景 `tntdupe` 和 `pistonclock`、Lithium 与 C2ME 下的死锁和关游戏卡住（第 24.51、24.53 节）、导出原子落盘（第 24.55 节）、文档和这份交接。 |

- 2026-12-20 20:08 `git fetch` 之后：`origin/main` 是 `3a8f0c7`（0.3.36），分支包含它的全部提交，`main` 上没有分支缺的东西。推送前 `origin/wip/sync-features` 停在 `36a7bde`，这次推送是快进，没有改写历史。下次提交前重新 fetch 核对。
- 上一轮交接里的“未提交的 POI 改动”已经全部进了上面三个提交。

## 本轮的修复（都是 0.3.37）

细节都在 `docs/design.md`，这里只留入口。

### 接管窗口与机器状态（第 24.45、24.49、24.52 节）

- 进入沙盒不是按键那一拍完成的：沙盒要等玩家在快照里安定。这期间 `SandboxSession.takingInFrozen` 冻住沙盒的模拟，真实服务器继续发来的方块、方块实体和实体变化由 `catchUpOnTheWayIn`、`EntityMirrors.catchUp` 折进来，解冻前对齐时间、按已流逝的时间重排计划刻、唤醒中继器比较器火把。
- 补写的方块落位后要把紧挨着它的元件再看一眼（`SnapshotChunkGenerator.noteNeighbours`），否则晚到一步的红石线让读它的中继器永远不再判定。
- 切换开始时从屏幕取的那份镜像是唯一一次；切换之后不再从屏幕重抓（原来抓回的是沙盒自己刚写回去的回声）。

### 切换落在活塞行程中间（第 24.54 节）

- 活塞的一次行程，服务器分三拍才说给客户端，被推的方块本身不在任何包里（方块事件只发给 64 格内的玩家）。切换落在两头之间，沙盒里就是“方块离开的位置空了，方块谁也没拿到”。
- 修法六处，都在 `SandboxSession`：认出行程的开始、4 拍内不切、最多等 12 拍（`noteTheStrokesThatBegin`、`takeOverWhenNoStrokeIsOnTheWire`、`releaseWhenNoStrokeIsOnTheWire`）；线上安静过 20 毫秒才切（`theWireIsQuietForTheChange`）；最终读屏之后不再折包（`takeInStateClosed`）；仍然被切在中间的行程收尾时按开始的包补完（`Stroke`、`finishTheStrokesOnTheWire`）；丢掉冻结期间积压的方块事件、让活塞重新问一遍（`forgetTheBlockEventsQueuedOnTheWayIn`，新的 `mixin/session/ServerLevelAccessor`）；收尾那次补写带上“重放”标记（`replayingReal`）。

### Lithium、C2ME 在场时（第 24.51、24.53 节）

- 区块加载事件里不再立刻补写，挪到下一拍；接管期间只碰已经完整的区块（`SandboxSession.loadedChunk`）。原来和 Lithium 的流体检查、C2ME 的区块升级互相等死。
- 关游戏时等沙盒服务端最多 10 秒（`SandboxServer.halt(true)`）。带 C2ME 时备着的那个服务端在实体存储刷盘里停不下来，原因没有查明。

### 兴趣点（第 24.47、24.48 节，已提交）

- 快照区块和补丁区块的 POI 延后登记，解冻后每拍离玩家近的先处理，最多 32 个区块、1 毫秒预算。

### 导出（第 24.55 节）

- `LitematicExport.write` 先写同目录的 `.part`，写完原子改名。自测的 `readOrNull` 同时接住 1.21.11 的 `ReportedNbtException`。

## 客户端日志发现与风险

- 用户客户端：`C:\Users\kelemiao\Desktop\狗修金的pcl\1.21.11`；`mods` 与 `logs` 在其下。日志只读参考，不要改用户的模组目录、配置或存档。PCL 的 `LatestLaunch.bat`、`启动脚本.bat` 里有用户的登录令牌，不要读、不要打印。
- 该客户端装着 Lithium `0.21.4+mc1.21.11`、C2ME、ModernFix。本轮把同样三个版本装进开发客户端和一份 287 模组的副本，运行时确认第 24.46 节的空指针修法有效（开发环境 `sync` 12 轮没有再出现 `RandomTickingSectionDataHelper.addAt`）。
- 真机日志里的“5 秒内服务端未接管”对应第 24.51 节的死锁，已修并有运行时记录。
- 早期崩溃报告里的 Microsoft OpenJDK 25 `C2 CompilerThread0` 崩溃没有在本地复现，和游戏逻辑的异常是两件事。
- 用户换上新 jar 之后的第一次真机日志还没有人看过：那是下一轮的第一手材料。

## 其他功能状态

| 目标 | 状态与边界 |
|---|---|
| 快照、本地服务端、进入退出时保留屏幕与真实连接 | `sandbox` 20 轮 2205 项覆盖；包路由、线程归属和退出回放要一起维护。 |
| 漏斗和 ticker | `sync` 里入口处原本被红石锁住的漏斗、补丁区块里的漏斗都有检查；不等于所有红石机都通过。TNT 复制机有 `tntdupe`，活塞钟有 `pistonclock`。 |
| 服务器命令、管理员过滤、命令回执 | 已实现；`sync` 结尾前让启动器把玩家 `op` 回来，否则清场命令会让被撤销 OP 的测试玩家被测试服踢出。 |
| Servux 两代协议、MiniHUD、NEB | 有 `sync` 的 Servux 新地形检查和以前的 release/modded 记录；新的第三方版本仍要按目标组合验证。 |
| 其他玩家、聊天、真实世界方块同步 | `sync` 有检查。 |
| 退出后幽灵方块 | 真实区块批量更新拆分、合并、退出时重放；若复现，查 section 更新顺序和 buffer 生命周期。 |
| Xaero 地图共用真实服务器身份 | 有可选 mixin 和包路由隔离；本轮没有带小地图的 release 回归。 |
| Carpet | 不内嵌；`carpet` 39 项通过，覆盖规则、命令、假人、Scarpet、tick rate 和退出清理。 |
| 顶部沙盒标识开关 | 已完成，`sandbox-hud` 默认开启。 |
| 导出 `.litematic` | 上游功能；本轮改为原子落盘，`export` 6 轮通过。写失败时留下的 `.part` 没有清理逻辑（很少见）。 |
| 性能 | 同时只跑一个沙盒服务端；`heavy` 3800 实体通过。没有所有模组、所有世界规模的性能预算。 |

配置默认值以 `OlelandConfig.java` 和 `config/oleland.properties` 为准。

## 最近验证记录（2026-12-20，项目测试环境，不是用户真服）

| 检查 | 结果 | 说明 |
|---|---|---|
| `sync` | PASS 43 项 | 含落点、Servux 新地形、入口和补丁区块的漏斗与 POI、接管窗口的 TNT 引信、迟到实体。 |
| `tntdupe` ×3 | PASS，各 23 项 | 复制机进沙盒接着复制、拆掉不影响真实服务器、退出原样、第二个沙盒再复制。对照：同一个相位下修法关 6 轮 0 过、开 8 轮 8 过。 |
| `pistonclock` ×3（另有连跑 6 轮） | PASS，各 15 项 | 没有一次读数发现丢方块。 |
| `sandbox -Iterations 20` | PASS 2205 项 | 含故意造的边角情形；日志里那条 ERROR 是场景自己找了确认的。 |
| `heavy` | PASS | 3800 个实体全收齐。 |
| `carpet` | PASS 39 项 | |
| `dimension` / `singleplayer` | PASS 12 项 / 9 项 | 上游场景抽查。 |
| `export` ×6 | PASS，各 18 项 | 第一遍失败一次，见第 24.55 节；修后连跑 6 轮。 |
| `soak -SoakSeconds 30` | PASS 68 项 | 是 30 秒，不是默认的 10 分钟。 |
| `release`（隔离副本，287 个模组） | PASS 22 项，第 483 轮 | 最终代码打出的带自测的 jar；32.6 秒，两次沙盒，接管 245 和 152 毫秒，客户端日志 0 条 ERROR。上一轮是第 482 轮，在活塞的修法之前。 |
| mixin 审计 | 53 个 mixin、106 处，0 问题 | `python -I selftest/audit-mixins.py …`，范围是 `mixin/session`。 |
| 客户端日志 | 没有意外的 Oleland ERROR/WARN | 只有上面两处场景故意造的。 |
| 用户真机 | **没有做** | 由用户换 jar 后在真实服务器上试。 |

哪段代码跑的哪些场景：`sync` 到 `dimension` 这十个场景跑在加导出修法之前的代码上；那之后的改动只有 `LitematicExport`、`ExportTest`、注释，和一个只在渲染线程上读写的字段去掉的 `volatile`。`export`、`singleplayer`、`soak` 和 `release` 第 483 轮跑在最终代码上。

常用入口（都不要并行跑，它们共用测试世界和端口）：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File selftest\run-selftest.ps1 -Scenario sync
powershell -NoProfile -ExecutionPolicy Bypass -File selftest\run-selftest.ps1 -Scenario tntdupe
powershell -NoProfile -ExecutionPolicy Bypass -File selftest\run-selftest.ps1 -Scenario pistonclock
powershell -NoProfile -ExecutionPolicy Bypass -File selftest\run-selftest.ps1 -Scenario sandbox -Iterations 20
```

本轮的循环脚本和日志在仓库外：`~/.zcode/scratch/oleland-tntdupe/`（`regression.sh`、`regression-tail.sh`、`scenario-loop.sh`，日志在 `runs/`；`runs/reg-old-1745/` 里留着 `tntdupe-1` 那次自然失败的现场，`runs/reg/export-first-failed*.log` 是 `export` 那次失败）。`release` 的副本是 `~/.zcode/scratch/oleland-release/full`，结果在它的 `results/` 里，下一个编号是 484。

## 构建产物

- `stonecutter.properties.toml` 的版本是 `0.3.37`。
- 交付：`C:\Users\kelemiao\Desktop\oleland-0.3.37+1.21.11.jar`，717,523 字节，2026-12-20 20:32，SHA-256 `b1a348fbb13b761fb4bb5325ff74e99e4f492c18c23016d60c8fe86a0c0203d9`。`fabric.mod.json` 版本 0.3.37，161 个类，不含自测类。仓库里同一份在 `build\libs\0.3.37\`。
- 桌面上的旧 jar（0.3.12 到 0.3.32）没有动；用户 `mods` 目录里装的仍是 `oleland-0.3.30+1.21.11.jar`。都不要代理去清理或替换。

```powershell
.\gradlew.bat :1.21.11:clean :1.21.11:build :1.21.11:buildAndCollect
```

Gradle 要用机器上默认的 JDK 25（Stonecutter 0.10.1 要求）；把 `JAVA_HOME` 指到 JDK 21 再起 Gradle 会在 settings 阶段失败。带自测的 jar（给 `release` 用）是 `:1.21.11:build -Poleland.selftest=release`，产物在 `versions\1.21.11\build\libs\`，干净构建会把它清掉。

## 后续办理顺序

1. **用户真机验收**（用户做）：把 `mods` 里的 0.3.30 换成桌面的 0.3.37，到真实服务器上开自己的 TNT 复制机，进沙盒看它接着复制，拆掉它、退出，核对真实服务器上那一台没受影响；顺带看红石锁漏斗和 Servux 容器。之后把 `logs\latest.log` 交给下一轮读（只读）。
2. 读真机日志时先找这几样：`Sandbox: the change waited`（等了几拍、有没有 `a piston stroke half told`）、`is finished in the sandbox`（收尾补了几次行程）、`Could not make a sandbox ready`、任何 Oleland 的 ERROR，以及关游戏时有没有 `has not stopped 10 s`。
3. 真机上若复制机仍然不对：用 `tntdupe` 的办法逐拍记录屏幕和沙盒服务端两侧的机器状态（`build/selftest/result.txt.trace` 是样板），先确认是行程的问题（第 24.54 节）还是别的；`tntdupe` 搭的是一台 98 个方块的机器，用户的可能不同。
4. 第 24.54 节留下的边界，按需要再做：粘液块、蜂蜜块拐弯的推拉只按直线记；被推的带方块实体的方块补完时实体是空的；补完不还原被活塞推的实体；连接卡住超过 4 拍的行程靠收尾补。
5. 带 C2ME 时备着的沙盒服务端关游戏时停不下来，原因没查明（第 24.53 节）；有了 10 秒上限，不影响退出，但值得看一次线程转储。
6. 下次改到接管、包路由或 mixin：重跑 `sync`、`tntdupe`、`pistonclock`、`sandbox -Iterations 20`，并在 287 模组的副本里跑一轮 `release`（下一个编号 484）；动了 Xaero 相关的代码要带上小地图回归。

## 排查时不要丢失的约束

- **线程。** 1.21.11 的客户端把收到的包排进队列，每帧由渲染线程在 `Minecraft.runTick` 里清一次（`PacketProcessor.processQueuedPackets`），一个包一个包地先经 `SandboxSession.dispatch` 折进来、再交给原版处理。本模组的 `PacketMixin`、`ClientPacketListenerMixin` 挂在这条路上，所以折包和切换都在渲染线程上；“安定”那个字也是队列里的一个包，由它发起的切换落在清空一串包的中间，从拍里发起的不会。沙盒服务端的工作在它自己的线程上，由 `started.execute` 交接。别把“网络线程”当成折包的地方（本轮的文档和注释曾经写错，已改）。
- 机器状态不能只查“方块和 NBT 存在”；还要查方块实体 ticker、计划刻、随机刻数据、方块事件、实体和 TNT 引信、POI 及红石更新，以及活塞有没有行程在途。
- 传送流程的顺序：真实服务器传送 → 预载落点 → 暂存真实区块 → 询问/重试 Servux → 数据完整或受限回退 → 发布区块 → 玩家精确落点并刷新显示。
- 自测不并行；循环脚本遇到不通过就停；只结束自己启动的进程，按进程号。`run-selftest.ps1` 每次挑一个空闲端口并重写 `run-selftest\server\server.properties`；跑 `release` 要另外起测试服（只听 127.0.0.1）。
- Carpet 有专门验证，但“所有模组一定兼容”不是现有测试能证明的结论，以用户的具体模组组合做回归。
- “jar 放桌面”不代表可以清理桌面上的旧文件，也不代表可以修改用户的 `mods`、配置或存档。
- 中文文档和提交说明用 Read 或带 UTF-8 的 Python 读写，`grep`、`git` 的控制台输出会是乱码；本机的 `grep` 是 ugrep，模式以 `/` 或 `-` 开头会被当成选项。
