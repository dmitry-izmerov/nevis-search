"""Replay synthetic fixtures against an empty, disposable Nevis API."""
import csv
import json
import math
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import Request, urlopen

root = Path(__file__).parent
base = sys.argv[1].rstrip('/')


def request(path, data=None):
    body = json.dumps(data).encode() if data is not None else None
    req = Request(base + path, body, {'Content-Type': 'application/json'})
    with urlopen(req, timeout=300) as r:
        assert r.status == (201 if body else 200)
        return json.load(r), r.headers


def search(query):
    start = time.monotonic()
    hits, headers = request('/search?' + urlencode({'q': query}))
    elapsed = time.monotonic() - start
    assert len({h['id'] for h in hits if h['type'] == 'document'}) == sum(h['type'] == 'document' for h in hits)
    return hits, headers['Search-Complete'] == 'true', elapsed


def rows(name):
    with (root / name).open(encoding='utf-8') as file:
        yield from csv.reader(file, delimiter='\t')


client, _ = request('/clients', dict(first_name='John', last_name='Doe', email='john.doe@neviswealth.com'))
assert search('NevisWealth')[0][0]['client']['id'] == client['id']


def upload(title, content):
    start = time.monotonic()
    doc, _ = request('/clients/' + client['id'] + '/documents', dict(title=title, content=content))
    assert doc['content'] == content and doc['summary_status'] == 'pending'
    print('upload', title, round(time.monotonic() - start, 3))
    return doc['id']


for name, text in rows('documents.tsv'):
    key = upload(name, text)
    if name == 'utility':
        for q in ['utility bill', 'address proof']:
            hits, complete, _ = search(q)
            print('immediate', q, hits)
            assert complete and hits[0]['id'] == key

positive = negative = found = clean = 0
for query, labels in rows('test.tsv'):
    hits, complete, _ = search(query)
    assert complete, query
    matches = [h['title'] for h in hits if h['type'] == 'document']
    print('search', query, matches)
    if labels == '-':
        negative += 1
        clean += not matches
    else:
        positive += 1
        found += bool(set(matches[:3]).intersection(labels.split(',')))
print('positive hit@3', found, positive, 'empty negatives', clean, negative)

with ThreadPoolExecutor(max_workers=1) as pool:
    for size, text in json.loads((root / 'lengths.json').read_text()).items():
        future = pool.submit(upload, size, text)
        latency = []
        partial = 0
        while not future.done():
            hits, complete, elapsed = search('address proof')
            if complete:
                latency.append(elapsed)
            else:
                partial += 1
            time.sleep(.15)
        key = future.result()
        p95 = sorted(latency)[math.ceil(.95 * len(latency)) - 1] if latency else None
        print('during upload', size, 'complete', len(latency), 'partial', partial, 'p95', p95)
        for q in ['CedarZ', 'JuniperX', 'KestrelY', 'address proof']:
            hits, complete, _ = search(q)
            print('long', size, q, complete, any(h.get('id') == key for h in hits))
