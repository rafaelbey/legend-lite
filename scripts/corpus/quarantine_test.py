"""Every quarantine and hang entry names a testable of the corpus (quarantine.stale_keys; the PR #87 review's finding
4), and the engine's feed of the corpus holds nothing only lite reads (run.engine_feed; PR #343's audit, must-fix 1).
The engine is not run: the testables are the corpus's own, as run.py lists them."""
import re
import tempfile
import unittest
from pathlib import Path

import quarantine
import run


class StaleKeysTest(unittest.TestCase):

    def test_every_entry_names_a_testable(self):
        names = run.testables()
        self.assertGreater(len(names), 5000, "the corpus's testables were not found: the check is not looking")
        self.assertEqual([], quarantine.stale_keys(names))

    def test_a_stale_entry_is_named(self):
        names = [n for n in run.testables() if n != "stress::MD7_UnrevisedPrintsEq"]
        self.assertEqual(["ENGINE_QUARANTINE: stress::MD7_UnrevisedPrintsEq (F50) names no testable of the corpus"],
                         quarantine.stale_keys(names))


class EngineFeedTest(unittest.TestCase):

    def test_the_feed_holds_no_ingest_and_leaves_each_service_only_lite_runs_out(self):
        files = run.corpus_files()
        ingests = re.findall(r"(?m)^Ingest ([\w:]+)", "".join(f.read_text(encoding="utf-8") for f in files))
        self.assertGreater(len(ingests), 0, "the corpus's ingests were not found: the check is not looking")
        with tempfile.TemporaryDirectory() as d:
            feed = run.engine_feed(files, Path(d))
            variants = sorted(f.name for f in feed if f.parent == Path(d).absolute())
            text = "".join(f.read_text(encoding="utf-8") for f in feed)
        self.assertEqual(["29-desk-sources.pure", "30-store.pure", "99-trader-services.pure"], variants)
        self.assertNotRegex(text, r"(?m)^###Lakehouse\s*$")
        self.assertNotRegex(text, r"(?m)^\s*include\s+Ingest\s")
        for name in quarantine.LITE_ONLY:
            self.assertNotRegex(text, rf"(?m)^Service {re.escape(name)}\s*$")
        # each ingest is a database of its own, by its name
        self.assertEqual([], sorted(set(ingests) - set(re.findall(r"(?m)^Database ([\w:]+)\s*$", text))))


if __name__ == "__main__":
    unittest.main()
