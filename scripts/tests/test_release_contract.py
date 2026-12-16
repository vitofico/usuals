"""Prevent upgrade instructions and failure evidence from drifting from the local gates."""
import hashlib
import json
import os
import shutil
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]


class ReleaseContractTest(unittest.TestCase):
    def test_documented_upgrade_range_has_registered_migrations_and_room_schemas(self):
        module = ROOT / "data/local"
        source = module / "src/main/java/io/theficos/usuals/data/local"
        database = (source / "UsualsDatabase.kt").read_text()
        version = int(re.findall(r"^    version = (\d+),", database, re.M)[0])
        guide = (ROOT / "docs/known-issues.md").read_text()
        self.assertIn(f"from schema 4 through schema {version} ", guide)
        foundation = (ROOT / "docs/sync/local-foundation.md").read_text()
        self.assertIn(".addMigrations(*supportedMigrations())", database)
        registered = database.split("fun supportedMigrations() = arrayOf(", 1)[1].split(")", 1)[0].split(",")
        names = {name.strip() for name in registered}
        migrations = "\n".join(p.read_text() for p in source.glob("*Migration.kt"))
        for v in range(4, version + 1):
            schema = module / "schemas/io.theficos.usuals.data.local.UsualsDatabase" / f"{v}.json"
            self.assertEqual(json.loads(schema.read_text())["database"]["version"], v)
            self.assertRegex(foundation, rf"\bSchema {v}\b")
            if v < version:
                self.assertIn(f"MIGRATION_{v}_{v+1}", names)
                self.assertIn(f"Migration({v}, {v+1})", migrations)

    def test_image_selection_works_with_either_hash_command(self):
        for hash_command in ("shasum", "sha256sum"):
            with self.subTest(hash_command=hash_command), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                scripts = root / "scripts"
                scripts.mkdir()
                helper = scripts / "build-image-name"
                shutil.copy2(ROOT / "scripts/build-image-name", helper)
                for tool in ("dirname", "bash"):
                    (scripts / tool).symlink_to(shutil.which(tool) or self.fail(f"Missing {tool}"))
                # The tool absent from this host still needs its CLI contract exercised.
                installed = shutil.which(hash_command)
                if installed:
                    (scripts / hash_command).symlink_to(installed)
                else:
                    shim = scripts / hash_command
                    flags = ["-a", "256"] if hash_command == "shasum" else []
                    shim.write_text(f"#!{sys.executable}\nimport hashlib,sys\n"
                                    f"assert sys.argv[1:-1] == {flags!r}\n"
                                    "print(hashlib.sha256(open(sys.argv[-1], 'rb').read()).hexdigest())\n")
                    shim.chmod(0o755)
                for contents in (b"FROM first", b"FROM second"):
                    (root / "Dockerfile").write_bytes(contents)
                    name = subprocess.check_output([str(helper)], env={**os.environ, "PATH": str(scripts)}, text=True)
                    self.assertEqual(name.strip(), "usuals-build:" + hashlib.sha256(contents).hexdigest()[:12])

    def test_split_android_jobs_keep_the_full_debug_gate(self):
        with tempfile.TemporaryDirectory() as directory:
            scripts = Path(directory) / "scripts"
            scripts.mkdir()
            shutil.copy(ROOT / "scripts/check-ci", scripts)
            retry = scripts / "retry-gradle-download"
            retry.write_text('#!/bin/sh\nprintf "%s\\n" "$@"\n')
            retry.chmod(0o755)

            def tasks(mode):
                args = subprocess.check_output(
                    [scripts / "check-ci", mode], text=True,
                    env={**os.environ, "GITHUB_ACTIONS": "true"},
                ).splitlines()
                self.assertEqual(args[0], "scripts/dgradle")
                self.assertIn("--continue", args)
                return args[1:args.index("--continue")]

            unit = tasks("android-unit")
            lint = tasks("android-lint")
            self.assertEqual(set(unit + lint), set(tasks("android-debug")))
            self.assertIn("test", unit)
            self.assertEqual(unit[unit.index("-x") + 1], "testReleaseUnitTest")
            self.assertEqual(lint, [":data:local:kspDebugKotlin", "lint"])

        ci = (ROOT / ".github/workflows/android-ci.yaml").read_text()
        self.assertIn("scripts/check-ci android-unit ", ci)
        self.assertIn("android-lint", ci.split("\n  release:\n")[1].split("needs: [")[1].split("]")[0])
        unsigned = ci.split("\n  unsigned:\n")[1].split("\n  release:\n")[0]
        self.assertNotIn("actions/gradle-cache", unsigned)
        self.assertIn("--no-build-cache", unsigned)

    def test_failure_logs_keep_exit_code_and_are_selected_for_upload(self):
        ci = (ROOT / ".github/workflows/android-ci.yaml").read_text()
        for job in ("android", "server", "android-release", "android-lint"):
            with self.subTest(job=job), tempfile.TemporaryDirectory() as directory:
                job_text = re.split(r"\n  [\w-]+:\n", ci.split(f"\n  {job}:\n", 1)[1], maxsplit=1)[0]
                command = next(line.strip() for line in job_text.splitlines()
                               if line.strip().startswith(f"scripts/check-ci {job}"))
                fixture = Path(directory) / "scripts/check-ci"
                fixture.parent.mkdir()
                fixture.write_text("#!/bin/sh\necho 'assertion failed' >&2\nexit 17\n")
                fixture.chmod(0o755)
                self.assertIn("set -o pipefail", job_text)
                run = subprocess.run(["bash", "-o", "pipefail", "-c", command],
                                     cwd=directory, capture_output=True)
                self.assertEqual(run.returncode, 17)
                name = f"{job}-checks.log"
                self.assertIn("assertion failed", (Path(directory) / name).read_text())
                upload = job_text.split("- name: Retain", 1)[1]
                self.assertIn("!cancelled()", upload)
                self.assertIn(name, upload)
                if job in ("android", "server"):
                    self.assertIn("TEST-*.xml", upload)
                if job == "android-lint":
                    self.assertIn("lint-results", upload)

    def test_profile_requires_one_measurement_per_history_size(self):
        collector = ROOT / "scripts/browser/device-evidence.py"
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            stages = root / "device-stages.txt"
            command = [sys.executable, str(collector), directory]
            for sizes, valid in [([5000, 100, 1000], True), ([100, 100, 5000], False),
                                 ([100, 1000, 5001], False), ([100, 1000], False)]:
                with self.subTest(sizes=sizes):
                    (root / "timings.log").write_text("".join(
                        f"synthetic=true purchases={n} commitP95Ms=1.5 observerP95Ms=2.2 snapshotVerified=true\n"
                        for n in sizes))
                    stages.write_text("profile\n")
                    check = subprocess.run([*command, "--require-profile"], capture_output=True)
                    self.assertEqual(check.returncode == 0, valid, check.stderr)
                    stages.write_text("profile\nprofile-pass\n")
                    report = subprocess.run(command, capture_output=True)
                    self.assertEqual(report.returncode == 0, valid, report.stderr)

    def test_device_summary_has_only_known_measurements_and_stages(self):
        collector = ROOT / "scripts/browser/device-evidence.py"
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            stages = root / "device-stages.txt"
            stages.write_text("provision\nprofile\nfooter-fail\n")
            timings = root / "timings.log"
            sample = "synthetic=true purchases=100 commitP95Ms=1.5 observerP95Ms=2.2 snapshotVerified=true"
            timings.write_text(sample)
            (root / "unrelated.json").write_text("never_report")
            command = [sys.executable, str(collector), directory]
            report = json.loads(subprocess.check_output(command))
            self.assertEqual(report["stages"][-1], "footer-fail")
            self.assertEqual(report["timings"][0]["purchases"], "100")
            self.assertNotIn("never_report", json.dumps(report))
            for invalid in [sample + " unrelated=1", sample + " encodeP95Ms=unknown", "purchases=42"]:
                timings.write_text(invalid)
                self.assertNotEqual(subprocess.run(command, capture_output=True).returncode, 0)
            timings.write_text(sample)
            stages.write_text("unknown-stage")
            self.assertNotEqual(subprocess.run(command, capture_output=True).returncode, 0)
