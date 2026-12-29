"""005 public definition checks. Only the two selected questions call a real model."""
import csv
import json
from pathlib import Path
import re
from uuid import uuid4

import requests

ROOT = 'http://127.0.0.1:5174/api/support/'
SOURCE = 'https://www.engagelab.com/zh_CN/docs/marketing-automation/Product-Overview'


def run(row):
    with requests.Session() as client:
        client.trust_env = False
        client.post(ROOT + 'visitor', timeout=8).raise_for_status()
        turn = str(uuid4())

        def manage(action, **fields):
            r = client.post(ROOT + 'harness', json=dict(agent='ma',action=action,**fields),timeout=10)
            r.raise_for_status()
            return r.json()

        try:
            body = dict(question=row['question'], agent='ma', turnId=turn, version=0)
            response = client.post(ROOT + 'chat/stream', json=body, timeout=75)
            response.raise_for_status()
            assert response.headers['Content-Type'].startswith('text/event-stream')
            frames = []
            for block in response.content.decode('utf-8').replace('\r\n','\n').split('\n\n'):
                if block.startswith('event: '):
                    name, data = block.split('\n',1)
                    frames.append((name[7:],json.loads(data.removeprefix('data: '))))
            assert frames and frames[-1][0] == 'done', frames[-1][0] if frames else 'no frames'
            done = frames[-1][1]
            assert done['status'] == 'ANSWERED', done['status']
            assert done['turnId'] == turn and done['version'] == 1
            text = done['answer']
            assert ''.join(f['text'] for event,f in frames if event=='delta') == text
            lookups = [f for event,f in frames if event=='progress' and f['stage']=='retrieve']
            assert len(lookups)==1 and lookups[0]['query']==row['canonical'] and '全称' in lookups[0]['message']
            cite = done['citations'][0]
            assert cite['sourceUrl'].split('#')[0] == SOURCE and cite['section']==cite['title']
            assert '[1]' in text
            if row['language']=='zh':
                assert '营销自动化' in text and re.search('旅程|触达',text)
            else:
                assert 'marketing automation' in text.lower() and re.search('journey|channel|engagement',text,re.I)
            assert not re.search(r'\d+\s*[%％]|保证提升|guarantee[sd]? (?:a |an )?(?:increase|improvement)',text,re.I)
            detail = manage('detail',sessionId=done['sessionId'])
            assert len(detail['turns']) == 1 and detail['turns'][0]['question']==row['question']
            assert detail['turns'][0]['answer']['answer']==text
            print(row['id'], 'PASS', done['requestId'], text[:450])
        finally:
            # Scope cleanup to the exact synthetic submission, even if a cookie is reused.
            status = client.post(ROOT + 'harness',json=dict(agent='ma', action='status', turnId=turn),timeout=8)
            if status.ok:
                manage('delete',sessionId=status.json()['sessionId'])


if __name__ == '__main__':
    import sys
    selected = set(sys.argv[1:] or ['D01','D06'])
    if not selected <= {'D01','D06'}:
        raise ValueError('Select D01 or D06')
    with Path(__file__).with_name('cases.tsv').open(encoding='utf-8') as f:
        for case in csv.DictReader(f,delimiter='\t'):
            if case['id'] in selected:
                run(case)
