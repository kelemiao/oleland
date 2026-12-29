"""Actual loopback game matrix. Python 3.10+, Windows PowerShell, Git. No mock game runner."""
import argparse
from collections import Counter
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import os
import re
import shutil
import subprocess as sp
import sys
import time
import uuid
from compat_case_gates import missing as missing_case_evidence

def sha(path):
    with path.open("rb") as f:
        h = hashlib.sha256()
        while b := f.read(1024 * 1024):
            h.update(b)
        return h.hexdigest()

def git(root, *args):
    return sp.check_output(["git", "-C", str(root), *args])

def snapshot(root):
    # Re-enumerate each time, including nonignored new files, all tracked build inputs,
    # staged or unstaged deletions, and changes to the wrapper/build scripts.
    paths = git(root, "ls-files", "--cached", "--others", "--exclude-standard", "-z")
    out = {}
    for raw in paths.split(b"\0"):
        if not raw:
            continue
        name = raw.decode("utf-8")
        path = root / name
        # A tracked path deleted from the working tree must not vanish silently.
        if not path.exists():
            out[name] = "ABSENT"
        elif path.is_symlink() or not path.is_file() or not path.resolve().is_relative_to(root):
            raise ValueError(f"Unsupported source input: {name}")
        else:
            out[name] = sha(path)
    return out

def jars(directory):
    return {p.relative_to(directory).as_posix(): sha(p) for p in sorted(directory.rglob("*"))
            if p.is_file() and p.suffix.lower() == ".jar"}

def id_for(data):
    return hashlib.sha256(json.dumps(data, sort_keys=True, ensure_ascii=False,
                                    separators=(",", ":")).encode("utf-8")).hexdigest()

