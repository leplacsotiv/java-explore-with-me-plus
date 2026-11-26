#!/usr/bin/env python3
"""Copy Practicum collections, changing only the statistics transport URL."""

import argparse
import json
from pathlib import Path


def replace_url(value):
    if isinstance(value, str):
        return value.replace("http://localhost:9090", "http://localhost:8080")
    if isinstance(value, list):
        return [replace_url(item) for item in value]
    if isinstance(value, dict):
        result = {key: replace_url(item) for key, item in value.items()}
        # Postman's structured URL contains a port separately from its raw string.
        if result.get("host") == ["localhost"] and result.get("port") == "9090":
            result["port"] = "8080"
        return result
    return value


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    args.destination.mkdir(parents=True, exist_ok=True)
    for name in ("ewm-main-service.json", "ewm-stat-service.json"):
        source = json.loads((args.source / name).read_text())
        result = replace_url(source)
        (args.destination / name).write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
        print(f"Prepared {name}: requests and setup scripts use Gateway :8080")


if __name__ == "__main__":
    main()
