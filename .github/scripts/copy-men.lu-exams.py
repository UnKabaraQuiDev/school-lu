#!/usr/bin/env python3

from __future__ import annotations

import argparse
import re
import shutil
import subprocess
import sys
import unicodedata
from pathlib import Path


YEARS = range(2019, 2027)

# Organisation metadata. These are NEVER subjects.
ORGANISATIONS = {
    "ESG",
    "ESC",
}

SEASON_SUMMER = {
    "MAI",
    "JUIN",
}

SEASON_SEPTEMBER = {
    "SEPT",
    "SEPTEMBRE",
    "AUTOMNE",
}

RETRY_REPECHAGE = {
    "REPECHAGE",
    "REPÊCHAGE",
}

RETRY_AJOURNEMENT = {
    "AJOURNEMENT",
}

TYPE_ENONCE = {
    "ENONCE",
    "ÉNONCÉ",
}

TYPE_CORRIGE = {
    "CORRIGE",
    "CORRIGÉ",
}

TYPE_ORAL = {
    "ORAL",
}

TYPE_DATA = {
    "DATA",
}

LANGUAGE_SUFFIXES = {
    "VF": "FR",
    "VD": "DE",
}


def get_root_dir() -> Path:
    """Get the git repository root from this script's location."""
    script_dir = Path(__file__).resolve().parent

    try:
        return Path(
            subprocess.check_output(
                [
                    "git",
                    "-C",
                    str(script_dir),
                    "rev-parse",
                    "--show-toplevel",
                ],
                text=True,
            ).strip()
        )
    except subprocess.CalledProcessError as exc:
        raise RuntimeError(
            f"{script_dir} is not inside a git repository"
        ) from exc


ROOT_DIR = get_root_dir()

EXAM_DIR = ROOT_DIR / "exams"

INPUT_DIR = (
    ROOT_DIR
    / "men.lu"
    / "downloads"
    / "ESG"
)

INVALID_DIR = EXAM_DIR / ".invalid"


def normalize_text(value: str) -> str:
    """
    Normalize text for comparisons.

    Accents are removed and the result is uppercase.
    """
    value = unicodedata.normalize("NFD", value)

    value = "".join(
        char
        for char in value
        if unicodedata.category(char) != "Mn"
    )

    return value.upper()


def output_text(value: str) -> str:
    """
    Normalize text for output.

    Removes accents and converts everything to uppercase.
    """
    value = normalize_text(value)

    value = re.sub(r"\s+", " ", value)
    value = value.strip()

    return value


def clean_subject(value: str) -> str:
    """
    Remove the parenthesized translation from a subject.

    ALLEM (Allemand) -> ALLEM
    FRANC (Français) -> FRANC
    """
    value = re.sub(
        r"\s*\([^)]*\)",
        "",
        value,
    )

    return output_text(value)


def clean_spaces(value: str) -> str:
    return re.sub(r"\s+", " ", value).strip()


def get_sections() -> set[str]:
    """
    The directories directly below EXAM_DIR are the authoritative
    list of section names.
    """
    if not EXAM_DIR.is_dir():
        raise RuntimeError(
            f"Exam directory does not exist: {EXAM_DIR}"
        )

    return {
        path.name
        for path in EXAM_DIR.iterdir()
        if path.is_dir()
        and path.name != ".invalid"
    }


def section_tokens(value: str) -> list[str]:
    """
    Split a section list.

    Supported separators:

        _
        -
        ,
        ;
        whitespace

    Examples:

        GA3D-GSN-GSO
        GA3D, GSN, GSO
        GA3D GSN GSO
        GA3D_GSN_GSO

    become:

        ["GA3D", "GSN", "GSO"]
    """
    return [
        token
        for token in re.split(
            r"[_\-,;\s]+",
            normalize_text(value),
        )
        if token
    ]


def get_section_tokens(
    sections: set[str],
) -> set[str]:
    """
    Build a set containing all section names and their individual
    components.

    This allows things such as:

        GA3D-GSN-GSO

    to be recognized as section metadata.
    """
    result: set[str] = set()

    for section in sections:
        normalized = normalize_text(section)

        result.add(normalized)
        result.update(
            section_tokens(section)
        )

    return result


def is_section_list(
    value: str,
    section_tokens_set: set[str],
) -> bool:
    """
    Return True if every token in a value is a known section.

    Examples:

        GA3D-GSN-GSO -> True
        GA3D GSN GSO -> True
        GSO          -> True
        GA3D-UNKNOWN -> False
    """
    tokens = section_tokens(value)

    return bool(tokens) and all(
        token in section_tokens_set
        for token in tokens
    )


