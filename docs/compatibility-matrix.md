# Real compatibility acceptance, 1.21.11

A pass always names the candidate and measured scope. A dev launcher, compile,
mock test, or re-audit of version 0.3.103 is not evidence that a new client passed.
The standard matrix covers named local configurations only:

| Profile | Actual fixture | Required evidence |
|---|---|---|
| Default | 1.21.11 Fabric Loader 0.19.3, full Fabric API, Carpet 1.4.194; Sodium 0.8.12-beta.3, Litematica 0.26.8, MaLiLib 0.27.12, Xaero minimap 26.4.2 and world map 1.44.2 | 20 creative + 20 survival with save/reopen/fault; native multiplayer 20 + tail; UI, export, Litematica, dimension, disconnect, routing, camera, redstone/piston/TNT, native sync, 3 separate 3800-entity runs at unchanged 100 ms gate, full 600 seconds soak with reload/transfer/kick. |
| Carpet extensions | Same native game, actual TIS 1.85.2 and GCA 2.11.3 build 50, Sodium and Xaero | Real installed extensions, Carpet bots, chunk ticking/unload, source preservation. Distinct profile from Litematica; not a claim that those upstream combinations coexist. |
| Via | Actual ViaFabricPlus 4.4.15; 1.21.11 (774) client to official 26.2 (776) server, Java 25 server | Translated sulfur native decoding, local 1.21.11 execution, real source block and inventory and return-to-source protocol. Not a native 26.2 or 26.3 client, nor all protocols. |
| Heavy mod packs | Same 94 third-party outer JARs without NEB, and separately with actual NEB 1.0.4 on client + server: native loader totals 233 / 237 | Real Servux 239 -> 241 block replies, no pending/wrong reads after 50 remote movements, actual 240 native machine ticks, return to unchanged source; NEB must log successful compression handshake, not merely be installed. |
| Independent servers | Native Fabric 1.21.11 bridge, official Paper 1.21.11 #133, Folia 1.21.11 #14 | Repeat their existing native archive/entry, regional owner, static and applicable active entry tests against the exact candidate and each branch's documented abilities. Do not promote archives, unsupported global phase, arbitrary plugin state, or real external online identity without direct evidence. |

Run only in a dedicated clone with previously accepted isolated EULA and reviewed
local fixture assets. One operator at a time owns the game desktop and measured
performance runs. Never use a real player profile or copy an actual world.
`compat-fixtures.json` pins exact SHA-256 multisets for default, Carpet and Via;
the official server JAR is pinned even with a custom mod set.

    python -B selftest/kernel/compat_matrix_test.py
    .\selftest\kernel\acceptance-matrix.ps1 -JavaExe $java21 -SourceCommit $commit
    .\selftest\kernel\acceptance-matrix.ps1 -JavaExe $java21 -SourceCommit $commit -Scenarios carpetplus
    .\selftest\kernel\acceptance-matrix.ps1 -JavaExe $java25 -SourceCommit $commit -Scenarios via26 -ViaServerJar $official26
    python -B selftest/kernel/compat_control_103.py <historical-repo> <new-output.json>

Stage each pinned fixture **in its own isolated client/mods directory** before
running; do not mix optional cases with an incompatible fixture. The first
command is a test of the gates only. Add `-Scenarios camera,carpet` for the
default optional cases. The unshortened release thresholds are 3 heavy
repetitions, 14 piston iterations, and 600 soak seconds. Lower counts or
`-CustomFixture` are exploratory and never constitute full acceptance.

The matrix re-enumerates tracked and nonignored untracked checkout files,
mod JARs, prebuilt JARs, server and Java bytes before/after each real case;
it refuses HEAD mismatches and dirty checkouts by default. If testing an
uncommitted candidate, explicitly specify `-AllowWorkingTree`; identify it by
its manifest sourceTreeId and never label it a committed release. Mod SHA
pins cover optional on-disk JARs; the native client log records the resolved
Fabric loader and actual loaded mods. A launch returning 0 is insufficient:
the exact unique output, native runner verdict, positive assertions and
actual game timing must agree; raw logs/results and failure verdicts remain.

The historical control auditor reads exact raw files and production JARs of
0.3.103. The re-audit includes the earlier entity-loss and 110 ms failures
and distinguishes earlier independent Fabric/Paper/Folia inputs from the
final embedded candidate. It is deliberately not a fresh game or new release
test. Unknown server-only mod state, different mod/Java/loader builds and
arbitrary third-party environments require additional named real controls.

