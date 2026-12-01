#!/usr/bin/env python3
"""apk_verify.py <apk> <sealKey> <expectCertHex> [expectVersionName] - build gate for the release APK.
Checks the signing cert, that the seal key really is inside the app, and the version the APK reports.
Prints PASS/FAIL per check and exits non-zero on any failure."""
import sys, re, hashlib, zipfile, subprocess, glob, os

apk, seal, expect_cert = sys.argv[1], sys.argv[2], sys.argv[3].lower()
expect_ver = sys.argv[4] if len(sys.argv) > 4 else None
ok = True
sdk = os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT') or '/usr/local/lib/android/sdk'
bt = sorted(glob.glob(os.path.join(sdk, 'build-tools', '*')))
tool = lambda n: os.path.join(bt[-1], n) if bt else n

out = subprocess.run([tool('apksigner'), 'verify', '--print-certs', apk], capture_output=True, text=True).stdout
m = re.search(r'SHA-256 digest:\s*([0-9a-fA-F]{64})', out)
got = m.group(1).lower() if m else ''
print('CERT:', 'PASS' if got == expect_cert else 'FAIL', got[:16] + '...')
ok &= got == expect_cert

dex = b''
with zipfile.ZipFile(apk) as z:
    for n in z.namelist():
        if re.match(r'classes\d*\.dex$', n):
            dex += z.read(n)

want = seal.strip().encode()
found = want in dex
if not found:
    whash = hashlib.sha256(want).hexdigest()
    for mm in re.finditer(rb'[A-Za-z0-9+/=]{40,64}', dex):
        if hashlib.sha256(mm.group(0)).hexdigest() == whash:
            found = True
            break
print('SEAL KEY IN APK:', 'PASS' if found else 'FAIL')
ok &= found

if expect_ver:
    badging = subprocess.run([tool('aapt2'), 'dump', 'badging', apk], capture_output=True, text=True).stdout
    vm = re.search(r"versionName='([^']+)'", badging)
    ver = vm.group(1) if vm else '(unknown)'
    vok = ver == expect_ver
    print(f'VERSION: {ver} (want {expect_ver}) ->', 'PASS' if vok else 'FAIL')
    ok &= vok

print('APK-VERIFY:', 'PASS' if ok else 'FAIL')
sys.exit(0 if ok else 1)
