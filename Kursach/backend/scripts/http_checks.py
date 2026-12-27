"""Run against the isolated V2 Spring test server without external configuration."""
from smoke import Client, BASE, Request, HTTPError, uuid, json
from urllib.request import urlopen


def check(request, status):
    try:
        with urlopen(request, timeout=5) as res:
            assert res.status == status
    except HTTPError as e:
        assert e.code == status, (e.code, status)
        assert json.load(e)['message']


check(BASE+'/workspace', 401)
check(BASE+'/persons', 401)
check(Request(BASE+'/auth/login', data=b'{}'), 403)
m = Client('manager1', 'manager123')
a = Client('admin', 'admin123')
m.call('auth/login', dict(login='manager1', password='invalid'), (401,))
m.call('admin/users', {}, (403,))
m.call('admin/llm/check', {}, (403,))
m.call('persons?offset=-1', expected=(400,))
m.call('persons?offset=x', expected=(400,))
m.call('persons?role=invalid', expected=(400,))
m.call('cases', expected=(405,))
m.call('cases/invalid', {}, (404,))
m.call('cases/check', dict(caseId=2147483647, version=1), (404,))
m.call('cases', dict(client=2147483647, opponent=1, description='missing'), (404,))
m.call('cases', dict(client=2, opponent=1, id='oops', description='bad'), (400,))
m.call('cases', dict(client=2, opponent=1, id=1, description='no version'), (400,))
m.call('cases', dict(client=2, opponent=1, description=55), (400,))
m.call('persons', dict(person=dict(name='a', roles=['client'], kind='person', inn=123456789012)), (400,))
a.call('admin/users', dict(id=2147483647, admin=False, active=True, revision=1), (404,))
a.call('admin/users', dict(name='a', login='manager1', password=uuid.uuid4().hex), (409,))
a.call('admin/license', dict(key='not-configured'), (503,))
a.call('admin/llm/check', {}, (409,))
for mime, status in [('application/json', 400), ('text/plain', 415)]:
    try:
        m.http.open(Request(BASE+'/cases', data=b'{', headers={'Content-Type':mime, 'X-XSRF-TOKEN':m.token}))
        raise AssertionError('Malformed request accepted')
    except HTTPError as e:
        assert e.code == status, (e.code, status)
        assert json.load(e)['message']
login=uuid.uuid4().hex
pwd=uuid.uuid4().hex
u=a.call('admin/users',dict(name='access',login=login,password=pwd))['users'][0]
user=Client(login,pwd)
a.call('admin/users',dict(u,active=False))
user.call('workspace',expected=(401,))
m.call('auth/login',dict(login=login,password=pwd),(401,))
print('OK HTTP 200, 400, 401, 403, 404, 405, 409, 415, 503 and session revocation')
