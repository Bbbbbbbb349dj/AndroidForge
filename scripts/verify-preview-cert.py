#!/usr/bin/env python3
"""Verify the certificate pin in successful apksigner --verbose --print-certs output."""
import argparse
import re
from pathlib import Path

from verify_apk_signer import certificate_fingerprints


def verify_pinned_report(output: str, expected: str) -> None:
    expected = re.sub(r'[:\s]', '', expected).lower()
    if not re.fullmatch(r'[0-9a-f]{64}', expected):
        raise ValueError('Missing or invalid expected certificate SHA-256 fingerprint')
    if not re.search(r'^Verifies\s*$', output, re.MULTILINE):
        raise ValueError('apksigner report does not indicate a verified APK')
    signer_count = re.findall(r'^Number of signers:\s*(\d+)\s*$', output, re.MULTILINE)
    if signer_count != ['1']:
        raise ValueError(f'Expected exactly one verified signer, got {signer_count!r}')
    actual = certificate_fingerprints(output)
    if actual != {expected}:
        raise ValueError('APK signing certificate is not the pinned performance signer')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('report', type=Path)
    parser.add_argument('expected_sha256')
    args = parser.parse_args()
    try:
        verify_pinned_report(args.report.read_text(), args.expected_sha256)
    except ValueError as exc:
        parser.exit(1, f'Certificate validation failed: {exc}\n')
    print('APK signature verified; one signer matches the pinned SHA-256 certificate.')
