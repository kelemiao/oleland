
# Purpur 独立执行后端（1.21.11 #2568）

此适配独立识别 Purpur 而不是以 Paper 名义通用运行其他 JAR；只接受固定官方构建，不自动下载、不选 latest、不代替用户接受许可。官方 [1.21.11 构建列表](https://api.purpurmc.org/v2/purpur/1.21.11) 有 #2568；[固定构建元数据](https://api.purpurmc.org/v2/purpur/1.21.11/2568) result SUCCESS、源 [revision f57bd8659b5c3cbaf03984ee5a8ecdcc0849040a](https://github.com/PurpurMC/Purpur/commit/f57bd8659b5c3cbaf03984ee5a8ecdcc0849040a)。[Purpur 官方许可与 API](https://purpurmc.org/docs/purpur/) 说明其补丁通常采用 MIT 许可、继承 Paper / Bukkit 等 API，上游材料适用相应许可证。保留发行物的许可，不将官方 JAR 作为 Oleland 的一部分分发。该版本已不受官方日常支持，不自动替换用户指定的 1.21.11 版本。

固定 [官方发布资源](https://api.purpurmc.org/v2/purpur/1.21.11/2568/download) 长度 57,705,084，供应方 MD5 b8d5402ef8e38bf60cabc6eeddb3fa18 与下载文件一致。以下 launcher SHA256 为**本地计算并固定**，不是供应方提供的 SHA256：

- launcher `ee199511bf0a970ee8459fe3a351703fec37293f00bc2de1c5cb746c7e4acc34`
- launcher 内 `META-INF/versions.list` 明示实际 patched runtime SHA256 `34ad0d95aa1210df89def3b344bd57d09a2fe497156876772103baea96d8df21`
- launcher 下载上下文内官方原版 Minecraft 1.21.11 bundle SHA256 `f83b8e093865806f931c7e34aae41b177d4c076335263dd124c75d6d65dd1726`

审核模板只允许以下四个文件（使用**已经存在且适用于本地隔离测试的 Minecraft EULA**，不得自动同意）：

- `server.jar`：上述固定官方 Purpur launcher。
- `cache/mojang_1.21.11.jar`：manifest 核实原版 bundle，避免启动中重新下载。
- `eula.txt`：先前明确接受且适用的许可记录。
- `plugins/bStats/config.yml`：下列固定的禁用配置（CRLF 或 LF）：

```yaml
enabled: false
serverUuid: 00000000-0000-0000-0000-000000000000
logFailedRequests: false
logSentData: false
logResponseStatusText: false
```

禁止模板包含原世界、其他插件、用户配置或预生成 runtime。真实运行时检查加载 CraftServer 的实际 JAR SHA、manifest 品牌名 Purpur、原生规格、bStats 实际关闭，才使用独立 `PURPUR` 匹配认证，不以不明平台名回退为 Paper。运行文件只在一次性新目录，游戏服务与控制连接仅用本地回环且随机端口，生产使用原生 online mode 和单一 UUID 白名单，不写回模板或原服。

入口：

```text
/oleland independent configure-platform purpur "TEMPLATE" "PLATFORM_BRIDGE" SHA256 HEAP_MIB
/oleland independent fresh purpur
/oleland independent terrain ARCHIVE purpur at X Y Z
/oleland independent terrain ARCHIVE purpur at X Y Z backpack
/oleland independent terrain ARCHIVE purpur at X Y Z gameplay
```

与审核后的其他平台一样，静态地形/指定落点/原生限定玩家状态各使用不同协议，第二次核验后才可登录；取消保留原连接。不同核心不能互相冒充。可使用所属位置的原生点读数及全局时钟；Paper #133 的精确有界活动方块相位接口仍只接受该 Paper 版本，Purpur 不冒认其语义。世界随机态、生产账号、任意插件和全世界相位没有由此承诺。

独立测试通过 `selftest/kernel/static-terrain.ps1 -PurpurTemplate ... -AllPlayerModes`，真实候选以拟验收的官方运行时核对 native scheduler、未知不加载点、精确被冻结的1/10/100步进和恢复，以及 v6/v5/v3、全新不带档案的 v1 实际合成离线白名单登录。GUI 预检/取消用 `selftest/kernel/static-terrain-ui.ps1 -PurpurOnly -PurpurTemplate ...`，不登录任何真实在线账号。注意此文初始仅说明实现与预审范围，实际运行结果由后续验收记录补齐。

## 2026-12-29 真实隔离验收

实际 Fabric 原生合成来源先退休；真实官方 Purpur #2568 先后启动四个全新子进程（v6 gameplay、v5 backpack、v3 安全出生、v1 无档新世界），四个原版协议合成客户端全部正常完成登录、首次原生传送确认、实际游戏包核验与退出。所有服务器的实际 CraftServer 来源 JAR 证明都是内嵌审核 runtime SHA256 34ad0d95aa1210df89def3b344bd57d09a2fe497156876772103baea96d8df21，manifest `brand=Purpur build=2568 implementation=1.21.11-2568-f57bd86`，实际 bStats disabled；各以 PURPUR 握手。反向 Paper/Purpur launcher 类型错配实际拒绝。每个目标实测原生冻结、逐步 1/10/100 刻并恢复；档案模式的实际所属区块两个红石/金块探针与未加载点均正确，默认新世界未加载点无值。v6 服务器实际实体 owner=true，规范限定玩家态 SHA 与先前 Paper、Folia 及同一合成来源完全一致：aad691e3b24feb2c698da88ea2ae3cc79d213f3bd493104258aa95e15229b5ef。客户端实际 46 槽、生命、吸收、饥饿/饱和、经验、创造和飞行、速度及原版效果包一致；服务器实际回读额外覆盖末影箱、隐藏效果链和食品耗尽/计时。v5 旧背包全部槽位及新旧身份拒绝通过；v3 安全落点为空新玩家；v1 实际裸新玩家原版白名单拒绝错误身份、正确身份原生登录与空背包通过。v6 重复连接和重复控制配置均实际拒绝。生产白名单篡改在启动前拒绝。

源档 SHA256 1dd7377b1306a97cddfe1e68ca9cf9d21752e259098afe7e4f9949d66be7246e 保持不变，再次完整核验原 Purpur 模板及清单未变、无世界生成。原生源/4个目标服务端/4个客户端正常退役，9个动态游戏/控制端口全部关闭。实测平台桥 SHA256 71dfcbc9a824381db5331ff0704cb7b6b911078334ce3043d0e25849a679b314；完整验收日志 SHA256 59508d35cb7edb2610321e3acd0b2b8ea12e42ebb621a9f9ffa6960f6217fcf1。保留本地实际日志与合成测试世界；不分发官方二进制。对应真实用户命令/GUI预检取消夹具编译通过，仍需集成实测；尚未真人在线登录或导入任意活动相位、世界/模组/插件，亦不声称更换核心后机器与 Paper 的执行相位等价。
