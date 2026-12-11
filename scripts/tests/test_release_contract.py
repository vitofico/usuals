"""Prevent upgrade instructions and failure evidence from drifting from the local gates."""
import json
from pathlib import Path
import re
import subprocess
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
        registered = database.split(".addMigrations(", 1)[1].split(")", 1)[0].split(",")
        names = {name.strip() for name in registered}
        migrations = "\n".join(p.read_text() for p in source.glob("*Migration.kt"))
        for v in range(4, version + 1):
            schema = module / "schemas/io.theficos.usuals.data.local.UsualsDatabase" / f"{v}.json"
            self.assertEqual(json.loads(schema.read_text())["database"]["version"], v)
            if v < version:
                self.assertIn(f"MIGRATION_{v}_{v+1}", names)
                self.assertIn(f"Migration({v}, {v+1})", migrations)

    def test_failure_logs_keep_exit_code_and_are_selected_for_upload(self):
        ci = (ROOT / ".github/workflows/android-ci.yaml").read_text()
        for job in ("android", "server"):
            with self.subTest(job=job), tempfile.TemporaryDirectory() as directory:
                job_text = re.split(r"\n  [\w-]+:\n", ci.split(f"\n  {job}:\n", 1)[1], maxsplit=1)[0]
                command = next(line.strip() for line in job_text.splitlines()
                               if line.strip().startswith(f"scripts/check-ci {job} "))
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
                self.assertIn("TEST-*.xml", upload)
                if job == "android":
                    self.assertIn("lint-results", upload)
