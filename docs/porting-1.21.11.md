# 1.21.11 移植核对记录

> 0.3.101 根链路：活动/暖机会话槽及升格/来源重试已由独立 `SessionPool` 唯一原子所有权帧取代；旧前缀递归清理由 `DisposableWorldStore` 真实OS租约与原版session.lock验证取代。15万次并发观察、第二实际JVM锁与原生20+21轮验证通过。原生世界、实体、包与注册表的剩余移植挂载仍需逐个替换；历史归属保持。见[完整验收记录](acceptance-0.3.100.md)。

> 0.3.93 迁移记录：原服延迟状态的域归属、覆盖/增量顺序及一次性消费由 Oleland `ReturnJournal` 管理；`RollbackJournal` 接管首次触碰快照、显式缺失、独有实体清理与故障隔离。`DeferredPackets` / `WorldUndo` 现在是原版数据包适配层，原版处理器仍被调用；会话、实体镜像、世界快照与 Fabric 兼容代码尚未全面替换。历史端口记录及第三方归属继续保留。见[内核迁移](kernel-1.21.11.md)。

这份记录对应里程碑 M0 的第 0 步：在动手之前，把要从 Simulatica（26.2）移植的每一个挂载点，逐个拿到 1.21.11 的字节码上确认是否存在、形状是否一致。

## 方法

- **核对对象**：本机缓存的 1.21.11 Mojang 命名 jar（`minecraft-merged-1.21.11-loom.mappings.1_21_11.layered+hash.2198-v2.jar`），用 `javap -p` 看签名，必要时用 `javap -c` 看方法体。Fabric API 部分核对的是 0.141.6+1.21.11 里的各个模块 jar。
- **参照对象**：Simulatica 的 `New Horizon` 分支（提交 `c708e76`），目录 `src/main/java/ml/pypals/simulatica/workshop/` 与 `mixin/workshop/`。Simulatica 的工程脚本不运行，只读源码。
- **标记含义**：
  - ✔ 存在，形状一致，可以按原样挂。
  - ✂ 存在，但名字或形状不同，需要调整。
  - ✖ 不存在，删除或另找挂载点。
- **局限**：这里核对的只是“签名存在”。行为是否正确，要靠各个里程碑里的自测来验证。

## 1. 影响最大的五条差异

1. **原版 lambda 不能按名字定位。** 26.2 的源码里 lambda 有语义名字（如 `lambda$clientInit$0`、`lambda$new$0`）。在 1.21.11 的命名 jar 里，原版的 lambda 方法都叫 `method_NNNNN`（例如 `PackConfirmScreen.method_55612`、`ServerPackManager.method_55555`）。因此凡是以 lambda 为目标的 mixin 都要改成挂外层的稳定方法或其中的调用点。Fabric API 自己的 lambda 保留了名字（如 `ClientNetworkingImpl.lambda$clientInit$0`），不受影响。
2. **没有 `LevelExtractor`。** 26.2 把“标记区块截面需要重绘”的方法从 `LevelRenderer` 挪到了 `LevelExtractor`。1.21.11 这些方法仍在 `LevelRenderer` 上，名字和参数一致。
3. **没有数据组件（data component）的注册表管线。** `DataComponentLookup`、`Holder.Reference.components / bindComponents / areComponentsBound`、`MappedRegistry.componentLookup` 都不存在。`SessionMetadata` 里与组件有关的逻辑整段去掉。
4. **`IntegratedServer` 与客户端的耦合点不同。** 1.21.11 没有任何接收 `LocalPlayer` 的方法，也没有 `handleConfigurationFinished` 里对 `Minecraft.getSingleplayerServer()` 的调用。对应的两处 mixin 删除，不需要替代。
5. **真实连接必须自己驱动。** 1.21.11 的 `Minecraft.tick()` 只对“正在建立的连接”（`pendingConnection`）调用 `Connection.tick()`；进入游戏后，tick 结束包走的是 `getConnection()`，也就是当前玩家所在的连接。沙盒期间它指向本地服务端，所以内核必须每 50 毫秒自己驱动一次真实连接，并代为发送 `ServerboundClientTickEndPacket`。Simulatica 的 `RemoteSession.tick()` 正是这么做的，可以照搬。

## 2. 内核主链路用到的 API

这些不属于 mixin，是内核代码直接调用的方法。

| 用途 | 1.21.11 上的 API | 状态 |
|---|---|---|
| 数据包处理入口 | `PacketProcessor$ListenerAndPacket.handle()`：先 `shouldHandleMessage(packet)`，再 `Packet.handle(listener)`。`PacketProcessor` 另有 `isSameThread`、`scheduleIfPossible`、`processQueuedPackets`、`close` | ✔ |
| 投递到主线程 | `PacketUtils.ensureRunningOnSameThread(Packet, PacketListener, ServerLevel 或 PacketProcessor)`，不在本线程时 `scheduleIfPossible` 并抛 `RunningOnDifferentThreadException` | ✔ |
| 客户端 tick 与保活 | `Minecraft.tick()`：未暂停时经 `getConnection().send` 发 `ServerboundClientTickEndPacket`；`getConnection()` 返回 `player.connection` | ✔ |
| 驱动连接 | `Connection.tick()`（`flushQueue`、`TickablePacketListener.tick()`、断开处理）；`ClientPacketListener.tick()` | ✔ |
| 判断连接类型 | `Connection.isMemoryConnection()`、`isConnected()`、`getPacketListener()` | ✔ |
| 内存通道登录 | `Connection.connectToLocalServer(SocketAddress)`；`ClientHandshakePacketListenerImpl(Connection, Minecraft, ServerData, Screen, boolean, Duration, Consumer, LevelLoadTracker, TransferState)`；`ConnectScreen.startConnecting(Screen, Minecraft, ServerAddress, ServerData, boolean, TransferState)` | ✔ |
| 启动本地服务端 | `MinecraftServer.spin(Function<Thread, S>)`；`IntegratedServer` 构造器共 7 个参数 `(Thread, Minecraft, LevelStorageAccess, PackRepository, WorldStem, Services, LevelLoadListener)` | ✔ |
| 读写临时存档 | `WorldLoader.load(InitConfig, WorldDataSupplier, ...)`；`WorldStem.dataPackResources() / registries() / worldData()`；`LevelStorageAccess.saveDataTag(RegistryAccess, WorldData[, CompoundTag])`、`close()` | ✔ |
| 世界设置 | `LevelSettings(String, GameType, boolean, Difficulty, boolean, GameRules, WorldDataConfiguration)`；`PrimaryLevelData(LevelSettings, WorldOptions, SpecialWorldProperty, Lifecycle)`；`PrimaryLevelData.setSpawn(LevelData$RespawnData)` | ✔ |
| 切换客户端状态 | `Minecraft.setLevel`、`clearClientLevel(Screen)`、`setCameraEntity`、`setScreenAndShow`、`disconnect(Screen, boolean)`、`disconnect(Screen, boolean, boolean)`、`destroy()`、`setScreen`、`setOverlay` | ✔ |
| 访问私有字段 | `Minecraft.singleplayerServer`、`pendingConnection`、`isLocalServer` 均可做 `@Accessor` | ✔ |
| 刷新渲染 | `LevelRenderer.allChanged()`、`setSectionDirty(III)`、`setSectionRangeDirty(IIIIII)`、`setBlocksDirty(IIIIII)`、`setSectionDirtyWithNeighbors(III)`、`setBlockDirty(BlockPos, BlockState, BlockState)`；`gameRenderer.resetData()` | ✔ |
| 后台世界的光照 | `LevelLightEngine.runLightUpdates()`。26.2 的 `ClientLevel.update()` 在 1.21.11 不存在 | 见第 5 节 |
| 聊天 | `ClientPacketListener.handlePlayerChat` 经 `minecraft.getChatListener()` 调 `ChatListener.handlePlayerChatMessage / handleChatMessageError` | ✔ |
| 沙盒内玩家 | `ServerPlayer.onUpdateAbilities()`、`setGameMode(GameType)` | ✔ |

## 3. Mixin 挂载点逐项对照

Simulatica 的 `mixin/workshop/` 共 57 个文件。“Oleland 的处理”一栏里写的里程碑是该 mixin 被移植的时间。

### 3.1 连接、数据包与客户端全局状态

| Simulatica mixin | 26.2 的目标 | 1.21.11 | Oleland 的处理 | 里程碑 |
|---|---|---|---|---|
| `WorkshopPacketMixin` | `PacketProcessor$ListenerAndPacket.handle` 里对 `Packet.handle` 的调用 | ✔ | 原样移植，这是数据包闸门的核心（`PacketMixin`） | M1 |
| `WorkshopPacketDecoderMixin` | `PacketDecoder.decode` | ✔ `decode(ChannelHandlerContext, ByteBuf, List)` | 原样 | M2 |
| `WorkshopPacketEncoderMixin` | `PacketEncoder.encode` | ✔ `encode(ChannelHandlerContext, Packet, ByteBuf)` | 原样 | M2 |
| `WorkshopConnectionMetadataMixin` | `Connection.channelRead0`、`channelInactive`、`handleDisconnection` | ✔ | 原样（`ConnectionStateMixin`），三个方法都给注册表标签划定范围；`handleDisconnection` 里另外发现沙盒连接自己断开 | M1 / M2 |
| `WorkshopConnectionMixin` | `Connection.setupInboundProtocol` | ✔ `setupInboundProtocol(ProtocolInfo, PacketListener)` | 原样（`ConnectionMixin`） | M1 |
| `WorkshopTaskMixin` | `BlockableEventLoop.execute`、`schedule` | ✔ `execute(Runnable)`、`schedule(R)` | 原样。注意 `schedule` 带泛型。没有转服，所以去掉了按“代数”判断任务归属的分支 | M1 |
| `WorkshopServerDisconnectMixin` | `ServerCommonPacketListenerImpl.onDisconnect` 里对 `MinecraftServer.halt` 的调用 | ✔ | 原样。防止本地服务端退出时连累真实会话 | M1 |
| `WorkshopCommonListenerMixin` | `ClientCommonPacketListenerImpl.onDisconnect`、`handleTransfer`，以及字段 `connection`、`serverCookies`、`seenPlayers`、`seenInsecureChatWarning`、`createDisconnectScreen` | ✔ 字段和方法都在。`createDisconnectScreen(DisconnectionDetails)` 在 1.21.11 是非抽象方法 | `@Shadow` 去掉 `abstract`。M1 的 `ClientCommonListenerMixin` 处理断开；转服在沙盒期间只记下，离开沙盒后执行，见第 7 节 | M1 / M2 |
| `WorkshopConfigurationDisconnectMixin` | `ClientConfigurationPacketListenerImpl.onDisconnect` | ✔ | 原样（`ClientConfigurationListenerMixin`） | M1 |
| `WorkshopLoginListenerMixin` | `ClientHandshakePacketListenerImpl.onDisconnect`，字段 `connection` | ✔ | 原样（`ClientLoginListenerMixin`），另外处理沙盒连接登录失败 | M1 |
| `WorkshopPlayListenerMixin` | `ClientPacketListener.handlePlayerChat` 里的两个 `ChatListener` 调用；`handleConfigurationStart` 里的 `flushQueue()`；`handleSystemChat`、`handleDisguisedChat`、`handleDeleteChat`；`handleRespawn` | ✔ 全部存在 | 原样 | M2 |
| `WorkshopConfigurationMetadataMixin` | `handleConfigurationFinished` 里对 `Minecraft.getSingleplayerServer()` 的调用 | ✖ 1.21.11 的这个方法里没有该调用 | 删除 | — |
| `WorkshopLoadingMixin` | `LevelLoadTracker$WaitingForPlayerChunk.isReady`，字段 `player`、`level`、`timeoutAfter` | ✔ 是一个 record，`isReady()` 为私有方法 | 原样 | M2 |
| `WorkshopMinecraftMixin` | `Minecraft.exitWorldAndClose` | ✂ 1.21.11 名为 `destroy()` | 改方法名 | M1 |
| 同上 | `Minecraft.setLevel`、`clearClientLevel`、`setCameraEntity`、`setScreenAndShow`、`disconnect(Screen, boolean, boolean)` | ✔ | 原样 | M1 |
| `WorkshopMinecraftAccessor` | `Minecraft.singleplayerServer`、`pendingConnection`、`isLocalServer` | ✔ | 原样 | M1 |
| `WorkshopResourceRecoveryMixin` | `Minecraft.abortResourcePackRecovery` | ✔ | 原样 | M2 |
| `WorkshopGuiMixin` | `Gui.setScreen` | ✖ 1.21.11 的 `Gui` 没有 `setScreen`、`screen()`、`setOverlay` | `Minecraft.setScreen` 并进了 `MinecraftMixin`（M1）；另外两个留到需要时 | M1 |
| `WorkshopIntegratedServerUiMixin` | `IntegratedServer.updatePermissionAndChatAbilities` | ✖ 1.21.11 的 `IntegratedServer` 不碰 `LocalPlayer` | 删除 | — |
| `WorkshopClientLevelMixin` | `ClientLevel` 的 `sendBlockUpdated`、`setBlocksDirty`、`setSectionDirtyWithNeighbors`、`setSectionRangeDirty`、`playSeededSound`、`playLocalSound`、`playPlayerSound`、`doAddParticle`、`createFireworks` | ✔ 全部都在（`doAddParticle` 是私有方法）。M0 的记录误写成没有 `setSectionRangeDirty`，M1 里已更正 | 原样（`ClientLevelMixin`），另加 `levelEvent`、`globalLevelEvent`、`destroyBlockProgress`、`addDestroyBlockEffect`。无感切换第 3a 步起，`setBlocksDirty`、`setSectionDirtyWithNeighbors`、`setSectionRangeDirty` 不再取消：真实世界的“重画”标记要走到 `LevelRenderer`，由 `LevelHandover` 记下来（见 8.1） | M1 |
| `WorkshopLevelExtractorMixin` | `LevelExtractor` 的 `setSectionDirty(IIIZ)`、`setSectionRangeDirty`、`setBlocksDirty`、`setSectionDirtyWithNeighbors`、`setBlockDirty(BlockPos, boolean)` | ✖ 没有 `LevelExtractor` | 改挂 `LevelRenderer`（`LevelRendererMixin`）。同名方法都在，其中 `setSectionDirty(IIIZ)` 和 `setBlockDirty(BlockPos, boolean)` 是私有的，按名字一并命中 | M1 |

### 3.2 注册表标签（`SessionMetadata`）

这一节和 3.3、3.4 两节各项在 M2 的实际结果见第 7 节，与下表不一致时以那里为准。

| Simulatica mixin | 26.2 的目标 | 1.21.11 | Oleland 的处理 | 里程碑 |
|---|---|---|---|---|
| `WorkshopMappedRegistryMixin` | 字段 `componentLookup`；`get(TagKey)`、`getTags`、`prepareTagReload`、`componentLookup` | ✔ 后三个方法存在；✖ `componentLookup` | 去掉组件相关的注入 | M2 |
| `WorkshopHolderMixin` | `Holder.Reference` 的 `components`、`bindComponents`、`areComponentsBound`、`boundTags`、`canSerializeIn` | ✔ `boundTags()`（私有）、`canSerializeIn(HolderOwner)`；✖ 其余三个 | 只保留标签相关的注入 | M2 |
| `WorkshopNamedHolderSetMixin` | `HolderSet.Named.contents`、`canSerializeIn` | ✔ | 原样 | M2 |
| `WorkshopRegistryDataCollectorMixin` | `RegistryDataCollector.collectGameRegistries` | ✔ `collectGameRegistries(ResourceProvider, RegistryAccess, boolean)` | 原样 | M2 |
| `WorkshopRegistryLayerMixin` | `ClientRegistryLayer.createRegistryAccess` 里对字段 `STATIC_ACCESS` 的读取 | ✔ | 原样 | M2 |
| `WorkshopRegistryHolderIdMapMixin` | `Registry$1.byId(I)`，字段 `this$0` | ✔ `byId(int)` 返回 `Holder`；外部引用字段叫 `field_40939` | `@Shadow` 改字段名 | M2 |

### 3.3 服务器资源包

| Simulatica mixin | 26.2 的目标 | 1.21.11 | Oleland 的处理 | 里程碑 |
|---|---|---|---|---|
| `WorkshopDownloadedPackAccessor` | `DownloadedPackSource.manager` | ✔ 另有 `minecraft`、`pendingReload` | 原样 | M2 |
| `WorkshopDownloadedPackMixin` | `startReload`、`onReloadSuccess`、`onRecoveryFailure`、`configureForLocalWorld`、`cleanupAfterDisconnect` | ✔ | 原样 | M2 |
| `WorkshopPackManagerAccessor` | `ServerPackManager.packs` | ✔ 包内可见的 final 字段 | 原样 | M2 |
| `WorkshopPackDataMixin` | `ServerPackManager$ServerPackData` 构造器，字段 `id` | ✔ 构造器 `(UUID, URL, HashCode)` | 原样 | M2 |
| `WorkshopPackReloadFeedbackMixin` | `ServerPackManager$1` 的 `val$packsToLoad`、`val$packsToUnload`、`onSuccess`、`onFailure` | ✔ 另有 `field_47637` | 原样（匿名类没有改名） | M2 |
| `WorkshopPackFeedbackMixin` | `onDownload`、`acceptPack`，以及 `lambda$cleanupRemovedPacks$0` 里的调用点 | ✔ `onDownload(Collection, BatchResult)`、`acceptPack`（私有）、`registerForUpdate`；✖ lambda 没有名字 | 挂 `cleanupRemovedPacks()` 内部的调用点，不挂 lambda | M2 |
| `WorkshopPackPromptMixin` | `PackConfirmScreen.lambda$new$0` 及其中的 `DownloadedPackSource.pushPack(UUID, URL, String)` | ✖ lambda 没有名字，实际是私有静态方法 `method_55612(Minecraft, Screen, boolean, List, ClientCommonPacketListenerImpl, boolean)` | 改在 `handleResourcePackPush` 被处理时记录“当前连接”，替代在 lambda 里包装 | M2 |

### 3.4 Fabric 网络（核对对象是 Fabric API 0.141.6+1.21.11）

| Simulatica mixin | 目标 | 1.21.11 | Oleland 的处理 | 里程碑 |
|---|---|---|---|---|
| `WorkshopFabricNetworkingMixin` | `ClientNetworkingImpl` 的静态字段 `currentPlayAddon`、`currentConfigurationAddon`；方法 `getClientConfigurationAddon`、`getLoginConnection`、`getClientPlayAddon`、`setClientConfigurationAddon`、`setClientPlayAddon`；`lambda$clientInit$0`、`lambda$clientInit$1` 里的字段写入 | ✔ 全部存在，Fabric API 的 lambda 保留了名字 | 原样 | M2 |
| `WorkshopFabricAddonAccessor` | `AbstractChanneledNetworkAddon.connection` | ✔ | 原样 | M2 |
| `WorkshopFabricContextMixin` | `ClientPlayNetworkAddon$ContextImpl` 的 `player()`、`responseSender()` | ✔ | 原样 | M2 |
| `WorkshopFabricScheduleMixin` | `ClientCommonNetworkAddon.schedule` 里对 `Minecraft.execute` 的调用 | ✔ `schedule(Runnable)` 为 protected | 原样 | M2 |

### 3.5 改动追踪、玩家与界面

| Simulatica mixin | 26.2 的目标 | 1.21.11 | Oleland 的处理 | 里程碑 |
|---|---|---|---|---|
| `WorkshopBlockTrackingMixin` | `LevelChunk.setBlockState` | ✔ `setBlockState(BlockPos, BlockState, int)` | 作参考。Oleland 的改动追踪在 M5 自己设计 | M5 |
| `WorkshopEntityTrackingMixin` | `ServerLevel.addFreshEntity`、`tickNonPassenger` | ✔ | 作参考 | M3 |
| `WorkshopEntitySectionAccessor` | `PersistentEntitySectionManager.sectionStorage` | ✔ | 作参考 | M3 |
| `WorkshopPlayerInputAccessor` | `LocalPlayer.lastSentInput`、`wasSprinting` | ✔ 都是私有字段 | 原样 | M3 |
| `WorkshopPlayerListMixin` | `PlayerList.placeNewPlayer`，字段 `server` | ✔ | 原样 | M3 |
| `WorkshopPauseScreenMixin` | `PauseScreen.init` | ✔ | 原样 | M7 |

### 3.6 不移植的部分

