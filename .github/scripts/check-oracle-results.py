#!/usr/bin/env python3
"""Require every pinned JavaScript oracle test to pass."""

import sys
from xml.etree import ElementTree


report = ElementTree.parse(sys.argv[1])
tests = report.findall(".//testcase")
if len(tests) != 4:
    raise SystemExit(f"Expected 4 JavaScript oracle tests, found {len(tests)}")

unsuccessful = [
    test.attrib["name"]
    for test in tests
    if any(test.find(result) is not None for result in ("skipped", "failure", "error"))
]
if unsuccessful:
    raise SystemExit("JavaScript oracle tests did not pass: " + ", ".join(unsuccessful))

print("4 JavaScript oracle tests passed, including 30,000 corpus prefixes.")
