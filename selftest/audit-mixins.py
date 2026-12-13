"""Checks every mixin's injection points against the game's bytecode, without starting the game.

A mixin that names a method or an instruction that does not exist is not a compile error: the game
crashes when the mixins are applied. This finds that beforehand, in about half a minute.

Usage:
    python -I audit_mixins.py <minecraft jar> <fabric classes dir> <mixin source dir> <cache dir>

- minecraft jar:  the game jar with the names the sources use (Mojang names in development)
- fabric classes: a directory with Fabric API's classes, e.g. an unpacked networking module jar
- cache dir:      where the `javap` listings are kept; it is created when it does not exist

`javap` is taken from JAVA_HOME, or from the PATH when that is not set. Exit status 1 when something
is missing.
"""
import os
import re
import shutil
import subprocess
import sys

JAR, FABRIC, MIXINS, CACHE = sys.argv[1:5]
JAVAP = shutil.which("javap", path=os.path.join(os.environ.get("JAVA_HOME", ""), "bin")) or shutil.which("javap")
INJECTING = ("Inject", "WrapOperation", "WrapMethod", "WrapWithCondition", "ModifyArg", "ModifyVariable")
os.makedirs(CACHE, exist_ok=True)
problems = 0
checked = 0


def dump(owner):
    """The `javap -p -c` listing of a class."""
    key = os.path.join(CACHE, re.sub(r"[^A-Za-z0-9_]", "_", owner) + ".txt")
    if not os.path.exists(key):
        classpath = JAR if owner.startswith("net.minecraft") else FABRIC
        out = subprocess.run([JAVAP, "-p", "-c", "-cp", classpath, owner],
                             capture_output=True, text=True, encoding="utf-8", errors="replace")
        with open(key, "w", encoding="utf-8") as f:
            f.write(out.stdout)
    with open(key, encoding="utf-8") as f:
        return f.read()


def members(text):
    """[(signature, body)] for every member of a listing; a field has no body."""
    result = []
    current, body = None, []
    for line in text.split("\n"):
        if re.match(r"^  \S.*;\s*$", line):
            if current is not None:
                result.append((current, "\n".join(body)))
            current, body = line.strip(), []
        elif current is not None:
            body.append(line)
    if current is not None:
        result.append((current, "\n".join(body)))
    return result


def blocks(source, annotation):
    """(end, argument text) of every `@annotation(...)` in a source; the end is where its handler begins."""
    for match in re.finditer(r"@" + annotation + r"\(", source):
        depth, index = 1, match.end()
        while index < len(source) and depth:
            depth += (source[index] == "(") - (source[index] == ")")
            index += 1
        yield index, source[match.end():index - 1]


def strings(value):
    return re.findall(r'"([^"]*)"', value)


def fail(kind, source, detail):
    global problems
    problems += 1
    print("%-14s %-36s %s" % (kind, source, detail))


files = [name for name in sorted(os.listdir(MIXINS)) if name.endswith(".java")]
for file_name in files:
    source = open(os.path.join(MIXINS, file_name), encoding="utf-8", newline="").read().replace("\r", "")
    imports = {short: package for package, short in re.findall(r"^import ([\w.]+)\.(\w+);", source, re.M)}
    by_class = re.search(r"@Mixin\((?:value\s*=\s*)?(\w+(?:\.\w+)*)\.class", source)
    by_name = re.search(r"@Mixin\(targets\s*=\s*\"([^\"]*)\"", source)
    if by_class:
        # Holder.Reference.class is the nested class Reference of the imported class Holder. A name
        # that is written in full, net.minecraft.x.Y.class, is taken as it is.
        parts = by_class.group(1).split(".")
        owner = ".".join([imports[parts[0]]] + parts) if parts[0] in imports else by_class.group(1)
    else:
        owner = by_name.group(1)
    simple = owner.split(".")[-1]
    listing = members(dump(owner))
    if not listing:
        fail("NO TARGET", file_name, owner)
        continue
    methods, fields, signatures = {}, {}, {}
    for signature, body in listing:
        if "(" not in signature:
            fields[signature.rstrip(";").split()[-1]] = body
            continue
        if signature.split("(")[0].split()[-1].split(".")[-1] == simple:
            name = "<init>"  # a constructor: javap names it after the class
        else:
            name = signature.split("(")[0].split()[-1]
        methods[name] = body
        signatures[name] = signature

    for kind in INJECTING:
        for handler_at, block in blocks(source, kind):
            # A handler has to be static as its target is, or not, as Mixin rejects the other way round.
            handler = re.match(r"\s*(?:@[\w.]+(?:\([^()]*\))?\s*)*(?:public |private |protected )?(static )?[\w<>, .?\[\]]+ \w+\$?\w*\(",
                               source[handler_at:handler_at + 400])
            handler_is_static = bool(handler and handler.group(1))
            specs = re.search(r"method\s*=\s*(\{[^}]*\}|\"[^\"]*\")", block, re.S)
            target = re.search(r"target\s*=\s*\"([^\"]*)\"", block)
            for spec in strings(specs.group(1)) if specs else []:
                checked += 1
                method = spec.split("(")[0]
                if method not in methods:
                    fail("NO METHOD", file_name, "%s.%s" % (simple, spec))
                    continue
                if ("static" in signatures[method].split("(")[0]) != handler_is_static:
                    fail("STATIC MISMATCH", file_name, "the handler of %s.%s is %sstatic, the target is %sstatic"
                         % (simple, spec, "" if handler_is_static else "not ", "" if "static" in signatures[method] else "not "))
                if not target:
                    continue
                member, descriptor = target.group(1)[1:].split(";", 1)
                body = methods[method]
                found = False
                # javap writes a reference as net/minecraft/X.name:(...)V, or as X.name:... when X is
                # the class itself, which is why both forms are looked for.
                printed = descriptor.replace("(", ":(", 1)
                for prefix in (member.replace(".", "/") + ".", ""):
                    if prefix + printed in body:
                        found = True
                if not found and not owner.startswith("net.minecraft"):
                    # In Fabric API's own classes the game's names are the intermediary ones.
                    found = printed.split(":", 1)[0] + ":" in body
                if not found:
                    fail("NO INSTRUCTION", file_name, "in %s.%s: %s" % (simple, method, target.group(1)[:130]))

    for _, block in blocks(source, "Accessor"):
        for field in strings(block):
            checked += 1
            if field not in fields:
                fail("NO FIELD", file_name, "@Accessor(\"%s\") on %s" % (field, simple))

    for _, block in blocks(source, "Invoker"):
        for method in strings(block):
            checked += 1
            if method not in methods:
                fail("NO METHOD", file_name, "@Invoker(\"%s\") on %s" % (method, simple))

    for match in re.finditer(r"@Shadow(?:\s*@\w+)*\s+(?:public |private |protected )?(?:static )?(?:final )?[\w<>\[\], .?]+ (\w+)\s*(\(|;)", source):
        checked += 1
        member = match.group(1)
        if member not in (methods if match.group(2) == "(" else fields):
            fail("NO SHADOW", file_name, "%s on %s" % (member, simple))

print("checked %d injection points and members in %d mixins, %d problems" % (checked, len(files), problems))
sys.exit(1 if problems else 0)
