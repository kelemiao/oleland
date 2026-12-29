"""Fresh paired release-game runs (233 and 237 mods), offline synthetic loopback only."""
import argparse
from collections import Counter
import json
from pathlib import Path
import re
import shutil
import socket
import stat
import subprocess as sp
import time
import uuid
from zipfile import ZipFile
from compat_matrix import git, id_for, jars, read, sha, snapshot, write
from compat_control_103 import NEB, STRUCT, pack_evidence, require

def regular(p):
    if p.is_symlink() or (getattr(p.lstat(),"st_file_attributes",0) & stat.FILE_ATTRIBUTE_REPARSE_POINT):
        raise ValueError(f"Fixture must not contain links: {p}")
    return p

def copy(src,dst):
    regular(src)
    if src.is_file():
        dst.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(src,dst)
    elif src.is_dir():
        dst.mkdir(parents=True,exist_ok=True)
        for p in src.iterdir():copy(p,dst/p.name)
    else: raise ValueError(str(src))

def source_packs(fixtures):
    defaults=fixtures/"fullpack-baseline-final"
    neb=fixtures/"fullpack-neb-final"
    expected={}
    refs={}
    for n,dir in [(233,defaults),(237,neb)]:
        ref=json.loads(read(dir/"mods-manifest.json"))
        mods={x["name"]:x["sha256"].lower() for x in ref}
        known=[dir/"pack/game/mods"/k for k in mods]
        require(len(mods)==(94 if n==233 else 95),"expected original third-party inputs")
        require(all(p.parent==dir/"pack/game/mods" and sha(regular(p))==mods[p.name] for p in known),"changed client fixture")
        servers=jars(dir/"server/mods")
        require((NEB in mods.values())==(n==237) and (NEB in servers.values())==(n==237),"expected dual-ended NEB")
        require(sha(dir/"server/world/generated/oleland/structures/stone103.nbt")==STRUCT,"changed synthetic stone103 template")
        require(re.search(r"(?m)^eula=true\s*$",read(dir/"server/eula.txt")),"existing accepted test EULA required")
        props={}
        for line in read(dir/"server/server.properties").splitlines():
            if not line or line.startswith("#"):continue
            k,_,v=line.partition("=")
            require(k not in props,"ambiguous source property: "+k);props[k]=v
        for k,v in {"server-ip":"127.0.0.1","online-mode":"false","level-name":"world","enable-rcon":"false",
                    "enable-query":"false","management-server-enabled":"false","resource-pack":""}.items():
            require(props.get(k)==v,"template is not an isolated loopback server: "+k)
        require("server-port" in props,"missing existing localhost port")
        required=sorted({"server.jar","server.properties","eula.txt","ops.json","whitelist.json"})
        refs[n]=dict(mods=mods,serverMods=servers,serverInputs={k:sha(dir/"server"/k) for k in required},
                     classpathSha256=sha(dir/"pack/classpath.txt"),structure=STRUCT)
        expected[n]=Counter(mods.values())
    require(expected[237]==expected[233]+Counter([NEB]),"not a controlled identical mod set +/- NEB")
    require(Counter(refs[237]["serverMods"].values())==Counter(refs[233]["serverMods"].values())+Counter([NEB]),
            "server mod set differs beyond NEB")
    return refs

def dependencies(path):
    cp=read(path).strip().split(";")
    result={}
    for raw in cp:
        p=Path(raw);require(p.is_absolute() and p.suffix.lower()==".jar","unexpected classpath entry")
        p=regular(p).resolve(strict=True)
        require("libraries" in p.parts or "versions" in p.parts,"classpath must only contain public game dependencies")
        result[str(p)]=sha(p)
    return result

def prepare(origin,dst,ref):
    for k in ("versions","natives","classpath.txt"):
        copy(origin/"pack"/k,dst/"pack"/k)
    for k in ("config","options.txt","defaultconfigs","resourcepacks"):
        if (origin/"pack/game"/k).exists():copy(origin/"pack/game"/k,dst/"pack/game"/k)
    for name in ref["mods"]:copy(origin/"pack/game/mods"/name,dst/"pack/game/mods"/name)
    for k in ("server.jar","eula.txt","server.properties","ops.json","whitelist.json","mods","config","libraries","versions",".fabric"):
        if (origin/"server"/k).exists():copy(origin/"server"/k,dst/"server"/k)
    structure=Path("world/generated/oleland/structures/stone103.nbt")
    copy(origin/"server"/structure,dst/"server"/structure)
    copy(origin/"mods-manifest.json",dst/"mods-manifest.json")
    require(jars(dst/"pack/game/mods")==ref["mods"],"game staging mismatch")
    require(jars(dst/"server/mods")==ref["serverMods"],"server staging mismatch")
    require(all(sha(dst/"server"/k)==v for k,v in ref["serverInputs"].items()),"server input staging mismatch")
    require(not (dst/"server/world/level.dat").exists() and not (dst/"pack/game/saves").exists(),"world must be fresh")

