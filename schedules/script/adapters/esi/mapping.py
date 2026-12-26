"""Resolve ESI subject codes and professor names against faculty mappings."""

import json
import re
import unicodedata
from pathlib import Path


def remove_accents(text: str) -> str:
    if not text:
        return ""
    nfkd_form = unicodedata.normalize("NFKD", text)
    return "".join([c for c in nfkd_form if not unicodedata.combining(c)])


_NAME_PARTICLES = frozenset({"de", "del", "la", "las", "los", "da", "do", "dos", "van", "von", "y", "i"})
_PLACEHOLDER_TOKENS = frozenset(
    {
        "desconocido",
        "docente",
        "pendiente",
        "profesor",
        "profesora",
        "sustituta",
        "sustituto",
        "vacante",
    }
)


def _normalize_lookup(text: str) -> str:
    return remove_accents(text).lower().strip(". ,")


def _is_proper_name_token(token: str) -> bool:
    parts = token.split("-")
    if not parts or any(len(part) < 2 or not part.isalpha() for part in parts):
        return False
    if any(remove_accents(part).lower() in _PLACEHOLDER_TOKENS for part in parts):
        return False
    return all(part[0].isupper() and part[1:].islower() for part in parts)


def _is_full_professor_name(prof_str: str) -> bool:
    tokens = prof_str.split()
    if len(tokens) < 2:
        return False
    proper_count = 0
    for index, token in enumerate(tokens):
        is_edge = index == 0 or index == len(tokens) - 1
        if token in _NAME_PARTICLES and not is_edge:
            continue
        if _is_proper_name_token(token):
            proper_count += 1
            continue
        return False
    return proper_count >= 2


class MappingResolver:
    def __init__(self, path: Path):
        self.path = path
        try:
            self.mappings = json.loads(path.read_text(encoding="utf-8"))
        except FileNotFoundError:
            self.mappings = {"matters": {}, "professors": {}, "classrooms": {}}
        self.unresolved: dict[str, set[str]] = {}

    def find_mapping(self, code: str, category: str) -> tuple[str, str] | None:
        if not code:
            return code, code

        category_map = self.mappings.setdefault(category, {})

        if code in category_map:
            return code, category_map[code]

        for key, val in category_map.items():
            if val == code:
                return key, val

        norm_code = _normalize_lookup(code)
        for key, val in category_map.items():
            if _normalize_lookup(key) == norm_code or _normalize_lookup(val) == norm_code:
                return key, val

        return None

    def resolve_mapping(
        self,
        code: str,
        category: str,
        interactive: bool = True,
    ) -> tuple[str, str]:
        if not code:
            return code, code

        matched = self.find_mapping(code, category)
        if matched is not None:
            return matched

        if not interactive:
            self.unresolved.setdefault(category, set()).add(code)
            return code, code

        category_map = self.mappings.setdefault(category, {})
        print(f"\n[?] Unknown {category[:-1]} found: '{code}'", flush=True)
        val = input(f"    Enter full name for '{code}' (or press Enter to use as is): ").strip()
        val = val if val else code
        category_map[code] = val
        self.path.write_text(json.dumps(self.mappings, indent=2, ensure_ascii=False), encoding="utf-8")
        return code, val

    def get_mapping(
        self,
        code: str,
        category: str,
        interactive: bool = True,
    ) -> str:
        _, val = self.resolve_mapping(code, category, interactive)
        return val

    def resolve_professors(self, prof_str: str, interactive: bool) -> str:
        if not prof_str:
            return ""
        prof_str = prof_str.strip()
        matched = self.find_mapping(prof_str, "professors")
        if matched is not None:
            return matched[1]

        # Probe dotted abbreviations (e.g. 'David.Va') only when they identify a single professor.
        if "." in prof_str:
            prof_map = self.mappings.get("professors", {})
            parts = [remove_accents(p).lower() for p in prof_str.split(".") if p.strip()]
            if len(parts) >= 2:
                unique_matches: set[str] = set()
                for key, val in prof_map.items():
                    key_parts = [remove_accents(p).lower() for p in re.split(r"[\s\.]+", key) if p.strip()]
                    val_parts = [remove_accents(p).lower() for p in re.split(r"[\s\.]+", val) if p.strip()]
                    if any(
                        len(parts) <= len(target_parts)
                        and all(target_parts[i].startswith(parts[i]) for i in range(len(parts)))
                        for target_parts in (key_parts, val_parts)
                    ):
                        unique_matches.add(val)
                if len(unique_matches) == 1:
                    return next(iter(unique_matches))

        tokens = prof_str.split()
        if len(tokens) > 1 and any("." in t for t in tokens):
            resolved = [self.find_mapping(token, "professors") for token in tokens]
            if all(item is not None for item in resolved):
                return " ".join(item[1] for item in resolved if item is not None)

        if _is_full_professor_name(prof_str):
            return " ".join(tokens)

        return self.get_mapping(prof_str, "professors", interactive)
