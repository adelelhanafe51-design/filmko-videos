#!/usr/bin/env python3
"""apk_verify.py <apk> <sealKey> <expectCertHex> [expectVersionName] - build gate for the release APK.
Checks: signing cert fingerprint, the seal key really inside the dex, and the version string.
Prints PASS/FAIL per check and exits non-zero on any failure."""
import sys, re, base64, hashlib, zipfile, subprocess, glob, os

apk, seal, expect_cert = sys.argv[1], sys.argv[2], sys.argv[3].lower()
expect_ver = sys.argv[4] if len(sys.argv) > 4 else None
ok = True

bt = sorted(glob.glob(os.path.join(os.environ.get('ANDROID_HOME', '/usr/local/lib/android/sdk'), 'build-tools', '*')))
signer = os.path.join(bt[-1], 'apksigner') if bt else 'apksigner'
out = subprocess.run([signer, 'verify', '--print-certs', apk], capture_output=True, text=True).stdout
m = re.search(r'SHA-256 digest:\s*([0-9a-fA-F]{64})', out)
got = m.group(1).lower() if m else ''
cert_ok = got == expect_cert
print('CERT:', 'PASS' if cert_ok else 'FAIL', got[:16] + '...')
ok &= cert_ok

want = hashlib.sha256(seal.encode()).hexdigest()
pat = re.compile(rb'(?<=[\x00])[A-Za-z0-9+/=]{40,64}(?=\x00)')
found = False
with zipfile.ZipFile(apk) as z:
    dex = b''
    for n in z.namelist():
        if re.match(r'classes\d*\.dex$', n):
            data = z.read(n)
            dex += data
            for mm in pat.finditer(data):
                if hashlib.sha256(mm.group(0)).hexdigest() == want:
                    found = True
print('SEAL KEY IN APK:', 'PASS' if found else 'FAIL')
ok &= found

if expect_ver:
    ver_ok = expect_ver.encode() in dex
    print('VERSION', expect_ver, 'in dex:', 'PASS' if ver_ok else 'FAIL')
    ok &= ver_ok

print('APK-VERIFY:', 'PASS' if ok else 'FAIL')
sys.exit(0 if ok else 1)
