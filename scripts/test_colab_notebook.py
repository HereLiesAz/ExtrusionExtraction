"""Validate notebook structure and compile every Python cell without allocating a runtime."""
import json
import urllib.parse
from pathlib import Path
import unittest
import os
import re
import tempfile
import sys


class ColabNotebookTest(unittest.TestCase):
    def test_notebook_code_compiles(self):
        path = Path(__file__).resolve().parents[1] / "notebooks/ExtrusionExtraction.ipynb"
        notebook = json.loads(path.read_text(encoding="utf-8"))
        self.assertEqual(notebook["nbformat"], 4)
        cells = notebook["cells"]
        self.assertEqual(len({cell["id"] for cell in cells}), len(cells))
        for cell in cells:
            if cell["cell_type"] == "code":
                self.assertEqual(cell["outputs"], [])
                self.assertIsNone(cell["execution_count"])
                compile("".join(cell["source"]), cell["id"], "exec")

    def test_cuda_overlay_must_match_packaged_cpu_version(self):
        """Execute the notebook preflight with version-independent dummy files; no GPU needed."""
        source = self._cell("ee-cell-3")
        start = source.index("if ONNX_DEVICE == 'cuda':")
        end = source.index("    # Colab may provide", start)
        check = compile(source[start:end], "cuda-preflight", "exec")
        with tempfile.TemporaryDirectory() as folder:
            worker = Path(folder)
            (worker / "lib").mkdir()
            (worker / "gpu").mkdir()
            (worker / "lib" / "onnxruntime-9.8.7.jar").touch()
            (worker / "gpu" / "onnxruntime_gpu-1.22.0.jar").touch()
            namespace = {"worker": worker, "ONNX_DEVICE": "cuda"}
            with self.assertRaisesRegex(AssertionError, "matching CUDA overlay"):
                exec(check, namespace)
            (worker / "gpu" / "onnxruntime_gpu-9.8.7.jar").touch()
            exec(check, namespace)
            (worker / "lib" / "onnxruntime-1.0.0.jar").touch()
            with self.assertRaisesRegex(AssertionError, "exactly one CPU"):
                exec(check, namespace)

    def test_paired_worker_lifecycle(self):
        path = Path(__file__).resolve().parents[1] / "notebooks/ExtrusionExtraction.ipynb"
        notebook = json.loads(path.read_text(encoding="utf-8"))
        helper = next(cell for cell in notebook["cells"] if cell["id"] == "ee-session-helpers")
        namespace = {}
        exec(compile("".join(helper["source"]), "session-helper", "exec"), namespace)
        with tempfile.TemporaryDirectory() as folder:
            directory = Path(folder)
            output = directory / "output"
            output.mkdir()
            code = "0123456789abcdef0123456789abcdef"
            command = [sys.executable, "-c", "from pathlib import Path; import sys; Path(sys.argv[1]).write_bytes(b'fixture'); sys.exit(3)", str(output / "reconstruction.eeresult")]
            self.assertEqual(namespace["run_paired_job"](directory, code, output, command), 3)
            self.assertEqual(json.loads((directory / "status.json").read_text())["state"], "PARTIAL")
            self.assertEqual((directory / "reconstruction.eeresult").read_bytes(), b"fixture")
            with self.assertRaises(FileExistsError):
                namespace["run_paired_job"](directory, code, output, command)
        with tempfile.TemporaryDirectory() as folder:
            directory = Path(folder)
            (directory / "cancel.txt").write_text("EECANCEL1:" + code)
            self.assertEqual(namespace["run_paired_job"](directory, code, directory, ["must-not-launch"]), 130)
            self.assertEqual(json.loads((directory / "status.json").read_text())["state"], "CANCELLED")

    def test_job_format_matches_kotlin_codec(self):
        """The notebook's pre-flight job check must follow ColabJob.kt (magic and per-image layout)."""
        root = Path(__file__).resolve().parents[1]
        kotlin = (root / "shared/src/commonMain/kotlin/com/hereliesaz/extrusionextraction/shared/ColabJob.kt").read_text(encoding="utf-8")
        magic = re.search(r"private const val JOB_MAGIC=(0x[0-9a-f]+)", kotlin).group(1)
        legacy = re.search(r"private const val LEGACY_JOB_MAGIC=(0x[0-9a-f]+)", kotlin).group(1)
        meta = re.search(r"private const val IMAGE_META_BYTES=(\d+)", kotlin).group(1)
        notebook = json.loads((root / "notebooks/ExtrusionExtraction.ipynb").read_text(encoding="utf-8"))
        source = "\n".join("".join(cell["source"]) for cell in notebook["cells"] if cell["cell_type"] == "code")
        self.assertIn(f"magic == {magic}", source)
        self.assertIn(f"magic != {legacy}", source)
        self.assertIn(f"count * ({meta} + 504 * 504 * 4)", source)
        self.assertNotIn("count * 504 * 504 * 4", source)

    # --- E4: trust root, manifest cross-check, format refusal, GitHub retry ---
    @staticmethod
    def _cell(cell_id):
        root = Path(__file__).resolve().parents[1]
        notebook = json.loads((root / "notebooks/ExtrusionExtraction.ipynb").read_text(encoding="utf-8"))
        return "".join(next(c for c in notebook["cells"] if c["id"] == cell_id)["source"])

    def _helpers(self):
        namespace = {}
        exec(compile(self._cell("ee-worker-helpers"), "worker-helpers", "exec"), namespace)
        return namespace

    def test_notebook_pin_is_well_formed_and_default_is_closed(self):
        source = self._cell("ee-cell-1")
        version = re.search(r"^PINNED_VERSION = '([^']*)'", source, re.M).group(1)
        digest = re.search(r"^PINNED_SHA256 = '([^']*)'", source, re.M).group(1)
        self.assertEqual(bool(version), bool(digest), "pin version and digest must be set together")
        if version:
            self.assertRegex(version, r"^v[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$")
            self.assertRegex(digest, r"^[0-9a-f]{64}$")
        # An unpinned latest worker is an explicit opt-in, never the default.
        self.assertRegex(source, r"(?m)^ALLOW_UNPINNED_LATEST = False\b")
        # Release gate: EE_REQUIRE_PINNED=1 fails while the notebook pins no worker.
        if os.environ.get("EE_REQUIRE_PINNED") == "1":
            self.assertTrue(version, "release notebook must pin a worker build")

    def test_worker_format_constant_matches_kotlin_and_packager(self):
        root = Path(__file__).resolve().parents[1]
        kotlin = (root / "shared/src/commonMain/kotlin/com/hereliesaz/extrusionextraction/shared/ColabJob.kt").read_text(encoding="utf-8")
        declared = re.search(r'^const val COLAB_JOB_FORMAT="([A-Z0-9]+)"$', kotlin, re.M).group(1)
        magic = int(re.search(r"private const val JOB_MAGIC=(0x[0-9a-f]+)", kotlin).group(1), 16)
        self.assertEqual(declared, magic.to_bytes(4, "big").decode("ascii"))
        self.assertIn(f"SUPPORTED_WORKER_FORMAT = '{declared}'", self._cell("ee-cell-1"))
        packager = (root / "scripts/package_colab_worker.sh").read_text(encoding="utf-8")
        self.assertIn("worker-format.txt", packager)
        self.assertIn("COLAB_JOB_FORMAT", packager)

    def test_pinned_digest_must_match_and_unpinned_needs_matching_manifest(self):
        h = self._helpers()
        good = "a" * 64
        asset = {"name": "ExtrusionExtraction-v1.2.3.4-colab-linux-x86_64.tar.gz", "digest": "sha256:" + good}
        self.assertEqual(h["expected_worker_digest"](asset, "v1.2.3.4", "v1.2.3.4", good)[0], good)
        # GitHub metadata that no longer equals the reviewed pin: the release was rebuilt or altered.
        with self.assertRaisesRegex(AssertionError, "pinned in this notebook"):
            h["expected_worker_digest"]({**asset, "digest": "sha256:" + "b" * 64}, "v1.2.3.4", "v1.2.3.4", good)
        manifest = f"{good}  {asset['name']}\n{'c' * 64}  other.deb\n"
        self.assertEqual(h["expected_worker_digest"](asset, "v9.9.9.9", "v1.2.3.4", good, manifest)[0], good)
        with self.assertRaisesRegex(AssertionError, "No checksum manifest"):
            h["expected_worker_digest"](asset, "v9.9.9.9", "v1.2.3.4", good)
        with self.assertRaisesRegex(AssertionError, "disagrees"):
            h["expected_worker_digest"](asset, "v9.9.9.9", "", "", f"{'d' * 64}  {asset['name']}\n")
        with self.assertRaisesRegex(AssertionError, "does not list"):
            h["expected_worker_digest"](asset, "v9.9.9.9", "", "", f"{good}  other.deb\n")
        with self.assertRaisesRegex(AssertionError, "lacks SHA-256"):
            h["expected_worker_digest"]({"name": asset["name"]}, "v1.2.3.4", "v1.2.3.4", good)

    def test_manifest_parser_is_strict(self):
        parse = self._helpers()["parse_sha256sums"]
        self.assertEqual(parse("a" * 64 + "  x.tar.gz\n"), {"x.tar.gz": "a" * 64})
        for bad in ["a" * 63 + "  x\n", "a" * 64 + " x/y\n", "A" * 64 + "  x\n", "a" * 64 + "  x\n" + "b" * 64 + "  x\n"]:
            with self.assertRaises(AssertionError):
                parse(bad)

    def test_worker_without_matching_format_marker_is_refused(self):
        h = self._helpers()
        with tempfile.TemporaryDirectory() as folder:
            worker = Path(folder)
            with self.assertRaisesRegex(AssertionError, "predates"):
                h["require_worker_format"](worker, "EEJ2")
            (worker / "worker-format.txt").write_text("EEJ1\n")
            with self.assertRaisesRegex(AssertionError, "EEJ1 is not supported"):
                h["require_worker_format"](worker, "EEJ2")
            (worker / "worker-format.txt").write_text("EEJ2\n")
            h["require_worker_format"](worker, "EEJ2")

    def test_choose_worker_exact_version_and_newest(self):
        h = self._helpers()
        pattern = re.compile(r"ExtrusionExtraction-(v[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+)-colab-linux-x86_64\.tar\.gz")
        def asset(v): return {"name": f"ExtrusionExtraction-{v}-colab-linux-x86_64.tar.gz"}
        releases = [{"draft": False, "assets": [asset("v0.4.0.9"), asset("v0.4.0.10")]}, {"draft": True, "assets": [asset("v0.4.0.99")]}]
        self.assertEqual(h["choose_worker"](releases, pattern, "")[0], (0, 4, 0, 10))
        self.assertEqual(h["choose_worker"](releases, pattern, "v0.4.0.9")[0], (0, 4, 0, 9))
        with self.assertRaises(AssertionError):
            h["choose_worker"](releases, pattern, "v0.4.0.99")  # drafts are never used

    def _http_error(self, code, headers=None):
        import io, email.message, urllib.error
        message = email.message.Message()
        for key, value in (headers or {}).items():
            message[key] = value
        return urllib.error.HTTPError("https://api.github.com/x", code, "err", message, io.BytesIO(b""))

    def test_github_open_retries_with_backoff_then_succeeds(self):
        import urllib.request
        h = self._helpers()
        outcomes = [self._http_error(502), self._http_error(429, {"Retry-After": "7"}), "ok"]
        calls, waits = [], []
        original = urllib.request.urlopen
        def fake(request, timeout=None):
            calls.append(request.full_url)
            outcome = outcomes.pop(0)
            if isinstance(outcome, Exception):
                raise outcome
            return outcome
        urllib.request.urlopen = fake
        try:
            self.assertEqual(h["github_open"]("https://api.github.com/x", sleep=waits.append), "ok")
        finally:
            urllib.request.urlopen = original
        self.assertEqual(len(calls), 3)
        self.assertEqual(waits, [2, 7])

    def test_github_open_reports_rate_limit_reset_without_hammering(self):
        import urllib.request
        h = self._helpers()
        calls = []
        original = urllib.request.urlopen
        def fake(request, timeout=None):
            calls.append(1)
            raise self._http_error(403, {"X-RateLimit-Remaining": "0", "X-RateLimit-Reset": "1767225600"})
        urllib.request.urlopen = fake
        try:
            with self.assertRaisesRegex(RuntimeError, "rate limit reached.*resets at 00:00:00 UTC"):
                h["github_open"]("https://api.github.com/x", sleep=lambda s: self.fail("must not wait"))
        finally:
            urllib.request.urlopen = original
        self.assertEqual(len(calls), 1)

    def test_github_open_gives_up_after_bounded_attempts(self):
        import urllib.request, urllib.error
        h = self._helpers()
        calls, waits = [], []
        original = urllib.request.urlopen
        def fake(request, timeout=None):
            calls.append(1)
            raise urllib.error.URLError("down")
        urllib.request.urlopen = fake
        try:
            with self.assertRaisesRegex(RuntimeError, "after 4 attempts"):
                h["github_open"]("https://api.github.com/x", sleep=waits.append)
        finally:
            urllib.request.urlopen = original
        self.assertEqual((len(calls), waits), (4, [2, 4, 8]))

    def test_unretryable_status_fails_immediately(self):
        import urllib.request
        h = self._helpers()
        calls = []
        original = urllib.request.urlopen
        def fake(request, timeout=None):
            calls.append(1)
            raise self._http_error(404)
        urllib.request.urlopen = fake
        try:
            with self.assertRaisesRegex(RuntimeError, "HTTP 404"):
                h["github_open"]("https://api.github.com/x", sleep=lambda s: self.fail("no wait"))
        finally:
            urllib.request.urlopen = original
        self.assertEqual(len(calls), 1)

    def test_notebook_uses_pinned_digest_not_only_api_metadata(self):
        source = self._cell("ee-cell-1")
        self.assertIn("require_worker_format(worker, SUPPORTED_WORKER_FORMAT)", source)
        self.assertIn("sha.hexdigest() == expected_sha256", source)
        self.assertNotIn("'digest') or ''", source)

    def _run_download_cell(self, *, pin, allow_unpinned, manifest_digest=None, format_text="EEJ2\n", tamper=False):
        """Execute ee-cell-1 against a fake GitHub serving one release; returns the namespace."""
        import hashlib, io, tarfile, urllib.request
        with tempfile.TemporaryDirectory() as folder:
            staging = Path(folder) / "worker"
            staging.mkdir()
            (staging / "source-revision.txt").write_text("abc123\n")
            if format_text is not None:
                (staging / "worker-format.txt").write_text(format_text)
            import gzip
            def fixed(info):
                info.mtime = 0
                return info
            buffer = io.BytesIO()  # deterministic bytes, so the same fixture always has the same digest
            with gzip.GzipFile(fileobj=buffer, mode="wb", mtime=0) as zipped, tarfile.open(fileobj=zipped, mode="w") as package:
                package.add(staging, arcname="worker", filter=fixed)
            data = buffer.getvalue()
            digest = hashlib.sha256(data).hexdigest()
            name = "ExtrusionExtraction-v1.2.3.4-colab-linux-x86_64.tar.gz"
            base = "https://github.com/HereLiesAz/ExtrusionExtraction/releases/download/v1/"
            manifest = f"{manifest_digest or digest}  {name}\n".encode()
            served = data if not tamper else data[:-1] + bytes([data[-1] ^ 1])
            releases = [{"draft": False, "assets": [
                {"name": name, "size": len(data), "digest": "sha256:" + digest, "browser_download_url": base + name},
                {"name": "SHA256SUMS-1.2.3.4.txt", "size": len(manifest), "digest": "sha256:" + hashlib.sha256(manifest).hexdigest(),
                 "browser_download_url": base + "SHA256SUMS-1.2.3.4.txt"}]}]
            bodies = {base + name: served, base + "SHA256SUMS-1.2.3.4.txt": manifest}
            def fake(request, timeout=None):
                url = request.full_url
                if "page=1" in url:
                    return io.BytesIO(json.dumps(releases).encode())
                if urllib.parse.urlsplit(url).hostname == "api.github.com":
                    return io.BytesIO(b"[]")
                return io.BytesIO(bodies[url])
            source = self._cell("ee-cell-1")
            source = source.replace("PINNED_VERSION = ''", f"PINNED_VERSION = '{'v1.2.3.4' if pin else ''}'")
            source = source.replace("PINNED_SHA256 = ''", f"PINNED_SHA256 = '{pin or ''}'")
            source = source.replace("ALLOW_UNPINNED_LATEST = False", f"ALLOW_UNPINNED_LATEST = {allow_unpinned}")
            namespace = {}
            exec(compile(self._cell("ee-worker-helpers"), "helpers", "exec"), namespace)
            original = urllib.request.urlopen
            urllib.request.urlopen = fake
            try:
                exec(compile(source, "ee-cell-1", "exec"), namespace)
            finally:
                urllib.request.urlopen = original
            return namespace, digest

    def test_download_cell_pinned_accepts_only_the_pinned_archive(self):
        import hashlib
        # Discover the fixture's digest first with an unpinned run, then pin it.
        _, digest = self._run_download_cell(pin=None, allow_unpinned=True)
        namespace, _ = self._run_download_cell(pin=digest, allow_unpinned=False)
        self.assertTrue((namespace["worker"] / "worker-format.txt").is_file())
        with self.assertRaisesRegex(AssertionError, "pinned in this notebook"):
            self._run_download_cell(pin="e" * 64, allow_unpinned=False)

    def test_download_cell_refuses_tampered_archive_even_when_api_digest_matches_pin(self):
        _, digest = self._run_download_cell(pin=None, allow_unpinned=True)
        with self.assertRaisesRegex(AssertionError, "integrity"):
            self._run_download_cell(pin=digest, allow_unpinned=False, tamper=True)

    def test_download_cell_default_runs_nothing_without_a_pin(self):
        with self.assertRaisesRegex(AssertionError, "pins no worker"):
            self._run_download_cell(pin=None, allow_unpinned=False)

    def test_download_cell_unpinned_requires_manifest_agreement(self):
        with self.assertRaisesRegex(AssertionError, "disagrees"):
            self._run_download_cell(pin=None, allow_unpinned=True, manifest_digest="f" * 64)

    def test_download_cell_refuses_worker_with_old_or_missing_format(self):
        with self.assertRaisesRegex(AssertionError, "predates"):
            self._run_download_cell(pin=None, allow_unpinned=True, format_text=None)
        with self.assertRaisesRegex(AssertionError, "EEJ1 is not supported"):
            self._run_download_cell(pin=None, allow_unpinned=True, format_text="EEJ1\n")


if __name__ == "__main__":
    unittest.main()
