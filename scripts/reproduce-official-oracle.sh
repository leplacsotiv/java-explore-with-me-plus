#!/bin/sh
# Execute the pinned tester's original calculator; do not modify or replace its classes.
set -eu
script_dir="$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd)"
revision=5dc61301f3a3b7c9d4dedc2d3e6272c8ccdbdd98
expected_sha=0e951cc4fa2bfd926eb35e5b2c335a0e80a252b299cc5487ff6b4aa5aadbf5f1
source_url=https://git.sourcecraft.dev/practicum/tests-java-plus-graduation.git
repro_dir="$(mktemp -d "${TMPDIR:-/tmp}/ewm-oracle-repro.XXXXXX")"
trap 'rm -rf "$repro_dir"' EXIT HUP INT TERM
cached_tests="${PRACTICUM_TESTS_DIR:-/tmp/ewm-practicum-stage3}"
jar_path="${PRACTICUM_TESTER_JAR:-$cached_tests/.github/workflows/stuff/tester-0.0.1.jar}"
if [ ! -f "$jar_path" ]; then
  if [ -n "${PRACTICUM_TESTER_JAR:-}" ]; then
    printf 'Explicit tester JAR does not exist: %s\n' "$jar_path" >&2
    exit 2
  fi
  git clone --no-checkout "$source_url" "$repro_dir/tests"
  git -C "$repro_dir/tests" checkout --detach "$revision"
  jar_path="$repro_dir/tests/.github/workflows/stuff/tester-0.0.1.jar"
fi
python3 - "$jar_path" "$repro_dir" "$expected_sha" <<'PY'
import hashlib
from pathlib import Path
import sys
import zipfile

jar, destination, expected = Path(sys.argv[1]), Path(sys.argv[2]), sys.argv[3]
actual = hashlib.sha256(jar.read_bytes()).hexdigest()
if actual != expected:
    raise SystemExit(f"Tester SHA-256 mismatch: expected {expected}, got {actual}")
print(f"Original tester SHA-256: {actual}")
with zipfile.ZipFile(jar) as archive:
    for name in archive.namelist():
        if name.startswith('BOOT-INF/lib/') and name.endswith('.jar'):
            target = destination / 'lib' / Path(name).name
        elif name.startswith('BOOT-INF/classes/') and not name.endswith('/'):
            target = destination / 'classes' / name.removeprefix('BOOT-INF/classes/')
        else:
            continue
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(archive.read(name))
PY
classpath="$repro_dir/classes:$repro_dir/lib/*:$repro_dir"
javac -proc:none -cp "$classpath" -d "$repro_dir" "$script_dir/OracleRepro.java"
java -cp "$classpath" OracleRepro
