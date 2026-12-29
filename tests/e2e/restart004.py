"""004 manual orchestration: run on the test profile before restarting the Agent service.
Needs local psql credentials from the test launcher. Only its own synthetic session is changed."""
import os
from pathlib import Path
import subprocess
from time import sleep, monotonic
from uuid import UUID, uuid4
from harness004 import client, manage, submit, API

PID = Path('.local/agent.pid')


def scenario():
    before = PID.read_text()
    s = client()
    data = dict(question='它怎么设置？', agent='ma', version=0, turnId=str(uuid4()))
    sid = str(UUID(submit(s, data)['sessionId']))
    tid = data['turnId']
    def sql(statement):
        return subprocess.check_output([os.environ['PSQL004'], '-d', 'llm_matrix_test', '-XAtq',
                                        '-v', 'ON_ERROR_STOP=1'], input=statement.encode('utf8'),
                                        env={**os.environ,'PGCLIENTENCODING':'UTF8'}).strip()

    try:
        # Simulate a 31-minute idle session, active constraints and an obsolete citation.
        sql(f"""UPDATE matrix.harness_thread SET updated_at=now()-interval '31 minutes',
          memory=jsonb_build_object('slots',jsonb_build_object(
            'topic',jsonb_build_object('value','自动化旅程','source','{tid}'),
            'trigger',jsonb_build_object('value','注册事件','source','{tid}')))
          WHERE id='{sid}';
          UPDATE matrix.harness_run SET payload=jsonb_set(payload,'{{answer}}',
            jsonb_build_object('status','ANSWERED','answer','obsolete-004','citations',jsonb_build_array(
              jsonb_build_object('chunkId',gen_random_uuid(),'versionId',gen_random_uuid()))))
          WHERE thread_id='{sid}' AND turn_id='{tid}';""")
        print('004 fixture ready', flush=True)
        deadline = monotonic()+180
        while not PID.exists() or PID.read_text() == before:
            assert monotonic() < deadline
            sleep(1)
        sleep(8)
        detail = manage(s,'detail',sessionId=sid)
        assert len(detail['turns']) == 1 and 'obsolete-004' not in str(detail)
        assert '已隐藏' in detail['turns'][0]['answer']['answer']
        turn = str(uuid4())
        body = dict(data,version=1,sessionId=sid,turnId=turn,question='那它要怎么配置？')
        with s.post(API+'chat/stream', json=body, stream=True,timeout=15) as response:
            import json
            for line in response.iter_lines(chunk_size=1):
                if line.startswith(b'data: '):
                    event = json.loads(line[6:])
                    if event.get('stage') == 'retrieve':
                        assert '注册事件' in event['query'] and '自动化旅程' in event['query']
                        break
            else:
                raise AssertionError('no retrieval event')
        # Socket is closed before done. Read back status, never re-send.
        while True:
            state = manage(s,'status',turnId=turn)['state']
            if state != 'RUNNING':
                break
            assert monotonic() < deadline
            sleep(1)
        assert state=='COMPLETED', state
        detail = manage(s,'detail',sessionId=sid)
        assert detail['version']==2 and len(detail['turns'])==2
        assert detail['turns'][-1]['answer']['status']=='ANSWERED'
        sql(f"UPDATE matrix.harness_thread SET updated_at=now()-interval '31 days' WHERE id='{sid}'")
        manage(s,'detail',404,sessionId=sid)
        assert not manage(s,'list')['items']
        print('004 PASS: restart, idle, hidden stale citation, recovered constraints, dropped SSE, expiry')
    finally:
        sql(f"UPDATE matrix.harness_thread SET updated_at=now() WHERE id='{sid}'")
        manage(s,'delete',sessionId=sid)


if __name__ == '__main__':
    scenario()
