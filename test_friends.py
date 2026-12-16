"""Exercise friend chat with isolated disposable local accounts."""
import json
import secrets
import uuid
from urllib.request import Request, urlopen
from urllib.error import HTTPError

def call(user, path='', data=None, status=200):
    req = Request('http://127.0.0.1:8181/api/family'+path,
                  None if data is None else json.dumps(data).encode(),
                  {'X-Moa':'1','Content-Type':'application/json',**user})
    try:
        with urlopen(req,timeout=10) as res:
            assert res.status == status, (path,res.status,status)
            if 'Set-Cookie' in res.headers:
                user['Cookie']=res.headers['Set-Cookie'].split(';')[0]
            return json.load(res)
    except HTTPError as e:
        assert e.code == status, (path,e.code,status)

def account():
    user={}
    pin=str(1000+secrets.randbelow(9000))
    call(user,'/setup',dict(name='비공개',pin=pin))
    return user, {**user,'X-Moa-Parent':call(user,'/verify',dict(pin=pin))['token']}

def friends(user,path='',*args):
    return call(user,'/friends'+path,*args)

a,pa=account()
b,pb=account()
c,pc=account()
friends({},'',None,401)
friends(pa,'/code',{},403)
code=friends(a,'/code',{})
friends(a,'/connect',code,400)
room='/'+friends(b,'/connect',code)['id']
friends(c,'/connect',code,400)
messages=room+'/messages'
def decide(user,action,status=200,mid=None):
    friends(user,room+'/decision',dict(action=action,messageId=mid),status)

assert friends(a)['contacts'][0]['status']=='incoming'
assert friends(b)['contacts'][0]['alias']==friends(a)['alias']
assert '비공개' not in str(friends(b))
friends(c,messages,None,404)
decide(pc,'approve',404)
decide(pa,'approve',400)
decide(b,'accept',400)
decide(a,'accept')
decide(a,'approve',403)
decide({**b,'X-Moa-Parent':pa['X-Moa-Parent']},'approve',403)
decide(pa,'approve')
draft=dict(nonce=str(uuid.uuid4()),text='오늘 뭐 해?',sticker=False)
friends(a,messages,draft,403)
friends(b,messages,None,403)
decide(pb,'approve')
friends(pa,messages,None,403)
for text in ['010-1234-5678','https://example.com','test@example.org',code['code']]:
    friends(a,messages,{**draft,'text':text},422)
friends(a,messages,draft)
friends(a,messages,draft)
assert friends(b)['contacts'][0]['unread']==1
assert friends(pb)['contacts'][0]['preview'] is None
msg,=friends(b,messages)
assert not msg['mine'] and msg['text']==draft['text']
decide(b,'read',200,msg['id'])
assert friends(a,messages)[0]['read'] and not friends(b)['contacts'][0]['unread']
friends(b,messages,dict(nonce=str(uuid.uuid4()),text='최고야!',sticker=True))
assert friends(a,messages)[1]['sticker']
decide(a,'report',400,msg['id'])
decide(b,'report',200,msg['id'])
assert not friends(a)['contacts'] and not friends(pa)['contacts'] and not friends(b)['contacts']
assert friends(pb)['contacts'][0]['alert']==draft['text']
friends(a,messages,None,403)
friends(b,messages,draft,403)
friends(a,'/connect',friends(b,'/code',{}),409)
decide(pb,'reviewed')
assert not friends(pb)['contacts']
assert call(a)['revision']==1
assert call(pa,'/actions',dict(revision=1,action=dict(type='logout')),200)
friends(a,'',None,401)
print('PASS: invitations, mutual approval, access, filtering, retry, read, sticker, report, block, logout')
