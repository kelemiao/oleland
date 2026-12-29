# 0.3.108: detached local sandbox after a real source disconnect

0.3.107 completed the 600.019-second stable interval, all 11 scheduled source events, return and transfer, but failed a required final kick check. Immediately after the actual source connection lost its peer, the local native host received an unknown/incomplete command for setblock and the local marker remained unchanged. Keep that original failure; don't qualify the previous long run as a full pass.

The previous authority checks used source-connection liveness both before and after native ownership transfer. This update separates the committed, correctly paired local native listener from source admission:

- A source must still be the exact original live connection during capture, handshake, admission and the actual native refresh fence.
- Only the actual disconnect callback of the old connection, with the committed native local peer and current local display lease, can detach. Ordinary local gameplay can then continue; it must never send to the dead source.
- Commands and chat remain local even with real-server sync enabled. Warm or unfinished entry, an unrelated connection, changed display/controller, wrong identity or a retired host cannot gain detached authority.
- Tests preserve the originating 600-second acceptance gate, strengthen genuine native host and source-routing assertions after kick and replace old private-field strings in the release harness with the real native packet codec, the typed chat accessor and exact native GUI/narration access.

Genuine current native testing and build hashes are recorded per candidate. A 30-second focused kick regression is not the full 600-second run.