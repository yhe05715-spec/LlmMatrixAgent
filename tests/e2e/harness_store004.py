"""004 platform contract checks. Run against test profile only, with MA_PLATFORM_API_KEY in process env."""
import os
from time import sleep
from uuid import uuid4
from concurrent.futures import ThreadPoolExecutor
import requests

ENDPOINT = 'http://127.0.0.1:8080/api/v1/harness'


def uid():
    return str(uuid4())


def scenario():
    owner = uid()
    def call(action, expected=200, **args):
        r = requests.post(ENDPOINT, headers={'Authorization': 'Bearer '+os.environ['MA_PLATFORM_API_KEY']},
                          json=dict(action=action, owner=owner, **args), timeout=8)
        if expected is None:
            return r.status_code, r.json()
        assert r.status_code == expected, (action, r.status_code)
        return r.json()

    def start(turn, session=None, version=0, seconds=30, expected=200):
        return call('begin', expected, sessionId=session, version=version, turnId=turn,
                    fingerprint='a'*64, seconds=seconds)

    def finish(turn, run, version=0, expected=200, invalid=False):
        citations = [dict(chunkId=uid(), versionId=uid())] if invalid else []
        payload = dict(turnId=turn, question='004 synthetic',
                       answer=dict(status='ANSWERED' if invalid else 'CLARIFICATION_REQUIRED',
                                   answer='004 synthetic', citations=citations), progress=[])
        return call('commit', expected, runId=run, turnId=turn, version=version,
                    payload=payload, memory={'pending':True})

    try:
        first = uid()
        begin = start(first)
        sid = begin['sessionId']
        start(uid(), sid, expected=409)
        assert call('cancel', turnId=first)['state'] == 'CANCELLED'
        finish(first, begin['runId'], expected=409)
        assert call('detail', sessionId=sid)['turns'] == []
        expired = uid()
        run = start(expired, sid, seconds=1)
        sleep(1.1)
        assert call('status', turnId=expired)['state'] == 'INTERRUPTED'
        finish(expired, run['runId'], expected=409)
        invalid = uid()
        run = start(invalid,sid)
        finish(invalid, run['runId'], invalid=True, expected=409)
        assert call('fail', turnId=invalid, version=0, runId=run['runId'])['state'] == 'FAILED'
        with ThreadPoolExecutor(2) as pool:
            ids = [uid(),uid()]
            pair = list(pool.map(lambda t: start(t,sid,expected=None), ids))
        assert sorted(r[0] for r in pair) == [200,409]
        for turn, (status, data) in zip(ids,pair):
            if status == 200:
                finish(turn,data['runId'])
                finish(turn,data['runId'],expected=409)
        assert call('detail',sessionId=sid)['version'] == 1
        for version in range(1,51):
            turn = uid()
            begin = start(turn,sid,version)
            assert begin['memory']['pending']
            finish(turn,begin['runId'],version)
        assert len(call('detail',sessionId=sid)['turns']) == 50
        turn = uid()
        begin = start(turn,sid,51)
        call('delete',sessionId=sid)
        finish(turn,begin['runId'],51,404)
        for i in range(21):
            t = uid()
            start(t)
            call('cancel',turnId=t)
        assert len(call('list')['items']) == 20
        print('004 DB PASS: cancel, interrupted, stale evidence, concurrent writers, single commit, 50 turns, delete in flight, 20 threads')
    finally:
        for item in call('list')['items']:
            call('delete',sessionId=item['sessionId'])


if __name__ == '__main__':
    scenario()
