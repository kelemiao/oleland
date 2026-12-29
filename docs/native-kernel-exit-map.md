# 自主内核：生产所有权地图与退出门槛

基准：0.3.107 集成源码 `2af7b766aaab92940a507cb418d290fcdb4eeac5`（已包含独立快照和实体册）及其后的 109 出站增量。后者通过定向 Java 和原版 ABI 不等于经过完整真机验收。此文不把换类名、删除历史注释或纯策略测试当作迁移完成。所有历史来源与 MIT 许可见 [第三方声明](../THIRD_PARTY_NOTICES.md) 及 [原始移植对应表](porting-1.21.11.md)。

## 实际生产所有权

| 有历史来源的入口 | 目前执行的生产所有权与原版边界 | 剩余的历史业务决定及出口检查 |
| --- | --- | --- |
| `sandbox/FabricNetworking.java` | `Ingress.current/receive` 以实际 wire、原生已安装 listener、Fabric addon 实例与会话所有权进入 `InboundAuthority.Scope`；`currentAddon` 用 `PlayAddonOwnership`，失效 scoped/active 不借别的 addon。退役按 `ConnectionScope.cleanup` 清理实际连接在 Fabric 静态栏位的记录。`joined` 在真实登录事件被拦截后调用 Fabric 原生 `onServerReady`。Mixin 的同步栏位/其普通未管理客户端默认路径以及 `PreservedFabricFork` 都是原生 ABI 适配，不是外置旧内核。 | 入口的 `joined` 和 `restore` 仍在历史适配类直接调用 Fabric 状态事件。应以真实原服及暖备双连接、同步/异步嵌套回调、关闭旧配置不清新配置、换代/断线后零误接、真实 NEB 流原地连续解码、原服重新拿回 addon 作为出口；不能只凭 `currentAddon` 枚举通过。 |
| `sandbox/SandboxManager.java` | `SessionLifecycle` 实际决定 begin/advance/drainReturn/timeout；`NativeDimensionPlan.Grant` 是来源维度一次性权限，`SessionPool` 管理实际活动/暖备；管理器只采集动画进度和原生 player/level 状态、执行 UI 效果及调用会话出入。 | 仍直接决定多人滑翔、自旋、创造悬停拒绝以及 `IndependentExperiment.busy`；保留规则（单人不受这些限制，远程 body 预测不能假装原服游戏逻辑）。`openTheSandbox/performReturn` 仍是历史协调入口；真机应证明动画途中来源变化、取消、故障、快开快退、原服换世界及重入时从旧 lease 撤权、不重新请求已无效来源。原生 UI 和反馈消息不必重写。 |
| `sandbox/SandboxServer.java` | `ExecutionBackend/BackendRun` 与 server thread/loader 管理本地原生执行进程，`NativeWorldHandle/NativeDimensionPlan` 明确来源与实际 registry/dimension key/type，`NativeRegistryPool/DisposableWorldStore` 按实际构建/路径/OS 租约清理；`SnapshotChunkGenerator` 投影已观测来源数据，不把未知真正原服内容标成已读。`MinecraftServer.spin`、`IntegratedServer.initServer`、`WorldLoader`、原版注册表/维度数据包和原版 tick 是执行 ABI，不是历史软件依赖。 | `takeIn/settle` 仍直接开原生视距；`initServer` 调 `opThePlayer/allowTheCommandsOfARunningServer`（本地专用，`opThePlayer` 目前读取全局当前原生 User），权限身份和实际 local hello 应改为同一已捕获约束后验证实际原生登录；不得混同原服离线 UUID 与客户端 User。可保留原生后台加载、视距、`saveAllChunks` 禁止写回的实际 native override，前提是冷启动/严格自定义维度/两实例租约/退休时任务/真实资源包和原存档哈希证明通过。 |
| `sandbox/SandboxSession.java` | 实际 source+local 登录/退出归属归 `SessionPool/NativeConnectionDriver`；世界、registry 来源与生命周期归 `NativeWorldHandle`；借用三原生 client slot 与返回 lease 归 `NativeDisplayDriver`；入站分类与分派归 `NativePacketDriver`，109 的全部出站分类/权限路由归 `NativeOutboundDriver`；`EntryHandoff/EntryOutbox/NativeWorkLane` 控制切换边界及异步 native side effects；`NativeSnapshotSection/WorldSnapshot` 实际按来源列拥有只读数据，`NativeEntityBook` 按来源 world/对象/id/UUID/type 和实际 host 身份控制注册/更新/关系/删除。`ReturnJournal/RollbackJournal` 是自主顺序回放与首次触碰账本；`LandingTicks/IntegratedInputs` 是单人原生命令/落地相位证据。 | `fromReal/fromSandbox/show` 尽管外部调度已独立，仍直接实现原服玩家覆盖、命令和进度、视图、原生 item/teleport/实体与镜像等历史 packet 分类后的行为；`beginTakeIn/takeOverNow` 仍编排实际冻结、原生抓取/线程 apply、native fence 与 refresh；`returnToRemote` 仍按原版恢复玩家姿态、屏幕、物品、时钟和原服回放。需要把可测试领域决策与原版类型操作明确分离、逐条正/负回归，不可因换了 dispatcher 就宣称这三个历史链全部替换。`BodyMotion` 预测的是留在外服的肉体而非本地原版物理；无法观察/验证的原服状态必须显式不可用。 |

