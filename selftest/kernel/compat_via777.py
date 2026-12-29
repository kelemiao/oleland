"""Actual bidirectional placement of the historical ViaFabric + ViaBackwards translator (774 -> 777).
This is not a standalone proxy process. The two verdicts require different real decoded seat behavior."""
import argparse, json, os, re, socket, subprocess as sp, time, uuid
from pathlib import Path
from zipfile import ZipFile
from compat_matrix import git, id_for, jars, read, result_errors, sha, snapshot, write
from compat_control_103 import require
from compat_fullpacks import copy, dependencies, regular

VF="01a26619092d52c9567f7f19137003f305ed7021d491a44daa4b220dfab87ba5"
VB="160582b694ceb3353bcaec726bab11570c52b5349e5dec457f2ce8263c00dc85"
VFHOST="f2b52a4e4420914f147d869a4e89a56722a45866a9b898ec509f6c072339eb85"
FAB="b09d2387498d66f1abaf68a88ad7d26e9f59d2a3eb75e6f7c4cd25b4972ce63b"
SERVER="d052f14d7a173734fba553711e5b570162e2f2a313267ee31a21b975a679be64"
EXTRACT="a362163eec5d1612d520772bc16e5b39c09e3b234fdc045f56bf544284ee8ae6"

def check(side,raw,client,server,strict=True):
    expected="via-real-seat (ok)" if side=="client" else "via-proxy-seat (proxy-white)"
    opposite="via-proxy-seat " if side=="client" else "via-real-seat "
    checks,err=result_errors("release",raw.splitlines());require(not err,str(err))
    require(all("CHECK PASS "+key in raw for key in (expected,"via-block-pick-drops (2/2)","via-cushion (ok)",
            "back-in-the-real-world","real-world-goes-on")),"missing real seat/drops/native return, not a constructed test")
    require("CHECK PASS "+opposite not in raw,"ambiguous translation outcome")
    require("Loading Minecraft 1.21.11 with Fabric Loader 0.19.3" in client,"wrong native client")
    require("Starting minecraft server version 26.3" in server and "Stopping server" in server,"not the actual 26.3 server")
    v=(r"(?m)^\s*-\s+viafabric 0\.4\.22\+208-" , r"(?m)^\s*-\s+viafabric 0\.4\.22\+207-")
    require(bool(re.search(v[0],client))==(side=="client") and bool(re.search(v[1],server))==(side=="server"),"wrong translator location")
    require("viabackwards 5.13.2" in (client if side=="client" else server),"wrong backwards translator")
    require("viaversion 5.13.3-SNAPSHOT" in (client if side=="client" else server),"wrong actual embedded ViaVersion")
    require(all(m in server for m in ("Gave 4 [Red Cushion]","Gave 4 [Blue Wool Slab]","Gave 4 [Blue Wool Stairs]",
                                        "Summoned new Cushion",'color: "red"')),"no real source input proof")
    if strict:
        require("CHECK PASS via-fixture-native-inputs " in raw,"fresh probe did not observe real source data before testing")
    return checks

def preflight(a):
    src=a.fixtures.resolve(strict=True)
    require(src.name=="compat055" and src.parent.name=="build","reviewed old synthetic test fixture required")
    client=src/"fixture"
    mods=jars(client/"game/mods")
    mods={k:v for k,v in mods.items() if not k.lower().startswith("oleland-")}
    require(len(mods)==97 and {VB,VF}<=set(mods.values()),"old client fixture changed")
    host=src/"via-host";vserver=src/"via-server"
    require(set(jars(host/"mods").values())=={VB,VFHOST,FAB},"wrong target server translator set")
    require(sha(a.server26)==SERVER,"official 26.3 JAR changed")
    cp=read(host/"cp.txt").strip().split(";")
    entries=[]
    for x in cp:
        p=Path(x)
        if not p.is_absolute():
            require(Path(x).name==x,"unexpected relative classpath");p=host/x
        else:
            require(p.resolve().is_relative_to(vserver/"libraries") or p.name=="minecraft-extracted_server.jar","unexpected server dependency")
        entries.append(regular(p).resolve(strict=True))
    require(sha(entries[-1])==EXTRACT,"wrong extracted 26.3 server")
    require(CounterName(entries,"fabric-loader-0.19.5.jar")==1,"wrong server loader")
    for d in (host,vserver):
        require(re.search(r"(?m)^eula=true\s*$",read(d/"eula.txt")),"existing synthetic EULA missing")
        vals={}
        for line in read(d/"server.properties").splitlines():
            if not line or line.startswith("#"):continue
            k,_,v=line.partition("=");require(k not in vals,"ambiguous property");vals[k]=v
        require(all(vals.get(k)==v for k,v in {"server-ip":"127.0.0.1","level-name":"world","online-mode":"false","resource-pack":"",
                   "enable-query":"false","enable-rcon":"false","management-server-enabled":"false"}.items()),"unsafe/nonlocal server fixture")
    require(re.search(r"(?m)^client-side-version:\s*777\s*$",read(client/"game/config/viafabric/viafabric.yml")),"actual client configured for wrong protocol")
    archive={}
    for side,n in (("client",667),("server",666)):
        where=src/("via-server" if side=="client" else "via-host")
        r=client/"results"/f"result-{n}.txt";c=client/"results"/f"client-{n}.log";s=where/"logs/latest.log"
        count=check(side,read(r),read(c),read(s),False)
        archive[side]=dict(checks=count,result=sha(r),clientLog=sha(c),serverLog=sha(s))
    return src,mods,entries,archive

