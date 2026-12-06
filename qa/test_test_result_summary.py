"""Failure-report integrity; no failure may become a passing or missing result."""
import tempfile
import unittest
from pathlib import Path
from summarize_test_results import bounded_trace, collect


class TestResultSummaryTest(unittest.TestCase):
    def test_missing_results_are_not_success(self):
        with tempfile.TemporaryDirectory() as path:
            report = collect(path)
            self.assertFalse(report['results_present'])
            self.assertEqual(0, report['counts']['tests'])

    def test_long_failure_retains_the_actual_causal_tail(self):
        trace = 'java.lang.AssertionError: SDK fetch failed\n' + 'runner wrapper\n' * 2000 + 'Caused by: java.io.IOException: HTTP 429'
        result = bounded_trace(trace)
        self.assertLessEqual(len(result), 12000)
        self.assertTrue(result.startswith('java.lang.AssertionError'))
        self.assertTrue(result.endswith('Caused by: java.io.IOException: HTTP 429'))

    def test_all_errors_and_failures_remain_counted(self):
        with tempfile.TemporaryDirectory() as path:
            Path(path, 'TEST-result.xml').write_text('<testsuite name="suite" tests="2" failures="1" errors="1" skipped="0">'
                '<testcase name="failure"><failure type="AssertionError">assertion</failure></testcase>'
                '<testcase name="error"><error type="IOException">root cause</error></testcase>'
                '<system-out>MKV extractor fixture: baselineSamplesMs=17000; NOT first-frame timing</system-out></testsuite>')
            report = collect(path)
            self.assertTrue(report['results_present'])
            self.assertEqual(2, len(report['failures']))
            self.assertEqual(1, report['counts']['failures'])
            self.assertEqual(1, report['counts']['errors'])
            self.assertEqual(['MKV extractor fixture: baselineSamplesMs=17000; NOT first-frame timing'], report['verification_observations'])


if __name__ == '__main__':
    unittest.main()
