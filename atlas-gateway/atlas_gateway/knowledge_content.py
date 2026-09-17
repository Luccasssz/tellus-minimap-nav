from __future__ import annotations

from pathlib import Path
from typing import Callable
from urllib.parse import urlencode
import os


class KnowledgeContentService:
    """Long-form encyclopedia section assembly and Wikipedia full-extract fallback.

    Network I/O, localization and translation remain injected by the gateway composition root;
    this service owns section transformation, optional connector enrichment and the full-content
    character budget.
    """

    def __init__(
        self,
        *,
        localized: Callable[[object, str], str],
        translate_text: Callable[[str, str, str], str | None],
        read_json: Callable[[str], dict],
        wiki_lang: Callable[[str], str],
        connector_file: Path,
        extract_entity_sources: Callable[[dict, Path], list[dict]] | None = None,
        max_full_chars: int = 24000,
    ):
        self._localized = localized
        self._translate_text = translate_text
        self._read_json = read_json
        self._wiki_lang = wiki_lang
        self.connector_file = connector_file
        self.max_full_chars = max(1, int(max_full_chars))
        self._extract_entity_sources = extract_entity_sources

    @classmethod
    def from_environment(
        cls,
        data_root: Path,
        *,
        localized: Callable[[object, str], str],
        translate_text: Callable[[str, str, str], str | None],
        read_json: Callable[[str], dict],
        wiki_lang: Callable[[str], str],
        extract_entity_sources: Callable[[dict, Path], list[dict]] | None = None,
        max_full_chars: int = 24000,
    ) -> "KnowledgeContentService":
        connector_file = Path(
            os.environ.get("ATLAS_CONNECTOR_FILE", data_root / "connectors" / "sources.json")
        ).resolve()
        return cls(
            localized=localized,
            translate_text=translate_text,
            read_json=read_json,
            wiki_lang=wiki_lang,
            connector_file=connector_file,
            extract_entity_sources=extract_entity_sources,
            max_full_chars=max_full_chars,
        )

    def localized_sections(self, raw_sections: list[dict], entity: dict, lang: str) -> list[dict]:
        out: list[dict] = []
        chars = 0
        target_base = lang.lower().replace("-", "_").split("_", 1)[0]
        for section in raw_sections[:18]:
            if not isinstance(section, dict):
                continue
            text = self._localized(section.get("text", ""), lang)
            if not text:
                continue
            title = self._localized(section.get("title", ""), lang)
            source_language = str(section.get("source_language", ""))
            translated = bool(section.get("translated", False))
            source_base = source_language.lower().replace("-", "_").split("_", 1)[0] if source_language else ""
            if source_base and source_base != target_base and not translated:
                translated_text = self._translate_text(text, source_base, target_base)
                translated_title = self._translate_text(title, source_base, target_base) if title else None
                if translated_text:
                    text, title, translated = translated_text, (translated_title or title), True
            text = text[:5000]
            if chars + len(text) > self.max_full_chars:
                text = text[:max(0, self.max_full_chars - chars)]
            if not text:
                break
            chars += len(text)
            out.append({
                "title": title,
                "text": text,
                "source_name": str(section.get("source_name", entity.get("source_name", "Tellus Atlas"))),
                "source_url": str(section.get("source_url", entity.get("source_url", ""))),
                "source_language": source_language,
                "translated": translated,
                "license": str(section.get("license", "")),
            })
            if chars >= self.max_full_chars:
                break
        return out

    def local_sections(self, entity: dict, lang: str) -> list[dict]:
        # Stored/API-authored sections are always first. Optional web extraction is deliberately
        # whitelist-only and only runs in the full encyclopedia's lazy /knowledge/full request.
        raw = [section for section in entity.get("sections", []) if isinstance(section, dict)]
        if self._extract_entity_sources is not None and len(raw) < 12 and entity.get("web_sources"):
            try:
                raw.extend(self._extract_entity_sources(entity, self.connector_file))
            except Exception as error:
                print(f"[atlas] optional web connector extraction failed: {error}")
        return self.localized_sections(raw, entity, lang)

    def wikipedia_full(self, title: str, lang: str) -> list[dict]:
        if not title:
            return []
        source_language = self._wiki_lang(lang)
        host = f"{source_language}.wikipedia.org"
        # TextExtracts caps exchars at 1200. Omitting exchars requests the full extract; apply
        # the configured full-content cap locally instead of sending an invalid API parameter.
        params = {
            "action": "query", "format": "json", "formatversion": "2", "prop": "extracts|info",
            "explaintext": "1", "exsectionformat": "wiki", "inprop": "url", "redirects": "1",
            "titles": title,
        }
        root = self._read_json(f"https://{host}/w/api.php?{urlencode(params)}")
        pages = root.get("query", {}).get("pages", [])
        if not pages or not isinstance(pages[0], dict):
            return []
        page = pages[0]
        extract = str(page.get("extract", "")).strip()
        if not extract:
            return []
        return [{
            "title": str(page.get("title", title)),
            "text": extract[:self.max_full_chars],
            "source_name": "Wikipedia",
            "source_url": str(page.get("fullurl", "")),
            "source_language": source_language,
            "translated": False,
        }]