| Simulatica mixin | 目标 | 1.21.11 | 说明 |
|---|---|---|---|
| `WorkshopPlatformCommandMixin` | `Commands.performCommand`、`performPrefixedCommand` | ✔ | 草平台专用，Oleland 没有这个功能 |
| `WorkshopPlatformInteractionMixin` | `ServerPlayerGameMode.destroyBlock`、`useItemOn`、`useItem` | ✔ | 同上 |
| `WorkshopPlatformPistonMixin` | `PistonBaseBlock.moveBlocks` | ✔ 1.21.11 的类在 `net.minecraft.world.level.block.piston` 包 | 同上 |
| `WorkshopNaturalGrassMixin` | `SpreadingSnowyBlock.randomTick` | ✂ 1.21.11 的类叫 `SnowyDirtBlock`，且没有 `randomTick` 方法 | 同上 |
| `WorkshopEditedPlacementLifecycleMixin`、`WorkshopEditedPlacementRemovalMixin`、`WorkshopEditedSchematicReloadMixin`、`WorkshopPlacementAccessor`、`WorkshopPlacementLifecycleMixin`、`WorkshopPlacementManagerInvoker`、`WorkshopSchematicOverlayMixin`、`WorkshopSchematicRenderingMixin`、`WorkshopWorldLoadMixin`、`WorkshopDataManagerAccessor` | Litematica 的类 | 不适用 | Simulatica 用它们在进入工作间时压掉 Litematica 的渲染并取出投影。Oleland 的 Litematica 内容来源在 M6 另行实现 |

## 4. 快照与本地服务端会用到的 API

| 用途 | 1.21.11 上的 API | 状态 |
|---|---|---|
| 取客户端区块 | `ClientChunkCache.getChunk(int, int, ChunkStatus, boolean)`。没有 `getChunkNow` | ✔ |
| 取客户端实体 | `ClientLevel.entitiesForRendering()` | ✔ |
| 读方块与群系 | `LevelChunkSection.getStates()` 返回可写的 `PalettedContainer<BlockState>`；`getBiomes()` 返回 `PalettedContainerRO<Holder<Biome>>`；`PalettedContainerRO.copy()` | ✔ |
| 读方块实体 | `LevelChunk.getBlockEntities()`、`replaceWithPacketData(...)` | ✔ |
| 方块实体序列化 | `BlockEntity.saveWithFullMetadata(HolderLookup.Provider)`、`saveWithFullMetadata(ValueOutput)`、`saveWithId(ValueOutput)`、`loadWithComponents(ValueInput)`、`loadStatic(pos, state, CompoundTag, Provider)` | ✔ |
| 值输入输出 | `TagValueInput.create(ProblemReporter, Provider, CompoundTag)`、`TagValueOutput.createWithContext(...)`、`buildResult()`、`ProblemReporter$Collector` | ✔ |
| 实体序列化 | `EntityType.loadEntityRecursive(...)`，第三个参数是 `EntitySpawnReason`；`Entity.save(ValueOutput)`、`restoreFrom` | ✔ |
| 沙盒世界状态 | `ServerLevel.setWeatherParameters(int, int, boolean, boolean)`、`setDayTime(long)`、`tick(BooleanSupplier)`、`addFreshEntity`、`tryAddFreshEntityWithPassengers`、`setChunkForced`、`areEntitiesLoaded`、`getBlockTicks`、`getFluidTicks` | ✔ |
| 沙盒区块推进 | `ServerChunkCache.pollTask()`、`isPositionTicking(long)`、`tick(BooleanSupplier, boolean)` | ✔ |
| 快照取区块截面 | `LevelChunkSection.copy()`、`write(FriendlyByteBuf)`（依次写 `nonEmptyBlockCount`、方块、群系）、`read(FriendlyByteBuf)`、`recalcBlockCounts()`、`getNoiseBiome(int, int, int)`；构造器 `(PalettedContainer<BlockState>, PalettedContainer<Holder<Biome>>)` | ✔ |
| 沙盒侧建群系容器 | `PalettedContainerFactory.create(RegistryAccess)`、`createForBlockStates()`、`createForBiomes()`。1.21.11 的 `PalettedContainer` 没有 `copyFrom`，截面靠 `write`/`read` 搬运 | ✔ |
| 把快照放进世界 | `FlatLevelSource(FlatLevelGeneratorSettings)`，覆盖 `fillFromNoise(...)` 与 `spawnOriginalMobs(WorldGenRegion)`；`FlatLevelGeneratorSettings(Optional<HolderSet<StructureSet>>, Holder<Biome>, List<PlacedFeature>)`、`updateLayers()` | ✔ |
| 世界维度与出生点 | `WorldDimensions(Map<ResourceKey<LevelStem>, LevelStem>)`、`bake(Registry<LevelStem>)`、`Complete.dimensionsRegistryAccess()`；`PrimaryLevelData.setSpawn`、`setInitialized(true)`；`LevelData.RespawnData(GlobalPos, yaw, pitch)`，取维度用 `dimension()`，`pos()` 返回 `BlockPos` | ✔ |
| 游戏规则 | `GameRules(FeatureFlagSet)`、`rules.get(规则键)`、`rules.set(规则键, 值, null)`；`GameRules.RESPAWN_RADIUS`。1.21.11 没有 `SPAWN_CHUNK_RADIUS` 这条规则 | ✔ |
| 出生点由谁决定 | `createLevels()` 只在关卡数据 `isInitialized()` 为假时调用 `setInitialSpawn` 重新找出生点；之后 `PrepareSpawnTask.start()` 用主世界关卡数据里的 `RespawnData` 给没有存档的玩家定出生位置 | ✔ |
| 本地登录后的注册表 | `ClientRegistryLayer` 在 1.21.11 是只有 `STATIC`、`REMOTE` 两个值的枚举。内存连接不传注册表内容，客户端直接用内置的原版层；连接期间收到的标签会写进客户端全局注册表 | ✔ |

## 5. 1.21.11 上不存在、需要换做法的东西

| 26.2 上有的 | 1.21.11 | 换成 |
|---|---|---|
| `IntegratedServer.updatePermissionAndChatAbilities(LocalPlayer)` | ✖ | 不需要，删掉对应 mixin |
| `handleConfigurationFinished` 里的 `getSingleplayerServer()` 调用 | ✖ | 不需要，删掉对应 mixin |
| `DataComponentLookup`、`Holder.Reference.components / bindComponents / areComponentsBound`、`MappedRegistry.componentLookup` | ✖ | 组件相关逻辑去掉 |
| `LocalPlayer.refreshChatAbilities()` | ✖ | 不需要 |
| `LevelExtractor` | ✖ | `LevelRenderer` 上的同名方法 |
| `ClientLevel.update()` | ✖ | 后台世界不要调用 `ClientLevel.tick(BooleanSupplier)`，因为它会读前台正在用的 `gameRenderer` 和 `screen`。只需要推进光照时，直接调 `getLightEngine().runLightUpdates()` |
| `Gui.setScreen`、`Gui.screen()`、`Gui.setOverlay` | ✖ | `Minecraft.setScreen`、`Minecraft.screen`、`Minecraft.setOverlay` |
| `Minecraft.renderFrame`、`Minecraft.exitWorldAndClose` | ✖ | `runTick`、`destroy`。`runTick(boolean)` 是私有方法，用 `@Invoker` 调用；传 `false` 时这一帧只画画面：不处理数据包、不执行排队任务、不推进游戏时间。原版 `doWorldLoad` 的等待循环是 `runTick(false)` 之后紧接 `runAllTasks()`，自己写阻塞等待时必须照样推进数据包和任务，否则等待永远不会结束（见 `SandboxSession.waitFor`） |
| `IntegratedServer.onServerCrash` 的无害版本 | ✂ | 1.21.11 的实现是 `Minecraft.delayCrashRaw(report)`，会把客户端一起带崩，必须覆盖成只记日志 |
| `IntegratedServer.initServer()` | ✂ | 是 public 的，由服务端线程在 `runServer()` 开头调用，调用方不需要自己调 |
| `IntegratedServer.halt(boolean)` | ✂ | 它先往服务端线程排一个任务并等待。服务端线程已经退出时这个等待不会结束，`SandboxServer.halt` 在线程已退出时直接返回 |
| `ClientPacketListener.onDisconnect` | ✖ | 1.21.11 的 `ClientPacketListener` 没有覆盖 `onDisconnect`，只有基类 `ClientCommonPacketListenerImpl` 里有；不能在子类上注入 |
| 连接断开时监听器的反应 | ✂ | `ClientCommonPacketListenerImpl.onDisconnect` 直接调 `Minecraft.disconnect(screen, false)`，所以拦截点在 `Minecraft.disconnect`；`ClientHandshakePacketListenerImpl.onDisconnect` 则自己 `setScreen(DisconnectedScreen)`，要单独处理 |
| `LocalPlayer.sendSystemMessage(Component)` | ✖ | `Player.displayClientMessage(Component, boolean)` |
| 快捷键分类 | ✂ | 分类是 `KeyMapping.Category` 记录而不是字符串：`KeyMapping.Category.register(Identifier)`，翻译键是 `key.category.<命名空间>.<路径>` |
| 包名 | ✂ | `net.minecraft.world.Difficulty`、`net.minecraft.world.level.LevelSettings`、`net.minecraft.world.level.WorldDataConfiguration`、`net.minecraft.world.level.storage.LevelData`、`net.minecraft.ReportType`、`net.minecraft.util.Util` |
| MixinExtras 的 `Operation` | ✂ | 0.5 版里只有 `com.llamalad7.mixinextras.injector.wrapoperation.Operation`，`wrapmethod` 包里没有 |
| `HolderLookup.Provider.lookupOrThrow` | ✂ | 返回 `HolderGetter<T>` 而不是 `Registry<T>` |
| 抽象方法 `createDisconnectScreen` | ✖ | 1.21.11 是普通方法 |
| `IntegratedServer` 构造器里的 `Optional<GameRules>` 参数 | ✖ | 7 参数构造器 |
| `LevelDataAndDimensions` 的其它构造器 | ✖ | `(WorldData, WorldDimensions$Complete)` |
| `EntityType.loadEntityRecursive` 接收 `EntitySpawnRequest` 的重载 | ✖ | 直接传 `EntitySpawnReason` |
| `ClientPacketListener.sendUnsignedCommand` | ✖ | `sendCommand(String)` |
| `Registry$1` 的外部引用字段 `this$0` | ✖ | 字段名是 `field_40939` |
| 注册表绑标签的顺序 | ✂ | 26.2 是先 `bindTags` 再 `freeze`。1.21.11 相反：`freeze()` 时不能已有标签（报 "Tags already present before freezing"），`prepareTagReload` 要求已冻结。所以副本是“注册 → `freeze()` → `prepareTagReload(LoadResult).apply()`” |
| `MappedRegistry.bindTags(Map)` | ✖ | 用 `prepareTagReload(new TagLoader.LoadResult<>(key, tags)).apply()`，结果一样 |
| 聊天记录的恢复点 | ✂ | 不在配置监听器里。`ClientConfigurationPacketListenerImpl.handleConfigurationFinished` 把 `chatState` 装进 `CommonListenerCookie`，由 `ClientPacketListener` 的构造器调用 `ChatComponent.restoreState`。Oleland 挂在构造器上（`ClientChatMixin`）。这是 `selftest/audit-mixins.py` 查出来的 |
| `ChatComponent.storeState()` | ✂ | 只复制、不清空，所以沙盒期间不必拦它；要拦的是 `restoreState` 和 `handleResetChat` |
| `ClientboundTransferPacket` 的处理 | ✂ | 1.21.11 的 `handleTransfer` 自己断开当前连接（`disconnect`、`setReadOnly`、`handleDisconnection`）再 `ConnectScreen.startConnecting`，单人时抛异常。Oleland 不在后台跟随转服，只把包记下，回到真实世界后把这个包原样交给真实监听器的 `handleTransfer`；测试服需要 `accepts-transfers=true` |
| `Connection.send` | ✂ | 三个重载最终都走 `send(Packet, ChannelFutureListener, boolean)`，出站守卫挂在这一个上 |
| 触碰 HUD 的数据包处理 | ✂ | 1.21.11 上是：`handleSystemChat`、`handlePlayerChat`、`handleDisguisedChat`（经 `ChatListener`）；`handleDeleteChat`、标题与行动栏五个、`handleTabListCustomisation`、`handleBossUpdate`、`handleGameEvent`、`startWaitingForNewLevel`（直接调 `Minecraft.gui` 或 `ChatComponent`）。`Gui` 没有公开的标题访问器，字段是 `title`、`subtitle`、`overlayMessageString` |
| 数据包的元数据 | ✂ | 1.21.11 的数据包版本是 `[94, 1]`。自称比 81 新的数据包不能再写 `pack_format`，要写 `min_format` 和 `max_format`；测试服的数据包写 94 和 94 |
| `/setblock` 在未加载的位置 | ✂ | 1.21.11 回答 "That position is not loaded"。靠命令验证世界里的东西必须等玩家在线、附近区块已加载，和放标记方块是同一个时机 |
| 服务端 `/reload` 对在线玩家的影响 | ✂ | 1.21.11 的 `PlayerList.reloadResources` 广播一份新的标签（`ClientboundUpdateTagsPacket`），再给每人发配方和配方书；玩家不重新登录，世界也不重发。所以 `/reload` 之后真实世界、玩家、游戏模式都还是原来的对象，要跟上的只有标签：这个包在远程作用域里处理，`prepareTagReload` 被重定向到副本，退出沙盒时再从副本恢复 |
| 窗口失去焦点 | ✂ | `GameRenderer.render` 在窗口失焦半秒后调用 `pauseGame(false)`（`pauseOnLostFocus`，默认开），沙盒里也一样，游戏会被置为暂停。这是原版单人式的行为，Oleland 不拦；自测入口把这个选项关掉，免得结果取决于测试窗口有没有在前台 |
| 出生点的朝向 | ✂ | `PrimaryLevelData.setTagData` 存 `SpawnAngle` 时要求它在 ±180° 内，而玩家的 `getYRot()` 不归一，转几圈就超出去。沙盒的出生点取玩家的朝向之前先 `Mth.wrapDegrees`（俯仰角夹到 ±90°）。这是真人试用查出来的：自动化测试里玩家从不转视角 |
| 服务器判定悬空 | ✂ | 1.21.11 的 `ServerGamePacketListenerImpl` 每收到一个移动包就重算 `clientIsFloating`：这一拍竖直位移不小于 −0.03125、碰撞箱（各向外 0.0625、向下再伸 0.55）里全是空气，且不在豁免状态（旁观、允许飞行、飘浮、鞘翅、激流）里；连续 80 拍就踢（"Flying is not enabled on this server"）。玩家不再发包时标记原样保留，所以留在半空的本体会被踢。现在的做法：进入沙盒后由 `SandboxSession.BodyMotion` 逐拍模拟本体的下落/滑翔（只在客户端、只发给真实服务器，每拍一个 `ServerboundMovePlayerPacket.Pos`），落地停稳后回到每秒一次的 `sayTheBodyStillStands`；0.2.8 曾改成等落地再进入（`bodyMayStandStill`/`enterWanted`），0.2.9 已去掉；0.2.11 起滑翔/激流旋刺中直接拒绝进入（`isFallFlying`/`isAutoSpinAttack`） |

## 6. 尚未核对的事项

以下各项属于后面的里程碑，到时再核对并补进这份记录。

- 快照里目前只有方块、群系和客户端已知的方块实体。计划刻、其余世界状态和实体在 M3 另行处理；高度图和光照交给原版管线，不经过快照（M1 的做法）。
- 服务器资源包的七个 mixin（3.3 节）没有移植，见第 7 节；真有服务器在玩家进沙盒期间推资源包时再验证这种“回到真实世界再处理”的做法。
- 本体的死亡与重生（`handleRespawn`）只做了结构上的处理和一句提醒，没有自测覆盖：沙盒里不能用原版的死亡界面，自动测试里也没有让它出现的好办法。
- 单人路线里原 `IntegratedServer` 与客户端的暂停、局域网广播之间的耦合（M4）。
- 26.2 与 26.3 两个节点的差异（目前只有 1.21.11 节点是激活的）。

## 7. M2 的处理结果

M2 把 3.1 到 3.4 节里标着 M2 的各项做了一遍。下表是实际的结果，与前面各表“Oleland 的处理”一栏不一致时以这里为准。

| Simulatica mixin | Oleland | 做了什么 |
|---|---|---|
| `WorkshopPacketDecoderMixin`、`WorkshopPacketEncoderMixin` | `PacketDecoderMixin`、`PacketEncoderMixin` | 原样。读写真实服务器的数据包时，当前线程算作在为那条连接干活 |
| `WorkshopConnectionMetadataMixin` | `ConnectionStateMixin` | 原样，三个方法都包了作用域；`handleDisconnection` 里另外发现沙盒连接自己断开（M1 已有） |
| `WorkshopMappedRegistryMixin` | `MappedRegistryMixin` | 只留标签相关的 `get(TagKey)`、`getTags`、`prepareTagReload`，以及 `prepareTagReload` 返回时的镜像；组件相关的去掉 |
| `WorkshopHolderMixin` | `HolderReferenceMixin` | 只留 `boundTags`、`canSerializeIn` |
| `WorkshopNamedHolderSetMixin` | `NamedHolderSetMixin` | 参考实现的做法，另加一条：注册表每绑一次标签都会产生新的标签对象，旧对象的内容不再跟着变（真实服务器的在沙盒打开时被替换，沙盒的在退出后被替换）。还拿着旧对象的地方，比如进入沙盒前取到的 `#minecraft:dirt`，由 `contents()` 按注册表现在的内容回答。这是自测查出来的：没有这一条时，进入前取到的标签在沙盒里仍然带着服务器的钻石块 |
| `WorkshopRegistryLayerMixin` | `ClientRegistryLayerMixin` | 原样 |
| `WorkshopRegistryHolderIdMapMixin` | `RegistryIdMapMixin` | 原样，外部引用字段按 1.21.11 的名字 `field_40939` |
| `WorkshopRegistryDataCollectorMixin` | 无 | 它只刷新组件查找，1.21.11 没有组件 |
| `WorkshopPlayListenerMixin` | `ClientChatMixin` | 原样，另加标题、行动栏、Tab 列表、Boss 血条、`handleGameEvent` 里的消息、`startWaitingForNewLevel` 里保留聊天屏幕的调用，以及 `ClientPacketListener` 构造器里的 `restoreState` |
| `WorkshopCommonListenerMixin` 的转服 | `ClientCommonListenerMixin`、`RemoteSession.deferTransfer` | **不照搬。** 参考实现在后台连接新服务器；Oleland 在沙盒期间只把转服包记下，玩家离开沙盒后把包交给原版的 `handleTransfer`。代价是转服要等到玩家离开沙盒才发生；好处是不用在沙盒期间处理一次完整的登录、配置和资源包提示。自测的 `soak` 场景从沙盒里面把转服包交给真实监听器来试这条路 |
| `WorkshopFabricNetworkingMixin` | `FabricNetworkingMixin`、`FabricNetworking` | 基本原样，每条连接的 addon 存在 `FabricNetworking` 里。没有做 `getLoginConnection` 的重定向，因为没有后台登录 |
| `WorkshopFabricAddonAccessor`、`WorkshopFabricContextMixin`、`WorkshopFabricScheduleMixin` | 同名的 `Fabric*Mixin` | 原样。连接用 Oleland 自己的 `SandboxSession.ConnectionOwner` 取，不用 Fabric 的访问器 |
| `WorkshopLoadingMixin` | 无 | 暂不移植。真实会话重新登录后，加载是否完成由 `ClientPacketListener.hasClientLoaded()` 判断，它在 `handleLogin` 里就置位 |
| `WorkshopResourceRecoveryMixin` 与 3.3 节的七个资源包 mixin | 无 | 暂不移植。资源包的确认界面在远程作用域里被记下，回到真实世界后才显示；界面里持有真实监听器，回答仍然发往真实服务器。沙盒的世界用服务端的包仓库，不碰客户端的 `DownloadedPackSource` |

M2 另外新增的、参考里没有的东西：

