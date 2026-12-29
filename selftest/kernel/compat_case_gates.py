"""Release invariants defined by the actual native controls, not by the number of printed lines."""
import re

STAGES={
    "sandbox":"sandbox/WAIT_LAUNCHER","singleplayer":"singleplayer/SURVIVAL/22/DONE","sync":"sync/CLEANUP",
    "ui":"ui/38","export":"export/LEAVING","via26":"via26/VERIFY","carpetplus":"carpetplus/LEFT_THIRD",
    "smoke":"smoke/STAY","carpet":"carpet/LEAVING_AGAIN","dimension":"dimension/return-lease-native","camera":"camera/LEAVING",
    "litematica":"litematica/LEAVING","tntdupe":"tntdupe/CLEAN_HEARD","pistonclock":"pistonclock/CLEANING",
    "redstoneclock":"redstoneclock","heavy":"heavy/CANCEL_VERIFY","soak":"soak/RETURNING",
    "disconnect":"disconnect/AFTER","routeprotection":"routeprotection/VERIFY"}
REQUIRED={
    "smoke":"display-version-matches-fabric native-ordered-sign-editor return-refuses-foreign-native-entity-id return-restores-other-entities-after-refusal return-does-not-mount-a-recycled-id client-to-server-command stays-connected",
    "sandbox":"server-lacks-the-tags native-tracker-retrack native-tracker-retrack-return back-after-the-crash world-unchanged-by-the-crash crashed-server-ended crashed-world-removed enters-again-after-the-crash tags-stay-apart-after-the-last back-to-no-sandbox preexisting-forkjoin-pools-bounded#21 threads-settled#21 real-server-answers local-io-threads-bounded",
    "singleplayer":"source-prepared commands-local menu-pause resume save-before-close warmup-retired-on-save singleplayer-native-data",
    "sync":"ingress-warm-native-addons ingress-active-native-addons reversed-enchantment-ids trident-enchantment-keys enchantment-network-ids ingress-local-cannot-satisfy-pending-source-servux ingress-wrong-source-test-ran servux-resumes-at-teleport servux-truncated-retry-and-release active-tracker-removal-forwarded ingress-retired-addon-refused commands-restored-after-second-leaving",
    "ui":"field-panel-reversing field-step-1 field-step-10 field-step-100 field-breakpoint field-difference field-click-after-resize field-tool-without-hud kernel-logic-selection field-captures",
    "export":"export-changes-file export-changes-one-region export-changes-names-the-stone export-changes-has-blocks export-whole-file export-whole-has-a-palette export-whole-has-blocks whole-covers-more-than-changes export-survives-the-sandbox",
    "via26":"actual-via-target-selected actual-via-protocol-pipeline via-sulfur-native-translated-block via-local-native-world via-pick-and-drops-preserve-identity via-return-to-original-protocol via-actual-real-world-unchanged",
    "carpetplus":"tis-commands-on-sandbox gca-commands-on-sandbox tis-lifetime-answers carpet-bot-loads-its-own-chunk carpet-bot-chunk-unloads-after-kill third-sandbox-starts-unfrozen-and-unthrottled third-sandbox-rule-defaults left-third-sandbox addon-commands-gone-from-real-tree-at-end",
    "carpet":"second-fake-player-gone-after-exit carpet-rule-reset-after-second-exit real-tree-restored-final second-sandbox-left",
    "dimension":"sandbox-left-on-dimension-change back-in-the-real-world back-at-the-body the-real-world-is-at-rest",
    "camera":"client-camera-installed client-camera-switched-off client-camera-not-restored",
    "litematica":"schematic-is-read-by-litematica placement-is-created placement-is-enabled the-projection-is-the-sandbox the-projection-is-all-there the-real-world-is-left-alone the-projection-is-cleared-away",
    "tntdupe":"duplicates-in-the-sandbox break-stops-the-sandbox-machine duplicates-again-on-the-real-server duplicates-in-the-second-sandbox dupe-cleared real-server-clean",
    "pistonclock":"clocks-built-at-rest clocks-run-in-the-sandbox blocks-not-lost-at-takeover no-duplicate-piston-payload clocks-go-on-on-the-real-server clocks-cleared",
    "redstoneclock":"clock-six-tick-origin clock-same-release clock-comparator-output steady-repeater-in-sandbox clock-cadence clock-cleared",
    "heavy":"all-entities-in-sandbox bulk-cancel-real-world-unchanged bulk-cancel-real-entities no-stutter-when-entering no-stutter-when-leaving",
    "soak":"reload-kept-out-of-the-sandbox tags-restored transfer-joined-again position-unchanged-after-transfer sandbox-survives-kick kick-shown-after-return",
    "disconnect":"the-client-goes-with-the-real-server nothing-of-the-sandbox-is-left the-game-is-at-the-disconnect-screen",
    "routeprotection":"routing-enter routing-native-advancement-local routing-chat-not-stop routing-stop-leaves routing-original-alive-unmodified"}

