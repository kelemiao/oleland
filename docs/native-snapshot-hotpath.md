# Native snapshot hot-path evidence

A narrowly scoped follow-up to the measured mixed-biome section capture cost at frozen `07940c5b4dec65b2f6333446686f682e09b08d82`. This does not change snapshot scope, provenance, original-world data, registry mapping, the native block-state palette, or materialization.

Previously every cell created the source key lookup and entered a capturing `LinkedHashMap.computeIfAbsent` call. Each actual native section now verifies and caches its first two holder identities in local variables, unwraps an exact key once per distinct holder, and creates a bounded local identity index only for the third distinct holder. Different holder instances for an identical key still share one index; distinct keys pointing to the same biome value do not. Key encounter order, the maximum 64 native cells and missing-key rejection are unchanged. No holder or mutable index survives capture; no cross-world/global mutable cache.

## Measured component evidence

Both previous and new classes were independently compiled with the exact same `NativeSnapshotProof` and `WorldSnapshot` class bytes, against the frozen formal native classpath. Actual Java was installed Java 21.0.10 (`C:\Program Files\Java\jdk-21.0.10\bin\java.exe`), with `-XX:ActiveProcessorCount=2 -Xms128m -Xmx512m -Dfile.encoding=UTF-8 -Duser.country=CN -Duser.language=zh -Duser.variant` (the formal candidate's actual child JVM). Four fresh processes ran in opposite order, baseline 1 → candidate 1 → candidate 2 → baseline 2, with GC/safepoint logging. Each process used exactly three warmups and nine alternating native old-copy/snapshot passes on 441 × 24 sections. Both independent verify-only processes and every measured process passed all 1,804 checks, including 1/2/3/4/8/9/16/32/64-key real registry layouts in three orders, first encounter ordering, aliases, distinct key/same value, source/host mutation, missing rare destination key, absent source key.

| Native sections | 07940c5 run 1 / run 2 median snapshot | Optimized run 1 / run 2 median snapshot | Actual earlier unowned vanilla native copy bytes |
| --- | --- | --- | --- |
| 2 mixed of 24 | 1.210 / 4.898 ms; 5,688,920 / 6,643,768 B | 1.859 / 1.262 ms; 4,729,304 / 4,729,304 B | 6,175,784 |
| 24 mixed of 24 | 17.808 / 21.971 ms; 40,538,504 / 40,538,504 B | 11.848 / 10.899 ms; 27,160,328 / 27,160,328 B | 28,839,656 |
| heterogeneous 2–64 keys | 21.775 / 25.782 ms; 50,519,216 / 50,519,216 B | 21.368 / 22.708 ms; 41,162,960 / 41,162,960 B | 28,945,496 |

Dense mixed allocation falls 33.0% against 07940c5, now 5.82% lower than the earlier unowned native copy. Diverse layouts fall 18.5% against 07940c5, but remain 42.2% higher than unowned native copy. Sparse allocation also falls; timings are noisy and sparse speed is not a consistent win. The native old-copy timing also varies across processes. Keep all samples rather than select the fastest. Total sequential measurement window was 19.313 seconds. No game service or GUI.

Peak GC/safepoint remains nonzero under forced 512MiB component stress: baseline full collections 2/2, worst full pause 67.640/78.457 ms and worst safepoint 80.1066/92.901 ms; optimized 1/2 full collections, worst full pause 74.979/74.325 ms and worst safepoint 79.7395/85.1566 ms. These component results remove the measured dense allocation regression. They do **not** certify the complete game's original three-run 3800-entity 100ms frame gate or the full native compatibility matrix; that remains an actual same-candidate requirement.
