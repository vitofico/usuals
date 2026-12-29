"""Only synthetic local samples and isolated stubbed PostgreSQL commands."""
import json
import os
from pathlib import Path
import runpy
import subprocess
import tempfile
import time
import unittest


ROOT = Path(__file__).resolve().parents[2]
TOOLS = ROOT / "deploy/k8s/tools"
summary = runpy.run_path(str(ROOT / "server/scripts/profile_summary.py"))["catchup_summary"]
deployment = runpy.run_path(str(ROOT / "server/scripts/prepare-deployment"))


class MaintenanceTest(unittest.TestCase):
    def test_a_stopped_base_backup_releases_its_lock_and_publishes_nothing(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            base = root / "base"
            for name, body in {"pg_basebackup": 'touch "$STARTED"\nsleep 1', "pg_verifybackup": "exit 0", "sync": "exit 0"}.items():
                command = root / name
                command.write_text("#!/bin/sh\n" + body + "\n")
                command.chmod(0o700)
            started = root / "started"
            env = dict(os.environ, PATH=str(root) + os.pathsep + os.environ["PATH"],
                       USUALS_BASE_DIRECTORY=str(base), STARTED=str(started))
            backup = subprocess.Popen(["sh", str(TOOLS / "base-backup")], env=env)
            deadline = time.monotonic() + 10
            while not started.exists() and time.monotonic() < deadline:
                time.sleep(0.01)
            backup.terminate()
            self.assertEqual(backup.wait(timeout=10), 143)
            self.assertFalse((base / ".running").exists())
            self.assertEqual([path for path in base.iterdir() if not path.name.startswith(".base-partial-")], [])

    def test_identity_inventory_accepts_what_the_server_accepts(self):
        inventory = {"issuer": "https://auth.example.org/realms/usuals", "clientId": "usuals",
                     "adminSubjects": [], "allowedGroups": [], "egressCidrs": ["192.0.2.10/32"]}
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / "identity.json"
            def read(**changes):
                path.write_text(json.dumps({**inventory, **changes}))
                return deployment["oidc_inventory"](path)
            self.assertEqual(read(), inventory)
            read(issuer="https://auth.example.org/application/o/usuals/", adminSubjects=["one"], allowedGroups=["family"])
            with self.assertRaises(AssertionError):
                read(issuer="http://auth.example.org/realms/usuals")
            with self.assertRaises(AssertionError):
                read(adminSubjects=["one", "one"])

    def test_only_accepted_samples_contribute_to_latency(self):
        shed = summary([(503, 1)] * 24)
        self.assertIsNone(shed["catchupAcceptedP95Ms"])
        self.assertEqual(shed["catchupAccepted"], 0)
        mixed = summary([(503, 1)] * 23 + [(200, 101)])
        self.assertEqual(mixed["catchupAcceptedP95Ms"], 101)
        self.assertEqual(mixed["catchupShed"], 23)
        self.assertEqual(summary([(200, ms) for ms in range(1, 21)])["catchupAcceptedP95Ms"], 19)

    def test_pruning_rechecks_surviving_bases_and_never_touches_staging(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            base = root / "base"
            wal = root / "wal"
            wal.mkdir()
            stage = base / ".base-partial-test"
            stage.mkdir(parents=True)
            (stage / "sample").write_text("unfinished")
            old = base / "20261201T010000Z"
            new = base / "20261202T010000Z"
            old.mkdir()
            new.mkdir()
            segment = "0" * 23 + "1"
            (new / "backup_label").write_text(f"START WAL LOCATION: 0/0 (file {segment})\n")
            for name, body in {
                "pg_verifybackup": 'test "$FAIL" != verify',
                "pg_archivecleanup": 'printf "%s\\n" "$*" >> "$TRACE"\n[ "$1" = -n ] || [ "$FAIL" != wal ]',
                "sync": "exit 0",
            }.items():
                command = root / name
                command.write_text("#!/bin/sh\n" + body + "\n")
                command.chmod(0o700)

            trace = root / "trace"
            def invoke(script, *args, failure="", keep="1"):
                env = dict(os.environ, PATH=str(root) + os.pathsep + os.environ["PATH"],
                           USUALS_KEEP_BASES=keep, USUALS_BASE_DIRECTORY=str(base),
                           USUALS_WAL_DIRECTORY=str(wal), FAIL=failure, TRACE=str(trace))
                return subprocess.run(["sh", str(TOOLS / script), *args], env=env,
                                      capture_output=True, text=True, cwd=root)

            self.assertNotEqual(invoke("prune-backups", failure="verify").returncode, 0)
            self.assertTrue(old.exists())
            self.assertFalse(trace.exists())
            partial = invoke("prune-backups", failure="wal")
            self.assertNotEqual(partial.returncode, 0)
            self.assertIn("base retention complete", partial.stdout)
            self.assertFalse(old.exists())
            self.assertTrue(new.exists())
            self.assertNotEqual(invoke("prune-backups", "--retry-wal", failure="verify").returncode, 0)
            self.assertEqual(invoke("prune-backups", "--preview-wal").returncode, 0)
            self.assertTrue(trace.read_text().splitlines()[-1].startswith("-n "))
            self.assertEqual(invoke("prune-backups", "--retry-wal").returncode, 0)
            self.assertEqual(trace.read_text().splitlines()[-1], f"-x .gz {wal} {segment}")
            (base / ".running").mkdir()
            self.assertNotEqual(invoke("prune-backups", "--retry-wal").returncode, 0)
            report = invoke("base-backup", "--staging-report")
            self.assertEqual(report.returncode, 0, report.stderr)
            self.assertIn("partial_bases=1 allocated_bytes=", report.stdout)
            self.assertIn("running_lock=yes", report.stdout)
            self.assertTrue((base / ".running").exists())
            self.assertTrue((stage / "sample").is_file())
            self.assertTrue(new.exists())

            (base / ".running").rmdir()
            for day in [1, *range(3, 12)]:
                backup = base / f"202612{day:02d}T010000Z"
                backup.mkdir()
                (backup / "backup_label").write_text((new / "backup_label").read_text())
            self.assertEqual(invoke("prune-backups", keep="010").returncode, 0)
            self.assertEqual(len(list(base.glob("2026*"))), 10)
            self.assertFalse(old.exists())
            self.assertTrue(new.exists())
