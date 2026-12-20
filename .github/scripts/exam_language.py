"""Normalize exam attachments and their matching crop directories, preserving links."""
import argparse
import os
import re
from collections import Counter
from pathlib import Path

SUFFIX = re.compile(r"_(?P<kind>STATEMENT|ENONCE|CORRIGE|DATA|ORAL)(?P<ext>\.(?:pdf|zip))?$", re.I)
SESSION = re.compile(r"([^_]+)_(.+?)(_\d{4}_[A-Z]+(?:_(?:REP|AJOU))?)(?:_(.+))?", re.I)
LANGUAGE = re.compile(r"_(VD|VF|V[A-Z]{2,}(?:-V[A-Z]{2,})*|NONE)$", re.I)
LEGACY = {"VD": "VGERMAN", "VF": "VFRENCH", "NONE": "VNONE"}


def normalize(path: Path) -> Path:
    name = path.name
    ext = path.suffix
    # Supplemental files from the original archives lack an exam prefix or qualifier.
    if path.stem.upper() in {"FUNCTIONS", "FONCTIONS"} and path.parent.name.startswith("CI_AMINF_"):
        prefix = path.parent.name.removesuffix("_ETE")
        name = f"{prefix}_SUMMER_{path.stem.upper()}_DATA{ext}"
    elif path.stem.endswith("_EXERCICES_RECUEIL_NATIONAL"):
        name = f"{path.stem}_STATEMENT{ext}"
    match = SUFFIX.search(name)
    if not match:
        return path
    prefix = name[:match.start()]
    token = LANGUAGE.search(prefix)
    language = "VNONE"
    if token:
        code = token[1].upper()
        language = LEGACY.get(code, code)
        prefix = prefix[:token.start()]
    session = SESSION.fullmatch(prefix)
    if session:
        section, subject, metadata, part = session.groups()
        subject = re.sub(r"[_\s]+", "-", subject.strip())
        base = f"{section}_{subject}"
        prefix = base + metadata
        if part:
            prefix += "_" + re.sub(r"[_\s]+", "-", part.strip())
        if path.parent.name.startswith(section + "_") and "_" in session[2]:
            path = path.parent.with_name(base) / path.name
    kind = "STATEMENT" if match["kind"].upper() == "ENONCE" else match["kind"].upper()
    return path.with_name(f"{prefix}_{language}_{kind}{ext}")


def migrate(root: Path, apply: bool) -> None:
    moves = {}
    links = {}
    counts = Counter()
    empty_targets = set()
    for path in root.rglob("*"):
        if ".invalid" in path.relative_to(root).parts:
            continue
        target = normalize(path)
        if path.suffix.lower() in {".pdf", ".zip"}:
            if not SUFFIX.search(target.name):
                raise ValueError(f"Unrecognized attachment: {path}")
            counts[target.stem.split("_")[-2]] += 1
        if path.parent != target.parent:
            previous = moves.setdefault(path.parent, target.parent)
            if previous != target.parent or os.path.lexists(target.parent):
                raise FileExistsError(target.parent)
        if target != path:
            if os.path.lexists(path.with_name(target.name)):
                raise FileExistsError(target)
            moves[path] = target
        if path.is_symlink():
            if path.is_dir() and not any(path.iterdir()):
                empty_targets.add(normalize(path.resolve()))
            link = Path(os.readlink(path))
            replacement = normalize(link)
            if link != replacement:
                links[target] = replacement
    if len(set(moves.values())) != len(moves):
        raise ValueError("Multiple inputs have the same normalized name")
    print(f"{len(moves)} renames, {len(links)} link updates, {len(empty_targets)} empty linked directories, attachments {dict(counts)}")
    if not apply:
        return
    for old, new in sorted(moves.items(), key=lambda pair: -len(pair[0].parts)):
        old.rename(old.with_name(new.name))
    for path, target in links.items():
        temporary = path.with_name("." + path.name + ".link")
        temporary.symlink_to(target)
        temporary.replace(path)
    # Git would otherwise drop the directories needed by the crop aliases.
    for directory in empty_targets:
        if directory.is_relative_to(root.resolve()):
            (directory / ".gitkeep").touch(exist_ok=False)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[2] / "exams")
    parser.add_argument("--apply", action="store_true", help="Perform the checked renames")
    args = parser.parse_args()
    migrate(args.root, args.apply)
