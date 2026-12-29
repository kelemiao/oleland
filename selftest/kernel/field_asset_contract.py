#!/usr/bin/env python3
"""Compare field art in a built runtime, self-test, sources JAR, and optional unfiltered baseline."""
import argparse
import hashlib
import json
from pathlib import Path
import zipfile

PREFIX = 'assets/oleland/textures/gui/field/'
MASTERS = ('aperture', 'exit-light', 'plate-guard', 'plate-sandbox', 'plate-sync',
           'settings-dark', 'settings-light', 'sync-dark', 'sync-light', 'trace-dark', 'trace-light')
OMITTED = {stem + suffix for stem in MASTERS for suffix in ('.png', '.png.mcmeta')}
PLATES = ['plate-' + n for n in ('guard', 'sandbox', 'sync')] + [
    tool + '-' + side for tool in ('settings', 'sync', 'trace', 'exit') for side in ('light', 'dark')]
ACTIVE = {'exit-dark', 'wordmark', 'mark-dark', 'mark-light',
          'source-snapshot', 'source-projection', 'source-orbits', 'state-discard', 'state-failed', 'state-hurt'}
ACTIVE.update('glyph-' + t for t in ('settings', 'sync', 'trace', 'exit'))
ACTIVE.update('aperture-' + str(i) for i in range(6))
ACTIVE.update(p + '-' + str(i) for p in PLATES for i in range(3))
REQUIRED = {stem + suffix for stem in ACTIVE for suffix in ('.png', '.png.mcmeta')}


def sha(data):
    return hashlib.sha256(data).hexdigest()


def read_archive(path):
    found = {}
    sizes = {}
    with zipfile.ZipFile(path) as z:
        for item in z.infolist():
            if item.is_dir() or not item.filename.startswith(PREFIX):
                continue
            name = item.filename[len(PREFIX):]
            if '/' in name or name in found:
                raise ValueError('Unexpected nested or duplicate field entry: ' + name)
            if item.file_size > (16 << 20):
                raise ValueError('Unexpectedly large field resource: ' + name)
            found[name] = sha(z.read(item))
            sizes[name] = item.compress_size
    return found, sizes


def same(actual, expected, label):
    bad = sorted(k for k in actual.keys() & expected.keys() if actual[k] != expected[k])
    missing = sorted(expected.keys() - actual.keys())
    extra = sorted(actual.keys() - expected.keys())
    if bad or missing or extra:
        raise ValueError(f'{label}: missing={missing}, extra={extra}, changed={bad}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--checkout', type=Path, required=True)
    parser.add_argument('--runtime', type=Path, required=True)
    parser.add_argument('--harness', type=Path, required=True)
    parser.add_argument('--sources', type=Path, required=True)
    parser.add_argument('--locked-masters', type=Path, required=True,
                        help='Exact reviewed source-master SHA-256 manifest')
    parser.add_argument('--unfiltered-baseline', type=Path,
                        help='Optional prior runtime from the same unmodified artwork generation')
    args = parser.parse_args()
    root = args.checkout / 'src' / 'main' / 'resources' / PREFIX
    sources = {p.name: sha(p.read_bytes()) for p in root.iterdir() if p.is_file()}
    lock = json.loads(args.locked_masters.read_text(encoding='utf-8'))
    locked = {entry['Name']: entry['SHA256'] for entry in lock['entries']}
    if len(lock['entries']) != len(OMITTED) or set(locked) != OMITTED:
        raise ValueError('Reviewed master manifest is inconsistent')
    same({n: sources[n] for n in OMITTED if n in sources}, locked, 'locked masters')
    missing = (REQUIRED | OMITTED) - sources.keys()
    if missing or OMITTED & REQUIRED:
        raise ValueError('Field asset contract is inconsistent: ' + str(sorted(missing)))
    if any(n.endswith('.png') and n + '.mcmeta' not in sources for n in sources):
        raise ValueError('Missing texture filter metadata')
    kept = {n: v for n, v in sources.items() if n not in OMITTED}
    runtime, _ = read_archive(args.runtime)
    same(runtime, kept, 'runtime')
    same(read_archive(args.harness)[0], kept, 'harness')
    same(read_archive(args.sources)[0], sources, 'sources')
    receipt = dict(verified=True, sourceEntries=len(sources), runtimeEntries=len(runtime),
                   omittedSourceEntries={n: sources[n] for n in sorted(OMITTED)},
                   retainedDigest=sha(json.dumps(sorted(kept.items()), separators=(',', ':')).encode()))
    if args.unfiltered_baseline:
        previous, packed = read_archive(args.unfiltered_baseline)
        same(previous, sources, 'unfiltered baseline')
        receipt['removedBaselineCompressedPayloadBytes'] = sum(packed[n] for n in OMITTED)
        receipt['baselineWholeJarBytes'] = args.unfiltered_baseline.stat().st_size
        receipt['candidateWholeJarBytes'] = args.runtime.stat().st_size
    print(json.dumps(receipt, indent=2))


if __name__ == '__main__':
    main()
