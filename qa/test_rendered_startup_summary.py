"""Algorithm tests use synthetic numbers; they are NOT playback measurements."""
import unittest
from summarize_rendered_startup import summarize


class RenderedStartupSummaryTest(unittest.TestCase):
    def rows(self):
        return [dict(scenario=scenario, libass=libass, deferred=deferred, sample=i, frame_ms=value)
                for scenario in ('A-staged-7040ms', 'B-tail-and-media-24850ms')
                for libass in (False, True) for deferred in (False, True)
                for i, value in enumerate((0, 10, 20))]

    def test_missing_or_partial_experiments_do_not_pass(self):
        self.assertEqual('INCOMPLETE', summarize([])['status'])
        self.assertEqual('INCOMPLETE', summarize(self.rows()[:-1])['status'])

    def test_median_nearest_rank_p95_and_maximum(self):
        report = summarize(self.rows())
        self.assertEqual('MEASURED_EMULATOR_ONLY', report['status'])
        for group in report['groups']:
            self.assertEqual(10, group['median_ms'])
            self.assertEqual(20, group['p95_ms'])
            self.assertEqual(20, group['max_ms'])

    def test_duplicates_and_negative_timings_are_not_accepted(self):
        rows = self.rows()
        rows[0]['sample'] = rows[1]['sample']
        self.assertEqual('INCOMPLETE', summarize(rows)['status'])
        rows = self.rows()
        rows[0]['frame_ms'] = -1
        self.assertEqual('INCOMPLETE', summarize(rows)['status'])


if __name__ == '__main__':
    unittest.main()
