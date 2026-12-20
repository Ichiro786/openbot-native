"""Turns Gradle, lint, JUnit and instrumentation failures into GitHub check annotations.

One annotation per kind holds every line, so nothing is lost to the per-step annotation cap.
usage: ci-annotate.py [--raw] <title> <log or directory>...
--raw keeps every line of the files as they are, for diagnostics written to be read whole.
"""
import glob
import os
import re
import sys
import xml.etree.ElementTree as ET

root = os.environ.get("GITHUB_WORKSPACE", "")


def short(path):
    path = path.replace("file://", "")
    return path[len(root) + 1:] if root and path.startswith(root) else path


def emit(title, lines):
    if not lines:
        return
    body = "\n".join(lines)[:60000]
    body = body.replace("%", "%25").replace("\r", "").replace("\n", "%0A")
    print(f"::error title={title}::{body}")


def from_log(path):
    out, wrong, grab, stack = [], [], False, 0
    for line in open(path, errors="replace"):
        line = line.rstrip("\n")
        if line.startswith("INSTRUMENTATION_STATUS: stack="):
            stack = 80
        elif line.startswith("INSTRUMENTATION_"):
            stack = 0
        if stack > 0:
            stack -= 1
            out.append(line)
            continue
        m = re.match(r"^e: (file://)?(\S+?):(\d+):(\d+) (.*)$", line)
        if m:
            out.append(f"{short(m.group(2))}:{m.group(3)}:{m.group(4)} {m.group(5)}")
            continue
        if re.match(r"^\s*(Could not (find|resolve)|> Could not|Execution failed|AAPT|ERROR:|error:)", line):
            out.append(line.strip())
        if line.startswith("* What went wrong:"):
            grab = True
            continue
        if grab:
            if line.startswith("* Try:") or line.startswith("* Exception is:"):
                grab = False
            elif line.strip():
                wrong.append(line.strip())
        if "FAILURES!!!" in line or line.startswith("INSTRUMENTATION_") or re.match(r"^\d+\) \w", line) or "Exception" in line and ("at " not in line):
            out.append(line.strip())
    seen, unique = set(), []
    for one in out + wrong:
        if one not in seen:
            seen.add(one)
            unique.append(one)
    return unique


def from_xml(directory):
    out = []
    for path in glob.glob(os.path.join(directory, "**", "*.xml"), recursive=True):
        try:
            tree = ET.parse(path)
        except ET.ParseError:
            continue
        r = tree.getroot()
        if r.tag in ("testsuite", "testsuites"):
            for case in r.iter("testcase"):
                for bad in list(case.findall("failure")) + list(case.findall("error")):
                    text = (bad.get("message") or "") + "\n" + "\n".join((bad.text or "").splitlines()[:12])
                    out.append(f"{case.get('classname')}.{case.get('name')}: {text.strip()}")
        elif r.tag == "issues":
            for issue in r.iter("issue"):
                if issue.get("severity") in ("Error", "Fatal"):
                    loc = issue.find("location")
                    where = f"{short(loc.get('file', ''))}:{loc.get('line', '')}" if loc is not None else ""
                    out.append(f"[{issue.get('id')}] {where} {issue.get('message')}")
    return out


args = sys.argv[1:]
raw = args[0] == "--raw"
if raw:
    args = args[1:]
title = args[0]
lines = []
for target in args[1:]:
    if raw and os.path.isfile(target):
        lines += [line.rstrip("\n") for line in open(target, errors="replace")]
    elif os.path.isdir(target):
        lines += from_xml(target)
    elif os.path.exists(target):
        lines += from_log(target)
emit(title, lines)
