import re
from dataclasses import dataclass

_HEADING = re.compile(r"^(#{1,6})\s+(.+?)\s*#*\s*$")
_SENTENCE_END = re.compile(r"(?<=[.!?])\s+")


@dataclass(frozen=True)
class Chunk:
    index: int
    heading: str | None
    content: str


def chunk_markdown(text: str, size: int = 800, overlap: int = 120) -> list[Chunk]:
    """Splits a document into chunks of about `size` characters.

    Chunks never cross a heading, so each chunk keeps its section title (which is also indexed
    for keyword search). Inside a section, paragraphs are packed together; a paragraph longer
    than `size` is split on sentence boundaries. The last ~`overlap` characters of a chunk are
    repeated at the start of the next one so a fact split across the boundary is still found.
    """
    if overlap >= size:
        raise ValueError("overlap must be smaller than size")
    chunks: list[Chunk] = []
    for heading, body in _sections(text):
        for piece in _pack(_units(body, size), size, overlap):
            chunks.append(Chunk(len(chunks), heading, piece))
    return chunks


def _sections(text: str):
    path: list[tuple[int, str]] = []
    lines: list[str] = []

    def flush():
        body = "\n".join(lines).strip()
        if body:
            yield (" > ".join(t for _, t in path) or None), body

    for line in text.replace("\r\n", "\n").split("\n"):
        m = _HEADING.match(line)
        if m:
            yield from flush()
            lines = []
            level = len(m.group(1))
            path = [(lvl, t) for lvl, t in path if lvl < level] + [(level, m.group(2))]
        else:
            lines.append(line)
    yield from flush()


def _units(body: str, size: int) -> list[str]:
    units: list[str] = []
    for para in re.split(r"\n\s*\n", body):
        para = " ".join(para.split()) if not para.lstrip().startswith(("-", "*", "|")) else para.strip()
        if not para:
            continue
        if len(para) <= size:
            units.append(para)
            continue
        for sentence in _SENTENCE_END.split(para):
            while len(sentence) > size:  # a single huge sentence: hard split
                units.append(sentence[:size])
                sentence = sentence[size:]
            if sentence:
                units.append(sentence)
    return units


def _pack(units: list[str], size: int, overlap: int) -> list[str]:
    out: list[str] = []
    current = ""
    for unit in units:
        candidate = f"{current}\n\n{unit}" if current else unit
        if len(candidate) <= size:
            current = candidate
            continue
        if current:
            out.append(current)
            tail = _tail(current, overlap)
            current = f"{tail}\n\n{unit}" if tail and len(tail) + len(unit) + 2 <= size else unit
        else:
            current = unit
    if current:
        out.append(current)
    return out


def _tail(text: str, overlap: int) -> str:
    if overlap <= 0:
        return ""
    tail = text[-overlap:]
    # start the overlap at a sentence or word boundary, never mid-word
    cut = max(tail.find(". ") + 2 if ". " in tail else 0, 0)
    if cut == 0:
        space = tail.find(" ")
        cut = space + 1 if space >= 0 else 0
    return tail[cut:].strip()
