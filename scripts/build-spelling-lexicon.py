#!/usr/bin/env python3
"""Build spelling validity only from an unpacked SCOWL 2020.12.07 release.
Usage: python3 scripts/build-spelling-lexicon.py /path/to/scowl-2020.12.07
No network access or frequency filtering. Output is deterministic and fully expanded.
"""
from pathlib import Path
import hashlib
import re
import sys

source = Path(sys.argv[1])
root = Path(__file__).resolve().parents[1]
asset = root / 'app/src/main/assets/spelling_en.txt'
levels = {10, 20, 35, 40, 50, 55, 60}
pattern = re.compile(r'(english|american|british|british_z)-(words|contractions)\.(\d+)$')
words = set()
inputs = []
for path in sorted((source / 'final').iterdir()):
    match = pattern.fullmatch(path.name)
    if not match or int(match[3]) not in levels:
        continue
    inputs.append(path.name)
    for word in path.read_text(encoding='iso-8859-1').splitlines():
        # No proper names/abbreviations/upper/special lists, no lossy accent folding.
        if re.fullmatch(r"[a-z]+(?:'[a-z]+)?", word) and len(word) <= 48:
            words.add(word)
asset.write_text('\n'.join(sorted(words)) + '\n')
(root / 'app/src/main/assets/licenses/scowl.txt').write_bytes((source / 'Copyright').read_bytes())
print(f'{len(words)} spelling forms; SHA-256 {hashlib.sha256(asset.read_bytes()).hexdigest()}')
print('Inputs: ' + ', '.join(inputs))