def normalized_set(
    values: set[str],
) -> set[str]:
    return {
        normalize_text(value)
        for value in values
    }


REPECHAGE_TOKENS = normalized_set(
    RETRY_REPECHAGE
)

AJOURNEMENT_TOKENS = normalized_set(
    RETRY_AJOURNEMENT
)

TYPE_ENONCE_TOKENS = normalized_set(
    TYPE_ENONCE
)

TYPE_CORRIGE_TOKENS = normalized_set(
    TYPE_CORRIGE
)

TYPE_ORAL_TOKENS = normalized_set(
    TYPE_ORAL
)

TYPE_DATA_TOKENS = normalized_set(
    TYPE_DATA
)


def parse_filename(
    filename: str,
    section: str,
    year: int,
    sections: set[str],
) -> tuple[
    str,
    str,
    str,
    str,
    str,
    str,
] | None:
    """
    Parse an input filename.

    Returns:

        subject,
        name,
        retry,
        season,
        type,
        extension

    Supported examples:

        PEDAG_GSO_écrit_FR_juin.pdf

        ESG_PROGR_GIN_ecrit_automne.pdf

        GA3D_ESG_2024_CONMO_GA3D GACV GGH GIG GIN GSE GSN_ECRIT_SEPTEMBER_ENONCE.pdf

    Important:

    - ESG and ESC are organisations, never subjects.
    - The section directory is authoritative.
    - The first token being ESG/ESC is skipped.
    - A filename beginning with:
          <section>_ESG_<year>_<subject>_...
      is also supported.
    """

    path = Path(filename)

    if path.suffix.lower() != ".pdf":
        return None

    stem = path.stem.strip()

    if not stem:
        return None

    if "_" not in stem:
        return None

    parts = [
        clean_spaces(part)
        for part in stem.split("_")
        if clean_spaces(part)
    ]

    if not parts:
        return None

    normalized_sections = {
        normalize_text(section_name)
        for section_name in sections
    }

    section_token_set = get_section_tokens(
        sections
    )

    normalized_section = normalize_text(section)

    # ------------------------------------------------------------
    # Determine subject and remove leading metadata.
    # ------------------------------------------------------------

    subject: str | None = None

    # Format:
    #
    # GA3D_ESG_2024_CONMO_...
    #
    # Here:
    #   GA3D  = section
    #   ESG   = organisation
    #   2024  = year
    #   CONMO = subject
    #
    if (
        len(parts) >= 4
        and normalize_text(parts[0])
        == normalized_section
        and normalize_text(parts[1])
        in ORGANISATIONS
        and normalize_text(parts[2])
        == str(year)
    ):
        subject = clean_subject(parts[3])
        parts = parts[4:]

    else:
        # Normal formats:
        #
        # ESG_PROGR_GIN_ecrit_automne.pdf
        # PEDAG_GSO_ecrit_FR_juin.pdf
        #
        # If the first token is ESG/ESC, it is organisation
        # metadata and MUST NOT become the subject.
        if (
            parts
            and normalize_text(parts[0])
            in ORGANISATIONS
        ):
            parts = parts[1:]

        if not parts:
            return None

        # Optional leading section.
        #
        # Example:
        #
        # GIN_ESG_PROGR_ecrit_automne.pdf
        #
        # The section directory is authoritative.
        if (
            len(parts) >= 2
            and normalize_text(parts[0])
            == normalized_section
        ):
            parts = parts[1:]

            # After removing the section, also remove
            # organisation metadata if present.
            if (
                parts
                and normalize_text(parts[0])
                in ORGANISATIONS
            ):
                parts = parts[1:]

        # Remove organisation metadata appearing immediately
        # after the leading section.
        while (
            parts
            and normalize_text(parts[0])
            in ORGANISATIONS
        ):
            parts = parts[1:]

        if not parts:
            return None

        # Optional year metadata.
        if (
            parts
            and normalize_text(parts[0])
            == str(year)
        ):
            parts = parts[1:]

        if not parts:
            return None

        # The first remaining token is the subject.
        subject = clean_subject(parts[0])
        parts = parts[1:]

    if not subject:
        return None

    # An organisation can NEVER be the subject.
    if normalize_text(subject) in ORGANISATIONS:
        return None

    # ------------------------------------------------------------
    # Parse the remaining metadata.
    # ------------------------------------------------------------

    retries: list[str] = []

    season: str | None = None

    # Default type is ENONCE.
    output_type = "ENONCE"

    name_parts: list[str] = []

    language_suffixes: list[str] = []

    for original in parts:
        original = clean_spaces(original)
        normalized = normalize_text(original)

        if not normalized:
            continue

        # Organisation metadata.
        if normalized in ORGANISATIONS:
            continue

        # Year metadata.
        if normalized == str(year):
            continue

        # Exact section metadata.
        if normalized in normalized_sections:
            continue

        # Section lists.
        if is_section_list(
            original,
            section_token_set,
        ):
            continue

        # --------------------------------------------------------
        # Seasons
        # --------------------------------------------------------

        if normalized in normalized_set(
            SEASON_SUMMER
        ):
            if (
                season is not None
                and season != "SUMMER"
            ):
                return None

            season = "SUMMER"
            continue

        if normalized in normalized_set(
            SEASON_SEPTEMBER
        ):
            if (
                season is not None
                and season != "SEPTEMBER"
            ):
                return None

            season = "SEPTEMBER"
            continue

        # --------------------------------------------------------
        # Retries
        # --------------------------------------------------------

        if normalized in REPECHAGE_TOKENS:
            if "REP" not in retries:
                retries.append("REP")

            # Repêchage implies summer, unless an explicit
            # season has already been provided.
            if season is None:
                season = "SUMMER"

            continue

        if normalized in AJOURNEMENT_TOKENS:
            if "AJOU" not in retries:
                retries.append("AJOU")

            # Ajournement implies September, unless an explicit
            # season has already been provided.
            if season is None:
                season = "SEPTEMBER"

            continue

        # --------------------------------------------------------
        # Output type
        # --------------------------------------------------------

        if normalized in TYPE_CORRIGE_TOKENS:
            output_type = "CORRIGE"
            continue

        if normalized in TYPE_ORAL_TOKENS:
            output_type = "ORAL"
            continue

        if normalized in TYPE_DATA_TOKENS:
            output_type = "DATA"
            continue

        if normalized in TYPE_ENONCE_TOKENS:
            output_type = "ENONCE"
            continue

        # --------------------------------------------------------
        # Language suffixes
        # --------------------------------------------------------

        if normalized in LANGUAGE_SUFFIXES:
            language_suffixes.append(
                LANGUAGE_SUFFIXES[normalized]
            )
            continue

        # --------------------------------------------------------
        # Everything else is part of the name.
        # --------------------------------------------------------

        name_parts.append(original)

    # VF / VD become FR / DE and are appended to the name.
    name_parts.extend(language_suffixes)

    # A retry can imply a season.
    # If no retry was present and no season was found, reject.
    if season is None:
        return None

    if not name_parts:
        return None

    name = "_".join(
        output_text(part)
        for part in name_parts
    )

    name = re.sub(
        r"_+",
        "_",
        name,
    ).strip("_")

    if not name:
        return None

    return (
        output_text(subject),
        name,
        "_".join(retries),
        season,
        output_type,
        path.suffix.lower(),
    )


