"""Fast, actual-filesystem checks of the acceptance gates; these do not count as game tests."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
import compat_matrix as m
from compat_case_gates import REQUIRED, STAGES, missing

class Gates(unittest.TestCase):
    def test_tree(self):
        with tempfile.TemporaryDirectory() as t:
            root=Path(t).resolve()
            def git(*args):
                subprocess.run(["git","-C",str(root),*args],check=True,stdout=subprocess.DEVNULL)
            git("init","-q")
            for name,value in {".gitignore":"build/\n","stonecutter.gradle.kts":"first\n","gradle.properties":"first\n"}.items():
                (root/name).write_text(value)
            git("add",".")
            git("-c","user.name=Fixture","-c","user.email=fixture@localhost","commit","-qm","fixture")
            before=m.snapshot(root)
            ignored=root/"build";ignored.mkdir();(ignored/"output").write_text("output")
            m.check_identity(before,m.snapshot(root))
            a=root/"late.java";a.write_text("late")
            with self.assertRaisesRegex(ValueError,"late.java"): m.check_identity(before,m.snapshot(root))
            a.unlink()
            p=root/"gradle.properties";p.write_text("changed")
            with self.assertRaisesRegex(ValueError,"gradle.properties"):m.check_identity(before,m.snapshot(root))
            p.unlink()
            with self.assertRaisesRegex(ValueError,"gradle.properties"):m.check_identity(before,m.snapshot(root))
            git("rm","gradle.properties")
            with self.assertRaisesRegex(ValueError,"gradle.properties"):m.check_identity(before,m.snapshot(root))
    def test_results(self):
        base=["PASS","SCENARIO heavy","TICKS 1","MILLIS 1","CHECK PASS x (observed)"]
        self.assertEqual(m.result_errors("heavy",base),(1,[]))
        for lines in (base[:-1],base+["CHECK FAIL y (broken)"],base[1:],base[:2]+base[3:],["PASS","SCENARIO soak"]+base[2:]):
            self.assertTrue(m.result_errors("heavy",lines)[1])
        self.assertTrue(m.validate("heavy","\n".join(base),"","",0,600)[1])
    def test_raw_boundaries(self):
        base="PASS\nSCENARIO heavy\nTICKS 2\nMILLIS 3\nCHECK PASS ok\n"
        base+="STAGE "+STAGES["heavy"]+"\n"+"".join("CHECK PASS "+k+" (observed)\n" for k in REQUIRED["heavy"].split() if not k.startswith("no-stutter-"))
        entry="CHECK PASS no-stutter-when-entering (longest entry frame 100 ms, complete takeover 200 ms; 3800 entities)\n"
        leave="CHECK PASS no-stutter-when-leaving (longest exit frame 100 ms)\n"
        log="[00:00:00] SELF-TEST PASSED\n"
        client="Loading Minecraft 1.21.11 with Fabric Loader\n[selftest] scenario heavy starting"
        def check(text):return m.validate("heavy",text,log,client,0,600)[1]
        self.assertFalse(check(base+entry+leave))
        for text in (base+entry.replace(" 100 ms"," 101 ms")+leave,base+entry+leave.replace("100","101"),
                     base+entry.replace("3800","3799")+leave, base+entry):
            self.assertTrue(check(text))
        soak="PASS\nSCENARIO soak\nTICKS 2\nMILLIS 3\nSTAGE "+STAGES["soak"]+"\n"+"".join("CHECK PASS "+k+" (observed)\n" for k in REQUIRED["soak"].split())
        def soakgate(run):return m.validate("soak",soak,log+run,client.replace("heavy","soak"),0,600)[1]
        self.assertFalse(soakgate("  STATE SOAK_DONE millis=600000 chats=5\n"))
        self.assertTrue(soakgate("  STATE SOAK_DONE millis=599999 chats=5\n"))
        self.assertTrue(soakgate(""))
    def test_premature_cases(self):
        for scenario, stage in STAGES.items():
            short=f"PASS\nSCENARIO {scenario}\nSTAGE {stage}\nTICKS 3\nMILLIS 2\nCHECK PASS incidental\n"
            self.assertTrue(missing(scenario,short),scenario)
        for scenario in ("sandbox","singleplayer","via26"):
            text="STAGE "+STAGES[scenario]+"\n"+"".join("CHECK PASS "+k+" (ok)\n" for k in REQUIRED[scenario].split())
            self.assertTrue(missing(scenario,text),scenario)
    def test_live_link_assertions(self):
        old="STAGE "+STAGES["sync"]+"\n"+"".join("CHECK PASS "+k+" (observed)\n" for k in REQUIRED["sync"].split())
        self.assertFalse(missing("sync",old,archived_103=True))
        self.assertTrue(missing("sync",old))
        additions=["native-view-replacement-does-not-receive-sandbox-display","native-resource-warm-owned-and-selected-pack",
                   "native-resource-active-owned-and-selected-pack","native-packet-warm-same-ping-different-authority",
                   "native-packet-initial-secondary-tickets-used"]
        for phase in ("warm","active"):
            additions.extend([f"native-link-{phase}-source-cannot-log-in-secondary",f"native-tags-{phase}-server-registry-owned",f"native-tags-{phase}-cross-generation-codec"])
        current=old+"".join("CHECK PASS "+k+" (observed)\n" for k in additions)
        self.assertFalse(missing("sync",current))
        for k in additions:self.assertTrue(missing("sync",current.replace("CHECK PASS "+k+" ","MISSING ")))
    def test_dimension_and_smoke_evidence(self):
        keys=set(REQUIRED["dimension"].split())
        trail={"native-return-reentry-start","native-return-screen-replaced-controller-mid-restore","native-return-no-old-pose-after-reentrant-callback"}
        for prefix in ("custom-source-","registered-type-"):
            for key in "original-registered-caves no-unrequested-warm-or-entry command-borrowed-original-view exact-world-and-type wrong-actual-world-refused wrong-actual-generator-refused native-edit-visible original-block-and-connection grant-consumed fresh-instance-back-home".split():
                trail.add(prefix+key)
        def result(s,ks,stage=None):
            return "STAGE "+(stage or STAGES[s])+"\n"+"".join("CHECK PASS "+k+" (observed)\n" for k in sorted(ks))
        self.assertFalse(missing("dimension",result("dimension",keys,"dimension/BACK"),archived_103=True))
        self.assertTrue(missing("dimension",result("dimension",keys,"dimension/BACK")))
        for name,allkeys in (("dimension",keys|trail),("smoke",set(REQUIRED["smoke"].split()))):
            self.assertFalse(missing(name,result(name,allkeys)))
            for key in allkeys:self.assertTrue(missing(name,result(name,allkeys-{key})),key)
    def test_mod_identity(self):
        with tempfile.TemporaryDirectory() as t:
            root=Path(t)
            a=root/"addon.jar";a.write_bytes(b"first")
            before=m.jars(root)
            a.write_bytes(b"changed")
            with self.assertRaises(ValueError):m.check_identity(before,m.jars(root))
            a.write_bytes(b"first");b=root/"addon2.jar";b.write_bytes(b"first")
            with self.assertRaises(ValueError):m.check_identity(before,m.jars(root))
            b.unlink();a.unlink()
            with self.assertRaises(ValueError):m.check_identity(before,m.jars(root))

if __name__=="__main__":
    unittest.main(verbosity=2)
