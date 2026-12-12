"""Stream both channels to CI and fail even when a tool only logs an error."""

import re
import subprocess
import sys

error = re.compile(rb"\b(?:ERROR|FATAL)(?:\s*:|\])|Exception in thread |^e: ", re.I)
failed = False
with subprocess.Popen(sys.argv[1:], stdout=subprocess.PIPE, stderr=subprocess.STDOUT) as process:
    for line in process.stdout:
        sys.stdout.buffer.write(line)
        sys.stdout.buffer.flush()
        if error.search(re.sub(rb"\x1b\[[0-9;]*m", b"", line)):
            failed = True
sys.exit(process.returncode or int(failed))
