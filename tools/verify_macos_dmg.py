"""Verify the development DMG and run both checks against its embedded Atelier app."""

import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile

HDIUTIL = "/usr/bin/hdiutil"
BUNDLE_NAMES = ("PokecomPBAtelier.app", "Pokecom-PB-Atelier.app", "Pokecom PB Atelier.app")
BUNDLE_CHECK = Path(__file__).with_name("verify_macos_foundation.py")


def artifact_info(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return {"name": path.name, "bytes": path.stat().st_size, "sha256": digest.hexdigest()}


def command(args, timeout):
    return subprocess.run(args, capture_output=True, text=True, timeout=timeout)


def run_checks(dmg, speed_percent, report):
    verification = command([HDIUTIL, "verify", str(dmg)], 90)
    report["checksumVerified"] = verification.returncode == 0
    if not report["checksumVerified"]:
        raise RuntimeError(verification.stderr.strip() or "DMG checksum verification failed")

    mount = Path(tempfile.mkdtemp(prefix="PB Atelier DMG ")).resolve()
    mounted = False
    try:
        attachment = command([HDIUTIL, "attach", str(dmg), "-readonly", "-nobrowse", "-mountpoint", str(mount)], 45)
        mounted = attachment.returncode == 0
        if not mounted:
            raise RuntimeError(attachment.stderr.strip() or "DMG mount failed")

        app = next((mount / name for name in BUNDLE_NAMES if (mount / name).is_dir()), None)
        if app is None:
            raise RuntimeError("Expected the Atelier app at the root of the mounted DMG")

        with tempfile.TemporaryDirectory(prefix="PB Atelier DMG reports ") as temporary:
            for check in ("source", "foundation"):
                output = Path(temporary) / f"{check}.json"
                args = [sys.executable, str(BUNDLE_CHECK), str(app), "--check", check, "--output", str(output)]
                if check == "source":
                    args.extend(["--speed-percent", str(speed_percent)])
                completed = command(args, 90)
                result = json.loads(output.read_text(encoding="utf-8")) if output.is_file() else {}
                report["checks"][check] = result
                if completed.returncode != 0 or result.get("passed") is not True:
                    details = completed.stderr.strip().replace(str(mount), "$MOUNT")
                    raise RuntimeError(f"{check} check failed" + (f": {details}" if details else ""))
    finally:
        # Never recursively delete a mount point, even when attachment or cleanup fails.
        report["mountedReadOnly"] = mounted
        if mounted or mount.is_mount():
            detached = command([HDIUTIL, "detach", str(mount)], 30)
            report["detached"] = detached.returncode == 0
            if not report["detached"]:
                report["cleanupError"] = detached.stderr.strip() or f"Could not detach {mount}"
        if not mount.is_mount():
            mount.rmdir()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("dmg", type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--speed-percent", type=int, choices=[80, 90, 100, 110, 120], default=110, help="PB-100 speed to restore from isolated settings")
    args = parser.parse_args()
    dmg = args.dmg.resolve()
    if not dmg.is_file() or dmg.suffix.lower() != ".dmg":
        parser.error("dmg must be an existing .dmg file")

    output = args.output.resolve()
    if output == dmg or (output.exists() and output.samefile(dmg)):
        parser.error("--output must not overwrite the DMG")
    report = {"artifact": artifact_info(dmg), "checks": {}, "passed": False}
    try:
        run_checks(dmg, args.speed_percent, report)
        # Detect an artifact changed or rebuilt during validation.
        report["sameArtifactAfterChecks"] = artifact_info(dmg) == report["artifact"]
        report["passed"] = report["detached"] and report["sameArtifactAfterChecks"]
    except (OSError, RuntimeError, ValueError, subprocess.TimeoutExpired) as failure:
        report["error"] = str(failure)

    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"passed": report["passed"], "artifact": report["artifact"], "report": str(args.output)}, ensure_ascii=False))
    return 0 if report["passed"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
