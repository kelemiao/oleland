#!/usr/bin/env python3
"""Prepare exact, visually identical external-pack probe from an existing isolated candidate."""
import argparse
import hashlib
import json
from pathlib import Path
import zipfile

PACK = 'oleland-field-asset-selftest.zip'
PREFIX = 'assets/oleland/textures/gui/field/'
EXPECTED = {
    PREFIX + 'mark-dark.png': (4462, '83a026352ad6d4b86b4e1f663e422e6df56d1cc4fa3a3af613bc5588fab212dc'),
    PREFIX + 'mark-dark.png.mcmeta': (40, '5ecd14569b77926061dae218b07af27a6d70787d6e92540574294a863796f896'),
}


def sha(data):
    return hashlib.sha256(data).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--candidate-jar', type=Path, required=True,
                        help='Already identity-verified isolated candidate JAR')
    parser.add_argument('--out-dir', type=Path, required=True,
                        help='Existing empty physical directory dedicated to this synthetic pack')
    args = parser.parse_args()
    # Only expected tiny art entries are read; no audio or unrelated resources.
    payload = {}
    with zipfile.ZipFile(args.candidate_jar) as z:
        for name, (size, digest) in EXPECTED.items():
            matches = [i for i in z.infolist() if i.filename == name and not i.is_dir()]
            if len(matches) != 1 or matches[0].file_size != size:
                raise ValueError('Wrong or duplicate candidate entry: ' + name)
            data = z.read(matches[0])
            if len(data) != size or sha(data) != digest:
                raise ValueError('Candidate art changed: ' + name)
            payload[name] = data
    payload['pack.mcmeta'] = json.dumps(
        {'pack': {'description': 'Field art precedence self-test', 'pack_format': 75,
                  'min_format': [75, 0], 'max_format': [75, 0]}},
        separators=(',', ':')).encode()
    # Never overwrite an existing pack, and never create/modify any game profile.
    out_parent = args.out_dir
    if (not out_parent.is_absolute() or out_parent.resolve(strict=True) != out_parent
            or not out_parent.is_dir() or any(out_parent.iterdir())):
        raise ValueError('Unexpected output directory')
    target = out_parent / PACK
    with zipfile.ZipFile(target, 'x') as z:
        for name, data in sorted(payload.items()):
            info = zipfile.ZipInfo(name, date_time=(2026, 12, 29, 0, 0, 0))
            z.writestr(info, data, compress_type=zipfile.ZIP_DEFLATED)
    print(str(target), sha(target.read_bytes()))


if __name__ == '__main__':
    main()