def make_destination(
    section: str,
    subject: str,
    year: int,
    name: str,
    retry: str,
    season: str,
    output_type: str,
    extension: str,
) -> Path:
    section = output_text(section)
    subject = output_text(subject)

    directory = (
        EXAM_DIR
        / section
        / f"{section}_{subject}"
    )

    # Required order:
    #
    # SECTION_SUBJECT_YEAR_NAME_SEASON_RETRIES_TYPE
    #
    # Examples:
    #
    # CB_PHYSI_2019_SEPTEMBER_AJOU_ENONCE.pdf
    # CB_PHYSI_2019_SEPTEMBER_REP_AJOU_ENONCE.pdf

    filename_parts = [
        section,
        subject,
        str(year),
        output_text(name),
        output_text(season),
    ]

    if retry:
        filename_parts.extend(
            output_text(value)
            for value in retry.split("_")
            if value
        )

    filename_parts.append(
        output_text(output_type)
    )

    filename = (
        "_".join(filename_parts)
        + extension.lower()
    )

    return directory / filename


def make_invalid_destination(
    source: Path,
) -> Path:
    """
    Put invalid files into .invalid.

    Path components are normalized to uppercase with
    accents removed.
    """
    try:
        relative = source.relative_to(
            INPUT_DIR
        )
    except ValueError:
        relative = Path(source.name)

    parts = [
        output_text(part)
        for part in relative.parts
    ]

    return INVALID_DIR.joinpath(*parts)


