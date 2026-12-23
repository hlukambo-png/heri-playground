import unittest

import numpy as np
import pandas as pd

from inspection import FEATURES, TARGET, generate_data, metrics, run_experiment, select_threshold, split_data


class InspectionTests(unittest.TestCase):
    def test_generation_reproducible(self):
        first = generate_data(1000, seed=42)
        pd.testing.assert_frame_equal(first, generate_data(1000, seed=42))
        self.assertEqual(len(first), 1000)
        self.assertTrue(first["part_id"].is_unique)
        self.assertTrue(np.isfinite(first[FEATURES].to_numpy()).all())
        self.assertTrue(0.03 < first[TARGET].mean() < 0.35)

    def test_minimum_samples(self):
        with self.assertRaises(ValueError):
            generate_data(199)

    def test_splits_disjoint_and_stratified(self):
        data = generate_data()
        train, validation, test = split_data(data)
        self.assertEqual((len(train), len(validation), len(test)), (1800, 600, 600))
        ids = [set(frame["part_id"]) for frame in (train, validation, test)]
        self.assertFalse(ids[0] & ids[1])
        self.assertFalse(ids[0] & ids[2])
        self.assertFalse(ids[1] & ids[2])
        self.assertEqual(set.union(*ids), set(data["part_id"]))
        for frame in (train, validation, test):
            self.assertAlmostEqual(frame[TARGET].mean(), data[TARGET].mean(), delta=0.01)

    def test_confusion_matrix_and_zero_positive_predictions(self):
        actual = np.array([0, 0, 1, 1])
        outcome = metrics(actual, np.array([0, 0, 0, 1]))
        self.assertEqual(outcome["confusion_matrix"], [[2, 0], [1, 1]])
        self.assertEqual(outcome["precision"], 1)
        self.assertEqual(outcome["recall"], 0.5)
        self.assertAlmostEqual(outcome["f1"], 2 / 3)
        self.assertEqual(metrics(actual, np.zeros(4))["precision"], 0)

    def test_validation_threshold(self):
        actual = np.array([0, 0, 1, 1])
        scores = np.array([0.10, 0.25, 0.80, 0.90])
        threshold = select_threshold(actual, scores)
        np.testing.assert_array_equal(scores >= threshold, actual.astype(bool))

    def test_integration_pipeline(self):
        report, predictions = run_experiment()
        self.assertEqual(len(predictions), 600)
        self.assertTrue(predictions["part_id"].is_unique)
        self.assertEqual(report["majority_baseline"]["recall"], 0.0)
        model = report["logistic_validation_threshold"]
        self.assertGreater(model["f1"], 0.0)
        self.assertEqual(sum(map(sum, model["confusion_matrix"])), 600)
        self.assertTrue(predictions["defect_score"].between(0, 1).all())
        repeated_report, repeated_predictions = run_experiment()
        self.assertEqual(report, repeated_report)
        pd.testing.assert_frame_equal(predictions, repeated_predictions)


if __name__ == "__main__":
    unittest.main()