- **出站守卫**（`ConnectionMixin`、`SandboxSession.leaksToRealServer`）。沙盒显示期间，在真实会话的作用域之外发往真实连接的包，如果不是协议自身的应答，就丢掉并计数。保活、ping、tick 结束这三种应答放行，也不计数：测试服每 15 秒发一次保活，算进去的话停留期间这个数不可能是 0。计数给自测用，要求是 0。
- **转服推迟**，见上表。
- **悬空的身体**（`SandboxSession.BodyMotion`，0.2.9）。人走之后，留在真实服务器上的身体由客户端逐拍模拟：下落（重力 0.08、空气阻力）或滑翔（`updateFallFlyingMovement` 的公式，无输入），只做按轴的方块碰撞（不做上台阶），每拍用 `ServerboundMovePlayerPacket.Pos` 报位置；落地后水平速度乘 0.546 滑停，停稳（`vx²+vz² < 4e-8`）后回到每秒一次的 `sayTheBodyStillStands`。旁观/允许飞行/飘浮/乘客/睡觉/水中/岩浆/梯子上不模拟。0.2.8 的等待落地（`enterWanted`、`bodyMayStandStill`）已删除 — 见第 5 节“服务器判定悬空”。**0.2.11：滑翔/激流旋刺（`isFallFlying`/`isAutoSpinAttack`）不再进入沙盒**——滑翔态进去再退出，真实服务器马上以 `multiplayer.disconnect.invalid_player_movement`（“收到了包含非法玩家移动的数据包”）踢人（0.2.10 实测 19:12:32）；`gliding`/`glideMovement` 的代码还留着但入口已堵。
- **`selftest/audit-mixins.py`**。把每个 mixin 的注入点对到字节码上，不启动游戏。

以上各项由自测的 `soak` 场景把关，做法见 `selftest/README.md`：停留期间服务器的聊天、标题、方块改动和 `/reload` 都不惊动沙盒；转服和被踢各在单独一次沙盒里试。

## 8. 无感切换：渲染、摄像机、登录与光照的内部结构

进入沙盒时看到的“加载过程”有四个来源：同步阻塞、“正在打开沙盒…”和原版的 `LevelLoadingScreen`、换世界后已编译的区块被整个丢弃、看到的东西没有带全。去掉它要用到下面这些内部结构，全部在 1.21.11 的字节码上用 `javap` 核对过（Mojang 命名）。

### 8.1 客户端的区块渲染

| 对象 | 核对到的内容 |
|---|---|
| `Minecraft.setLevel(level)` | 只改 `level` 字段并调 `updateLevelInEngines(level)`。后者依次是 `soundManager.stop()`、`setCameraEntity(null)`、`pendingConnection = null`、`levelRenderer.setLevel(level)`、`particleEngine.setLevel(level)`、`gameRenderer.setLevel(level)`、`updateTitle()` |
| `LevelRenderer.setLevel(level)` | `lastCameraSection* = MIN_VALUE`，改 `level` 字段。`level` 不为空时调 `allChanged()`；为空时把一切放掉：`entityRenderDispatcher.resetCamera()`、`viewArea.releaseAllBuffers()`、`viewArea = null`、`sectionRenderDispatcher.dispose()` 并置空、`sectionOcclusionGraph.waitAndReset(viewArea)`、`clearVisibleSections()`、`gameTestBlockHighlightRenderer.clear()` |
| `LevelRenderer.allChanged()` | `level.clearTintCaches()`；分发器为空就新建，否则 `sectionRenderDispatcher.setLevel(level)`；`cloudRenderer.markForRebuild()`；记下有效渲染距离；`viewArea.releaseAllBuffers()`；`sectionRenderDispatcher.clearCompileQueue()`；**新建 `ViewArea`**；`sectionOcclusionGraph.waitAndReset(viewArea)`；`clearVisibleSections()`；`viewArea.repositionCamera(...)` |
| `ViewArea` | `protected final` 的 `levelRenderer`、`level`、`sections`（`RenderSection[]`）。`createSections` 只能在客户端线程上调；`repositionCamera` 在所在的 section 节点变了之后调 `graph.invalidate()` |
| `RenderSection` | 网格在 `AtomicReference<SectionMesh> sectionMesh` 里。`reset()` 取消任务、把网格换成 `CompiledSectionMesh.UNCOMPILED` 并关掉旧的、标脏；`setSectionNode(long)` 先 `reset()` 再换节点 |
| `SectionRenderDispatcher` | `setLevel(level)` 只改字段。`isQueueEmpty()` 即 `compileQueue` 空且 `toUpload` 空；另有 `getCompileQueueSize()`、`getToUpload()`、`clearCompileQueue()`、`uploadAllPendingUploads()`、`dispose()` |
| 一次重编 | `RebuildTask.doTask` → `sectionCompiler.compile(...)` → `CompiledSectionMesh` → `section.upload` → `setSectionMesh`（`getAndSet`，旧网格进 `toClose`）。**新网格上传之前，画面上一直是旧网格**，所以后台刷新看不出来 |
| `CompiledSectionMesh` | 持有 `renderableBlockEntities`，是**编译时那个世界**里的方块实体对象 |
| 脏标记 | `LevelRenderer.setSectionDirty` → `viewArea.setDirty`；`setSectionDirtyWithNeighbors` → `setSectionRangeDirty`；`onChunkReadyToRender` → `sectionOcclusionGraph.onChunkReadyToRender`；`addRecentlyCompiledSection` → `schedulePropagationFrom` |
| `SectionOcclusionGraph` | `invalidate()` 置 `needsFullUpdate`；`waitAndReset(viewArea)` 先等当前的全量更新跑完，再换 `viewArea` |

结论：已编译的网格由 `ViewArea.sections` 里的各个 `RenderSection` 持有，`allChanged()` 重建 `ViewArea` 并把旧的 section 全部 `reset()`，这就是“换世界后头几帧是空的”的来源。两个内容相同的世界之间切换时，可以拦下 `allChanged()`，留下 `viewArea`、分发器和各个网格，只改三个 `level` 引用（`LevelRenderer.level`、`SectionRenderDispatcher.level`、`ViewArea.level`），再让遮裁图失效。带可渲染方块实体的 section 要重编，因为它记着旧世界的方块实体。Oleland 的做法在 `sandbox/LevelHandover`。

做第 2 步时另外核对的几条：

- **只有脏的 section 才会被重编。** 编译由私有的 `LevelRenderer.compileSections(Camera)` 安排：它遍历可见的和附近可见的 section，对 `isDirty()` 的调 `rebuildSectionSync`（近处）或 `rebuildSectionAsync`（远处）。`SectionOcclusionGraph.onChunkReadyToRender` 只管可见性传播，不安排编译。所以留下来的网格不会因为区块到达而被整屏重编。
- **脏标记只有一个汇集点。** `setSectionDirty(III)`、`setSectionRangeDirty`、`setBlocksDirty`、`setSectionDirtyWithNeighbors`、`setBlockDirty` 最终都进私有的 `setSectionDirty(IIIZ)V`，再到 `ViewArea.setDirty`。`ClientChunkCache.onLightUpdate` 也走这里。`destroyBlockProgress` 是另一条路（挖掘裂纹），要单独拦。
- **客户端每拍只处理一部分排队的光照更新。** `ClientLevel.pollLightUpdates()` 每次最多处理 `max(10, 队列长度 / 10)` 个（队列不短于 1000 时全部处理）。区块带来的 `method_51769` 就排在这条队里，它调 `enableChunkLight` 给整列 section 打脏标记。承接网格之后画面揭开得早，这些晚到的标记会被当成沙盒里的改动。Oleland 在揭开之前用 `pollLightUpdates()` 加 `LevelLightEngine.runLightUpdates()` 一次把它们做完（`hasLightWork()` 判断是否还有活）。
- **本地服务端每拍同步客户端的选项。** `IntegratedServer.tickServer` 在 `super.tickServer` 之后读 `minecraft.options.renderDistance().get()` 和 `simulationDistance().get()`，与 `PlayerList` 的视距、模拟距离不同就调 `setViewDistance`、`setSimulationDistance`（后者会广播包并更新各维度的 `ServerChunkCache`）。`PlayerList` 的两个字段只在 setter 里赋值；`IntegratedServer.initServer` 不设它们。
- **客户端的有效视距一变，渲染器就清空重来。** `LevelRenderer.cullTerrain` 比较 `lastViewDistance` 与 `options.getEffectiveRenderDistance()`，不同就 `allChanged()`。有效视距是 `min(客户端选项, options里的serverRenderDistance)`，后者由 `ClientPacketListener.handleLogin` 用登录包的 `chunkRadius()` 设置。所以沙盒服务端必须声明与真实服务器相同的距离。模拟距离存在监听器的私有字段 `serverSimulationDistance` 里。

做第 3a 步（退出不卡）时另外核对的几条：

- **可见性图是增量的，全量更新在后台线程上做。** `SectionOcclusionGraph.update(smartCull, camera, frustum, output, …)` 在 `needsFullUpdate` 为真、而且没有进行中的任务时调 `scheduleFullUpdate`（`CompletableFuture.runAsync` 到 `Util.backgroundExecutor()`），然后每帧调 `runPartialUpdate`：从 `sectionsToPropagateFrom` 队列取出传播的来源，在当前的 `GraphState` 上做一遍遍历。全量任务跑完时发布新的 `GraphState` 并置 `needsFrustumUpdate`。`LevelRenderer.cullTerrain` 在摄像机的位置进了另一个方块时调 `invalidate()`（拿 `floor` 之后的坐标和 `prevCamX/Y/Z` 比），所以摄像机挪动之后的一两帧里，可见列表是不完整的。
- **区块到达会让图从它的邻居扩散。** `LevelRenderer.onChunkReadyToRender(pos)` 只调 `sectionOcclusionGraph.onChunkReadyToRender(pos)`，后者是 `addNeighbors(…, pos)`（下一个和当前的图事件各一份）。沙盒的区块到达时，这会把摄像机其实看不见的 section 也带进可见列表，于是它们被第一次编译：49 次进入里量到一次，揭开画面时 9 个刚编完、9 个还在编。两个世界的网格一样，所以换世界期间 Oleland 拦掉这个调用，也不让图更新（见下面“可见列表只剩一个”那一条）。
- **`compileSections` 的顺序。** 对可见、`isDirty()` 且 `hasAllNeighbors()` 的 section：近处的同步重编，然后 `uploadAllPendingUploads()`，然后远处的异步重编。所以一帧画完之后，“编译队列空、上传队列空、可见的 section 都有网格”就说明这一帧是完整的。Oleland 以此为准放开画面（`FrameHold`），不再数拍数。
- **空 section 和没编过的 section 不是一回事。** 空的编译出来是 `CompiledSectionMesh.EMPTY`；`UNCOMPILED` 只在没编过或 `reset()` 之后出现。
- **脏标记和清网格的调用方**（解析 class 文件常量池得到的完整清单）。调 `LevelRenderer` 的标记方法的有 `ClientChunkCache`、`ClientLevel`（`setSectionDirtyWithNeighbors`、`setBlockDirty`、`destroyBlockProgress`）、`ClientPacketListener`（`onChunkReadyToRender`、`setSectionDirty(III)`）和 `LevelRenderer` 自己。能清掉网格的只有 `ViewArea.allChanged()` 和 `repositionCamera`（经 `setSectionNode` 到 `reset()`），而调 `repositionCamera` 的只有 `LevelRenderer`（`allChanged`，以及 `cullTerrain` 里摄像机所在 section 变了的时候）。`repositionCamera` 只动节点变了的 section。

第 3a 步做回归时查出三个问题，为此另外核对的几条（2026-12-12）：

- **可见列表就是画出来的东西。** `LevelRenderer.visibleSections` 是 `prepareChunkRenders` 遍历的列表，F3 里的 `countRenderedSections()` 数的是其中网格 `hasRenderableLayers()` 的。列表由 `applyFrustum(frustum)` 填：先 `clearVisibleSections()`，再 `sectionOcclusionGraph.addSectionsInFrustum(frustum, visibleSections, nearbyVisibleSections)`，后者遍历当前 `GraphState` 的八叉树（`GraphStorage.sectionTree`），把视锥里的叶子放进去。`setupRender` 只在 `consumeFrustumUpdate()` 为真（全量任务刚跑完）或者摄像机转动了的时候调它。所以全量任务在一帧中途跑完时，这一帧画的还是旧列表，新列表要到下一帧才生效，脏的 section 也到那时才排进编译队列。
- **新世界还没有区块时算可见性，只剩一个 section。** 沙盒的世界一换上来，摄像机在登录时放下的位置和画面里的不一样，`cullTerrain` 就让图失效，全量更新在一个还没有区块的世界上跑，结果实测是可见列表从 65 个变成 1 个。之后 `onChunkReadyToRender` 被拦掉，没有任何东西把 section 带回来，整个沙盒期间屏幕上只有脚下那一段（自测 `picture-drawn-in-sandbox` 在没修的代码上就是这样失败的）。网格留住了不等于画出来了。现在换世界期间 Oleland 把 `SectionOcclusionGraph.update` 整个拦掉（`SectionOcclusionGraphMixin`），揭开时把 `needsFullUpdate` 清掉，并把 `prevCamX/Y/Z` 放回进入前的值：画面里的摄像机和算可见性时的摄像机是同一个。
- **在沙盒里重新算可见性，快照之外的画面还在。** `RenderSection.doesChunkExistAt(node)` 问的是分发器当前的世界里有没有这个区块（`getChunk(x, z, FULL, false)`）以及这一列的光开没开，不看网格。沙盒的客户端从沙盒服务端收到的是视距内其余地方的空区块，所以对图来说那些段存在，遍历时穿过它们带过来的网格。实测在沙盒里转过 180°、再挪一格：快照之外的 514 个段在离开时全部还是进入时的网格，转身后的视野里有 19 个远处的段照常画着。进入前没画过的远处地段这时才第一次编译，编出来是空的（同一处实测，视野里 1 段）。我先前按字节码推断“挪一下远处就不画了”，实测不成立，以实测为准。
- **方块改动到不了承接层。** M1 的 `ClientLevelMixin` 在远程作用域里直接取消 `setBlocksDirty`、`setSectionDirtyWithNeighbors`、`setSectionRangeDirty`，标记根本进不了渲染器，`changedInBackground` 里一条方块改动也记不上（加跟踪看，沙盒期间 `bg` 一直是 false）。之前那项“退出后钻石那一段重画了”的检查能过，是别的路径碰巧把那一段标脏了。光照走 `ClientChunkCache.onLightUpdate`，不经过 `ClientLevel`。现在这三个方法放行，由 `LevelHandover.sectionChanged` 决定画不画。
- **一个方块改动标记的是周围 3×3×3 个方块所在的 section。** `Level.setBlock` 在区块收下方块之后一定调 `setBlocksDirty(pos, old, new)`；`ClientLevel.setBlocksDirty` 就是 `levelRenderer.setBlockDirty(pos, old, new)`（`ClientLevel.levelRenderer` 是它自己的字段，指向同一个渲染器）；后者在 `requiresRender(old, new)` 为真时调私有的 `setBlockDirty(pos, true)`，按 `pos` 周围三个坐标各加减一循环。退出后重画的段数里要给它留余量。
- **取消一个编译任务会把 section 标脏。** `CompileTask.cancel()` 在 `isCancelled` 从假变成真的那一次调 `section.setDirty(true)`；`createCompileTask` 一上来就 `cancelTasks()`。
- **真实世界的光照在沙盒期间不应用。** `LevelRenderer.renderLevel` 每帧只对渲染器当前的 `level` 做 `pollLightUpdates()` 和 `runLightUpdates()`。真实世界积压的光照要到换回去之后才一帧一帧地应用，标记落在画面放行之后：实测退出后多重画了 10 段。现在 `LevelHandover.adopt` 在换回真实世界时先把它们一次做完（`SandboxSession.lightApplied`），退出后重画的只有钻石和金块所在的 2 段。
- **跳起来进入时，画面在半空。** `bodyMayStandStill` 在落地那一拍的末尾放行，而画面是那一拍开头记下的摄像机，也就是上一帧插值到一半的位置，离地还有 0.18 格。沙盒玩家被放在画面里的位置，揭开后自然落完。自测读“第一帧的摄像机”要读画面放行那一帧的（`FrameHold.revealedEye()`）：两拍之后再去读，读到的已经低了 0.07。定住期间 `stayWithThePicture()` 在每拍末尾把玩家放回画面的位置，放行即使被编译拖后，第一帧也还是画面里的位置。

### 8.2 摄像机与上屏

| 对象 | 核对到的内容 |
|---|---|
| `Window.updateDisplay` | `Minecraft.runTick` 里只有一处调用，是唯一的上屏点 |
| `GameRenderer.render(DeltaTracker, boolean)` | **无条件**先调 `updateCamera(DeltaTracker)`，`Camera.setup` 在这里；之后才按参数、`level` 是否为空等条件决定画不画世界。所以**不画世界的过渡帧也会移动摄像机** |
| `Minecraft.runTick(boolean)` | 参数即 `renderLevel`：为真才处理数据包；拍数由 `advanceTime(now, renderLevel)` 给出，为假时直接得 0 拍，不画世界的帧里没有游戏拍 |
| `Camera.setup(Level, Entity, boolean, boolean, float)` | 位置是实体新旧坐标的插值加上 `eyeHeight` 的插值；朝向取 `entity.getViewYRot(pt)`、`getViewXRot(pt)`。`reset()` 不动位置和朝向，只清 `level`、`entity` 和 `initialized`。`eyeHeight`、`eyeHeightOld` 是私有字段 |
| `LocalPlayer.getViewYRot(pt)` | 不插值，就是 `getYRot()`；`getViewXRot(pt)` 就是 `getXRot()` |
| `Minecraft.tick()` | 无条件调 `handleKeybinds()`，而后者解引用 `player`：没有玩家时会抛空指针 |
| `MouseHandler.handleAccumulatedMovement()` | 在 `runTick` 里、渲染之前调用 |
| `ItemInHandRenderer.tick()` | 把 `mc.player.getMainHandItem()` 和自己存的上一帧物品按**引用**比较，不是同一个对象就播放“放下再抬起”的动画。换玩家对象或换物品栈时都会触发，第 4 步带背包进沙盒时要处理 |

`updateCamera` 这一条是自测查出来的：`open()` 阻塞启动服务端期间跑了几个不画世界的过渡帧，摄像机在其中跟着还在下落的真实玩家继续移动，事后再去读摄像机，读到的是从未上屏的位置。所以 `ViewPose` 必须在定帧开始的那一刻取，不能事后补取；自测也是在每一拍的**开头**读摄像机，那时没有定帧，读到的就是上一帧上屏的画面。

### 8.3 登录与加载界面

- `ClientPacketListener.handleLogin`：新建 `MultiPlayerGameMode` 和 `ClientLevel`，`mc.setLevel(level)`，**仅当 `mc.player == null`** 时新建 `LocalPlayer`（`resetPos()` 把他放在出生点），`level.addEntity(player)`，`startWaitingForNewLevel(player, level, LevelLoadingScreen.Reason.OTHER)`，`gameMode.setLocalMode`，`options.setServerRenderDistance(chunkRadius)`。
- `startWaitingForNewLevel`（私有）：`levelLoadTracker.startClientLoad(...)`；屏幕已经是 `LevelLoadingScreen` 就只更新，否则保留聊天屏幕并 `mc.setScreenAndShow(new LevelLoadingScreen(tracker, reason))`。这是登录路径上加载界面的唯一来源，`ReceivingLevelScreen` 不参与。
- `ClientConfigurationPacketListenerImpl.handleConfigurationFinished` 建好 `ClientPacketListener` 之后不摆任何界面。
- `handleMovePlayer`：把包应用到 `mc.player`，然后回 `ServerboundAcceptTeleportationPacket` 和 `ServerboundMovePlayerPacket.PosRot`。
- `Minecraft.setScreen(null)` 会 `grabMouse()` 并恢复按键的开关状态；`setScreen(screen)` 会 `releaseMouse()`、`KeyMapping.releaseAll()`；`setScreenAndShow` 是 `setScreen` 加一次不画世界的 `runTick(false)`。
- **窗口标题**：`updateTitle()` 即 `window.setTitle(createTitle())`，而 `updateLevelInEngines` 每次换世界都调它。`createTitle()`（私有）在 `getConnection()` 不为空且连接着时加上连接方式：`singleplayerServer` 不为空且没有对局域网开放就是 `title.singleplayer`，否则是 `title.multiplayer.*`。`getConnection()` 就是 `player.connection`。所以沙盒一换上来，窗口立刻写上“单人游戏”，中间没有玩家的那一会儿干脆没有连接方式，这些都发生在定帧期间也看得见。Oleland 在 `createTitle` 里把 `getConnection()` 换成真实会话的监听器、把 `singleplayerServer` 读成空（`MinecraftMixin`）。
- `GameRenderer.resetData()`：`screenEffectRenderer.resetItemActivation()`、`mapTextureManager.resetData()`、`mainCamera.reset()`、`hasWorldScreenshot = false`。`GameRenderer.setLevel(level)` 只按维度更新光照贴图的类型。

