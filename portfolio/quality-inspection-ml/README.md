# Quality Inspection ML

A Python machine-learning experiment that flags simulated manufactured parts for quality inspection. It demonstrates why an apparently accurate classifier may still be useless at detecting rare defects.

This is a learning portfolio project, **not an industrial inspection product**. All process readings and labels are synthetic. No employer data or operational settings are included.

## Quick start

Requires Python 3.11 or later (verified with Python 3.12.16).

```bash
python -m venv .venv
# Linux / macOS:
source .venv/bin/activate
# Windows PowerShell instead:
# .\.venv\Scripts\Activate.ps1

python -m pip install -r requirements.txt
python inspection.py
python -m unittest discover -s tests -v
```

The default experiment generates 3,000 synthetic parts using seed 42. Each run writes:

- `artifacts/metrics.json` — split sizes, class prevalence, threshold, and model metrics;
- `artifacts/holdout_predictions.csv` — test part IDs, actual labels, predicted labels, and model scores.

To explore a different dataset without overwriting the default report:

```bash
python inspection.py --samples 5000 --seed 123 --output artifacts/seed123
```

## Data and method

Each generated row represents one simulated part. The six process features combine hypothetical engineering intuition with randomly generated noise. The label is drawn from a Bernoulli distribution whose probability depends on the features and unobserved variation. Higher deviations from target settings and longer runtime tend to increase this simulated probability. These relationships are assumptions rather than empirically measured effects.

| Feature | Meaning |
| --- | --- |
| `temperature_deviation_c` | Absolute temperature deviation (°C) |
| `pressure_deviation_kpa` | Absolute pressure deviation (kPa) |
| `vibration_mm_s` | Simulated vibration velocity (mm/s) |
| `line_speed_units_min` | Simulated production line speed (units/min) |
| `humidity_pct` | Relative humidity (%) |
| `tool_runtime_hours` | Runtime since simulated tool service (hours) |
| `defective` | Simulated inspection label (1 = defect, 0 = acceptable) |

`part_id` is an identifier, not a model feature.

### Experiment design

1. Stratify the data into training (60%), validation (20%), and test (20%) sets. This keeps the defect proportions approximately consistent and ensures each part appears in one set only.
2. Train a majority-class dummy classifier and a class-balanced logistic-regression pipeline. The pipeline fits its scaler on the training set only.
3. Evaluate thresholds from 0.05 to 0.95 on the **validation** set, maximizing F1 and preferring higher recall in a tie.
4. Evaluate the majority baseline, logistic model at 0.50 and the preselected validation threshold on the held-out test set. The holdout never guides threshold selection or model fitting.

## Verified example results

Default experiment: Python 3.12.16, NumPy 2.3.5, pandas 2.2.3 and scikit-learn 1.8.0; seed 42; 600 test parts, of which 89 represented defects (14.83%).

| Model | Accuracy | Precision | Recall | F1 | Defects caught / 89 |
| --- | ---: | ---: | ---: | ---: | ---: |
| Majority baseline | 85.17% | 0.00% | 0.00% | 0.00% | 0 |
| Logistic, threshold 0.50 | 68.67% | 28.00% | 70.79% | 40.13% | 63 |
| Logistic, validation-selected threshold 0.60 | 77.67% | 32.56% | 47.19% | 38.53% | 42 |

Rows are true labels and columns are predicted labels; class 1 is a defect. For the baseline, the confusion matrix is `[[511, 0], [89, 0]]`. At threshold 0.50, it is `[[349, 162], [26, 63]]`; at threshold 0.60, it is `[[424, 87], [47, 42]]`.

**Interpretation:** the baseline's 85% accuracy hides the fact that it identifies zero defects. Lowering the decision threshold catches more defects but sends more acceptable parts for review. The threshold selected on validation trades some recall for precision and achieves a lower held-out F1 than the default threshold. This is an instructive result: tuning on a finite validation sample does not guarantee a better outcome on a separate test sample. The holdout is not a second tuning set.

## What the metrics measure

- Accuracy: fraction of all decisions that are correct.
- Precision: of predicted defective parts, fraction that are actually defective.
- Recall: of actual defective parts, fraction detected.
- F1: harmonic mean of precision and recall.

For a quality team, a false negative (a defective part missed) and a false positive (an acceptable part flagged) have different costs. F1 alone does not incorporate those business-specific costs.

## Limitations and next steps

- The synthetic labels are partly generated from known features. Results cannot predict performance on any actual factory line.
- A random split of individual rows is appropriate for this independent synthetic example. Real observations may share batches, equipment, dates, operators or maintenance cycles; a grouped or chronological holdout may be needed to avoid leakage.
- Class balancing changes model score behavior; the scores are not necessarily calibrated defect probabilities.
- A production-quality decision system would require reliable measurements, real labeled outcomes, an independently established review-cost policy, uncertainty estimates, drift monitoring and human review.
- Additional experiments could compare a nonlinear model, report confidence intervals across seeds, and evaluate performance on independent simulated batches.

## Repository layout

- `inspection.py` — data generation, splitting, modeling, validation and a CLI.
- `tests/test_inspection.py` — six unit and integration tests.
- `requirements.txt` — dependencies pinned to the versions verified in the example.
- `.gitignore` — excludes virtual environments, caches and generated outputs.

## Learning walkthrough

Trace `run_experiment` and explain what each data partition does. Then reproduce the experiment locally, inspect the CSV, and calculate one precision and recall value manually from its confusion matrix. For a small independent extension, compare threshold ranges or introduce a new synthetic sensor, write a test for it, and explain why your choice helped or hurt on validation.

This initial project was scaffolded with AI assistance for learning and experimentation. The portfolio owner should reproduce the results, review the implementation and make and document their own improvements before presenting it as independently developed work.
