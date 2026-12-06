#!/usr/bin/env python3
import base64, json, os, urllib.request, urllib.error, uuid, time
BASE=os.environ.get('API_URL','http://localhost:8080/api')

def call(method,path,data=None,admin=False,expected=200):
    credential='admin@lawfirm.ru:admin123' if admin else 'manager1@lawfirm.ru:manager123'
    request=urllib.request.Request(BASE+path,method=method,headers={'Authorization':'Basic '+base64.b64encode(credential.encode()).decode(),'Content-Type':'application/json'},data=None if data is None else json.dumps(data).encode())
    try:
        with urllib.request.urlopen(request,timeout=20) as r: status,body=r.status,r.read()
    except urllib.error.HTTPError as e: status,body=e.code,e.read()
    assert status==expected,(method,path,status,body.decode(errors='replace'))
    return json.loads(body) if body else None

def person(role):
    u=uuid.uuid4().hex
    p=call('POST','/persons',{'fullName':'Smoke '+u,'email':u+'@example.org','confirmNew':True})['person']['id']
    call('POST',f'/persons/{p}/roles',{'role':role})
    return p

if __name__=='__main__':
    for i in range(60):
        try: call('GET','/persons');break
        except (urllib.error.URLError,AssertionError): time.sleep(2)
    else: raise SystemExit('API unavailable')
    d={'fullName':'Smirnov Aleksey Petrovich','email':'smirnov@mail.ru'}
    assert call('POST','/persons/duplicates',d)
    call('POST','/persons',d,expected=409)
    call('GET','/admin/rules',expected=403)
    client,opponent,a,b=[person(r) for r in ['CLIENT','OPPONENT','AGENT','AGENT']]
    data={'clientId':client,'opponentId':opponent,'description':'Smoke test'}
    c=call('POST','/cases',data)['legalCase'];cid=c['id'];assert c['status']=='waiting'
    call('POST','/cases',data,expected=409)
    first=call('POST',f'/cases/{cid}/leads',{'agentId':a,'amount':30000,'commission':3000})['leads'][0]
    second=call('POST',f'/cases/{cid}/leads',{'agentId':b,'amount':40000,'commission':5000})['leads'][1]
    result=call('GET',f'/cases/{cid}/offers')
    assert result['priorityLeadId']==first['id'] and result['bestLeadId']==second['id']
    assert result['offers'][0]['profit']['netProfit']==35000
    call('POST',f'/leads/{second["id"]}/sign',expected=409)
    assert call('POST',f'/leads/{first["id"]}/sign')['signed']
    assert call('POST',f'/cases/{cid}/close')['legalCase']['status']=='closed'
    call('DELETE',f'/persons/{client}/roles/client',expected=409)
    call('POST','/admin/expire-priorities',admin=True)
    print('Smoke test passed (duplicate, roles, case, conflict check, profit, priority, sign, close, expiry call).')
