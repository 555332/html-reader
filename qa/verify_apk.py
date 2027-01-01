"""Verify an APK against the release package identity and public signer fingerprint."""

import argparse
from hashlib import file_digest
from pathlib import Path
import re
import subprocess


def output(command):
    return subprocess.run(command, check=True, stdout=subprocess.PIPE, text=True, encoding="utf-8").stdout


def normalize_sha256(value):
    digest = value.replace(":", "").strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", digest):
        raise ValueError("ANDROID_CERT_SHA256 must contain 64 hexadecimal digits")
    return digest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--cert-sha256", required=True)
    args = parser.parse_args()
    try:
        expected_signer = normalize_sha256(args.cert_sha256)
    except ValueError as error:
        parser.error(str(error))

    windows = (args.build_tools / "apksigner.bat").is_file()
    signer_tool = args.build_tools / ("apksigner.bat" if windows else "apksigner")
    aapt_tool = args.build_tools / ("aapt.exe" if windows else "aapt")
    verification = output([signer_tool, "verify", "--verbose", "--print-certs", args.apk])
    signers = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})\s*$", verification, re.MULTILINE)
    if [value.lower() for value in signers] != [expected_signer]:
        raise SystemExit(f"APK signer SHA-256 differs from the expected signer: {signers}")

    metadata = output([aapt_tool, "dump", "badging", args.apk])
    if "sdkVersion:'35'" not in metadata or "targetSdkVersion:'37'" not in metadata:
        raise SystemExit("Expected minimum Android 15 (35) and target Android 17 (37)")
    print("Verified minSdk=35 targetSdk=37")
    package_line = next((line for line in metadata.splitlines() if line.startswith("package: ")), "")
    package = dict(re.findall(r"(\w+)='([^']*)'", package_line))
    expected_package = {"name": "com.local.htmlreader", "versionCode": "4", "versionName": "2.1.0"}
    if any(package.get(key) != value for key, value in expected_package.items()):
        raise SystemExit(f"APK package identity differs from release 2.1.0: {package_line}")
    with args.apk.open("rb") as stream:
        digest = file_digest(stream, "sha256").hexdigest()
    args.apk.with_suffix(args.apk.suffix + ".sha256").write_text(f"{digest}  {args.apk.name}\n", encoding="ascii")
    print(package_line)
    print(f"Signer SHA-256: {expected_signer}")
    print(f"APK SHA-256: {digest}")


if __name__ == "__main__":
    main()
