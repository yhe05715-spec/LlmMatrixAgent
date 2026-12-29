"""Small HTTP client shared by the frozen evaluation and integration smoke."""

import http.cookiejar
import json
import time
import urllib.error
import urllib.request
import uuid
from dataclasses import dataclass


class CheckError(RuntimeError):
    pass


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


@dataclass
class Response:
    status: int
    data: dict
    request_id: str
    elapsed_ms: int


class Client:
    def __init__(self, base_url, headers=None, timeout=185):
        self.base_url = base_url.rstrip("/")
        self.headers = headers or {}
        self.timeout = timeout
        self.cookies = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(
            urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(self.cookies),
            NoRedirect(),
        )

    def request(self, method, path, *, data=None, body=None, headers=None, expected=(200,),
                wait_for_limit=False):
        request_headers = {"Accept": "application/json", **self.headers, **(headers or {})}
        if data is not None:
            body = json.dumps(data, ensure_ascii=False).encode("utf-8")
            request_headers["Content-Type"] = "application/json"
        request = urllib.request.Request(
            self.base_url + path, data=body, headers=request_headers, method=method,
        )
        started = time.monotonic()
        for attempt in range(2):
            try:
                response = self.opener.open(request, timeout=self.timeout)
            except urllib.error.HTTPError as error:
                response = error
            except (OSError, urllib.error.URLError) as error:
                raise CheckError(f"{method} {path}: connection failed ({type(error).__name__})") from None
            with response:
                status = response.code
                request_id = response.headers.get("X-Request-Id", "")
                retry_after = response.headers.get("Retry-After", "")
                if wait_for_limit and attempt == 0 and status == 429 and retry_after.isdecimal():
                    if int(retry_after) <= 60:
                        time.sleep(max(1, int(retry_after)))
                        continue
                if status not in expected:
                    raise CheckError(f"{method} {path}: HTTP {status} (request {request_id or 'unknown'})")
                if not request_id:
                    raise CheckError(f"{method} {path}: missing X-Request-Id")
                try:
                    payload = json.load(response)
                except (ValueError, UnicodeError):
                    raise CheckError(f"{method} {path}: invalid JSON (request {request_id})") from None
                if not isinstance(payload, dict):
                    raise CheckError(f"{method} {path}: expected a JSON object (request {request_id})")
                return Response(status, payload, request_id, round((time.monotonic() - started) * 1000))
        raise CheckError(f"{method} {path}: retry exhausted")


class Admin(Client):
    def __init__(self, base_url):
        super().__init__(base_url, {"Origin": base_url.rstrip("/"), "X-Matrix-UI": "admin"})

    def upload(self, filename, content, *, expected=(200, 202), headers=None, **fields):
        boundary = f"matrix-{uuid.uuid4().hex}"
        body = bytearray()
        for name, value in fields.items():
            body.extend(f'--{boundary}\r\nContent-Disposition: form-data; name="{name}"\r\n'
                        f'\r\n{value}\r\n'.encode("utf-8"))
        body.extend(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; '
                    f'filename="{filename}"\r\nContent-Type: text/markdown\r\n\r\n'.encode("ascii"))
        body.extend(content)
        body.extend(f"\r\n--{boundary}--\r\n".encode("ascii"))
        request_headers = {"Content-Type": f"multipart/form-data; boundary={boundary}", **(headers or {})}
        return self.request("POST", "/api/admin/documents", body=body,
                            headers=request_headers, expected=expected)

    def wait_job(self, job_id, *, timeout, expected="SUCCEEDED"):
        expires = time.monotonic() + timeout
        while time.monotonic() < expires:
            response = self.request("GET", f"/api/admin/jobs/{job_id}")
            if response.data.get("status") in {"SUCCEEDED", "FAILED", "SUPERSEDED"}:
                if response.data["status"] != expected:
                    code = response.data.get("errorCode", "unknown")
                    raise CheckError(f"Job {job_id}: {response.data['status']} ({code}), expected {expected}")
                return response.data
            time.sleep(1)
        raise CheckError(f"Job {job_id}: did not reach {expected} in {timeout} seconds")

    def search(self, query, mode):
        return self.request("POST", "/api/admin/retrieval-tests",
                            data={"query": query, "mode": mode, "topK": 5}, wait_for_limit=True)


class Visitor(Client):
    def ask(self, question, session_id=None, *, expected=(200,), wait_for_limit=False):
        payload = {"question": question}
        if session_id:
            payload["sessionId"] = session_id
        return self.request("POST", "/api/support/chat", data=payload, expected=expected,
                            wait_for_limit=wait_for_limit)
