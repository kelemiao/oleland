# 自测框架

Oleland 用全自动自测代替手工试玩。每次运行一个“场景”，由客户端内部的测试入口断言客户端状态，最后写出 `PASS` 或 `FAIL`。整个过程不发送任何按键或鼠标操作，所以可以反复运行，也可以无人值守运行。

## 组成

| 位置 | 作用 |
|---|---|
| `run-selftest.ps1` | 启动器。启动本地测试服，再启动带自测入口的开发客户端，收集结果，最后停服 |
| `java/.../selftest/SelfTest.java` | 客户端入口。只有游戏目录里存在 `oleland-selftest.properties` 时才工作 |
| `java/.../selftest/SelfTestProperties.java` | 启动器写在上述文件里的参数 |
| `java/.../selftest/SelfTestRun.java` | 驱动一个场景：记录每项检查，写结果文件和进度文件；每拍开头把控制权交给场景一次（`Stage.tickStart`） |
| `java/.../selftest/JoinWorld.java` | 每个场景共用的开头：连接测试服，等启动器放好标记方块 |
| `java/.../selftest/SmokeTest.java` | 场景 `smoke` |
| `java/.../selftest/SandboxTest.java` | 场景 `sandbox` |
| `java/.../selftest/SoakTest.java` | 场景 `soak` |
| `java/.../selftest/SyncTest.java` | 场景 `sync`：四项真实服务器同步、接管窗口状态与 TNT 引信、命令映射与过滤、传送新地形、红石掉落，以及 Servux 的近处先问、容器先知后模拟、数据没到的区块不模拟 |
| `java/.../selftest/RouteProtectionTest.java` | 场景 `routeprotection`：实际原服命令同步开启，沙盒内原生嵌套进度与停止指令不外泄；原服连接原样且原服实际回应进度不变 |
| `java/.../selftest/IntegratedArchiveTest.java` | 场景 `integratedarchive`：无作弊单人原始世界直接命令读取 V2 同刻档案，核对实际原生规则、容器/计划刻/玩家；继续运行并正常保存重开 |
| `java/.../selftest/PlatformTerrainUiTest.java` | 场景 `platformterrainui`：实际原单人 V2 静态档案、暂停菜单实验库、官方双核心实际地形证明、取消退役及原版计划刻拒绝，脚本 `kernel/static-terrain-ui.ps1` 使用独立审核测试模板；不进行在线账号登录 |
| `kernel/static-terrain.ps1 -OfflineSyntheticLogin` | 可选真实合成离线玩家原版初次登录控件，复制已审核平台和严格 region 到全新的回环单身份测试实例；核对明确新出生点及空背包，生产审核实例仍在线模式且不登录账号 |
| `kernel/static-terrain.ps1` | 独立 Fabric 原生静态档案到两个官方核心的完整区块证据、拒绝及退出 |
| `kernel/acceptance-matrix.ps1` | 同一隔离源码候选按实际场景依次验收，保留源码/构建/模组摘要及逐项报告；多个不同配置各自运行，不能冒称任意组合 |
| `java/.../selftest/HeavyTest.java` | 场景 `heavy`：先 `/summon` 3800 个盔甲架再进沙盒，检查沙盒服务端收齐全部实体，并量进入/退出掉帧 |
| `java/.../selftest/CameraTest.java` | 场景 `camera`：验证客户端独占相机在沙盒内关闭后不会在退出时被错误恢复 |
| `java/.../selftest/ExportTest.java` | 场景 `export`：进沙盒改一块石头，用 `/oleland export changes`、`/oleland export all` 导出并读回 .litematic 核对 |
| `java/.../selftest/FieldUiTest.java` | 场景 `ui` 在本地沙盒内取样、步进、触发断点、对照两次记录并验证不同窗口和缩放下的屏幕输入。直接调用 Screen 的输入方法，不操作系统鼠标和键盘。 |
| `java/.../selftest/SingleplayerTest.java` | 场景 `singleplayer`：从标题界面新建一个单人世界，进沙盒改一块石头再退出，核对单人服务端还在、世界没被改 |
| `java/.../selftest/LitematicaTest.java` | 场景 `litematica`：写一个 3x3 石台的小 `.litematic` 并让 Litematica 读进来、摆到脚下，把内容来源设成 Litematica 投影，核对沙盒里就是投影里的石头 |
| `java/.../selftest/DimensionTest.java` | 场景 `dimension`：进沙盒后在沙盒里发换维度的命令，核对沙盒自行结束、回到真实世界的维度与身体原位，并留下原因日志 |
| `java/.../selftest/TntDupeTest.java` | 场景 `tntdupe`：在真实测试服上搭一台 TNT 复制机并开动，进沙盒后它接着复制；在沙盒里拆掉它，真实服务器上的那台不受影响；第二个沙盒里再复制；最后清场 |
| `java/.../selftest/PistonClockTest.java` | 场景 `pistonclock`：在玩家头顶架三台永不停歇的活塞钟，错开接管时刻，检查每次服务端读数都能找到恰好一个红石块，三台钟在沙盒和返回后的原服均继续运转，最后清场 |
| `java/.../selftest/CarpetTest.java` | 场景 `carpet`：把 Carpet 当作玩家安装的普通模组，验证它在沙盒服务端原生生效，规则、命令、假人、脚本、tick rate 有效且退出后清理，第二个沙盒从默认状态开始 |
| `java/.../selftest/CarpetPlusTest.java` | 场景 `carpetplus`：装上 TIS Addition 与 Gugle 的 Carpet Addition 两个附加包，验证附加包命令只在沙盒里应答、规则门控（`commandManipulate` 关→开，客户端命令树跟着刷新）与退出后复位、Carpet 假人独立加载远处区块并在被杀后卸载、`/tick rate 40` 与 `/tick freeze` 只作用于沙盒（冻结状态下退出也正常） |
| `java/.../selftest/ModdedTest.java` | 场景 `modded`：自己进 NEB + 完整模组测试服，检查进沙盒、带组件装备（含服务器专有附魔与潜影盒内容）跨到沙盒服务端、破坏方块只到沙盒、40 秒真实服务器保活、真实更新保留、退出撤销 |
| `java/.../selftest/ReleaseTest.java` | 场景 `release`：不用启动器，由 `release/launch.ps1` 在游戏目录副本里启动 |
| `java/.../selftest/ServerWithoutTags.java` | 把测试服扮成缺标签的服务器（`sandbox`、`soak`、`release` 共用） |
| `release/` | 场景 `release` 的三个脚本：搭副本、启动测试服、启动客户端 |
| `audit-mixins.py` | 不启动游戏，把每个 mixin 的注入点逐个对到游戏字节码上 |
| `../build.gradle.kts` 里的自测接线 | 只在带 `-Poleland.selftest=<场景>` 时，把 `selftest/java` 编进开发用的模组并注入入口 |

发布的 jar 里没有任何自测代码：不带上述属性时，这些源文件不参与编译。

复测界面可在仓库根目录执行 `.\selftest\run-selftest.ps1 -Scenario ui -ViewDistance 4 -TimeoutSeconds 280`。截图位于 `run-selftest/client/field-captures/`。核对导出内容另跑 `-Scenario export`。自测和普通构建分开执行，分发前重新运行不带 `-Poleland.selftest` 的构建。

## 运行

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File selftest\run-selftest.ps1
```

请先亲自接受隔离测试服务器适用 EULA，保留 `run-selftest/server/eula.txt`；脚本不会替用户接受。会在桌面上弹出一个 Minecraft 开发客户端的窗口，测试结束后它自己关闭。常用参数：

| 参数 | 含义 |
|---|---|
| `-Scenario <名称>` | 要跑的场景：`smoke`（默认）、`sandbox`、`soak`、`sync`、`camera`、`carpet`、`carpetplus`、`heavy`、`export`、`singleplayer`、`litematica`、`ui`、`dimension`、`tntdupe`、`redstoneclock` 或 `pistonclock` |
| `-StaySeconds <秒>` | `smoke`：客户端进入世界后停留多久，默认 10 秒 |
| `-Iterations <次数>` | `sandbox` 默认 20 轮，`pistonclock` 默认 1 轮。多轮活塞测试复用三台运行中的钟，错开接管时刻 |
| `-SoakSeconds <秒>` | `soak`：沙盒开多久，期间测试服照常运转，默认 600 |
| `-ViewDistance <区块数>` | 测试服让玩家看多远，2 到 32，默认 6；模拟距离取它和 6 里小的那个。调大它（例如 16）量的是全量快照在“看得很远”的服务器上的开销。测试客户端自己的渲染距离是 16，所以看得到那么多 |
| `-TimeoutSeconds <秒>` | 启动客户端后最多等多久，默认 900 秒 |
| `-StartupTimeoutSeconds <秒>` | Gradle 最多用多久把游戏进程启动起来，默认 300 秒。超过就判定启动失败，并显示 Gradle 到那一刻的输出 |
| `-ServerOnly` | 只启动测试服并检查它能响应控制台命令，不启动客户端 |
| `-ServerJar`、`-JavaExe` | 指定服务端 jar 和运行服务端用的 Java。默认取 Loom 缓存的原版服务端 jar 和本机的 Java 21 |

只检查自测代码能否编译、不启动游戏：

```bash
./gradlew :1.21.11:classes -Poleland.selftest=smoke
```

启动游戏之前先核对 mixin。挂载点写错不是编译错误，要等游戏应用 mixin 时才崩溃；这个脚本半分钟内就能查出来：

```bash
python -I selftest/audit-mixins.py <游戏 jar> <解包后的 Fabric API 类目录> src/main/java/io/github/kelemiao/oleland/mixin/session <缓存目录>
```

游戏 jar 用 Loom 缓存里带 Mojang 名字的那一个（`~/.gradle/caches/fabric-loom/minecraftMaven/…/minecraft-merged-1.21.11-*.jar`）。`javap` 取自 `JAVA_HOME`，没有就取自 `PATH`。第一个参数必须是**游戏**的 jar：传了模组自己的 jar，缓存里记下的就是空的类清单，每个 mixin 都报 `NO TARGET`，这时要删掉缓存目录里空的 `*.txt` 再重跑。脚本还会查处理方法和目标方法的静态与否是否一致。

### 实际独立入口与 ViaFabricPlus 回归

仅用隔离开发客户端，不使用实际账号或玩家存档。三个新场景及 `-FreshServer` 创建新回环源服；已有测试 EULA 必需。

```powershell
# 专用测试 Fabric 模板、Java 21 和同版桥接 JAR
./selftest/kernel/independent-entry.ps1 -Template <test-template> -Java <jdk21-java.exe> -BridgeJar <bridge.jar>
# 单独以独立原版 JVM 接收实际游戏命令生成的档案
./selftest/kernel/receive-embedded.ps1 -Template <test-template> -Java <jdk21-java.exe> -BridgeJar <bridge.jar> -Archive <archive.oleland> -Review ('d'*64)
# 隔离开发客户端安装 ViaFabricPlus 4.4.15，使用已核实官方 26.2 服务端及 JDK25
./selftest/run-selftest.ps1 -Scenario via26 -ServerJar <26.2-server.jar> -JavaExe <jdk25-java.exe> -TimeoutSeconds 480
```

第一项真实命令导出，然后启动另一客户端；检查配置错误不掉原服，再确认后仅从开发测试代码注入一次性离线回环接收端。分发代码仍需要正式在线身份、模板审核；验证原服通道确实关闭、实际 Minecraft 登录、恢复箱子及背包、拒绝嵌套、原生时钟、返回标题与进程退休。 0.3.96 增加实际生成红石方块、组合协议、Field Cut 面板 J 键原生步进、真实每刻功率、未加载标记、历史游标与CSV逐行验收。 0.3.97 增加真实生存玩家状态、第二个独立接收目录、真实玩家放置与耗用、当前冻结检查点、标题真实按钮/库键盘选择/确认，再次原生登录恢复与退役；不使用真实在线账号，截图在`run-selftest/client/field-captures/`。第二项单独核对同一档案的接收和十刻推进。Via 项实际客户端 API 选择协议，官方源服下发新版硫块，检查沙盒原版放置/选取/掉落组件，返回后原服独立确认空气和原物品。无合成物品替代网络数据。


## 内核隔离测试

在项目根目录用 JDK 21 或更高版本执行。第二个脚本需要 1.21.11 开发客户端生成的 Loom 类路径。两个脚本均不连接服务器。

```powershell
./selftest/kernel/run.ps1
./selftest/kernel/machines.ps1
```

前者检查会话转换、服务启动互斥、准备与排队取消、启动时重复取消、执行器拒绝任务、异常退出、桥接协议与能力约束。后者检查不同线程和嵌套回调的连接归属、清理条件、机器成组放行、Servux 就绪索引、唤醒队列次序和并发去重。活塞检查覆盖六个方向的伸出与回缩、负载丢失、进度不同、方向冲突、落地状态不一致和特殊方块。

### 单人存档与分层动画回归

从隔离开发客户端副本执行（不得打开玩家保存的世界）：

```powershell
./selftest/run-selftest.ps1 -Scenario singleplayer -Iterations 20 -TimeoutSeconds 720
./selftest/run-selftest.ps1 -Scenario ui -ViewDistance 4 -TimeoutSeconds 280
```

单人场景不启动额外专用测试服，分别新建创造（可作弊）和生存（不可作弊）存档。每种模式逐轮核对命令只在沙盒执行，复制木桶完整 NBT、盔甲架及落点方块/流体计划刻；退出后核对原存档实体、物品、进度与方块，包含进入中取消、菜单暂停恢复、跨维度、模拟服务崩溃及重载。在关闭时强制存在暖备，核对暖备退休。除了主动注入的预期故障日志，数据包处理失败及玩家登录失败均判为测试失败。

UI 场景实际经过工具菜单、转场、三页连续切换与反向、缩放和减少动效；同帧对照各层位置与文字交接，保留实机中间截图。构建正式包时不带自测属性。

### 内嵌输入与接管回归

`run.ps1` 中的 `InputEvidenceTest` 验证采集编号、未登记键、乱序、暂存和回放、退出清理，以及超时与有效回复的 500 次竞争。游戏测试在独立客户端副本和已有许可记录的本机测试服中串行运行。不要使用玩家存档。

- `sync` 用 `PretendServux` 对两个确实问过的箱子返回截断数据。一个第二次收到有效答复，另一个三次后解除区块等待，随后收到两份有效答复，只能接收一次。传送落点附近另一只箱子的回复至少延迟 40 刻，比较器应从 7 变为 15。另查接管冻结期间本地取消跟踪不会移除原有 TNT，解冻后恢复正常移除路由。退出后按键和报告都不可再查到旧会话。
- `sandbox -Iterations 9` 第 7 轮在服务端首次加载每个镜像时检查难度与按键时一致，并验证 91 个实体在本地服可见，客户端对象在接管、返回时保持一致。第 8、9 轮分别用 Servux 第二代和第一代协议回复错误类型、正确类型和重复数据，核对实际实体状态与接收数。无 Servux 的轮次不应出现请求记录。
- `realservux` 使用下面的[发行测试](#真实-servux-与运行中造石机)。核对传送落点箱子的应用状态、后补区块数和实际收包计数。它与上面的可控故障测试分开运行。

### Paper / Folia 独立平台

先核实官方 1.21.11 Paper JAR 的 SHA-256，用明确批准的摘要编译插件（不启动 JAR、不下载编译库）：

```powershell
./selftest/kernel/build-platform.ps1 -PaperJar $paperJar -ApprovedSha256 $paperJarSha256
```

脚本从经审核 JAR 的 Paper API 和内嵌依赖提取编译类路径，复用本地 Gradle 缓存的编译期注解（亦可显式传 `-CompileOnly`）；生产平台桥存到 `build/libs/<版本>/platform`，测试夹具留在新建的 `build/kernel-tests/platform-build-*`。两个插件绝不装进真实玩家实例。

使用新建并核对的专用模板：`server.jar` 为相应官方核心；`cache/mojang_1.21.11.jar` 必须匹配核心声明的既有 Mojang 文件摘要；原已有同版 Minecraft 测试许可 `eula.txt`，测试时才放测试夹具到 `plugins`，不复制真实存档或管理员名单。生产桥由审查后的暂存步骤加入。分别执行：

```powershell
./selftest/kernel/platform.ps1 -Action inspect -Kind PAPER -Template $paperTemplate -Bridge $platformBridge
./selftest/kernel/platform.ps1 -Action run -Kind PAPER -Template $paperTemplate -Bridge $platformBridge -ApprovedSha256 $paperApproved
./selftest/kernel/platform.ps1 -Action inspect -Kind FOLIA -Template $foliaTemplate -Bridge $platformBridge
./selftest/kernel/platform.ps1 -Action run -Kind FOLIA -Template $foliaTemplate -Bridge $platformBridge -ApprovedSha256 $foliaApproved
```

摘要必须是人工审核并批准的完整安装摘要，不是仅供应商服务器 JAR 的校验和。普通诊断使用同一 `ServerDiagnostics probe paper|folia`（现有 Java/模板/堆/桥/批准摘要/输出目录参数）。所有端口为回环，Paper 测试原版冻结/1/10/100 刻、速率、恢复；Folia 验证两个实际不同所有权的区域及拒绝全局时钟，均检查卸载点、干净退出和拒绝迟到请求。不要将正常启动或单点观察算作玩家世界可迁移或全插件已兼容。

### 独立 Fabric 信号记录

先按独立桥接构建方式构建 `:1.21.11:fabricBridge` 与 `:1.21.11:bridgeFixture`，用既有许可和经核实安装的本机隔离模板运行：

```powershell
./selftest/kernel/dedicated.ps1 -Template $template -Java $java -BridgeJar $bridge -FixtureJar $fixture -SignalTest
```

真实原版侦测器/灯的 11 个连续 GT 读数检查脉冲；额外三次 100 刻步进验证仅保留最后 240 帧。还检查卸载、无可用属性与确定信号分级，重复探针、冻结无重复、停用清空、重绑新一代和退出后拒绝消息。仅使用指定测试夹具，正式桥不会创建或修改探测方块。

### 连续活塞接管

```powershell
./selftest/run-selftest.ps1 -Scenario pistonclock -Iterations 24 -TimeoutSeconds 480
$results = Get-Content build/selftest/result.txt
$ms = @($results | ForEach-Object {
    if ($_ -match 'the change came [0-9]+ ticks \(([0-9]+) ms\)') { [int]$Matches[1] }
} | Sort-Object)
if ($results[0] -ne 'PASS' -or $ms.Count -ne 24) { throw 'incomplete run' }
($ms[11] + $ms[12]) / 2
```

统计从按键到观察到沙盒接管的毫秒数，包含首轮。另看客户端日志的 `confirmed … recent piston strokes` 与 `takeover after`，分别用于确认提前交接和统计等待刻数。服务端只将已落下的红石块和移动实体中实际携带的红石块计入负载。活塞头不计入。若只看到活塞头，缺失检测应失败。

### 安装检查与独立进程

安装检查测试使用无可执行代码的模拟包。总会测试缺少许可文件与未接受许可的情况。仅当本地 `run-selftest/server/eula.txt` 已有许可记录时，才额外测试安装内容变化、复制边界和单次启动限制。

### 用发行客户端包检查本地安装

只使用已核实来源的独立测试模板。模板中需已有 `server.jar`、用户自行接受的 `eula.txt`。Fabric 还需要预先安装好 1.21.11 依赖、Fabric API，且不能预装桥接或实验夹具。检查模板中的 `config`、`mods`、`libraries`、`versions`、`.fabric` 目录，确保可以将其完整复制到测试目录。命令在仓库根目录运行。

```powershell
./gradlew.bat :1.21.11:buildAndCollect :1.21.11:fabricBridge
$java = (Get-Command java.exe).Source
$client = 'build/libs/0.3.88/oleland-0.3.88+1.21.11.jar'
$main = 'io.github.kelemiao.oleland.kernel.execution.ServerDiagnostics'
$bridge = 'build/libs/0.3.88/bridge/oleland-fabric-bridge-0.3.88+1.21.11.jar'
$template = 'run-selftest/server-combined054'
& $java -cp $client $main inspect fabric $template 1536 $bridge
```

逐项核对输出的文件和来源。认可后，使用同一个 Java 执行以下命令并手动输入末行 `sha256=` 后的总摘要。不要自动从检查结果批准新摘要。Vanilla 的两个命令均使用 `vanilla`、对应模板、堆上限和 `'-'` 作为四个安装参数。

```powershell
$approved = Read-Host 'Approved SHA-256'
& $java -cp $client $main probe fabric $template 1536 $bridge $approved 'build/kernel-tests/probes'
```

核对 `PASS process exited cleanly` 和退出码。只有 Fabric 会验证单步。每次生成新的 `work=` 目录，保留测试世界与日志供复查。请勿将这些目录上传。只使用可信程序，独立 JVM 拥有当前用户的系统权限。

### 运行失败与回收测试

在前面的 Fabric 安装检查后，用相同 JDK、1536 MiB 堆和已审核的摘要运行。以下脚本分别创建三个独立目录，不需要实验夹具。

```powershell
$work = 'build/kernel-tests/recovery'
New-Item -ItemType Directory -Force -Path $work | Out-Null
javac --release 21 -encoding UTF-8 -cp $client -d $work selftest/kernel/BridgeRecoveryTest.java
if ($LASTEXITCODE) { throw 'Test compilation failed' }
& $java -cp "$client;$work" io.github.kelemiao.oleland.kernel.execution.BridgeRecoveryTest $template $bridge $approved $work
```

预期依次通过 `REJECT`、`CANCEL`、`RECOVER`。第一轮本地日志应记录 DataVersion 校验失败，三轮都不能留下崩溃报告或出现停服异常。有既有测试许可时，`run.ps1` 还会构建临时 Java 测试进程，检查握手前退出、第二个区块读取中断线或取消，以及排队请求和旧会话拒绝。

### 运行控制台与快照测试

另有独立进程诊断。只传入自己信任、已安装依赖、已有 EULA 接受记录的 1.21.11 原版或 Fabric 测试服目录。目录内入口须为 `server.jar`。示例目录属于本机测试夹具，不随仓库分发。

```powershell
$java = (Get-Command java.exe).Source
$template = 'run-selftest/server-combined054'
./selftest/kernel/dedicated.ps1 -Template $template -Java $java
```

脚本只复制启动程序、依赖、配置、模组和已有许可记录。在 `build/kernel-tests/dedicated-<随机值>` 生成独立的本地回环测试服，保留日志和数据供检查。不会复制源世界，不会自动接受 EULA。默认根据英文控制台输出识别版本与就绪，验证冻结、1 / 10 / 100 刻后世界时间、调速、恢复与退出。若模组改变了命令或输出，应先核查日志。

对带 Fabric API 的 1.21.11 测试服可以单独构建服务端桥接与测试夹具。两者分别映射，自测脚本直接使用产物，不再从客户端 JAR 提取类。正式桥接只包含服务端入口、控制协议与原版区块读写。只有在 Oleland 创建的独立 JVM 提供回环连接凭据时才启用。测试夹具只可放入临时测试服。

```powershell
./gradlew.bat :1.21.11:fabricBridge :1.21.11:bridgeFixture
$bridge = 'build/libs/0.3.88/bridge/oleland-fabric-bridge-0.3.88+1.21.11.jar'
$fixture = 'versions/1.21.11/build/bridge-test/oleland-bridge-fixture-0.3.88+1.21.11.jar'
./selftest/kernel/dedicated.ps1 -Template $template -Java $java -BridgeJar $bridge
./selftest/kernel/dedicated.ps1 -Template $template -Java $java -BridgeJar $bridge -FixtureJar $fixture -SnapshotTest
```

第一轮只有桥接，不生成测试机器。服务端在模拟线程读回时间、冻结状态与速度。第二轮单区块实验额外装入测试夹具。

脚本创建三个相互独立的测试目录，顺序运行源世界与两个恢复世界。只有源世界放置测试方块。检查库存、状态、计划刻、拒绝错误输入、冻结读取和迟到请求。记录每个世界的实际输出，分别比对源世界两次采样以后的十个游戏刻。每次运行的证据在脚本输出的 `probe.log`。

使用同一桥接包与测试夹具运行跨区文件实验。

```powershell
./selftest/kernel/dedicated.ps1 -Template $template -Java $java -BridgeJar $bridge -FixtureJar $fixture -GroupTest
```

六个独立服务端进程依次启动。源服以固定种子关闭结构生成，运行跨区文件的活塞、侦测器、灯、漏斗和水流。五个恢复服分别从第 2、3、4、5、7 刻恢复。先核对放行前的活塞方向、进度、负载、漏斗与箱子的物品数和冷却，再与源服逐刻比对后续十个游戏刻。额外检查进度非法、缺少部分区块和运行中读取。日志中的 `TRACE` 是运行时读数，`RESTORED` 是第一次步进前的机器读数，`VERIFIED` 是加载后重新序列化核对的结果。

0.3.84 起还会在源服第 2 刻的事件阶段结束后依次为右区块、左区块、右区块的三台活塞通电。查看 `PASS interleaved piston events`、`VERIFIED pending block events=3` 与后续四轮的 `=0`。第 3 刻的 `pendingLoads` 应包含三个进度 0.5 的闪长岩负载。测试还会拒绝跨区重复顺序、混用队列、未知方块和错误参数等输入。单区块测试另检查缺少事件元数据时拒绝恢复。区块传输必须同时更新桥接包和控制端。

0.3.85 起，`-GroupTest` 还会生成一枚已点燃 TNT、一组 17 个紫水晶碎片和一组 3 个落地绿宝石。第 4 至第 5 刻之间，前两者从相反方向跨越 X = -512。绿宝石先构造、后入队，用于暴露新进程编号变化导致的落地相位偏移。0.3.93 加入由原版创建的第四个执行实体（下落沙），第 7 刻跨区、第 14 刻原版落在 X=-508。五轮恢复均应输出 `VERIFIED active entities=4`（恢复取样均在落地前）。复核 `active` 内每个 UUID、位置、速度、执行刻数、年龄、堆叠数及引信。原版 `DoubleTag` 将正负零编码成同一个值，速度比较仅统一零的符号，不舍入非零分量。源服应输出 `PASS active entity order and 15 rejected entity mutations`，及 `PASS 4 rejected falling state mutations`。单区块测试应输出 `VERIFIED active entities=0`，并拒绝未加载的实体存储、有拾取目标的掉落物和缺失实体元数据的快照。

用同一份已核验的测试模板，单独运行玩家登录实验。需要已有的 1.21.11 Loom 映射和运行类路径。脚本只在为本次实验新建的三个目录里启用离线测试身份，服务端限定 `127.0.0.1`、单人、无远程控制台。请勿对外转发端口。正式安装配置仍保持在线验证。

```powershell
./selftest/kernel/dedicated.ps1 -Template $template -Java $java -BridgeJar $bridge -FixtureJar $fixture -PlayerTest
```

脚本依次运行源服、重复槽位拒绝用例和干净接收服。只有源服安装测试夹具。无窗口客户端使用游戏本身的 `Connection` 与包编解码器，处理配置注册表、物品同步、位置确认与断开。测试刻意推迟传送确认，并核对游戏连接和控制通道的独立读数。两次成功登录都应看到 `PASS native login`、`PASS frozen` 和 `PASS blocked wrong profile`。中间的 `INSTALL` 拒绝配有 `PASS duplicate stack refused before login`。最后检查 `PASS independent source and clean receiver`。日志和测试世界仅保留在本机。

### 玩家与跨区机器同刻交接

沿用上述模板、Java、桥接包及夹具。与单玩家测试相同，只使用回环地址和隔离的离线测试身份。

```powershell
./selftest/kernel/dedicated.ps1 -Template $template -Java $java -BridgeJar $bridge -FixtureJar $fixture -CombinedTest
```

脚本串行启动四个 JVM。源服的玩家位于区块 `(-33, 42)`，相邻区块为 `(-32, 42)`。捕获游戏刻 2 到 13 作为对照。故障接收服在登录时将箱内红石从 37 改为 36，预期 `PASS rejected container drift`，步进与解冻都应失败。随后两个干净接收服分别从第 3 刻与第 2 刻开始，只有正式桥接包，均不安装测试夹具。

检查两组 `SESSION verified +0` 至 `+10` 和两条 `PASS same frozen tick`。脚本对照游戏包里的玩家和背包，再核对每刻的区块坐标、游戏刻、方块与生物群系、容器、方块与流体计划刻、事件及活动实体。方块实体按位置比较，队列保留执行顺序，跨进程不比较本地生成的队列标识。缺失落点、未加载区块、延迟传送确认、断开和重连也必须受限。

### 规则扩展隔离

分别执行下面两轮，检查原版模式从未挂载测试入口，以及启用后只在沙盒运行时产生配对回调。测试入口只在自测构建里登记。两轮之间保留各自的 `build/selftest/result.txt`。

```powershell
$prior = $env:ORG_GRADLE_PROJECT_olelandLogicProbe
try {
    $env:ORG_GRADLE_PROJECT_olelandLogicProbe = '0'
    ./selftest/run-selftest.ps1 -Scenario ui
    Copy-Item build/selftest/result.txt build/selftest/vanilla-result.txt
    $env:ORG_GRADLE_PROJECT_olelandLogicProbe = '1'
    ./selftest/run-selftest.ps1 -Scenario ui
    Copy-Item build/selftest/result.txt build/selftest/adapter-result.txt
} finally {
    $env:ORG_GRADLE_PROJECT_olelandLogicProbe = $prior
}
```

## 真实 Servux 与运行中造石机

`realservux` 使用带自测入口的发行映射包、专用客户端副本和本机一次性 Fabric 测试服。测试会放置结构、强制加载区块并传送测试玩家。只在新建的平坦测试世界中运行。需要服务端启用 Servux 实体同步，安装 `world/generated/oleland/structures/stone103.nbt` 夹具，授予离线测试账号 OlelandRelease 命令权限。结构文件和整合包均不随仓库分发。

先按发行测试说明准备独立客户端目录，启动仅监听 127.0.0.1 的测试服。下面的 `$copy` 和 `$properties` 分别指向该客户端副本和这个测试服的 server.properties 文件。测试构建只用于自测。

```powershell
./gradlew.bat :1.21.11:build '-Poleland.selftest=release'
$testJar = (Resolve-Path 'versions/1.21.11/build/libs/oleland-0.3.88+1.21.11.jar').Path
./selftest/release/launch.ps1 -Scenario realservux -Dest $copy -ServerProperties $properties -Jar $testJar -Run 1 -Xmx 5G
```

原服生成至少三枚 TNT 后才进入。沙盒服务端独立记录 240 刻内的 TNT 数量、间隔及滞留情况，检查真实 Servux 的方块实体回答。随后由原服跨区块传送，核对落点箱子的 64 颗钻石和比较器强度 1，连续读取 50 个服务端刻并退出。测试不会注入模拟 Servux 回答。每轮使用干净的测试世界，以免之前的机器和计划刻影响结果。

## 测试服

- 本机 Loom 缓存里的原版服务端 jar，运行在 `run-selftest/server/`（不入库）。
- 只监听 `127.0.0.1`，端口每次运行时随机选取；`online-mode=false`；超平坦世界，不生成生物；视距 6（`-ViewDistance` 可改）。
- 世界首次生成后复用，所以不会每次重新生成地形。
- 启动器通过服务端的标准输入发送控制台命令，并实时读取它的控制台输出。

## `smoke` 场景

这个场景回答的是“这套自测框架本身能不能工作”，也就是双向的数据通路是否畅通：

1. 等客户端加载完成，连接测试服，等玩家周围 3×3 的区块加载好。
2. 检查会话：连接是打开的、是远程会话（不是单人、不是内存通道）、维度是主世界。
3. **服务端到客户端**：`JoinWorld` 让客户端在玩家东侧的一条线上挑出第一个**当时还不是金块**的位置并报告给启动器，启动器在那里放一块金块，客户端等它出现在自己的世界里。
4. **客户端到服务端**：客户端执行 `/time set`，等新的时间回传到自己这边。为此启动器会在玩家上线后用控制台把测试玩家设为 OP。
5. 在世界里停留 `StaySeconds` 秒，期间不能掉线，然后结束。

客户端连上以后每秒写一行进度，启动器据此知道该在什么时候做什么。

## `sandbox` 场景

这个场景验收的是内核：在连接测试服的状态下，打开并关闭沙盒 20 次（`-Iterations` 可以改），每次都查三件事——接管的那一刻屏幕上和客户端里什么都没变，沙盒里的操作到达的是沙盒自己的服务端，退出之后沙盒的痕迹一点不剩。

启动器在玩家上线后放三个标记方块：金块在东侧（同 `smoke`），钻石块在西侧两格，绿宝石块在北侧两格，并用控制台 `data get` 记下服务器那边玩家的坐标。放标记之前它先把玩家传到固定的落点，因为世界是复用的，上一次运行把玩家留在哪里取决于当时发生了什么；上一次运行中断时，客户端报出来的标记位置可能是它当时站的地方，所以把玩家传回测试点之后，启动器按两个位置的差把标记坐标平移过去，客户端也按自己此刻的位置去找标记（第 207、208 轮）；放每个标记之前先把那个位置清成空气，放完还把绿宝石块上方一格也清成空气，每一步都等服务器确认，那一格稍后要放东西。开服时关掉三类会走动的生物的刷新（`spawn_mobs`、`spawn_monsters`、`spawn_wandering_traders`）。客户端等三个标记都到达、并且绿宝石块上方确实是空气之后，以 OP 身份执行 `/kill @e[type=!minecraft:player]` 清掉原有的生物和它们掉落的物品（每 10 拍两次，直到模拟距离之内只剩玩家），再等已加载的区块数 20 拍不变，也就是服务器视距内的区块都到了（视距大的时候服务器要一两秒才把远处的送完），才交给场景（`world-cleared`，400 拍为限）。模拟距离之外的生物这条命令够不着，它们也不会动，只记一笔。最后把世界的天气、难度、边界和玩家的效果放回场景起头要的样子（晴、普通、整个世界那么宽、没有效果），因为测试世界在多次运行之间复用。之后每一轮做这些事：

1. **转头，然后请求进入。** 先把玩家转到一个和上一轮不同的朝向：水平角每轮多转 75°，几轮之后就超过 ±180°，不归一；俯仰角在 ±60° 之间轮换。等屏幕上的画面确实转到了新的朝向（`picture-shows-the-look`），等真实世界静下来——没有段在排队编译，没有排队待处理的光照更新，服务器视距内的区块也都到了（`world-becomes-still`）——再等屏幕上的段连续 5 拍不变（`picture-settles`）。原因是渲染器算“哪些段看得见”是一点一点来的，刚画好的一段会把它后面的段带进可见列表。然后等真实世界是这一轮要的样子（`world-as-asked`）：第 3 轮之前让真实服务器下起雨来、难度设成困难、以玩家为中心把世界边界设成 64 格宽、给玩家 30 秒的速度效果，等雨涨满；第 4 轮之前让雨停、其余还原，按键时雨正在往下落；其余各轮等雨停干净。这个等待排在“有没有备好的沙盒”之前：等的时候后台又会备好一个，那一项要紧接着按键看。第二轮里先让玩家跳起来，离地三拍之后再请求。
   请求之前记下进入前的世界、玩家、游戏模式、坐标、朝向、背包、生命值、经验、聊天栏，以及屏幕上有哪些段、它们各自用的是哪个网格对象。场景开头还把游戏里每一个客户端包类对着沙盒的路由表数一遍（`every-packet-routed`）：沙盒发来的每一类包都得有去处，不能有没考虑到的。其中时间包（`ClientboundSetTimePacket`）在沙盒接管之后是要上屏的（`sandbox-time-shows`）：从那一刻起屏幕上的钟是沙盒的服务端的，它在接人时被对到屏幕上的时间；接人的路上它说的那一句丢掉。第一轮请求之前，先把已经在后台准备的那个沙盒放弃掉，为的是让第一个沙盒确实从按键那一刻现起，把冷启动那条路也走到。
2. **准备期间。** 第一轮里按键之后沙盒的服务端在后台启动，这段时间每一拍都查世界还是真实世界：世界、玩家、游戏模式的对象没换，连接还是真实服务器那条，没有界面，`singleplayerServer` 是空的（`world-goes-on-while-preparing`）。从第二轮起没有准备期：请求的那一拍就开始接人。第二轮先确认请求被接住了、沙盒没有打开，要等本体落地（`asked-for-in-the-air`、`waits-for-the-ground`）：原版服务器会把一个不再发位置包、又没有东西可站的玩家当成在飞行，四秒后踢掉。
3. **接管的那一刻**，也就是沙盒开始接管的第一拍：
   - 世界、玩家、游戏模式的对象、客户端的连接都还是进入前那几个（`same-world`、`same-player`、`same-game-mode-object`、`same-connection`、`real-connection-kept`）；没有本地服务端（`no-local-server`），没有界面（`no-screen`），摄像机还是玩家（`same-camera`）。沙盒自己的监听器指向屏幕上那个世界（`sandbox-listener-bound-to-the-world`），游戏模式是创造（`creative-mode`）。
   - 玩家还在请求时站的地方、看着请求时的方向（`player-stays`、`look-unchanged`）。背包第一格的东西和选中的格子没变（`inventory-kept`），生命值和经验没变（`health-and-experience-kept`）。
   - 从第二轮起，沙盒是事先待命的（`made-ready-first`）：按键之后 300 毫秒之内接管（`in-charge-at-once`，实测 90 到 185 毫秒，多数 130 到 165 毫秒；骑矿车那一轮曾经是 6 到 13 毫秒，那是个毛病，见下面“实现时确认过的几件事”里“第二句话”那一条）。接管之后的第一拍还问一次沙盒的服务端：玩家脚下的 3×3 区块是不是都跟上来了（`in-charge-when-settled`）。接管要等的就是这一步：早两拍接管，这两拍里服务端改的方块谁也不告诉。接管之前扣着的出站包这时都放行了（`nothing-kept-back`）。沙盒的服务端看得、模拟得和真实服务器一样远，而不是按这台客户端自己的设置（`sandbox-sees-as-far`）。
   - 屏幕上的段和按键时一样多（`sections-on-screen-unchanged`），按键前画好的网格一个都没有被换掉（`meshes-kept`），没有段还等着编译（`view-complete`）。窗口标题和按键时一字不差（`title-unchanged`）。
   - 沙盒的服务端手里的世界就是屏幕上的（`sandbox-has-the-time`、`sandbox-has-the-weather`、`sandbox-has-the-difficulty`、`sandbox-weather-stays`，下雨那轮还有 `sandbox-has-the-border`、`sandbox-has-the-effect`）：在它自己的线程上读它的游戏时间、一天的时间、雨量、难度、边界和它的玩家身上的效果，和屏幕上接管那一刻的一样；它的天气规则是关着的，时间规则是真实服务器的。
   - 时间没有跳（`time-does-not-jump`：一拍之内走的不超过 20 拍），雨量和是否在下雨没变（`weather-unchanged`，雨正在停的那轮容许 0.1 的走动），难度没变（`difficulty-unchanged`）；`#minecraft:mineable/pickaxe` 还是原来那个对象（`tags-kept`），维度类型和注册表也还是（`registries-kept`）；聊天栏里的消息条数没变（`chat-kept`）。
