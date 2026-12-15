#!/usr/bin/env bash

set -euo pipefail

SOURCE="nico/exams"
DEST="exams"

python3 -B - "$(dirname "$0")" "$SOURCE" <<'PYTHON' |
import sys
from pathlib import Path

sys.path.insert(0, sys.argv[1])
from exam_language import normalize

source = Path(sys.argv[2])
for path in source.rglob("*"):
    if path.suffix.lower() == ".pdf" and path.is_file() and not path.is_symlink():
        print(path, normalize(path.relative_to(source)), sep="\0", end="\0")
PYTHON
while IFS= read -r -d '' src && IFS= read -r -d '' relative; do
    dst="$DEST/$relative"

    if [ ! -f "$dst" ]; then
        echo "Missing: $dst"
        mkdir -p "$(dirname "$dst")"
        cp -p -- "$src" "$dst"
    elif ! cmp -s -- "$src" "$dst"; then
        echo "Different: $dst"
        cp -p -- "$src" "$dst"
    fi
done