109 独立出站链：实际 `Connection.send` mixin → `SandboxSession.toTheSandbox` 确定物理 source/借用状态和原版 Packet 类型 → `NativeOutboundDriver.decide` → 仅执行原生 wire/local 发送或明确缓冲/丢弃。旧全局跨线程 `realTraffic` 计数与 `acknowledgingReturnTeleport` 标记被删除。source callback 的许可为线程局部、exact source listener/connection、同步栈帧作用域；source listener 退役或换协议立即失效。只允许被明确标记的真正 source callback、返回传送 ack、取消后真实多人输入恢复；普通重入发送在返回中不许误写原服。EntryOutbox 先原子确定归属/取出批次再调用 native side effect，重入不夺权、不重复执行。原生登录/配置/真实 NEB 聚合外包没有虚构 decoder、重复重放或改写物理连接。例外：不拥有的原生连接按本来协议继续运行，这不是 sandbox fallback。

## 同一冻结源码、同一产物的最小完整退出证据

绿色须满足全部以下条件；不能跨候选凑数。明确源端未提供的数据（任意未知模组私有状态、完整外服随机态、无证据的世界生成语义）应拒绝或列明限制，不能用默认主世界/空物品/模拟数据伪装成功。当前未核对的在线账号、所有版本/组合，也不作为已证实范围。

1. 生产所有权追踪：`selftest/kernel/run.ps1` 中现有实际路由/账本/连接/实体/资源租约测试及新 `NativeOutboundDriverTest`。未归属 source 的 warm/retired、来源协议替换、物理 listener 换代、source callback 作用域在跨线程/异常/返回重入之后不能泄漏。检查旧全局出站标记和全局 wire listener 临时替换确实不存在，不依赖第三方旧库。
2. 本地隔离的真实游戏：冻结提交后运行 `selftest/kernel/acceptance-matrix.ps1 -JavaExe <reviewed-java21> -SourceCommit <frozen> -Scenarios smoke,sandbox,singleplayer,ui,sync,routeprotection,dimension,disconnect,export,litematica,heavy,soak -HeavyRepetitions 3 -SoakSeconds 600`。保持原版单人创造/生存各20、多人的20轮+尾部故障，三轮3800实体最大帧≤100ms，600秒实际保活及原服正常退出。必须看到新 `IngressNativeChecks` 的实际双 wire packet 身份路由和 `ReturnLeaseTest` 在 screen callback 重入返回时没有误发；重读实际原服实体、自定义来源维度的真实注册和数据包、原存档块/背包/命令未变。没有替换原生执行来伪造行为。
3. 在空闲性能窗口用 `./gradlew :1.21.11:nativeSnapshotProof -Poleland.selftest=dimension --offline` 对 native 441×24 columns 的单一临时源、真实 block palette 和 biome/key/NBT 复制检查取样并保留对照；不能用它代替实际 3800实体、原帧门槛。107 独立快照 + 108实体册须在同候选的真实 dimension fixtures 验明异源/越界/缺失/同 id 换实体、跨维度以及真实 host 身份关系不误删。
4. 完整 233/237 mods 冷源（包括 NEB）采用 `python selftest/kernel/compat_fullpacks.py --fixtures <reviewed-build/kernel106> --java21 <java21> --assets <reviewed-assets> --candidate <selftest-remapped-jar> --commit <frozen> --candidate-sha256 <sha256>`，固定输入/记录清洁新世界、无游戏旧缓存、原生 Servux 全答及能力/机器/地形、干净退出。真实 237 冷在先前 27 候选曾实际通过17/17（线程局部 decoder 修复）；这只是历史证据，新候选必须再跑。保留实际 Via776、Carpet/TIS/GCA 等支持范围及明确上游不兼容的历史记录；独立 Fabric 实际原生换代与双方交接按 `selftest/kernel/fabric-fork.ps1` 的已核隔离 fixture（构建属性 `oleland.selftest=fabricfork`）补独立证据。
5. 命令/权限和退出 trace 对照 source 和 local：本地仅允许原版服务端执行；明确远端功能触发保持原真实 source，普通本地命令、玩家操作、取消、`/stop`/进度显示不能落到原服；原版 clock、entity、chunk 与 registry 的恢复验证必须在实际 native owner/thread 上完成。历史剩余操作可以被证据证明只是适配，也可以被独立策略替换；不可把历史许可删除作为完成指标。

结论：109 替换了一个仍在生产路径中的大块旧出站决策和共享权限变量，不宣称全盘清洁重写。完整自主内核仍取决于上述历史业务决定的独立归属和同候选原生验收，未达到则标黄；保留原版/ Fabric 正常接口和 Simulatica MIT 历史来源是必要条件，不是阻碍。

110 原生宿主资格已改为捕获的客户端登录身份及实际对端连接，不按第一个进入的 UUID 授权；权限只给该宿主或原版本地明确授予的操作员。以上表中的宿主/权限遗留项已由[实现与验证边界](native-host-admission.md)取代，正式同候选实机判定独立记录。
