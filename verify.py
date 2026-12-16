"""Check that the served JavaScript and database health endpoint work."""
import json
from html.parser import HTMLParser
from urllib.request import urlopen
from urllib.parse import urljoin
import sys

class Page(HTMLParser):
    def __init__(self):
        super().__init__()
        self.scripts = []
    def handle_starttag(self, tag, attrs):
        if tag == "script" and dict(attrs).get("src"):
            self.scripts.append(dict(attrs)["src"])

base = sys.argv[1] if len(sys.argv) > 1 else 'http://127.0.0.1:8181/'
with urlopen(urljoin(base, '/api/health'), timeout=10) as response:
    if json.load(response).get('status') != 'UP':
        raise RuntimeError("Database not ready")
with urlopen(base, timeout=10) as response:
    html = response.read().decode()
page = Page()
page.feed(html)
if '모아섬' not in html or not page.scripts:
    raise RuntimeError("Missing web build")
for src in page.scripts:
    with urlopen(urljoin(base, src), timeout=20) as response:
        if 'javascript' not in response.headers.get_content_type() or not response.read(1):
            raise RuntimeError("Invalid script response")
print('PASS: database, home page and JavaScript at', base)