4. **沙盒里。**
   - 沙盒服务端那边的玩家就在本体被留下的位置（`server-starts-where-the-body-is`）。问它的方式是让它在自己的线程上回答，客户端的线程不等：曾经在这里等过最多五秒，结果被“进入时掉帧”的检查量成了 800 毫秒，其实全是测试自己造成的。
   - 第一轮里，接管之后让**真实服务器**在旁边放一个下落的钻石块（启动器从控制台 `summon`，不是客户端的通道），一秒多以后落地，这时沙盒已经开着。屏幕上那一格不能变成钻石（`real-change-kept#1`），退出之后才变（`real-change-after-return#1`）。
   - 快照有客户端已加载的全部区块，沙盒的服务端也把它装进来了（`snapshot-as-wide-as-loaded`）。按键之前记下离玩家五个区块外的一格地面（在服务器视距 6 之内，原先 9×9 的范围之外）；接管之后在沙盒服务端自己的线程上读那一格，要和客户端记下的一样。同时查快照的范围不小于服务器视距，并且服务器按原版的圆形公式发给客户端的区块一个不缺。屏幕上留的是客户端自己的区块，所以屏幕上有的，沙盒的服务端里就必须有，否则是看着有地、脚下是虚空。每一轮还量一次抄区块的价钱（把一节的 4096 格塞满 300 种方块，再抄一份），写进记录。
   - 时间照常走：游戏时间过了多少拍，一天的时间也过了多少拍，两边都没有谁来设它（`time-goes-on`）。第二轮在沙盒里待够 100 拍，超过服务器踢悬空玩家的四秒，确认没被踢（`not-kicked-for-hovering`）。
   - 下雨那轮在沙盒里用命令把时间设成夜、天气放晴、难度设成和平（`time-command-shows`、`difficulty-command-shows`、`weather-command-shows`）：屏幕从接管起是沙盒说了算，时间和难度要在一个对时周期之内上屏，雨要照原样在 100 拍左右落完，这一轮为此多待一会儿。雨正在停的那轮，沙盒里的雨照原来的速度继续落（`rain-goes-on-going-down`）。
   - 从按键到接管之后 40 拍，屏幕上最长的一次断帧：第一轮 400 毫秒以内，之后 100 毫秒以内（`no-stutter-when-entering`）。每轮的记录里写着它发生在按键之后多少毫秒，好分清是启动服务端的那一下还是换过去的那一下。
   - 接管后的第一拍里就用命令在头顶上方四格放一块石头，20 拍之内必须上屏（`acts-at-once`，实测第 2 拍，现起的那个第 3 拍）。第 279 轮骑矿车的那一次它没有上屏：沙盒早接管了两拍，见 `in-charge-when-settled`。沙盒的服务端刚把玩家搬进快照时，脚下 3×3 的区块要过一两拍才 ticking，这之前服务端改的方块原版不会告诉任何人；接管要等的就是这一步。
   - 第一轮用命令删掉金块，等它从屏幕上消失（`sandbox-command`）。之后每一轮模拟真人：徒手挖掉钻石块，从创造物品栏拿一块石头放进快捷栏第一格，把它放在绿宝石块上面，再把玩家挪开两格、转 90°（`break-by-hand`、`pick-item`、`place-by-hand`、`walked-away`）。挪开的地方是四个方向里第一个玩家站着不嵌进方块的位置：沙盒的服务端和任何服务器一样，自己带着碰撞走一遍玩家报来的移动，终点嵌在方块里就把人传回去。东边两格正是金块标记的格子，所以不能往那儿挪。挪开的落脚点从按键那一拍站的地方起算，高度取玩家此刻的：大合集那轮的狗会把玩家挤开（第 242 轮），按键时坐在矿车里的人比脚高 0.4125（第 243 轮）。挪开之后向沙盒的服务端问它把玩家记在哪里，要和客户端一致（`moves-reach-the-sandbox`）。
   - 沙盒没有碰真实世界的东西：没有哪个沙盒的包说的是进入前就在的实体，沙盒自己也没造出实体（`nothing-of-the-real-world-touched`），改动的区块不超过三个（`few-chunks-changed`）。
   - 沙盒的服务端不发整块包（`no-chunks-from-the-sandbox`）：客户端本来就有这个世界，而且它的是真实服务器的。沙盒的光照更新只在有方块改动的区块及其周围出现（`light-only-around-changes`），因为沙盒的服务端加载一个区块时也算一遍它的光，快照之外它的世界是虚空，那片光不是这个世界上的。
5. **退出。** 请求离开之后查两处。请求之后 4 拍内最长的一次断帧，第一轮 400 毫秒以内，之后 100 毫秒以内（`no-stutter-when-leaving`），退出本身在那一拍里花的时间也记下。请求之后的下一拍里（`left`）：沙盒已经不在了（`left-in-the-tick-after`），世界、玩家、游戏模式、连接都还是进入前那几个（`same-world-after`、`same-connection-after`、`no-local-server-after`），没有界面（`no-screen-after`）；玩家回到本体的位置和请求时的视角（`back-at-the-body`），游戏模式恢复（`mode-restored`）；金块、钻石块、绿宝石块上面都和进入前一样（`sandbox-edits-discarded`），背包、选中的格子、生命值、经验都回来了（`inventory-restored`、`health-and-experience-restored`）；时钟没有回拨（`time-does-not-step-back`：回到真实世界的第一拍比沙盒的最后一拍最多往回 3 拍），下雨那轮真实服务器的时间、雨和难度都回来了（`real-time-again`、`real-weather-again`、`real-difficulty-again`）。
   等沙盒的服务端线程结束、临时目录删掉之后再查（`inspectReturned`）：屏幕上的段只有一小撮被重画过（`few-sections-redrawn-after-return`），允许的一小撮是 4 个或二十分之一，取大的那个，因为真实世界不在屏幕上时自己也会零星重画几段，比如晚到的光照；世界还是进入前那几个对象、监听器是真实服务器那个（`still-the-same-world`）；标记方块都没被动过（`world-unchanged-by-the-sandbox`）；位置不变（`position-unchanged`）；标签还是同一个对象（`tags-kept-after`）；服务端线程已结束（`sandbox-server-stopped`），临时目录已删（`sandbox-world-deleted`）；线程数回到第一轮结束后的水平（`threads-settled`）；窗口标题还是真实世界里的那个（`title-after-return`）。
6. **最后一轮之后**，客户端写一行 `STATE SANDBOX_DONE` 并停在那里等。启动器看到这一行后，用控制台 `data get` 再读一次服务器那边玩家的坐标，并查金块和钻石块在服务器那边都还在——金块在沙盒里被命令删过，钻石块被徒手挖过——读完创建确认文件 `launcher-done.txt`。客户端看到它才继续：向**真实服务器**执行一次 `/time set`，确认它仍然响应（`real-server-answers`），再看一眼内存通道的线程数没有超过上限（`local-io-threads-bounded`），然后关闭游戏。服务器那边的坐标进入前后必须一致，不一致时整次运行判为不通过。

服务器只有在玩家在线时才能答出玩家的坐标，所以不能让客户端“固定等几秒就关”：等确认文件就没有这个时间上的赌注。

**带实体的五轮。** 第 5 到 7 轮在按键之前先往世界里放实体，放法和玩家用命令一样，等它们到了再按键；第 8、9 轮放的是一个村民、一头牛、一只僵尸和一只箱子，并让假的 Servux 替测试服回答。每一轮玩家身上都带着一把锋利 5 的钻石剑，同时还带测试服独有的 `oleland:frostbite` 3（启动器把 `selftest/datapacks/oleland-registry-test` 装进测试服，它的 `supported_items` 还引用了同服的自定义物品标签）。向沙盒的服务端核对两个附魔都在剑上（`sandbox-has-the-enchantment`、`sandbox-has-the-server-enchantment`）：这证明动态注册表条目和标签确实从真实服务器进入了沙盒，不只是原版注册表碰巧同名。

