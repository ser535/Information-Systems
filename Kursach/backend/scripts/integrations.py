"""Local-only contract checks. Requires a disposable initialized DB named lex_test_*."""
import base64
import glob
import hashlib
import os
import secrets
import subprocess as sp
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from concurrent.futures import ThreadPoolExecutor

os.environ['API_URL'] = 'http://127.0.0.1:4386/api'
from smoke import Client, BASE, json, uuid
from urllib.request import urlopen

db = os.environ['PGDATABASE']
if not db.startswith('lex_test_') or not db.replace('_','').isalnum() or os.environ['PGHOST'] != '127.0.0.1':
    raise SystemExit('Use a disposable local lex_test_* database')
url='jdbc:postgresql://127.0.0.1:'+os.environ['PGPORT']+'/'+db
start, release = threading.Event(), threading.Event()
mode='ok'
tag=uuid.uuid4().hex[:12]
credential=secrets.token_urlsafe(24)
calls=[]


def part(raw):
    return base64.urlsafe_b64encode(raw).rstrip(b'=')


identity = set()
nonces = set()

def jwt(req):
    identity.add((req['installationId'], req['publicKey']))
    assert len(identity)==1 and req['nonce'] not in nonces
    nonces.add(req['nonce'])
    def digest(value):
        return hashlib.sha256(value.encode()).hexdigest()
    state='deactivated' if req['action']=='deactivate' else 'revoked' if mode=='revoked' else 'active'
    body=dict(iss='lawfirm-license', sub=req['installationId'], aud='lawfirm',
              exp=int(time.time())+259200, status=state, nonce=req['nonce'],
              keyHash=digest(req['activationKey']),keyId=digest(req['publicKey']),maxUsers=4)
    if mode=='wrong': body['sub']=str(uuid.uuid4())
    if mode=='zero': body['maxUsers']=0
    if mode=='lower': body['maxUsers']=2
    if mode=='expired': body['exp']=int(time.time())-1
    if mode=='replay': body['nonce']='other'
    msg=part(b'{"alg":"RS256"}')+b'.'+part(json.dumps(body).encode())
    sig=sp.check_output(['openssl','dgst','-sha256','-sign',pem],input=msg)
    return (msg+b'.'+part(sig)).decode()


class Handler(BaseHTTPRequestHandler):
    def log_message(self,*args):
        pass

    def do_POST(self):
        calls.append(self.path)
        data=self.rfile.read(int(self.headers['Content-Length']))
        code=200
        if self.path.startswith('/license/'):
            req=json.loads(data)
            assert self.path=='/license/'+req['action']
            assert set(req)=={'installationId','activationKey','nonce','action','timestamp','publicKey'}
            with tempfile.TemporaryDirectory() as folder:
                pubfile=folder+'/pub'
                sigfile=folder+'/sig'
                with open(pubfile,'wb') as f: f.write(base64.b64decode(req['publicKey']))
                with open(sigfile,'wb') as f: f.write(base64.b64decode(self.headers['X-Installation-Signature']))
                sp.check_output(['openssl','dgst','-sha256','-keyform','DER','-verify',pubfile,'-signature',sigfile],input=data)
            response=dict(jwtToken=jwt(req) if req['activationKey']!='bad' else 'invalid')
            if mode=='offline': code=503
            if req['activationKey']=='unknown':
                code, response=403, dict(error='invalid_license')
            if req['activationKey']=='occupied':
                code, response=409, dict(error='already_bound')
        elif self.path=='/registry':
            assert set(json.loads(data))=={'opponent','protectedClients'}
            if mode=='wait':
                start.set()
                assert release.wait(7)
            if mode=='error':
                code=503
            response=dict(result='blocked' if mode=='blocked' else 'ok', reason='registry')
        elif self.path=='/oauth':
            assert self.headers['Authorization']=='Basic '+credential
            assert uuid.UUID(self.headers['RqUID']).version==4
            assert data==b'scope=GIGACHAT_API_PERS'
            response=dict(access_token='short')
        elif self.path=='/v1/chat/completions':
            assert self.headers['Authorization']=='Bearer short'
            assert json.loads(data)['messages']==[dict(role='user',content='Ответь одним словом ОК.')]
            response=dict(choices=[dict(message=dict(content='OK'))])
            if mode=='timeout':
                time.sleep(13)
                return
            if mode=='down':
                code=503
        else:
            raise AssertionError(self.path)
        self.send_response(code)
        self.end_headers()
        self.wfile.write(json.dumps(response).encode())


def age():
    sp.run(['psql','-X','-v','ON_ERROR_STOP=1','-c',
            "update license_activations set last_successful_sync=now()-interval '73 hours'"],check=True)


