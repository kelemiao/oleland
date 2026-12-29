# Native server work ownership (0.3.106 development; not 104/105 evidence)

A session binds one exact MinecraftServer returned by its real execution backend. NativeWorkLane owns permission to submit mutations; the original Minecraft executor still orders and executes every game operation. The gate rechecks host identity, the actual native thread and the single-use token on delivery. Retirement is immediate, clears queued closures and captured payloads, and never waits for the render thread or the game thread. A task that already began may finish on the same disposable host, never against a successor.

| Production path (SandboxSession) | Native work on the original host |
| --- | --- |
| login | temporarily accelerate exchanging login packets |
| beginTakeIn | capture difficulty, acquire landing ticket and accelerate entry |
| makeTheMirrors; finishMakingTheMirrors | place first entity batch; take the actual sandbox player in |
| makeTheLateMirrors (two jobs) | place late entities; bind their relationships |
| finishTakeIn | refresh terrain and machine state, optionally release simulation |
| takeOverNow | remove obsolete native entities and refresh surviving mirrors |
| importTeleportMobs; maybeFinishRealTeleport | import destination entities; move native player to the authorized destination |
| withSandboxServer; mirrorTheCommandInTheSandbox | apply a real-world update; mirror an allowed command |
| fromReal (native advancements delta) | import completed progress for the owned sandbox player |
| alignTheWorld | set clock and weather on the session's actual native level |

These 14 submits are checked on both sides of their vanilla scheduling boundary. Existing landing, terrain serial, native input, and command-policy checks remain in place. In the prior implementation, the initial mirror batch, takeover removal, and clock/weather jobs were submitted with no retirement gate. No off-thread entity or game logic implementation was introduced.

**Acceptance:** the lightweight lane tests include exact native-host identity, duplicate deliverers, rejected dispatch, deliberate wrong thread, twenty deterministic retirement races, payload release, and one already-running mutation. The isolated `dimension` client fixture uses the session's production gate to verify the actual thread, level and snapshot generator and then verifies that the retired gate refuses work. This latter game fixture requires a named 106 game run and is not a 105 green result.
Verified before merge: 87/87 standalone assertions including 20 deterministic races; Java 21 production and native test fixtures compiled against Minecraft 1.21.11. The combined 106 game run remains pending.

## What “independent” does and does not establish

The production `NativeConnectionDriver` now owns socket allocation, authorized handshake/HELLO, installing the actual play listener and retirement. `NativeWorldHandle`, `NativeRegistryPool` and `NativeDimensionPlan` own the source registry generation, disposable resource lease and the specific host world/type. `NativeDisplayDriver` owns which view can be borrowed, restored or denied; `NativePacketDriver` owns ingress decisions and single-use native callbacks. `NativeWorkLane` is the permission gate for the 14 server submits in `SandboxSession`; it does not run game rules.

Do not mistake those substitutions for a wholly new session implementation. `SandboxSession.beginTakeIn` and `takeOverNow` still capture and restore the actual Minecraft player, mirror entities, and apply snapshots; `fromSandbox`, `fromReal`, `show` and `returnToRemote` still use game-specific historical adapter code for individual packet and world operations. Remaining snapshot reconstruction, entity mirroring and compatibility adapters must be identified and separately tested before claiming all historical implementation replaced. Preserve Simulatica's MIT notice. Passing a game case is evidence of behavior, not evidence that unrelated source paths have a new owner.
