"""Totals JUnit XML test results and Android lint findings.

  python test_report.py app/build/test-results/testDebugUnitTest app/build/reports/lint-results-debug.xml

Each argument is a directory of JUnit XML files (TEST-*.xml) or a lint XML report (<issues>). Prints totals, every
failing test, and lint counts by severity and by issue id. Exits 1 if a test failed or lint reported an error.
"""
import collections
import glob
import os
import sys
import xml.etree.ElementTree as ET


def junit(directory):
    total = failed = skipped = 0
    failures = []
    for path in sorted(glob.glob(os.path.join(directory, "*.xml"))):
        root = ET.parse(path).getroot()
        suites = [root] if root.tag == "testsuite" else root.findall("testsuite")
        for suite in suites:
            total += int(suite.get("tests", 0))
            skipped += int(suite.get("skipped", 0))
            for case in suite.findall("testcase"):
                bad = case.find("failure") if case.find("failure") is not None else case.find("error")
                if bad is not None:
                    failed += 1
                    msg = (bad.get("message") or "").strip().splitlines()
                    failures.append(f"{case.get('classname')}.{case.get('name')}: {msg[0] if msg else ''}")
    return total, failed, skipped, failures


def lint(path):
    root = ET.parse(path).getroot()
    by_severity = collections.Counter()
    by_id = collections.Counter()
    errors = []
    for issue in root.findall("issue"):
        sev = issue.get("severity", "?")
        by_severity[sev] += 1
        by_id[(sev, issue.get("id", "?"))] += 1
        if sev in ("Error", "Fatal"):
            loc = issue.find("location")
            where = f"{loc.get('file')}:{loc.get('line')}" if loc is not None else ""
            errors.append(f"{issue.get('id')} {where} {issue.get('message')}")
    return by_severity, by_id, errors


def main(args):
    if not args or args[0] in ("-h", "--help"):
        print(__doc__)
        return 0
    bad = False
    for arg in args:
        if os.path.isdir(arg):
            total, failed, skipped, failures = junit(arg)
            print(f"tests: {total}, failed: {failed}, skipped: {skipped}  ({arg})")
            for f in failures:
                print(f"  FAIL {f}")
            bad |= failed > 0
        elif os.path.isfile(arg):
            by_severity, by_id, errors = lint(arg)
            summary = ", ".join(f"{k}: {v}" for k, v in sorted(by_severity.items())) or "no issues"
            print(f"lint: {summary}  ({arg})")
            for (sev, issue_id), n in by_id.most_common():
                print(f"  {sev:<11} {issue_id:<32} {n}")
            for e in errors:
                print(f"  ERROR {e}")
            bad |= bool(errors)
        else:
            print(f"not found: {arg}")
            bad = True
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
