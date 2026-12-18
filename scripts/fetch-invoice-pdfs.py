"""Download every invoice PDF from the "invoices" storage bucket into a folder.

Run by the nightly backup on GitHub. Reads SUPABASE_URL and SERVICE_KEY from the
environment and the folder from argv[1]. Prints only counts: never keys, names
or paths, so nothing about clients lands in the build log.
"""
import json
import os
import sys
import urllib.parse
import urllib.request

base = os.environ["SUPABASE_URL"].rstrip("/")
key = os.environ["SERVICE_KEY"]
dest = sys.argv[1]
headers = {"Authorization": f"Bearer {key}", "apikey": key}


def call(url, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, headers={**headers, "Content-Type": "application/json"} if data else headers)
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read()


def listing(prefix):
    out, offset = [], 0
    while True:
        page = json.loads(call(f"{base}/storage/v1/object/list/invoices",
                               {"prefix": prefix, "limit": 1000, "offset": offset,
                                "sortBy": {"column": "name", "order": "asc"}}))
        out += page
        if len(page) < 1000:
            return out
        offset += 1000


files = []
stack = [""]
while stack:
    prefix = stack.pop()
    for item in listing(prefix):
        path = f"{prefix}/{item['name']}" if prefix else item["name"]
        if item.get("id") is None:  # a folder (one per account)
            stack.append(path)
        elif path.endswith(".pdf"):
            files.append(path)

for path in files:
    target = os.path.join(dest, *path.split("/"))
    os.makedirs(os.path.dirname(target), exist_ok=True)
    with open(target, "wb") as f:
        f.write(call(f"{base}/storage/v1/object/invoices/{urllib.parse.quote(path)}"))
print(f"Invoice PDFs saved: {len(files)}")