The roadmap (M6) separately names server enchantments, ViaFabric + ViaBackwards,
ViaFabricPlus, and proxy-side transformations. Synthetic mapping cases do not
qualify. The archived 0.3.57 control for 1.21.11 to 26.3 (777) used ViaFabric
0.4.22 (+208 client, +207 server) and ViaBackwards 5.13.2. The client's embedded
ViaVersion was 5.13.3-SNAPSHOT, not the separately cached 5.13.2 JAR. This pair
had real red cushion/interaction and preserved mapped slab/stair drops on the
client side; where server translation discarded original color, only the white
fallback was confirmed. Server-side translation is not a standalone proxy test.
Native 26.x version builds and a universal bundle are explicitly deferred in
roadmap.md. Do not silently drop or mark green missing native/external controls.

Paired 233/237 runs from an isolated candidate checkout (under exclusive GUI
ownership) take an existing accepted baseline fixture; no player saves,
credentials or remote game servers are used. Both template worlds are generated
fresh; only synthetic stone103.nbt is imported. Pass --preflight-only to check
fixture hashes and classpath without launching a game. A preflight is not a pass.

    python -B selftest/kernel/compat_fullpacks.py --fixtures <baseline-repo>/build/kernel106 --java21 <java.exe> --assets <isolated-read-only-assets> --candidate <remapped-test-jar> --candidate-sha256 <reviewed-artifact-sha256> --commit <actual-head>

The case gate checks exact native terminal stages and named assertions. It rejects
early success even with some real checks (for example, either creative/survival
missing a handoff round, truncated UI, absent post-exit source proof or a
translated run without actual server protocol 776). Hash changes to the source
and artifacts are still fatal; Python's generated bytecode alone is ignored.

For the older translator, run the two topologies in sequence. Use an exact new
remapped harness from this checkout. Its test-only switch waits (bounded) for a
real item kit and actual decoded seat in a newly generated flat world, not
synthetic translations. A topology fails if those data are absent, the wrong
side handled translation, or return/interaction/drop checks are missing. The
server console independently records native item grants and original red NBT.

    python -B selftest/kernel/compat_via777.py --fixtures <baseline-repo>/build/compat055 --java21 <java21.exe> --java25 <java25.exe> --assets <isolated-assets> --server26 <official-26.3-server.jar> --candidate <remapped-test-jar> --candidate-sha256 <reviewed-sha256> --commit <actual-head>

Use --preflight-only to verify the original 666/667 raw controls and actual
translator binaries without executing the candidate. --side client/server tests
one specific arrangement, not the pair. No separate network proxy is claimed.

### 0.3.105: tested translation and rendering boundaries

The 1.21.11 (protocol 774) client and genuine 26.3 (777) server were tested
with three different translator placements. These are not interchangeable:

| Placement | What the old client actually received | What worked |
|---|---|---|
| Client ViaFabric + ViaBackwards | The red seat's supported translated state | Original red seat interaction, local red-item placement/use, and both mapped blocks' placement/pick/drop passed (44 checks). |
| Server ViaFabric + ViaBackwards | Known white falling-carpet representation, not the original colour | White fallback interaction and both mapped blocks passed (44 checks); red source colour cannot be claimed on this path. |
| Standalone ViaProxy 3.4.13 | An ordinary `minecraft:text_display` with the original entity UUID and position; no metadata packet for that entity carried a seat or colour during the observed connection | Connection, translated red inventory item and both mapped block items reached the client. The original already-placed seat was not reconstructed; the full seat case **failed**. Receipt of an inventory item alone does not prove placement or riding in this topology. |

The standalone observation started before the game login packet and ran to
disconnect. The server independently confirmed the original UUID, coordinate
and red colour after login. The client's text-display packet is not evidence
of a cushion: arbitrary text displays must not be recoloured, made rideable,
or converted into items. No per-entity warning is claimed, since the old
client cannot distinguish this representation from an ordinary text display.
A known server configuration may document the limitation without guessing
inside an unknown world.

The no-Sodium native renderer also passed all eight finite-edge checks:
nonempty visible GPU mesh, real block light 0 → 15 → 0, the sandbox's own
orphan-light rejection, a separately labelled vanilla listener control with
light but no terrain, fresh geometry after renderer reload, and an unchanged
original marker confirmed independently by the source server after exit.
An earlier fixture failure was preserved: the type registry's default value
was a pig when the optional MCedia mod was absent. The test now looks up
the exact key and reports “not installed” separately. A true installed media
entity must still remain on the client and absent from the sandbox server.
