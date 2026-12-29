"""Exercise the release gate using disposable copies of a compiled official candidate."""
import argparse, hashlib, importlib.util, tempfile
from pathlib import Path
from zipfile import ZipFile

def main():
    args=argparse.ArgumentParser()
    args.add_argument("--bridge",required=True,type=Path)
    args.add_argument("--version",required=True)
    args.add_argument("--reviewed-sha",required=True)
    a=args.parse_args()
    spec=importlib.util.spec_from_file_location("oleland_release_gate",Path(__file__).with_name("verify-distribution.py"))
    gate=importlib.util.module_from_spec(spec);spec.loader.exec_module(gate)
    gate.compare("neoforge",a.bridge,a.bridge,a.reviewed_sha,a.version,set())
    originals=gate.load(a.bridge)
    desc="META-INF/neoforge.mods.toml"
    entry="io/github/kelemiao/oleland/neoforge/NeoForgeNativeBridge.class"
    bad_versions=dict(originals);bad_versions[desc]=bad_versions[desc].replace(a.version.encode(),b"0.0.invalid")
    assert bad_versions[desc]!=originals[desc]
    wrong_loader=dict(originals);wrong_loader["plugin.yml"]=b"name: wrong-loader"
    no_entry=dict(originals);del no_entry[entry]
    with tempfile.TemporaryDirectory(prefix="oleland-release-check-") as temp:
        for label,values in (("wrong-version",bad_versions),("other-loader",wrong_loader),("missing-entry",no_entry)):
            dest=Path(temp)/(label+".jar")
            with ZipFile(dest,"w") as z:
                for key,data in values.items():
                    z.writestr(key,data)
            try:
                gate.compare("neoforge",dest,dest,hashlib.sha256(dest.read_bytes()).hexdigest(),a.version,set())
            except ValueError:
                print("PASS rejects",label)
            else:
                raise AssertionError(label+" accepted")
    print("PASS exact reviewed native loader descriptor, class entry and version")
if __name__=="__main__":main()
