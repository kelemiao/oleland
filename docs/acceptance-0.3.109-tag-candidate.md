# 0.3.109 · 私有原生 tag 集合候选与有限兼容验收

受测源码 `d897e6ec7ba31f99d11619879307da5c24e623b5`，正式客户端 SHA-256 `0166ab58541f576a9c590b6735036bd2e0ad2c9f13e72cbb5fd3020d1ee9932d`，自测客户端 `020eef127f5ec8b0be52557b2747d275b4cc40e9f433f0037163c02913caa937`。正式分发与自测包逐产品条目核对一致（1749 类、162 资源；136 个自测专用类）；四个分发包构建完成。本记录是独立开发候选，不能把上版完整门槛迁移为本版已经重跑。

## 真实差异与修正

0.3.108 独立 ViaProxy 有界场：真实 26.3 后端的工作台 tag 映射到旧原版 1.21.11 时，四个 ingredient 均真实包含 12 个完整旧原版木板键外加重复 birch_planks。源原版 26.3 数据表新增 poplar_planks。仅记录实际原生 holder 键的诊断自测改动未碰产品字节或原检查条件，原失败结果 SHA `b7852d18da9ebaf75cdf892b442df36b69a93b4533ecfd6c909b8e6aa4d2a374`。

0.3.109 仅在 `TagsApart` 为新建未绑定的私有沙盒 pending tag 绑定成员时规范集合：对应实际原生 registry lookup 核对每一 key 与 holder 对象一致，按首次出现顺序合并同一原生 holder，拒绝未绑定/无 key/错误 registry/非原生 owner 对象；已绑定的真实来源 tag、真实 registry 和原生协议保留不动。不添加木板、不猜测未知来源、不重建原坐垫。自测仍要求原数量 12/12，另加强实际全键集合相等及 native 身份正负控制。

## 当前候选实机

| 场景 | 结果 | 证据 SHA-256 |
| --- | --- | --- |
| 无 Sodium 原版 | **45/45 PASS**，八项原生 renderer/亮度/重载/返回门保持；新实际 duplicate 顺序/身份正负门通过，工作台预热、两次接管均 12/12 且逐键相等，独立来源核对及干净退出。 | `5189e5d5da26e2b00c86ab7b98a4368a00c32e2ab7302b29a9bf1685af274abd` |
| 独立 ViaProxy 原座椅能力 | **确认不可观察**：后端红坐垫实际透过代理只成为客户端原生 TEXT_DISPLAY，同 UUID 原红坐垫来源前后保持。功能仍 false，能力限制证明 true，errors 空。 | `ab7679ce8aa868a96269bf9b74ce00a7b8ef5167f5962dfc439b8f13cfbf5a7a` |
| 独立 ViaProxy 有界实际场 | **15 正检查，仍失败**：实际全 12 木板 key、原数量门、新负对照成功，真实 300ms 进入接管。随后本地原生 Netty 解码 `clientbound/minecraft:recipe_book_add` 失败；按正常保护自动回真实来源，测试因无现行沙盒失败。三个实际 JVM 均退出 0、384 次监控、无观测违规、专属进程组已空。 | `57ce534505fc11d0f44c7c1902b2f02fcdd7958ab6351fe5bf06e9524c144d01` |

重复 tag 成员缺陷已经在同一实际代理拓扑中越过原失败门，且原版范围回归完整；独立代理**整场功能仍未通过**，不得将 recipe book、文本展示编辑/返回、红坐垫骑乘或全部兼容性标记为完成。没有继续扩展此候选的其它产品改动。参照 [0.3.108 实测验收](acceptance-0.3.108.md) 的其余独立门槛及历史证据。

## 后续 recipe book 缺失名确证（仅诊断，不是产品修正）

同一个 0.3.109 正式及自测包、同一可观察来源条件。另一个独立旁路测试模组只记录实际原生 holderSet codec 和来源 registry；保留原观察模组内容，增加三类诊断与 mixin 配置，不改变产品字节、原检查条件或网络规则。证据 SHA-256 5911dd78620a550bcccead85253e63365fd94f58bd8904deb34409a39f2c8e7d。

实际日志证实同一真实 target registry 已被私有编码所有权注册，与同一实际捕获来源 item registry 相连。第一次编码 minecraft:planks 时来源确有 tag、采用名称；进入后真实 recipe_book_add 编码时同一私有 set 仍实际拥有完整 12 个旧版合法木板 holder，来源却已无 minecraft:planks，编码仍采用名称。收到方同一来源 registry.get(TagKey) 为空后由原版 holderSet decoder 抛 NoSuchElementException；不是缺木板值或错误的公网连接。该诊断同样真实失败（15 个正检查），三个实际 JVM 正常退出、采样无违规，证据 verdict SHA-256 3c10e1935ed6f71b742b8177c39628163febe82dec9df7dcc73ae4224f1301ea，真实日志 SHA-256 62da8941a53c21aec3505732a61a34f2ae959bb17c5a0ffa13c006b441c505b2。

后续设计边界：只在确切已取得所有权的私有 target 编码器，以实际捕获来源的当前 tag 可读性及 epoch/真实 holder ID 对齐确认该 tag 的表示方式；名称已不存在时可用完全合法的实际地方 holder 列表，不改变来源 registry、其他连接、已退役 target 或未知值。须有真实来源在加载后移除/变化 tag 与错 target/正常名 tag 的原生序列化正反控制，并复跑独立代理。此次没有实施该后续产品改动，0.3.109 整体代理场仍未通过。
