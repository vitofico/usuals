"""Interpret local synthetic load samples, keeping admission separate from service time."""


def catchup_summary(samples):
    accepted = sorted(ms for status, ms in samples if status == 200)
    return {
        "catchupRequests": len(samples),
        "catchupAccepted": len(accepted),
        "catchupShed": sum(status == 503 for status, _ in samples),
        "catchupAcceptedP95Ms": round(accepted[(95 * len(accepted) - 1) // 100], 1) if accepted else None,
    }