def CounterName(paths,name):return sum(p.name.lower()==name.lower() for p in paths)

def run(a,side,root,src,mods,entries,dst):
    client=src/"fixture";host=src/"via-host";vserver=src/"via-server"
    template=vserver if side=="client" else host
    for k in ("versions","natives","classpath.txt"):copy(client/k,dst/"pack"/k)
    for k in ("config","options.txt","defaultconfigs","resourcepacks"):
        if (client/"game"/k).exists():copy(client/"game"/k,dst/"pack/game"/k)
    for name,h in mods.items():
        if side=="server" and h in (VB,VF):continue
        copy(client/"game/mods"/name,dst/"pack/game/mods"/name)
    for k in ("eula.txt","server.properties","ops.json","whitelist.json"):
        copy(template/k,dst/"server"/k)
    if side=="server":
        for k in ("mods","config"):copy(host/k,dst/"server"/k)
    else:
        for k in ("libraries","versions"):copy(vserver/k,dst/"server"/k)
    server=dst/"server";props=server/"server.properties"
    require(not (server/"world").exists(),"must not import a world or playerdata")
    with socket.socket() as sock:sock.bind(("127.0.0.1",0));port=sock.getsockname()[1]
    text=props.read_text(encoding="latin1")
    text,n=re.subn(r"(?m)^server-port=\d+$",f"server-port={port}",text);require(n==1,"ambiguous port")
    props.write_text(text,encoding="latin1")
    jvm=["-Xms512M","-Xmx2G","-Dstdout.encoding=UTF-8","-Dstderr.encoding=UTF-8","-Dhttp.proxyHost=127.0.0.1",
         "-Dhttp.proxyPort=9","-Dhttps.proxyHost=127.0.0.1","-Dhttps.proxyPort=9"]
    cmd=[str(a.java25.resolve()),*jvm]
    if side=="client":cmd+=["-jar",str(a.server26.resolve()),"nogui"]
    else:cmd+=["-cp",os.pathsep.join(map(str,entries)),"net.fabricmc.loader.impl.launch.knot.KnotServer","nogui"]
    def send(p,commands):
        p.stdin.write(("\n".join(commands)+"\n").encode("utf-8"));p.stdin.flush()
    with (dst/"server.log").open("xb") as log:
        p=sp.Popen(cmd,cwd=server,stdin=sp.PIPE,stdout=log,stderr=sp.STDOUT,creationflags=sp.CREATE_NO_WINDOW)
        try:
            limit=time.monotonic()+150
            while time.monotonic()<limit:
                require(p.poll() is None,"server failed before ready")
                if "Done (" in read(dst/"server.log"):break
                time.sleep(.3)
            else:raise TimeoutError("server startup")
            # Spawn the source entity before the client ever joins. Item kit is sent when the
            # native server reports the synthetic login. The client waits for actual inventory and tracker data.
            send(p,["forceload add 0 0","setworldspawn 0 -60 0","setblock 2 -61 0 minecraft:stone",
                    'summon minecraft:cushion 2.5 -60 0.5 {color:"red",block_pos:[I;2,-60,0]}',
                    "data get entity @e[type=minecraft:cushion,limit=1]"])
            argsFile=dst/"fixture-jvm.txt"
            argsFile.write_text("-Doleland.selftest.viaSeat="+side+"\n",encoding="ascii")
            cli=["powershell.exe","-NoProfile","-ExecutionPolicy","Bypass","-File",str(root/"selftest/release/launch.ps1"),
                 "-Dest",str(dst/"pack"),"-Jar",str(a.candidate.resolve()),"-Java",str(a.java21.resolve()),"-Run","1",
                 "-AssetsDir",str(a.assets.resolve()),"-RequireCleanExit","-JvmArgsFile",str(argsFile),"-Xmx","5G",
                 "-Scenario","release","-ServerProperties",str(props)]
            with (dst/"client-run.log").open("xb") as out:
                wrapper=sp.Popen(cli,cwd=root,stdout=out,stderr=sp.STDOUT,creationflags=sp.CREATE_NO_WINDOW)
                issued=False
                next_read=0.0
                # Launcher times out and retires only the native client that it started.
                while wrapper.poll() is None:
                    if not issued and "OlelandRelease joined the game" in read(dst/"server.log"):
                        send(p,["tp OlelandRelease 0.5 -60 0.5","give OlelandRelease minecraft:red_cushion 4",
                                "give OlelandRelease minecraft:blue_wool_slab 4","give OlelandRelease minecraft:blue_wool_stairs 4"])
                        issued=True
                    if issued and time.monotonic() >= next_read and 'color: "red"' not in read(dst/"server.log"):
                        send(p,["execute at OlelandRelease run data get entity @e[type=minecraft:cushion,sort=nearest,limit=1]"])
                        next_read=time.monotonic()+2
                    time.sleep(.15)
            code=wrapper.returncode
        finally:
            if p.poll() is None:
                try:send(p,["stop"]);p.wait(timeout=45)
                except (BrokenPipeError,OSError,sp.TimeoutExpired):
                    if p.poll() is None:p.terminate();p.wait(timeout=15)
            p.stdin.close()
    require(code==0 and p.returncode==0 and issued,"launcher/server or real item delivery unsuccessful")
    raw=dst/"pack/results/result-1.txt";clientlog=dst/"pack/game/logs/latest.log";serverlog=dst/"server.log"
    require("MATRIX CLEAN CLIENT EXIT 0" in read(dst/"client-run.log"),"client did not exit normally")
    expected={k:v for k,v in mods.items() if side!="server" or v not in (VB,VF)}|{a.candidate.name:a.candidate_sha256}
    require(jars(dst/"pack/game/mods")==expected,"native client mod set differs from reviewed inputs")
    count=check(side,read(raw),read(clientlog),read(serverlog))
    return dict(checks=count,clientMods=expected,result=sha(raw),client=sha(clientlog),server=sha(serverlog))

