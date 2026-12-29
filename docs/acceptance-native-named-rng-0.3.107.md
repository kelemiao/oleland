# 0.3.107 原生已观察命名随机流实际验收

实际统一源码 `efc784d37194a7a465764a374a21d32ceade319d`，
正式 Fabric bridge SHA256 `542375ca510a814d43ad0b5fa87d23d933f4b0542b52ddff277a139e38995718`，
专用 fixture SHA256 `51f68d6c6c0414e6d854e0a2656ff694a54b0434878fd7cb8cfa508e5f43faeb`。

本轮为六个独立1.21.11真正原生进程，全部新建合成回环世界，只复制已授权测试模板运行时及许可，不拷贝玩家或真实世界。入口 `selftest/kernel/named-rng-phase.ps1`。9项严格平台/计划刻格式断言与109项实际原版 RandomSequence codec/格式断言先通过；这不代替以下真实运行结果。

## 单一已观察原生命名流

原版 `minecraft:blocks/gravel` 实际运行 loot table 与真正随附 vanilla 数据经原版 codec 的 canonical SHA256 为
`1a7b3c4b6b2704024ddc868583cfe45564ebe3ebe67223c7df76783daff4c7cb`。仅源 fixture 实际执行37次原版 `Block.getDrops`（铁铲、实际砾石方块）使该流已存在并推进。正常目标 fixture **不初始化、不消费37次、不重置、不猜来源种子**，只执行之后同样的真实原版掉落操作；该流在目标拥有线程原生恢复、回读 VERIFIED，然后再开放推进。

| 进程 | 实际结果 |
| --- | --- |
| source | 含起点21实际帧，20刻各5次原版真实掉落，共100次，燧石7、砾石93；已存在命名流状态每刻实际推进。 |
| receiver | 相同初态21帧的命名流原生codec状态、捕获地形及待处理刻逐帧一致；相同100次实际掉落逐一相等（燧石7、砾石93）。 |
| mid | 来源第8刻状态接管，13帧和其后60次实际掉落逐一相同（燧石5、砾石55）。 |
| legacy | 移除实际档的命名流补充后，目标第一帧显示 unknown/没有命名流，不补成假的已观察值；首次实际使用才由真正的原版生成其新流。100次掉落燧石10/砾石90，与源相异17次，首个分歧第1刻第2次掉落：真实源燧石、缺流目标砾石。 |
| bad | 使用原样真实源档；目标加载确实改变生效原版砾石 loot table 的独立仅资源测试mod `oleland_rng_mismatch_fixture`。真实原生资源内容核验于 INSTALL 阶段拒绝 `source/target actual gravel table differs from shipped vanilla resource`，未开放控制。 |
| mixed | 使用同批真实归档，只剥离一个区块的已知命名流侧栏，目标 INSTALL 拒绝 `mixed named RNG state across chunk batch`，未开放控制。 |

2026-12-29 13:47:56.8206621–13:49:11.2080703 UTC+8，74.4秒，实际六进程全部PASS exit0；专属进程及端口 63481、63482、63483、63484、63486、63487 清场为0。实际原始日志 SHA256 `e276080a37ea55cd79e606f78cba002d6afaeb759c867ba385eecc12aedfb0e1`，START/END记录 SHA256 `85451630014afbc3482c5fbd187419160fe042057a43a5ae62f2588f1c5c9d7f`。另有统一构建identity及原始合成世界保留。

范围是已观察、原版 codec 无损且同真实 vanilla table 的这**一个**命名流和已验证原版消费者。未知原服、整个世界种子及随机刻、其它命名流、Gaussian缓存、独立实体/物品散落随机源或任意Mod RNG，仍不可由此推定等价。局部流水线和本机只读权威观察不扩大为任意完整远端状态接管。
