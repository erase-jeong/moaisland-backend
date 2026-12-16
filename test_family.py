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

# Two isolated cookie jars, a third family and a single-use invitation.
headers.pop('Cookie')
assert send('/setup',dict(name='모아톡',pin=pin))[0]==200
owner=headers['Cookie']
auth={'X-Moa-Parent':send('/verify',dict(pin=pin))[1]['token']}
assert send('/invite',{})[0]==403
code=send('/invite',{},auth)[1]['code']
headers.pop('Cookie')
assert send('/join',{'code':code})[0]==200
child=headers['Cookie']
assert send('/join',{'code':code},{'Cookie':''})[0]==403
assert send('/verify',dict(pin=pin))[0]==403
assert act(1,'grant',auth,amount=100)==403
assert act(1,'message',title='안녕')==200
assert act(2,'message',title='   ')==400
assert act(2,'request',amount=100,title='간식')==200
headers['Cookie']=owner
def state(): return send()[1]['state']
assert state()['messages'][0]['sender']=='child'
rid=state()['requests'][0]['id']
assert act(3,'review',auth,id=rid,amount=70,approve=True)==200
assert act(4,'mission',auth,title='오늘 계획',amount=20)==200
mid=state()['missions'][0]['id']
headers['Cookie']=child
assert act(5,'complete',id=mid)==400
assert act(5,'accept',id=mid)==200
assert act(6,'complete',id=mid)==200
assert act(7,'reward',id=mid)==403
headers['Cookie']=owner
assert act(7,'reward',auth,id=mid)==200
assert act(8,'reward',auth,id=mid)==400
assert state()['spending']==90 and len(state()['entries'])==2
assert act(8,'sticker',auth,title='최고야!')==200
assert act(9,'seen',auth,id=state()['messages'][-1]['id'])==200
# A read receipt may arrive while a parent is preparing a mission.
assert act(9,'mission',auth,title='일주일 계획',amount=10)==200
assert act(9,'mission',auth,title='일주일 계획',amount=10)==409
headers.pop('Cookie')
assert send('/setup',dict(name='다른 가족',pin=pin))[0]==200
assert not state()['messages'] and act(1,'accept',id=mid)==400
headers['Cookie']=owner
assert send('/disconnect',{},auth)[0]==200
assert send(extra={'Cookie':child})[1]['state'] is None
print('PASS: pairing, family isolation, role, chat, adjustment, mission payout, revocation')

# Guardian consent defaults to off, reaches the child device and only a parent can change it.
headers.pop('Cookie')
assert send('/setup',dict(name='미동의',pin=pin))[1]['state']['settings']['analytics'] is False
headers.pop('Cookie')
assert send('/setup',dict(name='동의',pin=pin,analytics=True))[1]['state']['settings']['analytics'] is True
owner=headers['Cookie']
auth={'X-Moa-Parent':send('/verify',dict(pin=pin))[1]['token']}
code=send('/invite',{},auth)[1]['code']
headers.pop('Cookie')
assert send('/join',{'code':code})[1]['state']['settings']['analytics'] is True
child=headers['Cookie']
assert act(1,'settings',analytics=False)==403
headers['Cookie']=owner
assert act(1,'settings',auth,haptics=False)==200 and state()['settings']['analytics'] is True
assert act(2,'settings',auth,analytics=False)==200
headers['Cookie']=child
assert state()['settings']['analytics'] is False
headers['Cookie']=owner
assert act(3,'settings',auth,analytics=True)==200 and act(4,'logout',auth)==200
assert state()['settings']['analytics'] is False
print('PASS: analytics consent default, opt-in, child sync, parent-only change, withdrawal, lock')
