# Source dimension ownership (Minecraft 1.21.11)

The replay host is a loaded-terrain snapshot, not a copy of the upstream server's world generator. An arbitrary source dimension is never remapped to the Overworld. A nonstandard source key or registered type disables automatic warming and ordinary entry. The client command `/oleland dimension-snapshot` explicitly opts in once for the exact current client world and listener. A view change before takeover invalidates it. Native game rules, generated terrain outside the snapshot, remote plugins and hidden dimension logic are not implied by this command.

The host builds its real `LevelStem` using the source world key and registered dimension type. If the source type is unkeyed, only an exact vanilla network-form match is accepted. An isolated source-type resource overlay may be emitted into a recording-owned directory. After native reload and again on the actual native server level, the host checks type key, serialized network form, and snapshot-generator identity. A different staging dimension holds the player until entry. Missing keys, mismatched types or generators fail before the native world is published.

**Native acceptance:** run `selftest/run-selftest.ps1 -Scenario dimension -FreshServer` in an isolated test checkout with a previously accepted loopback EULA. The runner selects a new, unique test world with the versioned `oleland:layout_probe` test datapack. It keeps the original vanilla dimension-change and return checks, then travels on the real server to a separately keyed, vanilla flat/caves source. It checks ordinary entry refusal, one-shot command entry, the real host key/type, two negative host/generator identity probes, a local block edit, and a clean return through the original listener without changing that source block. An unrun fixture is not acceptance evidence.


## Integration evidence by increment

| Increment | Implemented | Evidence at handoff | Still required before marking accepted |
| --- | --- | --- | --- |
| 04 | Generation-bound, once-only native packet dispatch and warm/hold/live routes | 106 lightweight checks; production and native packet fixture compiled | Re-run actual sync entry/return with the installed 04+ candidate, including the added packet assertions |
| 05 | Owned registry export leases, true native-apply epochs, conservative multi-process recovery | 29 original registry checks including two real JVMs and native OS locks; the actual pack selection assertion compiled | Confirm the actual server selected its own native registry pack during entry/return on this candidate |
| 06 | Same-key native source dimension/layout and one-shot loaded snapshot; strict namespace and registry-scoped paths | Production, test datapack and native test fixture compiled/parsed; 50/50 registry checks including 18 invalid scope names rejected before any write, two real JVMs | Run the fresh dedicated vanilla dimension scenario through a real client, including ordinary refusal, both host mismatch refusals, block edit and exact return |

The 104 native sync run predates all three of these increments; it does not certify the later code. No matrix here asserts support for arbitrary remote world generation or hidden mod mechanics.


**Return-callback regression queued with the same fresh scenario:** after returning to the fixture Overworld, open an additional real sandbox. A test-only real screen replaces its controller from Minecraft's own `Screen.removed()` callback while the outgoing world is being restored. The test expects the callback's pose to survive, the original link to retire, and the original source listener to remain installed. The dedicated native test is not yet accepted until its named checks appear in the actual result file. Lightweight display ownership checks: 59/59 (including sticky loss for listener, level, player and controller separately).

A second positive control repeats the entire custom-source trip for the separate source world `oleland:typed_layout_probe`, registry type `oleland:fixture_caves`. The runner reads the selected local vanilla server archive and materializes an isolated, namespaced data-pack type with logical height 320 instead of the builtin caves' 384. Both the source client and actual native host must report the expected key and logical height, not just identical dimension bounds. Requiring the original builtin 384 on the first leg catches a cut-and-paste success. These checks are pending until a combined candidate reports both controls in a real server/client run.