def check():
    global mode
    for _ in range(90):
        if server.poll() is not None:
            raise RuntimeError('Spring failed to start')
        try:
            urlopen(BASE+'/auth/csrf',timeout=1).close()
            break
        except OSError:
            time.sleep(.25)
    a=Client('admin','admin123')
    m=Client('manager1','manager123')
    assert not m.state['license']['valid'] and not m.state['cases']
    m.call('persons',expected=(423,))
    a.call('admin/preview',{},(423,))
    m.call('admin/license',dict(key=tag),(403,))
    a.call('admin/license',dict(key='unknown'),(400,))
    a.call('admin/license',dict(key='occupied'),(409,))
    a.call('admin/license',dict(key='bad'),(502,))
    assert a.call('admin/license',dict(key=tag))['license']['valid']
    assert m.call('workspace')['cases']
    age()
    m.call('persons',expected=(423,))
    assert a.call('admin/sync',{})['license']['valid']
    for mode in ('wrong','expired','replay','zero','offline'):
        a.call('admin/sync',{},(502,))
        assert m.call('workspace')['license']['maxUsers']==4
    mode='ok'
    second=Client('admin','admin123')
    def add(i):
        return (a,second)[i].call('admin/users',dict(name='Seat',login=tag+str(i),password='seatPass1'),(200,409))
    with ThreadPoolExecutor(max_workers=2) as pool:
        results=list(pool.map(add,[0,1]))
    assert sum('users' in r for r in results)==1
    seat=next(u for u in a.call('workspace')['users'] if u['login'].startswith(tag))
    def toggle(active, revision,expected):
        a.call('admin/users',dict(id=seat['id'],revision=revision,active=active,admin=False), (expected,))
    mode='lower'
    assert a.call('admin/sync',{})['license']['maxUsers']==2
    toggle(False,seat['revision'],200)
    toggle(True,seat['revision']+1,409)
    mode='ok'
    a.call('admin/sync',{})
    toggle(True,seat['revision']+1,200)
    mode='revoked'
    assert not a.call('admin/sync',{})['license']['valid']
    m.call('persons',expected=(423,))
    mode='ok'
    assert a.call('admin/license',dict(key=tag))['license']['valid']
    m.call('admin/deactivate',{},(403,))
    assert not a.call('admin/deactivate',{})['license']['valid']
    assert a.call('admin/license',dict(key=tag))['license']['valid']
    print('OK signed requests, invalid JWT, 72h, concurrent seats, downgrade, revoke, transfer')

    person=dict(name='Company '+tag,kind='company',roles=['opponent'])
    pid=m.call('persons',dict(person=person,confirmNew=True))['savedPersonId']
    mode='error'
    command=dict(client=2,opponent=pid,description=tag,confirmNew=True)
    item=m.call('cases',command)['cases'][0]
    assert item['checks'][0]['result']=='warning'
    key=item['id']
    def action(name,**more):
        return m.call('cases/'+name,dict(caseId=key,version=item['version'],**more))['cases'][0]
    item=action('review',conflict=False,reason='review')
    assert item['status']=='waiting'
    mode='blocked'
    item=action('check')
    assert item['checks'][0]['result']=='blocked'
    m.call('cases/review',dict(caseId=key,version=item['version'],reason='manual',conflict=False),(400,))
    mode='ok'
    item=action('check')
    assert item['status']=='waiting' and item['checks'][1]['result']=='blocked'
    mode='wait'
    with ThreadPoolExecutor(max_workers=1) as pool:
        future=pool.submit(m.call,'cases/check',dict(caseId=key,version=item['version']),(409,))
        assert start.wait(4)
        try:
            # Both independent work and edits to this exact case must finish before the reply.
            a.call('cases',dict(command,opponent=1))
            newer=a.call('cases',dict(command,id=key,version=item['version'],opponent=1))['cases'][0]
        finally:
            release.set()
        future.result()
    assert next(c for c in m.call('workspace')['cases'] if c['id']==key)==newer
    print('OK registry 503 -> warning, review, blocked, concurrent edit, rejected stale answer')

    assert '/oauth' not in calls
    a.call('admin/llm/check',{},(409,))
    settings=dict(provider='GigaChat',url=origin+'/v1',model='GigaChat',token=credential,active=True)
    saved=a.call('admin/llm',settings)
    assert credential not in json.dumps(saved) and 'llm' not in m.call('workspace')
    assert a.call('admin/llm/check',{})['available']
    mode='down'
    a.call('admin/llm/check',{},(502,))
    assert m.call('cases',dict(command,opponent=1))['cases']
    mode='timeout'
    a.call('admin/llm/check',{},(504,))
    a.call('admin/llm',dict(settings,token='',active=False))
    count=len(calls)
    a.call('admin/llm/check',{},(409,))
    assert len(calls)==count
    print('OK optional GigaChat OAuth, neutral prompt, 502, 504, disable, key reuse')


