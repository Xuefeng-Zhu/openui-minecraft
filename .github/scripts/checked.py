"""Stream both channels to CI and fail even when a tool only logs an error."""

import re
import subprocess
import sys

error = re.compile(rb"\b(?:ERROR|FATAL)(?:\s*:|\])|Exception in thread |^e: ", re.I)
# Minecraft logs this at ERROR level for its own default options.txt on a fresh client.
known_noise = re.compile(rb"\(Minecraft\) Illegal option value 0 for Anisotropic Filtering$")
failed = False
with subprocess.Popen(sys.argv[1:], stdout=subprocess.PIPE, stderr=subprocess.STDOUT) as process:
    for line in process.stdout:
        sys.stdout.buffer.write(line)
        sys.stdout.buffer.flush()
        plain = re.sub(rb"\x1b\[[0-9;]*m", b"", line).rstrip(b"\r\n")
        if error.search(plain) and not known_noise.search(plain):
            failed = True
sys.exit(process.returncode or int(failed))
