# Native phase observation (first opt-in loopback deployment)

This is a separate, read-only feature, not a remote world migration protocol.
The ordinary embedded client/Servux path remains observation-only without server
authority. The source of this report is the genuine owning server thread.

## Explicit limited installation

A 1.21.11 Fabric source uses the ordinary Oleland Fabric bridge JAR. With no
diagnostic bridge ticket and no opt-in file, the source registers **no request
receiver**. The first reviewed deployment is intentionally restricted to a
server bound to 127.0.0.1 with a loopback peer. The server administrator opts in
one exact UUID with an ordinary, non-symlink file `oleland-phase-observe.uuid`
containing only that UUID. Production remote deployments, operators' policies,
account migration and other engines have not been certified by this test.
No automatic requests, no arbitrary query coordinates, no world mutations,
no RNG state, and no entity, inventory or block NBT leave the source.

From a real multiplayer connection outside the sandbox, explicitly run
`/oleland phaseprobe`. The client sends one nonce-bound request only if the
exact installed Fabric play listener exposes the channel. A result is scoped to
that same actual connection, addon, dimension and player-centered chunk;
expired results and unsolicited or wrong-nonce replies cannot replace it.
The report is an actual server-time queue digest and counts, not an archive
or cryptographic attestation about a malicious server.

## Source evidence

At most one request from the explicitly permitted player every 40 server
ticks. The owner services pending requests at END_SERVER_TICK, then rechecks
the exact player/connection/center and authorization. All 3x3 chunks must
already be loaded and ticking; no chunk tickets or loads are requested.
Read live native block/fluid queues (including actual trigger time, priority,
subTickOrder) and pending block events, check the known queue size and
unambiguous actual sequence; cap at 4096 jobs. A canonical SHA256 includes
world clock, dimension, center, actual queue ids, positions, ordering and event
parameters. Loss, ambiguous tie, unavailable queue or over-budget result has
no digest, and unauthorized reports carry no source metadata.

## Real user-entry acceptance

Use the existing isolated test launcher with reviewed Fabric runtime and bridge
and fixture JARs. The `phaseprobe`, `phaseprobe-denied`, and
`phaseprobe-disabled` cases use fresh loopback worlds, not user's worlds or
real accounts. The synthetic offline test identity alone can be authorized.

- `phaseprobe`: the fixture, not the observer, freezes the synthetic source
  and places real cross-chunk observer jobs with opposite insertion order,
  a scheduled water job and a pending piston event. The real client must
  match an independently constructed SHA and counts, reject another in-flight
  request, ignore an actual unsolicited wrong-nonce reply, and request again
  at the same frozen source phase to prove read-only behavior.
- `phaseprobe-denied`: different explicitly permitted UUID. Actual client
  request receives NOT_ALLOWED, with no source timing/dimension/digest or counts.
- `phaseprobe-disabled`: no opt-in file. Actual client cannot request the absent
  capability and cannot present any server phase result.

Wire size/shape/denial tests are separate from actual user-entry tests; a
successful compile or wire test does not count as passing the real multiplayer
scenario.