- **第 5 轮，生物。** 召两头牛（一头没有 AI；另一头有，召在玩家南边 7 格外）、一个盔甲架、一个放在地上的展示框（里面一颗钻石）、一只没有 AI 的鸡和一个掉落的木棍，另给玩家一根麦子，等六个都到了、连续两拍位置不变再按键（`summons-arrive#5`）。判断“站定了”只看位置，不看 `onGround`：客户端上远处实体的 `onGround` 只是最后一个包说的，从没动过的实体没人告诉过客户端，一直是假（第 200 轮）。有 AI 的那头牛一召出来就可能自己溜达，所以按键时它要离玩家 5 到 9.5 格，不到或超过就用命令把它放回去重等（第 228、231 轮）。接管那一刻四个都是原对象（`entities-kept#5`）。按键的那一拍同时让**真实服务器** `/kill` 掉鸡和木棍：木棍立刻没了，鸡先死、20 拍之后才移除，并掉一根羽毛。这两句话是在接管之前到、还是在沙盒期间到，测试不管，两种都要以同一个样子结束：退出之后屏幕上没有它们（`killed-ones-gone#5`）。接管那一刻还在的记下来带进沙盒；那时已经没了的从名单上划掉，沙盒的服务端已经照它造出来的那个也丢掉；真实服务器在沙盒期间新造的（比如那根羽毛）照样记下来带进去。接管之后在沙盒服务端自己的线程上读：两头牛、盔甲架、展示框按编号在、在屏幕上的位置上，读要反复问，它们的区块还在加载；两头牛有没有 AI 也和屏幕上一样，一头没有、一头有（`cows-keep-their-minds#5`）。读到之后，玩家像按快捷栏数字键那样把麦子换到手上，有 AI 的牛走过来（3.5 格以内），没有的那头不动（`cow-comes-in-sandbox#5`）；牛到了，手换回原来的格子。然后照玩家的样子发命令：把盔甲架挪到别处、往展示框里 `data merge` 一颗绿宝石，两项都要上屏（`entity-moves-on-screen#5`、`frame-item-shows#5`）；再 `/kill` 掉牛，没有 AI 的那头要从屏幕上消失（`cow-gone-in-sandbox#5`）。退出后四个都是原对象、在原位置，走开的那头牛也回来了，展示框里还是钻石（`entities-back#5`）。
- **第 6 轮，骑乘。** 召一辆矿车，用 `ride @s mount` 坐进去，等玩家在车里、位置不再动再按键（`sits-in-the-cart#6`、`pressed-while-riding#6`）。接管那一刻玩家还在车里，矿车还是原对象（`still-riding#6`、`player-stays#6`）；沙盒的服务端的玩家也在车里（`sandbox-player-rides#6`）；`ride @s dismount` 之后一拍，玩家在地上（`let-off-by-the-sandbox#6`）；退出后的第一拍又在车里（`riding-again#6`）。这一轮查完之后才把矿车清掉：先清掉的话玩家会落到地面上，位置那一条检查就不对了（第 210 轮）。清掉之后再把本体 `tp` 回测试点，上车让它在真实服务器上挪了两格，而启动器在最后要比对本体的位置（第 217 轮）。
- **第 7 轮，大合集。** 围着玩家召来 91 个实体，几乎每种一个（`SandboxTest.CROWD`）：各种动物和敌对生物，好几种带不是第一个的变种；狼和猫是玩家的，狼有 AI、被主人命令坐着；村民是雪地的农民、2 级；铁傀儡烧着火，而且烧不死；苦力怕挂在 6 格高的半空、没有重力，引信很长，按键前用命令点着；马用 `attributes` 把速度设成 0.4、弹跳设成 0.9，会晒太阳的几种戴着皮革头盔，小盔甲架由命令穿上头盔和胸甲、拿一把锋利 3 的剑和一面盾；掉落物里有附魔书和带纹饰的胸甲；船、矿车、点着的 TNT、经验球、箭、三种展示实体；另外东边一面墙上挂着画，西边一根柱子上挂着展示框，南边一根栅栏上拴着绳结、拴着一头驴。命令每拍最多发 24 条。等全部到齐（`crowd-comes#7`，逐种核对，不只数个数）、说完装备、连续三拍没人挪动，再点着苦力怕，等屏幕上它膨胀满 10 拍才按键（`screen-sees-what-is-not-told#7`）。接管那一刻 91 个都是原对象、在原位置（`crowd-kept#7`）。沙盒的服务端上有全部 91 个，按编号、按种类；马的初值还是 0.4 和 0.9，小盔甲架全副武装，尸壳（Bogged）戴着头盔，驴还拴在绳结上（`sandbox-has-the-crowd#7`）；村民的类型、职业和等级和屏幕上一样，是沙盒自己注册表里的条目（`sandbox-has-the-villager#7`）；铁傀儡还有火（`fire-carried-into-sandbox#7`）；苦力怕的膨胀接着屏幕上的数（`creeper-keeps-its-swelling#7`），随后在沙盒里炸掉，炸不到地面。狼和猫是玩家的：按键之前客户端先查过狼的主人，游戏在玩家使用宠物时就会这样查；沙盒的服务端上它的主人要是沙盒自己的玩家，不能是客户端的对象（`pet-knows-its-owner-in-sandbox#7`）。然后用命令把狗叫到跟前、右键它，坐着的狗站起来（`pet-obeys-in-sandbox#7`）。再用命令把所有盔甲架挪到玩家东边一格（`crowd-moves#7`），给马一个速度效果、给小僵尸换一顶金头盔，两样都要上屏（`crowd-changes-in-sandbox#7`）。退出后 91 个都是原对象、在原位置，经验球除外，它们在真实服务器上也会漂（`crowd-back#7`）；马的速度回到初值、小僵尸戴回皮革头盔（`crowd-as-it-was#7`）；狼和猫又是玩家的，狗又坐着（`pets-still-the-players#7`）。盯的是小僵尸的头盔而不是尸壳的：尸壳的头盔在替它挡太阳时会被磨损，真实服务器这期间会把它再发一遍，不靠沙盒还原也能回来（第 220 轮）。
- **第 8 轮，服务器肯说完整数据，第二代的格式。** 按键之前召一个村民、一头牛、一只没有 AI 的僵尸（戴着皮头盔，免得太阳晒它），在东边三格、南边一格放一只箱子；召僵尸的地方先把脚下和头两格清成空气，因为世界是复用的，那里留着以前场景放下的方块。等四个都到了、而且都是活着的再按键（`told-ones-come#8`）：上一轮清场 `/kill` 掉的大合集这时还在死，20 拍之后才移除。按键时三个都要是满血（`told-ones-whole#8`）。然后假的 Servux（`PretendServux`）替测试服回答，它照 Servux 服务端源码里的规矩读写，只是不走网络：回答按原样写成字节，交给游戏自己的解码，再从客户端收包的那一个总口递进来。它先答一句“我说，第二代”（`server-says-what-it-is#8`）；之后沙盒每问一个实体或方块实体，它按它那一代的格式把这句话读一遍，读不通、或者读完了还剩字节，就记一笔，然后照测试交给它的话回答。村民的话是一个绿宝石换一颗钻石的交易和 5 点经验；牛是速度 II、留下不走、7 点吸收，外加几句假话（在 100 格高处、每秒 5 格往下掉、生命 1 点）；僵尸是攻击力 9.5；箱子是 3 颗钻石、2 颗绿宝石，位置说成十万格外。另有三条不是沙盒的：一个从没问过的编号（长度还故意说得比包长）、把牛说成猪、把箱子说成木桶。
  接管之后查四样。问话写得对不对（`questions-in-the-servers-words#8`）：每句都读得通、不剩字节，问过的不同实体、不同方块实体的数目和沙盒自己报的一样（重问的不多算）；问到不再有新的、安静 3 拍之后才看。扣留放不放问话（`questions-pass-the-hold#8`）：沙盒期间问话要发给真实服务器，别的包照旧扣着；这两句只问路由的判定，并不真发。沙盒的服务端有了没有（`told-in-full#8`），沙盒知道得更准的有没有被回答盖掉（`what-the-sandbox-knows-better#8`：牛在按键时的位置上、满血，箱子的方块实体在原地）：在沙盒服务端自己的线程上读，每一拍重新问，两样各见到为止。最后清点（`answers-are-the-sandboxs#8`）：沙盒问了 64 个实体（61 个是上一轮正在死的）和 1 个方块实体，听到 3 和 1，不算的正好 3 条，没有还在等的。退出后像真人一样对真实世界里那只箱子按下右键，里面什么都没有（`real-chest-untouched#8`）；然后把箱子清掉，让模组重新问服务器一句，下一轮要找到的是一个说“不说”的。
- **第 9 轮，第一代的格式。** 同样的四个，假的 Servux 改说第一代：问题里在编号前多一个事务号，回答是明文的 NBT，不是长度加 GZIP。沙盒发问时要知道对方是哪一代，读回答时两种都要认得：读错的情形在第 257 轮看到过（把 GZIP 的回答当明文读，村民一个交易也没有、牛没有效果、僵尸的攻击力还是 3）；问话写错的在第 258 轮（事务号没写，7 句都不合格式）。这一轮按键时屏幕上还有上一轮清场的三个在死，沙盒问了 6 个实体。

**沙盒常驻。** 从第二轮起，请求之前先确认已经有一个沙盒在后台待命，并且什么都没露出来：服务端起来了、里面有一个玩家、客户端登录着（`sandbox-ready-before-the-key`）；此刻没有沙盒被打开（`no-sandbox-open-before-the-key`），Fabric API 的网络 addon 还是真实连接的（`addon-stays-the-real-servers`），待命的那个玩家在另一个维度里（`sandbox-waits-apart`），待命时视距和模拟距离都是 2（`sandbox-waits-small`），线程数和第一轮结束时一样（`threads-settled`）。这些只确认一次：第二轮要在半空里等几拍，每一拍都会回到这一步。从第二轮起，按键时接管的那个沙盒必须是在上一个沙盒**退出之前**就备好的（`made-ready-before-leaving`）：沙盒接管 0.3 秒后，下一个就在后台备起来，退出后马上再进不用等。最后一个沙盒退出、检查完之后紧接着进两次。第一次按键时下一个已经备好（`pressed-with-the-next-ready`），马上接管，待 3 拍就退出；第二次紧接着再按，不等第一个的服务端停完——玩家一回到真实世界就按，那个服务端还在后台停，它的线程和世界目录要到下一次退出时才查（`quick-first-server-stopped`）。这时再下一个才备了几拍，还在准备（`pressed-while-one-is-being-made`）：接管它的必须是这一个（`took-the-one-being-made`），也就是不许在它旁边再起一个服务端；它准备好就接管，1500 毫秒之内（`in-charge-after-the-wait`，实测半秒上下）。原先第二次按键要等前一个的服务端停了、世界目录删了才来，而下一个备好要的时间和它停下差不多长：按键时下一个时不时就备好了（第 319 轮），“等一个还在备的”就没有真的等到。每轮退出时还查沙盒期间（进入的读数之后到退出）屏幕最长断了多久没有新画面（`no-stutter-while-in`，上限 100 毫秒）：后台备下一个不许拖住画面。之后另有一个沙盒准备好（`sandbox-ready-after-the-last`）再被放弃（`back-to-no-sandbox`）。场景开头还查启动时的清扫（`leftovers-swept`）：启动器故意在游戏存放沙盒世界的目录里留一个 `sandbox-launchers-leftover`，游戏启动时要把 `sandbox-` 开头的残留目录都删掉。

**按键本身。** 这以前自测都是直接调 `SandboxManager.enter`，按键绑定这条路一步都没走过。最后一段把沙盒的键当成手指按着来（`SelfTest.holdSandboxKey`：按下，之后每一拍末再敲一下，因为键盘对按住的键会连发，原版对每一次连发都算一次点击）。从沙盒还在进来的路上一直按到接管之后 10 拍：进入不许被取消（`key-held-opens`），接管之后不许被退出（`key-held-stays-in`）；松开 2 拍，还在里面（`key-let-go-stays-in`）。再按住：沙盒 3 拍之内退出（`key-held-leaves`），按着的那 10 拍里不许又进去（`key-held-stays-out`）；松开 2 拍，还在外面（`key-let-go-stays-out`）。再按：又进去了（`key-pressed-again-opens`、`key-pressed-again-stays-in`）；松开，然后不用键、直接请求退出（`key-let-go-stays-in-again`、`key-then-plain-leave`）。这一段多进出两次沙盒，不计入各轮的计时。

**离开时下一个正在登录**（一段，在按键那一段之前）。沙盒用着的时候下一个就在后台登录，Fabric API 手里“当前的配置 addon”在登录的头几步里是下一个沙盒的。退出上一个沙盒时要把 Fabric API 的 addon 换回真实服务器的，原先不管手里是谁的一并清掉，下一个沙盒的配置就没有人读、再也登录不完（第 275 轮，`docs/porting-1.21.11.md` 第 9.14 节）。这个窗口只是服务端一句话的工夫：它先说配置阶段的通道，客户端答了，它才在 `BEFORE_CONFIGURE` 事件之后说后面的话；都在网络线程上，把服务端自己的线程顶住没有用（第 309 轮）。自测在一个拍的开头看见下一个沙盒的服务端起来了、登录还没开始，就请 Fabric API 的 `ServerConfigurationConnectionEvents.BEFORE_CONFIGURE` 把它顶在那里（那条网络线程上空转，至多 5 秒），在第一个见它处于配置阶段的拍按键离开，离开之后放开。查三样：离开之后 Fabric API 的配置 addon 还是按键之前那个对象（`nexts-configuration-addon-kept`）；这次离开确实落在窗口里、服务端确实被顶住了（`left-in-the-nexts-configuration`，没顶住就不算数，再进一次，至多八次）；下一个照常备好（`next-came-through`）。旧代码通过的几轮说明窗口有多窄：没顶住的两次和顶错线程的一次，第一次进入时都“落在配置阶段里”，下一个却都活着（第 305、307、309 轮）。所以“命中”必须有“顶住了”作数。把旧的清法放回去：第 312 轮 `nexts-configuration-addon-kept` 失败（addon 没了），第 310 轮 `next-came-through` 失败（连接带着 `Internal Exception: NullPointerException … onCommonVersionPacket` 断了，日志里 “Could not make a sandbox ready in the background (1 of 3 for this server)”）；修好之后第 311、313 轮通过，第一次进入就命中。

**登录不结束的沙盒**（一段，在按键那一段之后）。连接开着、登录却永远不完的沙盒原先没有人管：路上的连接断了会当拍报出来，这种不会；它会成为下一次按键认领的那一个，然后等到 60 秒的进入超时。现在登录超过 10 秒就放弃（`LOGIN_TIMEOUT_NANOS`；带 93 个模组实测一次登录 0.3 到 0.55 秒）：后台备的那个悄悄丢掉，10 秒后再备一个，按键认领着的那个进入失败并说出原因。自测进一个沙盒再退出来，让下一个在后台登录，同样把它顶在 `BEFORE_CONFIGURE` 里（这次至多 40 秒），之后要求它在 260 拍之内不再是待命的那一个、原因是“did not let the client in within”（`stuck-login-held`、`stuck-login-given-up`，实测第 199 到 200 拍），然后另一个在 320 拍之内备好（`another-made-ready-after-stuck`，实测第 211 到 212 拍）。把时间限制去掉：第 317 轮 260 拍之后它还在登录。这一段让 `sandbox` 场景长 20 多秒。备沙盒失败从 0.1.3 起记 WARN，不记 ERROR：判定要求客户端日志里没有 Oleland 的 ERROR，而这一条是模组自己处理掉的，玩家也没有要求过那个沙盒（第 320 轮就是被这一行判成不通过的）。

**沙盒的服务端在玩家进去之后崩溃**（一段，在上面两段之后）。0.1.3 的正式包放进带着 93 个模组的副本里直接启动（第 327 轮，见“`release` 场景”），后台备着的那个沙盒的服务端一启动就崩，还把一份崩溃报告写进了游戏的 `crash-reports`。于是有了这一段：进一个沙盒，接管 12 拍之后，让自测在那个服务端某一拍的开头抛异常（注册在 Fabric 的 `ServerTickEvents.START_SERVER_TICK` 上，和模组的处理器走同一条路）。查这些：两拍之内回到真实世界（`back-after-the-crash`。第 328 轮在旧代码上失败：接管之后 `SandboxSession.advance()` 不再看沙盒的连接通不通，而那条连接没有人 tick，`handleDisconnection` 没有人调，于是服务端已经没了，沙盒在客户端里还开着）；世界、玩家、连接都是真实世界的那几个，人在本体留下的位置和朝向上，三个标记方块没动；聊天栏最新的一行说的是服务端崩溃了（`crash-told-to-the-player`）；崩掉的那个服务端的线程结束、世界目录删除；模组被各告知一次“要停了”“停了”（`mods-told-of-the-end`：Fabric 的 `SERVER_STOPPING`、`SERVER_STOPPED` 注在原版的 `stopServer()` 的开头和结尾，而 `SandboxServer.stopServer()` 把那个方法整个换掉又不调它，原先对沙盒的服务端一次都不发）；游戏的 `crash-reports` 里文件数不变（`no-crash-report-in-the-game`）；之后另备一个、再进一次、再退出，都照常。这一段会让客户端日志里多一条 Oleland 的 ERROR，是自测自己造的：自测先在结果文件里写一行 `EXPECTED ERROR …`，启动器判定时把含这句话的行不算作错误；这一句到底在不在日志里，自测自己也查（`crash-said-in-the-log`），启动器才好放行。故意让 `MinecraftServerMixin` 不拦那一次保存：`no-crash-report-in-the-game` 失败（第 341 轮）；故意不向模组发那两个事件：`mods-told-of-the-end` 失败（第 340 轮）。

**装了不许两个服务端并存的模组**（一段，最后）。Xaero 的小地图和世界地图带的库，在第二个服务端启动时抛 “Multiple servers running at once is not supported!”（第 327 轮）：装着它们，“用着沙盒的时候就备下一个”永远备不成，三次之后这个服务器上不再预备。自测在 Fabric 的 `SERVER_STARTING` 上做同样的事：进一个沙盒，旁边备着下一个，等它的服务端启动时抛异常。查这些：这件事当拍被发现，从此不再把两个服务端并着起（`one-at-a-time-found`，按键后 14 到 16 拍），沙盒里照常无事（`undisturbed-by-the-next`），崩掉的那个服务端的线程结束、没有崩溃报告留下、模组被通知到了；退出之后，下一个沙盒 12 拍备好，它的服务端是在前一个的服务端结束之后才启动的（`next-ready-after-leaving`、`the-nexts-server-waited`）；再进去待 2 秒，旁边在备下一个，而只有一个 “Server thread” 在跑、下一个的服务端还没启动（`one-server-at-a-time`）；第一轮和每五轮待到 14 秒再看一次，下一个的服务端照样没启动（`still-one-server-later`。第 346 轮在旧代码上失败：等前面那些服务端结束，原先至多等 10 秒，过了就并着起，在沙盒里待得久的玩家又会撞上 Xaero 那一下；现在这个等待没有时限，只有被告知停下却 10 秒不停的服务端才不再挡路，那是它自己的毛病，第 347 轮通过）；再退出，下一个又是退出后 12 拍备好（`ready-after-leaving-again`），从第一次退出起没有见过两个服务端同时在（`never-two-servers`），再进第三次（`in-a-third-time`）、退出。四种毛病里的两种：明知要等还并着起（`the-nexts-server-waited` 失败，第 338 轮）；第二个服务端启动失败也不改备法（`one-at-a-time-found` 失败，第 339 轮）；明知要等却只等 10 秒（`still-one-server-later` 失败，第 346 轮）。

**测试服被扮成缺标签的服务器。** 你带着 0.1.1 到真实服务器上试，沙盒的世界加载不出来：那台服务器没有 `minecraft:overworld_carver_replaceables` 和 `nether_carver_replaceables` 两个方块标签，而 0.1.1 的沙盒是对着真实服务器同步来的标签读世界的（`docs/porting-1.21.11.md` 第 9.13 节）。本机的测试服什么标签都有，所以那时 1700 多项检查全过。现在 `sandbox`、`soak` 和 `release` 一进世界就把测试服扮成缺标签的（`ServerWithoutTags`；服务器同步标签那一步这时已经过去，离后台开始准备沙盒还有三秒）：按客户端接服务器标签包的同一个办法（`prepareTagReload` 再 `apply`）把方块注册表里的标签原样再绑一遍，只少那两个 carver 标签。`sandbox` 和 `release` 连物品注册表也再来一遍，少一个 `#minecraft:planks`：它是原版配方读的时候要用的物品标签，放进来是为了看沙盒的配方能不能用（`server-lacks-the-tags`）。`soak` 不缺这一个，因为它的测试服会在玩家进了沙盒之后 `/reload`，重载会重发配方书，里面写着 `#minecraft:planks`，而客户端读包比处理先到的标签包还快，连接当场就断（第 289 轮，`still-connected#73`）。真实的服务器不会点名自己没有的标签：要用到它的配方在那儿本来就加载不出来。之后每个沙盒备好时、接管时、退出后各查一遍：

- 游戏的注册表里还是服务器说的那一份：每个标签还是同一个集合、装着同样的东西，缺的那些仍然没有（`tags-stay-apart`、`tags-stay-apart-before-the-key`、`tags-stay-apart-after`、`tags-stay-apart-after-the-last`）。原有的 `tags-kept` 只认 `#mineable/pickaxe` 是不是同一个对象，不够：写回去的时候最先多出来的是 `c:` 开头的一大串。
- 沙盒的世界是完整的：四个原版的 carver 都在；工作台的配方问“木板”要到了所有的木板，而且读得出来（`sandbox-has-what-vanilla-needs`，待命的那个是 `ready-sandbox-has-what-vanilla-needs`）。没绑过内容的标签集一读就抛“unbound tag”，所以这一条同时看着新集合有没有绑上。

先在旧代码上看它失败：第 280 轮，`sandbox-opens#1`，日志里和你那次一模一样的 `Missing tag`。再往修好的代码里各放一种毛病（`sabotage-tags.py B|W|N|P|none`，用法同 `sabotage6.py`）：不给新集合绑内容，接管时沙盒的连接就断了，按键后 7 拍报“unbound tag `minecraft:item / acacia_logs`”（第 285 轮）；照原版把沙盒的标签写进注册表，`tags-stay-apart#1` 报方块标签换成了别的集合、注册表里多出 `c:obsidians` 这些（第 286 轮）；服务器没有的标签仍按名字写进包里，连接在接管的路上断掉，24 拍之后报“连接已关闭”（第 287 轮）；服务器有的标签改用客户端数据包说的内容，`soak` 的 `sandbox-reads-the-servers-tags` 报沙盒里工作台配方只要 12 样木板，而服务器的 `#planks` 有 13 样（第 295 轮）。

线程数的基线取自第一轮结束之后：第一次打开沙盒会让 Netty 的本地事件循环线程出现，此后它是共享的，一直留着。每轮的比较还排除四种**共享线程池**的线程（`Worker-Main-`、`ForkJoinPool.commonPool-worker-`、`IO-Worker-`、`Netty Local IO #`）：它们的多寡取决于最近一分钟里的工作量，而不是打开了多少个沙盒。其中 `Netty Local IO` 是内存通道用的事件循环组：每多一条本地连接，组里就又有几个循环被用上、几个线程被启动，到处理器核数的两倍为止，此后不再增加。这台机器上是 64 个，默认的 20 轮（21 个沙盒）正好把它用满（第 322 轮：64 个里 64 个在跑；8 轮的第 321 轮是 48 个），所以场景最后单独有一项检查它没有超过这个上限（`local-io-threads-bounded`）。进入之前的线程数会写进结果，供参考。

测试服的世界在多次运行之间复用，所以 `smoke` 专门防“假通过”：标记点只放在当时不是金块的位置，否则上一轮留下的金块会让检查在服务器什么都没做的情况下通过。启动器在放金块之前先把整条候选位置清成空气，并等服务器确认已经改变了方块才继续。清理必须在玩家在线时做，因为玩家离开后服务器会卸载区块。`soak` 放下的方块也留在同一个世界里，所以这里绿宝石块上方那一格由启动器清过、客户端等到了才往下走。

## `soak` 场景

这个场景是里程碑 M2 的验收：沙盒开着不动，测试服照常运转，看连接保不保得住、沙盒的画面是不是只有沙盒自己的东西、退出后客户端和服务器是否一致。服务器能对玩家做的两件事——要求转服、把人踢出去——也各试一次，都是在沙盒开着的时候发生。

启动器在启动测试服之前往测试世界里放一个数据包，跑完删除：它加上 `oleland:soak_test` 标签（钻石块、绿宝石块），把钻石块加进 `#minecraft:dirt`，再把绿宝石块加进 `#minecraft:planks`。测试服因此有了自己的标签，能和沙盒的标签（原版的）区分开；`#planks` 是原版配方读的时候要用的物品标签，用来看沙盒里的配方按的是谁的标签。启动器确认数据包已启用；玩家上线后再在旁边放一块钻石块，用 `execute if block … #标签` 确认两个标签都生效，然后把它拆掉，并往确认文件里写 1：客户端等到它才开始，免得启动器还在玩家旁边忙的时候场景就走了。

