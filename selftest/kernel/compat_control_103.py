"""Re-audit raw archived 0.3.103 evidence without rerunning the game or altering old evidence."""
import argparse
from collections import Counter
from pathlib import Path
import json, re, sys
from compat_matrix import sha, read, write, validate, result_errors, jars, id_for

RELEASE={
 "oleland-0.3.103+1.21.11.jar":"5e7ed53fdc6ead92b9a8dfd6f5b011bbd69d73fcf65b45eaa46aefc6a5888128",
 "bridge/oleland-fabric-bridge-0.3.103+1.21.11.jar":"81ae917bc63034adeb57dcd92cf3b58ac470c9b555821a94bdee9726c238bfd8",
 "platform/oleland-platform-bridge-0.3.103+1.21.11.jar":"1dcea79f903b4de62dd7da1442323f79adbb80863f865e238033ddad253907bf"}
HARNESS="5b24e0e36002d80e0c37caff242947c7228613401eb000bedf52b65093272cfb"
NEB="63a997e543cf81be4e5fbe60ff2fd31f53301a0809a896f4825fbefb1e68df4c"
STRUCT="add19990d9c2fa2655674388205ebf39653daff7fb0c43b848b917a2181d5b03"
BASE="8c147e5cc29cc224a4f619a15373c3b59892fbc7"

def require(value, message):
    if not value: raise ValueError(message)

def pack_evidence(base,count,harness):
    pack=base/"pack"
    raw=read(pack/"results/result-1.txt")
    client=read(pack/"game/logs/latest.log")
    server=read(base/"server.log")
    checks,errors=result_errors("realservux",raw.splitlines())
    mods=jars(pack/"game/mods")
    actual=Counter(mods.values())
    ref=json.loads(read(base/"mods-manifest.json"))
    expected=Counter(x["sha256"].lower() for x in ref)
    require(actual==expected+Counter([harness]),"installed mods differ from manifest + tested candidate")
    require(len(expected)==(94 if count==233 else 95),"unexpected distinct installed fixture set")
    server_mods=jars(base/"server/mods")
    require((NEB in actual)==(count==237) and (NEB in server_mods.values())==(count==237),"wrong actual NEB jar")
    ack="NEB ack received from OlelandRelease, compression path enabled"
    require((ack in server)==(count==237),"missing/incorrect native NEB ack")
    require(f"Loading {count} mods:" in client and f"in a game with {count} mods" in raw,"actual loader count mismatch")
    require(not errors and checks>=17,"no full game verdict")
    required=(r"CHECK PASS actual-servux .*notRead=0, unanswered=0, waiting=0",
              r"CHECK PASS real-servux-teleport \(reads=50 wrong=0 .*notRead=0, unanswered=0, waiting=0",
              r"CHECK PASS stone-running \(sandbox ticks=240 TNT ids=[1-9]\d* .*stalled=0\)",
              r"CHECK PASS back-at-real-landing ",)
    require(all(re.search(x,raw) for x in required),"incomplete machine, source answers, teleport, or return")
    require("Stopping server" in server and "Loading Minecraft 1.21.11 with Fabric Loader" in client,"missing native shutdown/loader")
    return dict(checks=checks,loadedMods=count,clientMods=mods,serverMods=server_mods,
                raw={k:sha(base/k) for k in ("pack/results/result-1.txt","pack/game/logs/latest.log","server.log","client-run.log","mods-manifest.json")})