def main():
    ap=argparse.ArgumentParser(description=__doc__)
    for k in ("fixtures","java21","java25","assets","server26","candidate"):ap.add_argument("--"+k,type=Path,required=True)
    for k in ("commit","candidate-sha256"):ap.add_argument("--"+k,required=True)
    ap.add_argument("--preflight-only",action="store_true");ap.add_argument("--allow-working-tree",action="store_true")
    ap.add_argument("--side",choices=["both","client","server"],default="both")
    a=ap.parse_args();root=Path(__file__).resolve().parents[2]
    require(git(root,"rev-parse","HEAD").decode().strip()==a.commit,"wrong checkout")
    dirty=bool(git(root,"status","--porcelain=v1","-z","--untracked-files=all"));require(not dirty or a.allow_working_tree,"dirty candidate")
    with ZipFile(a.candidate) as z:
        meta=json.loads(z.read("fabric.mod.json"));require(meta["id"]=="oleland" and "selftest" in json.dumps(meta["entrypoints"]).lower(),"remapped selftest candidate required")
    require(sha(a.candidate)==a.candidate_sha256,"candidate SHA mismatch")
    src,mods,entries,archive=preflight(a)
    def identity():
        return dict(source=id_for(snapshot(root)),candidate=sha(a.candidate),official=sha(a.server26),java21=sha(a.java21),java25=sha(a.java25),
                    clientClasspath=dependencies(src/"fixture/classpath.txt"),serverClasspath={str(p):sha(p) for p in entries})
    baseline=identity()
    work=root/"build/acceptance"/("via777-"+uuid.uuid4().hex);work.mkdir(parents=True)
    write(work/"manifest.json",dict(preflightOnly=a.preflight_only,sourceCommit=a.commit,modified=dirty,inputs=baseline,mods=mods,archivedControls=archive))
    print("VIA777 EVIDENCE",work,flush=True)
    if a.preflight_only:
        print("PREFLIGHT ONLY. Historical native client/server 777 controls and inputs verified; no new game run.");return
    results={}
    for side in (("client","server") if a.side=="both" else (a.side,)):
        try:
            require(identity()==baseline,"inputs changed");value=run(a,side,root,src,mods,entries,work/side)
            require(identity()==baseline,"inputs changed during run")
            results[side]={"pass":True,**value}
        except Exception as e:
            results[side]={"pass":False,"error":str(e)}
            write(work/"results.json",results);raise
        write(work/"results.json",results)
    write(work/"verdict.json",dict(passed=True,scope=a.side,manifestSha256=sha(work/"manifest.json"),resultsSha256=sha(work/"results.json")))

if __name__=="__main__":main()
