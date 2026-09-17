"""Subtitle document parsing and translation batching for the Atlas Gateway."""
from __future__ import annotations

from collections.abc import Callable
import re

Translator = Callable[[str, str, str], str | None]


def subtitle_blocks(text: str) -> tuple[str, list[tuple[list[str], list[str]]]]:
    """Return format and blocks as (metadata/timing lines, translatable text lines)."""
    normalized = text.replace("\r\n", "\n").replace("\r", "\n")
    fmt = "vtt" if normalized.lstrip().startswith("WEBVTT") else "srt"
    raw_blocks = re.split(r"\n{2,}", normalized.strip())
    blocks: list[tuple[list[str], list[str]]] = []
    for raw in raw_blocks:
        lines = raw.split("\n")
        if lines and lines[0].strip().upper().startswith("WEBVTT"):
            blocks.append((lines, []))
            continue
        timing_index = next((i for i, line in enumerate(lines) if "-->" in line), -1)
        if timing_index < 0:
            # NOTE/STYLE/REGION blocks are metadata and must not be translated.
            blocks.append((lines, []))
            continue
        head = lines[:timing_index + 1]
        body = lines[timing_index + 1:]
        blocks.append((head, body))
    return fmt, blocks


def translate_cue_batch(cues: list[str], source: str, target: str, translator: Translator) -> list[str]:
    if not cues:
        return []
    # One translation request per small batch instead of one request per subtitle cue. The marker
    # tokens are deliberately ASCII and validated after translation; if a service mutates them the
    # original cues are retained rather than corrupting timing alignment.
    pieces = []
    for i, cue in enumerate(cues):
        pieces.append(f"__TELLUS_CUE_{i:03d}__\n{cue}")
    translated = translator("\n".join(pieces), source, target)
    if not translated:
        return cues
    pattern = re.compile(r"__TELLUS_CUE_(\d{3})__\s*", re.IGNORECASE)
    matches = list(pattern.finditer(translated))
    if len(matches) != len(cues):
        return cues
    out = [""] * len(cues)
    for i, match in enumerate(matches):
        index = int(match.group(1))
        if not (0 <= index < len(out)):
            return cues
        end = matches[i + 1].start() if i + 1 < len(matches) else len(translated)
        out[index] = translated[match.end():end].strip()
    return out if all(out) else cues


def translate_subtitle_document(
    text: str,
    source: str,
    target: str,
    translator: Translator,
    *,
    max_cues: int = 240,
    batch_size: int = 12,
) -> str:
    fmt, blocks = subtitle_blocks(text)
    cue_indices = [i for i, (_, body) in enumerate(blocks) if body]
    if len(cue_indices) > max_cues:
        cue_indices = cue_indices[:max_cues]
    for offset in range(0, len(cue_indices), batch_size):
        indices = cue_indices[offset:offset + batch_size]
        source_cues = ["\n".join(blocks[i][1]).strip() for i in indices]
        translated = translate_cue_batch(source_cues, source, target, translator)
        for i, value in zip(indices, translated):
            head, _ = blocks[i]
            blocks[i] = (head, value.split("\n"))
    rendered = []
    if fmt == "vtt" and (not blocks or not blocks[0][0] or not blocks[0][0][0].strip().upper().startswith("WEBVTT")):
        rendered.append("WEBVTT")
    for head, body in blocks:
        rendered.append("\n".join([*head, *body]).strip())
    result = "\n\n".join(x for x in rendered if x).strip() + "\n"
    if fmt == "srt":
        # Browsers/media backends accept WebVTT more consistently. Convert comma millisecond
        # separators while leaving cue identifiers/timing intact.
        result = "WEBVTT\n\n" + re.sub(
            r"(?m)^(\d{2}:\d{2}:\d{2}),(\d{3})(\s+-->\s+\d{2}:\d{2}:\d{2}),(\d{3})",
            r"\1.\2\3.\4",
            result,
        )
    return result