def write(path, obj):
    path.write_text(json.dumps(obj, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

def read(path):
    b = path.read_bytes()
    if b.startswith((b"\xff\xfe", b"\xfe\xff")):
        return b.decode("utf-16")
    return b.decode("utf-8-sig", errors="replace")

def result_errors(scenario, lines):
    reasons = []
    if lines[:2] != ["PASS", "SCENARIO " + scenario]:
        reasons.append("missing PASS header for exact case")
    checks = [s for s in lines if re.match(r"^CHECK PASS \S+", s)]
    if not checks or any(re.match(r"^(?:CHECK (?:FAIL|ERROR)|FAIL(?:$| ))", s) for s in lines):
        reasons.append("no positive checks or contradictory failure")
    if not any(re.fullmatch(r"TICKS [1-9][0-9]*", x) for x in lines):
        reasons.append("no measured game ticks")
    if not any(re.fullmatch(r"MILLIS [1-9][0-9]*", x) for x in lines):
        reasons.append("no measured game time")
    return len(checks), reasons

def validate(scenario, result, run, client, exit_code, soak_seconds, *, archived_103=False):
    count, errors = result_errors(scenario, result.splitlines())
    errors.extend(missing_case_evidence(scenario,result,archived_103=archived_103))
    if exit_code != 0: errors.append(f"runner exit {exit_code}")
    if not re.search(r"(?m)^\[\d\d:\d\d:\d\d\] SELF-TEST PASSED\s*$", run):
        errors.append("launcher did not attest final PASS")
    if f"[selftest] scenario {scenario} starting" not in client or "Loading Minecraft 1.21.11 with Fabric Loader" not in client:
        errors.append("missing native 1.21.11 loader/scenario evidence")
    if scenario == "heavy":
        en = re.search(r"CHECK PASS no-stutter-when-entering \(longest entry frame (\d+) ms, complete takeover \d+ ms; (\d+) entities\)", result)
        ex = re.search(r"CHECK PASS no-stutter-when-leaving \(longest exit frame (\d+) ms\)", result)
        if not en or int(en[1]) > 100 or int(en[2]) < 3800 or not ex or int(ex[1]) > 100:
            errors.append("missing 3800-entity measurements or >100 ms entry/exit")
    if scenario == "soak":
        done = re.search(r"(?m)^\s*STATE SOAK_DONE millis=(\d+)\b", run)
        if not done or int(done[1]) < soak_seconds * 1000:
            errors.append("native elapsed soak below requested seconds")
    return count, errors

def check_identity(before, after):
    if before != after:
        changed = [k for k in sorted(before.keys() | after.keys()) if before.get(k) != after.get(k)]
        raise ValueError("matrix inputs changed: " + ", ".join(changed[:12]))

def main():
    ap = argparse.ArgumentParser()
    for arg in ("java", "commit"): ap.add_argument("--"+arg, required=True)
    ap.add_argument("--cases", nargs="+", required=True)
    ap.add_argument("--heavy", type=int, required=True)
    ap.add_argument("--piston", type=int, required=True)
    ap.add_argument("--soak", type=int, required=True)
    ap.add_argument("--via")
    ap.add_argument("--allow-working-tree", action="store_true")
    ap.add_argument("--custom-fixture", action="store_true")
    a = ap.parse_args()
    root = Path(__file__).resolve().parents[2]
    commit = git(root, "rev-parse", "HEAD").decode().strip()
    if not re.fullmatch(r"[0-9a-f]{40}", a.commit) or commit != a.commit:
        raise ValueError("SourceCommit must match the isolated checkout HEAD")
    if len(a.cases) != len(set(a.cases)):
        raise ValueError("Duplicate scenario: use HeavyRepetitions to repeat heavy")
    dirty = bool(git(root, "status", "--porcelain=v1", "-z", "--untracked-files=all"))
    if dirty and not a.allow_working_tree:
        raise ValueError("Dirty source: commit it or explicitly select -AllowWorkingTree for a non-release candidate")
    java = Path(a.java).resolve(strict=True)
    default_server = Path.home() / ".gradle/caches/fabric-loom/1.21.11/minecraft-server.jar"
    via = Path(a.via).resolve(strict=True) if a.via else None
    cfg = json.loads((root/"selftest/kernel/compat-fixtures.json").read_text(encoding="utf-8"))
    servers = {}
    if any(s != "via26" for s in a.cases): servers["1.21.11"] = default_server
    if "via26" in a.cases:
        if via is None: raise ValueError("via26 requires verified 26.2 ServerJar and its own mod set")
        servers["26.2"] = via
    sources = snapshot(root)
    mods_dir, libs = root/"run-selftest/client/mods", root/"build/libs"
    mods, artifacts = jars(mods_dir), jars(libs)
    profiles = [p for p, expected in cfg["profiles"].items() if Counter(mods.values()) == Counter(expected)]
    for s in a.cases:
        wanted = "via26" if s == "via26" else "carpetplus" if s == "carpetplus" else "default"
        if not a.custom_fixture and wanted not in profiles:
            raise ValueError(f"{s}: expected exact reviewed {wanted} fixture, found {profiles or 'unlisted'}")
    ext = {"java": java, **servers}
    def external(): return {k: sha(p) for k,p in ext.items()}
    inputs = external()
    for ver in servers:
        if inputs[ver] != cfg["servers"][ver]:
            raise ValueError("Official fixture server SHA mismatch: " + ver)
    def unchanged():
        if git(root,"rev-parse","HEAD").decode().strip() != commit: raise ValueError("checkout HEAD changed")
        check_identity(sources,snapshot(root))
        check_identity(mods,jars(mods_dir))
        check_identity(artifacts,jars(libs))
        check_identity(inputs,external())
    runroot = root/"build/acceptance"
    runroot.mkdir(parents=True, exist_ok=True)
    work = runroot / ("matrix-"+uuid.uuid4().hex)
    work.mkdir()
    cases = [(s,n+1) for s in a.cases for n in range(a.heavy if s=="heavy" else 1)]
    manifest = dict(schema=2,baseCommit=commit,workingTreeModified=dirty,sourceTreeId=id_for(sources),
       sources=sources, profiles=profiles if not a.custom_fixture else ["CUSTOM_NOT_NAMED_ACCEPTANCE"],
       mods=mods, prebuiltArtifacts=artifacts, externalInputs={k:{"path":str(p),"sha256":inputs[k]} for k,p in ext.items()},
       started=datetime.now(timezone.utc).isoformat(),cases=cases,soakSeconds=a.soak,pistonIterations=a.piston)
    write(work/"manifest.json",manifest)
    print("MATRIX EVIDENCE",work,flush=True)
    completed=[]
    for scenario,round_no in cases:
        label=f"{scenario}-{round_no}"; case=work/label; case.mkdir()
        nonce=uuid.uuid4().hex; result=root/"build/selftest"/("result-"+nonce+".txt")
        if result.exists(): raise FileExistsError(result)
        unchanged()
        iterations=20 if scenario in ("sandbox","singleplayer") else a.piston if scenario=="pistonclock" else 1
        server=servers["26.2" if scenario=="via26" else "1.21.11"]
        args=["powershell.exe","-NoProfile","-ExecutionPolicy","Bypass","-File",str(root/"selftest/run-selftest.ps1"),
              "-MatrixCaseId",nonce,"-Scenario",scenario,"-FreshServer","-Iterations",str(iterations),"-SoakSeconds",str(a.soak),
              "-TimeoutSeconds",str(a.soak+300 if scenario=="soak" else 480),"-JavaExe",str(java),"-ServerJar",str(server)]
        print("MATRIX START",label,flush=True)
        start=time.monotonic()
        with (case/"run.log").open("xb") as log:
            code=sp.run(args,cwd=root,stdout=log,stderr=sp.STDOUT,check=False).returncode
        raw=""
        if result.is_file():
            shutil.copyfile(result,case/"result.txt"); raw=read(case/"result.txt")
        run=read(case/"run.log")
        client=""
        latest=root/"run-selftest/client/logs/latest.log"
        if raw and latest.is_file():
            shutil.copyfile(latest,case/"client.log"); client=read(case/"client.log")
        count,errors=validate(scenario,raw,run,client,code,a.soak)
        if not any(line.endswith("Result file: " + str(result)) for line in run.splitlines()):
            errors.append("launcher did not report this unique result path")
        drift=False
        try: unchanged()
        except (ValueError,OSError,sp.CalledProcessError) as e:
            drift=True; errors.append(str(e))
        record=dict(scenario=scenario,round=round_no,caseId=nonce,passed=not errors,exit=code,checks=count,
                    seconds=round(time.monotonic()-start,2),errors=errors,evidence={p.name:sha(p) for p in case.iterdir()})
        completed.append(record)
        write(work/"results.json",completed)
        print("MATRIX",label,"FAIL" if errors else "PASS",count,errors,flush=True)
        if drift: break
    success=len(completed)==len(cases) and all(c["passed"] for c in completed)
    write(work/"verdict.json",dict(passed=success,planned=len(cases),completed=len(completed),
                                  manifestSha256=sha(work/"manifest.json"),resultsSha256=sha(work/"results.json")))
    return 0 if success else 1

if __name__=="__main__":
    sys.exit(main())
