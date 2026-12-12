# 1.21.11 移植核对记录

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
| `WorkshopPacketMixin` | `PacketProcessor$ListenerAndPacket.handle` 里对 `Packet.handle` 的调用 | ✔ | 原样移植，这是数据包闸门的核心 | M2 |
| `WorkshopPacketDecoderMixin` | `PacketDecoder.decode` | ✔ `decode(ChannelHandlerContext, ByteBuf, List)` | 原样 | M2 |
| `WorkshopPacketEncoderMixin` | `PacketEncoder.encode` | ✔ `encode(ChannelHandlerContext, Packet, ByteBuf)` | 原样 | M2 |
| `WorkshopConnectionMetadataMixin` | `Connection.channelRead0`、`channelInactive`、`handleDisconnection` | ✔ | 原样 | M2 |
| `WorkshopConnectionMixin` | `Connection.setupInboundProtocol` | ✔ `setupInboundProtocol(ProtocolInfo, PacketListener)` | 原样 | M2 |
| `WorkshopTaskMixin` | `BlockableEventLoop.execute`、`schedule` | ✔ `execute(Runnable)`、`schedule(R)` | 原样。注意 `schedule` 带泛型 | M2 |
| `WorkshopServerDisconnectMixin` | `ServerCommonPacketListenerImpl.onDisconnect` 里对 `MinecraftServer.halt` 的调用 | ✔ | 原样。防止本地服务端退出时连累真实会话 | M1 |
| `WorkshopCommonListenerMixin` | `ClientCommonPacketListenerImpl.onDisconnect`、`handleTransfer`，以及字段 `connection`、`serverCookies`、`seenPlayers`、`seenInsecureChatWarning`、`createDisconnectScreen` | ✔ 字段和方法都在。`createDisconnectScreen(DisconnectionDetails)` 在 1.21.11 是非抽象方法 | `@Shadow` 去掉 `abstract` | M2 |
| `WorkshopConfigurationDisconnectMixin` | `ClientConfigurationPacketListenerImpl.onDisconnect` | ✔ | 原样 | M2 |
| `WorkshopLoginListenerMixin` | `ClientHandshakePacketListenerImpl.onDisconnect`，字段 `connection` | ✔ | 原样 | M2 |
| `WorkshopPlayListenerMixin` | `ClientPacketListener.handlePlayerChat` 里的两个 `ChatListener` 调用；`handleConfigurationStart` 里的 `flushQueue()`；`handleSystemChat`、`handleDisguisedChat`、`handleDeleteChat`；`handleRespawn` | ✔ 全部存在 | 原样 | M2 |
| `WorkshopConfigurationMetadataMixin` | `handleConfigurationFinished` 里对 `Minecraft.getSingleplayerServer()` 的调用 | ✖ 1.21.11 的这个方法里没有该调用 | 删除 | — |
| `WorkshopLoadingMixin` | `LevelLoadTracker$WaitingForPlayerChunk.isReady`，字段 `player`、`level`、`timeoutAfter` | ✔ 是一个 record，`isReady()` 为私有方法 | 原样 | M2 |
| `WorkshopMinecraftMixin` | `Minecraft.exitWorldAndClose` | ✂ 1.21.11 名为 `destroy()` | 改方法名 | M1 |
| 同上 | `Minecraft.setLevel`、`clearClientLevel`、`setCameraEntity`、`setScreenAndShow`、`disconnect(Screen, boolean, boolean)` | ✔ | 原样 | M1 |
| `WorkshopMinecraftAccessor` | `Minecraft.singleplayerServer`、`pendingConnection`、`isLocalServer` | ✔ | 原样 | M1 |
| `WorkshopResourceRecoveryMixin` | `Minecraft.abortResourcePackRecovery` | ✔ | 原样 | M2 |
| `WorkshopGuiMixin` | `Gui.setScreen` | ✖ 1.21.11 的 `Gui` 没有 `setScreen`、`screen()`、`setOverlay` | 改挂 `Minecraft.setScreen`、`Minecraft.screen` 字段、`Minecraft.setOverlay` | M2 |
| `WorkshopIntegratedServerUiMixin` | `IntegratedServer.updatePermissionAndChatAbilities` | ✖ 1.21.11 的 `IntegratedServer` 不碰 `LocalPlayer` | 删除 | — |
| `WorkshopClientLevelMixin` | `ClientLevel` 的 `sendBlockUpdated`、`setBlocksDirty`、`setSectionDirtyWithNeighbors`、`setSectionRangeDirty`、`playSeededSound`、`playLocalSound`、`playPlayerSound`、`doAddParticle`、`createFireworks` | ✔ 除 `setSectionRangeDirty` 外都在 | 方法列表去掉 `setSectionRangeDirty` | M2 |
| `WorkshopLevelExtractorMixin` | `LevelExtractor` 的 `setSectionDirty(IIIZ)`、`setSectionRangeDirty`、`setBlocksDirty`、`setSectionDirtyWithNeighbors`、`setBlockDirty(BlockPos, boolean)` | ✖ 没有 `LevelExtractor` | 改挂 `LevelRenderer`，五个方法的名字和参数都一致 | M2 |

