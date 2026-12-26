"""Verify safe previews with a correction at the end of a 2,000-token string."""
import json
from pathlib import Path
import sys
import time
from urllib.request import Request, urlopen

base = sys.argv[1].rstrip('/')


def post(path, **body):
    req = Request(base + path, json.dumps(body).encode(), {'Content-Type': 'application/json'})
    with urlopen(req, timeout=300) as r:
        assert r.status == 201
        return json.load(r)


client = post('/clients', first_name='Jo', last_name='Li', email='jo@example.org')
path = '/clients/' + client['id'] + '/documents'
text = Path(__file__).with_name('corrected.txt').read_text(encoding='utf-8')
for source, query, expected in [(text, 'FinalCorrection', None), ('Utility bill', 'address%20proof', 'Utility bill')]:
    start = time.monotonic()
    document = post(path, title='Statement', content=source)
    uploaded = time.monotonic()
    assert document['content'] == source and document['summary_status'] == 'pending'
    print('upload seconds', uploaded - start)
    while True:
        with urlopen(base + '/search?q=' + query, timeout=10) as r:
            assert r.headers.get('Search-Complete') == 'true'
            hit = next(h for h in json.load(r) if h.get('id') == document['id'])
        if hit['summary_status'] != 'pending':
            print('summary seconds', time.monotonic() - uploaded, hit)
            if expected is None:
                assert hit['summary_status'] == 'skipped' and 'summary' not in hit
                assert '742 GBP' in hit['matched_passage']
            else:
                assert hit['summary_status'] == 'ready' and hit['summary'] == expected
            break
        assert time.monotonic() - uploaded < 420
        time.sleep(2)