### 8.4 客户端的区块与光照

- `ClientChunkCache.replaceWithPacketData(x, z, buf, heightmaps, consumer)`：范围检查 → 新建或复用 `LevelChunk` → `chunk.replaceWithPacketData` → `storage.replace`（或刷新已有区块的空区段）→ `level.onChunkLoaded(pos)`。全程不标脏，也不碰渲染器，可以直接拿来把快照区块装进新的客户端世界。
- `ClientPacketListener.handleLevelChunkWithLight`：先 `updateLevelChunk(x, z, data)`，再 `level.queueLightUpdate(...)`；轮到它时 `applyLightData`、`enableChunkLight`、`levelRenderer.onChunkReadyToRender(pos)`。
- `applyLightData(x, z, data, flag)`：对天空光和方块光各调一次 `readSectionList`，然后 `lightEngine.setLightEnabled(pos, true)`。`readSectionList`：掩码里有的每一层调 `lightEngine.queueSectionData(layer, SectionPos, DataLayer)`；`flag` 为真时另调 `level.setSectionDirtyWithNeighbors`。
- `enableChunkLight`：每个区段调 `lightEngine.updateSectionStatus(sectionPos, section.hasOnlyAir())`，然后 `level.setSectionRangeDirty(...)`。
- `ClientboundLightUpdatePacketData(ChunkPos, LevelLightEngine, BitSet, BitSet)`：两个掩码传 `null` 即全部区段；数据取自 `engine.getLayerListener(layer).getDataLayerData(SectionPos)`，客户端的光照引擎也能用。也就是说，可以用公开接口从真实世界的客户端光照引擎造出等价的光照数据，再灌进沙盒的引擎。
- `ClientLevel` 另有 `queueLightUpdate`、`pollLightUpdates`、`onChunkLoaded`、`clearTintCaches`、`getWorldBorder`。

### 8.5 服务端

- `IntegratedServer` 没有覆盖视距。视距和模拟距离在 `PlayerList` 上：`getViewDistance()`、`getSimulationDistance()`、`setViewDistance(int)`、`setSimulationDistance(int)`。`IntegratedServer.tickServer` 每拍读客户端选项里的渲染距离和模拟距离（`OptionInstance.get()`），和 `PlayerList` 上的不同就设置过去，所以沙盒服务端现在报的是客户端选项里的值。Oleland 让它报真实服务器的：`IntegratedServerMixin` 把那两次 `get()` 换成 `SandboxServer.viewDistance()` 和 `simulationDistance()`，数值取自 `Options.serverRenderDistance` 和 `ClientPacketListener.serverSimulationDistance`（都是私有字段，由 `handleLogin` 从登录包写入），拿不到时退回客户端选项。
- `net.minecraft.server.network.PlayerChunkSender`：`markChunkPendingToSend(LevelChunk)` 是区块入队的地方；另有 `pendingChunks`、`memoryConnection`、`desiredChunksPerTick`、`batchQuota`、`unacknowledgedBatches`，以及 `dropChunk`、`sendNextChunks(ServerPlayer)`、`sendChunk`、`collectChunksToSend(ChunkMap, ChunkPos)`、`onChunkBatchReceivedByClient(float)`、`isPending(long)`。`sendNextChunks` 每拍调一次：未确认的批次到了上限就什么都不发；否则配额加上 `desiredChunksPerTick`（下限 1）。`collectChunksToSend` 在内存连接上（`memoryConnection` 为真）或者配额够用时，把待发的区块按远近**全部**一次发完；否则只发最近的 `floor(配额)` 个。所以登录沙盒的那一拍之后，服务端已经加载好的区块一两拍内就都到了。
- `PrepareSpawnTask`：`start(Consumer<Packet<?>>)`、`tick()`、`spawnPlayer(Connection, CommonListenerCookie)`、`PREPARE_CHUNK_RADIUS`（值为 3），私有的 `method_72293(ServerLevel, RespawnData)` 调 `findRespawnPositionAndUseSpawnBlock`，是把玩家精确放到指定位置的挂载点。`Preparing.tick` 等出生位置的 future 完成，然后用 `addTicketAndLoadWithRadius(TicketType, ChunkPos, 3, …)` 把出生点周围半径 3 的区块加载到可发送。`PlayerList.placeNewPlayer` 随后依次发登录包、难度、能力、手持格、配方、权限等级、统计、配方书、计分板，再 `teleport(x, y, z, yaw, pitch)`：登录包和定位包挨得很近。
- `MinecraftServer`：`halt(boolean)`、`stopServer()`、`saveAllChunks`、`isReady`、`pollTask`。`IntegratedServer`：`isPaused`、`processPacketsAndTick`、`tickPaused`、`stopServer`、`halt(boolean)`、`saveEverything(boolean, boolean, boolean)`。
- **停服务端时做了什么。** `MinecraftServer.halt(wait)` 置 `running = false`，`wait` 为真就 `join` 服务端线程。线程在 `runServer` 的收尾里调 `stopServer()`，依次是：关包处理器 → `getConnection().stop()` → `playerList.saveAll()`、`removeAll()` → 每个维度 `deactivateTicketsOnClosing()`，然后只要 `chunkSource.tick(() -> true)` 还有活就 `waitUntilNextTick()` 再试 → `saveAllChunks(false, true, true)` → 每个维度 `level.close()` → `resources.close()`（私有字段）→ `storageSource.close()`。`IntegratedServer.stopServer` 只多一个 `lanServerPinger.interrupt()`。耗时的是存盘和那段一拍一拍的等待。
- **崩溃路径不经过 `destroy()`。** `Minecraft.run` 捕获异常后走 `emergencySaveAndCrash` → `fillReport` → `emergencySave` → `crash`（保存报告、`soundManager.emergencyShutdown()`、`System.exit`）。挂在 `destroy` 上的清理（`MinecraftMixin.oleland$closing` → `SandboxSession.shutdown()`）在游戏崩溃时不执行，沙盒的临时世界目录会留下来。

做第 3a 步（退出不卡）时另外核对的几条：

- **“停了”有两种。** `isStopped()` 读 `stopped` 字段，服务端线程在离开主循环之后、调 `stopServer()` 之前就把它置真；`isShutdown()` 是 `!serverThread.isAlive()`，线程整个结束才算。所以退出时只等 `isStopped()`（最多一拍），就可以把真实服务器的标签换回去，让服务端在后台继续收尾；目录要等 `isShutdown()` 才能删。
- **`IntegratedServer.halt(wait)` 会先在服务端线程上跑一个任务。** 它依次是 `executeBlocking(移除不是房主的玩家)`、`MinecraftServer.halt(wait)`（置 `running = false`，`wait` 为真就 `join` 线程）、中断 `lanPinger`。线程离开主循环之后不再取任务，这时的 `executeBlocking` 会永远等下去。沙盒里没有别的玩家，Oleland 的 `SandboxServer.halt` 直接置 `running` 再 `join`。
- **关一个维度会存盘。** `ServerChunkCache.close()` 是 `save(true)`，再关 `dataStorage`、`lightEngine`（1.21.11 里 `ThreadedLevelLightEngine.close()` 是空操作）和 `chunkMap`。`save(flush)` 是 `runDistanceManagerUpdates()` 加 `ChunkMap.saveAllChunks(flush)`。`saveAllChunks(Z)V` 是 protected：`flush` 为真时反复地存、卸载、`synchronize(true).join()`，直到没有没存的区块。Oleland 用 `ChunkMapMixin` 让它在沙盒服务端上什么都不做，`SandboxServer.stopServer()` 则不再走那段一拍一拍的排空循环。
- **关资源管理器不需要访问私有字段。** `MinecraftServer.resources` 是私有的，类型 `ReloadableResources` 是包私有的 record，但它的 `close()` 只是 `resourceManager.close()`。所以 `((CloseableResourceManager) server.getResourceManager()).close()` 是等价的，`CloseableResourceManager` 是公开接口，`close()` 不抛受检异常。
- **出生区块的准备。** `PrepareSpawnTask$Preparing.tick()` 先等出生位置的 future，第一次调用时 `chunkLoadCounter.track(level, () -> method_72300(pos))`，之后等 `chunkLoadFuture` 完成。`method_72300` 调 `addTicketAndLoadWithRadius(PLAYER_SPAWN, pos, 3)`，它依次是 `addTicketWithRadius`、`runDistanceManagerUpdates()`、`chunkMap.getChunkRangeFuture(holder, radius, fn)`；半径为 0 时只等出生的那一个区块。半径 3 是写死的常量，要改只能包住这个调用（`PrepareSpawnTaskMixin`）。`TicketType` 在 1.21.11 里不是泛型。
- **准备出生区块有一个约 0.4 秒的固定成本，和半径关系不大。** 实测半径 3（加载 48 个区块）要 0.4 到 0.8 秒，半径 1（加载 8 个）要 0.46 秒；其余区块在放下玩家之后约 0.2 秒内到齐。所以缩小半径对进入的时间几乎没有影响（1100 毫秒对 1147 毫秒）。每次进入约 1 秒的定住里，大头是加载世界数据、启动服务端（约 0.3 秒）和登录（约 0.45 秒），这两样只有让沙盒服务端常驻才能省掉。

### 8.6 还没有核对的

传送之后 `ChunkMap` 发区块中心包的行为。`ServerGamePacketListenerImpl.handleMovePlayer` 已经核对过：里面没有“区块没加载就拒绝移动”的规则，只有“移动过快”的检查（阈值是 300 和 100）。

### 8.7 实测：快照之外的地形在沙盒里是定格的

2026-12-12 的 sandbox 自测里量到的：快照（9×9）之外已编译的区块段有 503 到 510 个，进入沙盒、快照的区块到齐、直到离开，它们全部还是进入时的网格对象，没有一个被重画（`far-picture-kept`）。这片地方沙盒的生成器给出的是空的区块；内存连接上区块不分批（见 8.5 的 `PlayerChunkSender`），按推断它们在画面揭开之前就到了，带来的“重画”标记被 `LevelHandover` 在 `arriving` 期间放掉。所以远处屏幕上是进入那一刻的画；真实世界在那里的改动记在 `changedInBackground` 里，退出时才画（第 3a 步之前这条记录实际上是空的，见 8.1）。

## 9. 数据包层面接管：核对过的挂载点

第 24.9 节的方向变更之后，内核不再切换客户端的世界。下面是 2026-12-13 用 `javap` 在 1.21.11 上逐个核对过的位置，按包的流向排列。第 3 节的对照表里有几行已经随旧内核退役（`SessionMetadata`、资源包归属、世界切换），以这一节为准。

### 9.1 客户端收发包的两处总口

| 位置 | 1.21.11 的事实 | 用法 |
|---|---|---|
| `PacketProcessor$ListenerAndPacket.handle` | 监听器在别的线程上时，`PacketUtils.ensureRunningOnSameThread` 把 `ListenerAndPacket` 排进客户端的包处理器；它在客户端线程上调 `Packet.handle(listener)`。`handle` 先问 `shouldHandleMessage`，出异常交给 `onPacketError` | `PacketMixin` 包住这一处调用，每个包先过 `SandboxSession.dispatch` |
| `ClientPacketListener.handleBundlePacket` | bundle 的成员由监听器自己逐个交给 `handle`，不经过包处理器 | 另包一处，成员同样过 `dispatch` |
| `Connection.send(Packet, ChannelFutureListener, boolean)` | 客户端所有发送方式最后都到这里 | `ConnectionMixin` 在开头改道去沙盒 |
| `Connection.setupInboundProtocol` | 每换一次监听器都调用 | 返回处记下监听器属于哪条连接，`dispatch` 靠它找主人 |
| `Connection.handleDisconnection` | 连接自己关上时最先知道 | 包一层，通知会话 |
| `ClientCommonPacketListenerImpl.onDisconnect` | 断开的收尾：清世界、留断开界面 | 沙盒期间两边都不能照原版办 |
| `MultiPlayerGameMode.tick` | 真实连接已断开时每拍调一次 `Connection.handleDisconnection()`；第二次起只打一行 `handleDisconnection() called twice` | 沙盒扣着真实服务器的断开时，第一拍之后的不放行 |

### 9.2 沙盒登录时不许动的东西

| 位置 | 1.21.11 的事实 | 用法 |
|---|---|---|
| `ClientPacketListener.handleLogin` | 原版在这里造新世界、新玩家、新游戏模式；第一行就是换到客户端线程 | 沙盒连接的登录包在开头截下，只取其中的游戏模式 |
| `ClientPacketListener.<init>` | 调 `ChatComponent.restoreState`，把聊天栏恢复成连接开始时的样子 | 沙盒的监听器不恢复 |
| `ClientConfigurationPacketListenerImpl.handleRegistryData`、`handleUpdateTags`、`handleResetChat` | 配置阶段收注册表数据和标签 | 沙盒连接的一律跳过 |
| `ClientConfigurationPacketListenerImpl.method_57043` | 调 `RegistryDataCollector.collectGameRegistries` 收集注册表 | 沙盒连接直接借用屏幕上那个世界的 |
| `WorldLoader.load` | 开头调 `TagLoader.loadTagsForExistingRegistries`，结尾（私有静态的 `method_42097`）调 `updateStaticRegistryTags` | 沙盒世界的加载把前者换成空列表：一个标签都不读，配方用的是客户端已有的标签。只拦后者不够，沙盒的配方会拿到没绑定的标签 |
| `FabricNetworkingImpl.getClientPlayAddon` | 有玩家时返回 `mc.player.connection` 的 addon | 接管期间返回沙盒连接的 addon |

### 9.3 服务端那边

| 位置 | 1.21.11 的事实 | 用法 |
|---|---|---|
| `PrepareSpawnTask$Ready.spawn` | 在这里造 `ServerPlayer`，然后 `PlayerList.placeNewPlayer` | 包住后者：玩家一造出来就给它客户端的编号和背包 |
| `PlayerList.placeNewPlayer` | 依次发登录、难度、能力、选中的格子、配方、权限等级、配方书、记分板、聊天、**传送**、状态、玩家列表、关卡信息，然后 `addNewPlayer`、Boss 栏、效果、背包、`initInventoryMenu`；只有末尾才恢复 flush | 不能在里面阻塞：登录的 flush 会跟着等 |
| `MinecraftServer.isReady` | 第一拍之后就为真，`prepareLevels` 还在等出生区块 | 会话等的是 `initServer` 返回 |
| `ServerPlayer.teleportTo(ServerLevel, …)` | 经 `Player.teleportTo` 到 `Entity.teleport(TeleportTransition)`，再到 `ServerPlayer.teleport(TeleportTransition)`：同步完成。跨维度时依次发 `ClientboundRespawnPacket`、难度、权限等级，把玩家从旧维度摘掉放进新维度，发位置包，重置位置，再发能力、关卡信息、**全部玩家信息**（背包、选中的格子）、已有状态效果；并把上次发过的生命、饥饿、经验置为“没发过”，下一拍重发 | 第 2 阶段让待命的玩家从待命区进到站位要用它 |
| `ServerGamePacketListenerImpl.handleMovePlayer` | 服务端每收到一个移动包：等传送确认期间只采纳转向，过了 20 拍没等到就再发一次位置包（`updateAwaitingTeleport`）；位移减去速度的平方超过 100 判“动得太快”，把玩家传回去（规则 `player_movement_check` 关掉后，不在下落的玩家不查这一条，下落的照查，见 `shouldCheckPlayerMovement`）；然后**自己带着碰撞把玩家挪一遍**，终点嵌进了原先没碰到的方块就把玩家传回原处，创造模式也不例外。悬空的判定在这里：没有东西可站又不在飞，记满 80 拍踢出 | 沙盒的服务端照这套规矩办，所以测试里“挪开两格”的地方得有地方站（第 159 轮）；本体冻结时发一个“什么都没动”的包，就是为了让真实服务器按这一套把本体记成站着的 |
| `Entity.absSnapTo(double, double, double, float, float)`、`absSnapRotationTo` | 角度先对 360 取余再写进字段（`setYRot(yRot % 360f)`，俯仰角再夹到 ±90），然后把上一拍的角也设成这个值。`setYRot`、`setXRot` 本身不取余。原版客户端从不归一玩家的水平角，转了三圈的玩家看着 400° | 把玩家摆回原位时位置和朝向要分开恢复，否则水平角的数值会变（第 160 轮的 `back-at-the-body#7`：375° 回来成了 15°） |
| `ChunkMap.markChunkPendingToSend(ServerPlayer, LevelChunk)` | 私有静态，只做一件事：把区块加进玩家的 `PlayerChunkSender.pendingChunks`。`pendingChunks` 只有这一处加 | 沙盒的服务端在这里放手：区块不进队列，`sendNextChunks` 就什么都不发 |
| `ChunkHolder.broadcastChanges` | 问 `playerProvider.getPlayers` 要这个区块的玩家，方块改动和光照更新都发给这份名单。`ChunkMap` 给每个玩家的 `ChunkTrackingView` 把还在 `PlayerChunkSender.pendingChunks` 里的区块算作没有：还在等整块包的玩家收不到这个区块的改动，原版指望整块包把它带过去 | 取消“发送”而不取消“入队”会让沙盒的方块改动全都不上屏，第 153 轮自测就是这样失败的 |
| `ChunkHolder.broadcastBlockEntity`、`broadcastBlockEntityIfNeeded` | 只在方块改动时调用；区块首次加载时的方块实体数据在整块包里 | 不发整块包，首次同步也就没有了 |
| `ChunkMap.saveAllChunks(Z)` | 存盘 | 沙盒的世界不存 |
| `PlayerList.reloadResources` | 广播新的标签，给每人发配方和配方书；不调 `switchToConfig`（1.21.11 里只有 `DebugConfigCommand` 调它）。独立服务器 `/reload` 不让玩家重新登录 | 沙盒穿过 `/reload` 不受影响；标签和配方扣到退出时再交 |
| `ClientCommonPacketListenerImpl.handleTransfer` | 立刻断开旧连接（理由 `disconnect.transfer`）、设成只读、办断开（世界被清掉），再 `ConnectScreen.startConnecting`，带着 cookie 和已见过的玩家 | 转服包必须排在所有被扣的包之后、在那一拍之外交给原版 |
| `GameRules` | 规则的常量按 Mojang 名字：刷怪是 `SPAWN_MOBS`，另有 `SPAWN_MONSTERS`、`SPAWN_PATROLS`、`SPAWN_PHANTOMS`、`SPAWN_WANDERING_TRADERS`；没有 `RULE_DOMOBSPAWNING` | 沙盒世界关掉刷怪 |

### 9.4 客户端改方块的入口

| 位置 | 1.21.11 的事实 |
|---|---|
| `ClientLevel.setBlock(BlockPos, BlockState, int, int)` | 玩家自己的预测走这里（预测期间先把旧状态记进 `BlockStatePredictionHandler`），两个分支都用 `invokespecial` 调父类的 `Level.setBlock` |
| `ClientLevel.setServerVerifiedBlockState` | 服务器发包改方块的入口。先问预测处理器：这个位置客户端预测过，就只记下服务器的说法；否则同样用 `invokespecial` 直接调 `Level.setBlock`，**不经过 `ClientLevel.setBlock` 的重写** |
| `ClientLevel.syncBlockState` | 预测被确认或纠正时调用；状态不同才调 `setBlock(pos, state, 19)`，这个是虚调用，经过 `ClientLevel.setBlock` |
| `Level.setBlock(BlockPos, BlockState, int, int)` | 以上三条最后都到这里，再到 `LevelChunk.setBlockState`。客户端的类里没有谁直接调 `LevelChunk.setBlockState`（扫过 jar 的常量池） |
| `ClientChunkCache.replaceWithPacketData` | 整块替换，只由 `ClientboundLevelChunkWithLightPacket` 和生物群系包触发 |

所以“方块一变之前就记下它所在的区块”的钩子放在 `Level.setBlock` 的开头（`LevelMixin`）。只钩 `ClientLevel.setBlock` 会漏掉服务器发包的那条路。

### 9.5 把玩家摆回原位