### 3.2 注册表标签（`SessionMetadata`）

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

## 5. 1.21.11 上不存在、需要换做法的东西

| 26.2 上有的 | 1.21.11 | 换成 |
|---|---|---|
| `IntegratedServer.updatePermissionAndChatAbilities(LocalPlayer)` | ✖ | 不需要，删掉对应 mixin |
| `handleConfigurationFinished` 里的 `getSingleplayerServer()` 调用 | ✖ | 不需要，删掉对应 mixin |
| `DataComponentLookup`、`Holder.Reference.components / bindComponents / areComponentsBound`、`MappedRegistry.componentLookup` | ✖ | 组件相关逻辑去掉 |
| `LocalPlayer.refreshChatAbilities()` | ✖ | 不需要 |
| `LevelExtractor` | ✖ | `LevelRenderer` 上的同名方法 |
| `ClientLevel.update()` | ✖ | 后台世界不要调用 `ClientLevel.tick(BooleanSupplier)`，因为它会读前台正在用的 `gameRenderer` 和 `screen`。只需要推进光照时，直接调 `getLightEngine().runLightUpdates()` |
| `ClientLevel.setSectionRangeDirty` | ✖ | `LevelRenderer.setSectionRangeDirty` |
| `Gui.setScreen`、`Gui.screen()`、`Gui.setOverlay` | ✖ | `Minecraft.setScreen`、`Minecraft.screen`、`Minecraft.setOverlay` |
| `Minecraft.renderFrame`、`Minecraft.exitWorldAndClose` | ✖ | `runTick`、`destroy` |
| 抽象方法 `createDisconnectScreen` | ✖ | 1.21.11 是普通方法 |
| `IntegratedServer` 构造器里的 `Optional<GameRules>` 参数 | ✖ | 7 参数构造器 |
| `LevelDataAndDimensions` 的其它构造器 | ✖ | `(WorldData, WorldDimensions$Complete)` |
| `EntityType.loadEntityRecursive` 接收 `EntitySpawnRequest` 的重载 | ✖ | 直接传 `EntitySpawnReason` |
| `ClientPacketListener.sendUnsignedCommand` | ✖ | `sendCommand(String)` |
| `Registry$1` 的外部引用字段 `this$0` | ✖ | 字段名是 `field_40939` |

## 6. 尚未核对的事项

以下各项属于后面的里程碑，到时再核对并补进这份记录。

- 快照写入临时存档时的细节：高度图、计划刻、生物群系调色板的序列化入口（M1、M3）。
- `SessionMetadata` 里注册表标签副本在 1.21.11 上的具体数据流（M2）。
- 单人路线里原 `IntegratedServer` 与客户端的暂停、局域网广播之间的耦合（M4）。
- 26.2 与 26.3 两个节点的差异（目前只有 1.21.11 节点是激活的）。
