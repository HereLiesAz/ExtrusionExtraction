"""commonMain is compiled for Kotlin/JS (webApp) as well as the JVM: it must not use JVM-only APIs.

Run: python3 scripts/test_common_main_portable.py
"""
import pathlib
import re
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent / "shared/src/commonMain"
FORBIDDEN = [
    (re.compile(r"\bMath\."), "java.lang.Math (use kotlin.math)"),
    (re.compile(r"^\s*import\s+java\.", re.M), "java.* import"),
    (re.compile(r"\bSystem\."), "java.lang.System"),
    (re.compile(r"\bString\.format\("), "String.format"),
    (re.compile(r"\.toBigInteger\("), "java.math.BigInteger helpers"),
    (re.compile(r"\.(merge|computeIfAbsent|computeIfPresent|putIfAbsent)\("), "java.util.Map default methods (use get/set)"),
]


class CommonMainPortable(unittest.TestCase):
    def test_no_jvm_only_apis(self):
        offences = []
        for path in sorted(ROOT.rglob("*.kt")):
            text = path.read_text(encoding="utf-8")
            for pattern, label in FORBIDDEN:
                for match in pattern.finditer(text):
                    line = text.count("\n", 0, match.start()) + 1
                    offences.append(f"{path.relative_to(ROOT.parent.parent)}:{line}: {label}")
        self.assertEqual([], offences, "commonMain uses JVM-only APIs; Kotlin/JS cannot compile them")


if __name__ == "__main__":
    unittest.main()