`Entity.absSnapTo(x, y, z, yRot, xRot)` 看着是“连位置带朝向一次摆好”，其实朝向先对 360 取余（见 9.3）。要原样恢复就用 `absSnapTo(x, y, z)` 摆位置，再 `setYRot`、`setXRot` 写角度，并把 `yRotO`、`xRotO` 设成同样的值，这正是原版那个方法最后做的一步。`LivingEntity`、`Player`、`LocalPlayer` 都没有重写这几个方法，`setYHeadRot`、`setYBodyRot` 只是写字段。

### 9.6 MixinExtras 的写法

`@WrapOperation` 的处理方法参数依次是：被包住的调用的接收者、这个调用的参数、`Operation`、目标方法自己的参数。目标方法是静态的，处理方法就必须是静态的，反过来也一样。写反了编译能过，游戏应用 mixin 时才报 `has an invalid signature`；静态与否写反了同样到那时才报，而且会话每一拍重试、每拍报一次。`audit-mixins.py` 查后一条（STATIC MISMATCH），查不了参数顺序。

### 9.7 沙盒常驻与安顿：把玩家接进来时核对过的位置

第 24.9 节的第 2 阶段让沙盒的服务端在玩家按键之前就启动、登录好，玩家在一个“待命维度”里等；按键时只做两件事：把快照交给它，把它的玩家从待命维度搬进快照维度。下面是 2026-12-13 为此用 `javap` 核对过的位置。

| 位置 | 1.21.11 的事实 | 用法 |
|---|---|---|
| `IntegratedServer.tickServer` | 调完 `MinecraftServer.tickServer` 之后，**每一拍**都把视距设成 `max(2, options.renderDistance())`、模拟距离设成 `max(2, options.simulationDistance())`，每次改动打一行 `Changing view distance to {}, from {}`。这是单人游戏“视距跟着设置走”的来处 | `IntegratedServerMixin` 包住里面两次 `OptionInstance.get()`，让沙盒的服务端报自己的距离：待命时是 `PARKED_DISTANCE`，玩家接进来之后才是真实服务器的。不这样做，待命的沙盒第一拍就被拉到真实服务器的距离（第 170 轮的 `sandbox-waits-small`：要 2，实际 6），玩家在服务器上待多久，它就白保留多大的一个世界 |
| Fabric 的 `ServerTickEvents.END_SERVER_TICK` | 在 `MinecraftServer.tickServer` 的末尾调用，这时各维度都拍过、`tickChildren` 里区块也发过了；在服务端自己的线程上 | 沙盒的服务端每一拍末尾看它的玩家安顿了没有（`SandboxSession.serverTicked`），安顿了就说一句只有 Oleland 认得的话：一个编号专属的 ping（见 9.14）。原先的做法是客户端每一拍往服务端投一个任务去问，要多等一拍；`Util.getScheduledExecutor` 在 1.21.11 里也不存在 |
| `ChunkMap.addEntity` → `updatePlayerStatus(ServerPlayer, boolean)` | 玩家被放进一个维度时（包级私有，由 `ServerChunkCache.addEntity` 调）就把他记进 `playerMap` 和 `DistanceManager`，再把 `ChunkTrackingView` 设成以他所在区块为中心的正方形，边长是视距。之后每一拍 `updateChunkTracking` 只对一遍中心和视距有没有变 | 传送本身就是登记。玩家一进快照维度，`getPlayers(pos, false)` 就能找到他 |
| `ChunkMap.markChunkPendingToSend(ServerPlayer, ChunkPos)` | 私有，只有 `getChunkToSend(pos)` 非空的区块才进 `pendingChunks`；区块后来才变到“可发”时，`onChunkReadyToSend` 再补一次 | 两处都不入队（9.3）。所以沙盒的玩家一登记，`isChunkTracked` 就是真 |
| `PlayerChunkSender` | 和旧版不一样：`sendNextChunks` 由 `MinecraftServer.tickChildren` 在各维度拍完之后调；每批取 `batchQuota` 个（初值 9，客户端每确认一批就按它报的速度调）**离玩家最近**的待发区块；上一批没等到客户端的 `ServerboundChunkBatchReceivedPacket` 就不发下一批。`dropChunk` 顺手发一个 `ClientboundForgetLevelChunkPacket` | 原版服务器给刚传送到的玩家发区块是按远近、九个一批，所以最坏情况不随视距变大。沙盒的服务端不入队，这些都不发生 |
| `ChunkHolder.getChunkToSend`、`getTickingChunk` | 前者在 `sendSync` 完成之后才返回后者，否则为空。`tickingChunkFuture` 要等票据级别到 `FullChunkStatus.BLOCK_TICKING`（32）才完成，而这要周围 3×3 的区块先生成、照亮——传送时服务端只同步加载玩家脚下那一个区块，其余的走异步的队列 | “安顿”的条件：玩家脚下 3×3 的区块 `getChunkToSend` 都非空。实测从传送到安顿：常驻的沙盒 80 到 130 毫秒，现起的一个 285 毫秒；两个服务端同时启动的那个 650 毫秒 |
| `ChunkHolder.blockChanged(BlockPos)` | `getTickingChunk()` 为空就直接返回 false，这处改动**不记**。记下的由 `ServerChunkCache.blockChanged` 放进 `chunkHoldersToBroadcast`，下一拍 `broadcastChanges` 发给 `getPlayers(pos, false)`；名单是空的，这一段记下的改动就清掉，以后也不会再发 | 玩家刚传送过去的第一两拍里，脚下的区块可能还没 ticking：这时服务端改的方块永远到不了客户端（第 164、167、168 轮的 `acts-at-once`）。所以接管要等服务端把玩家安顿好 |
| `ServerPlayer.teleportTo(ServerLevel, x, y, z, …)` | 见 9.3：其中那一步位置包，坐标正是传进去的 `(x, y, z)`，相对标志为空 | 接管的路上沙盒发来的位置包一律只应答、不照做（照做会把玩家的速度清掉）；接管由 ping 触发，不由任何一句位置包触发。0.1.2 及以前是“落在本体脚下的位置包算第一句，下一句算安顿”，骑着坐骑进去时被原版自己的一句位置包骗过，见下面的第四条和 9.14 |
| `ClientPacketListener`、`Options` | 没有读取服务器视距、模拟距离的公开方法 | 用访问器：`OptionsAccessor.oleland$serverRenderDistance()`、`ClientPacketListenerAccessor.oleland$serverSimulationDistance()` |
| `MinecraftServer.execute`、`shouldRun`、`waitUntilNextTick` | 客户端线程 `execute` 上去的任务带着当时的 `tickCount`，进 `pendingRunnables`。`pollTask` 只看队头，`shouldRun` 是 `task.getTick() + 3 < tickCount || haveTime()`。但 `waitUntilNextTick` 在等到下一拍之前一直在 `managedBlock` 里，这时 `blockingCount` 大于 0，什么任务都立刻执行；没事做就 `yield` 加 `parkNanos` 100 微秒 | 服务端只要在正常拍，客户端投过去的任务一拍之内必然执行（自测的读数 2 拍来回，含客户端自己那一拍）。**超过一两拍没执行，是服务端线程卡在某一拍里，不是队列慢**：这时该去看它的线程栈（`ThreadMXBean.getThreadInfo`，带在等哪把锁）。接人的那一步（`takeThePlayerIn`）走的也是这个队列 |
| `MinecraftServer.synchronizeTime`、`ClientLevel.setTimeFromServer` | `tickChildren` 每逢 `tickCount % 20 == 0` 就给所有玩家发一个 `ClientboundSetTimePacket`（游戏时间、白天时间、`ADVANCE_TIME` 规则）；客户端在 `ClientPacketListener.handleSetTime` 里直接 `setTimeFromServer`，两个时间都设成服务器说的，不做平滑 | 多人游戏的客户端时间本来就每秒被服务器校正一次，差多少补多少。所以“一拍里时间不能跳”这条检查不能比 20 拍更严（第 180 轮 +6）。沙盒的服务端有自己的钟（世界时间从生成起算），它的时间包必须丢弃（`PacketRoutes`，自测 `sandbox-time-dropped`）。沙盒退出时交给客户端的是真实服务器**最后一个**时间包，照原样，最多旧 19 拍，下一次对时才补回来；第 4 阶段处理时间时改成按它等了多少拍折算 |

三个只在自测里才暴露出来的坑，都记在这里：

- **“安顿”要在对的维度上判断。** 换成拍末事件之后，`sayWhenSettled` 在服务端把玩家搬进快照之前就跑了一次：玩家还在待命维度的出生点上，那里当然一切都好，于是它提前说了第二句话，客户端把传送自己的那个位置包当成了第二句，立刻接管。那两拍里玩家脚下的区块还没 ticking，`setblock` 的更新就被原版丢掉了（第 167、168 轮）。现在只有身处快照维度的玩家才算数。
- **测试按键的位置和真人不一样。** 真人按键在拍末的回调里，`SandboxManager.enter` 之后紧跟 `tick`，同一拍就开始接人；自测是在自己那一拍里直接调 `enter`，接人晚了一拍，量出来多 50 毫秒。现在 `open` 认领常驻的沙盒时当场就把人接进去，不依赖调用它的位置在拍的哪一头。- **两个读数互相错开。** 自测在按键之前向待命的服务端一次问两个问题（玩家在哪个维度、视距和模拟距离各是多少）。原先每个回答一到就被取走、下一拍重新问：两个回答只要错开一拍到达，往后就永远错开——每一拍各到一个、各被取走一个，同一拍里另一个总是刚问出去的。第 172、177 轮等了 128、77 拍碰巧对上，第 176 轮 120 秒都没对上，看上去和“服务端卡住”一模一样。按上一条结论去核对（线程活着、能停、没有一拍卡住）才想到去数：等了那么久，“一拍没回答就看线程”的诊断却一次都没触发，说明每一拍都有回答。现在回答到了先留着，凑齐再取。
- **“第二句话”不能是一句位置包**（2026-12-14）。原版自己也会说：`ServerPlayer.startRiding` 在玩家坐上坐骑之后，先把坐骑该给他的位置摆好，再把这句话发给客户端——`PositionMoveRotation(position, Vec3.ZERO, 0, 0)` 配上 `Relative.ROTATION`，也就是只有朝向是相对的，随后的还有 `ClientboundSetPassengersPacket`。骑着矿车进沙盒，这一句紧跟在传送那一句的后面，客户端把它当成了“安顿”的话：按键后 5 到 13 毫秒就接管，比别的轮次早两拍，脚下的区块还没跟上。第一拍里用命令放的石头因此有时永远不上屏（第 279 轮的 `acts-at-once#6`），玩家在头两拍里挖掉的方块也会被原版放回去。现在服务端安顿之后发的是一个编号专属的 `ClientboundPingPacket`，客户端回一个 pong、从那个包起接管。事实见 9.14。

### 9.8 快照覆盖全部已加载区块：客户端手里有什么，服务器发了什么

第 24.9 节的第 3 阶段把快照从“玩家周围 9×9”改成“客户端已加载的全部区块”。原因在第 184 轮的自测里直接看到了：接管之后屏幕上留着客户端自己的区块，快照之外那些地方看起来是地面，沙盒的服务端里却是虚空。下面是 2026-12-13 为此用 `javap` 核对过的位置。

| 位置 | 1.21.11 的事实 | 用法 |
|---|---|---|
| `ClientChunkCache.calculateStorageRange(int)` | 返回 `max(2, 视距) + 3`。这是 `Storage.chunkRadius`；`Storage.inRange(x, z)` 是两个轴上的距离都不超过它。也就是说客户端在视距之外还能再留 3 个区块的旧区块才丢掉 | 快照按“玩家所在区块 ±（服务器视距 + 3）”去取，客户端可能有的都在这个正方形里。取不到的位置跳过 |
| `ClientChunkCache.updateViewCenter(x, z)` | 只写 `Storage.viewCenterX/Z`，由 `ClientboundSetChunkCacheCenterPacket` 触发 | 客户端区块的中心是服务器眼里的玩家所在区块，可能比玩家真正所在的区块晚一拍。所以快照的中心用玩家自己的区块，半径多留 3，宁可多扫几格 |
| `ClientPacketListener.handleSetChunkCacheRadius` | 写 `serverChunkRadius`，调 `Options.setServerRenderDistance`，再 `updateViewRadius` | 服务器视距读 `OptionsAccessor.oleland$serverRenderDistance()` |
| `ChunkTrackingView.isWithinDistance(x, z, cx, cz, 距离, 缩减)` | 服务器给玩家发哪些区块的判据是一个**圆**：`max(0, |x−cx| − 内缩)` 的平方加 `max(0, |z−cz| − 内缩)` 的平方，小于距离的平方；内缩是 1（`缩减` 为真时是 2）。视距 16 时是 921 个区块，不是 33×33 的 1089 个（第 189 轮的检查里打印的就是这个数） | 自测数“服务器给客户端的区块到齐了没有”时照这个公式数（`chunksTheServerShows`、`notShownYet`）。第 188 轮按正方形写期望，量出稳定在 1057 个而不是 1089 |
| `PlayerChunkSender.sendNextChunks` | 每批取配额（初值 9，客户端每确认一批就按它报的速度调）里**离玩家最近**的待发区块，上一批没等到确认不发下一批 | 视距大时客户端要一两秒才把圆里的区块收齐。自测按键之前先等到齐 |
| `ClientChunkCache.getChunk(x, z, 状态, 是否必须有)` | 有就返回那一个；没有时，“是否必须有”为真返回一个空的占位区块，为假返回 `null`。`LevelChunk.isEmpty()` 就是它还没被数据填过（`loaded` 为假） | 取快照时用 `false`，`null` 和没填过的都算没有 |
| `LevelChunkSection(LevelChunkSection)`（也就是 `copy()`） | 逐字段抄计数，方块容器调 `PalettedContainer.copy()`（压缩好的数据数组和调色板各抄一份），群系容器同样 | 在客户端线程上同步取，不涉及高度图和光照。自测里量过：24 节全塞满 300 种方块的最坏区块抄一个 16 到 34 微秒，视距 16 的 1089 个区块 16 到 37 毫秒；平地世界里客户端有的 1057 个区块 3 毫秒，头一回 12 毫秒（含类的加载） |
| 命令里的 `@e` 选择器（实测，第 187 轮） | 只找得到“实体在跳”的区块里的实体，也就是模拟距离之内。模拟距离 6 的服务器上，7 个区块外的猪羊连发 80 次 `kill @e` 都是 “No entity was found” | 自测判“世界里只剩玩家”时只看模拟距离之内；更远的不会动，推不到人，记一笔就好（`JoinWorld.simulationDistance`） |

取到快照之后沙盒的服务端自己要做的事没有在这里量：它按视距把圆里的区块都从快照里生成、算高度图和光照，在它的工作线程上，视距 16 时是 1000 来个区块。测试世界是平的，这件事在平地上几乎不花时间；真实地形的光照要重多少，自测量不出来。

### 9.9 时间、天气、难度和边界：客户端被告知什么，服务端自己留着什么

第 24.9 节的第 4 阶段让沙盒的服务端在接人那一刻采用屏幕上的世界，接管之后屏幕上的时间、天气和难度由它说了算，退出时还原成真实服务器的。下面是 2026-12-13 为此用 `javap` 核对过的位置。凡是这里写的"客户端被告知"，都是沙盒的服务端同样可以告诉它的：接人时先采用，之后照原版说，客户端就分不出差别。

| 位置 | 1.21.11 的事实 | 用法 |
|---|---|---|
| `ClientLevel.tick` | 只要 `tickRateManager().runsNormally()`，每一拍先 `getWorldBorder().tick()`，再 `tickTime()` | 屏幕上的时钟是客户端自己一拍一拍走的，世界边界也是自己按原样移动的；沙盒不碰这两样，它们照常 |
| `ClientLevel.tickTime`、`setTimeFromServer(long, long, boolean)` | `tickTime` 把游戏时间加一，并且只在私有的 `tickDayTime` 为真时把一天的时间加一；`setTimeFromServer` 两个都直接设，并设 `tickDayTime`。只有 `handleSetTime` 调它 | 客户端知道"时间走不走"，但这个标志是私有字段，内核读不到：真实服务器的时间包里带着同一个值（第三个参数），内核记下真实服务器最后说的那一个（`SandboxSession.realDayTimeGoes`）。时间定格的服务器上，客户端的钟自己就不走，不靠对时 |
| `MinecraftServer.synchronizeTime(ServerLevel)` | 每 20 拍（`tickCount % 20`）给该维度的玩家发 `ClientboundSetTimePacket(gameTime, dayTime, ADVANCE_TIME 规则)` | 沙盒的服务端照原版发。接管之后这个包不再丢弃：沙盒里的 `/time set` 就是靠它在 20 拍之内到屏幕上的 |
| `ServerLevel.tickTime`、`setDayTime(long)` | `tickTime`：游戏时间加一，跑定时事件，`ADVANCE_TIME` 为真时一天的时间加一。`setDayTime` 只设数据，不发包 | 采用时直接写 `ServerLevelData`（`ServerLevel.getLevelData()` 的类型是 `LevelData`，要转成 `ServerLevelData`）；接管时悄悄把沙盒的钟对到屏幕上的，谁也不告诉 |
| `PlayerList.sendLevelInfo(ServerPlayer, ServerLevel)` | 依次发：`ClientboundInitializeBorderPacket`、时间包、出生点包、`isRaining()` 为真时的 `START_RAINING`、`RAIN_LEVEL_CHANGE(level.getRainLevel(1.0F))`、`THUNDER_LEVEL_CHANGE`、`LEVEL_CHUNKS_LOAD_START`，最后告诉玩家游戏的拍速。登录和跨维度传送都调它 | 沙盒把玩家从待命维度搬进快照时就说这一串。采用必须在这之前做完；这一串本身在接人的路上丢掉（`SandboxSession.saysTheWorld`），因为它说的时间是路上那几拍之前的 |
| `ServerPlayer.teleport(TeleportTransition)` 跨维度的那一支 | 依次发 `ClientboundRespawnPacket`、`ClientboundChangeDifficultyPacket(新维度的难度, 是否锁定)`、权限等级，然后把人搬过去，再发 `ClientboundPlayerAbilitiesPacket`、`sendLevelInfo`、`sendAllPlayerInfo`、`sendActivePlayerEffects` | 同上：难度包也在接人的路上丢掉 |
| `ClientPacketListener.handleGameEvent` | `START_RAINING`：`levelData.setRaining(true)`、`level.setRainLevel(1.0F)`；`STOP_RAINING`：`setRaining(false)`、`setRainLevel(0.0F)`；`RAIN_LEVEL_CHANGE`、`THUNDER_LEVEL_CHANGE`：`level.setRainLevel(参数)`、`setThunderLevel(参数)`；`IMMEDIATE_RESPAWN`：`player.setShowDeathScreen`；`LIMITED_CRAFTING`：`player.setDoLimitedCrafting`；`LEVEL_CHUNKS_LOAD_START`：`levelLoadTracker.loadingPacketsReceived()` | 天气的四个事件接管之后照原版交给客户端，用的是沙盒的监听器，而它的 `level` 字段指向屏幕上的世界。后三个是会话自己的，一直丢掉 |
| `Level.setRainLevel(float)`、`getRainLevel(float)`、`getThunderLevel(float)` | 设：把 `oRainLevel` 和 `rainLevel` **都**设成 `clamp(f)`；取：`lerp(oRainLevel, rainLevel, partialTick)`；雷是 `lerp(oThunderLevel, thunderLevel, t) * getRainLevel(t)`。`rainLevel`、`thunderLevel` 是 `protected` 字段，用 `LevelAccessor` 读（雷必须读字段：`getThunderLevel` 乘了雨量） | 客户端手里没有"上一次"的值可比，每一次说的都把两个设成一样。所以雨在变大还是变小，客户端没有任何地方可读，只能每一拍看一眼屏幕上的雨量动没动（`SandboxSession.watchTheWeather`）。第一版按"两个值相减"读方向，在雨正在停的那一轮量出沙盒里的雨涨到了满（第 197 轮） |
| `Level.isRaining()`、`isThundering()`、`canHaveWeather()` | 下雨 = 能有天气且 `rainLevel > 0.2`；打雷 = 能有天气且 `thunderLevel > 0.9`；能有天气 = 维度类型有天空光、没有顶，并且就是主世界 | 客户端的 `raining` 标志是雨涨过五分之一时才由 `START_RAINING` 设下的，落回去时由 `STOP_RAINING` 收走：雨在 0.2 以上往回落时它还是真。所以方向要看雨量的涨落；从来没见过它动（一进世界就是满的，或者是晴的）才看标志。下界和末地没有天气，采用和还原都跳过 |
| `ClientLevel$ClientLevelData` | `isThundering()` 恒为假；`isRaining()` 就是 `raining` 字段；`difficulty`、`difficultyLocked` 有设的方法 | 还原屏幕时把 `raining` 也设回去 |
| `ServerLevel.advanceWeatherCycle()` | 能有天气时：只有 `ADVANCE_WEATHER` 为真才走计时的那一段（决定下一次变天）；然后把 `oThunderLevel`/`oRainLevel` 设成当前值，雷和雨各朝 `isThundering()`/`isRaining()` 那一头走 0.01（夹在 0 到 1 之间）；值变了就给该维度的玩家发 `RAIN_LEVEL_CHANGE`/`THUNDER_LEVEL_CHANGE`；最后 `isRaining()` 翻转了才发 `START_RAINING` 或 `STOP_RAINING` | 沙盒的世界关掉 `ADVANCE_WEATHER`：天气只随命令变。采用时写 `ServerLevelData.setRaining/setThundering`（方向）和两个强度（半路上），沙盒的服务端就从那里照原样涨落，屏幕跟着走 |
| `ServerLevel.tickThunder(LevelChunk)` | 由 `ServerChunkCache` 每拍调用：下着雨又在打雷时，万分之一的机会在区块里挑一个落点（避雷针之类优先），那里淋得到雨就劈一道闪电（刷怪规则允许时，还可能留下一匹骷髅马陷阱）。不看 `ADVANCE_WEATHER` | 雷暴在沙盒里也会劈闪电，和真的一样。自测只用雨，不用雷：闪电是实体，`nothing-of-the-real-world-touched` 会数进去 |
| `GameRules` | 1.21.11 里这几条叫 `ADVANCE_TIME`、`ADVANCE_WEATHER`、`LIMITED_CRAFTING`、`IMMEDIATE_RESPAWN`。`set(规则, 值, null)` 是安全的：服务器参数只在有回调的规则上用，这三条没有 | 采用时直接设 |
| `WorldData.setDifficulty(Difficulty)`、`setDifficultyLocked(boolean)` | 就是写数据。`MinecraftServer.setDifficulty(难度, 是否强制)` 写完再给每个玩家发 `ClientboundChangeDifficultyPacket` | 采用时写 `server.getWorldData()`；沙盒里 `/difficulty` 走原版，包照原版处理 |
| `ClientGamePacketListener.handleSetTime`、`handleChangeDifficulty` | 没有泛泛的 `handle(包)`，每个包一个名字。`handleChangeDifficulty` 写的是**调用它的那个监听器**自己的 `levelData`，不是 `level` 的 | 沙盒的难度包要交给真实服务器的监听器处理（`real.handleChangeDifficulty`），交给沙盒自己的监听器就写错了地方 |
| `WorldBorder` 的设值方法 | 每个 `setXxx` 都通知监听器；服务端唯一的监听器是 `PlayerList` 里的那一个，给**该维度**的玩家发包 | 采用时玩家还在待命维度，一个包也不发。边界包一直丢弃：屏幕上的边界是客户端自己的，照常移动；沙盒里 `/worldborder` 只改沙盒的服务端 |
| `Vec2Argument.vec2()`（`worldborder center` 的参数） | 默认带"中心修正"：写整数 `-5` 取的是那一格的中心 `-5.5`，带小数点才是原数 | 自测发 `-5.0 -9.0` |

