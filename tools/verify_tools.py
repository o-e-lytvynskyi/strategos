"""Run both unittest trees and require a function call in every Python utility."""

import inspect
from pathlib import Path
import sys
import tarfile
import tempfile
import unittest


class ToolResult(unittest.TextTestResult):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.test_files = set()

    def startTest(self, test):
        super().startTest(test)
        self.test_files.add(Path(inspect.getfile(type(test))).resolve())


def main():
    if not hasattr(tarfile, "data_filter"):
        print("verifyTools requires Python with tarfile.data_filter (Python 3.12 or a security backport).",
              file=sys.stderr)
        return 1
    # macOS TMPDIR goes through /var, a symlink rejected by the formatter cache.
    tempfile.tempdir = str(Path(tempfile.gettempdir()).resolve())
    root = Path(__file__).resolve().parent
    tests = root / "tests"
    pattern = "test_*.py"
    test_files = set()
    for directory in (root, tests):
        files = set(directory.glob(pattern))
        if not files:
            print(f"No test files in {directory.name}", file=sys.stderr)
            return 1
        test_files.update(files)
    uncalled = {str(path) for path in set(root.rglob("*.py")) - test_files if path.name != "__init__.py"}
    uncalled.discard(str(Path(__file__).resolve()))

    # Discovery only descends into packages. Keep the two import roots independent.
    suite = unittest.TestLoader().discover(str(root), pattern)
    if not (tests / "__init__.py").exists():
        suite.addTests(unittest.TestLoader().discover(str(tests), pattern))
    expected = suite.countTestCases()

    def record_call(frame, event, arg):
        if event != "call":
            return
        code = frame.f_code
        if code.co_filename not in uncalled or not code.co_flags & inspect.CO_OPTIMIZED:
            return
        if code.co_name.startswith("<"):
            return
        # A lazy import can execute class bodies and module-level initializers.
        parent = frame.f_back
        while parent:
            if parent.f_code.co_name == "<module>" and parent.f_code.co_filename == code.co_filename:
                return
            parent = parent.f_back
        uncalled.remove(code.co_filename)

    previous = sys.getprofile()
    sys.setprofile(record_call)
    try:
        result = unittest.TextTestRunner(resultclass=ToolResult).run(suite)
    finally:
        sys.setprofile(previous)

    missing = test_files - result.test_files
    for path in sorted(missing):
        print(f"No test ran from {path.relative_to(root)}", file=sys.stderr)
    for path in sorted(uncalled):
        print(f"No function called in {Path(path).relative_to(root)}", file=sys.stderr)
    if not expected or result.testsRun != expected or result.skipped:
        print(f"Expected {expected} tests, ran {result.testsRun}, skipped {len(result.skipped)}", file=sys.stderr)
        return 1
    return int(bool(missing or uncalled) or not result.wasSuccessful())


if __name__ == "__main__":
    sys.exit(main())