with tempfile.TemporaryDirectory() as tmp, ThreadingHTTPServer(('127.0.0.1',0),Handler) as mock:
    threading.Thread(target=mock.serve_forever,daemon=True).start()
    pem=tmp+'/key'
    sp.run(['openssl','genrsa','-out',pem,'2048'],check=True)
    pub=sp.check_output(['openssl','rsa','-in',pem,'-pubout','-outform','DER'])
    origin='http://127.0.0.1:'+str(mock.server_port)
    env=dict(os.environ, DB_URL=url, DB_USER=os.environ['PGUSER'], DB_PASSWORD=os.environ['PGPASSWORD'],
             SERVER_PORT='4386',SERVER_ADDRESS='127.0.0.1',
             SETTINGS_KEY=base64.b64encode(os.urandom(32)).decode(),LICENSE_REQUIRED='true',
             LICENSE_IDENTITY_DIR=tmp+'/identity',LICENSE_URL=origin+'/license', LICENSE_PUBLIC_KEY=base64.b64encode(pub).decode(),
             AFFILIATION_URL=origin+'/registry',AFFILIATION_TOKEN='',GIGACHAT_SCOPE='GIGACHAT_API_PERS')
    jar=next(x for x in glob.glob('build/libs/*.jar') if not x.endswith('-plain.jar'))
    if os.environ.get('CHECK_SETUP')=='true':
        def counts():
            return sp.check_output(['psql','-XAt','-c','select (select count(*) from users),(select count(*) from license_activations)']).strip()
        assert counts()==b'0|0'
        setup=dict(env, LEXFLOW_SETUP='true', LEXFLOW_ADMIN_LOGIN='admin',
                   LEXFLOW_ADMIN_PASSWORD=secrets.token_urlsafe(16), LEXFLOW_SETUP_KEY='bad')
        invalid=dict(setup, LEXFLOW_ADMIN_LOGIN='bad login', LEXFLOW_SETUP_KEY=tag)
        assert sp.run(['java','-jar',jar],env=invalid).returncode!=0
        assert not calls and counts()==b'0|0'
        assert sp.run(['java','-jar',jar],env=setup).returncode!=0
        assert counts()==b'0|0'
        setup['LEXFLOW_SETUP_KEY']=tag
        sp.run(['java','-jar',jar],env=setup,check=True)
        assert counts()==b'1|1'
        print('OK online bootstrap, rollback and identity reuse')
        raise SystemExit(0)
    # A previous installation with only a digest has no signed license or identity.
    sp.run(['psql','-X','-v','ON_ERROR_STOP=1','-c',
            "insert into license_activations(activation_key,jwt_token,last_successful_sync) "
            "values ('previous-version',repeat('a',64),now())"],check=True)
    server=sp.Popen(['java','-jar',jar,'--lawfirm.gigachat-oauth='+origin+'/oauth',
                     '--lawfirm.gigachat-base='+origin+'/v1'],env=env)
    try:
        check()
        server.terminate()
        server.wait(timeout=20)
        before=len(nonces)
        server=sp.Popen(['java','-jar',jar,'--lawfirm.license-check-ms=1000'],env=env)
        for _ in range(90):
            try:
                urlopen(BASE+'/auth/csrf',timeout=1).close()
                break
            except OSError:
                time.sleep(.25)
        assert Client('admin','admin123').state['license']['valid']
        assert len(nonces)==before
        sp.run(['psql','-X','-v','ON_ERROR_STOP=1','-c',
                "update license_activations set last_successful_sync=now()-interval '6 hours'"],check=True)
        for _ in range(40):
            if len(nonces)>before:
                break
            time.sleep(.2)
        time.sleep(1.3)
        assert len(nonces)==before+1 and calls[-1]=='/license/sync'
        assert Client('admin','admin123').state['license']['valid']
        print('OK restart preserves identity, scheduled sync after 6h only')
        server.terminate()
        server.wait(timeout=20)
        os.rename(tmp+'/identity/identity',tmp+'/backup')
        server=sp.Popen(['java','-jar',jar],env=env)
        for _ in range(90):
            try:
                urlopen(BASE+'/auth/csrf',timeout=1).close()
                break
            except OSError:
                time.sleep(.25)
        admin=Client('admin','admin123')
        assert not admin.state['license']['valid']
        admin.call('admin/license',dict(key=tag),(503,))
        assert not os.path.exists(tmp+'/identity/identity')
        os.rename(tmp+'/backup',tmp+'/identity/identity')
        assert admin.call('workspace')['license']['valid']
        print('OK missing identity fails closed, 503, restore')
    finally:
        release.set()
        server.terminate()
        server.wait(timeout=20)
        mock.shutdown()