### 9.10 实体：客户端手里有什么，沙盒的服务端照着造什么

第 24.9 节的第 5 阶段让屏幕上的生物、展示框、画、掉落物在沙盒里活起来。数据包接管之后屏幕上的实体本来就是客户端自己的对象，一直留着；要做的是让沙盒的服务端按同样的编号各造一个，接管之后由它来说了算，退出时再把屏幕上的对象摆回接管那一刻的样子（`EntityMirrors`）。下面是 2026-12-13 为此用 `javap` 核对过的位置。

| 位置 | 1.21.11 的事实 | 用法 |
|---|---|---|
| `SynchedEntityData` | 私有的 `DataItem<?>[] itemsById` 是全部登记过的值；`DataItem` 是公开的类，有 `getAccessor`、`getValue`、`setValue`、`isDirty`、`isSetToDefault`。`getNonDefaultValues()` 只给和初值不同的那些；`assignValues(List<DataValue<?>>)` 只设交给它的那些，每个值设完调一次 `entity.onSyncedDataUpdated(accessor)`，最后调 `onSyncedDataUpdated(list)`。`DataValue<T>` 是公开的记录 `(id, serializer, value)` | 用 `SynchedEntityDataAccessor` 读 `itemsById`，每一个值都取（`EntityMirrors.everyValue`），不只取非默认的：沙盒里照包新造的实体，初值是它自己那套。玩家的数据也是这样取（`PlayerState`） |
| 依赖注册表的实体数据序列化器 | `Holder<…>` 一类：猫、鸡、牛、狼、狼的声音、青蛙、猪、鹦鹉螺、画的变种；另一个是 `ItemStack`（展示框和物品展示实体拿着的东西） | 不能原样交给沙盒的服务端，两边的注册表不是同一批对象，见下面“注册表”一行 |
| `AttributeMap` | 实例是**按需造**的：`getInstance(holder` 是 `computeIfAbsent`，初值取 `AttributeSupplier` 的；`hasAttribute` 是"表里有，或者 supplier 有"；`pack()` 给出此刻表里的全部实例。`getSyncableAttributes()` 是其中**已经存在**并且可同步的那些，不是 supplier 里所有可同步的 | 服务端没碰过的属性不会下发给客户端：一个刚 `/summon` 出来的马，表里一个实例都没有，配对的属性包整个不发。这时镜像里没有它，沙盒里新造的实体用 supplier 的默认值，和真实服务器上那个没被碰过的是同一个数。只有真实服务器动过的属性才进镜像 |
| `AttributeInstance` | `Packed(attribute, baseValue, modifiers)` 只带**永久的**修饰符；`apply(Packed)` 直接写 `baseValue`、把修饰符放进各个表，不清原有的；`removeModifiers()` 把每一种修饰符都摘掉（药水的、临时的也在内）；`replaceFrom(另一个实例)` 把初值、全部修饰符、永久修饰符、按运算分的那份都照抄过来，最后 `setDirty()`；`addPermanentModifier` 在同名的修饰符已经存在时抛 `IllegalArgumentException`（"Modifier is already applied on this attribute!"）。构造函数是 `(Holder<Attribute>, Consumer<AttributeInstance>)` | 给沙盒的：先 `removeModifiers()` 再 `apply(packed)`，之后才 `assignValues`：同步数据一变，实体自己的 `onSyncedDataUpdated` 会跟着动属性。屏幕上的对象在接管那一刻每个属性留一份副本（`new AttributeInstance` 之后 `replaceFrom`），退出时 `replaceFrom` 回去：连药水带来的临时修饰符也原样，因为那些是客户端经属性包收到的，`pack()` 里没有。读"属性是多少"要分清：`getAttributeValue` 把修饰符算进去了，`getAttributeBaseValue` 才是初值 |
| 可同步的属性 | `Attributes` 的静态初始化里调了 `setSyncable(true)` 的 27 个：`armor`、`armor_toughness`、`attack_speed`、`block_break_speed`、`block_interaction_range`、`burning_time`、`camera_distance`、`explosion_knockback_resistance`、`entity_interaction_range`、`fall_damage_multiplier`、`flying_speed`、`gravity`、`jump_strength`、`luck`、`max_absorption`、`max_health`、`mining_efficiency`、`movement_efficiency`、`movement_speed`、`oxygen_bonus`、`safe_fall_distance`、`scale`、`sneaking_speed`、`step_height`、`submerged_mining_speed`、`sweeping_damage_ratio`、`water_movement_efficiency`。不可同步的：`attack_damage`、`attack_knockback`、`follow_range`、`knockback_resistance`、`spawn_reinforcements`、`tempt_range`、`waypoint_transmit_range`、`waypoint_receive_range` | 可同步的属性只要服务端动过，客户端就知道，镜像就带得走。不可同步的客户端从来不知道，沙盒里是新实体的默认值。读法：`javap -c` 看 `Attributes.<clinit>`，每个 `new RangedAttribute` 前面那个字符串是翻译键，后面 `iconst_1` 加 `setSyncable` 才是可同步 |
| `Entity.recreateFromPacket(ClientboundAddEntityPacket)` | **不是空的**：`syncPacketPositionCodec`、`snapTo(x, y, z, yRot, xRot)`、`setId`、`setUUID`、`setDeltaMovement`。`snapTo`（五个参数）最后调 `reapplyPosition()`，那是个虚方法，会走到 `setPos`，展示框和画这一类因此把自己挂到方块上 | 沙盒里的实体用原版的 `recreateFromPacket` 造，和客户端收到真实服务器的包时一样；位置随后自己摆：`absSnapTo(x, y, z)` 加 `setYRot`、`setXRot`（`absSnapTo` 的五参数版会把水平角对 360 取余），再补上旧坐标、头和身子的转角、速度和落地与否（`AsItStood`）。第一版是照 `javap -c` 的浓缩视图读的，把它当成了空方法，补上 `recreateFromPacket` 之后才改正；要下判断的方法要读完整的字节码 |
| `ClientboundAddEntityPacket` | 原始构造函数是 `(id, uuid, x, y, z, xRot, yRot, 类型, data, 速度, 头部转角)`；给挂着的实体的那个 `(Entity, int data, BlockPos)` 写的是**整数**方块坐标。包里没有 NBT，也没有实体的标签 | `Mirror.spawnPacketOf` 照 `getAddEntityPacket(ServerEntity)` 的各个重写来拼：投射物是主人的编号，钓鱼漂是主人（玩家）的编号，下落方块是 `Block.getId(方块状态)`，监守者是 1（正在出现）或 2（正在钻地），画和展示框是朝向的三维值加方块坐标，拴绳结是 0 加方块坐标，其余 0。`Marker` 和 `EnderDragonPart` 的 `getAddEntityPacket` 抛异常，这两类不镜像。实体的标签（`Tags`）只有服务端知道，客户端的 `getTags()` 是空的 |
| `recreateFromPacket` 的重写 | `LivingEntity`（把身子和头的转角设成包里的头部转角）、`EnderDragon`（给各个部件设编号）、`FallingBlockEntity`、`Painting`、`ItemFrame`、`Shulker`、`Warden`、`LlamaSpit`、`Projectile`（按主人的编号在关卡里找主人）、`ShulkerBullet`、`FishingHook`（主人不是玩家就把自己丢掉）、`AbstractMinecart` | 只有钓鱼漂要单独处理：它的重写会因为找不到主人而把自己丢掉，所以位置由内核直接摆（`EntityMirrors.place`，就是基类 `recreateFromPacket` 的内容）。投射物的主人、拴绳、乘坐都在全部造好之后才接上（`Mirror.link`） |
| `ClientLevel.addEntity`、`removeEntity(int, reason)` | `addEntity` 先 `removeEntity(id, DISCARDED)` 再加进存储；`removeEntity` 调 `setRemoved` 和 `onClientRemoval` | 退出时把沙盒里没了的实体放回屏幕上：`unsetRemoved()` 之后 `addEntity` |
| `Entity.setRemoved`、`unsetRemoved` | `setRemoved` 是 final 的（要销毁时先 `stopRiding`、让乘客下来、`levelCallback.onRemove`、`onRemoval`）；`unsetRemoved()` 是 protected 的 | `EntityAccessor` 里用 `@Invoker("unsetRemoved")` |
| `Entity.startRiding` | `startRiding(Entity)` 是 final 的；`startRiding(Entity, boolean force, boolean emitEvent)` 设站立的姿势。`ClientPacketListener.handleSetEntityPassengersPacket`：载具没有（间接地）载着玩家时先 `ejectPassengers()`，然后每个乘客 `startRiding(载具, true, false)` | 按键时玩家骑着的东西被镜像了，屏幕上就不卸下来；沙盒的服务端把自己的玩家在传送之后 `startRiding(镜像, true, false)`，并等它说来，40 拍没等到才在屏幕上卸下来（`SandboxSession.mount`、`seeWhetherTheSandboxHasThemRiding`）。镜像之间的乘坐用同样的参数 |
| `ServerLevel.addFreshEntity` | 经 `PersistentEntitySectionManager.addNewEntity`，UUID 重复时只警告；加进还没加载的分段里的实体，`getEntity(id)` 要等区块加载才找得到 | 自测读沙盒的服务端时要反复问，直到都在（`ServerReading`） |
| `Leashable` | `getLeashData`、`getLeashHolder()`（在客户端上把延迟的主人编号解析成实体）、`setLeashedTo(Entity, boolean sendPacket)`、`setDelayedLeashHolderId` | 镜像记下拴着它的实体的编号，沙盒里造好之后 `setLeashedTo(镜像, false)` |
| `LivingEntity` | `swinging`、`swingTime`、`hurtTime`、`hurtDuration`、`deathTime`、`yBodyRot`、`yBodyRotO`、`yHeadRot`、`yHeadRotO` 是公开字段，没有 `hurtDir`。`getItemBySlot`、`setItemSlot`、`getAttributes`、`getAttributeValue`、`getAttributeBaseValue`。`EquipmentSlot.values()` 依次是 MAINHAND、OFFHAND、FEET、LEGS、CHEST、HEAD、BODY、SADDLE。同步数据只有：标志、生命值、效果的粒子、是否环境效果、箭和刺的数目、睡觉的位置，**没有效果本身** | 镜像逐格记下装备和属性。沙盒里 `setItemSlot`；退出时装备放回（不一样的格才动）、属性照 `replaceFrom` 放回。药水效果不带：客户端根本不知道别的实体身上有什么效果，见下一行 |
| **别的实体的药水效果不同步** | `ServerEntity.sendPairingData` 依次发：出生包、同步数据、属性包（表里有可同步的实例时才发）、装备、乘客、拴绳。没有效果。`ClientboundUpdateMobEffectPacket` 整个游戏里只有三处构造：`LivingEntity.sendEffectToPassengers`、`ServerPlayer`、`PlayerList`，都是说玩家自己的 | 一个真实服务器上嗑了速度药的生物，客户端只知道两件事：粒子，和属性里多出来的修饰符（属性包带着它）。镜像的 `pack()` 只带永久修饰符，所以沙盒里的那一个没有这个效果，按本来的速度走。第一版照着"效果会同步"写的复制代码，在客户端上永远读到空表（第 215 轮，临时在内核里打出来的数：马的效果表是空的，速度的值却带着药的修饰符），已经删掉。要带效果得有完整的 NBT，是第 6 阶段 |
| **实体数据的键** | 1.21.11 的实体数据经 `ValueInput`/`ValueOutput` 读写，不少键改成了小写下划线，而且**旧键直接不读、也不报错**：属性在 `attributes`，内容是 `AttributeInstance.Packed.LIST_CODEC`，字段是 `id`、`base`、`modifiers`；装备在 `equipment`，是 `EntityEquipment.CODEC`，按槽位名（`head`、`chest`……）到物品；药水在 `active_effects`，是 `MobEffectInstance.CODEC` 的列表；还有 `sleeping_pos`、`last_hurt_by_player`、`ticks_since_last_hurt_by_mob`。`Health`、`HurtTime`、`DeathTime`、`AbsorptionAmount`、`FallFlying`、`Team`、`Brain` 这些还是原样。马在 `net.minecraft.world.entity.animal.equine`，`Owner` 经 `EntityReference.readWithOldOwnerConversion` 读，旧的 `[I;…]` 写法会被转换 | 自测里 `/summon` 的 NBT 要按新键写。`Attributes:[{Name:…,Base:…}]` 和 `ArmorItems:[…]` 写上去服务器一声不吭：第 215 轮马的速度没设上，第 216 轮骷髅类没戴上头盔、晒死了。`Tags`、`variant`（牛的变种，第 202 轮起每一轮都带着）、`Facing`、`Item` 照旧能用，都是看结果验证过的；`Tame` 没有单独验证。第 6 阶段读 Servux 发来的 NBT 时，键就是这一套 |
| **注册表** | 分两层。`BuiltInRegistries` 里的（物品、方块、实体类型、属性、粒子、村民的类型和职业……）是游戏内置的：服务器不把它们发给客户端，同一个进程里客户端和沙盒的服务端拿到的就是**同一个对象**。随世界的数据包加载的那一层（各种变种、附魔、纹饰、生物群系、维度类型、伤害类型……）才发：`RegistrySynchronization.networkedRegistries` 取的是 WORLDGEN 层往上的，客户端照着另建一份，和沙盒服务端随自己的世界加载的那份不是同一批。而 `ByteBufCodecs` 里持有人的编码器做的是 `buf.registryAccess().lookupOrThrow(registryKey)` 之后按身份查编号（`IdMap.getIdOrThrow(holder)`），所以客户端的一个 `Holder.Reference` 交给沙盒的服务端去编码就失败：第 202 轮是牛的变种（`set_entity_data`），第 204 轮是背包里带附魔的剑（`container_set_content`）。`ItemStack` 没有现成的保存和读取方法，要用 `ItemStack.CODEC` 配 `RegistryOps<Tag>`（`HolderLookup.Provider.createSerializationContext(NbtOps.INSTANCE)`）。`ResourceKey.registry()` 返回的是 `Identifier`，`ResourceKey.createRegistryKey(Identifier)`；`HolderLookup.Provider.lookupOrThrow` 有一个原始类型的重载 | `SandboxTerms`：物品由客户端的注册表写成 NBT，再由沙盒的注册表读出来；持有人按名字到沙盒的注册表里找同一个，找不到就不带这个值。玩家的背包（`PlayerLoadout`）和实体的装备、同步数据都经它转一遍。这是第 1 到第 4 阶段一直有的缺陷：带附魔的东西从来没进过沙盒的服务端，只是以前的检查没带过。只有客户端拿到的条目可能来自另一批注册表时才要转：判断的办法是看那个注册表在不在 `BuiltInRegistries` 里 |
| **生物的标志、幼崽、驯服、主人** | 有没有 AI 在 `Mob.DATA_MOB_FLAGS_ID` 里，那是同步的字节（1 是 NoAI，2 是左撇子，4 是激怒），`isNoAi()` 读的就是同步数据；幼崽在 `AgeableMob.DATA_BABY_ID`；驯服和坐着在 `TamableAnimal.DATA_FLAGS_ID`；主人是 `DATA_OWNERUUID_ID`，类型 `Optional<EntityReference<LivingEntity>>`，狐狸信任的人也是这个类型，序列化器是 `EntityDataSerializers.OPTIONAL_ENTITY_REFERENCE`。`EntityReference` 里是 `Either<UUID, 实体>`：`getEntity(UUIDLookup, Class)` 先用缓存着的那个实体，不看它是哪一边的，没有才按 UUID 找并缓存；找是在**调用者自己的世界**里（`OwnableEntity.getOwner()` 的默认实现传的是 `((Entity) this).level()`）。网络上传的只是 UUID | 这些都随同步数据带进沙盒，不用另管。但引用不能原样交过去：客户端一旦调过 `getOwner()`（右键宠物时 `isOwnedBy` 就会），这个对象里缓存的就是客户端的 `LocalPlayer`。第 228 轮：沙盒里狼的主人是一个客户端的对象；退出后第一拍，屏幕上猫的主人是沙盒的 `ServerPlayer`，两个方向都看到了。现在 `SandboxTerms.said` 给沙盒那边重新造一个只有 UUID 的，它在自己的世界里找到沙盒自己的玩家 |
| **`VillagerData`** | 记录 `(Holder<VillagerType> type, Holder<VillagerProfession> profession, int level)`，是村民的同步数据，流编码器用 `ByteBufCodecs.holderRegistry(...)`，按身份查编号。序列化器是 `EntityDataSerializer.forValueType(...)`，`copy` 交回的就是原对象。NBT 键仍是 `VillagerData`。村民的类型和职业都在 `BuiltInRegistries` 里，是内置的注册表 | 原样交过去就行，不用按名字重新造：同一个进程里两边是同一个对象，沙盒的服务端写它时找得到。第 235 轮在没做任何转换的内核上按身份核对过（`sandbox-has-the-villager`：沙盒服务端上村民的类型和职业，就是沙盒自己的注册表按名字给出的那两个对象）。我原先以为它和牛的变种一样会让连接断开，写好了一个按名字重造的补丁：没有失败的检查支撑它，没有打 |
| **`TemptGoal`、换手** | `canUse` 没有概率：`calmDown` 不大于 0 时按 `tempt_range`（默认 10）找最近的玩家，条件是 `forNonCombat().ignoreLineOfSight()`，`TargetingConditions.test` 不查无敌，创造模式的玩家也算；手里（主手或副手）拿着目标物品才跟，到 `stopDistance`（牛是 2.5）以内停。`Mob` 隔一拍评估一次没在跑的目标。`Inventory.setSelectedSlot(int)` 只改字段，包是 `MultiPlayerGameMode.tick()` 里的 `ensureHasSentCarriedItem()` 发的。`Cow` 在 `net.minecraft.world.entity.animal.cow`，目标依次是 Float、Panic（2.0）、Breed、Tempt（1.25，小麦）、FollowParent、WaterAvoidingRandomStroll、LookAtPlayer、RandomLookAround | 第 5 轮手里换上麦子，看有 AI 的牛走过来。动物一召出来就可能开始溜达，所以按键时要核对它离玩家的距离（第 228 轮） |
| **右键自己的狗** | `Wolf.mobInteract` 在服务端：驯服的狼、手里不是食物（也不是染料和狼铠），`TamableAnimal.mobInteract` 的结果不消费时，`isOwnedBy(player)`（就是 `getOwner() == player`）为真才 `setOrderedToSit(!isOrderedToSit())`，停下、放开目标，返回 SUCCESS；不是主人就原样返回。客户端的 `MultiPlayerGameMode.interact` 不查距离，服务端的 `handleInteract` 要求目标在 `isWithinRange(player, 包围盒, 3.0)` 之内 | `pet-obeys-in-sandbox`：先用命令把狗叫到跟前，再右键它，坐着的狗站起来 |
| **`orderedToSit`、`SitWhenOrderedToGoal`** | "被主人命令坐下"是 `TamableAnimal` 的私有字段，不同步，客户端不知道；同步的只有坐的姿势（`DATA_FLAGS_ID` 的第 1 位）。`setOrderedToSit` 只改字段；读 `isOrderedToSit` 的只有目标 `SitWhenOrderedToGoal`（占着跳和走两个标志，`canUse` 和 `canContinueToUse` 都是它，`start` 把姿势设成坐、`stop` 设成不坐）和猫、鹦鹉的几处目标。存档键是 `Sitting`，读的时候两个字段一起写。NoAI 的生物不跑目标，姿势永远不跟着字段变：`Sitting:1b` 召出来又 NoAI 的狗，右键它本来就不会站，原版服务器上也一样 | 屏幕上坐着的驯服动物，沙盒里新造的那个就当作被命令坐下（`EntityMirrors.Untold`）。不做这一步：带着坐着的狗进沙盒，右键它反而成了"命令坐下"，狗不动（第 235 轮）。自测里那条狗原先也是 NoAI 召的，换成有 AI 的才看得出 |
| **着火** | 客户端判"着火"是 `isOnFire()`：`!fireImmune()` 且（`remainingFireTicks > 0`，或者客户端上的同步标志第 0 位）。服务端每拍在 `baseTick` 末尾按 `remainingFireTicks > 0` 重写这个标志；`remainingFireTicks` 是私有字段，不同步，客户端上恒为 0（`baseTick` 里不是 `ServerLevel` 就 `clearFire()`）。服务端上它大于 0 时每拍减 1，余数是 0 且不在岩浆里时受 1 点火伤。`Mob.aiStep` → `burnUndead()`：晒着太阳、头上没戴东西的，`igniteForSeconds(8.0F)` | 屏幕上烧着的实体，沙盒里给它 160 拍火（`igniteForTicks`），就是游戏在太阳下点着的时长。不知道的只剩真实服务器上还剩几拍。不做的话，接管后第一拍标志就被改回去，火苗在按键那一瞬间没了（第 236 轮：2 拍之后还剩 0 拍火） |
| **`Creeper` 的膨胀** | `swell`、`oldSwell`、`maxSwell`（新造的是 30）、`explosionRadius` 都是私有字段，不同步；同步的是 `DATA_SWELL_DIR`（−1、0、1）、是否带电、是否点着。`tick()` 客户端和服务端跑的是同一份：`oldSwell = swell`，点着的把方向设为 1，`swell += swellDir`，为负归零，到 `maxSwell` 就爆炸；`swell` 为 0 而方向为正的那一播放引信的声音。`getSwelling(partialTick)` 是 `lerp(oldSwell, swell) / (maxSwell - 2)`，公开。NBT 的 `Fuse` 只在服务端读 | 屏幕自己也在数，和服务器差一拍上下：`Untold` 读屏幕上的数，经 `CreeperAccessor` 写给沙盒里新造的那个。引信多长屏幕不知道：数还没到 30 的，数到 30 就炸，和游戏造的苦力怕一样；已经超过 30 的（命令给的长引信），沙盒里从按键起再数 30 拍。不做的话，沙盒里的从 0 数起，嘶声再响一遍、炸得晚（第 237 轮：屏幕上数到 11，沙盒里 2 拍之后是 3） |
| **点着的 TNT、插着的箭** | `PrimedTnt` 的引信在同步数据里（`DATA_FUSE_ID` 是 `Integer`，另有方块状态）；不同步的是点它的人、爆炸威力和有没有用过传送门。`AbstractArrow.tick()` 开头先看自己这一拍的位置是不是落在某个方块的碰撞箱里（自己不是穿透的），是就把速度清零、`setInGround(true)` | 都随同步数据和自己的一拍带过去，不用另管。是对着字节码核的，没有另加检查 |
| **挂在方块上的实体** | `BlockAttachedEntity.readAdditionalSaveData` 读 `block_pos`（`BlockPos.CODEC`），为空、或离实体此刻的方块位置超过 16 格，就记一条 ERROR 并返回；`BlockAttachedEntity.setPos(x, y, z)` 不设坐标：记下这个点所在的方块（`BlockPos.containing`），按方块和朝向重算包围盒，位置取包围盒的中心；`HangingEntity.setDirection` 也只用记下的方块重算。`/summon` 是先读 NBT 再 `moveTo`，NBT 里不带 `Pos` 时实体在原点，必记这条 ERROR。画的 `facing` 用 `Direction.LEGACY_ID_CODEC_2D`，是数字（南 0、西 1、北 2、东 3），缺省是南，写单词不读，命令的反馈里有一句序列化出错；展示框的 `Facing` 是宽松的编码。画的包围盒从 `pos` 的中心朝背后的方块偏 0.46875，尺寸是偶数时再逆时针、向上各偏 0.5。`tick` 每 100 拍查一次 `survives()`，不行就丢弃。蠹虫的类型是 `endermite`，没有下划线；药水是 `minecraft:swiftness`，`speed` 是效果的名字 | 自测的召唤命令都带上 `Pos` 和 `block_pos`；画挂在墙北侧下格前面的空气里，盖住整面两乘二的墙。退出时挂着的实体按方块放回、不按坐标（`AsItStood.hangsAt`）：偶数尺寸的画，中心落在格线上，把它的坐标交回 `setPos` 就被挂到上面一格、逆时针一格，而且真实服务器不会再说它的位置（第 241 轮 `crowd-back#7`）。重写 `setPos` 的实体类（按类文件里的方法表数过）只有它、`Display`（多一次剔除范围的更新）和潜影贝：潜影贝自己贴到方块中心，方块变了就在客户端起一个 6 拍的插值。所以沙盒里挪过窝的潜影贝，退出时是滑回原处而不是跳回去。这一条是照字节码推的，大合集里没有潜影贝，没有验证 |

