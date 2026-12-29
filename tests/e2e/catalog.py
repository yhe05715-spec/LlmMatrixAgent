"""Run only via verify-postgres.ps1 catalog against the disposable database."""
import json
import os
from urllib.error import HTTPError
from urllib.request import Request, ProxyHandler, build_opener

origin = "http://127.0.0.1:18082"
if os.environ.get("ADMIN_ORIGIN") != origin or not os.environ["DB_URL"].endswith("/matrix_it_test"):
    raise RuntimeError("Expected the temporary catalog smoke environment")
client = build_opener(ProxyHandler({}))


def call(path, method="GET", body=None, expected=200, trusted=True):
    headers = {"Content-Type": "application/json"}
    if trusted:
        headers.update({"Origin": origin, "X-Matrix-UI": "admin"})
    data = json.dumps(body).encode() if body is not None else None
    request = Request(origin + "/api/admin/" + path, data, headers, method=method)
    try:
        response = client.open(request, timeout=10)
    except HTTPError as error:
        response = error
    with response:
        if response.status != expected:
            raise AssertionError((method, path, expected, response.status))
        return json.load(response) if expected == 200 else None


assert len(call("bases")) == 1
new = dict(code="ma-data", name="事件", description="")
call("bases", "POST", new, 403, trusted=False)
base = call("bases", "POST", new)
call("bases", "POST", new, 409)
call("bases", "POST", dict(new, code="bad code"), 400)
app = next(a for a in call("applications") if a["code"] == "engagelab-ma")
assert not app["effectiveBaseIds"]
path = "applications/" + app["id"] + "/bases"
binding = dict(revision=app["revision"], baseIds=[base["id"]])
bound = call(path, "PUT", binding)
assert bound["effectiveBaseIds"] == binding["baseIds"]
call(path, "PUT", binding, 409)
edit = dict(name="事件", description="", revision=base["revision"], status="DISABLED")
target = "bases/" + base["id"]
disabled = call(target, "PUT", edit)
call(target, "PUT", edit, 409)
app = next(a for a in call("applications") if a["id"] == app["id"])
assert app["baseIds"] == binding["baseIds"] and not app["effectiveBaseIds"]
archive = dict(edit, revision=disabled["revision"], status="ARCHIVED")
call(target, "PUT", archive, 409)
call(path, "PUT", dict(revision=bound["revision"], baseIds=[]))
assert call(target, "PUT", archive)["status"] == "ARCHIVED"
print("Catalog HTTP smoke passed: lifecycle, binding, stale edits, admin boundary")
