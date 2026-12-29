# 已审核自定义核心选择（fresh-only）

自定义名称不是运行时 ABI 认证。用户必须选择已审核的官方核心及对应 Oleland native adapter、固定启动形状、完整安装摘要与真实能力；未适配的二进制只做公开选择的本地文件 SHA-256 诊断，不会执行、不自动安装、不会加载 JAR 类或任意 shell 参数。此处支持已单独固定审核的 Paper #133、Folia #14、Purpur #2568 与 NeoForge 21.11.48；不宣称任意插件/modpack/用户二进制兼容，也不宣称任何快照迁移或完整跨区域全局步进。Fabric 和 Vanilla 使用各自专用入口，不被冒充为这些适配器。

## 明确选择已适配核心
先用 ServerDiagnostics inspect 取得固定安装摘要（安装模板、桥和 Java 21 已显式审核）；然后建立独立 UTF-8 `core.txt`，仅含下列字段，路径为真实、规范的绝对路径。已适配描述器不接受其他字段/重复字段或任意 JVM 参数。示例 NeoForge（SHA 为实际安装摘要，不是示例文本）：

```text
schema=1
name=MyNativeDiagnostic
adapter=NEOFORGE
template=C:\Dedicated\NeoForge
bridge=C:\Approved\oleland-neoforge-bridge.jar
heap=2048
installation-sha256=<actual reviewed lowercase SHA-256>
launch=neoforge-21.11.48-fixed-argfile-v1
capabilities=GLOBAL_CLOCK,REGION_OBSERVATION
```

Paper/Purpur 的 `launch=java-jar-nogui-v1`、能力 `GLOBAL_CLOCK,REGION_OBSERVATION`；Folia 的 `launch=java-jar-nogui-v1`、仅 `REGION_OBSERVATION`（真实区域时钟不能冒充全局步进）。产品重新审核固定官方 artifact、拒绝含额外插件的模板、实际启动能力和所有者调度，拒绝错误核心、SHA、越权能力。描述器使用独立 SHA-256，任何字节改变需用户重新审核。

真实游戏客户端指令（Brigadier 可发现）：
```text
/oleland independent custom review "C:\...\core.txt"
/oleland independent custom fresh "C:\...\core.txt" <reviewed descriptor SHA-256>
```

首次命令只审阅，不启动任何程序。第二个命令需要明确审核摘要，再次显示核心、能力及不迁移原存档/玩家的确认；准备过程再次审核，保留原连接直到真实 native bridge ready，失败/取消不会切换原世界。正常产品用真实 online-mode 和名/UUID 白名单，无合成账号替代品。另有 JDK 开发请求 `ServerDiagnostics custom-inspect DESCRIPTOR`、`custom-probe DESCRIPTOR APPROVED_DESCRIPTOR_SHA256 RUN_PARENT`（真实已适配诊断，无任何玩家登录；启动普通官方服务端可能初始化公开服务密钥）。

## 未适配的明确诊断
```text
schema=1
name=UnknownCore
adapter=none
artifact=C:\Chosen\core.jar
artifact-sha256=<actual reviewed lowercase SHA-256>
launch=diagnostic-only
capabilities=none
```

只检查已选文件是独立非链接的、大小有界，SHA-256 匹配；未知适配器永不进行进程启动。即使提供该未知描述器的正确审核摘要，启动仍会被拒绝。将来增加新的 ABI 需要明确受信任的运行时产物、协议原生能力和真实验证，不能仅改变 name 或声称兼容。

合成验收入口绑定实际已审核的 NeoForge 安装，控制伪能力/错误种类/任意 recipe/错误审核摘要/重复 key/未知不可执行后，实际原生测试从指定适配器而非名称启动。游戏命令及其 UI 确认还需产品客户端构建/集成验收；不能把纯诊断或合成登录说成拥有真实生产账号的端到端功能。

实际客户端取消验收入口：`selftest/kernel/custom-core-ui.ps1 -NeoForgeTemplate <audited template> -NeoForgeBridge <reviewed bridge> -Java <Java 21>`。独立合成原版单人源，使用真实 Brigadier 命令完成只读 review、拒绝错误审核 SHA、出现真实确认按钮、点击取消、未知二进制仅静态 review 且拒绝启动，并对原连接与源世界原生标记复核。此场景**不**批准/打开生产在线服务端，不发送真实账户或外服请求；同一已审核适配器的真实服务端及合成原版协议登录由独立 NeoForge native fixture 验证，两者不冒称真实在线账号端到端验收。