自测里看到的原版行为（都写进了检查或测试台）：

- `/kill` 照常掉落战利品。第 205 轮里被 `/kill` 的鸡掉了一根羽毛，真实服务器和沙盒里各有一份；被杀的生物 20 拍之后才移除，掉落物立刻移除。所以“按键那一刻真实服务器正在做掉的实体”有两条路：接管前已经没了的，镜像里划掉；还在的，退出时按真实服务器的包办。
- 客户端上远处实体的 `onGround` 只是最后一个包说的。从没动过的实体没有人告诉过客户端它落地没有，一直是假（第 200 轮，`summons-arrive`）。判断“站定了”要看连续两拍位置不变。
- 1.21.11 的附魔组件写法是 `[minecraft:enchantments={"minecraft:sharpness":5}]`，没有 `levels` 外层（第 203 轮，`player-stocked`）。
- 会晒太阳的生物在没有遮挡的平地上真的会晒死。`/kill` 不管它们戴没戴头盔，自测的大合集里骷髅、流浪者、溺尸……与僵尸、僵尸村民一起晒，尸壳（Bogged）只有 16 点生命，16 秒就烧没了，真实服务器上它的移除包被扣到退出时才生效（第 213、216 轮 `crowd-back#7`）。幻翼也会晒死、没地方戴头盔，炽足兽在陆地上会干死，这两样不进大合集。
- `ride @s mount @e[...]` 和 `ride @s dismount` 都可用；没有铁轨的矿车原地不动。坐在矿车里的玩家坐标比矿车低 0.4125。
- 服务端把玩家放下矿车再杀掉矿车，玩家落到地面上（第 210 轮末尾的 `position-unchanged#6` 是测试自己先杀了矿车）。
- 清场 `/kill` 掉的生物会掉东西，掉落物留在地上。第 211 轮 `inventory-restored#6` 失败（第一格一样，别的格子里不一样），同一轮日志里“4 个放回，其中 3 个重新加回”：最可能就是上一轮清场掉的牛掉的东西留在矿车旁边，被坐在那里的本体在真实服务器上捡了，沙盒那一侧也捡了。退出后背包里多出这一件是真实服务器的意思，内核照办；当时的检查只报第一格，这一条没有被证实。现在检查会把不一样的格子说出来，清场之后再扫三拍，把掉落物也扫掉。
- `/summon` 带 `Sitting:1b` 的狗只是摆着坐的姿势，并不算“被主人命令坐下”，右键它也不站：那个字段不同步，姿势又只跟着 AI 目标走。自测要看“坐着的狗为主人站起来”，狗得有 AI，沙盒里还得有人告诉它被命令过（第 235 轮）。
- 客户端自己也在数苦力怕的膨胀，和服务端差一拍上下：`getSwelling(1.0F)` 乘 28 就是拍数。`data merge entity … {ignited:1b}` 能把一只召出来的苦力怕点着，`fuse` 给长了它在真实服务器上就不炸（第 236、237 轮）。
- 村民的类型和职业是内置注册表的条目，客户端和沙盒里是同一个对象；牛的变种不是（第 202、235 轮）。
- 苦力怕的引信键是 `Fuse`（大写），点着的 TNT 的是 `fuse`（小写）。写错了不读也不报错，真实服务器上那只苦力怕就按新实体的 30 拍炸了（第 238、239 轮）：第 239 轮 `crowd-back#7` 说它“没原样回来”，其实是退出时补上了真实服务器的移除包，对的；第 238 轮那次还在自测世界的平地上炸出一个坑，后来从控制台补平。自测里它现在挂在半空（`NoGravity:1b`），沙盒里炸不到地面、不掉东西，`nothing-of-the-real-world-touched` 保持原样。

### 9.11 Servux：真实服务器肯说完整 NBT 时核对过的位置

第 24.9 节的第 6 阶段让装了 Servux 的服务器把实体和方块实体的完整数据告诉沙盒的服务端。线上格式读的是 Servux 的源码（`sakura-ryoko/servux`，0.9.3 和 0.9.7 两个标签各读了一遍，两代格式不一样）。没有跑过真的 Servux：自测里替测试服回答的是照它的源码写的 `PretendServux`，两代格式各一轮。下面是 2026-12-13 为此用 `javap` 核对过的 1.21.11 的位置。

| 位置 | 1.21.11 的事实 | 用法 |
|---|---|---|
| `CustomPacketPayload$1` | 自定义载荷的编解码器，两个方向的自定义包共用。`decode(B buf)`：读标识符，再 `findCodec(id).decode(buf)`；`writeCap(buf, type, payload)`：写标识符，再 `findCodec(type.id()).encode(buf, payload)`。Fabric API 0.141.6 的 `CustomPayloadPacketCodecMixin` 把两处 `findCodec` 都包了，没登记的通道兜底成 `DiscardedPayload` | 读：`@WrapMethod` 包住 `decode`，原方法返回之后，是 Servux 通道的就把读过的字节抄一份，包成 `Servux.Answered`（`CustomPayloadCodecMixin`）。写：钩在 `writeCap` 的开头，是沙盒的提问就自己写标识符和现成的字节，然后取消原方法 |
| `DiscardedPayload` | 记录，只有一个 `Identifier id`；它的编解码把剩下的字节跳过去，不留（服务端方向最多跳 32767 字节，超了抛异常） | 所以字节要自己留，见上一行。别的模组的通道照原样：`Answered` 里带着原版（或那个模组）解出来的载荷，沙盒没有在等它时就交给它 |
| `PayloadTypeRegistry.playS2C()`、`playC2S()` | 一个标识符只许登记一次，再登记抛异常 | 不走登记表。装了 malilib 一类的模组时 `servux:entity_data` 已经被它们登记了，再去登记就冲突；钩在编解码器上，两边互不妨碍 |
| `ServerGamePacketListenerImpl.handleCustomPayload` | 空方法，直接 `return` | 原版服务器对玩家发来的陌生自定义包不回答、不踢、不记日志。所以每次进服务器都先问一句“你说 Servux 吗”：进了世界 1 秒问，2 秒再问一次，6 秒还没有回音就算它不说（`Servux.tick`）。自测头七轮都是原版测试服：每轮问了两句，一句回音也没有，没有被踢 |
| `NbtPredicate.getEntityTagToCompare(entity)` | 就是 `saveWithoutId`，经 `TagValueOutput`；1.21.11 里不去掉 UUID | `/data merge entity` 的做法照搬：`now = getEntityTagToCompare(entity)`，`now.merge(说的)`，`entity.load(TagValueInput.create(new ScopedCollector(entity.problemPath(), 日志), entity.registryAccess(), now))`。`Entity.load` 读到 UUID 就设，所以之后把原来的设回去 |
| `/data merge block` | `blockEntity.loadWithComponents(TagValueInput.create(collector, level.registryAccess(), tag))`，然后 `setChanged()`，再 `level.sendBlockUpdated(pos, state, state, 3)` | 去掉最后那句：箱子四周不该因为“沙盒被告知箱子里有什么”而被吵醒 |
| `BlockEntity.loadWithComponents` | final；先是 `loadAdditional`，再读 `components` | 回答是 `saveWithFullMetadata` 写的，带着 `components`，所以要用这个读 |
| **按编号找实体** | `ServerLevel.getEntity(id)` 走 `LevelEntityGetterAdapter`，到 `EntityLookup`，里面只有“开始跟踪”的实体。`PersistentEntitySectionManager.addEntity` 把实体放进它所在的分段，分段的可见性跟着区块的状态走：区块没加载时分段是未跟踪的 | 第 247 轮：按键后头一两拍，沙盒的服务端已经把镜像造好，关卡却按编号找不到它们，三条回答全被丢掉（日志：“问了 64 个，听到 0 和 1”）。现在先问关卡，再问 `EntityMirrors.made`（沙盒服务端线程上造出来的那张表，不看区块），都还没有就留着，之后每一拍再看（`ToldInFull.theMirror`、`giveWhatWaits`）。第 5 阶段就知道这件事（第 9.10 节 `ServerLevel.addFreshEntity` 一行），那时只是让自测反复问 |
| `Mob.requiresCustomPersistence()` | 1.21.11 里就是 `isPassenger()`；“留下不走”是 `isPersistenceRequired()`，字段 `persistenceRequired`，键仍是 `PersistenceRequired` | 自测第一版读的是前者，第 250 轮才查出来。是自测的错，内核没有问题 |
| `Zombie.tick` | 开头 `isNoAi()` 为真就直接过去 | NoAI 的僵尸在沙盒里不会转化成溺尸 |
| `Zombie` 自己的 `aiStep`、`burnsInDaylight` | 没有了：晒太阳着火在 `Mob.aiStep`，`getType().is(EntityTypeTags.BURN_IN_DAYLIGHT)` 就 `burnUndead()`，不看有没有 AI；`isSunBurnTick()` 看 `EnvironmentAttributes.MONSTERS_BURN`、亮度和能不能看见天；戴着的头盔每拍掉 0 或 1 点耐久，头盔没了才点着，一次 8 秒 | 和第 9.10 节“着火”一行是同一件事，这里记全。自测里戴皮头盔的 NoAI 僵尸在沙盒里照样掉头盔耐久 |

自测里看到的原版行为：

- `/kill` 掉的生物要 20 拍才移除。大合集那一轮退出之后紧接着的那一轮按键时，屏幕上还有 61 个正在死的，它们也进了沙盒，20 拍内各自消失（第 247 到 250 轮：按键时 64 个实体，其中 3 个是新召的）。接着的一轮里自测挑“新召的村民、牛、僵尸”时挑到了上一轮那三个还在死的，20 拍后它们从沙盒的服务端上消失，检查报“找不到”（第 250 轮）。现在只挑活着的。
- 召在方块里的实体会掉血，每 10 拍 1 点，人没着火。第 252、260 轮：自测把僵尸召在测试点西边四格，那里留着以前场景放下的金块和铁块，它站在金块里、头在铁块里，按键时屏幕上它已经是 19/20，沙盒的服务端里照样每 10 拍掉 1 点。是测试世界的事，不是沙盒的：两边一个速度。自测现在召唤之前先清空那两格，并查按键时三个都是满血（`told-ones-whole`）。

### 9.12 按键：按住时的连发

六个阶段合并之后第一次亲手试（2026-12-13 晚），按住键稍久的那几次进入都被取消，报“unknown reason”。对着字节码查到的是下面这些，改法在 `OlelandClient.handleKeyPress`。

| 位置 | 1.21.11 的事实 | 用法 |
|---|---|---|
| `KeyboardHandler.keyPress` | 没开界面的事件，不是调试键用掉的，一律 `KeyMapping.set(key, true)` 再 `KeyMapping.click(key)`：按下和键盘连发一视同仁。松开的事件是 `KeyMapping.set(key, false)`。开着界面时普通按键绑定不被点击 | 按住键超过系统的重复延迟（半秒上下），绑定每一拍都可能被“点击”好几次。现在一拍里把点击都取走，只有上一拍末键是松着的才算按下一次 |
| `KeyMapping.click(Key)` | 给所有绑着这个键的映射的 `clickCount` 加一；`consumeClick()` 取走一次 | 自测用 `setDown(true)` 加 `KeyMapping.click` 模拟手指按下，每拍末再点一次模拟连发（`SelfTest.holdSandboxKey`）；模拟的点击要在 `keepInputOut` 之后发出，所以排在拍末、模组自己的拍末回调之后 |

### 9.13 标签：沙盒的世界怎样读自己的标签，而不动真实服务器的

0.1.1 第一次拿到真实服务器上试（2026-12-13 21:49），后台准备了三次都失败，按键时报“无法打开沙盒：The sandbox world's data could not be loaded”。日志里原版的四个洞窟雕刻器（`minecraft:cave`、`cave_extra_underground`、`canyon`、`nether_cave`）都读不出来：`Missing tag: 'minecraft:overworld_carver_replaceables' in 'minecraft:block'`（`nether_cave` 要的 `nether_carver_replaceables` 也是）。那台服务器没有这两个方块标签。开发客户端连的本机测试服什么标签都有，所以 1700 多项检查从没见过它。下面是为此用 `javap` 核对过的 1.21.11 的位置。

