"""Check that a hosted perf job actually ran its whole selection."""
import argparse
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]


def scenes():
    source = (ROOT / "mod/src/gametest/java/dev/strategos/gametest/suites/PerfTests.java").read_text(encoding="utf-8")
    methods = re.findall(r"@StrategosTest\([^)]*\)\s+public static void (\w+)\(", source)
    if not methods or len(methods) != source.count("@StrategosTest("):
        raise AssertionError("unrecognized PerfTests declaration")
    # StrategosGameTests.name starts a word at each capital and each run of digits.
    return [re.sub(r"(?<=[^_])(?=[A-Z])|(?<=[^_0-9])(?=[0-9])", "_", m).lower() for m in methods]


def verify_report(xml, expected):
    cases = list(xml.iter("testcase"))
    if not cases or any(c.get("classname") != "perftests" for c in cases):
        raise ValueError("missing or unexpected perf suite")
    if any(node.tag in {"failure", "error", "skipped"} for node in xml.iter()):
        raise ValueError("failed or skipped perf scene")
    actual = sorted(c.get("name", "") for c in cases)
    if actual != sorted(expected):
        raise ValueError(f"expected {sorted(expected)}, got {actual}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--filter", required=True)
    parser.add_argument("--tasks", required=True)
    args = parser.parse_args()
    expected = [name for name in scenes() if re.match(args.filter, name)]
    batch = "perf-long" if ":mod:runGameTestPerfLong" in args.tasks.split() else "perf"
    build = ROOT / "mod/build"
    xml = build / f"test-results/gametest-{batch}/TEST-gametest-{batch}.xml"
    verify_report(ET.parse(xml).getroot(), expected)
    if "prewarm_512_generated" in expected:
        data = json.loads((build / "reports/perf/prewarm_512_generated.json").read_text(encoding="utf-8"))
        if data["test"] != "prewarm_512_generated" or not (0 <= data["prewarm_ms"] <= 30_000
                                                          and 0 <= data["nav_bytes"] <= 32 << 20):
            raise ValueError("invalid prewarm evidence")
    print(f"Verified {len(expected)} hosted {batch} scenes")


if __name__ == "__main__":
    main()