def main():
    ap=argparse.ArgumentParser()
    ap.add_argument("repo",type=Path);ap.add_argument("output",type=Path);a=ap.parse_args()
    repo=a.repo.resolve();b=repo/"build/kernel106"
    cfg=json.loads((Path(__file__).parent/"compat-fixtures.json").read_text(encoding="utf-8"))
    old=b/"actual-matrix-22e3216a3b9a40a2800d4417a8c1ef18"
    data=dict(kind="archived_control_reaudit_not_new_game_runs",referenceCommit=BASE,formal={},cases={},packs={},earlierPlatformEvidence={},
              rejectedControls={},limitations=["Cannot establish new-candidate game behavior from this archive",
              "Earlier platform and independent entry results are intentionally separate from the final embedded candidate"])
    def observed(c,s,r,run,client,code=0):
        n,errors=validate(s,read(r),read(run),read(client),code,600,archived_103=True)
        require(not errors,f"{c}: {errors}")
        data["cases"][c]=dict(checks=n,hashes={"result":sha(r),"runner":sha(run),"client":sha(client)})
        return n
    for f,h in RELEASE.items():
        got=sha(repo/"build/libs/0.3.103"/f)
        require(got==h,"wrong final production artifact: "+f);data["formal"][f]=got
    require(sha(b/"oleland-0.3.103-fenced-test.jar")==HARNESS,"actual fullpack harness mismatch")
    data["fullpackHarnessSha256"]=HARNESS
    manifest=json.loads(read(old/"manifest.json"));data["originalManifestSha256"]=sha(old/"manifest.json")
    require(Counter(x["sha256"].lower() for x in manifest["mods"])==Counter(cfg["profiles"]["default"]),"historical default fixture mismatch")
    checks=0
    for c in json.loads(read(old/"results.json")):
        s=c["scenario"];k=f"{c['round']:02d}-{s}";d=old/k
        n=observed(k,s,d/"result.txt",d/"run.log",d/"client.log",c["exit"])
        require(c["pass"] and n==c["checks"],"historical summary does not match raw outcome")
        checks+=n
    require(checks==814 and len(data["cases"])==8,"expected 8 native base cases / 814 observations")
    for prefix,s in (("retrack-sandbox","sandbox"),("fenced-via","via26"),("fenced-carpetplus","carpetplus")):
        n=observed(prefix,s,b/(prefix+"-result.txt"),b/(prefix+".log"),b/(prefix+"-client.log"))
        if s!="sandbox":
            installed=jars(b/(prefix+"-used"))
            require(Counter(installed.values())==Counter(cfg["profiles"][s]),"fixture mismatch: "+prefix)
            data["cases"][prefix]["fixture"]=installed
        if s=="via26":
            require("actual-via-target-selected (26.2 (776))" in read(b/(prefix+"-result.txt")),"real target protocol missing")
        if s=="sandbox":require(n==2266 and "threads-settled#21" in read(b/(prefix+"-result.txt")),"20+tail coverage missing")
    for label,count in (("fullpack-baseline-final",233),("fullpack-neb-final",237)):
        data["packs"][label]=pack_evidence(b/label,count,HARNESS)
    native=b/"suite/build/kernel-tests"
    for pat,filename,s in (("independent-*","source-result.txt","nativearchive"),("independent-*","receiver-result.txt","independententry"),
                           ("paper-active-ui-*","result.txt","paperactiveui"),("static-ui-*","result.txt","platformterrainui")):
        paths=list(native.glob(pat+"/"+filename));require(len(paths)==1,"ambiguous historical platform result: "+pat)
        n,errors=result_errors(s,read(paths[0]).splitlines());require(not errors,str(errors))
        data["earlierPlatformEvidence"][s]=dict(checks=n,sha256=sha(paths[0]))
    bad=b/"actual-matrix-c10fa1c0661c4d7dafb93fd804a640ab"
    for tag,s in (("01-sandbox","sandbox"),("05-heavy","heavy")):
        d=bad/tag; result=read(d/"result.txt")
        n,errors=validate(s,result,read(d/"run.log"),read(d/"client.log"),1,600,archived_103=True)
        require(errors and "CHECK FAIL" in result,"failed control unexpectedly qualifies")
        data["rejectedControls"][tag]=dict(positiveChecksBeforeFailure=n,observedFailure=[x for x in result.splitlines() if x.startswith("CHECK FAIL")],
                                          sha256=sha(d/"result.txt"))
    require(not a.output.exists(),"refusing to overwrite previous evidence")
    a.output.parent.mkdir(parents=True,exist_ok=True);write(a.output,data)
    print("ARCHIVED CONTROL re-audited; NOT NEW RUNS.",len(data["cases"]),"embedded scenarios, 2 full packs,",
          len(data["earlierPlatformEvidence"]),"earlier platform/entry results, 2 historical failures retained. SHA256",sha(a.output))

if __name__=="__main__":
    main()