时间表按停留时长的百分比排：

| 时刻 | 测试服做什么 |
|---|---|
| 5%、20%、45%、70%、90% | `tellraw` 一句带固定标记的系统聊天 |
| 10%、35%、55%、80% | 在玩家西侧和北侧放一个方块：先把那个位置清成空气，再 `setblock`，两步都等服务器确认 |
| 25% | `title`：标题、副标题、行动栏 |
| 60% | 改掉数据包里的 `oleland:soak_test`（去掉钻石块），然后 `/reload` |

清空那一步是因为测试世界在多次运行之间复用：上一轮放下的方块还在的话，同样的 `setblock` 什么都不改，服务器回答的是 `Could not set the block`。放下的方块跑完并不清走，所以 `sandbox` 场景的标记要由启动器另外清出位置来。

每做一件事，启动器就往 `events.txt` 追加一行，客户端据此知道该去看什么。客户端这边分七步：

1. **进入前**。两个标签都在（数据包生效了），Fabric API 的网络 addon 属于真实连接，世界里只有玩家。还让测试服下起雨来，等雨涨满（`rain-comes-up`）：沙盒要在雨里停 10 分钟。
2. **接管的那一刻**。屏幕上还是真实世界，变的只是客户端在跟谁说话：Fabric API 的 addon 属于沙盒的内存连接（`addon-is-sandbox`）。客户端的标签必须还是真实服务器的，带着它的数据包加的东西：`oleland:soak_test` 在，钻石块属于 `#minecraft:dirt`，而 `#minecraft:dirt` 还是进入前那个对象（`server-tags-kept-in-sandbox`、`tag-objects-kept`、`vanilla-tag-control`）。沙盒的世界则是按自己的标签读出来的，凡服务器有的标签装的都是服务器说的那一份：向沙盒的服务端要工作台配方里的木板，是服务器的 `#planks`，比原版多一块绿宝石块（`sandbox-reads-the-servers-tags`）。
3. **停留期间**。每 5 秒确认真实连接还连着（`still-connected`），雨还在（`rain-stays`）：沙盒的世界带着屏幕上的天气，并且不自己变天。接管那一刻雨量和按键前一样（`weather-unchanged`）。收到聊天后，沙盒的聊天栏里没有服务器说的那句话；事先在沙盒里自己说一句作对照，证明看的确实是沙盒的聊天栏（`sandbox-chat-visible`、`server-chat-hidden`）。标题、副标题、行动栏都是空的（`server-title-hidden`）。服务器每改一个方块，屏幕上那一格还是沙盒打开前显示的那个方块（`server-change-kept`）：比的是和打开前的屏幕一样，不是“不等于服务器设的那个”，因为复用的世界里可能本来就放着同一种方块。停留结束时，时间表上的事都做过了（`all-events-received`），addon 一直属于沙盒（`addon-is-sandbox-all-along`）。
4. **服务器 `/reload`**。1.21.11 的原版服务端在这时给在线玩家重发标签和配方，但不重发世界，也不让玩家重新登录。所以它对沙盒来说和改一个方块没有分别：沙盒还在，真实连接没换，客户端的标签还是进入前那一份（`reload-kept-out-of-the-sandbox`）。
5. **退出后**。停留时间到了，客户端报告 `STATE SOAK_DONE`，等启动器确认时间表都跑完了再离开沙盒。然后检查：还是同一条连接、位置不变、真实世界和玩家还是进入前的那些对象、服务器改过的方块客户端全都一致、标签是服务器最后发来的那一份（改过的那个，只剩绿宝石块，而不是进入前的）、addon 回到真实连接、临时目录已删（`same-connection`、`position-unchanged`、`same-objects`、`world-agrees-with-server`、`tags-restored`、`addon-is-real-server-again`、`sandbox-world-deleted`）。沙盒里说的那句话退出后不在了（`sandbox-chat-discarded`）。真实服务器响应命令（`real-server-answers`），启动器再让服务器说一句，这次必须出现在聊天栏里（`server-chat-shown-in-real-world`）：同一条命令在沙盒里没出现、在这里出现了，前面才不是假通过。
6. **转服**。再开一个沙盒。客户端在沙盒里把一个转服包交给真实服务器的监听器，和原版收到包时一样。沙盒里它只被记下，聊天栏里有一句说明，一秒后客户端还在沙盒里、真实连接还在（`transfer-kept-in-sandbox`、`transfer-not-followed-in-sandbox`、`transfer-notice-shown`）。离开沙盒后先把其余被扣的包交给客户端，再在那一拍之外把转服交给原版，顺序和沙盒不存在时一样：断开，以转服身份重新连上测试服，位置不变（`transfer-joined-again`、`position-unchanged-after-transfer`）。客户端报告 `STATE TRANSFERRED`，启动器据此往确认文件里写 4。
7. **被踢**。再开一个沙盒。客户端报告 `STATE KICK_ASKED`，启动器让测试服执行 `kick`。真实连接断开之后，沙盒应当完好：还在沙盒里，没有断开界面或连接界面（`sandbox-survives-kick`），聊天栏里有一句“服务器断开了连接”（`disconnect-notice-shown`），沙盒自己的服务端照常响应命令——向它要一个时间，时间要变（`time-goes-on-without-server`）；把玩家挪开两格，客户端没有被拉回原处，沙盒的服务端也把玩家记在新位置（`moves-without-server`），说明沙盒不依赖真实服务器。离开沙盒后应当看到断开界面，上面写着踢出的原因（`kick-shown-after-return`）。场景到此结束，客户端停在断开界面上。

转服需要测试服开 `accepts-transfers=true`，启动器会写进 `server.properties`。

调试时用 `-SoakSeconds 30` 之类把停留缩短，整次运行不到两分钟；验收用默认的 600 秒。

## `sync` 场景

0.3.40 的回归在传送前把旧区域的 Servux 会话设为已沉默，检查落点重新发问、丢失的请求被重发、预加载的空区块被真实地形替换，以及延迟回答抵达前后比较器的实际输出。测试使用 `PretendServux`。引信测试只选择本场景召唤的长引信石头外观 TNT，避免把其他测试留下的普通 TNT 当成样本。

另有一枚接管期间生成的 TNT，预测位置嵌入钻石块 0.01 格。`late-tnt-stays-in-channel` 在沙盒服务端检查它的边界恰好贴住方块，避免后续运动穿墙。`falling-tnt-clears-rim` 检查另一轴上网络坐标取整产生的微小越界，确保下落的 TNT 不会挂在一格宽的入口边缘。

本机联测另用独立的 Fabric 测试服与 Servux 0.9.10，开启真实世界改动同步和服务器指令同步。在运行中的刷石机旁进入沙盒，计数 240 刻内新出现的 TNT，再用服务器指令传送到约 2,000 格外。先摆放箱子和比较器，再放入一组物品，核实真实服务器的输出为 1。落地后从第一次读取开始，连续至少 50 次核对沙盒服务端的箱内数量为 64、输出为 1。该测试需要外部投影，仓库不包含投影或生成的世界。

这个场景把 `config/oleland.properties` 中的四个同步开关全部打开，验证“沙盒只是映射，真实服务器包仍由真实玩家连接发出”。启动器先让测试玩家成为测试服操作员；场景依次检查：

- **命令树**：进入后客户端看到真实服务器的 `/list`、`/time`、`/me` 与沙盒的 `/op`、`/setblock`，沙盒 listener 也保留自己的完整树；两次退出后都还原成原对象。
- **真实世界改动**：启动器在真实服务器放一个金块，屏幕与沙盒服务端同时得到该方块。
- **其他玩家只显示**：场景发送合成的 PlayerInfoUpdate、AddEntity、MoveEntity、RemoveEntities，屏幕出现、移动、移除该玩家，而沙盒服务端始终没有这个实体；包含自己条目的 PlayerInfoUpdate/Remove 会过滤掉自己再显示。
- **接管窗口状态继承**：按键后到实际接管之间，真实服务器改动方块、TNT 方块状态和引信并生成新 TNT；接管后屏幕与沙盒服务端必须拿到这些变化，晚到 TNT 也要进入沙盒；持续运行的观察者时钟要延续，原本稳定的中继器不能被唤醒成一次假脉冲。引信分两条看：沙盒里的第一读不能早于“接管那一刻屏幕上的值”（早了就是读回了按键时刻的旧值），之后屏幕和沙盒要读到一致。
- **指令映射与反馈**：输入 `/time set 18000`，要求真实服务器的回执显示在聊天栏、屏幕时间与沙盒服务端时间都改变，且计数确认命令确实经真实连接发送；随后 `/give @s minecraft:stone 2` 验证非方块类效果也镜像进沙盒玩家背包。
- **聊天往返**：沙盒输入固定标记，启动器确认真实服务器收到并广播，客户端聊天栏收到真实服务器返回的同一句。
- **跨缓存传送**：输入 `/tp @s` 到 125 个区块外，要求沙盒玩家跟随、快照新增真实地形区块（到了就进快照）、旧中心区块仍在；目标地形在屏幕与沙盒服务端一致，落点误差平方为 0。命令镜像不重复执行传送。沙盒要等目标周围 3×3 的数据齐了才跟随：场景故意丢掉一次 untouched 箱子的查询，它半秒后被重问、答上，沙盒在这之后跟随（`new-terrain-is-told-in-full-before-the-sandbox-follows`，地形到齐后约 0.65 秒）。
- **近处先问**：按键前在玩家东边 1、3、4 个区块外各放一只箱子。进入后看假 Servux 读到的问题：玩家区块里的漏斗排第一，三只箱子按远近排在后面，都在同一拍里问出（`asks-nearest-first`）。
- **容器先知后模拟**：真实服务器上在入口的漏斗里放一颗钻石，屏幕从不知道它。进沙盒、等九块齐了之后解开漏斗，再丢一颗钻石进去：下面的箱子里要收到 2 颗（`container-is-told-in-full-before-it-simulates`、`preexisting-hopper-continues-running-in-sandbox`）。检查数的是箱子里的钻石，不是漏斗里的：沙盒的服务端可以在答案交给它之前的那个空当里被问到，那时候漏斗还是空的，而任何东西都还没模拟。
- **数据没到的区块不模拟**：传送目标东边两个区块的地方放一只装满钻石的箱子，旁边一个读它的比较器；假 Servux 把这只箱子的回答从第一问起扣住 40 拍（`PretendServux.hold`），到时间它自己答。沙盒跟随之后，每拍在沙盒的服务端上给比较器排一个计划刻、把它的输出记成 7（空箱子给 0，满箱子给 15）。回答到来之前它必须一直是 7——计划刻被门控留住，没有照屏上的空箱子算——并且那个区块至少被这样看了 3 拍；回答到了之后变成 15（`chunk-waits-to-be-told-in-full-before-it-simulates`，`PROBE_GATE`）。
- **管理员过滤**：启动器撤销玩家操作员权限后进入第二个沙盒，输入 `/setblock`；要求它只改变沙盒、计数确认被过滤，且真实世界该位置仍为空气。
- **红石机器**：在第二个沙盒用 `setblock`/`item replace` 搭一个装钻石的发射器并给红石信号，必须按原版规则产生钻石掉落物。

`run-selftest.ps1 -Scenario sync` 会自动写配置文件，在两次进入之间请求测试服 `deop`，收尾清场之前再请求 `op` 回来（见下面“自测发的命令，真实服务器都记着数”）；不需要手动改设置。

## `camera` 场景

这个场景把不会出现在真实服务器实体表里的客户端实体设为当前相机，进入沙盒后再把相机切回本地玩家，验证退出不会恢复进入前的客户端相机。它用于覆盖 Tweakeroo 灵魂出窍等自由视角模组。

## `singleplayer` 场景

这个场景不连测试服：它在标题界面自己新建一个单人世界（`saves/oleland-selftest`，普通地形、创造模式、允许命令），进入后打开沙盒，像玩家一样向沙盒发 `setblock` 在头顶放一块石头，然后退出沙盒，核对：

- `singleplayer-world-is-loaded`：世界建好，游戏的单人服务端（整合服务器）在跑。
- `the-spot-is-free-beforehand`：放石头的那个位置，屏幕和单人服务端里原本都是空气。
- `sandbox-asked-for`：`SandboxManager.enter()` 答应开沙盒。
- `singleplayer-world-still-behind-the-sandbox`：沙盒接管期间，单人服务端仍是同一个、没停。
- `sandbox-change-is-made` / `singleplayer-world-untouched`：石头出现在屏幕（沙盒）里，单人服务端的主世界那个位置仍是空气。
- `back-in-the-real-world` / `singleplayer-server-still-runs`：退出沙盒后屏幕回到真实世界（那里不是石头），单人服务端还是同一个、没停。
- `singleplayer-world-goes-on`：退出后 40 拍里单人服务端的 tick 计数在涨。

## `export` 场景

这个场景自己打开沙盒，在玩家头顶上方放一块石头（向沙盒发的 `setblock` 命令），然后像玩家一样输入 `/oleland export changes` 和 `/oleland export all`，等 `schematics/` 里出现新文件并读回 .litematic 核对：

- `export-changes-file` / `export-whole-file`：`schematics/oleland-changes-*.litematic`、`oleland-whole-*.litematic` 各有一份新文件，非空，是 NBT，`Version` 为 7，带 `Metadata`、`Regions` 和 `MinecraftDataVersion`。
- `export-changes-names-the-stone`：改动导出的调色板里有 `minecraft:stone`，就是刚放的那块石头。
- `whole-covers-more-than-changes`：整个导出的区域（`Regions.Oleland.Size` 的体积）比改动导出的大。
- `export-survives-the-sandbox`：离开沙盒后两个文件仍在 `schematics/` 里。

文件是先写成分旁边的 `.part`、写完再改名成正式文件名的，所以场景等到的新文件一定是完整的（2026-12-20 的一次回归里读到过半截的，见文末“按正式文件名写出去的文件”一条）。

## `litematica` 场景

这个场景把内容来源换成 Litematica 投影，核对沙盒取的是投影里的方块而不是玩家身边的世界。开发客户端平时不带 Litematica：跑之前把 `litematica-fabric-1.21.11-*.jar` 和 `malilib-fabric-1.21.11-*.jar` 放进 `run-selftest/client/mods/`（缺了会在 `litematica-installed` 上报出来）。

场景自己在 `schematics/` 里写一个 `oleland-projection-selftest.litematic`（一个 3×1×3 的石头平台，区域名 `oleland`），让 Litematica 的 `LitematicaSchematic.createFromFile` 读进来，用 `SchematicPlacement.createFor` 摆到玩家脚下（脚下一格、往西/北各一格），并设为选中；然后把 `content-source` 设成 `litematica` 进沙盒：

- `litematica-installed` / `schematic-is-read-by-litematica` / `placement-is-created` / `placement-is-enabled`：Litematica 和 MaLiLib 在位，它读得懂这个文件，摆放实例已加进管理器并启用。
- `the-spot-is-free-beforehand`：放石头的位置进沙盒前不是石头。
- `sandbox-asked-for`：`SandboxManager.enter()` 答应开沙盒。
- `the-projection-is-the-sandbox` / `the-projection-is-all-there`：沙盒里脚下那一格是石头，3×3 平台九格全是石头。
- `the-real-world-is-left-alone`：退出后那个位置回到进沙盒前的方块。
- `the-projection-is-cleared-away`：退出后摆放实例已从 Litematica 的管理器移除、`.litematic` 文件已删除，内容来源改回 `world`。

## `dimension` 场景

沙盒只能装下它开始时的那个维度，另外两个是等待维度（一层基岩）或虚空。玩家在沙盒里走进传送门、或用 `execute in …` 一类命令换维度时，沙盒服务端会发 `ClientboundRespawnPacket`；这个场景核对它被当作沙盒正常结束，而不是「服务器重启」或错误。

进沙盒后向沙盒发一条命令 `execute in minecraft:the_nether run tp @s 0 64 0`：

- `sandbox-asked-for` / `sandbox-entered`：沙盒打开并接管。
- `sandbox-left-on-dimension-change`：命令发出后 `SandboxManager.state()` 回到 `IDLE`、`SandboxSession.current()` 为 `null`（实测 3 拍）。
- `back-in-the-real-world` / `back-at-the-body`：屏幕回到真实维度（overworld），玩家离进沙盒前的位置不到 2 格。
- `the-sandbox-says-why`：客户端日志里有 `Sandbox: its player has gone to another dimension (minecraft:the_nether), leaving the sandbox`。
- `the-real-world-is-at-rest`：再过 40 拍，维度与位置都没变。

## `carpetplus` 场景

Carpet 的两系列附加包——TIS Addition（`carpet-tis-addition`）与 Gugle 的 Carpet Addition（`gugle-carpet-addition`）——在开发客户端里也能加载：跑之前把 `carpet-tis-addition-v1.85.2-mc1.21.11.jar` 和 GCA 的 jar 从整合包拷进 `run-selftest/client/mods/`（缺了会在 `addon-rules-live-in-carpets-settings` 上报出来）。Carpet Org Addition 在这个开发环境里启动阶段就崩（`RuleUtils` 静态块读 `CarpetServer.settingsManager` 时为 `null`），AMS Addition 要 fabricloader ≥ 0.19.5 而开发环境是 0.19.3，这两个附加包只在整合包（loader 0.20.1）里实测。

场景验证三件事：附加包的命令只在沙盒里生效；附加包规则只改沙盒的那一份；Carpet 的 `/tick` 与假人区块加载在沙盒里工作、退出后不残留。

- 真实命令树（进沙盒前、第一次退出后、全部结束时）：`addon-commands-absent-from-real-tree` / `addon-commands-gone-from-real-tree` / `addon-commands-gone-from-real-tree-at-end`——`lifetime`、`manipulate`、`raycast`、`bot`、`here`、`whereis` 等 19 个附加包命令根一个都不在。
- 附加包的规则挂在 Carpet 的 `SettingsManager` 上，初值 `commandLifeTime=true`、`commandManipulate=false`、`commandRaycast=ops`、`commandHere=ops`：`addon-rules-live-in-carpets-settings` / `addon-rules-start-at-defaults`。
- 沙盒服务端 dispatcher 里 TIS 的 11 个命令根、GCA 的 8 个命令根都在：`tis-commands-on-sandbox` / `gca-commands-on-sandbox`。客户端命令树是「按权限过滤后」的：默认开启的 `lifetime raid refresh raycast here whereis` 在（`enabled-addon-commands-offered-to-client`），被关掉的 `manipulate speedtest` 不在（`ruled-off-addon-commands-hidden-from-client`）。
- 依次发 `/lifetime`、`/raid list`、`/refresh inventory`、`/here`、`/whereis <玩家>`：每个都有回执（`tis-*-answers` / `gca-*-answers`），其中 `/refresh inventory` 的回执是 `Inventory refreshed`，`/here`、`/whereis` 回的是含坐标的 `xaero-waypoint:Shared Location:…` 文本。
- 规则门控：`/manipulate server entity_id_counter` 在规则关着时被 Brigadier 的 `requires` 挡成「未知或不完整的命令」（`manipulate-denied-while-rule-off`）；发 `/carpet commandManipulate true` 后规则变成 `true`（`tis-rule-enabled-through-carpet`），客户端命令树在 1 拍内出现 `manipulate`（`STATE CARPETPLUS treeHasManipulateAfterRuleChange=true`），同一条命令回 `Current entity ID counter value: 10001`（`manipulate-works-after-rule`）。
- 退出后：`tis-rule-reset-after-exit`（规则回到 `false`）、`real-world-tick-rate-untouched`（真实世界 `ClientLevel.tickRateManager` 仍 20、未冻结）。
- 第二个沙盒从默认状态开始：`second-sandbox-fresh-tick-rate`、`tis-rule-reset-in-second-sandbox`、`client-tree-hides-manipulate-again`。在玩家 400 格外（区块 24 24，快照之外由超平坦生成器补齐）`/player OlelandPlusBot spawn at …`：假人出现在那里、那个区块被假人自己的票加载并参与方块刻（`carpet-bot-loads-its-own-chunk`，`loaded=true, ticking=true`），`/player OlelandPlusBot kill` 后假人消失（`carpet-bot-killed`）、区块随即卸载（`carpet-bot-chunk-unloads-after-kill`）。
- `/tick rate 40`：沙盒 tickrate 变 40（`sandbox-tick-rate-40`），两秒里沙盒游戏时间推进约 80–90 刻（`tick-rate-40-speeds-sandbox-time`）。`/tick freeze` 后 `isFrozen()` 为真（`sandbox-freezes-by-tick-command`），一秒里游戏时间停在同一刻（`frozen-sandbox-time-stands-still`），冻结状态下仍能请求退出。
- 冻结状态下退出：`left-frozen-sandbox`、`real-world-not-frozen-after-frozen-leave`（回来的真实世界 tickrate 20、未冻结）、第三个沙盒 `third-sandbox-starts-unfrozen-and-unthrottled` / `third-sandbox-rule-defaults`。
- 取样注意：`sandboxServer.execute` 的回读有一到几拍延迟，冻结后要等几拍再取基准值（第一版把冻结前读到的旧值当基准，误报「冻结时时间走了 2 刻」）。

## `tntdupe` 场景

从 0.3.40 起，此场景开启真实世界改动同步，保留本地命令，并让模拟 Servux 延迟 24 刻回答同一区域的箱子。检查第一次接管确实等待了数据、两次进入后复制机持续工作，以及在沙盒拆掉活塞后，真实服务器仍在运转的复制机无法重新带动沙盒。

你报告过 TNT 复制机在旧构建里出问题。复制机对沙盒的要求是最全的：活塞结构移动、移动中的方块实体、计划刻、引信、方块更新的先后，还要接管那一刻机器正处在周期中间。这个场景在**真实测试服**上搭一台复制机并开动，等它在真实服务器上复制出三个 TNT 就进沙盒，看它接着复制；在沙盒里把活塞拆掉，核对真实服务器上那一台没受影响；退出后再看它原样、还在复制；第二个沙盒里再复制三个；最后清场，启动器到真实服务器上核对清干净了。

机器 98 个方块，搭在玩家上方 100 格的空处，搭之前先把那一片清空（`build-area-clear`）。七方块结构是：朝东的粘性活塞 M；它前面是粘液块 A；A 北边是粘液块 SS，SS 下面是 S5，S5 东边是 SWb；SS 北边是 TNT 方块 T；T 的正下方是死的脑纹珊瑚扇 F，F 挂在它东边的石头 W 的西侧。推进时从活塞往外依次推 A、SS、S5、SWb、T、F、W：W 先挪走，F 轮到时已经没有支撑，掉落，这次更新传到 T。T 这时已经充上电，于是被点燃，同时仍作为活塞抓到的那块方块被推到东边一格，随后被拉回原位。每 32 拍一个 TNT。

