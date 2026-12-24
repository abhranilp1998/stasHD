"""Build and verify the seven Stashd Preview assets locally. Never publish or tag."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import ssl
import subprocess
import sys
import tempfile
from xml.etree import ElementTree
from zipfile import ZipFile


ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "app/build"
REPO = "abhranilp1998/stasHD"
PACKAGE = "com.abhranil.stashd.preview"
# Public signer of v0.4.0-rc.3-preview. A new debug key cannot update that installation.
PREVIEW_SHA256 = "e044c94c7435b155825b4bded3159f21536a6f1823cc1a56e1a33fc2c278432b"
# SHA-256 of the public Web client ID in the pinned permanent-key rc.2 APK.
WEB_CLIENT_SHA256 = "3e648b7b105b8ecb07580953c0d23f93ce35e3017ac0f08f694da223c0f8fb52"
GUIDES = ("USER-GUIDE.md", "PHONE-TEST-CHECKLIST.md")


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def run(*args):
    return subprocess.check_output(args, cwd=ROOT, text=True).strip()


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def github_check(commit):
    base = f"repos/{REPO}"
    remote = run("gh", "api", f"{base}/commits/{commit}", "--jq", ".sha")
    require(remote == commit, "Push the reviewed source commit first.")
    endpoint = f"{base}/actions/workflows/checks.yml/runs?head_sha={commit}&per_page=1"
    runs = json.loads(run("gh", "api", endpoint))["workflow_runs"]
    require(runs and runs[0]["head_sha"] == commit and runs[0]["conclusion"] == "success"
            and runs[0]["status"] == "completed" and runs[0]["head_repository"]["full_name"] == REPO,
            f"The latest Android checks must pass for {commit}. Use --local-only for testing.")
    return runs[0]["html_url"]


def check_reports():
    suites = [ElementTree.parse(path).getroot()
              for path in (BUILD / "test-results/testDebugUnitTest").glob("TEST-*.xml")]
    passed, failures, errors, skipped = [
        sum(int(suite.attrib[key]) for suite in suites)
        for key in ("tests", "failures", "errors", "skipped")
    ]
    # The previous preview ran 229 tests. A filtered Gradle run also produces green XML.
    require(passed >= 229 and failures == errors == skipped == 0,
            f"Incomplete or failing JVM suite ({passed} tests). Check testDebugUnitTest reports.")
    for variant in ("debug", "preview"):
        report = BUILD / f"reports/lint-results-{variant}.txt"
        require(report.read_text().strip() == "No issues found.", f"Check {report}")
    return passed


def preview_certificate(signature):
    require(re.search(r"(?m)^Number of signers: 1$", signature), "Expected exactly one APK signer.")
    pems = re.findall(r"-----BEGIN CERTIFICATE-----.+?-----END CERTIFICATE-----", signature, re.S)
    require(len(pems) == 1, "Expected one preview certificate.")
    der = ssl.PEM_cert_to_DER_cert(pems[0])
    require(hashlib.sha256(der).hexdigest() == PREVIEW_SHA256,
            "Wrong signer. Use the existing Stashd Preview keystore.")
    return pems[0] + "\n"


def expected_client(local_only):
    value = os.getenv("STASHD_PREVIEW_WEB_CLIENT_ID")
    if value is None and local_only:
        return None  # Gradle may opt in through the user's stashd.previewWebClientId property.
    value = (value or "").strip()
    require(local_only or value, "Set STASHD_PREVIEW_WEB_CLIENT_ID to package the public preview.")
    require(not value or hashlib.sha256(value.encode()).hexdigest() == WEB_CLIENT_SHA256,
            "The preview must use the Stashd rc.2 Web client ID.")
    return bool(value)


def verify_client(dex, expected):
    ids = {value for data in dex
           for value in re.findall(rb"[0-9]+-[A-Za-z0-9_-]+\.apps\.googleusercontent\.com", data)}
    if ids:
        require(len(ids) == 1 and hashlib.sha256(next(iter(ids))).hexdigest() == WEB_CLIENT_SHA256,
                "Unexpected Web client ID in the preview APK.")
    require(expected is None or bool(ids) == expected, "APK does not match the requested Google Drive configuration.")
    return bool(ids)


def verify_apk(tools, apk, mapping, commit, version, code, expect_client):
    signature = run(tools / "apksigner", "verify", "--verbose", "--print-certs-pem", apk)
    pem = preview_certificate(signature)
    badging = run(tools / "aapt", "dump", "badging", apk)
    require(badging.startswith(f"package: name='{PACKAGE}' versionCode='{code}' versionName='{version}' ")
            and "application-label:'Stashd Preview'" in badging
            and "application-debuggable" not in badging, "Wrong package, version, label or debug flag.")
    manifest = run(tools / "aapt", "dump", "xmltree", apk, "AndroidManifest.xml")
    for action in ("SEND", "SEND_MULTIPLE"):
        require(f'"android.intent.action.{action}"' in manifest, f"Missing {action} in the APK manifest.")
    with mapping.open("rb") as stream:
        map_id = re.search(rb"(?m)^# pg_map_id: ([a-f0-9]+)$", stream.read(4096))
    require(map_id, "Missing preview R8 map ID.")
    with ZipFile(apk) as archive:
        revision = archive.read("META-INF/version-control-info.textproto")
        require(f'revision: "{commit}"'.encode() in revision, "APK source revision differs from HEAD.")
        dex = [archive.read(name) for name in archive.namelist() if name.endswith(".dex")]
        require(any(b'"pg-map-id":"' + map_id[1] + b'"' in data for data in dex),
                "R8 mapping does not match the preview APK.")
        configured = verify_client(dex, expect_client)
    run(tools / "zipalign", "-c", "-P", "16", "4", apk)
    print(run(sys.executable, ROOT / "scripts/verify_apk_native.py", apk))
    return pem, configured


def write_assets(folder, info, pem):
    apk_name = f"Stashd-v{info['version']}.apk"
    info["apkSha256"] = sha256(folder / apk_name)
    (folder / "release-certificate.pem").write_text(pem)
    (folder / "build-info.json").write_text(json.dumps(info, indent=2) + "\n")
    for guide in GUIDES:
        shutil.copyfile(ROOT / "docs" / guide, folder / guide)
    names = [apk_name, "release-certificate.pem", "build-info.json", "R8-mapping.txt", *GUIDES]
    sums = folder / "SHA256SUMS.txt"
    sums.write_text("".join(f"{sha256(folder / name)}  {name}\n" for name in names))
    expected = set(names + [sums.name])
    require({path.name for path in folder.iterdir()} == expected, "Unexpected preview assets.")
    for line in sums.read_text().splitlines():
        digest, name = line.split("  ", 1)
        path = folder / name
        require(path.stat().st_size > 0 and sha256(path) == digest, f"Invalid asset {name}")
    return expected


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--local-only", action="store_true",
                        help="Allow uncommitted edits and skip GitHub checks. Never distribute this build.")
    args = parser.parse_args()
    expect_client = expected_client(args.local_only)
    commit = run("git", "rev-parse", "HEAD")
    dirty = bool(run("git", "status", "--porcelain"))
    require(args.local_only or not dirty, "Commit the reviewed source first or use --local-only.")
    sdk = os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT")
    require(sdk, "Set ANDROID_HOME to the Android SDK directory.")
    tools = Path(sdk) / "build-tools/36.0.0"
    require(tools.is_dir(), "Install Android SDK Build Tools 36.0.0.")
    gradle = (ROOT / "app/build.gradle.kts").read_text()
    base = re.search(r'(?m)^\s*versionName = "(\d+\.\d+\.\d+-rc\.\d+)"$', gradle)
    number = re.search(r"(?m)^\s*versionCode = (\d+)$", gradle)
    require(base and number and int(number[1]) > 7, "Expected an RC newer than preview versionCode 7.")
    version, code = base[1] + "-preview", int(number[1])
    ci = None if args.local_only else github_check(commit)
    env = dict(os.environ, STASHD_WEB_CLIENT_ID="")
    # Finish both variants' generated Hilt sources before lint indexes them.
    for tasks in (["assemblePreview", "testDebugUnitTest"], ["lintDebug", "lintPreview"]):
        subprocess.run(["./gradlew", *tasks, "--console=plain"], cwd=ROOT, env=env, check=True)
    passed = check_reports()
    channel = "local-only" if args.local_only else "releases"
    target = ROOT / "output" / channel / f"v{version}"
    target.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=target.parent) as temp:
        stage = Path(temp)
        apk = stage / f"Stashd-v{version}.apk"
        mapping = stage / "R8-mapping.txt"
        shutil.copyfile(BUILD / "outputs/apk/preview/app-preview.apk", apk)
        shutil.copyfile(BUILD / "outputs/mapping/preview/mapping.txt", mapping)
        pem, configured = verify_apk(tools, apk, mapping, commit, version, code, expect_client)
        info = dict(version=version, versionCode=code, packageName=PACKAGE, commit=commit,
                    certificateSha256=PREVIEW_SHA256, signer="Android Debug (preview only)",
                    debuggable=False, sourceDirty=dirty, localOnly=args.local_only, androidChecks=ci,
                    sourceMode="Android document picker and sharing" + (", optional Google Drive" if configured else ""),
                    googleDriveConfigured=configured, demo=False,
                    unitTestsPassed=passed, lint=["debug", "preview"])
        expected = write_assets(stage, info, pem)
        require(run("git", "rev-parse", "HEAD") == commit and
                (args.local_only or not run("git", "status", "--porcelain")),
                "Source changed while packaging. Start again.")
        require(not target.is_symlink(), "Unexpected preview output symlink.")
        target.mkdir(exist_ok=True)
        require(all(path.name in expected and path.is_file() and not path.is_symlink()
                    for path in target.iterdir()), f"Unexpected files in {target}.")
        for path in stage.iterdir():
            path.replace(target / path.name)
    print(f"Verified {passed} tests and seven assets in {target}")
    print(f"APK SHA-256 {info['apkSha256']}")
    if args.local_only:
        print("Local test package only. Do not publish.")


if __name__ == "__main__":
    main()
