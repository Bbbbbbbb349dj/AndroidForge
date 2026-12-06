"""Reproducible tracked-file census and risk triage, NOT a semantic/line audit.

No network, code execution of scanned files, credentials, or file content in output.
Run: python3 qa/repository_audit.py --output .cache/repository-audit.json
"""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]
PATTERNS = {
    'blocking_coroutine': r'\brunBlocking\s*[({]',
    'global_coroutine': r'\bGlobalScope\b',
    'unchecked_assertion': r'!!',
    'unimplemented': r'\bTODO\s*\(',
    'broad_catch': r'catch\s*\([^)]*:\s*(?:Exception|Throwable)\b',
    'permissive_hostname_verifier': r'HostnameVerifier\s*\{[^}]*\btrue\b',
}
CODE = {'.kt', '.kts', '.java', '.swift', '.py', '.sh', '.rs', '.c', '.cpp', '.h'}


def collect(root=ROOT):
    names = subprocess.check_output(['git', 'ls-files', '-z'], cwd=root).decode().split('\0')
    files, risks = [], []
    for name in sorted(filter(None, names)):
        path = root / name
        if not path.is_file():
            files.append({'path': name, 'status': 'missing_or_submodule'})
            continue
        raw = path.read_bytes()
        item = {'path': name, 'bytes': len(raw), 'sha256': hashlib.sha256(raw).hexdigest(),
                'review': 'not_semantically_reviewed'}
        try:
            text = raw.decode('utf-8') if b'\0' not in raw else None
        except UnicodeDecodeError:
            text = None
        item['kind'] = 'text' if text is not None else 'binary'
        if text is not None:
            item['lines'] = len(text.splitlines())
            if path.suffix in CODE:
                for label, pattern in PATTERNS.items():
                    for match in re.finditer(pattern, text):
                        risks.append({'path': name, 'line': text.count('\n', 0, match.start()) + 1,
                                      'pattern': label, 'status': 'needs_context_not_a_proven_bug'})
        files.append(item)
    return {'scope': 'All Git-tracked regular files; ignored/generated/local files excluded',
            'limitations': 'Hashes/line counts/pattern hits do NOT establish semantic correctness or runtime acceptance.',
            'counts': {'files': len(files), 'text_lines': sum(f.get('lines', 0) for f in files),
                       'directories': dict(sorted(Counter(f['path'].split('/')[0] for f in files).items())),
                       'risk_patterns': dict(sorted(Counter(r['pattern'] for r in risks).items()))},
            'files': files, 'risk_triage': risks}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', required=True, type=Path)
    args = parser.parse_args()
    report = collect()
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, indent=2) + '\n')
    print(json.dumps(report['counts'], indent=2))