- **T 是悄悄充上电的。** T 西边的红石线 X 一直由后面的红石块供电。红石块 R 在 X 北边时，X 是拐角，不指向 T；X 上方的辅助活塞 H 把 R 推下去，X 变成直线，给 T 供电。只变形状的红石线不发方块更新。X 上方盖一块黑曜石：点燃的 TNT 会在空中挪一点，落在 X 下面那块石头的边缘上就会在那里炸掉机器。
- **时钟是火把环。** 立着的火把给上方那块石头强充能，经中继器（8 + 4 + 2 拍）回到火把的支撑方块，把火把熄灭；半周期 16 拍。H 只经红石线供电，M 经两个中继器（4 拍），所以 T 比推进早 4 拍充上电。
- **搭的时候线路不带电，最后用火把启动。** `setblock` 放下的中继器不看输入，它的第一个计划刻到了也不再看输入，凭“自己是断开的”就接通。把它放在带电的红石线后面，它会一直断着，到时钟第一次下降沿才给一个两拍长的脉冲：M 推出去不拉回来，结构就散了（独立测试服上看到过）。所以火把最后放，时钟方块旁边那格红石线再放一次，让它读到方块。每拍 1、4、16、50 个方块四档铺设速度上都核对过：启动前两秒里没有任何东西动过。
- **两次按键的时机不一样。** 第一次是第 3 次推进一到就按，沙盒在两次行程之间接管。第二次是等沙盒备好、再看到一次推进之后第 9 拍才按：切换落在 H 把 R 拉回来的那几拍里。活塞的一次行程，真实服务器分三拍才说给客户端（“离开的位置变空气”、两拍后“方块落位”、再一拍活塞复位）；被推的方块本身不在任何一个包里——活塞的方块事件只发给 64 格内的玩家，这台机器在上方 100 格，屏幕上从来见不到“移动中的活塞”。切换不能落在这几拍的中间，否则沙盒里那个位置空了、方块却谁也没拿到（内核的毛病，0.3.37 修，见 `docs/design.md` 第 24.54 节）。头一版两次都是“一到就按”，相位永远是同一个，撞不上这个窗口。

检查，按先后：

- `machine-built-and-at-rest`：98 个方块都在，最后一个放下 3 拍后没有东西在动，也没有带电。
- `duplicates-on-the-real-server`：时钟启动后 3 次推进、3 个 TNT（实测 71 拍）。
- `sandbox-asked-for`、`in-the-sandbox`、`takeover-refresh-releases-simulation`。
- `duplicates-in-the-sandbox`：沙盒接管后 3 次推进、3 个 TNT，**一次推进对一个 TNT，严格相等**（实测约 92 拍）。同时要看到：沙盒服务端上机器里有移动活塞的方块实体（`moving-pistons-tick-in-the-sandbox`）、时钟的中继器和火把上有计划刻（`scheduled-ticks-run-in-the-sandbox`）、引信在减（`tnt-fuse-runs-in-the-sandbox`）、机器旁点燃的 TNT 至多待 32 拍就被拿走（`primed-tnt-taken-away`，拿它走是为了不让它在机器里炸）。
- 在沙盒里把 M 换成空气、在它东边四格放一块绿宝石，写进度行 `STATE TNTDUPE_BROKEN …`。启动器到**真实服务器**上看：M 还是粘性活塞、绿宝石的位置是空气，才往确认文件里写 `break-ok`（`real-machine-untouched-while-in-the-sandbox`）。之后 40 拍里没有新的推进、也没有新的 TNT（`break-stops-the-sandbox-machine`）。
- `left-the-sandbox`、`real-machine-intact-after-leaving`：退出后真实服务器上的 M、T、F、X 都在，绿宝石的位置是空的；`duplicates-again-on-the-real-server`：它又复制出三个。
- 第二个沙盒：`second-sandbox-asked-for`、`second-sandbox-ready`、`in-the-second-sandbox`、`second-takeover-refresh-releases-simulation`、`duplicates-in-the-second-sandbox`（同样严格）、`left-the-second-sandbox`。
- 清场：客户端发 `kill @e[type=minecraft:tnt]` 并把那一片填成空气，写 `STATE TNTDUPE_CLEANED …`；启动器在真实服务器上再填一次空气（必须答“没有填任何方块”，说明已经是空气）并确认没有 TNT 实体，回 `clean-ok`（`dupe-cleared`、`real-server-clean`）。

这台机器抓到了三件事，都记在上面“实现时确认过的几件事”里：接管时读一个补写进来的方块的元件只被看一次（内核的毛病，0.3.37 修）；自测的 `kill` 抢在观察之前（自测自己的毛病）；切换落在活塞行程中间时被推的方块丢失（内核的毛病，0.3.37 修）。

**边界。** 只变形状的红石线客户端收不到，所以屏幕上、以及照着屏幕复制的快照里，X 的形状可能是旧的：结果里屏幕上的 `X points at T` 一直是假，就是这个原因。沙盒服务端在下一次邻居更新时把它改回来（H 每动一次就改一次），实测没有因此少掉 TNT；但沙盒开局时红石线的形状未必和真实服务器一致，直到它旁边有方块变化。失败时结果里带着沙盒服务端逐拍的机器状态的开头和结尾（时钟每个中继器通不通、有没有计划刻、每根红石线的强度，另有 R 的两个位置和珊瑚扇各是什么）；从头到尾的完整记录在 `build/selftest/result.txt.trace` 里，屏幕一侧和沙盒服务端一侧各一段，照着它就能看出停在哪一环、切换那一刻两侧各在周期的哪一拍。

## `redstoneclock` 场景

运行 `powershell -NoProfile -ExecutionPolicy Bypass -File selftest/run-selftest.ps1 -Scenario redstoneclock`。

两枚相对的侦测器跨区块驱动二档中继器、比较器、红石粉、红石火把和灯，电路内没有活塞和 TNT。先搭好输出线路，再放第二枚侦测器。进入前记录 48 个客户端刻，检查出现两侧均低和左右各自高的状态，排除原服已经处于四刻周期的情况。沙盒服务端逐刻检查两边是否一起开始模拟、比较器输出是否与通电状态及独立输出线一致。让启动瞬态经过后，连续 96 个游戏刻内两个侦测器各应翻转 32 次，其余五个采样点各 16 次。另一条三档中继器线路应跨过短暂的低电平并保持通电。测试退出后清除临时电路。翻转次数只验证频率，原服和沙盒逐刻的相位比较另见整机记录。

## `pistonclock` 场景

三台活塞钟架在玩家头顶 8 格，沿着 z 轴每 6 格一台。每台是一只粘性活塞，前面一块红石块，红石块靠活塞的那一格旁边有一根导线，经一个中继器（延迟 3）给活塞供电。红石块靠着活塞时导线通电，活塞把它推出去；红石块一离开导线就断电，中继器让活塞多伸几拍，等方块落位，活塞再缩回来把它拉回家。（中继器延迟短了不行：方块还在走活塞就缩回去，把它留在那边不回来了。）每 4 到 6 拍一次行程；三台相隔 3 拍启动，合起来每两三拍就有一次行程开始，沙盒找不到都停着的时刻，每次都等满上限、落在某一次行程的中间切换。

这个场景是给 `tntdupe` 抓到的那个毛病做的另一半：那边的机器在 100 格外、两次行程之间有停顿，切换可以等；这边是停在半路的行程必须被接住。检查：

- `clocks-built-at-rest`：三台的方块都在，活塞都缩着，红石块还没放。
- `clocks-run-on-the-real-server`：放下方块之后 80 拍内，每台的红石块在原位和被推出的位置都见到过。
- `sandbox-asked-for`、`in-the-sandbox`、`takeover-refresh-releases-simulation`。
- `clocks-run-in-the-sandbox`：沙盒服务端上每台的红石块在两个位置都见到过。
- `blocks-not-lost-at-takeover`：沙盒服务端上逐拍去读，没有哪一拍哪台钟是“原位没有、推出位置也没有、也没有移动中的活塞”。修之前那几轮这里报的是 80 拍里 74 到 80 拍。
- `moving-pistons-tick-in-the-sandbox`、`left-the-sandbox`、`clocks-go-on-on-the-real-server`、`clocks-cleared`。

结果里记着切换是按键后第几拍来的、切换那一刻屏幕上有几个移动中的活塞，以及沙盒服务端头三次读到的三台钟各自的样子（活塞、原位、推出位置，后面跟有没有方块实体）。失败时附带沙盒服务端逐拍记录的开头和结尾，每台钟一行里是活塞伸没伸、两个位置各是什么、导线强度。

这个场景抓到了三件事，记在上面“实现时确认过的几件事”里：切换落在同一串包的中间；冻结期间积压的方块事件解冻后对着新状态执行；收尾那次补写没标成“重放”。见 `docs/design.md` 第 24.54 节。

## `heavy` 场景

这个场景先把真实世界填满 3800 个实体，再请求进入沙盒，验证海量实体不会把接管帧卡住，也不会在进入时丢掉镜像。场景从客户端自己连接测试服，需要启动器先把测试玩家设为操作员；`run-selftest.ps1 -Scenario heavy` 已包含这部分准备。

- **实体齐全**：接管后同时检查屏幕和沙盒服务端，非玩家实体数量必须一致（`all-entities-in-sandbox`）。
- **进入和退出停顿**：用 `FrameClock` 量从按键前到接管后 40 拍、以及退出后 20 拍的最长帧间隔，上限都是 100 毫秒（`no-stutter-when-entering`、`no-stutter-when-leaving`）。
- 场景还会记录接管耗时、实体数和最长帧间隔，方便和旧版本或海量实体场景比较。

## `release` 场景

上面几个开发场景跑的都是开发环境里的客户端：类是 Mojang 的名字，由 Gradle 启动。玩家拿到手的 jar 不是这样：类和 mixin 的注解都换成了中间名，由启动器用玩家自己的 Java 启动，旁边还装着别的模组。0.1.0 和 0.1.1 的 jar 我只做过静态检查，第一次真跑是你带着 0.1.1 上服务器。这个场景补的就是这一步：**把打出来的 jar 放进一个照着真玩家安装搭出来的游戏目录副本里，照启动器的办法启动，进本机测试服开一次、退一次沙盒。**

jar 用下面的命令打，自测的类和入口都在里面（平时打出来的 jar 没有）：

```bash
./gradlew :1.21.11:build -Poleland.selftest=release
```

脚本在 `release/` 里，都不动你的游戏目录，只读它：

| 脚本 | 做什么 |
|---|---|
| `release/prepare-game.sh <游戏目录> <目标> <minimal\|full>`（Git Bash） | 搭副本：库、资源、原生库和版本 jar 原样复制，再照启动器的规矩写出 `classpath.txt`。`minimal` 只带 Fabric API；`full` 带那个目录里启用的每一个模组 jar、`config`、`defaultconfigs` 和 `options.txt`，Oleland 自己的 jar 不带 |
| `release/start-server.ps1` | 在自己的控制台窗口里启动本机测试服，端口取 `run-selftest/server/server.properties` 里的 |
| `release/launch.ps1 -Dest <副本> -Jar <jar> -Run <编号>` | 把 jar 放进副本的 `mods`，写好 `oleland-selftest.properties`，用参数文件启动 `KnotClient`（和启动器一样），等结果文件；超时只结束它自己启动的那一个进程。`-Java` 不给就用启动器给这个版本配的 Java 运行时，`-Xmx` 默认 2G；`-JvmArgsFile` 是一个文件，一行一条 JVM 参数，用来带上启动器给的那组内存和垃圾回收设置 |

副本有一千多兆（资源是大头），放在仓库外面；跑完可以整个删掉。默认把 HTTP 和 HTTPS 指到一个没人听的端口：别的模组自己要去取的东西，测试里不要（`-NoProxy` 关掉这一条）。

客户端里的流程不用启动器配合，一步都不等：进世界后先让世界到齐（`stayTicks` 拍，默认 200 拍即 10 秒，而且客户端手里的区块数要有 3 秒不变；区块一直还在到的话至多再多等 20 秒），等后台把沙盒备好（至多 60 秒），直接请求进入，在里面待同样长，请求退出；等下一个备好再进一次，待 10 拍退出，回到真实世界再查一遍就结束，自己关掉游戏。第一回要待够：接管后 0.3 秒才起备下一个，再过半秒它的服务端才启动，原先进去 10 拍就退，“用着的时候备下一个”这一步根本没发生。待的长度和进世界后等的长度都是属性文件里的 `stayTicks`，给真实地形、大视距量的时候加长。待着的时候还记下沙盒的服务端手里有多少区块在 tick（按键后第 1、2、3、5、10、20、40、80 拍……各看一次，写在结果文件的 INFO 行里）：平的测试世界上几拍就到齐，真实地形上这是服务端花时间的地方，以前没有量过。检查的是：

- 进去之前：沙盒备好了（`sandbox-made-ready`），它是在开发环境之外备好的；游戏的注册表里缺的标签仍然缺，沙盒的世界里四个原版 carver 都在、工作台的配方问到了全部木板（`tags-stay-apart-when-ready`、`sandbox-has-what-vanilla-needs-when-ready`）。
- 在里面：请求得到回应、沙盒接管了（`sandbox-asked-for`、`sandbox-opens`），还是同一个世界对象（`same-world`），注册表没被改（`tags-stay-apart-in-charge`），沙盒里的配方读得出来（`sandbox-has-what-vanilla-needs-in-charge`）。
- 待着的时候：下一个沙盒是怎么备的，看 `SandboxSession.oneServerAtATime`。0.3.20 起默认一个时刻只跑一个服务端：旁边在备下一个，但它的服务端没有启动，游戏的线程里只有一个 “Server thread”（`no-server-beside`）。
安装 MCedia 时，release 场景在客户端放置一个 `mcedia:player_agent`。第一次进入检查客户端仍保留原对象且沙盒服务端没有对应实体。第二次进入后在沙盒内传送到 2,048 格外，等待原区块卸载再返回，检查区块重新加载时没有重建播放器。未安装 MCedia 时跳过这组检查。
- 出来之后：退出成功（`sandbox-leaves`），下一个在至多 60 秒内备好（`next-ready-after-leaving`），再进一次（`sandbox-asked-for-again`、`sandbox-opens-again`）、再退出；回到真实世界（`back-in-the-real-world`），注册表还是服务器说的那一份（`tags-stay-apart-after`），真实服务器的话还在到：40 拍里屏幕上的钟走了（`real-world-goes-on`）。

这个场景不量时间，也不放实体，那些归 `sandbox`。它回答的只有一个问题：这个 jar 在开发环境之外、在别的模组旁边，能不能开出一个沙盒来。结果文件在副本的 `results/` 里（`result-<编号>.txt`），同一次运行的 JVM 参数、标准输出和客户端日志也在那里。

0.3.37 的一次（2026-12-20，Lithium、C2ME、ModernFix 在场）：副本里 287 个模组（含 Lithium 0.21.4、C2ME 0.3.7、ModernFix 5.26.2 和 NEB），本机测试服第 482 轮 `release` PASS 22 项（33.6 秒，两次沙盒，接管 283 和 144 毫秒，退出后两个沙盒的服务端各 250 毫秒停下，游戏正常关闭）；客户端日志里的 ERROR 都是别的模组的资源包元数据提示，没有 Oleland 的。活塞行程（第 24.54 节）和导出（第 24.55 节）两处修法之后，同一批模组里最终代码的第 483 轮 `release` PASS 22 项（32.6 秒，接管 245 和 152 毫秒，客户端日志 0 条 ERROR，游戏一秒内关闭）。同一批模组装进开发客户端跑 `sync` 的结果见 `docs/design.md` 第 24.51 到 24.53 节：检查全过，但关游戏时备着的那个沙盒的服务端在 C2ME 的实体存储刷盘里停不下来，等待有 10 秒的上限。

0.1.10 的一次（2026-12-16 凌晨，真实服务器 30 秒断开、NEB 兼容、进入卡顿与物品组件）：真机日志（0.1.8/0.1.9）显示进入 30 秒后真实服务器断开、按键到接管 1.24 秒（其中 706 毫秒在 `takeOverNow`）、11 条物品组件转换失败；真机日志里的 298 个模组中客户端装着 NotEnoughBandwidth 1.0.4（远端服务器未发 NEB 握手，报错来自客户端内整合沙盒服自己的 NEB 握手与客户端全局 NEB 状态的串扰）。修法：沙盒接管期间每 20 拍替冻结的本体向真实服务器发原版待机 `ServerboundMovePlayerPacket.Pos`（自测新增 `body-still-heard`）；按 NEB 1.21.11 源码修兼容——沙盒内存连接上的 `neb:*` 载荷全部丢弃，真实服务器发来的 NEB 聚合 wrapper 用 NEB 自己的 `handle(Connection)` 拆包并临时把真实连接的 `packetListener` 换成只面向 `ClientGamePacketListener` 的代理，把每个成员包重新送进 `SandboxSession.dispatch`（按 `void(Packet)` 识别处理器，不依赖生产环境被重映射的方法名），真实服务器要的包走普通 `Connection.send` 让 NEB 自己打包并保持 zstd 流同步，沙盒连接关闭的 NEB 全局区块缓存在下一拍按记下的真实 serverId 重新打开；沙盒后台等待期间收到的模组自定义 payload 当场处理、应答路由回沙盒；命令树在沙盒 listener 收到时即解析一次并在接管时共用；实体镜像按每帧 8 毫秒分批创建、分批交给沙盒服务端入世界；`SandboxTerms.stack` 逐组件保留，附魔/容器/收纳袋/弩箭递归转换（用测试服数据包 `oleland:frostbite` 的服务器专有附魔与潜影盒内剑验证）。测试：第 403 轮 `sandbox` 20 轮 PASS 2173 项；第 406 轮 `sandbox` 2 轮 PASS 436 项；第 410 轮 `soak` 10 分钟 PASS 296 项；第 430 轮最终 `sandbox` 2 轮 PASS 432 项（审计 41 个 mixin 的 88 个注入点 0 问题）；第 416/417 轮 237 模组副本 + NEB `modded` PASS；第 423/424/429/434 轮 287 模组（复刻测试者公开模组）+ NEB + 自定义附魔数据包 `modded` PASS（第 429/434 轮 `real-updates-kept` 49971/53776 包）；第 427 轮 285 模组 + Krypton（无 NEB）`modded` PASS；NEB + Krypton 本身在 NEB 的 `Varint21FrameDecoderMixin` 与 Krypton 的 `SplitterHandlerMixin` 处启动失败（外部不兼容）；第 433 轮 288 模组 NEB + PacketEdit（Packet Diet，双端）`modded` PASS（53706 包）；第 435 轮 287 模组 + NEB `release` PASS（32.3 秒，两次沙盒）；第 436 轮 `soak` 10 分钟 PASS 296 项；最终代码第 440 轮 `soak` 10 分钟 PASS 296 项；最终代码第 437 轮 `sandbox` 2 轮 PASS 427 项（Reset 比对 132 个 class 哈希全部一致）；最终 harness 第 438 轮 287 模组 + NEB `modded` PASS（`real-updates-kept` 49950 包、40 秒保活 40 次、0 组件警告）、第 439 轮 `release` PASS（32.4 秒，两次沙盒）；第 441 轮按真机同款（287 模组客户端装 NEB、测试服移除 NEB）modded PASS（`real-updates-kept` 49908 包、40 秒保活 40 次、无 Zstd/aggregation 报错）；正式 jar 静态检查 92 类（0 自测类）、45 个 mixin、0 问题，sha256 `eae0537019fd5e4de4decba2278432410872c0106135f859a5debcb02074af85`。`heavy` 场景（`HeavyTest`，需要测试服上的玩家是 op；由副本里的自重场景脚本以 `scenario=heavy` 启动，先 `/summon` 3800 个盔甲架再进沙盒）在完整 233 模组副本 + 704 格高服务器上第 402 轮 PASS：3812 个实体、按键到接管 358 毫秒、最长帧间隔 62 毫秒、退出最长帧间隔 52 毫秒。

0.1.11 的一次（2026-12-16，时停动画默认关闭）：进入沙盒接管时的仿 JOJO 时停动画（音效/后处理/标题/黑边）改为由 `config/oleland.properties` 的 `timestop-animation` 控制，默认 `false`，配置不存在时启动自动写出默认文件；写 `true` 可恢复 0.1.9 的表现。第 442 轮 `sandbox` 2 轮 PASS 427 项，运行后客户端配置为 `timestop-animation=false`；第 443 轮 287 模组 `release` PASS（33.2 秒，两次沙盒），287 模组副本的 `config/oleland.properties` 自动生成且为 `timestop-animation=false`。

0.1.8 的一次（2026-12-16 凌晨，离开沙盒后的聊天序号）：真机上离开沙盒后弹出“连接已丢失 / 检测到来自此服务器的聊天消息部分缺失或已被重新排序”（`multiplayer.disconnect.bad_chat_index`）。新场景 `chat`（`ChatTest`）像 `disconnect` 一样自己进测试服（用 `selftest/release/launch.ps1` 的副本、`scenario=chat` 跑），不需要启动器的标记；测试服是离线模式、不发带签名的玩家聊天，所以三句“真实服务器的签名聊天”由场景造出来，照真实包的路径交给 `SandboxSession.dispatch`：进服后一句（序号 0）、沙盒里一句（序号 1，要不上屏、沙盒仍完好）、退出后一句（序号 2，要照常接收）。旧内核（把 `hearTheRealsChat` 停掉的一版）第 388 轮失败在 `the-servers-next-word-is-taken-at-its-index`（`connected=false`，客户端日志 “Missing or out-of-order chat message from server, expected index 1 but got 2”）；带修法的内核第 387 轮 PASS 8 项（9.2 秒）。`chat` 场景在最后一句之后不再向真实服务器发带参数的命令：造出来的签名已进了客户端的聊天状态，真实服务器的校验器里却没有对应的句子。

0.1.7 的一次（2026-12-14 傍晚，沙盒里的 op 与命令树）：真机上在沙盒里输入 `/op` 被客户端以“未知或不完整的命令”拒绝。`/op` 是专用服务器才有的命令（沙盒用 `INTEGRATED` 的命令选择，树里没有它），而客户端解析命令用的是真实服务器的命令树（玩家在真实服务器上不是 op，树里没有 `/op`、`/gamemode` 等）。`sandbox` 场景新增三项检查：`sandbox-player-is-op`（沙盒玩家的权限是 owners）、`sandbox-commands-in-hand`（接管后屏幕的命令树含 `/op`）、`commands-of-the-real-server-back`（退出后命令树是真实服务器原来那棵）。第 381、383 轮失败在 `sandbox-commands-in-hand`（第 383 轮的结果里写着沙盒服务器的命令树自己也没有 `/op`）；补上 `/op`、`/deop` 的注册与命令树交接后，第 384 轮 PASS 2155 项；`soak` 第 385 轮 PASS 296 项（10 分钟，本体零位移、无重复断开）；完整 233 个模组的副本第 386 轮（Fabric+Servux 0.9.10，世界 704 格高）PASS 22 项，日志里进入后是 “the screen's commands are the sandbox's now, /op among them: true”，Servux 频道照旧避开、没有 DecoderException。

0.1.6 的几次（2026-12-14 下午，真实服务器断开 / Servux 频道被别的模组占着）：新场景 `disconnect`（`DisconnectTest`）加入测试服，等一个沙盒备好，放弃它、新起一个，在接管前断开真实连接，60 拍后查客户端已跟着断开、没有沙盒残留、停在断开界面；用 `selftest/release/launch.ps1` 的副本（`scenario=disconnect`）跑，不需要启动器的标记和命令。旧内核第 372 轮失败（`the-client-goes-with-the-real-server`：60 拍后 `ClientPacketListener`、`ClientLevel`、`LocalPlayer` 都还在；9 行 `handleDisconnection() called twice`），修好后第 374 轮 PASS（11.3 秒，3 项）。`sandbox` 第 375 轮 PASS 2085 项。按真机形状搭了一台 Fabric 服务器（Fabric API + Servux 0.9.10，世界用数据包加到 704 格高，端口 25591），完整 233 个模组的副本第 376 轮 PASS 22 项：日志里 “Sandbox: Servux is left alone, for another mod has laid claim to its channel”，没有 `DecoderException`，两次进入的世界都是 704 格高（`world-as-tall-as-the-real-one`）。

0.1.5 的几次（2026-12-14 下午，世界的高度）：那台真实服务器的世界是数据包加高的，44 个区段（原版 24）。快照的区块是 44 段，沙盒自己的世界却按原版高度造，每个区块生成都抛 `The sandbox has 24 sections per column, the snapshot 44`，c2me 吞掉后无限重试，2 秒里没把玩家接进去。照它造了一个 512 格高的平面测试服（`make-tall-server.py`，`start-tall.ps1`）：旧内核第 367 轮在这句话上失败（24 段对 32 段），修好之后第 368 轮 20 项全过（`world-as-tall-as-the-real-one`：沙盒的世界从 y -64 起、512 格高，和真实世界一样）；带 233 个模组的副本连同一个测试服第 369 轮 22 项全过，接管 375/267 毫秒。修法是沙盒启动世界之前，把屏幕上的世界的 `DimensionType` 写成它自己的一个数据包（`oleland-dimension-type`，在它的数据包被读之前），与原版相同的（-64/384、0/256）不写。

