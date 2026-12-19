import re

STOPWORDS = frozenset("""
a an and are as at be but by can could do does for from had has have how i if in into is it its
me my no not of on or our so that the their them then there these they this to was we were what
when where which who why will with would you your
""".split())

_WORD = re.compile(r"[a-z0-9]+(?:'[a-z]+)?")


def stem(word: str) -> str:
    """Very small suffix stripper, enough to match refund/refunds/refunded."""
    for suffix in ("ing", "ed", "es", "ly", "s"):
        if len(word) > len(suffix) + 2 and word.endswith(suffix):
            word = word[: -len(suffix)]
            break
    if len(word) > 4 and word.endswith("e"):  # arrive/arrived -> arriv
        word = word[:-1]
    return word


def terms(text: str) -> list[str]:
    return [stem(w) for w in _WORD.findall(text.lower()) if w not in STOPWORDS]
