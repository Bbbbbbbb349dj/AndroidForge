"""Fail closed unless both APKs verify and have identical signer certificate sets."""
import argparse
import re
import subprocess


def certificate_fingerprints(output):
    fingerprints = {
        match.lower() for match in re.findall(
            r'certificate SHA-256 digest:\s*([a-fA-F0-9]{64})(?=\s|$)', output
        )
    }
    if not fingerprints:
        raise ValueError('No valid SHA-256 signing certificate in apksigner output')
    return fingerprints


def verify_same_signer(apksigner, previous, candidate):
    def verified(apk):
        result = subprocess.run(
            [str(apksigner), 'verify', '--verbose', '--print-certs', str(apk)],
            check=True, capture_output=True, text=True,
        )
        return certificate_fingerprints(result.stdout)
    if verified(previous) != verified(candidate):
        raise SystemExit('Signing certificate mismatch: this APK is not an in-place upgrade')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('apksigner', 'previous', 'candidate'):
        parser.add_argument('--' + name, required=True)
    args = parser.parse_args()
    verify_same_signer(args.apksigner, args.previous, args.candidate)
    print('Both APKs verified; signing certificates match.')
