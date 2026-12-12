"""Replay the workflow's Gradle steps with disposable build and display commands."""

import os
from pathlib import Path
import subprocess
import tempfile

github = Path(__file__).resolve().parents[1]
workflow = (github / "workflows/check.yml").read_text()
commands = [line.split("run: ", 1)[1] for line in workflow.splitlines()
            if "run: " in line and "./gradlew" in line]
if not commands:
    raise SystemExit("Missing Gradle checks")

with tempfile.TemporaryDirectory() as folder:
    root = Path(folder)
    (root / ".github").symlink_to(github)
    for name in ("gradlew", "xvfb-run"):
        stub = root / name
        stub.write_text('#!/bin/bash\neval "$PROBE"\n')
        stub.chmod(0o755)
    for command in commands:
        for probe, expected in [
            ("echo 'SCRIPT ERROR: probe' >&2", 1),
            ("echo 'ERROR: probe'", 1),
            ("echo '[Render thread/ERROR] (Minecraft) probe'", 1),
            ("exit 7", 7),
            ("echo 'WARNING: probe'", 0),
            ("echo '[Render thread/ERROR] (Minecraft) Illegal option value 0 for Anisotropic Filtering'", 0),
            ("echo '[Render thread/ERROR] (Minecraft) Illegal option value 0 for Anisotropic Filtering; probe'", 1),
        ]:
            env = dict(os.environ, PROBE=probe, PATH=folder + os.pathsep + os.environ["PATH"])
            result = subprocess.run(["bash", "-e", "-c", command], cwd=root, env=env, capture_output=True)
            if result.returncode != expected:
                raise SystemExit(f"{command!r} with {probe!r} returned {result.returncode}, expected {expected}")
