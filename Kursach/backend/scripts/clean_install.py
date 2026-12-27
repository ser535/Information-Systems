"""Check a freshly initialized, empty installation. Writes only to a new local lex_test_* DB."""
import glob
import os
import secrets
import subprocess
import time
from urllib.request import urlopen

os.environ['API_URL'] = 'http://127.0.0.1:4387/api'
from smoke import Client, BASE

db = os.environ['PGDATABASE']
if not db.startswith('lex_test_') or not db.replace('_','').isalnum() or os.environ['PGHOST'] != '127.0.0.1':
    raise SystemExit('Use a disposable local lex_test_* database')
if subprocess.check_output(['psql','-XAt','-c','select count(*) from users']).strip() != b'0':
    raise SystemExit('Expected a new database without users')

jar = next(f for f in glob.glob('build/libs/*.jar') if not f.endswith('-plain.jar'))
user, pwd, lawyer_pwd = 'firstadmin', secrets.token_urlsafe(24), secrets.token_urlsafe(24)
env = dict(os.environ, DB_URL='jdbc:postgresql://127.0.0.1:'+os.environ['PGPORT']+'/'+db,
           DB_USER=os.environ['PGUSER'], DB_PASSWORD=os.environ['PGPASSWORD'],
           SERVER_ADDRESS='127.0.0.1', SERVER_PORT='4387', LICENSE_REQUIRED='false',
           AFFILIATION_URL='', SETTINGS_KEY='', LEXFLOW_ADMIN_LOGIN=user, LEXFLOW_ADMIN_PASSWORD=pwd)
for first in (True, False):
    if not first:
        del env['LEXFLOW_ADMIN_LOGIN'], env['LEXFLOW_ADMIN_PASSWORD']
    process = subprocess.Popen(['java','-jar',jar],env=env)
    try:
        for _ in range(120):
            if process.poll() is not None:
                raise RuntimeError('Spring failed to start')
            try:
                urlopen(BASE+'/auth/csrf',timeout=1).close()
                break
            except OSError:
                time.sleep(.25)
        admin = Client(user,pwd)
        assert admin.state['me']['admin'] and not admin.state['llm']['active']
        assert not admin.state['cases'] and not admin.state['people']
        assert len(admin.state['rules'])==3
        if first:
            assert len(admin.state['users'])==1
            admin.call('admin/users',dict(name='Lawyer',login='lawyer',password=lawyer_pwd))
        else:
            assert len(admin.state['users'])==2
        lawyer = Client('lawyer',lawyer_pwd)
        assert not lawyer.state['me']['admin'] and not lawyer.state['users']
        assert 'llm' not in lawyer.state
        lawyer.call('admin/llm/check',{},(403,))
    finally:
        process.terminate()
        process.wait(timeout=20)
print('OK clean database, protected first login, staff, restart without bootstrap credentials')
