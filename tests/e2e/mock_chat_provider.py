"""Loopback text-generation test double for the Matrix support Agent."""

import argparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import re
import time
from urllib.parse import urlsplit
from uuid import uuid4


MAX_REQUEST_BYTES = 64 * 1024
HTTP_URL = re.compile(r"https?://[^\s`<>\x22\x27]+", re.IGNORECASE)


def draft(messages):
    """Return the first supplied passage with its one-based position."""
    if not isinstance(messages, list):
        raise ValueError("Expected a messages array")
    for message in reversed(messages):
        if isinstance(message, dict) and message.get("role") == "user":
            break
    else:
        raise ValueError("Expected a user message")
    content = message.get("content")
    if not isinstance(content, str):
        raise ValueError("Expected the Agent's JSON prompt")
    request = json.loads(content)
    evidence = request.get("evidence") if isinstance(request, dict) else None
    if not isinstance(evidence, list):
        raise ValueError("Expected an evidence array")
    if not evidence:
        return {"status": "INSUFFICIENT_EVIDENCE"}

    passage = evidence[0]
    if not isinstance(passage, dict) or type(passage.get("id")) is not int or passage["id"] != 1:
        raise ValueError("Expected the first passage to have id 1")
    text = passage.get("content")
    if not isinstance(text, str) or not text.strip():
        raise ValueError("Expected nonempty evidence text")
    # The Agent renders links only from server-side citation metadata.
    answer = HTTP_URL.sub("[链接省略]", text).strip()
    return {"status": "ANSWERED", "answer": answer, "evidenceIds": [passage["id"]]}


def completion(payload):
    if not isinstance(payload, dict) or payload.get("stream", False) is not False:
        raise ValueError("Expected a non-streaming completion request")
    model = payload.get("model")
    if not isinstance(model, str) or not model.strip():
        raise ValueError("Expected a model name")
    content = json.dumps(draft(payload.get("messages")), ensure_ascii=False)
    return {
        "id": f"chatcmpl-mock-{uuid4().hex}",
        "object": "chat.completion",
        "created": int(time.time()),
        "model": model,
        "choices": [{"index": 0, "message": {"role": "assistant", "content": content}, "finish_reason": "stop"}],
    }


class ChatHandler(BaseHTTPRequestHandler):
    def do_POST(self):
        if urlsplit(self.path).path not in {"/chat/completions", "/v1/chat/completions"}:
            self.reply(404, {"error": {"message": "Unknown endpoint", "type": "invalid_request_error"}})
            return
        try:
            if self.headers.get("Transfer-Encoding", "").lower() == "chunked":
                data = bytearray()
                while True:
                    size = int(self.rfile.readline(128).split(b";", 1)[0], 16)
                    if size < 0 or len(data) + size > MAX_REQUEST_BYTES:
                        raise ValueError("Invalid chunk")
                    data.extend(self.rfile.read(size))
                    if self.rfile.read(2) != b"\r\n":
                        raise ValueError("Invalid framing")
                    if not size:
                        break
            else:
                length = int(self.headers.get("Content-Length", "0"))
                if not 0 < length <= MAX_REQUEST_BYTES:
                    raise ValueError("Invalid request size")
                data = self.rfile.read(length)
            result = completion(json.loads(data))
        except (TypeError, ValueError):
            self.reply(400, {"error": {
                "message": "Expected a non-streaming Agent completion with indexed evidence",
                "type": "invalid_request_error",
            }})
            return
        self.reply(200, result)

    def reply(self, status, value):
        body = json.dumps(value, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, message, *args):
        # Test fixture bodies and credentials stay out of process logs.
        return


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=8099)
    args = parser.parse_args()
    if not 1 <= args.port <= 65535:
        parser.error("Port must be between 1 and 65535")
    with ThreadingHTTPServer(("127.0.0.1", args.port), ChatHandler) as server:
        print(f"Synthetic chat provider listening on http://127.0.0.1:{args.port}", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass


if __name__ == "__main__":
    main()
