"""Run with smoke.py on a disposable V2 database. Verifies live server policy decisions."""
from smoke import Client, uuid

a = Client('admin', 'admin123')
m = Client('manager1', 'manager123')
mark = uuid.uuid4().hex
key = m.call('cases', dict(client=2, opponent=1, description=mark, confirmNew=True))['createdCaseId']


def current():
    return next(row for row in m.call('workspace')['cases'] if row['id']==key)


def change(op, expected=(200,), **data):
    return m.call('cases/'+op, dict(caseId=key,version=current()['version'],**data),expected)


def publish(priority,actions):
    condition=dict(kind='if',mode='all',tests=[
        dict(field='cases.description',op='eq',value=' '+mark.upper()+' '),
        dict(field='cases.client_id',op='ne',rhs='cases.opponent_id')],
        body=actions,otherwise=[])
    rule=dict(name=mark,ruleType='case_policy',definition=dict(schema=1,root='cases',
              priority=priority,blocks=[condition]))
    result=a.call('admin/programs',dict(operation='publish',id=0,version=0,rule=rule))
    return result['savedProgramId']


def toggle(program, version):
    a.call('admin/programs',dict(operation='toggle',id=program,version=version))


def action(key,value):
    return dict(kind='set',key=key,value=value)


change('offer',agent=5,amount=1000,commission=150)
offer=current()['priority']
low=publish(10,[action('case.deny_cancel','Запрет'),action('commission.max_percent',10)])
try:
    change('cancel',(400,))
    change('sign',(409,),id=offer)
    assert current()['status']=='waiting' and not current()['offers'][0]['eligible']
    assert current()['offers'][0]['limit']==10
    high=publish(20,[dict(kind='leads.case_id',body=[
        dict(action('commission.max_percent',2),**{'from':'lead.commission_percent'})])])
    try:
        assert current()['offers'][0]['limit']==17
        toggle(high,1)
        assert current()['offers'][0]['limit']==10
        toggle(high,2)
        assert change('sign',id=offer)['signed']
        signed=current()
        toggle(high,3)
        assert current()==signed and signed['status']=='active'
        change('offer',(409,),id=offer,agent=5,amount=2000,commission=0)
        a.call('admin/programs',dict(operation='delete',id=high,version=4))
    finally:
        # Cleanup if the assertion failed, always confined to this run's program.
        entry=next((x for x in a.call('workspace')['programs'] if x['id']==high),None)
        if entry and entry['enabled']:
            toggle(high,entry['version'])
finally:
    toggle(low,1)
    a.call('admin/programs',dict(operation='delete',id=low,version=2))
print('OK rule order, field comparison, calculated limit, denied cancel and signing, immutable contract')
