"""008 only. Run against local Agent and live MA knowledge base. Sends two public-document questions."""
import json
from uuid import uuid4

import requests

ROOT = "http://127.0.0.1:5174"
API = ROOT + "/api/support/"


def ask(client, question, session_id=None, version=0):
    payload = dict(agent="ma", question=question, turnId=str(uuid4()), version=version)
    if session_id:
        payload["sessionId"] = session_id
    response = client.post(API + "chat/stream", json=payload, timeout=125)
    response.raise_for_status()
    event = ""
    progress = []
    for line in response.content.decode("utf-8").splitlines():
        if line.startswith("event: "):
            event = line[7:]
        elif line.startswith("data: "):
            body = json.loads(line[6:])
            if event == "progress":
                progress.append(body)
            if event == "error":
                raise AssertionError(body)
            if event == "done":
                return body, progress
    raise AssertionError("SSE did not include a done event")


def main():
    with requests.Session() as client:
        client.headers["Origin"] = ROOT
        client.post(API + "visitor", timeout=8).raise_for_status()
        session_id = None
        try:
            first, _ = ask(client, "如何创建一个自动化旅程？")
            session_id = first.get("sessionId")
            assert first["status"] == "ANSWERED", first
            second, progress = ask(client, "第二步怎么做", session_id, first["version"])
            assert second["status"] == "ANSWERED", second
            assert "组件" in second["answer"], second
            assert second["citations"], second
            assert all("1. 创建用户旅程" in item["section"] and "步骤二" in item["section"]
                       for item in second["citations"]), second
            assert any("添加组件" in json.dumps(stage, ensure_ascii=False) for stage in progress), progress
            print(json.dumps(second, ensure_ascii=False))
        finally:
            if session_id:
                result = client.post(API + "harness", json=dict(agent="ma", action="delete",
                                                                  sessionId=session_id), timeout=8)
                result.raise_for_status()


if __name__ == "__main__":
    main()
