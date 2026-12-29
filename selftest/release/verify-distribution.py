"""Verify Oleland distribution payloads against the exact JARs used in game tests.

Distinct from a game test: byte equality cannot attest that a test actually ran.
The caller supplies the hashes recorded by the game runs, never a self-reported SHA.
"""
import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
import re
from zipfile import ZipFile


def require(condition, why):
    if not condition:
        raise ValueError(why)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def load(path):
    with ZipFile(path) as jar:
        out = {}
        for entry in jar.infolist():
            name = entry.filename
            clean = PurePosixPath(name)
            require(not clean.is_absolute() and ".." not in clean.parts and "\\" not in name, f"unsafe JAR path: {name}")
            if not entry.is_dir():
                require(name not in out, f"duplicate JAR entry: {name}")
                out[name] = jar.read(entry)
        return out


def json_rules(data):
    def unique(pairs):
        out = dict(pairs)
        require(len(out) == len(pairs), "duplicate JSON key")
        return out
    return json.loads(data.decode("utf-8"), object_pairs_hook=unique)


def compare(kind, formal, tested, expected, version, test_types):
    require(re.fullmatch(r"[0-9a-f]{64}", expected) and sha(tested.read_bytes()) == expected,
            f"{kind}: reviewed in-game artifact hash differs")
    base, game = load(formal), load(tested)
    require(any(n.startswith("io/github/kelemiao/oleland/") and n.endswith(".class") for n in base),
            f"{kind}: not a compiled Oleland JAR")
    def test_only(name):
        return name.endswith(".class") and name[:-6].split("$", 1)[0] in test_types
    require(not any(test_only(n) or n.endswith(".java") for n in base), f"{kind}: tests or source in release")
    extra = set(game) - set(base)
    missing = set(base) - set(game)
    require(not missing, f"{kind}: release entries not tested: {sorted(missing)[:5]}")
    require((bool(extra) and all(test_only(n) for n in extra)) if kind=="client" else not extra,
            f"{kind}: tested product entries absent from distribution: {sorted(n for n in extra if not test_only(n))[:5]}")
    normalized = []
    for name, a in base.items():
        b = game[name]
        if name == "fabric.mod.json":
            af, bf = json_rules(a), json_rules(b)
            require(af.get("version") == version and bf.get("version") == version, f"{kind}: wrong mod version")
            if kind == "client":
                ep = bf["entrypoints"]
                marker = "io.github.kelemiao.oleland.selftest.SelfTest"
                require(ep.get("client", []).count(marker) == 1 and
                        ep.pop("oleland_server_logic", None) == ["io.github.kelemiao.oleland.selftest.LogicProbe"],
                        "missing or unexpected in-game harness entries")
                ep["client"].remove(marker)
            require(af == bf, f"{kind}: declared mod behavior changed")
            require("selftest" not in json.dumps(af["entrypoints"]).lower(), f"{kind}: test entry point shipped")
        elif name == "plugin.yml" and kind == "platform":
            spec = a.decode("utf-8")
            require(re.search(r"(?m)^version:[ \t]*['\"]?"+re.escape(version)+r"['\"]?[ \t]*\r?$",spec)
                    and "io.github.kelemiao.oleland.platform.PlatformBridgePlugin" in spec,
                    "wrong platform plugin descriptor")
        if a == b or name == "fabric.mod.json":
            continue
        # CRLF/LF equivalence is allowed only for UTF-8 manifests, licenses and text assets.
        is_text = name.startswith(("LICENSE","META-INF/licenses/")) or name.endswith((".json",".yml",".txt",".md",".glsl",".vert",".frag"))
        if is_text and a.decode("utf-8").replace("\r\n","\n") == b.decode("utf-8").replace("\r\n","\n"):
            normalized.append(name)
        else:
            raise ValueError(f"{kind}: untested product bytes: {name}")
    descriptor = {"platform": "plugin.yml", "neoforge": "META-INF/neoforge.mods.toml"}.get(kind, "fabric.mod.json")
    if kind == "neoforge":
        # Server-only NeoForge release is a distinct loader, not a Fabric/Bukkit binary.
        template = Path(__file__).resolve().parents[2] / "bridge/src/neoforge/resources/META-INF/neoforge.mods.toml"
        def normalized_text(data):
            return data.decode("utf-8").replace("\r\n", "\n")
        model = normalized_text(template.read_bytes()).replace("%VERSION%", version)
        require(descriptor in base and normalized_text(base[descriptor]) == model,
                "neoforge: wrong registered loader, bridge metadata or version")
        require("io/github/kelemiao/oleland/neoforge/NeoForgeNativeBridge.class" in base
                and "fabric.mod.json" not in base and "plugin.yml" not in base,
                "neoforge: missing native entry point or unexpected other-loader entry point")
    require(descriptor in base, f"{kind}: no descriptor")
    return dict(kind=kind, formalSha256=sha(formal.read_bytes()), testedSha256=expected,
                classFiles=sum(n.endswith(".class") for n in base), resources=sum(not n.endswith(".class") for n in base),
                harnessOnlyClasses=len(extra), equivalentLineEndings=sorted(normalized))


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--version",required=True)
    p.add_argument("--release-root",type=Path,required=True)
    p.add_argument("--output",type=Path,required=True)
    kinds=("client","fabric","platform")
    for k in kinds:
        p.add_argument("--"+k,required=True,type=Path)
        p.add_argument("--"+k+"-sha",required=True)
    p.add_argument("--neoforge", type=Path, help="exact native NeoForge JAR used in the reviewed game run")
    p.add_argument("--neoforge-sha", help="its SHA-256 independently recorded by the game run")
    a=p.parse_args()
    require(re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+",a.version),"version must be explicit")
    test=Path(__file__).resolve().parents[1]/"java"
    types={f.relative_to(test).as_posix()[:-5] for f in test.rglob("*.java")}
    v=a.version+"+1.21.11.jar"
    paths=(a.release_root/("oleland-"+v),a.release_root/"bridge"/("oleland-fabric-bridge-"+v),
           a.release_root/"platform"/("oleland-platform-bridge-"+v))
    rows=[compare(k,r,getattr(a,k),getattr(a,k+"_sha").lower(),a.version,types) for k,r in zip(kinds,paths)]
    neo = a.release_root/"neoforge"/("oleland-neoforge-bridge-"+v)
    neo_template = Path(__file__).resolve().parents[2]/"bridge/src/neoforge/resources/META-INF/neoforge.mods.toml"
    if neo_template.is_file() or neo.exists() or a.neoforge is not None or a.neoforge_sha is not None:
        require(neo.is_file() and a.neoforge is not None and a.neoforge_sha is not None,
                "neoforge: a supported native loader requires its actual tested artifact and SHA")
        rows.append(compare("neoforge", neo, a.neoforge, a.neoforge_sha.lower(), a.version, types))
    with a.output.open("x",encoding="utf-8") as f:
        json.dump(dict(schema=1,version=a.version,artifacts=rows),f,indent=2);f.write("\n")
    for row in rows:
        print(f"PASS {row['kind']}: {row['classFiles']} classes, {row['resources']} resources ({row['harnessOnlyClasses']} tested-only classes)")
if __name__=="__main__":
    main()