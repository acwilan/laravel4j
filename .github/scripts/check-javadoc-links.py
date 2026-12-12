"""Validate local URLs and fragment identifiers in generated Javadoc."""

from html.parser import HTMLParser
from pathlib import Path
import sys
from urllib.parse import unquote, urlsplit


class Page(HTMLParser):
    def __init__(self, path):
        super().__init__()
        self.anchors = set()
        self.links = []
        self.feed(path.read_text(encoding="utf-8"))
        self.close()

    def handle_starttag(self, tag, attributes):
        for name, value in attributes:
            if value is None:
                continue
            if name == "id" or (tag == "a" and name == "name"):
                self.anchors.add(value)
            if name in {"href", "src"}:
                self.links.append((self.getpos()[0], value))


def main(directory):
    root = directory.resolve()
    if not (root / "index.html").is_file():
        sys.exit(f"Missing aggregate Javadoc index in {root}")

    pages = {path: Page(path) for path in sorted(root.rglob("*.html"))}
    broken = 0
    for source, page in pages.items():
        for line, link in page.links:
            url = urlsplit(link)
            if url.scheme or url.netloc:
                continue
            path = unquote(url.path)
            target = (source.parent / path).resolve() if path else source
            if target.is_dir():
                target /= "index.html"
            fragment = unquote(url.fragment)
            if not target.is_relative_to(root) or not target.is_file():
                problem = "missing local target"
            elif fragment and target in pages and fragment not in pages[target].anchors:
                problem = "missing fragment"
            else:
                continue
            print(f"{source.relative_to(root)}:{line}: {problem}: {link}", file=sys.stderr)
            broken += 1
    if broken:
        sys.exit(f"Found {broken} broken local Javadoc link(s)")
    print(f"Checked local links in {len(pages)} Javadoc pages")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit("Usage: check-javadoc-links.py <aggregate Javadoc directory>")
    main(Path(sys.argv[1]))
