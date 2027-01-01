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


_PROF_TOKEN_SPLIT_RE = re.compile(r"[\s\.]+")


def _tokenize_professor(text: str) -> tuple[str, ...]:
    return tuple(remove_accents(p).lower() for p in _PROF_TOKEN_SPLIT_RE.split(text) if p.strip())


class MappingResolver:
    def __init__(self, path: Path):
        self.path = path
        try:
            self.mappings = json.loads(path.read_text(encoding="utf-8"))
        except FileNotFoundError:
            self.mappings = {"matters": {}, "professors": {}, "classrooms": {}}
        self.unresolved: dict[str, set[str]] = {}
        self._reverse_exact: dict[str, dict[str, tuple[str, str]]] = {}
        self._normalized: dict[str, dict[str, tuple[str, str]]] = {}
        self._prof_tokens_by_initial: dict[str, list[tuple[str, tuple[str, ...]]]] = {}
        for category, category_map in self.mappings.items():
            for key, val in category_map.items():
                self._index_entry(category, key, val)

    def _index_entry(self, category: str, key: str, val: str) -> None:
        pair = (key, val)
        self._reverse_exact.setdefault(category, {}).setdefault(val, pair)
        norm_index = self._normalized.setdefault(category, {})
        norm_index.setdefault(_normalize_lookup(key), pair)
        norm_index.setdefault(_normalize_lookup(val), pair)

        if category == "professors":
            key_parts = _tokenize_professor(key)
            val_parts = _tokenize_professor(val)
            if len(key_parts) >= 2 and key_parts[0]:
                self._prof_tokens_by_initial.setdefault(key_parts[0][0], []).append((val, key_parts))
            if val_parts != key_parts and len(val_parts) >= 2 and val_parts[0]:
                self._prof_tokens_by_initial.setdefault(val_parts[0][0], []).append((val, val_parts))

    def find_mapping(self, code: str, category: str) -> tuple[str, str] | None:
        if not code:
            return code, code

        category_map = self.mappings.setdefault(category, {})

        if code in category_map:
            return code, category_map[code]

        reverse_exact = self._reverse_exact.get(category)
        if reverse_exact is not None:
            matched = reverse_exact.get(code)
            if matched is not None:
                return matched

        normalized = self._normalized.get(category)
        if normalized is not None:
            matched = normalized.get(_normalize_lookup(code))
            if matched is not None:
                return matched

        return None

    def _handle_unresolved(
        self,
        code: str,
        category: str,
        interactive: bool,
    ) -> tuple[str, str]:
        if not interactive:
            self.unresolved.setdefault(category, set()).add(code)
            return code, code

        category_map = self.mappings.setdefault(category, {})
        print(f"\n[?] Unknown {category[:-1]} found: '{code}'", flush=True)
        val = input(f"    Enter full name for '{code}' (or press Enter to use as is): ").strip()
        val = val if val else code
        category_map[code] = val
        self._index_entry(category, code, val)
        self.path.write_text(json.dumps(self.mappings, indent=2, ensure_ascii=False), encoding="utf-8")
        return code, val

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

        return self._handle_unresolved(code, category, interactive)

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
            parts = [remove_accents(p).lower() for p in prof_str.split(".") if p.strip()]
            if len(parts) >= 2 and parts[0]:
                matched_val: str | None = None
                ambiguous = False
                for val, target_parts in self._prof_tokens_by_initial.get(parts[0][0], ()):
                    if len(parts) <= len(target_parts) and all(
                        target_parts[i].startswith(parts[i]) for i in range(len(parts))
                    ):
                        if matched_val is None:
                            matched_val = val
                        elif matched_val != val:
                            ambiguous = True
                            break
                if matched_val is not None and not ambiguous:
                    return matched_val

        tokens = prof_str.split()
        if len(tokens) > 1 and any("." in t for t in tokens):
            resolved = [self.find_mapping(token, "professors") for token in tokens]
            if all(item is not None for item in resolved):
                return " ".join(item[1] for item in resolved if item is not None)

        if _is_full_professor_name(prof_str):
            return " ".join(tokens)

        _, val = self._handle_unresolved(prof_str, "professors", interactive)
        return val
