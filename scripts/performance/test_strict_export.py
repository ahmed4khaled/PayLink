"""Run with python -m unittest discover -s scripts/performance."""
import unittest

from strict_export import window


class Boundaries(unittest.TestCase):
    def test_commit_clock_excludes_drain_and_includes_prior_cohort(self):
        rows = [
            [0, "fill", 2, 0, 0, .1, 201, "SENT_TO_BILLER", "COMPLETED", .1, 125, .1, 125, .05],
            [1, "test", 2, 125, 125, 125.2, 201, "SENT_TO_BILLER", "COMPLETED", 125.1, 185, 125.1, 185, 125.05],
            [2, "test", 1, 184, 185, 185.5, 201, "UNKNOWN", "UNKNOWN", 185.2, None, None, None, 185.1],
            [3, "test", 0, 184.5, 184.5, 184.6, 503, None, "ABSENT", None, None, None, None, None],
        ]
        result = window(rows, 125, 60)
        self.assertEqual(dict(starts=2, accepted_http=1, funds_held=1, completed=1, cohort_completed=0,
                              cohort_accepted_http=1, cohort_admitted=1), result["counts"])
        self.assertEqual(33.333333, result["http_error_pct"])
        self.assertEqual(1, result["backlogged_at_end"])

    def test_no_observations_are_not_zero_percent_errors(self):
        self.assertIsNone(window([], 0, 60)["http_error_pct"])
