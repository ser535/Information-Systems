#!/usr/bin/env python3
"""Writes synthetic records. Use only against the isolated V2 database."""
import json
import os
import uuid
from concurrent.futures import ThreadPoolExecutor
from http.cookiejar import CookieJar
from urllib.request import build_opener, HTTPCookieProcessor, Request
from urllib.error import HTTPError

BASE = os.environ.get('API_URL', 'http://127.0.0.1:4382/api')


class Client:
    def __init__(self, login, password):
        self.http = build_opener(HTTPCookieProcessor(CookieJar()))
        self.token = ''
        self.token = self.call('auth/csrf')['token']
        self.state = self.call('auth/login', dict(login=login, password=password))

    def call(self, path, body=None, expected=(200,)):
        headers = {'Content-Type': 'application/json', 'X-XSRF-TOKEN': self.token}
        req = Request(BASE + '/' + path, headers=headers,
                      data=None if body is None else json.dumps(body).encode())
        try:
            with self.http.open(req, timeout=15) as res:
                code, payload = res.status, res.read()
        except HTTPError as err:
            code, payload = err.code, err.read()
        assert code in expected, (path, code, payload[:200] if code >= 400 else '')
        return json.loads(payload) if payload else {}


if __name__ == '__main__':
    a = Client('admin', 'admin123')
    m = Client('manager1', 'manager123')
    assert not m.state['users'] and not m.state['programs']
    m.call('admin/expire', {}, (403,))
    tag = uuid.uuid4().hex[:12]
    pwd = uuid.uuid4().hex
    a.call('admin/users', dict(name='Smoke '+tag, login=tag, password=pwd))
    one, two = Client(tag, pwd), Client(tag, pwd)
    one.call('auth/profile', dict(login='u'+tag, currentPassword=pwd))
    two.call('workspace', expected=(401,))
    one.call('auth/profile', dict(login='u'+tag, currentPassword=pwd, newPassword=pwd+'x'))
    one.call('auth/logout', {})
    one.call('workspace', expected=(401,))
    Client('u'+tag, pwd+'x')
    ids = []
    for role in ['client', 'opponent', 'agent']:
        p = dict(name=tag+role, roles=['client','opponent'] if role=='client' else [role], kind='person', percent=15)
        result = m.call('persons', dict(person=p, confirmNew=True))
        ids.append(result['savedPersonId'])
    c, o, agent = ids
    w = m.call('cases', dict(client=c, opponent=o, description=tag))
    key = w['createdCaseId']

    def matter(state):
        return next(x for x in state['cases'] if x['id'] == key)

    offer = dict(caseId=key, version=matter(w)['version'], agent=agent, amount=1000)
    m.call('cases/offer', dict(offer, commission=301), (400,))
    before = matter(m.call('cases/offer', dict(offer, commission=150)))
    cancel = dict(caseId=key, version=before['version'])
    cancelled = matter(a.call('cases/cancel', cancel))
    restored = matter(m.call('cases/restore', dict(cancel, version=cancelled['version'])))
    assert restored['offers'][0]['activated'] == before['offers'][0]['activated']
    # A conflict can arise between the first successful check and signing.
    rival = m.call('cases', dict(client=2, opponent=c, description='second '+tag, confirmNew=True))['cases'][0]
    assert rival['status']=='waiting'
    contender=m.call('cases/offer',dict(caseId=rival['id'],version=rival['version'],
                                      agent=agent,amount=1000,commission=100))['cases'][0]
    sign = dict(caseId=key, version=restored['version'], id=restored['priority'])
    with ThreadPoolExecutor(max_workers=2) as pool:
        results = list(pool.map(lambda u: u.call('cases/sign', sign, (200, 409)), [m, a]))
    assert sum(r.get('signed') is True for r in results) == 1
    signed = matter(m.call('workspace'))
    assert signed['status'] == 'active'
    refused = m.call('cases/sign',dict(caseId=contender['id'],version=contender['version'],id=contender['priority']))
    assert refused['signed'] is False
    declined=refused['cases'][0]
    assert declined['status']=='checking' and declined['checks'][0]['result']=='blocked'
    assert not any(x.get('signed') for x in declined['offers'])
    conflict = m.call('cases', dict(client=2, opponent=c, description='blocked', confirmNew=True))
    blocked = next(x for x in conflict['cases'] if x['id'] == conflict['createdCaseId'])
    assert blocked['checks'][0]['result'] == 'blocked'
    reviewed = m.call('cases/review', dict(caseId=blocked['id'], version=blocked['version'], conflict=False, reason=tag))
    assert next(x for x in reviewed['cases'] if x['id']==blocked['id'])['status']=='checking'
    closed = matter(m.call('cases/close', dict(caseId=key, version=signed['version'])))
    m.call('cases/restore', dict(caseId=key, version=closed['version']), (409,))
    print('OK: login, profile, roles, commission, restore, concurrent signing, signed=false, archive')