STAGES["uiassets"] = STAGES["ui"]
REQUIRED["uiassets"] = REQUIRED["ui"] + (" field-assets-fixture field-assets-builtin-images field-assets-builtin-metadata"
    " field-assets-builtin-removed field-assets-builtin-probe field-assets-external-override"
    " field-assets-override-images field-assets-override-metadata field-assets-override-removed"
    " field-assets-restored field-assets-restored-images field-assets-restored-metadata field-assets-restored-removed")


def missing(s,result,*,archived_103=False):
    errors=[]
    lines=result.splitlines()
    if s not in STAGES:
        return ["unregistered native scenario"]
    stage="dimension/BACK" if archived_103 and s=="dimension" else STAGES[s]
    if [x for x in lines if x.startswith("STAGE ")]!=["STAGE "+stage]:
        errors.append("incomplete or ambiguous terminal stage: "+stage)
    keys={m[1] for line in lines if (m:=re.match(r"^CHECK PASS (\S+)(?:\s|$)",line))}
    absent=set(REQUIRED[s].split())-keys
    if s=="sync" and not archived_103:
        added={"native-view-replacement-does-not-receive-sandbox-display", "native-packet-warm-same-ping-different-authority",
               "native-packet-initial-secondary-tickets-used", "native-resource-warm-owned-and-selected-pack",
               "native-resource-active-owned-and-selected-pack"}
        for phase in ("warm","active"):
            added.update((f"native-link-{phase}-source-cannot-log-in-secondary",
                          f"native-tags-{phase}-server-registry-owned",
                          f"native-tags-{phase}-cross-generation-codec"))
        absent.update(added-keys)
    if s=="dimension" and not archived_103:
        # A source-owned vanilla caves type and a distinct registered type with a different
        # logical height must both reach native return, followed by the real reentry callback.
        proofs=("original-registered-caves no-unrequested-warm-or-entry command-borrowed-original-view "
                "exact-world-and-type wrong-actual-world-refused wrong-actual-generator-refused native-edit-visible "
                "original-block-and-connection grant-consumed fresh-instance-back-home").split()
        added={prefix+key for prefix in ("custom-source-","registered-type-") for key in proofs}
        added.update(("native-return-reentry-start","native-return-screen-replaced-controller-mid-restore",
                      "native-return-no-old-pose-after-reentrant-callback"))
        absent.update(added-keys)
    if s=="sandbox":
        for n in range(1,22):
            absent.update(k for k in (f"tags-kept#{n}",f"tags-kept-after#{n}",f"tags-stay-apart-after#{n}") if k not in keys)
    if s=="singleplayer":
        for mode in ("CREATIVE","SURVIVAL"):
            for i in range(22):
                if f"CHECK PASS handoff-timing (singleplayer/{mode}/{i}/VERIFIED)" not in lines:
                    absent.add(f"{mode} verified handoff {i}")
            for line in [f"CHECK PASS save-reopened (singleplayer/{mode}/22/RELOADED intact)",
                         f"CHECK PASS warmup-retired-on-reload (singleplayer/{mode}/22/DONE)"]:
                if line not in lines:absent.add(line)
    if s=="via26" and "CHECK PASS actual-via-target-selected (26.2 (776))" not in lines:
        absent.add("real 26.2 target protocol 776")
    if absent:errors.append("missing native assertions: "+", ".join(sorted(absent)))
    return errors
