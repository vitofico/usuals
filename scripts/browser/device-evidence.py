"""Retain only known stage markers and numeric measurements from disposable QA."""
import argparse
import json
from pathlib import Path
import re

PROFILE_SIZES = {"100", "1000", "5000"}
STAGES = {"provision", "preview", "cross-client", "cross-client-pass"}
STAGES.update(task + suffix for task in ("profile", "footer", "light", "dark") for suffix in ("", "-pass", "-fail"))
FIELDS = set("""
purchases activeRows warmupEdits measuredEdits commitP50Ms commitP95Ms observerP50Ms observerP95Ms
roomQueries purchaseQueries walBeforeBytes walAfterBytes walPeakBytes sampledJavaHeapPeakBytes
sampledNativeHeapPeakBytes afterCommitP95Ms reduceAndEnqueueP95Ms materializeP95Ms encodeP95Ms projectionWriteP95Ms
""".split())


def lines(path):
    if path.is_symlink():
        raise ValueError("Unexpected device evidence link")
    return path.read_text().splitlines() if path.is_file() else []


def summary(root, require_profile=False):
    stages = lines(root / "device-stages.txt")
    if len(stages) > 24 or not set(stages) <= STAGES:
        raise ValueError("Unknown device stage")
    timings = []
    for line in lines(root / "timings.log"):
        fields = {}
        for pair in line.split():
            key, _, value = pair.partition("=")
            if (key in fields or key not in FIELDS | {"synthetic", "snapshotVerified"}
                    or not re.fullmatch(r"true|[0-9]{1,20}(?:[.][0-9]{1,16})?(?:E[+-]?[0-9]{1,2})?", value)):
                raise ValueError("Invalid synthetic measurement")
            fields[key] = value
        if fields.pop("synthetic", None) != "true" or fields.pop("snapshotVerified", None) != "true":
            raise ValueError("Missing synthetic marker")
        if not {"purchases", "commitP95Ms", "observerP95Ms"} <= fields.keys() or "true" in fields.values():
            raise ValueError("Incomplete synthetic measurement")
        timings.append(fields)
    sizes = {sample["purchases"] for sample in timings}
    if len(sizes) != len(timings) or not sizes <= PROFILE_SIZES:
        raise ValueError("Duplicate or unexpected profile size")
    if (require_profile or "profile-pass" in stages) and sizes != PROFILE_SIZES:
        raise ValueError("Missing profile size")
    return {"stages": stages, "timings": timings}


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("root", type=Path)
    parser.add_argument("--require-profile", action="store_true")
    args = parser.parse_args()
    print(json.dumps(summary(args.root, args.require_profile)))
