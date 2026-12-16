"""Isolated local integration test. Creates a sample family on localhost only."""
from concurrent.futures import ThreadPoolExecutor
import json
import secrets
from urllib.request import Request, urlopen
from urllib.error import HTTPError

base = 'http://127.0.0.1:8181/api/family'
headers = {'Content-Type':'application/json','X-Moa':'1'}
def send(path='', body=None, extra=None):
    req = Request(base+path, None if body is None else json.dumps(body).encode(), {**headers, **(extra or {})})
    try:
        with urlopen(req,timeout=15) as r:
            if 'Set-Cookie' in r.headers:
                headers['Cookie'] = r.headers['Set-Cookie'].split(';')[0]
            return r.status,json.load(r)
    except HTTPError as e:
        return e.code,None

pin = str(secrets.randbelow(9000)+1000)
assert send('/setup',dict(name='DB 테스트',pin=pin))[0] == 200
assert send('/verify',dict(pin='0000'))[0] == 403
auth = {'X-Moa-Parent':send('/verify',dict(pin=pin))[1]['token']}
def act(rev,kind,extra=None,**kw):
    return send('/actions',dict(revision=rev,action=dict(type=kind,**kw)),extra)[0]
assert act(1,'grant',amount=100) == 403
with ThreadPoolExecutor(2) as pool:
    assert sorted(pool.map(lambda _:act(1,'grant',auth,amount=100),range(2))) == [200,409]
assert act(2,'save',amount=101)==400
assert act(2,'save',amount=40)==200
assert act(3,'request',amount=30,title='정리')==200
rid=send()[1]['state']['requests'][0]['id']
assert act(4,'review',auth,id=rid,approve=True)==200
assert act(5,'review',auth,id=rid,approve=True)==400
state=send()[1]['state']
assert (state['spending'],state['savings'],len(state['entries']))==(90,40,3)
assert act(5,'logout',auth)==200
assert not send()[1]['state']['entries']
assert act(6,'unlock',auth)==403
assert send(extra={'Cookie':''})[1]['state'] is None
print('PASS: isolation, PIN, concurrent grant, rollback, approvals, balances, logout')
