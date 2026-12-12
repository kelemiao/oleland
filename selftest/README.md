# 自测框架

Oleland 用全自动自测代替手工试玩。每次运行一个“场景”，由客户端内部的测试入口断言客户端状态，最后写出 `PASS` 或 `FAIL`。整个过程不发送任何按键或鼠标操作，所以可以反复运行，也可以无人值守运行。

## 组成

| 位置 | 作用 |
|---|---|
| `run-selftest.ps1` | 启动器。启动本地测试服，再启动带自测入口的开发客户端，收集结果，最后停服 |
| `java/.../selftest/SelfTest.java` | 客户端入口。只有游戏目录里存在 `oleland-selftest.properties` 时才工作 |
| `java/.../selftest/SelfTestProperties.java` | 启动器写在上述文件里的参数 |
| `java/.../selftest/SelfTestRun.java` | 驱动一个场景：记录每项检查，写结果文件和进度文件 |
| `java/.../selftest/SmokeTest.java` | 场景 `smoke` |
| `../build.gradle.kts` 里的自测接线 | 只在带 `-Poleland.selftest=<场景>` 时，把 `selftest/java` 编进开发用的模组并注入入口 |

发布的 jar 里没有任何自测代码：不带上述属性时，这些源文件不参与编译。

## 运行

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File selftest\run-selftest.ps1
```

会在桌面上弹出一个 Minecraft 开发客户端的窗口，测试结束后它自己关闭。常用参数：

| 参数 | 含义 |
|---|---|
| `-Scenario <名称>` | 要跑的场景。目前只有 `smoke` |
| `-StaySeconds <秒>` | `smoke`：客户端进入世界后停留多久，默认 10 秒 |
| `-TimeoutSeconds <秒>` | 启动客户端后最多等多久，默认 900 秒 |
| `-StartupTimeoutSeconds <秒>` | Gradle 最多用多久把游戏进程启动起来，默认 300 秒。超过就判定启动失败，并显示 Gradle 到那一刻的输出 |
| `-ServerOnly` | 只启动测试服并检查它能响应控制台命令，不启动客户端 |
| `-ServerJar`、`-JavaExe` | 指定服务端 jar 和运行服务端用的 Java。默认取 Loom 缓存的原版服务端 jar 和本机的 Java 21 |

只检查自测代码能否编译、不启动游戏：

```bash
./gradlew :1.21.11:classes -Poleland.selftest=smoke
```

## 测试服

- 本机 Loom 缓存里的原版服务端 jar，运行在 `run-selftest/server/`（不入库）。
- 只监听 `127.0.0.1`，端口每次运行时随机选取；`online-mode=false`；超平坦世界，不生成生物；视距 6。
- 世界首次生成后复用，所以不会每次重新生成地形。
- 启动器通过服务端的标准输入发送控制台命令，并实时读取它的控制台输出。

## `smoke` 场景

这个场景回答的是“这套自测框架本身能不能工作”，也就是双向的数据通路是否畅通：

1. 等客户端加载完成，连接测试服，等玩家周围 3×3 的区块加载好。
2. 检查会话：连接是打开的、是远程会话（不是单人、不是内存通道）、维度是主世界。
3. **服务端到客户端**：客户端在玩家东侧的一条线上挑出第一个**当时还不是金块**的位置并报告给启动器，启动器在那里放一块金块，客户端等它出现在自己的世界里。
4. **客户端到服务端**：客户端执行 `/time set`，等新的时间回传到自己这边。为此启动器会在玩家上线后用控制台把测试玩家设为 OP。
5. 在世界里停留 `StaySeconds` 秒，期间不能掉线，然后结束。

客户端连上以后每秒写一行进度，启动器据此知道该在什么时候做什么。以后每个里程碑都会增加自己的场景和检查项。

测试服的世界在多次运行之间复用，所以 `smoke` 专门防“假通过”：标记点只放在当时不是金块的位置，否则上一轮留下的金块会让检查在服务器什么都没做的情况下通过。启动器在放金块之前先把整条候选位置清成空气，并等服务器确认已经改变了方块才继续。清理必须在玩家在线时做，因为玩家离开后服务器会卸载区块。

## 超时与收尾

- 客户端里的测试入口比启动器早两分钟放弃，这样游戏还能自己正常关闭。
- 启动器只结束**它自己启动的进程**。每次运行生成一个随机 ID：游戏 JVM 的命令行上有 `-Doleland.selftest.runId=<ID>`（由构建脚本加进去），为这次运行启动的 Gradle 进程有 `-Poleland.selftestRunId=<ID>`。启动器按这两个标记找进程，其它 Java 进程（包括与别的构建共用的 Gradle 守护进程）不会被匹配到。
- 超时或出错时，先结束这次运行的游戏进程和 Gradle 进程，再收尾后台任务。
- 测试服是启动器直接启动的子进程，任何失败路径上都会被停掉；停不掉时结束它自己这个进程。

## 判定

判定为通过需要同时满足：结果文件第一行是 `PASS`、没有超时、运行期间没有生成崩溃报告、客户端日志里没有来自 Oleland 的 ERROR（也没有任何 FATAL）。

## 产物

| 路径 | 内容 |
|---|---|
| `build/selftest/result.txt` | 结果。第一行是 `PASS` 或 `FAIL`，后面是每项检查 |
| `build/selftest/status.txt` | 运行期间的进度行，形如 `STATE STAGE name=…` |
| `run-selftest/logs/gradle-client.log` | 启动客户端那次 Gradle 的输出 |
| `run-selftest/client/logs/latest.log` | 客户端日志 |
| `run-selftest/client/crash-reports/` | 运行期间若生成了崩溃报告，启动器会提示 |

`run-selftest/` 整个目录不入库。

## 增加场景

1. 在 `selftest/java/.../selftest/` 里写一个实现 `SelfTestRun.Stage` 的类，在 `SelfTestRun.start` 里按名称登记。
2. 在 `run-selftest.ps1` 的 `$implementedScenarios` 里加上名称，需要启动器配合的步骤写进 `Invoke-Client` 的循环。

自测源码只针对当前激活的 Minecraft 版本（`stonecutter.gradle.kts` 里的 `stonecutter active`）编写，不经过 Stonecutter 的注释预处理。

## 实现时确认过的几件事

- **服务端的 `logs/latest.log` 不能用来做实时判断。** 原版服务端把日志成批写到磁盘，大约要一分钟才能读到。所以启动器读的是服务端的控制台输出。
- **玩家上线之前不能给它设 OP。** 1.21.11 里对没进过服的名字执行 `op`，会去 Mojang 查询并把名字转成小写，得到的档案和玩家实际登录用的对不上；手写 `ops.json` 也会在加载时被丢弃。因此启动器等玩家上线以后再执行 `op`。
- **启动 Gradle 时必须把它的标准输入接成管道并关闭。** 如果让它继承一个控制台的标准输入句柄，Gradle 会在启动时检测“标准输入是不是终端”（`WindowsConsoleFunctions.isConsole`）的地方卡住，连构建都不会开始。启动器把 Gradle 的三个标准流全部重定向，并且把输出实时写进日志。
- **要有“启动看门狗”。** 游戏进程迟迟不出现时，不能一直等到总超时：启动器在 `-StartupTimeoutSeconds` 之后判定启动失败，显示 Gradle 的最后几行输出，并结束这次运行的 Gradle 进程。
