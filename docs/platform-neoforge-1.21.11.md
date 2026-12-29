# NeoForge 1.21.11 独立原生核心（限定能力）

此模式是全新、单独运行的 NeoForge 服务端，不是 Fabric/Paper 标签下的替代进程。源码原生执行使用固定发行版 NeoForge 21.11.48、Minecraft 1.21.11、官方 generated server argfile 和 @Mod dedicated-server bridge。只有真实 NeoForge ServerStartedEvent / ServerTickEvent.Post、同 owner 线程、实际 loader/version/brand 和审核过的 runtime class 原始字节摘要才能建立桥。

## 审核安装：不自动安装、下载、同意许可或复用玩家游戏目录

使用 [NeoForge 官方 Maven release](https://maven.neoforged.net/releases/net/neoforged/neoforge/21.11.48/) 的官方固定 installer/universal。
- installer 供应方 SHA-256 `1f14a4bac4aa885a497550fa5a8374451b7014cec27e1bb69ab16742fb689db0`。
- universal 供应方 SHA-256 `95882e7dda195b8cdf8c7fcddd69c32b9163ca1c84cd33ea47a1afc9e51960a6`。
- 实际安装器处理官方、审核过版本元数据和 Mojang mappings 后生成 patched Minecraft server；本地复核 SHA-256 `2ee3ea87ed9e14182411ca294bb94ded9ed1d34787688f800d6ac35c3cb9ada3`，对应原始 MinecraftServer.class 资源 `67174bc9649d93363fc968c986d3ce2f7a8897a4080b9a2c87f5983b0c310b46`。本地计算摘要不是新供应方签名。
- 全部 75 个安装工件的大小、SHA-256 与相对路径固定在 `src/main/resources/oleland-neoforge-21.11.48.tsv`。NeoForge 元数据为 LGPLv2.1，其依赖与原游戏分别适用自身许可；项目不分发安装所得的 Minecraft/NeoForge runtime，也不替用户接受新条款。
- 专用模板仅含 `libraries/`、既有适用且由用户自行接受的 `eula.txt`、`config/fml.toml`（精确一行 `versionCheck = false`，禁用 NeoForge updater）。拒绝其他启动脚本/JVM 参数、额外模组、已有存档、未知/缺失/篡改依赖。所有官方数据来自已经审核的版本清单。
- 生产 PlatformProcessBackend 的 fresh v1 协商只接受真正 NeoForge。正常启动用已审核的固定 Java 21 可执行文件、固定生成的参数表、独立私有 home/tmp；原存档、账户或实际外服均不作为测试夹具。

生成桥：`selftest/kernel/build-neoforge.ps1 -Template <audited clean template>`，按当前产品版本生成服务端 JAR，须明确审核桥本身。

查看现有审核指令，仅显式配置/启动：`/oleland independent configure-platform neoforge "<template>" "<bridge>" <reviewed SHA> <heap MiB>`；`/oleland independent fresh neoforge`。正常生产配方继续使用真实在线身份验证、127.0.0.1、明确指定的玩家白名单；未审核时拒绝。无需把真实账号放进模板。独立合成测试只使用另建目录的离线身份，不能冒称生产在线账号验收。

能力只允许 fresh native GLOBAL_CLOCK、REGION_OBSERVATION；读取已有加载区块的原生方块和信号点，未加载返回 unknown，不主动加载；时钟只能用原版 tick-rate manager 在 server owner tick-end 安全边界操作。无 archive、terrain、backpack、gameplay、frozen-session、region-global 模拟、任意 game/mod registry 转译承诺。其他状态保留原世界并拒绝；新能力另行实际测试。

实际合成夹具：`selftest/kernel/neoforge-fresh.ps1 -Template <template> -Bridge <bridge> -MappedCache <1.21.11 mapped test cache>`。先检验生产配方篡改时未启动任何世界，再使用隔离 loopback 游戏端口、真实 NeoForge 原生桥、实际服务端 owner/时钟和原版协议客户端。合成环境将官方 Authlib 可配置三项地址同时固定为本地 HTTP 503 拒绝端点，不模拟认证，不使用真实网络账户，也不改变生产在线模式。测试限定范围内证据通过后才能对相应能力放行。

## 首轮隔离原生证据与保留边界

首轮实际官方 native server 已确认 `21.11.48` / `neoforge` / `1.21.11`、上述真实 universal 和 patched-class SHA，version checker 确认禁用。真实服务端 owner 红石/灯点和未加载点读数、冻结/1/10/100 原生刻/恢复成功；原生协议客户端 `WrongProbe` 在 PLAY 之前被真实白名单拒绝，正确独立离线合成身份收到 PLAY、传送确认、9 区块、46 槽空背包及断开，客户端退出0。唯一已观察的自动公开密钥请求由本地 HTTP 503 拒绝端点处理。随后测试控制器读取混合中文 JUL/Log4J 编码的服务端日志时发生 UTF-8 解码异常，未将该首轮 harness 宣称 完整 PASS；游戏服务端完成 Saving worlds / FML Loader closing，两个进程已退出，三个动态监听端口逐一重新绑定证实退役。保留原始日志 SHA256：

- 原生 server.log `7ae2f42a098620d8870cdc5ef006ae61336df60d1339256324fad261e4ba1c86`；native client.log `8eabd766113dc345cd13929cd9ee78243fb788f2e09b5db60d019cd98264e629`；测试 controller probe.log `e8fc90ad3168d74a0a372387e24b3a97362331460e73290377f38bb32e519bf9`。

修正只限 NeoForge 的本地化原始日志：ASCII 原生证据按整行精确后缀核对，字节不丢弃、不改变其他核心测试。官方 Windows 运行记录里存在 Netty Linux/macOS native transport 预加载与 Log4J debug appender 非致命告警/错误，实际原生 NIO 玩家登录和时钟仍正常；不能称所有第三方日志无异常。生产真实账号登录、跨核心 archive 及未知模组状态未由合成控制覆盖。

## 第二轮隔离原生验收：通过

完整控制器与真实 NeoForge server/client 都退出 0。全部固定 75 项安装库复核及缺失/替换/额外依赖、versionCheck=true 拒绝；生产无玩家配方仅空白名单和 online-mode=true，篡改白名单在实际启动前拒绝，无世界被创建。已审核自定义描述器选中相同真实 NeoForge 适配器，伪能力、Folia 假全局时钟、错核心、任意启动 recipe、错审核摘要、重复字段和未知二进制执行全部拒绝。真实 NeoForge 服务端 native owner 红石/灯/未加载点、冻结 1/10/100 刻和恢复，正确本地合成玩家 PLAY/原生传送确认/9 区块/46 槽、错误身份 PLAY 前拒绝及正常断开通过；三回环监听端口重新绑定证实关闭，原模板完整安装摘要不变。Authlib 三个 host 都在本地 HTTP 503，唯一公开密钥请求被本地拒绝。

实际测试 bridge SHA256 `4b4f1c1a1171cca97f800f523a67611434640fd8416ebcabfe1ccadf0ec79113`（测试构建版本 0.3.103，正式产品版本须重生成并集成验收）；controller probe.log `f5732d9732d5857c3e0414fcdb072aad12b2cda78134820aa8746ea52ed2e31f`，原生 server.log `a3c023b6bc59ecbd8284e69a46a97a237114bfafd4ab061eab066038d538f7a6`，原生 client.log `0c7dbb246857a9a3423f72b9a987d5ea9bfdc89949f5e4f467d335da665cce80`。

固定安装清单代表本次实际审核的安装字节；不是宣称不同时间、操作系统生成的未经复核输出也必然等价。重装产生不同字节时拒绝并重新审核；没有 latest 或忽略哈希的自动回退。
