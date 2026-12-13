"""Writes the class path of a Minecraft version as a launcher would build it. Reads only.

    python -I write-classpath.py <version json> <libraries directory> <output file> [one more entry]...

Only the libraries that are allowed on Windows are taken, natives left out (they are found through
java.library.path). The entries given after the output file come last.
"""
import json
import os
import sys

version = json.load(open(sys.argv[1], encoding='utf-8'))
libraries = sys.argv[2].replace('\\', '/')
entries = []
for library in version['libraries']:
    allowed = True
    for rule in library.get('rules', []):
        is_allow = rule.get('action') == 'allow'
        os_rule = rule.get('os', {})
        if os_rule:
            here = os_rule.get('name') in (None, 'windows')
            allowed = is_allow == here
    if not allowed:
        continue
    artifact = library.get('downloads', {}).get('artifact')
    if artifact:
        entries.append(libraries + '/' + artifact['path'])
    else:
        group, name, release = library['name'].split(':')[:3]
        relative = '/'.join(group.split('.')) + '/' + name + '/' + release + '/' + name + '-' + release + '.jar'
        entries.append(libraries + '/' + relative)
entries += [entry.replace('\\', '/') for entry in sys.argv[4:]]
missing = [entry for entry in entries if not os.path.exists(entry)]
with open(sys.argv[3], 'w', encoding='utf-8') as out:
    out.write(';'.join(entries))
print('%d entries, missing: %s' % (len(entries), missing[:4]))
if missing:
    sys.exit(1)