def copy_file(
    source: Path,
    destination: Path,
    dry_run: bool,
    overwrite: bool,
) -> bool:
    if (
        destination.exists()
        and not overwrite
    ):
        print(
            f"SKIP    {source} -> {destination} "
            f"[already exists]"
        )
        return False

    if dry_run:
        action = (
            "OVERWRITE"
            if destination.exists()
            else "COPY"
        )

        print(
            f"{action}  {source} -> {destination}"
        )

        return True

    destination.parent.mkdir(
        parents=True,
        exist_ok=True,
    )

    shutil.copy2(
        source,
        destination,
    )

    print(
        f"COPY    {source} -> {destination}"
    )

    return True


def copy_invalid(
    source: Path,
    dry_run: bool,
    overwrite: bool,
) -> bool:
    destination = make_invalid_destination(
        source
    )

    if (
        destination.exists()
        and not overwrite
    ):
        print(
            f"SKIP    {source} -> {destination} "
            f"[already exists]"
        )
        return False

    if dry_run:
        action = (
            "OVERWRITE"
            if destination.exists()
            else "COPY"
        )

        print(
            f"{action}  {source} -> {destination} "
            f"[INVALID]"
        )

        return True

    destination.parent.mkdir(
        parents=True,
        exist_ok=True,
    )

    shutil.copy2(
        source,
        destination,
    )

    print(
        f"INVALID {source} -> {destination}"
    )

    return True


def process(
    dry_run: bool,
    overwrite: bool,
) -> None:
    if not INPUT_DIR.exists():
        raise RuntimeError(
            f"Input directory does not exist: "
            f"{INPUT_DIR}"
        )

    sections = get_sections()

    print("Sections:")

    for section in sorted(sections):
        print(f"  {section}")

    print()

    stats = {
        "found": 0,
        "copied": 0,
        "rejected": 0,
        "skipped_existing": 0,
    }

    for year in YEARS:
        year_dir = INPUT_DIR / str(year)

        if not year_dir.is_dir():
            continue

        for section_dir in sorted(
            path
            for path in year_dir.iterdir()
            if path.is_dir()
        ):
            section = section_dir.name

            # Section names are authoritative.
            if section not in sections:
                print(
                    f"SKIP SECTION {section_dir} "
                    f"[not present in EXAM_DIR]"
                )
                continue

            for source in sorted(
                section_dir.rglob("*")
            ):
                if not source.is_file():
                    continue

                if source.suffix.lower() != ".pdf":
                    continue

                stats["found"] += 1

                parsed = parse_filename(
                    source.name,
                    section,
                    year,
                    sections,
                )

                if parsed is None:
                    if copy_invalid(
                        source,
                        dry_run=dry_run,
                        overwrite=overwrite,
                    ):
                        stats["rejected"] += 1
                    else:
                        stats["skipped_existing"] += 1

                    continue

                (
                    subject,
                    name,
                    retry,
                    season,
                    output_type,
                    extension,
                ) = parsed

                destination = make_destination(
                    section=section,
                    subject=subject,
                    year=year,
                    name=name,
                    retry=retry,
                    season=season,
                    output_type=output_type,
                    extension=extension,
                )

                if (
                    destination.exists()
                    and not overwrite
                ):
                    stats["skipped_existing"] += 1

                    print(
                        f"SKIP    {source} -> "
                        f"{destination} "
                        f"[already exists]"
                    )

                    continue

                if copy_file(
                    source,
                    destination,
                    dry_run=dry_run,
                    overwrite=overwrite,
                ):
                    stats["copied"] += 1

    print()
    print("=" * 60)
    print("Statistics")
    print("=" * 60)
    print(
        f"PDF files found:       "
        f"{stats['found']}"
    )
    print(
        f"Would/were copied:     "
        f"{stats['copied']}"
    )
    print(
        f"Rejected:              "
        f"{stats['rejected']}"
    )
    print(
        f"Skipped (existing):    "
        f"{stats['skipped_existing']}"
    )
    print("=" * 60)


def main() -> int:
    parser = argparse.ArgumentParser()

    parser.add_argument(
        "--dry-run",
        action=argparse.BooleanOptionalAction,
        default=True,
        help=(
            "Only print what would happen "
            "(default: true)"
        ),
    )

    parser.add_argument(
        "--overwrite",
        action="store_true",
        help="Overwrite existing destination files",
    )

    args = parser.parse_args()

    print(f"ROOT_DIR:  {ROOT_DIR}")
    print(f"INPUT_DIR: {INPUT_DIR}")
    print(f"EXAM_DIR:  {EXAM_DIR}")
    print(f"INVALID:   {INVALID_DIR}")
    print(f"DRY RUN:   {args.dry_run}")
    print()

    process(
        dry_run=args.dry_run,
        overwrite=args.overwrite,
    )

    return 0


if __name__ == "__main__":
    sys.exit(main())