| 位置 | 1.21.11 的事实 | 用法 |
|---|---|---|
| `WorldLoader.load` | 一开头 `TagLoader.loadTagsForExistingRegistries(resourceManager, access.getLayer(STATIC))`：给游戏自带的那层静态注册表从世界的包里读标签，交回 `List<Registry.PendingTags<?>>`。`TagLoader.buildUpdatedLookups(access, tags)` 拿它们做查找表，世界生成的注册表和维度的注册表都对着这套查找表读；`ReloadableServerResources.loadResources(..., tags, ...)` 也带着它们，配方、战利品表和附魔这些读的时候用的查找表里同样是它们 | 0.1.1 在这里对沙盒的加载交回空表。查找表于是就是注册表本身，而客户端在服务器的世界里时，注册表里绑的是**那台服务器**同步过来的标签：服务器没有的，沙盒的世界就读不出来。自测里把测试服伪装成没有这两个标签，旧代码上报的就是同一句（第 280 轮） |
| `TagLoader.loadPendingTags`（私有） | `new TagLoader(TagLoader.ElementLookup.fromFrozenRegistry(registry), Registries.tagsDirPath(key))`，`load`、`build`、`wrapTags` 成一个 `LoadResult`；一个标签也没有的不给，否则 `registry.prepareTagReload(result)` | 不照抄这一段：沙盒照原版读，Fabric API 对标签文件的规矩（`fabric:remove`）和别的模组挂在 `TagLoader` 上的钩子都照旧生效，只对读出来的东西做文章 |
| `MappedRegistry.prepareTagReload(LoadResult)` | 注册表得是冻结的，否则抛 `Invalid method used for tag loading`。每个标签：`frozenTags` 里有就沿用那个集合，没有就 `createTag`——一个新的 `HolderSet.Named`。集合装进一个 `ImmutableMap`，内容另装一张表，一起交给匿名的 `MappedRegistry$3` | `frozenTags`（一个 `IdentityHashMap`）里只有冻结时已经绑着的标签，和被别的标签文件引用过、经 `getOrCreateTagForRegistration` 登记过的。客户端收服务器的标签包时其余的都是新造的。所以沙盒读出来的标签集，绝大多数是**新的、没绑定的** |
| `MappedRegistry$3`（`Registry.PendingTags`） | `lookup()` 是 `MappedRegistry$2`：拿标签键到那张 `ImmutableMap` 里取集合。`apply()` 做三件事：每个集合 `bind(pendingContents.getOrDefault(key, List.of()))`；`allTags = TagSet.fromMap(pendingTags)`；`refreshTagsInHolders()`。字段 `val$pendingTags`（声明的是 `ImmutableMap`，不是 `Map`）和 `val$pendingContents` 是包私有的 | 这三件事就是原版“把一个世界的标签写进游戏注册表”的全部。第一件要做，后两件不能做 |
| `HolderSet.Named` | 造出来 `contents` 是 null，`isBound()` 为假；`contents()` 在 null 时抛 `IllegalStateException: Trying to access unbound tag …`。`bind(List)` 是包私有的，外面能调的只有 `HolderSet.emptyNamed` 造一个空集 | 第 285 轮故意不给新集合绑内容：接管时沙盒的连接就断了，报的正是这句（`minecraft:item / acacia_logs`）。连什么标签都有的测试服都过不去，所以新集合必须绑上。新集合没人持有，绑上它不动真实世界一根毫毛 |
| `ReloadableServerResources.updateStaticRegistryTags()` | `postponedTags.forEach(Registry.PendingTags::apply); postponedTags.clear()`。按名字搜遍 jar，调它的只有 `WorldLoader.method_42097`（在游戏线程上）和 `MinecraftServer` 的构造函数 | 交回去的每个 `PendingTags` 外面包一层，`apply()` 什么都不做，就没有别处会写了 |
| `ByteBufCodecs.holderSet(registryKey)`（匿名的 `ByteBufCodecs$31`） | 写：`set.unwrapKey()` 有值就写 `VarInt 0` 和标签名，否则写 `size + 1` 和每个成员。读：读到的数减 1 是 -1 就读标签名，`buf.registryAccess().lookupOrThrow(registryKey).get(tag).orElseThrow()`，注册表里没有就 `NoSuchElementException`。配方里的材料、物品 `tool` 分量里的方块集合走这个编解码器 | 原版里服务器先把标签同步给客户端，名字总找得到。沙盒的标签包客户端是丢掉的（要保住真实服务器的那一套），所以服务器没有的标签，沙盒不能按名字发，要发它装的内容。第 283 轮就是在这一步断的线：`recipe_book_add` 里的 `#minecraft:planks` |
| `MappedRegistry.get(TagKey)` | 查 `allTags`，每次 `apply()` 都整个换掉 | “客户端有没有这个标签”查的就是这里：游戏自带的注册表，也就是真实服务器说的那一套 |
| `MinecraftServer.registryAccess()` | 交回一个 `RegistryAccess.Frozen`，是 `ReloadableServerResources.fullRegistryHolder` 里那一份：注册表本身。带着挂起标签的查找表只交给各个监听器（`RecipeManager` 这些）去读数据，不从这里出 | 在沙盒的服务端上问“世界是按什么读出来的”，不能问它。第 294 轮这样问 `#minecraft:dirt`，答的是游戏注册表里的内容，也就是真实服务器的，和沙盒怎么读的无关。要问就从沙盒里读出来的东西问，例如配方的材料（`sandbox-reads-the-servers-tags`） |

改法在 `sandbox/TagsApart`，`WorldLoaderMixin` 对沙盒的加载把原版读出来的每个 `PendingTags` 交给它：

- 没绑定的集合绑上内容。内容优先取**游戏注册表里这个标签此刻装着的**：服务器告诉过客户端的标签，沙盒里装的就是服务器说的那一份，和 0.1.1 一样；服务器没有的标签才装沙盒自己的包读出来的那一份数。
- 已经绑着的集合不动。
- 包一层，`apply()` 什么都不做：`allTags` 不换，真实世界手里的集合还是原来那些。
- 读出来的每个集合记进一张弱引用的身份表。`HolderSetPacketCodecMixin` 包住 `ByteBufCodecs$31.encode` 里的 `unwrapKey()`：要写的集合在这张表里、而游戏的注册表里没有这个标签，就当作不是标签的集合，原版的写法会把成员一个个写出去。
- 接管的路上沙盒的连接断了，`SandboxSession.advance` 当拍就报“The sandbox's connection was closed …”，不再等到进入超时的一分钟（第 283 轮等了 1201 拍，第 287 轮 24 拍）。

两个 accessor 的类型要照着字段声明的写：`@Accessor` 按**名字和类型**一起找，`val$pendingTags` 声明的是 `ImmutableMap`，写成 `Map` 找不到，客户端一连服务器就报协议错误断线（第 282 轮，`InvalidAccessorException: No candidates were found matching val$pendingTags:Ljava/util/Map;`）。`audit-mixins.py` 原先只对名字，现在类型也对，重载和桥方法也逐个读。

还没有覆盖的：NBT 里按名字写的标签（`HolderSetCodec`，例如物品分量、方块实体数据里的）走的是另一条路，沙盒发给客户端时没有改；原版的数据包里没有见到这样的写法，只验证过按编解码器走的那一些。

### 9.14 Fabric API 的配置 addon 和服务端自己说的话：核对过的位置（2026-12-14）

0.1.2 的分支上，自测有一轮在退出沙盒时把下一个正在登录的沙盒弄丢了（第 275 轮），另有骑矿车那一轮的第一拍命令不灵（第 279 轮）。两处的根因都是把原版或 Fabric API 的某一句话错当成了别的意思。下面是用 `javap` 对着 1.21.11 和 `fabric-networking-api-v1` 5.1.6 核对过的事实。

| 位置 | 事实 | 用法 |
|---|---|---|
| `ClientHandshakePacketListenerImpl.handleLoginFinished` | 开头**没有** `ensureRunningOnSameThread`，整个在网络线程上做（本地连接是 `Netty Local IO #n`）：造 `ClientConfigurationPacketListenerImpl`，换入站协议，发 `ServerboundLoginAcknowledgedPacket`、品牌和客户端信息 | 造监听器的那一步 Fabric API 的 mixin 就把配置 addon 记成“当前的”。所以下一个沙盒的登录一开头，那个静态的 addon 就是它的 |
| `ServerLoginPacketListenerImpl.finishLoginAndWaitForClient`、`handleLoginAcknowledgement` | 前者在处理 `ServerboundHelloPacket` 时就发 `ClientboundLoginFinishedPacket`；后者造 `ServerConfigurationPacketListenerImpl` 并调 `startClientVerification()`，都不经过服务端自己的线程 | 自测把沙盒服务端的线程顶住，登录的前几步照走不误（第 309 轮）。要让登录停住，得拦在网络线程上 |
| `ServerConfigurationPacketListenerImplMixin.onClientReady` | 注在 `startClientVerification()` 的开头。第一次：`ServerConfigurationNetworkAddon.startConfiguration()` 见状态是 `NOT_SENT`，就发**配置阶段**的通道登记和一个固定编号的 ping，状态变 `SENT`，取消原版的调用。客户端的登记到了，状态变 `RECEIVED`，再调一次 `startClientVerification()` | 原版自己的配置任务要等客户端的登记到了才开始 |
| `ServerConfigurationConnectionEvents.BEFORE_CONFIGURE` | 在第二次 `onClientReady` 里发，这时客户端的登记已经到了、原版和 Fabric 自己的配置任务还没开始（`preConfiguration()`，随后才是 `pollEarlyTasks()`）；在**那条连接的网络线程**上发，每个连接只发一次 | 第 275 轮那个窗口就在这里：服务端说完了配置阶段的通道，还没说游戏阶段的。自测在这里把下一个沙盒的服务端顶住（`holdTheNextsServer`），退出落在窗口里就必现 |
| `CommonPacketsImpl$CommonRegisterConfigurationTask` | 一个原版的配置任务，`start` 时发**游戏阶段**的 `CommonRegisterPayload("play", …)`；它前面还有 Fabric 自己的版本和品牌两个任务（第 310 轮里窗口一开，头一个到的是 `c:version`） | 它说的话客户端都要用那个静态的配置 addon 去读。addon 被清掉，第一个到的包（第 310 轮是 `c:version`，第 275 轮是 `c:register`）就没人读 |
| `ClientNetworkingImpl.lambda$clientInit$3` | 配置阶段 `c:register` 的全局接收器。第一句就是 `getClientConfigurationAddon()`——**静态**字段。阶段是 `configuration` 的交给 `addon.onCommonRegisterPacket`，是 `play` 的先比版本号（`addon.getNegotiatedVersion()`），把服务端游戏阶段的通道记为待定，再回一句客户端的。addon 是 `null` 就在这一行抛 `NullPointerException` | 所以只清“自己那条连接的 addon”还不够看：离开沙盒时 Fabric API 手里的配置 addon 是**下一个沙盒的**，一个都不能动 |
| `AbstractChanneledNetworkAddon.handle` | 处理器抛了异常：先记一行 `Encountered exception while handling in channel with name …`，然后**原样再抛**。网络线程上的异常走到 Netty 那里，连接以 `Internal Exception: …` 断开 | 0.1.2 之后沙盒的连接在路上断了会当拍报出来，所以第 310 轮是“连接断了、备下一个失败”，而不是第 275 轮那种卡到进入超时 |
| `ClientConfigurationNetworkAddon.handleComplete` | 注在客户端处理 `ClientboundFinishConfigurationPacket` 的开头：发 COMPLETE 和 READY 两个事件，然后把那个静态的配置 addon 清成 `null` | 正常登录里 addon 是这样被清掉的；沙盒退出时要清的是“自己那条连接的”，靠 `AbstractChanneledNetworkAddon.connection` 分辨（`FabricAddonAccessor`） |
| `ClientNetworkingImpl.setClientPlayAddon` | `addon` 不是 `null` 而静态的配置 addon 还在，就抛 `IllegalStateException` | 另一个沙盒正在配置时，离开手上的沙盒不能顺手把游戏阶段的 addon 换回真实服务器的；好在读它的那个方法被 Oleland 的 mixin 接管了，而留下的那个会在手上的连接断开时被 Fabric 自己清掉 |
| `ServerPlayer.startRiding(Entity, boolean, boolean)` | 见 9.7 的第四条：坐上去之后服务端自己说一句位置 | 就绪的话改成了 ping |
| `ServerGamePacketListenerImpl` 里说位置的地方 | `teleport(x, y, z, yaw, pitch)` 只在 `handleMovePlayer` 的三处和 `updateAwaitingTeleport`（等服务端的传送确认每 20 拍再说一遍）被调；`tick()`、`tickPlayer()` 不说位置 | 骑乘时多出来的那一句不是这里来的，是 `startRiding` |

还没有覆盖的：别的模组若在配置阶段做自己的握手（比如等服务端回一句话），它读的也是同一个静态 addon；这里只验证了 Fabric API 自己的那几样。

### 9.15 沙盒服务端的一生和它的崩溃、不许两个服务端的模组：核对过的位置（2026-12-14）

0.1.3 的正式包放进带着 93 个模组的副本里直接启动（第 327 轮），后台备着的那个沙盒的服务端一启动就崩，还把一份崩溃报告写进了游戏的 `crash-reports`；随后新加的自测又造了一次“玩家在沙盒里时服务端崩溃”，玩家并没有回到真实世界（第 328 轮）。下面是用 `javap` 对着 1.21.11、`fabric-lifecycle-events-v1` 2.6.15 和 Xaero 的 `xaerolib` 1.7.1 核对过的事实。

| 位置 | 事实 | 用法 |
|---|---|---|
| `ServerLifecycleEvents`（Fabric 的 `MinecraftServerMixin`） | `SERVER_STARTING` 注在 `runServer` 里调 `initServer()` 之前，在 try 之中；`SERVER_STARTED` 在它之后。`SERVER_STOPPING` 注在 `MinecraftServer.stopServer()` 的开头，`SERVER_STOPPED` 注在它的结尾 | 处理器在 `SERVER_STARTING` 里抛的异常走原版的崩溃路径。`SandboxServer.stopServer()` 整个替换了那个方法又不调原版，所以 Fabric 的两个停止事件原来对沙盒的服务端一次都不发：模组在启动时为它登记的东西从不被收走。现在由 `stopServer()` 在开头和结尾自己发（`saidToTheMods`），处理器失败只记一条警告，不许它挡住停服 |
| `MinecraftServer.runServer` 的 `catch (Throwable)` | 记一行 `Encountered an unexpected exception`，造报告、填系统信息，把它存到 `getServerDirectory()/crash-reports`，调 `onServerCrash`，把 `stopped` 置真，然后 `stopServer()`、`onServerExit()` 各一次，方法就此返回（不再抛）；外层 `finally` 只管正常的那条路 | 崩溃路径里 `stopServer()` 只调一次，所以两个停止事件各发一次 |
| `IntegratedServer.getServerDirectory()` | 返回的是游戏的目录 | 沙盒服务端的崩溃报告原先落在游戏的 `crash-reports` 里，启动器把它当成游戏崩溃。现在 `MinecraftServerMixin` 把 `runServer` 里那一次 `CrashReport.saveToFile` 对沙盒的服务端拦下（原版随后记“无法保存”），报告的全文由 `onServerCrash` 写进日志 |
| `IntegratedServer.onServerCrash` | `Minecraft.delayCrashRaw(report)`，客户端跟着崩 | `SandboxServer` 早已替换它；现在说的话分两种：有人在沙盒里，记 ERROR，并在那一拍里把玩家送回真实世界、聊天栏说明原因；没人在里面，记 WARN |
| `Connection.channelInactive` | 只调 `disconnect(Component.translatable("disconnect.endOfStream"))`；`handleDisconnection()` 只有人调 `Connection.tick()` 时才会被调（连接已断、尚未处理） | 沙盒的连接没有人 tick。Oleland 靠 `handleDisconnection` 上的 mixin 知道它断了，而 `SandboxSession.advance()` 原先只在登录的路上才去看连接通不通，接管之后就不再看：服务端崩了，沙盒在客户端里还开着（第 328 轮）。现在接管期间每一拍看一次，断了就带着原因回到真实世界 |
| `xaero.lib.common.config.server.ServerConfigManager.setServer`（`xaerolib` 1.7.1） | 在 `ServerLifecycleEvents.SERVER_STARTING` 里被调：手里已经有一个服务端、而它还在运行（`method_3806`），就抛 `IllegalStateException("Multiple servers running at once is not supported!")` | 装 Xaero 的小地图或世界地图时，“用着沙盒的时候就备下一个”永远备不成。现在装了 `xaerolib`、`xaerominimap` 或 `xaeroworldmap` 就不并着备；别的模组，第一次在沙盒接管期间启动失败就发现（`DidNotStart`，不计入三次失败）。之后下一个沙盒的世界数据照旧提前备好，只是它的服务端等前面那些都结束了才启动（`Pending.startOnlyWhere`，每 25 毫秒问一次 `SandboxSession.noServerBeside`，至多等 10 秒） |
| `ServerCommonPacketListenerImpl` 在停服时的断开 | `PlayerList.removeAll()` 关掉每个玩家的连接 | 服务端的 tick 循环已经结束时没有人再调 `Connection.tick()`，所以服务端那边不记“lost connection”；客户端要靠自己发现连接断了 |

还没有覆盖的：别的模组在 `SERVER_STOPPING`、`SERVER_STOPPED` 时做的事千差万别，带着 93 个模组的副本里只验证过“发出去没有坏事”；沙盒的服务端卡住不崩（tick 超过 `max-tick-time`）时是什么样，没有试过。

### 9.16 真实服务器同步、Servux/NEB 兼容与映射传送（0.3.0）

| 位置 | 1.21.11 / 依赖版本的事实 | 用法 |
|---|---|---|
| `net.fabricmc.fabric.impl.networking.PayloadTypeRegistryImpl` | `PLAY_C2S` / `PLAY_S2C` 的 `packetTypes` 是私有 `HashMap<Identifier, CustomPacketPayload.TypeAndCodec<B, ? extends CustomPacketPayload>>`；Fabric 的正常 register 重复 id 会抛 `IllegalArgumentException` | `PayloadTypeRegistryImplAccessor` 以擦除后的 `Map<Identifier, TypeAndCodec<?, ?>>` 读取该字段；所有模组注册完后的首个客户端 tick 把 `servux:entity_data` 原 codec 包进 `ServuxCodec`，保留原 codec 的对象 |
| NEB 1.0.4+1.21.11 `AggregatedDecodePacket.decodeCustom` | 直接从 `PayloadTypeRegistryImpl.PLAY_S2C/C2S.get(type)` 取 codec，把 `RegistryFriendlyByteBuf` 切片传给 `decode`；`AggregatedEncodePacket.encodeCustom` 同样直接取 codec 编码 | 只 mixin 原版 `CustomPacketPayload$1` 不够；必须改 Fabric 注册表，否则 NEB 路径仍调用 MiniHUD 的旧 codec |
| `ClientboundPlayerInfoUpdatePacket` | `actions` 与 `entries` 是私有 final 字段；构造器从不带服务端玩家集合生成空 `entries`；`entries()` 返回的列表不保证可变 | `PlayerInfoUpdatePacketAccessor` 用 `@Mutable @Accessor("entries")` 替换新包上的列表；过滤掉本玩家条目后再交给真实 listener，原包仍进延迟队列 |
| `ClientboundPlayerInfoRemovePacket` | 是带 `profileIds()` 的 record，公开构造器接受 UUID 列表 | 过滤本 UUID 后按需构造新包 |
| `CommandSourceStack.withPosition(Vec3)` / `withRotation(Vec2)` | 返回新的命令源对象；`withSuppressedOutput` 只抑制 `sendSuccess`/`sendFailure`，不会自动阻止聊天命令的广播 | 本地镜像指令使用冻结真实本体的坐标与朝向，根命令级排除聊天/视觉回执类命令，避免相对坐标与重复回执 |
| `ChunkMap.markChunkPendingToSend(ServerPlayer, LevelChunk)` | 不把区块放入待发队列就不会给玩家发送后续该区块的更新，因为服务端只向“已收到整块”的玩家发变更 | 平时取消沙盒快照区块；真实新地形、以及映射传送后重新需要的快照区块放行，其余仍取消 |
| `ClientboundLevelChunkWithLightPacket` 的 `getChunkData().getReadBuffer()` | 同一缓冲区稍后会由真实 listener 再读一次 | `WorldSnapshot.addFromPacket` 保存并在 finally 恢复 `readerIndex`，使复制与上屏都得到完整区块 |
| NEB `PacketAggregationPacket.handle(Connection)` | 解压后通过 `connection.getPacketListener()` 直接调用成员包的 `Packet.handle`，绕过正常 `PacketProcessor` 入口；生产环境处理器名为中间名 | `Neb.hear` 暂时把连接上的 listener 换成只实现 `ClientGamePacketListener` 的动态代理，按“一个 `Packet` 参数且返回 void”识别成员处理器，再交回 `SandboxSession.dispatch` |
| NotEnoughBandwidth zstd | `neb:packet_aggregation_packet` 包装的是该连接状态化 zstd 流的一帧；经 `Connection.send` 的真实/沙盒包必须保持原连接归属 | `toTheSandbox` 一律放行已生成的 NEB wrapper 和 `neb:*` 自身控制载荷；沙盒连接上的 NEB 握手丢弃，真实聚合包用真实连接拆包，保持上下文一致 |