0.1.4 的两次（2026-12-14 中午，mcedia 的播放器实体）：那台真实服务器的错误报告里，按键时 JVM 整个中止（"No context is current"）。自测的 `release` 场景现在在装了 mcedia 的副本里先往画面上放一个 `mcedia:player_agent` 再按键：旧的内核（`aac583a` 加上这一项检查）第 362 轮就这样中止，输出里是同一段堆栈（`VideoTexture.<init>` → `EntityMirrors.putOn` → `takeThePlayerIn`）；修好之后第 363 轮 20 项全过，日志里是“1 entities are made for the sandbox on the Render thread”。

0.1.2 的两次：最小副本里（49 个模组，Java 25 的启动器运行时）11 项全过，进服后 45 拍沙盒备好，按键后 0.24 秒接管（第 292 轮）；带 93 个模组 jar、你的 `config` 和 `options` 的副本里（共 233 个模组，内存参数照启动器的）11 项全过，57 拍备好，按键后 0.19 秒接管，切换本身 12 毫秒，退出 2 毫秒，客户端日志里没有 mixin 失败，也没有 Oleland 的 ERROR（第 293 轮）。带着那套模组，沙盒的世界读得慢一些：第一次 1.3 秒读完并登录好（开发环境里 0.24 到 0.34 秒），第二次 0.68 秒；这都在后台，不占按键之后的时间。

0.1.3 的四次（2026-12-14 清晨，这一版的修复都在里面）。带自测的包在最小副本里（49 个模组）19 项全过（第 350 轮）：进世界后让世界到齐 200 拍，客户端手里 213 个区块；沙盒是进服后第 85 拍备好的；按键后 0.202 秒接管；待的 10 秒里下一个并着备好了（`next-made-ready-beside`）；再进一次 0.143 秒接管。带 93 个模组的副本里（共 233 个，内存参数照启动器的）也 19 项全过（第 351 轮）：日志里游戏一启动就有 “from now on the server of a sandbox is started only once those of the others have ended: xaerolib is installed”；第 99 拍备好，按键后 0.252 秒接管，待的 10 秒里始终只有一个 “Server thread”（`no-server-beside`），退出后 14 拍下一个备好，再进一次 0.147 秒接管；没有 “Multiple servers”，`crash-reports` 是空的。不带自测的正式包（sha256 头几位 `f88b6a48`）用往窗口发按键的办法各启动一次、进去待 21 秒再退：最小副本接管 175 毫秒、退出 3 毫秒（第 352 轮）；带模组的副本接管 249 毫秒、退出 3 毫秒，下一个沙盒的服务端是退出之后才启动的（“its server is starting 20948 ms after the sandbox was begun”，第 353 轮），日志里 Oleland 的 ERROR 一行也没有。沙盒的服务端手里在 tick 的区块（平的测试世界，视距 6）：最小副本里按键后第 1 拍 81 个、第 10 拍 225 个；带模组的副本里第 1 拍 20 个、第 10 拍 169 个、第 20 拍 225 个。

## 超时与收尾

- 客户端里的测试入口比启动器早两分钟放弃，这样游戏还能自己正常关闭。
- 启动器只结束**它自己启动的进程**。每次运行生成一个随机 ID：游戏 JVM 的命令行上有 `-Doleland.selftest.runId=<ID>`（由构建脚本加进去），为这次运行启动的 Gradle 进程有 `-Poleland.selftestRunId=<ID>`。启动器按这两个标记找进程，其它 Java 进程（包括与别的构建共用的 Gradle 守护进程）不会被匹配到。
- 超时或出错时，先结束这次运行的游戏进程和 Gradle 进程，再收尾后台任务。
- 测试服是启动器直接启动的子进程，任何失败路径上都会被停掉；停不掉时结束它自己这个进程。

## 判定

判定为通过需要同时满足：结果文件第一行是 `PASS`、没有超时、运行期间没有生成崩溃报告、客户端日志里没有来自 Oleland 的 ERROR（也没有任何 FATAL；自测在结果文件里用一行 `EXPECTED ERROR <原话>` 声明过的是例外，那是它故意造出来的，见上面“沙盒的服务端在玩家进去之后崩溃”一段）、客户端日志里 `handleDisconnection() called twice` 至多出现一次。最后这一条看的是被踢之后的收尾：原版在真实服务器断开之后每一拍都要把这个断开办完，而沙盒接管期间它被扣到退出沙盒才办，第一拍之后的那些由 Oleland 拦下，漏拦一行就是每秒 20 行的日志。`sandbox` 和 `soak` 场景另外要求服务器那边玩家的坐标在进入前后一致；`soak` 还要求测试服的日志里玩家“加入游戏”至少出现两次，也就是转服确实被执行了。

## 产物

| 路径 | 内容 |
|---|---|
| `build/selftest/result.txt` | 结果。第一行是 `PASS` 或 `FAIL`，后面是每项检查 |
| `build/selftest/status.txt` | 运行期间的进度行，形如 `STATE STAGE name=…` |
| `build/selftest/launcher-done.txt` | 启动器写的确认。`sandbox` 只看它在不在；`soak` 里是一个步数，客户端看到不小于自己等的那个数才往下走 |
| `build/selftest/events.txt` | `soak`：启动器在测试服上做过的每件事，一行一件 |
| `build/selftest/result.txt.trace` | `tntdupe`：屏幕一侧（客户端一拍一行）和沙盒服务端一侧（一拍一行）逐拍的机器状态，从开机器到清场 |
| `run-selftest/logs/gradle-client.log` | 启动客户端那次 Gradle 的输出 |
| `run-selftest/client/logs/latest.log` | 客户端日志 |
| `run-selftest/client/crash-reports/` | 运行期间若生成了崩溃报告，启动器会提示 |

`run-selftest/` 整个目录不入库。

## 增加场景

1. 在 `selftest/java/.../selftest/` 里写一个实现 `SelfTestRun.Stage` 的类，在 `SelfTestRun.start` 里按名称登记。连接测试服和等标记方块用 `JoinWorld`，它接受“要哪些标记”和“标记到齐后交给谁”。
2. 在 `run-selftest.ps1` 的 `$implementedScenarios` 里加上名称，需要启动器配合的步骤写进 `Invoke-Client` 的循环。客户端用 `run.state(...)` 写进度行，启动器按 `^STATE <名称>` 匹配后行动。
3. 需要客户端**等启动器做完一件事**时，让启动器做完后往确认文件里写（`properties.ackFile()`，运行开始时会被删掉），客户端每个 tick 去看。`soak` 里写的是步数，`ackAtLeast(n)` 表示第 n 步已经完成。
4. 需要客户端知道**启动器做过什么**时，让启动器每做一件事就往事件文件追加一行（`properties.eventsFile()`），客户端定期重读整个文件。进度文件只有“客户端到启动器”这一个方向，这两个文件是反方向。

自测源码只针对当前激活的 Minecraft 版本（`stonecutter.gradle.kts` 里的 `stonecutter active`）编写，不经过 Stonecutter 的注释预处理。

每个阶段的时限从**阶段名变化**的那一刻起算。一个场景可以在同一个对象里分成几段（`SandboxTest` 就是这样），只让 `name()` 变化，时限照样逐段重新计时。

## 实现时确认过的几件事