def run_pair_case(root,dst,java,assets,candidate,harness,n):
    props=dst/"server/server.properties"
    s=props.read_text(encoding="latin1")
    with socket.socket() as sock:
        sock.bind(("127.0.0.1",0));port=sock.getsockname()[1]
    s,replaced=re.subn(r"(?m)^server-port=\d+\s*$","server-port="+str(port),s)
    require(replaced==1,"ambiguous port")
    props.write_text(s,encoding="latin1")
    code=None
    with (dst/"server.log").open("xb") as log:
        proc=sp.Popen([str(java),"-Xms512M","-Xmx2G","-Dstdout.encoding=UTF-8","-Dstderr.encoding=UTF-8",
                       "-Dhttp.proxyHost=127.0.0.1","-Dhttp.proxyPort=9","-Dhttps.proxyHost=127.0.0.1","-Dhttps.proxyPort=9",
                       "-jar","server.jar","nogui"],cwd=dst/"server",stdin=sp.PIPE,stdout=log,stderr=sp.STDOUT,creationflags=sp.CREATE_NO_WINDOW)
        try:
            deadline=time.monotonic()+120
            while time.monotonic()<deadline:
                require(proc.poll() is None,"server process stopped during startup")
                if "Done (" in read(dst/"server.log"):break
                time.sleep(1)
            else:raise TimeoutError("server startup")
            cmd=["powershell.exe","-NoProfile","-ExecutionPolicy","Bypass","-File",str(root/"selftest/release/launch.ps1"),
                 "-Dest",str(dst/"pack"),"-Jar",str(candidate),"-Java",str(java),"-Run","1","-Scenario","realservux","-Xmx","5G",
                 "-AssetsDir",str(assets),"-RequireCleanExit","-ServerProperties",str(props)]
            with (dst/"client-run.log").open("xb") as f:
                code=sp.run(cmd,cwd=root,stdout=f,stderr=sp.STDOUT,check=False).returncode
        finally:
            if proc.poll() is None:
                try:
                    proc.stdin.write(b"stop\n");proc.stdin.flush()
                    proc.wait(timeout=45)
                except (BrokenPipeError,OSError,sp.TimeoutExpired):
                    if proc.poll() is None:proc.terminate();proc.wait(timeout=15)
            proc.stdin.close()
    require(code==0 and proc.returncode==0,f"nonzero client launcher/server status: {code}/{proc.returncode}")
    require("MATRIX CLEAN CLIENT EXIT 0" in read(dst/"client-run.log"),"no clean client exit attestation")
    require(not list((dst/"pack/game/crash-reports").glob("*.txt")),"new crash report")
    return pack_evidence(dst,n,harness)

def main():
    ap=argparse.ArgumentParser(description=__doc__)
    for k in ("fixtures","java21","assets","candidate"):ap.add_argument("--"+k,type=Path,required=True)
    for k in ("commit","candidate-sha256"):ap.add_argument("--"+k,required=True)
    ap.add_argument("--allow-working-tree",action="store_true")
    ap.add_argument("--preflight-only",action="store_true")
    a=ap.parse_args()
    root=Path(__file__).resolve().parents[2]
    require(git(root,"rev-parse","HEAD").decode().strip()==a.commit,"wrong checkout")
    dirty=bool(git(root,"status","--porcelain=v1","-z","--untracked-files=all"))
    require(not dirty or a.allow_working_tree,"explicit -AllowWorkingTree for an uncommitted candidate")
    fixtures=a.fixtures.resolve(strict=True);java=a.java21.resolve(strict=True)
    assets=a.assets.resolve(strict=True);jar=a.candidate.resolve(strict=True);h=sha(jar)
    require(fixtures.name=="kernel106" and fixtures.parent.name=="build","must use known isolated archival fixture root")
    require(h==a.candidate_sha256 and jar.suffix.lower()==".jar","test candidate SHA mismatch")
    ref=source_packs(fixtures)
    with ZipFile(jar) as z:
        mod=json.loads(z.read("fabric.mod.json"))
        require(mod["id"]=="oleland" and "selftest" in json.dumps(mod["entrypoints"]).lower(),"remapped test build required")
    def identity():return id_for(snapshot(root)),sha(jar),sha(java)
    baseline=identity()
    cp={}
    for n in (233,237):
        origin=fixtures/("fullpack-baseline-final" if n==233 else "fullpack-neb-final")
        cp[n]=dependencies(origin/"pack/classpath.txt")
        vj=list((origin/"pack/versions").glob("*/*.json"));require(len(vj)==1,"one version expected")
        version=json.loads(read(vj[0])); index=version["assetIndex"]["id"]
        require((assets/"indexes"/(index+".json")).is_file(),"missing reviewed read-only asset index")
    require(cp[233]==cp[237],"paired native classpaths differ")
    work=root/"build/acceptance"/("fullpack-"+uuid.uuid4().hex)
    work.mkdir(parents=True)
    mf=dict(kind="preflight_only" if a.preflight_only else "actual_fresh_games",baseCommit=a.commit,modified=dirty,
            sourceTreeId=baseline[0],candidateSha256=h,javaSha256=baseline[2],fixtures=ref,classpath=cp[233])
    write(work/"manifest.json",mf)
    print("FULLPACK EVIDENCE",work,flush=True)
    if a.preflight_only:
        print("PREFLIGHT ONLY: verified both real isolated fixture inputs; no game executed.");return
    measured={}
    for n in (233,237):
        base=fixtures/("fullpack-baseline-final" if n==233 else "fullpack-neb-final");dst=work/str(n)
        require(identity()==baseline,"source/artifact changed before staging")
        prepare(base,dst,ref[n])
        try:
            result=run_pair_case(root,dst,java,assets,jar,h,n)
            require(identity()==baseline and dependencies(dst/"pack/classpath.txt")==cp[n],"changed inputs during run")
            measured[str(n)]={"passed":True,**result}
        except Exception as e:
            measured[str(n)]={"passed":False,"error":str(e)}
            write(work/"results.json",measured);raise
        write(work/"results.json",measured);print("ACTUAL PASS",n,result["checks"],flush=True)
    write(work/"verdict.json",dict(passed=True,manifestSha256=sha(work/"manifest.json"),resultsSha256=sha(work/"results.json")))

if __name__=="__main__": main()
