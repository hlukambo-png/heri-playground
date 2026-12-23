"""Reproducible, synthetic industrial inspection classification experiment."""

import argparse
import csv
import json
from pathlib import Path

import numpy as np
import pandas as pd
from sklearn.dummy import DummyClassifier
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import (
    accuracy_score,
    confusion_matrix,
    f1_score,
    precision_score,
    recall_score,
)
from sklearn.model_selection import train_test_split
from sklearn.pipeline import make_pipeline
from sklearn.preprocessing import StandardScaler

FEATURES = [
    "temperature_deviation_c",
    "pressure_deviation_kpa",
    "vibration_mm_s",
    "line_speed_units_min",
    "humidity_pct",
    "tool_runtime_hours",
]
TARGET = "defective"


def generate_data(samples=3000, seed=42):
    """Simulate each part's process readings and a noisy inspection outcome."""
    if samples < 200:
        raise ValueError("At least 200 observations are required for a useful split.")
    rng = np.random.default_rng(seed)
    temperature = np.abs(rng.normal(0, 2.4, samples))
    pressure = np.abs(rng.normal(0, 6, samples))
    vibration = rng.lognormal(-0.3, 0.55, samples)
    speed = rng.normal(100, 6, samples)
    humidity = np.clip(rng.normal(55, 8, samples), 10, 95)
    runtime = rng.uniform(0, 60, samples)
    # Hypothetical associations, not calibrated against a real process.
    log_odds = (
        -4.7
        + 0.32 * temperature
        + 0.10 * pressure
        + 0.95 * vibration
        + 0.035 * (speed - 100)
        + 0.018 * (humidity - 55)
        + 0.025 * runtime
        + rng.normal(0, 0.45, samples)
    )
    probability = 1 / (1 + np.exp(-log_odds))
    return pd.DataFrame(
        {
            "part_id": np.arange(1, samples + 1),
            **dict(zip(FEATURES, [temperature, pressure, vibration, speed, humidity, runtime])),
            TARGET: rng.binomial(1, probability),
        }
    )


def split_data(data, seed=42):
    """Keep a stratified 20% final holdout; split the remaining 80% into 60/20."""
    development, test = train_test_split(
        data, test_size=0.20, stratify=data[TARGET], random_state=seed
    )
    train, validation = train_test_split(
        development, test_size=0.25, stratify=development[TARGET], random_state=seed
    )
    return train, validation, test


def metrics(actual, predicted):
    """Calculate binary metrics with defect as the positive class (1)."""
    tn, fp, fn, tp = confusion_matrix(actual, predicted, labels=[0, 1]).ravel()
    return {
        "accuracy": float(accuracy_score(actual, predicted)),
        "precision": float(precision_score(actual, predicted, zero_division=0)),
        "recall": float(recall_score(actual, predicted, zero_division=0)),
        "f1": float(f1_score(actual, predicted, zero_division=0)),
        "confusion_matrix": [[int(tn), int(fp)], [int(fn), int(tp)]],
    }


def select_threshold(actual, probabilities):
    """Select F1-maximizing threshold using validation labels only.

    Resolve F1 ties in favor of recall, then the lower threshold.
    """
    options = []
    for threshold in np.linspace(0.05, 0.95, 19):
        result = metrics(actual, probabilities >= threshold)
        options.append((result["f1"], result["recall"], -threshold, threshold))
    return float(max(options)[-1])


def run_experiment(samples=3000, seed=42):
    data = generate_data(samples, seed)
    train, validation, test = split_data(data, seed)
    X_train, y_train = train[FEATURES], train[TARGET]
    X_val, y_val = validation[FEATURES], validation[TARGET]
    X_test, y_test = test[FEATURES], test[TARGET]

    baseline = DummyClassifier(strategy="most_frequent").fit(X_train, y_train)
    model = make_pipeline(
        StandardScaler(), LogisticRegression(class_weight="balanced", max_iter=1000)
    )
    model.fit(X_train, y_train)
    threshold = select_threshold(y_val, model.predict_proba(X_val)[:, 1])
    scores = model.predict_proba(X_test)[:, 1]
    predictions = (scores >= threshold).astype(int)
    default = (scores >= 0.5).astype(int)

    report = {
        "seed": seed,
        "samples": len(data),
        "split_sizes": {"train": len(train), "validation": len(validation), "test": len(test)},
        "defect_prevalence": {name: float(frame[TARGET].mean()) for name, frame in [
            ("train", train), ("validation", validation), ("test", test)]},
        "threshold_selected_on_validation": threshold,
        "majority_baseline": metrics(y_test, baseline.predict(X_test)),
        "logistic_default_threshold": metrics(y_test, default),
        "logistic_validation_threshold": metrics(y_test, predictions),
    }
    rows = pd.DataFrame({
        "part_id": test["part_id"],
        "actual_defect": y_test,
        "predicted_defect": predictions,
        # Balanced class weighting means these scores are not calibrated probabilities.
        "defect_score": scores,
    }).sort_values("part_id")
    return report, rows


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--samples", type=int, default=3000)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--output", type=Path, default=Path("artifacts"))
    args = parser.parse_args()
    try:
        report, predictions = run_experiment(args.samples, args.seed)
    except ValueError as exc:
        parser.error(str(exc))
    args.output.mkdir(parents=True, exist_ok=True)
    (args.output / "metrics.json").write_text(json.dumps(report, indent=2) + "\n")
    predictions.to_csv(args.output / "holdout_predictions.csv", index=False, quoting=csv.QUOTE_MINIMAL)
    print(json.dumps(report, indent=2))
    print(f"Saved metrics and holdout predictions in {args.output}")


if __name__ == "__main__":
    main()