- **服务端的 `logs/latest.log` 不能用来做实时判断。** 原版服务端把日志成批写到磁盘，大约要一分钟才能读到。所以启动器读的是服务端的控制台输出。
- **玩家上线之前不能给它设 OP。** 1.21.11 里对没进过服的名字执行 `op`，会去 Mojang 查询并把名字转成小写，得到的档案和玩家实际登录用的对不上；手写 `ops.json` 也会在加载时被丢弃。因此启动器等玩家上线以后再执行 `op`。
- **启动 Gradle 时必须把它的标准输入接成管道并关闭。** 如果让它继承一个控制台的标准输入句柄，Gradle 会在启动时检测“标准输入是不是终端”（`WindowsConsoleFunctions.isConsole`）的地方卡住，连构建都不会开始。启动器把 Gradle 的三个标准流全部重定向，并且把输出实时写进日志。
- **要有“启动看门狗”。** 游戏进程迟迟不出现时，不能一直等到总超时：启动器在 `-StartupTimeoutSeconds` 之后判定启动失败，显示 Gradle 的最后几行输出，并结束这次运行的 Gradle 进程。
- **“丢失连接”未必是模组的问题，先看客户端是谁先关的。** 服务器日志里紧跟在测试结束后的 `lost connection: Disconnected` 是客户端自己关闭游戏造成的。判断顺序：先看结果文件里的 `REASON`，再看客户端日志的时间戳。
- **原版 `/reload` 给在线玩家发什么。** 1.21.11 的 `PlayerList.reloadResources` 广播一份新的标签（`ClientboundUpdateTagsPacket`），再给每人发配方和配方书；它不让玩家重新登录，也不重发世界。所以 `/reload` 之后真实世界、玩家、游戏模式都还是原来的对象，变了的只有标签。要验证“恢复的是服务器重发的标签”，就得让 `/reload` 前后的标签不一样，否则新旧两份分不出来。
- **测试客户端不能依赖窗口焦点。** 原版在窗口失焦半秒后打开暂停菜单（`pauseOnLostFocus`，默认开），在沙盒里也一样，而且会把游戏置为暂停。测试窗口弹在谁的桌面上、有没有被点到前面，都不该影响结果，所以自测入口把这个选项关掉。
- **测试客户端必须把键鼠挡在外面。** 窗口弹出来时拿到焦点，原版就把鼠标交给游戏：在那台电脑上动一下鼠标，玩家就转了视角。有两轮运行的“返回后朝向不变”就是这样失败的，偏移量折合 95 到 244 像素。自测入口在每拍开始时把游戏记成“窗口不在前台”（原版每一帧都以此为判断），并把鼠标放回去。敲在那台电脑上的键也会送到游戏里，所以同一处还把每个按键都放开、把等着处理的点击丢掉，赶在游戏按它们办事之前；`keys-kept-out` 就是为了看住这一点，它加上之前先在旧代码上失败过一次（1 个键被按住、1 个点击等着处理）。关掉 `pauseOnLostFocus` 因此成了前提，否则原版每一拍都会弹出暂停菜单。
- **复用的测试世界里会留下生物，它们会挤动测试玩家。** 有四轮运行报“位置变了”，每拍挪 0.02 到 0.05 格，方向和玩家的朝向对不上。我先把它归因于敲进来的键，是错的：敲键走路一拍是 0.1 格。加了逐拍的跟踪才看到，玩家旁边有一队流浪商人和两只羊驼，是原版随机刷在玩家附近的；世界复用，它们就留了下来。现在开服时关掉刷新，进世界后清掉实体，场景开头查世界里是否只有玩家。
- **沙盒的服务端对移动的检查和任何服务器一样，测试里“挪开两格”的地方得有地方站。** 20 轮回归在第 3 轮报“玩家被挪开之后还在原处”。用 `javap` 看 `ServerGamePacketListenerImpl.handleMovePlayer`：服务端自己带着碰撞把玩家挪一遍，发现终点嵌进了新的方块，就发位置包把人传回去，创造模式也不例外。测试一直把玩家放在东侧两格，那正是金块标记的格子。前两轮没暴露，是因为第 1 轮金块先被命令删了，第 2 轮跳完落地时脚高出一毫米多，落在金块上方的空气格里。真人是走不进方块的，所以这不是内核的问题；落脚点改成“四个方向里第一个不嵌进方块的”，失败信息里带上落脚处的方块。
- **测试玩家得像真人一样动。** M2 的全部自测通过之后，第一次真人试用就撞上两个 bug：测试玩家从不转视角，也从不跳。现在 `sandbox` 场景每轮换一个朝向，其中一轮在半空时请求进入。
- **出生点的水平角有范围。** 世界的出生朝向（`SpawnAngle`）必须落在 ±180° 内，而玩家的 `getYRot()` 不归一，转几圈就超出去。把玩家的朝向原样交给沙盒的出生点，存盘时就抛 `Value 329.55023 outside of range [-180.0:180.0]`。要先 `Mth.wrapDegrees`。
- **原版服务器怎么判定悬空。** 1.21.11 的 `ServerGamePacketListenerImpl` 每收到一个移动包就重算 `clientIsFloating`：这一拍的竖直位移不小于 −0.03125、脚下和周围（碰撞箱各向外 0.0625、向下再伸 0.55）全是空气，并且不在它豁免的状态里（旁观、允许飞行、飘浮、鞘翅、激流），就算悬空；连续 80 拍就踢。玩家不再发包时这个标记原样保留，所以留在半空的本体会被踢，站在地上的不会。
- **客户端第一个 tick 时模组的语言还没加载。** 这时 `Component.translatable(...).getString()` 得到的是键名本身。自测对象正是在第一个 tick 里创建的，所以要和聊天栏里的文本比较时，得在检查的那一刻再取。
- **由启动器的动作触发的检查要等一拍再下结论。** 启动器往事件文件里写一行，和客户端收到对应的数据包，不是同一刻。这类检查都等 20 tick 再看。
- **一个区块的第一处改动常常来自客户端自己的预测。** 徒手挖方块时是客户端先把那一格改成空气，再告诉服务器。要记下“改动之前”的区块，就不能等沙盒的包到了再记。客户端上所有改方块的路径最后都汇到 `Level.setBlock`，钩在它的开头才完整：`ClientLevel.setServerVerifiedBlockState`（服务器发包改方块的入口）是用 `invokespecial` 直接调父类的，不经过 `ClientLevel.setBlock` 的重写。这条是在第 2 轮迭代里看到的：第 1 轮先用命令改了方块，第 2 轮徒手挖的那一块退出后没有回来。
- **沙盒的服务端不发的包，和它照常发的包，要分开想。** 不让服务端发整块包，第一版做法是取消“发送”那一步，结果沙盒里的方块改动全都不上屏（`sandbox-command` 失败）。原版只把区块里的改动告诉已经收到过这个区块的玩家，指望整块包把改动一起带去；区块留在待发送的队列里，改动就都跟着没了。要让区块从一开始就不进队列。
- **归因之前先量一量。** “位置变了”的三次失败里，每拍的位移都比按键走路小一个量级，方向也不在任何一组按键的组合上，这两条当时都摆在那里，却因为“方向碰巧像后退加向左”而没去看。位移的大小和方向先算出来，再去找来源。同一个教训的新例子：soak 报“服务器设成金块之后屏幕上是金块”，看上去像沙盒漏了包；去日志里找服务器那两条 `[Server: Changed the block at …]`，聊天栏里没有，说明包被扣住了，是复用的测试世界里本来就有一块金块。
- **测试自己阻塞客户端线程，会被量成模组掉帧。** 进入时量到 760 到 870 毫秒的断帧，加计时才发现：测试在客户端线程上等服务端回答（最多 5 秒）、扫游戏 jar 找包的类。改成让服务端在自己的线程上回答、客户端每拍去取，同一次进入是 60 毫秒。
- **复现用的循环要把“别的失败”也当成停止条件。** 一次只为复现某个偶发失败而反复运行的循环，只认那一项检查的失败；启动器因为别的原因失败时（服务端没起来、崩溃），循环把它当成“通过”接着跑。后来循环改成任何一次不通过都停下来，并且启动之前先跑一遍 mixin 审计。
- **一项检查通过了，要问它是被什么满足的。** 曾经有一条检查查“退出后钻石那一段重画过”，它通过是因为别的路径碰巧把那一段标脏了，真正该管这件事的那一层其实什么都没记。查一个机制管不管用，要直接问这个机制，再查它的结果。反过来也成立：一条检查通过了，不代表它见过能让它失败的情形——“沙盒的光照更新只在改动过的区块附近”这条加上去的时候，沙盒的服务端在那个场景里一个光照更新都没发过，它是防以后的车，不是修已经复现的故障。
- **MixinExtras 的 `@WrapOperation` 处理方法的参数有固定顺序。** 依次是：被包住的调用的接收者、这个调用的参数、`Operation`、目标方法自己的参数。目标方法是静态的，处理方法就必须是静态的，反过来也一样；写反了编译能过，游戏应用 mixin 时才报 “has an invalid signature”，而且失败会每一拍重复。审计脚本会查后一条，查不了前一条。
- **就绪条件要在对的地方判断。** “沙盒的服务端的玩家安顿了没有”这个判断，在玩家被搬进快照之前就跑了一次：他还在待命维度的出生点上，那里当然一切都好，于是提前报了“好了”，客户端跟着提前接管，那两拍里服务端改的方块被原版丢掉了（第 167、168 轮）。一个“好了”的判断要带上“在哪儿”：问的是快照维度里的玩家，就得只认快照维度里的。
- **上限要量出来再定。** `in-charge-at-once` 的 150 毫秒是改机制之前拍的，第 166 轮量出 202 毫秒。先查清楚时间花在哪（服务端登记玩家、把脚下的区块 ticking 起来），把多等的那一拍去掉，再按实测（77 到 165 毫秒）定成 300，而不是直接放宽。
- **一个在加载，就不要再起一个。** 第一轮现起沙盒时，后台同时开始准备下一个，两个服务端一起加载，现起的那个传送之后 650 毫秒才安顿；只起一个之后是 285 毫秒。准备期间不给后台的常驻沙盒让路，“按键就现起”的时间就是两个服务端的时间。
- **原版的整合服务端每一拍都改视距。** `IntegratedServer.tickServer` 在每一拍末尾把视距和模拟距离设成客户端的设置。让沙盒的服务端改报自己的距离是对的，但报什么要看时候：待命时报真实服务器的距离，待命的沙盒第一拍就加载了 169 个区块（第 170 轮的 `sandbox-waits-small`）。
- **自测按键的位置和真人不一样。** 真人在拍末的回调里按键，`SandboxManager.enter` 之后紧跟 `tick`；自测是在自己那一拍里直接调 `enter`，接人晚了一拍，量出来多 50 毫秒。现在 `open` 认领常驻的沙盒时当场就把人接进去，不依赖调用它的位置在拍的哪一头。
- **成对的读数要凑齐再取。** 按键之前向待命的服务端一次问两个问题，原先每个回答一到就被取走、下一拍重新问。两个回答只要错开一拍到达，之后就永远错开：每拍各到一个、各被取走一个，同一拍里另一个总是刚问出去的。第 176 轮这样等了 120 秒才超时，第 172、177、178 轮等了 128、77、74 拍碰巧对上。看上去是“服务端不回答”，其实每一拍都回答了。现在回答到了先留着，两个都到了才一起取。
- **超时按连续拍数计。** “画面静止了没有”的上限原先按这一段的总拍数算，而在它后面等沙盒的每一拍都会回到这个检查：等过 100 拍之后，画面只要有一瞬间在重画就判失败（第 178 轮）。现在按连续没准备好的拍数计，中间等多久都不算。
- **检查的宽严要照原版的规矩。** “时间不能跳”当初定成一拍之内 0 到 1，第 180 轮量出 6。先查原版：服务器每 20 拍给所有客户端发一次时间包，客户端照设不误；沙盒退出时交回去的是真实服务器最后一个时间包，最多旧 19 拍，下一次对时补回来。6 拍在这规矩之内，天色角度变不到 0.3°，看不出来。于是把检查放宽到一个对时周期，另立一条检查盯住“沙盒的时间包必须丢弃”，并故意让时间包通过一次，确认它会失败（第 181 轮）。
- **像卡住的时候先看诊断有没有响。** 第 176 轮的“120 秒没回答”，我先去读了原版服务端循环的字节码，结论是“只要在正常拍，任务一拍内必然执行”，于是认定服务端卡住了，去抓线程栈。抓不到之后才回头数：如果真有一拍卡住，“一拍没回答就看线程”的诊断早该刷屏，可它一行都没出——答案是测试自己。一个“一直没发生”的现象，先问“能发现它的那个东西为什么也没响”。
- **屏幕上有的，服务端里就得有。** “快照只有 9×9”在换世界的机制里只是远处的画面定格，改成数据包接管之后变成了看得见的地面下没有方块。这条新检查在旧代码上的失败信息把它直接量了出来：草方块对空气（第 184 轮）。内核换了做法之后，旧边界里的每一条都要重新想一遍在新的做法下是什么。
- **期望要照原版的形状写。** 检查里写“视距 16 的客户端有 33×33 个区块”，量出来稳定在 1057 个。先怀疑是区块还在路上，再对字节码：1.21.11 里服务器发的范围是圆形的。期望改成原版的公式之后一次就对。一个数对不上，先查原版是怎么算这个数的，再怀疑时序。
- **“找不到”也可能是够不着。** 视距 16 的那几轮里，客户端连发 80 次 `kill @e`，服务器每次都答“找不到实体”，可猪和羊就在屏幕上。量了距离才明白：它们在 7 个区块外，测试服的模拟距离是 6，`@e` 只够得到模拟距离之内的东西。它们不会动，推不到人，本来就不必清。于是判定只看模拟距离之内，更远的记一笔。
- **新检查先在旧代码上看它失败；一次运行看不完，就让它先只记不判。** 第 4 阶段的十几条新检查，头一条失败场景就停，逐条看要跑十几轮。临时加了一个开关（游戏目录里放一个名为 `soft-checks` 的文件），失败的新检查只写进日志、照常往下走：一轮（第 194 轮）就看到它们逐条失败，量到的数也都在。开关用完就删，检查变成真的检查。
- **浓缩的字节码会骗人，要紧处要看全文。** `Level.setRainLevel` 的浓缩视图里两个 `putfield` 挨着，我读成了“先把旧的存起来再设新的”；全文是把两个都设成新值。按错的读法写的方向判断，让雨正在停的那一轮里沙盒的雨涨到了满（第 197 轮）。浓缩视图拿来看结构，拿来做判断的指令要回到全文数一遍操作数栈。
- **一个值客户端根本没有，就不要从它读。** 客户端不知道雨在变大还是变小，这是原版的设计（服务端的事）。要的是另一个来源：每一拍看一眼屏幕上的雨量动没动。检查也一样：“雨量没变”比的是接管那一刻，差 0.04 也在容差里；“雨照原来的速度继续落”才抓得到方向错了。
- **命令里的整数坐标是那一格的中心。** `worldborder center -5 -9` 设的是 (-5.5, -9.5)：原版的坐标参数默认带“中心修正”，带小数点才是原数（第 192 轮）。
- **加一个等待，要问它会不会改变后面检查的前提。** 为等雨涨满加的等待排在“有没有备好的沙盒”之后，5 秒里后台又备好了一个，第一轮“按键时没有备好的”就失败了（第 193 轮）。
- **“不超过”要写对方向。** 时钟回拨的上限写成了“至少往前走 3 拍”，实测走了 2 拍就报失败（第 195 轮）。一个数对不上，先看检查本身。
- **临时加的注入点也要先过审计。** 调试用的 mixin 不走平时的流程，容易凭印象写方法名：`LevelRenderer` 在 1.21.11 里已经没有 `rebuildSectionSync`，加上去客户端一启动就崩，而只为复现某个失败而写的循环把这次崩溃当成了“通过”。启动游戏之前跑一遍 `audit-mixins.py`，半分钟。
- **客户端上远处实体的“在不在地上”不可信。** 第一版用 `onGround()` 判断召来的实体落没落地，`summons-arrive` 一直等不到（第 200 轮）。远程实体的 `onGround` 只是最后一个包说的，从没动过的实体没有人告诉过客户端它落地没有，一直是假。现在看连续两拍位置不变。
- **读数要在挪动实体的命令之前取。** `sandbox-has-the-entities#5` 第一版在接管后的第一拍就发挪动盔甲架的命令，然后才问沙盒的服务端“它们在不在屏幕上的位置上”，答案当然是“不在”（第 205 轮）。先读到齐，再动手。
- **放弃的那一拍取到的读数是刚问出去的。** 向服务端的读数一问一答要两拍：问的那一拍取到的是空。大合集那条检查等到超时才报失败，报出来的却是“空”（第 213 轮），看不出是谁没到。现在把最后一次到的答案留着（`crowdLastAnswer`，生物那轮的 `entitiesLastAnswer` 也是这么来的）。
- **属性要读初值，不读值。** `getAttributeValue` 把修饰符算在里面：带着速度效果的马，值是初值乘上效果的倍数。第一版拿值去比 0.4，永远对不上。读沙盒的服务端上的那一个用 `getAttributeBaseValue`；读屏幕上的那一个倒要读值，看的正是沙盒里加的效果上没上屏（`crowd-changes-in-sandbox#7`）。
- **命令里的 `~` 是执行者的位置。** `tp @e[type=minecraft:armor_stand] ~1 ~ ~` 把所有盔甲架都挪到**玩家**东边一格，不是各自东边一格。第一版的检查按后者写的（第 216 轮）。
- **1.21.11 的实体数据换了键，旧键写上去不读，也不报错。** 属性在 `attributes`（字段 `id`、`base`、`modifiers`），装备在 `equipment`（按槽位名），拴绳在 `leash`（绳结的坐标），药水在 `active_effects`。按旧写法 `Attributes:[{Name:…,Base:…}]`、`ArmorItems:[…]`、`Leash:{X:…,Y:…,Z:…}` 写的 `/summon`，服务器一声不吭：第 215 轮马的速度没设上，第 216 轮骷髅类没戴上头盔、晒死了，第 219 轮驴没拴上。核对办法是看结果（临时在内核里把客户端那一个的属性打出来），不是看服务器日志——日志里一个字都没有。
- **别的实体身上的药水效果，客户端不知道。** 1.21.11 给客户端发的只有粒子，和效果在属性里留下的修饰符；`ClientboundUpdateMobEffectPacket` 只说玩家自己的。所以沙盒里的生物没有真实服务器上给它的效果（马照本来的速度走），要带效果得有完整的 NBT。第一版照着“效果会同步”写的一段复制代码，在客户端上永远读到空表（第 215 轮），已经删掉。
- **“接管之前”的量，按键的那一拍也取一次。** `chat-kept` 一直是在接管之前的最后一拍取聊天栏的条数。常驻的沙盒备好之后，接管可以快到自测的下一拍之前就发生了（12 毫秒），那一拍没取到，沿用的是上一轮的数（第 209 轮，`chat-kept#6`：35 对 38，其实前后都是 38）。
- **上一次运行中断之后，客户端报的标记坐标可能是旧的。** 第 206 轮在骑乘那轮中断，玩家被留在矿车里；第 207 轮的客户端进来时还坐在车里，按那个位置报了三个标记该在的地方，启动器照着放，还在原来的测试点旁边挖了坑。现在启动器把玩家传回测试点之后，按两个位置的差把标记坐标平移过去；客户端按自己此刻的位置去找标记，场景开头把标记表也挪一遍（第 208 轮，`JoinWorld.movedTo`）。启动器里那次修地面是一次性的，跑完就删了。
- **清场之后要再扫掉落物。** `kill @e[type=!minecraft:player]` 扫掉上一轮的牛，牛掉的东西留在地上，下一轮玩家坐的矿车就在旁边。退出之后背包里多出一件，`inventory-restored#6` 报了失败（第 211 轮）。当时的检查只报第一格，没看见多的是哪一件；同一轮的日志里有 4 个实体放回、其中 3 个是重新加回屏幕的，最可能就是本体在真实服务器上把掉落物捡了起来，沙盒那一侧也捡了。这是真实服务器的意思，不是沙盒漏了。现在清场之后再连扫三拍，检查也会把不一样的格子说出来；再出现的话，日志里能看到多的是什么。
- **清矿车要放在查位置之后。** 骑乘那一轮退出之后先把矿车 `/kill` 了，玩家落到地面上，比本体的位置高出 0.4125，`position-unchanged#6` 报了失败（第 210 轮）。现在矿车跟着别的一起清，查完再清。
- **会晒死的别空着手放在太阳底下。** 大合集里骷髅、流浪者、尸壳、僵尸、僵尸村民召在没有任何遮挡的平地上，真的会烧死：尸壳只有 16 点生命，16 秒就没了，真实服务器上它的移除包被扣到退出时才生效，`crowd-back#7` 报了失败（第 213、216 轮）。给它们戴上头盔（`equipment:{head:{…}}`）就不晒了。幻翼会晒死又没处戴头盔，炽足兽在陆地上会干死，这两样不进大合集。会捕猎的和被猎的隔着放在圈的两侧，免得沙盒的服务端还没被问到，鸡就没了。
- **一项检查通过了，要问它是被什么满足的（又一个例子）。** `crowd-as-it-was#7` 看的是“退出后尸壳戴回皮革头盔”。先在旧代码上看它失败：把内核里放回装备的那几行关掉，它照样通过（第 220 轮）。原因是尸壳的头盔在替它挡太阳时会被磨损，真实服务器这期间把它再发了一遍，被扣到退出时才交给客户端，不靠沙盒还原也回来了。换成不会晒太阳的小僵尸，同一条检查在关掉还原时失败、打开时通过（第 221 轮）。同类的三条都是这么验的：拴绳（关掉接绳那一行，第 224 轮；第 219 轮那次失败其实是因为驴没拴上，见上面换了键的一条）、把装备交给沙盒（关掉那一行，第 222 轮）、放回装备。
- **`/kill` 会掉东西，生物 20 拍之后才移除。** 第 205 轮里被 `/kill` 的鸡掉了一根羽毛，真实服务器和沙盒里各有一份；掉落物立刻移除，生物先死、20 拍后才移除。所以“按键那一刻真实服务器正在做掉的实体”要分两条路：接管前已经没了的，从名单上划掉；还在的，照常带进沙盒，退出时真实服务器的包来了再没。
- **改一处流程，要把回头路一起想。** 给退出之后加“再扫三拍”时，扫完的那一拍又从头跑了一遍检查、又把三拍设了回去，VERIFY_REAL 里循环了 120 秒直到超时（第 212 轮）。加状态要问：这一段第二次进来的时候，哪一句不该再跑。
- **边界要对着字节码写。** 我把“生物有没有 AI”记成客户端不知道的，还写进了边界。其实 NoAI 在同步数据里（`Mob` 的标志字节，和左撇子、激怒在一起），照搬同步数据时就带过去了，NoAI 的牛在沙盒里也不动。对着字节码核对之后改正，加了 `cows-keep-their-minds`：先让沙盒里每个生物都有 AI 再跑，它报了失败（第 227 轮）。原计划里“一只牛在沙盒里会走动”一直只是推论，到这时才由 `cow-comes-in-sandbox` 看到真的牛走过来；把沙盒里生物的移动速度设成 0 再跑，它超时失败（第 229 轮）。
- **同步数据里的引用不能原样交过去。** 驯服动物的主人是同步数据里的一项 `EntityReference`。它在网络上传的只是 UUID，但客户端一旦调过 `getOwner()`（右键自己的宠物时就会），这个对象里缓存的就是客户端自己的玩家；内核按引用把同步数据交给沙盒的服务端，沙盒里的狼“主人”成了客户端的 `LocalPlayer`。反过来，客户端没查过的那一只，在沙盒里被沙盒的服务端先查了，缓存里留下的是沙盒的 `ServerPlayer`，退出后屏幕上猫的主人就是它。第 228 轮两个方向都看到了。现在只把 UUID 交过去，沙盒那边重新造一份、在自己的世界里找。两条检查：`pet-knows-its-owner-in-sandbox`、`pets-still-the-players`。
- **注册表分两层，别一概而论。** 第 202 轮修的是同步数据里顶层的持有人（牛的变种）。村民的 `VillagerData` 里嵌着类型和职业两个持有人，我以为是同一个问题，只是大合集里一直没有村民、没暴露，还写好了一个按名字重造的补丁。加了带职业的村民之后，连接没断（第 233 轮）；再按身份核对，沙盒服务端上村民持有的就是沙盒自己注册表的条目（第 235 轮）。原来村民的类型和职业住在 `BuiltInRegistries` 里，是游戏内置的：服务器不把它发给客户端，同一个进程里两边拿到的是同一个对象。牛的变种住在随世界数据包加载的那一层，服务器整份发给客户端，客户端另建一份，才不是同一批。补丁没有打：没有失败的检查支撑它。
- **“坐着”和“被主人命令坐下”是两回事。** `pet-obeys-in-sandbox` 在修好主人的内核上还是失败（第 232 到 234 轮）：右键之后沙盒的服务端上说狼“坐着”，一点没变。“被命令坐下”（`orderedToSit`）是不同步的普通字段，同步的只是坐的姿势；姿势又只跟着 AI 目标走。照同步数据新造的狗只摆着坐姿，没人命令过它，右键它反而成了“命令坐下”。更早一层：大合集里的狗一直是 NoAI 召的，NoAI 的狗在原版服务器上右键也不会站。先把狗换成有 AI 的，看到它为这个理由失败（第 235 轮）；再让沙盒里坐着的驯服动物一律当作被命令坐下（原版读存档时 `Sitting` 也是两个字段一起写），第 238 轮它用完 3 拍就站了起来。
- **烧着的会灭，数着的会从头数。** 同一类毛病顺着查下去还有两样。“着火”同步的只是一个标志，还剩多少拍火不同步，服务端每一拍都按后者重写前者：接管后第一拍火苗就没了（第 236 轮，2 拍之后还剩 0 拍火）。苦力怕的膨胀数（`swell`）不同步，屏幕自己也在数：沙盒里的从 0 数起，嘶声再响一遍、炸得晚（第 237 轮：屏幕上数到 11，沙盒里 2 拍之后是 3）。现在屏幕上烧着的，沙盒里给它 160 拍火（游戏在太阳下点着的时长）；苦力怕读屏幕上的数，经 `CreeperAccessor` 写给沙盒里新造的那个。查过不用管的也记一笔：点着的 TNT 引信在同步数据里；插在地上的箭，`AbstractArrow.tick()` 开头自己会判“箭尖在方块的碰撞箱里”。
- **测试自己安排的爆炸别碰到检查。** 第 238 轮：苦力怕在沙盒里按规矩炸了，炸出的坑掉了两样东西，`nothing-of-the-real-world-touched#7` 报“沙盒自己造了 2 个实体”。这条检查要的是沙盒不自己刷东西，不该被测试安排的爆炸波及，所以没有放宽它，而是把那只苦力怕召在半空（`NoGravity:1b`，这个标志在同步数据里，会带进沙盒）：照样接着数、照样炸，炸不到地面，不掉东西。挂在 4 格高还不够：苦力怕在自己脚的位置爆，最猛的射线能走将近 5 格，第 240 轮又砸掉一格。现在挂 6 格。检查失败时也会把造出来的是什么说出来（`createdEntities`），不用再猜。
- **键名的大小写要对。** 苦力怕的引信键是 `Fuse`，TNT 的是 `fuse`。写成小写，游戏不读也不报错，真实服务器上那只苦力怕就是新实体的 30 拍引信：点着之后在**真实世界**里炸了。第 239 轮 `crowd-back#7` 说它“没原样回来”，其实是退出时补上了真实服务器的移除包，内核是对的；第 238 轮那次还在自测世界的平地上炸出一个坑，是从控制台补平的。
- **挂着的实体按格放回，不按坐标。** 第 241 轮给 `crowd-back` 加了“怎么不一样”的说明之后，一眼看出来：画是同一个对象，位置却挪到了上面一格、南边一格。画的位置是由“挂在哪一格”和朝向算出来的，偶数尺寸的画中心正好落在格线上，把它的坐标交回 `setPos`，取整就取到了隔壁两格。以前没暴露，是因为大合集里没放过偶数尺寸的画。现在内核退出时按格放回；第 5 轮的展示框退出后也查位置了。
- **“走开两步”从按键处量。** 狗修好之后会站起来，在主人身边溜达，把玩家挤开（第 238、239、242 轮分别挤了 0.13、0、0.9 格）。`walked-away` 查的是离按键处超过 1.9 格，落脚点原先从玩家此刻的位置起算，被挤开 0.9 格之后就不达标了（第 242 轮）。现在从按键那一拍站的地方起算，高度取玩家此刻的：按键时人坐在矿车里，比脚高 0.4125，照那个高度落地就进了地里，被沙盒的服务端退了回来（第 243 轮）。
- **手里的格子换了要换回来。** 第 226 轮：换上麦子之后手没有换回来，后面“徒手放一块石头”放的是麦子，`sandbox-action#5` 失败。牛到了就把原来的格子换回手里。
- **“到齐”不能只数个数。** 大合集里的蠹虫一直写成 `ender_mite`，游戏里是 `endermite`，这条召唤从来没成功过；而“到齐”只数玩家附近的实体总数，清场剩下的东西正好凑够数，第 223、228 轮都“通过”了（第 230 轮少了两样才露出来）。命令失败时服务器日志里一个字都没有，只有命令的反馈里有一句。现在逐种核对，名字不存在的也会说出来。
- **测试自己的命令也要让服务器读得进去。** 画的 `facing` 是数字（西是 1），写单词不读；药水是 `minecraft:swiftness`，`speed` 是效果的名字。服务器日志里各有一行 `[cgu] Serialization errors`，以前没看。展示框和画召唤时要带上 `Pos` 和 `block_pos`：`/summon` 先读 NBT 再挪位置，不带 `Pos` 时实体在原点，`block_pos` 找不到，每条召唤服务器都记一个 ERROR。带上之后日志里一条都没有了（第 231 轮）。
- **偶数尺寸的画以挂点为底，逆时针往上扩。** 游戏从画所在的那一格算包围盒，宽高是偶数时再逆时针、向上各偏半格。我把画挂高了一格，墙只撑住它的一半，5 秒后被服务器丢掉，大合集少了一个（第 230 轮）。
- **辨认实体别靠它会变的东西。** 靠“8 格内、玩家南边”认第二头牛，它一召出来就溜达出了这个范围，测试一直找不到它（第 231 轮）。现在是“不是那头 NoAI 牛的那头就是它”，先认出来，再按距离放回去。
- **收的人还没被关卡找得到，回答就被丢了。** 第 247 轮 `told-in-full#8` 报“四个还没都到”，退出时日志写着“问了 64 个实体和 1 个方块实体，听到 0 和 1”。回答其实都在按键后头一两拍到了，也交给了沙盒的服务端，可那时它刚把镜像造好，关卡按编号还找不到它们（区块还没开始跟踪；第 5 阶段就量过这件事，见上面“读要反复问”），三条回答就这样丢了，方块实体的那条倒是对的。失败信息当时只说“还没都到”，看不出是谁、为什么；把“四个各自在不在”和最后一次读数带出来之后才定位到。现在内核先问关卡、再问沙盒服务端照着造出来的那张表，都不在就留着，退出时日志写明几条还在等。
- **“留下不走”读错了方法。** 第 249、250 轮：牛的效果和吸收都对，“留下不走”却是假。对着字节码看，1.21.11 的 `Mob.requiresCustomPersistence()` 就是 `isPassenger()`，“留下不走”是 `isPersistenceRequired()`。是自测读错了，内核没有问题。
- **下一轮挑实体，挑到了上一轮还在死的。** 第 250 轮第 8 轮整轮通过，第 9 轮却报村民、牛、僵尸都“找不到”：编号 160 到 162，是第 8 轮那三个，退出之后被清场 `/kill` 了，按键时还在死。它们进了沙盒，20 拍后消失。现在只认活着的。
- **说要“反复问到一致”，就要真的反复问。** `moves-reach-the-sandbox` 的注释一直是“每拍重新问，直到服务端说了它把玩家记在哪”，代码却是一拿到回答就判。平时玩家站定了，头一个回答就在 1 毫秒之内；第 251 轮大合集的狼把玩家挤得一直在动，服务端说的总是一两拍之前的位置，差 0.09 格，头一个回答就判了失败。现在留着客户端最近 12 拍的位置，服务端说的和其中任何一个对上就算一致，最多等 40 拍。
- **测试点西边四格留着以前放下的方块。** 第 252 轮逐拍看下来，僵尸每 10 拍掉 1 点血，按键那一刻屏幕上它已经是 19/20，真实服务器上和沙盒里一个速度：沙盒是照实延续，不是沙盒的问题。第 260 轮按键时记下它周围，脚下一格是金块、头那一格是铁块，它是被召在方块里面的。那个位置是以前的场景在复用的世界里放下的。召唤之前先把脚下和头两格清成空气。
- **一条“卡住”，先问它前面的条件。** 第 247 到 249 轮里“徒手挖钻石”一直没发生，看着像挖不动。其实这一步排在 `told-in-full` 之后，那一条没过它就没开始。当时为它写的那段读数一次也没跑过，收掉了。
- **七种故意放的毛病，各被一条检查抓住**（第 253 到 259 轮，每次只放一种，跑完撤掉）：关掉读回答的钩子，`server-says-what-it-is#8` 报客户端什么也没收到；让内核不提问，`asks-only-where-told#8` 报问了 0 个；让沙盒把问话也扣下，`questions-pass-the-hold#8`；不保留沙盒更准的那些键，`told-ones-kept#8` 报牛没了（回答里的假坐标把它挪到 100 格高处，掉下去死了）；第二代的 GZIP 回答当明文读，`told-in-full#8` 报村民 0 个交易、僵尸的攻击力还是 3；第一代的问话少写事务号，`questions-in-the-servers-words#9` 报 7 句都不合格式；不查方块实体的种类，`answers-are-the-sandboxs#8` 报木桶那条被算了进去。
- **按键这条路，自测一步都没走过。** 六个阶段做完、合进 main 的当晚，你亲手在开发客户端里试了五分钟：短按的 5 次进入、退出都对；按住键稍久的那 4 次都报“无法打开沙盒：unknown reason”。对着字节码查（`docs/porting-1.21.11.md` 第 9.12 节）：`KeyboardHandler.keyPress` 对按下和键盘连发一样处理，都 `KeyMapping.set` 再 `KeyMapping.click`；按住超过半秒，绑定就一次又一次被“点击”。原先每点一次切换一次，进入途中那一下把进入取消了，还按“打开失败”报给玩家。自测一直是直接调 `SandboxManager.enter`，所以从没撞上。现在按住只算一次，进入和退出的路上按键不回应；自测加了走按键绑定的一段（见上面“按键本身”）。先在旧代码上看到它失败（第 263 轮，失败信息就是“按下去 2 拍之后进入没了，unknown reason”）；再往修好的代码里各放一种毛病：按住时在沙盒里也算按下，`key-held-stays-in` 失败（第 265 轮）；按住时在外面也算按下，`key-held-stays-out` 失败（第 266 轮）。**检查要和真人走同一条路**：绕过按键的测试量得出接管多快，量不出按键好不好使。
- **下一个沙盒等退出才备，退出后马上再进就要等。** 同一次试玩里有三次退出后 1 秒内马上再进，接管等了 0.19 到 0.39 秒：下一个沙盒是退出之后才开始备的，备好要 0.55 到 0.75 秒。现在沙盒接管 0.3 秒后就在后台备下一个，用不着等退出。先加的检查在旧内核上失败（第 269 轮：“退出之后 738 毫秒才备好”），改后是退出之前 1.9 秒就备好了（第 270 轮）。事先担心的两件事都量了：在沙盒开着的时候登录第二个服务端没有出问题；后台备下一个时画面最长断 10 到 25 毫秒，和以前一样（旧内核沙盒期间 17 毫秒）。`no-stutter-while-in` 这条新检查靠内核的毛病看不到它失败，就故意让客户端停 150 毫秒跑了一轮（第 271 轮，报 164 毫秒）。在沙盒里待不到一秒就退出的，下一个可能还在备，这时照旧等它备好。
- **发行包要先在开发环境之外跑一次。** 0.1.0 和 0.1.1 的 jar 我只做过静态检查（中间名对不对、mixin 在不在、没有自测的类），从没启动过；第一次真跑是你带着 0.1.1 上真实服务器。那一晚的失败和“中间名”无关，是本机测试服和你的服务器不一样（见下一条），可“发行包从没在我手里启动过”这件事本身就不对。现在有一个不用启动器的场景 `release`，把带自测的发行包在一个照着真玩家安装搭出来的副本里启动，见上面“`release` 场景”。
- **自测的服务器要扮成出问题的那一台。** 出问题的不是我的模组和你的别的模组合不来：日志里 mixin 一个都没报错，模组初始化了，沙盒的世界也开始加载了。是 0.1.1 对“服务器有哪些标签”有一个假设——原版都有——而你的服务器少了两个。一个“在开发环境里恒真”的前提，自测再跑两百轮也看不见。能看见它的办法是把这个前提翻过来看：把测试服扮成不满足它的样子（`ServerWithoutTags`），先让检查失败，再修。
- **accessor 的类型要照字段声明的写，审计原来只对名字。** 给 `MappedRegistry$3` 的 `val$pendingTags` 写 accessor，我看它是张表就声明成 `Map`；字段声明的是 `ImmutableMap`。Mixin 按**名字和类型**一起找，找不到，客户端一连服务器就报协议错误断线（第 282 轮，`InvalidAccessorException: No candidates were found matching val$pendingTags:Ljava/util/Map;`）。`audit-mixins.py` 那时只查名字在不在，所以放过了它。现在 accessor 和 invoker 的类型也对，重载和桥方法逐个读；把错的那一版放回去，审计报一行 `TYPE`。
- **一个修改带出另外两个，都要对着字节码数。** 修法第一版是“读了但不写回”。可原版读出来的标签集多数是**新造的、没绑定的**，不写回就没人给它们内容，一用就抛“unbound tag”：第 285 轮故意这么做，连什么标签都有的测试服都在接管时断了线。再往下，沙盒发给客户端的包里带着服务器没有的标签名，客户端读不出来：第 283 轮。三处改动各自对着一行字节码（`MappedRegistry$3.apply` 的头一句、`ByteBufCodecs$31.encode` 的 `unwrapKey`），记在 `docs/porting-1.21.11.md` 第 9.13 节。
- **“等下去”不是处理，断了要当拍说出来。** 第 283 轮沙盒的连接在接管的路上断了，自测等了 1201 拍，报的是一句“60 秒内没有接管”，真正的原因要到 `debug/disconnect-*.txt` 里去找。现在 `SandboxSession.advance` 一看到连接已经关了就报出来（第 287 轮：24 拍）。失败信息里要带着能接着查的那条线。
- **启动脚本自己也要有检查。** `release/launch.ps1` 的第一版照印象写了启动器的参数，把 `net.minecraft.client.main.Main` 写成了主类：游戏起来了，画面和平时一样，可是没有经过 Fabric Loader，一个模组都没有加载。自测等了 8 分钟的结果文件，什么也没等到（第 291 轮）。对着启动器的 `LatestLaunch.bat` 抄才看到，`-DFabricMcEmu=net.minecraft.client.main.Main` 是一个系统属性，主类是 `KnotClient`。现在脚本等到日志里出现 Oleland 自己的初始化那一行才算启动成功，否则当场停掉它启动的那个进程并说明原因；第 292 轮在最小副本里通过，第 293 轮带着你的 93 个模组（共 233 个）通过。照着别的东西写命令行，要拿那个东西的原件对，不要凭印象。
- **问“沙盒按什么读的”，要问读出来的东西。** 给 `soak` 加“服务器有的标签，沙盒里装的是服务器说的那一份”这条检查时，我先在沙盒的服务端上问 `server.registryAccess()` 里 `#minecraft:dirt` 装了什么：故意放进毛病之后它照样答“钻石块在里面、`oleland:soak_test` 也在”（第 294 轮）。那个方法交回的是注册表本身，也就是真实服务器的那一套，和沙盒读世界用的查找表无关（`docs/porting-1.21.11.md` 第 9.13 节）。改成问沙盒里读出来的工作台配方，毛病就被抓住了（第 295 轮）。一条检查要先问自己：它读的那个东西，是不是真的经过了被检查的那段路。
- **更新模组版本只需修改 `stonecutter.properties.toml` 中的 `mod.version` 并重新构建。** 从 0.3.39 起，启动日志和沙盒 HUD 共用 Fabric 加载的模组版本，无需为版本号运行 Stonecutter Reset。`smoke` 的 `display-version-matches-fabric` 检查这两个版本是否一致。
- **“第二句话”被原版的一句位置包顶了。** 第 279 轮 `acts-at-once#6` 失败：骑矿车进去的那一轮，第一拍里命令放的石头没有上屏，命令在沙盒的服务端上是执行了的。加临时日志一看，骑矿车的每一轮按键后 5 到 13 毫秒就接管，别的轮次 100 毫秒上下：传送那一句位置之后紧跟着又一句，朝向是相对的，而“安顿”那一句还没说。对着字节码查，是 `ServerPlayer.startRiding`——原版在玩家坐上坐骑时自己说的。现在安顿的话是一个编号专属的 ping，位置包一路上只应答。新检查 `in-charge-when-settled` 在接管后的第一拍问服务端脚下的区块跟上没有：先在旧代码上看它失败（第 315 轮，骑乘那一轮“登录后 5 毫秒就接管，区块没跟上”），修好之后通过（第 316 轮，那一轮接管 122 毫秒，和别的轮次一样）。
- **窗口太窄、复现不了的时候，把它撑开，但要撑在对的线程上。** 第 275 轮的毛病是退出沙盒时清掉了下一个沙盒的配置 addon。先用“看见下一个在配置阶段就按键”去撞，带旧代码跑了三次（第 305、307 轮，再加日志的一次）都没有撞上：那只是服务端一句话的工夫。第一次撑开是把沙盒服务端自己的线程顶住（第 309 轮），没用：登录的头几步和 Fabric API 的通道登记全在网络线程上，不经过它。读了 Fabric 服务端那边的字节码才找到窗口——`BEFORE_CONFIGURE` 事件，配置阶段的通道说完了、客户端答了、后面的话还没说。在那里顶住，旧代码第一次就失败（第 310、312 轮）。中间的第 306 轮是自测自己的竞态：这一拍的开头刚按了离开的键，拍尾那条“是不是自己出来了”的守卫（`stays-in-sandbox`）不知道，报了“自己出来了”；现在它先问这一拍是不是自己按的。
- **“命中”要问它是怎么命中的。** 没顶住的时候，“离开落在下一个的配置阶段里”三次都成立，毛病一次都没出来：落在配置阶段不等于落在窗口里。所以 `left-in-the-nexts-configuration` 只在服务端确实被顶住时才算，否则记一笔、再试。
- **连接没断、登录不完，也是一种要管的失败。** 之前只管了“路上的连接断了”（第 283 轮）。登录卡着不断的，没有任何检查见过它，因为它从来没有发生过；但一旦发生，玩家按下去要等 60 秒。现在 10 秒放弃，并有一段自测把它造出来（第 317 轮先看它失败）。
- **模组自己处理掉的事不记 ERROR。** 第 320 轮 970 项检查全过，判定却是不通过：客户端日志里有一行 Oleland 的 ERROR——“后台备沙盒失败”，而这正是新那一段自测故意造的。玩家没有要求过那个沙盒，模组丢掉它、十秒后再备，这不是错误，是警告。
- **读数要在发命令之前问。** 第 318 轮 `sandbox-has-the-time#3` 报“屏幕上是白天 6595，服务端是 18000”：18000 正是测试自己在同一拍里用 `time set` 设的夜。问服务端的那个任务和三条命令排在一起，网络线程上的命令偶尔先到。现在先问、后发命令。
- **两段等待的时间撞在一起。** 第 319 轮 `pressed-while-one-is-being-made#9` 报“下一个已经备好了”：第二次快进要等前一个沙盒的服务端停完（0.35 到 0.47 秒）才按键，下一个备好要 0.77 秒上下，两者只差一两拍。改成玩家一回来就按，留出半秒的余量。
- **自测的启动器自己起测试服，别的事不要同时用同一个目录。** 第 308 轮一上来就中止：“测试服提前退出了”。是我先在控制台窗口里起了一个独立的测试服，它占着 `logs/latest.log`，启动器自己起的那个写不进去。两个用的是同一个服务器目录。
- **正式包要在副本里“用”够久。** `release` 场景原先进去 10 拍就退。带着 93 个模组跑，第 293、325 轮 11 项全过；用往窗口发按键的办法多待了 8 秒（第 327 轮），才看到备着的那个沙盒的服务端一启动就崩——Xaero 的库不许同时有两个服务端，而“用着沙盒时备下一个”要接管后 0.3 秒才开始。一个场景要量“用着的时候”，就得真的用够那个工夫。
- **有守卫不等于有检查。** “是不是自己出来了”的守卫（`stays-in-sandbox`）第一版就有，注释里写着“比如它的服务端崩了”；真造一次崩溃（第 328 轮）才知道那条路走不通：玩家根本出不来，守卫也就永远不会被触发。一条没有走过的失败路径，要亲手走一遍。
- **崩溃路径里到处是“没有人 tick”。** 服务端的 tick 循环没了，就没有人调它那边连接的 `Connection.tick()`；沙盒这边的连接本来也没有人 tick（`docs/porting-1.21.11.md` 第 9.15 节）。Oleland 原先只在登录的路上自己去看连接通不通。凡是“靠 tick 才会发现的事”，都要问一句：这条路走断了，还有谁去 tick？
- **“没有坏事”和“都通知到了”是两回事。** `SERVER_STOPPING`、`SERVER_STOPPED` 原先对沙盒的服务端一次也不发，带着 93 个模组的副本里也没有任何东西报错——因为没有检查去看模组有没有被通知。这一项检查是先写出来、再用故意放的毛病看它失败的（第 340 轮）。
- **先跑干净的一轮，再放毛病。** 第 330、331 轮毛病放对了，失败的却是自测自己刚写错的一行（聊天栏那一项），两轮白跑。现在放毛病的那一批前面固定先跑一轮干净的。
- **一项检查“通过”了，先问它是被什么满足的。** 给“在沙盒里待得久”加检查（第 344 轮），我让“待到 14 秒”只在第 1 轮和每 5 轮做，图的是省时间。可末尾这四段不在每一轮里：它们在整次运行的最后只跑一次，这时轮次计数已经是轮数加一（三轮的运行是 4），条件永远不成立。那一轮的判定是“通过”，通过里没有这项检查。现在每次运行都待。
- **一段里按拍数看的检查，写明在哪一拍看。** 第 345 轮失败的是 `one-server-at-a-time`，不是为这件事新写的 `still-one-server-later`：我把长停留插在前一项检查的后面，它于是从第 40 拍起每拍都做一遍，10 秒一到就由它先报出来，而这一段在第一项失败的检查处就结束，新检查没有轮到。改成第 40 拍看一次、第 280 拍再看一次：旧代码第 40 拍通过、第 280 拍失败（第 346 轮），修好之后都通过（第 347 轮）。
- **“不是毛病的事”不要设上限。** 等前面那些服务端结束，原先至多等 10 秒，理由是“不停下来的服务端是它自己的毛病，不该等它到永远”。可玩家在沙盒里待多久都不是毛病：待过 10 秒，下一个的服务端照样并着起（第 345、346 轮），带着 Xaero 又会撞上那一下。上限只该管毛病本身：只有被告知停下却 10 秒不停的服务端不再挡路。
- **复现不了的窗口，先量出它在哪一头，再撑开。** `tntdupe` 约三分之一的运行卡在“时钟停在半路”（第 7、16 轮）。给接管加临时追踪才看到：最终刷新在补写和唤醒之间要跑一二十毫秒，客户端线程这期间收到的包排进了补写队列，落位时读它的元件已经看过。第一次撑开是把最终刷新顶住 40 毫秒，顶在补写**之前**：停顿期间到的包都被那次补写收了进去，一轮就通过，等于没撑。把停顿挪到补写之后、唤醒之前（80 毫秒），关掉修法第一轮就卡死，逐拍状态和自然失败一字不差（第 27 轮）；打开修法通过（第 28 轮）。
- **一个数对不上，先看是谁数的。** 第 18 轮报“12 次推进、7 个 TNT”，看上去像沙盒里复制机漏了。沙盒服务端逐拍的状态每个周期一模一样（X 是直线、T 到位、活塞在动），漏的是自测自己：每 8 拍一次 `kill`，kill 的前一服务端刻生成的 TNT 可以在屏幕的两拍之间生成又被移除，`observe` 一次也没见到。相位固定时每次推进都有四成概率漏，正好是 12 比 7。现在先打标签、隔 4 拍再 kill 带标签的，每个 TNT 至少活 4 拍。
- **`setblock` 放下的中继器不看输入。** 1.21.11 的 `DiodeBlock.tick` 只要自己是断开的就接通，不再看输入；`checkTickOnNeighbor` 才比较输入。放在带电的红石线后面的中继器会一直断着，到时钟第一次下降沿才给一个两拍长的脉冲。复制机因此最后才放时钟的火把，每拍 1、4、16、50 个方块四档铺设速度上都核对过。
- **切换之后，屏幕说的就是沙盒自己的话。** 带着 Lithium、C2ME、ModernFix 跑 `sync`，沙盒里的引信一直停在按键那一刻的值附近（按键 1184，屏幕在接管前已走到 1177，沙盒 1183）。逐拍打点才看清：正式接管的第一步 `catchUp` 确实从屏幕取到了最新的 1177；接着切换把沙盒“提前留下的包”放给屏幕，那里面是镜像照着按键时刻的数据，屏幕实体被写回 1183；最后一步“最终刷新”又从屏幕抓了一次，抓到的是沙盒自己刚写回去的回声。只要有迟到实体就走这条路，所以以前每轮记下的“沙盒 = 按键值减一”也都是回声，旧检查只要求“不小于屏幕且小于按键值”，把它放过了。现在切换之后不再从屏幕重抓，两次刷新用的都是 `catchUp` 那一份；新检查要求沙盒的第一读不晚于接管那一刻屏幕上的值。一条“从 A 取最新”的路，要问一句：取的那一刻 A 显示的还是不是原来那个来源。
- **屏幕上的引信，客户端自己也在减。** 1.21.11 的 `PrimedTnt.tick()` 不分端，客户端每拍也把引信减一，服务器的数据包只是定时把它拨回来。接管之后屏幕显示的是沙盒的话，可沙盒的第一句话要等它的第一拍，忙的机器上那一拍有一百毫秒上下；在那之前屏幕从沙盒留在路上的按键时刻的值自己往下数。所以“屏幕和沙盒一致”不能在切换后读一次就判，现在每 5 拍读一次、最多等 60 拍，两侧对上为止（第 7、8、9 轮都在第 6 拍对上：1170 对 1171）。
- **C2ME 的“区块已加载”来得早。** 见 `docs/design.md` 第 24.51 节：没有 C2ME 时 Fabric 的 `CHUNK_LOAD` 事件在区块完整之后才发，有了它在升级到一半时就发。在事件里改方块，遇上 Lithium 每次 `setBlock` 都再查一次区块，就和 C2ME 互相等死。事件里只记一下，要写的东西挪到下一拍开头。
- **自测发的命令，真实服务器都记着数。** 带 C2ME 的那几轮 `sync` 全部检查通过之后，测试玩家被测试服以“刷屏”踢出，关游戏也就走了断线那条路。打点数了客户端发往真实服务器的命令：`PREPARE_FAR` 按设计在第 5、12、19 拍各发一批 9 条，加上前面的一共三十多条。原版给每条命令记 20 点、每拍减 1 点，操作员不踢；`deop` 之后的第一条命令就够把它踢掉。以前不带性能模组时整个场景跑得慢，计数恰好降完了；带了之后 12 秒跑完，计数还在。现在收尾之前让启动器把玩家 `op` 回来（`SYNC_REOP`），清场的命令再一拍一条地发。
- **一次性的世界，关游戏时别无限等它写盘。** 同一批带 C2ME 的运行里，自测通过之后游戏卡在关闭上：渲染线程在 `SandboxServer.halt(true)` 里等第二个“备着”的沙盒服务端，那个线程在实体存储的最后一次刷盘里等 C2ME 的存储线程，存储线程在 `FileChannel.force` 里占着 CPU 不出来。不带这些模组时同一个服务端半秒内停完，原因没有查明（`docs/design.md` 第 24.53 节）。等待现在有 10 秒的上限，超时记 WARN：世界是不要的，留下的目录下次启动时清掉。两件事要分开：把卡住变成“有上限”是模组该做的，卡住本身是 C2ME 那边的事。
- **活塞的行程分三拍才说给客户端，切换要能接住走到一半的。** 一次自然失败（回归里记作 `tntdupe-1`）：沙盒里 0 次推进、1 个 TNT，末态 H 缩回、R 的位置是空气、X 一直指着 T。逐项对下来，R 是在 H 缩回的行程中间丢的：真实服务器那一拍只说了“R 离开的位置变成空气”，两拍后才说它落在哪里，切换正落在这两拍之间；被推的方块本身不在任何一个包里，靠活塞的方块事件由客户端自己造出来，而这个事件只发给 64 格内的玩家，这台机器在上方 100 格，屏幕上没有东西替 R 记着它。见 `docs/design.md` 第 24.54 节。查这类问题时原版的类可以直接反编译出来读（Loom 缓存的 `minecraft-merged` 里取几个类，用 Vineflower 反编译到仓库外），比读 `javap -c` 的字节码快得多：1.21.11 的 `moveBlocks` 把移动活塞写在**目的地**上（带着抓到的方块状态，不同步），离开的位置写成空气（同步），两拍后由 `PistonMovingBlockEntity` 落位（同步）；64 格外的客户端收不到方块事件，从头到尾看不到移动活塞。
- **自测按键的相位不能只有一个。** `tntdupe` 头一版两次都是“第 3 次推进一到就按”，每一轮切换点都落在同一处，相位相关的毛病要等机器卡了、接管慢了几拍才撞上一次，二十来轮里出 1 次。第二次按键改成“看到一次推进再过 9 拍”，让它落在 H 把 R 拉回来的那几拍里：修法关掉 6 轮失败 6 轮（末态和自然失败一样），打开 8 轮全过。周期性机器的场景都该这样：至少让一次切换落在一个周期的不同位置，最好落在“有东西正在动”的位置。
- **等不到空当的机器，行程要能从它的头几个包补完。** `tntdupe` 的机器两次行程之间有停顿，切换等一等就行。`pistonclock` 三台钟每两三拍就有一次行程开始，等满 12 拍还是落在行程里。头一版想从屏幕上把走到一半的行程带过来，场景一跑就发现切换那一刻屏幕上根本没有“移动中的活塞”：`tntdupe` 的机器在玩家上方 100 格，活塞的方块事件只发给 64 格内的玩家，屏幕上从来就没有过移动中的活塞。而行程从哪里出发、往哪里去，开始的几个包已经说得清了（为了“等一等”本来就要认出行程的开始），所以折包时顺手记下来，收尾时在沙盒里照原版的结果把这一下写完，推的落位、活塞头到位，拉的回家、活塞缩回；写的时候照原版落地那样通知邻居，不然旁边那根导线还是旧的强度。这一版不依赖屏幕，64 格内外都一样。
- **别在一串包的中间切。** 同一拍里改的方块在同一串包里到。1.21.11 的客户端把到的包排进队列，每帧由渲染线程清一次，一个包一个包地先折进来、再交给原版处理；“安定”那个字也是队列里的一个包，它要的切换就在清空这串包的中间做了（从拍里发起的切换不会：清队列的时候没有拍）。等到上限后立刻切，切在了“红石块离开的那一包”之后、“活塞伸出”的那一包之前：沙盒里那格空了、活塞没伸，方块谁也没拿到（屏幕上看也是这样）。现在切换还要求线上安静过 20 毫秒，另外最多再多等 4 拍。
- **冻结的沙盒里也会积压方块事件。** 接管期间沙盒的模拟是冻着的，可补写真实服务器的方块时，换掉活塞旁边的一块方块，照原版的规矩会通知邻居，活塞就按那一刻的状态排一个“我要伸/缩”的方块事件；事件积压着，解冻后才执行，那时真实服务器早做完了这一下、结果也补写进来了。于是一台已经缩回的粘性活塞被要求“再缩一次”，把前面那块方块删掉了——三台钟每次进入丢一到两台，逐拍记录里是切换后第一拍方块就没了。收尾时清空沙盒服务端的事件队列，再让有事件的活塞按现在的状态重新问一遍。冻结挡得住计划刻和实体，挡不住“排上队等解冻”的东西。
- **标成“重放”的标记，收尾那次补写也要带着。** 每次补写都带着“这是真实状态的重放、不算沙盒自己的改动”的标记，唯独最后那次 `flushTakeInWorldState` 是直接调的。平时它没什么可写的，看不出来；一旦有东西留到那一步（所在区块到最后一刻才完整，之前的补写一直在等），它自己写的方块就把同一位置还在等的方块实体数据取消了。
- **一个靠不住的修法，比没有修法更耽误事。** 从屏幕带走在途行程那一版，`tntdupe` 8 轮全过，是因为那台机器在 64 格外、根本走不到“从屏幕带”那一步；要不是给 64 格内的机器单独做了一个场景，它会带着一个从没执行过、一执行就错的分支发出去。修法里的每条分支都要有一个场景走到它。
- **按正式文件名写出去的文件，别让谁读到半截。** 回归里的一次 `export`（2026-12-20）：`export all` 的文件一出现在 `schematics/` 里自测就读，读到了写了一半的，场景在 `EXPORT_ALL` 抛 `ReportedNbtException: Loading NBT data`。导出原来直接按正式文件名写，文件从创建到写完有一两毫秒是半截的；自测的 `readOrNull` 本想“还在写就下一拍再读”，只接了 `IOException`，而 1.21.11 的 `NbtIo.readCompressed` 把读不了的文件包成 `ReportedNbtException` 抛，这道保险从来没生效过。平时写和读错得开，那一轮旁边“备下一个”的沙盒服务端正在启动，写入窗口变长。现在导出先写 `.part`、写完原子改名（`docs/design.md` 第 24.55 节），自测也接住那种异常。
- **答案到了，区块里的方块实体却还是空的。** `sync` 修好提问顺序之后连着两轮在同一个地方失败：入口的漏斗在真实服务器里有一颗钻石，统计上答案“听到了”，沙盒里漏斗却是空的。只在接管快的时候出现（按键到切换约 300 毫秒）。原因是沙盒的服务端在别的线程上生成区块，方块实体是生成线程按“那一刻”的快照造的；答案到的时候区块还没完整，`getChunkNow` 找不到它，答案只写进了快照，生成线程早就把它那份造好了。同步越快，答案越容易落在区块生成的半路上。现在这类答案另记一份，区块完整后的第一拍开头再交给方块实体本身（`ToldInFull.giveToChunksLoadedSince`）。
- **检查别去读一个“还没开始模拟”的空当。** 修上面那条时，检查先是“解冻那一刻漏斗里有没有钻石”，在接管快的两轮里失败：解冻后的第一拍里答案还没交给沙盒的服务端（它在拍的末尾才读答案），漏斗那时是空的，可是门控保证那一拍里它不会模拟。改成数最后落进下面箱子的钻石（真实服务器那一颗加沙盒里丢进去的一颗，要 2 颗）：看的是结果，不是中途某一拍的样子。
- **“已同步”要有定义。** 问出去了不算，答案到了才算：一个区块被看过一遍、它的每个答案都交给了沙盒，才算齐（`ToldInFull.untold`）。检查用的是探针：传送目标东边两个区块的地方放一只装满钻石的箱子，假 Servux 把它的回答扣住 40 拍，到时间自己答；跟随之后在沙盒的服务端上给旁边的比较器排一个计划刻、把它的输出记成 7。回答之前它必须一直是 7，回答之后是 15。扣住的拍数要远短于沙盒把沉默的服务器当作不答的 10 秒。旁边的比较器自己也是方块实体，假服务器要替它答（`answerWhatItFinds` 会按屏幕上现有的种类答），否则那一块永远等不齐。
- **原版的三件事，对着字节码再核对一遍。** `/setblock` 放的比较器不读旁边的箱子：它只在邻居变化时才算（`neighborChanged` → `checkTickOnNeighbor`），所以探针不能要求真实服务器上的比较器是亮的。一只箱子里一格 64 个钻石，比较器读出来是 1，不是 15：`1 + 14 × 格数 / (27 × 64)`，要 15 得装满 27 格。堆肥桶不是方块实体，不会有人问它。
- **复用的测试世界里，侦测器钟可能卡死。** 2026-12-21 的头两轮 `sync` 卡在准备阶段：屏幕上看 A 亮着、B 不亮，两百拍不变。世界被所有场景复用，收尾的清场命令在传送之后够不着入口那几块（“That position is not loaded”），钟留在那里；下一次加载时它可能就不走了，而原样再 `setblock` 一次（“Could not set the block”）不会动它。场景现在先把它拆掉、下一拍再放（`clockPlacedAgainAtTick`，70 拍和 140 拍不动就再放一次），失败信息里带着用 `execute if block` 问服务器两次的结果。是加载时序的哪一步造成的，没有查明。
- **假服务器的问题日志要按绝对序号读。** `Servux.written` 只留最后 512 条，计数又先于入表：两拍之间写到超过 512 问时（第二个沙盒里有 1170 个实体的那一轮），要么越界（`Index 25 out of bounds for length 25`），要么把队首的方块实体问题挤掉，假服务器永远答不上，沙盒就把服务器当成“什么都不告诉”。现在计数和入表在同一把锁下，快照带着首条的序号（`Servux.journal`），日志留 2048 条。
- **假服务器要像真服务器：慢完了自己答。** 最终代码的第一次回归里 `sync` 失败在探针检查上：扣住 20 拍的那只箱子一直没答，199 拍都是“没到”。假 Servux 原先只在读到这个方块实体的新问题时才答，扣住期满后要等客户端再问一次；可沙盒的规矩是服务器沉默期间不重问——第一问之后半秒重问过一次（服务器答过别的），重问之后服务器什么都不再说，沙盒就不再问，等满 10 秒才当作它不告诉。真服务器慢完了会自己答，不会等人家再问。现在扣住的问题另记一份（`heldBack`），`answer()` 每拍看到期的就答，不靠新问题。扣住的时间从 20 拍改成 40 拍：沙盒跟随传送常在第一问之后十几拍，20 拍只剩三四拍可看。
- **失败的场景不清场，留下的机器会拖累后面的场景。** 同一轮回归里 `sandbox` 第 19 次进入花了 535 毫秒（`in-charge-at-once`，上限 300）：日志说切换等了 10 拍的活塞行程。`sandbox` 自己不放活塞；应是前一轮失败的 `tntdupe` 把复制机留在了世界上（入口上方 100 格，方块更新照样发给追踪那个区块的玩家），它每 32 拍一串行程，撞上的那一次进入就等。之后通过一轮 `tntdupe`（开头和结尾都清场）就没了。停掉测试之后可以直接读世界存档核对入口周围有没有活塞（`pistons-in-world.py`）。
- **省 0.6 秒的优化，撞上一台会卡的机器就撤。** 见 `docs/design.md` 第 24.58 节：让永不停歇的活塞机器提前切的规矩，在 `tntdupe` 第 3 轮把复制机切在了一串行程的中间，之后 401 拍一次也不动；前两轮过，是因为按键恰好落在一串之外。已撤回，恢复“最多等 12 拍”。一条针对“永不停歇的机器”的规矩，要拿一台“一停一顿”的机器（一串连着的好几记）去试，不能只拿真正不停的那台。

0.3.93 独立信号 CSV 正式入口（已审核同一个安装摘要，空模板的未加载点仍如实报告）：

```powershell
& $java -cp $client $main trace fabric $template 1536 $bridge $sha $runParent 10 '0,-60,0' '10000000,64,-10000000'
```

`$sha` 是 `inspect` 列出的审核摘要，不要复用其他模板或版本；`$runParent` 为新的运行目录父路径。11 个连续刻、每个探针一行，随后正常退出。仅工作区已有可信配置可以影响哪些区块实际被加载，探针本身不加区块票。
