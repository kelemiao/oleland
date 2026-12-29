"""Unit cases for evidence handling; these are not real game acceptance."""
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile
import importlib.util
import json
import unittest
import sys
sys.dont_write_bytecode = True
path=Path(__file__).with_name("verify-distribution.py")
spec=importlib.util.spec_from_file_location("distribution",path)
v=importlib.util.module_from_spec(spec);spec.loader.exec_module(v)


class Distribution(unittest.TestCase):
    def setUp(self):
        self.tmp=TemporaryDirectory();self.addCleanup(self.tmp.cleanup)
        self.base=Path(self.tmp.name)
        self.formal=self.base/"formal.jar";self.game=self.base/"actual.jar"
        common={"version":"1.2.3","entrypoints":{"client":["io.github.kelemiao.oleland.OlelandClient"]}}
        self.prod={"fabric.mod.json":json.dumps(common).encode(),"LICENSE-oleland":b"abc\n",
                   "assets/oleland/data.bin":b"\x01\x02\x03","io/github/kelemiao/oleland/OlelandClient.class":b"main",
                   "io/github/kelemiao/oleland/Nested$One.class":b"nested"}
        self.review=dict(self.prod)
        common["entrypoints"]["client"].append("io.github.kelemiao.oleland.selftest.SelfTest")
        common["entrypoints"]["oleland_server_logic"]=["io.github.kelemiao.oleland.selftest.LogicProbe"]
        self.review["fabric.mod.json"]=json.dumps(common).encode()
        self.review["LICENSE-oleland"]=b"abc\r\n"
        self.type="io/github/kelemiao/oleland/selftest/SelfTest"
        self.review[self.type+".class"]=b"fixture"
    def write(self,p,data):
        with ZipFile(p,"w") as z:
            for n,b in data.items(): z.writestr(n,b)
    def run_compare(self,hash_override=None):
        self.write(self.formal,self.prod);self.write(self.game,self.review)
        return v.compare("client",self.formal,self.game,hash_override or v.sha(self.game.read_bytes()),"1.2.3",{self.type})
    def test_known_harness_only_and_text(self):
        r=self.run_compare()
        self.assertEqual((r["classFiles"],r["harnessOnlyClasses"],r["equivalentLineEndings"]),(2,1,["LICENSE-oleland"]))
    def test_omitted_real_inner_class(self):
        del self.prod["io/github/kelemiao/oleland/Nested$One.class"]
        with self.assertRaises(ValueError):self.run_compare()
    def test_shipped_harness(self):
        self.prod[self.type+"$1.class"]=b"test"
        with self.assertRaises(ValueError):self.run_compare()
    def test_changed_binary_or_resource(self):
        self.prod["assets/oleland/data.bin"]+=b"\n"
        with self.assertRaises(ValueError):self.run_compare()
    def test_digest_mismatch(self):
        with self.assertRaises(ValueError):self.run_compare("0"*64)
    def test_unknown_entrypoint(self):
        obj=json.loads(self.review["fabric.mod.json"]);obj["entrypoints"]["client"].append("AnotherMain")
        self.review["fabric.mod.json"]=json.dumps(obj).encode()
        with self.assertRaises(ValueError):self.run_compare()
    def test_missing_descriptor(self):
        del self.prod["fabric.mod.json"];del self.review["fabric.mod.json"]
        with self.assertRaises(ValueError):self.run_compare()


if __name__=="__main__":unittest.main()