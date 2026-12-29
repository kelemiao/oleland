# Named native vanilla loot RNG (isolated next-candidate scope)

This feature concerns exactly one **already instantiated** native stream:
`minecraft:blocks/gravel`. The ordinary remote observer is unrelated. Arbitrary
world RNG, random ticks, weather draws, active entity RNG, Gaussian cached
samples, other named sequences, data-pack/mod-specific state and unavailable
remote state still have no exact restoration claim.

- Use the owning ServerLevel's existing RandomSequences entry, never
  `get/reset` or derivation from a world seed to guess an absent stream.
  Encode via actual `RandomSequence.CODEC` (native two-long Xoroshiro core);
  require strict shape and exact native re-encode. Source capture is read-only.
- The actual loaded gravel LootTable must declare the same named stream and
  match the actual shipped vanilla table resource using the native table codec
  and canonical content. Store SHA256 of this actual canonical table. Reject
  a changed table on source or target (do not merely compare the ID).
- In explicit native Fabric archives, optional sidecar is repeated consistently
  in every actual same-time chunk. Mixed present/absent state or differing
  observed cores/tables rejects. No sidecar means **unknown/non-restorable**;
  never synthesize a new state or reset the target. Native platform conversions
  validate/strip this optional sidecar under their explicit nonrandom scopes,
  which therefore do not acquire a named RNG feature.
- In the new isolated frozen Fabric target, require identical verified loot
  table, no pre-existing target named stream, install only that one exact key,
  then read back actual native state before opening the clock. Verify again
  during the frozen login handoff. No world seed or other RandomSequence is
  changed, and no replacement random-number engine or loot logic is used.
- The native codec does not transfer the Gaussian cache; the finite verified
  consumer is the actual base vanilla gravel loot operation with an ordinary
  iron shovel. This preserves the loot item decision, not independent random
  physical scattering of spawned item entities or arbitrary mod behavior.

## Reproducible real acceptance entry

`selftest/kernel/named-rng-phase.ps1` stages six fresh loopback dedicated
worlds with approved template/runtime/license, no existing source world or
real player identity.

The source alone primes the native gravel table by performing 37 real
`Block.getDrops` calls on the actual gravel block using an iron shovel. The
real future consumer fixture, present in ordinary source/receiver comparisons,
performs five native loot operations per native tick. A target never calls a
fixture reset or prime. Compare the exact native sequence state and actual
vanilla item decisions at two source offsets, as well as native terrain and
pending tick observables. A legacy target lacking the sidecar must be unknown
before first consumption and must actually produce a different native drop
timeline. A target with a genuinely changed gravel table loaded via a small
test-only resource mod receives the *unchanged* source archive and must refuse
before control. Another target receives mixed chunk metadata and must refuse.
Tests fail on first divergence and preserve all actual logs. Qualification-only
mode tests one source, not a receiver claim.

A separate direct native codec format test verifies strict metadata, mixed
presence rejection, validated explicit nonrandom discard, and 100 actual
native nextFloat comparisons after a synthetic codec roundtrip. That test
checks the native codec, not equivalence of entire source worlds. Actual
dedicated source/target execution and final candidate regression remain
required before declaring this feature accepted.
