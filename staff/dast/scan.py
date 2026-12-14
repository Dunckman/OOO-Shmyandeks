"""Controlled runtime requests through ZAP; no spider, active scan or login fuzzing."""
import datetime as dt
import http.cookiejar
import json
import os
import pathlib
import re
import sys
import time
import traceback
import urllib.error
import urllib.parse
import urllib.request
import uuid

BASE = "http://app:8080"
PROXY = "http://zap:8090"
OUT = pathlib.Path("/evidence")
PASSWORD = os.environ["S12_ACCOUNT_PASSWORD"]
API_KEY = os.environ["S12_ZAP_API_KEY"]
SECRETS = {PASSWORD, API_KEY}
CASES = []
ASSERTIONS = []
PHASES = []
PHASE = ""
for name in ("no_proxy", "NO_PROXY"):
    os.environ.pop(name, None)
DIRECT = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def redact(value):
    if isinstance(value, dict):
        return {key: redact(item) for key, item in value.items()}
    if isinstance(value, (list, tuple)):
        return [redact(item) for item in value]
    if isinstance(value, str):
        for secret in sorted(SECRETS, key=len, reverse=True):
            if secret:
                value = value.replace(secret, "<redacted>")
        return re.sub(r"(JSESSIONID=)[^;\s\"<]+", r"\1<redacted>", value, flags=re.I)
    return value


def save(name, value):
    OUT.joinpath(name).write_text(json.dumps(redact(value), ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def api(component, kind, operation, **params):
    query = urllib.parse.urlencode(dict(apikey=API_KEY, **params))
    url = f"{PROXY}/JSON/{component}/{kind}/{operation}/?{query}"
    with DIRECT.open(url, timeout=30) as response:
        result = json.load(response)
    if isinstance(result, dict) and "code" in result:
        raise RuntimeError(f"ZAP API {component}/{operation}: {result.get('code')}")
    return result


def require(condition, label, case_id="current"):
    if case_id == "current":
        case_id = CASES[-1]["id"] if CASES else None
    ASSERTIONS.append({"case": case_id, "check": label, "passed": bool(condition)})
    if not condition:
        raise AssertionError(label)


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise RuntimeError("Unexpected redirect; scope was not expanded")


class Client:
    def __init__(self, actor):
        self.actor = actor
        self.jar = http.cookiejar.CookieJar()
        self.token = None
        self.opener = urllib.request.build_opener(
            urllib.request.ProxyHandler({"http": PROXY}),
            urllib.request.HTTPCookieProcessor(self.jar), NoRedirect())

    def request(self, method, path, expected, purpose, body=None, csrf="auto", headers=None):
        if not path.startswith("/") or path.startswith("//"):
            raise ValueError("Only paths on the isolated app are allowed")
        case_id = f"S12-{len(CASES) + 1:03d}"
        sent = {"Accept": "application/json", "X-S12-Case": case_id}
        if body is not None:
            sent["Content-Type"] = "application/json"
        token = self.token if csrf == "auto" else csrf
        if method not in ("GET", "HEAD") and token:
            sent["X-CSRF-TOKEN"] = token
        sent.update(headers or {})
        req = urllib.request.Request(BASE + path,
            data=None if body is None else json.dumps(body).encode(), headers=sent, method=method)
        try:
            response = self.opener.open(req, timeout=30)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            text = response.read().decode("utf-8")
            status = response.status
            received = list(response.headers.items())
        for cookie in self.jar:
            SECRETS.add(cookie.value)
        try:
            data = json.loads(text) if text else None
        except json.JSONDecodeError:
            data = text
        if path == "/api/v1/auth/csrf" and isinstance(data, dict):
            SECRETS.add(data.get("token", ""))
        CASES.append({"id": case_id, "phase": PHASE, "actor": self.actor,
            "purpose": purpose, "method": method, "url": BASE + path,
            "expectedStatus": expected, "actualStatus": status,
            "requestHeaders": sent, "requestBody": body,
            "responseHeaders": received, "responseBody": data})
        print(f"{case_id} {PHASE} {self.actor}: {method} {path} -> {status} (expected {expected})", flush=True)
        require(status == expected, "Expected HTTP status")
        if not path.startswith(("/openapi/", "/swagger-ui/")):
            require(PASSWORD not in text and not re.search(r"password_?hash|\$argon2(?:id|i|d)\$|org\.postgresql|java\.lang\.|SQLSTATE|stackTrace", text, re.I),
                    "No test password/hash/stack/SQL diagnostics in this response")
        return data

    def get(self, path, expected=200, purpose="Read permitted resource"):
        return self.request("GET", path, expected, purpose)

    def csrf(self):
        self.token = self.get("/api/v1/auth/csrf", purpose="Obtain real session CSRF token")["token"]

    def login(self, login, role):
        self.csrf()
        old_token = self.token
        old_cookie = [cookie.value for cookie in self.jar if cookie.name == "JSESSIONID"]
        self.request("POST", "/api/v1/auth/login", 200, "Real login", {"login": login, "password": PASSWORD})
        self.csrf()
        new_cookie = [cookie.value for cookie in self.jar if cookie.name == "JSESSIONID"]
        require(bool(old_cookie) and bool(new_cookie) and old_cookie != new_cookie, "Session ID changed on login")
        me = self.get("/api/v1/auth/me", purpose="Prove authenticated identity and role")
        require(me["login"] == login and me["role"] == role, "Expected authenticated principal")
        uuid.UUID(me["id"])
        return me["id"], old_token


def start_phase(name):
    global PHASE
    PHASE = name
    api("core", "action", "newSession", name="", overwrite="true")
    api("core", "action", "setMode", mode="safe")
    api("context", "action", "newContext", contextName="staff-s12")
    api("context", "action", "includeInContext", contextName="staff-s12",
        regex=r"http://app:8080/(?:health|api/v1/.*|openapi/.*|swagger-ui/.*)")
    api("context", "action", "setContextInScope", contextName="staff-s12", booleanInScope="true")
    api("pscan", "action", "setScanOnlyInScope", onlyInScope="true")
    api("pscan", "action", "setEnabled", enabled="true")
    save(PHASE + "-config.json", {"mode": api("core", "view", "mode"),
        "context": api("context", "view", "context", contextName="staff-s12"),
        "passiveOnlyInScope": api("pscan", "view", "scanOnlyInScope")})


def finish_phase():
    quiet = 0
    deadline = time.monotonic() + 180
    queue = []
    while time.monotonic() < deadline:
        remaining = api("pscan", "view", "recordsToScan")
        tasks = api("pscan", "view", "currentTasks")
        queue.append({"recordsToScan": remaining, "currentTasks": tasks})
        empty = int(remaining["recordsToScan"]) == 0 and not tasks.get("currentTasks", [])
        quiet = quiet + 1 if empty else 0
        if quiet >= 3:
            break
        time.sleep(2)
    require(quiet >= 3, "Passive scan queue and current tasks drained", case_id=None)
    messages = api("core", "view", "messages", baseurl=BASE, start=0, count=10000)
    own_cases = [case for case in CASES if case["phase"] == PHASE]
    # ZAP also returns synthetic ancestor nodes with HTTP status 0. They are not coverage.
    real_messages = [message for message in messages["messages"]
        if re.match(r"HTTP/\S+ [1-5]\d\d(?:\s|$)", message["responseHeader"])]
    for case in own_cases:
        matches = [message for message in real_messages
            if re.search(r"(?im)^X-S12-Case: " + re.escape(case["id"]) + r"\r?$", message["requestHeader"])
            and message["requestHeader"].splitlines()[0] == f"{case['method']} {case['url']} HTTP/1.1"
            and re.match(r"HTTP/\S+ " + str(case["actualStatus"]) + r"(?:\s|$)", message["responseHeader"])]
        require(len(matches) == 1, f"ZAP recorded exact method/URL/status for {case['id']}", case_id=case["id"])
    require(len(real_messages) == len(own_cases), "ZAP HTTP responses match controlled request count", case_id=None)
    alerts = api("alert", "view", "alerts", baseurl=BASE, start=0, count=10000)
    save(PHASE + "-alerts.json", alerts)
    save(PHASE + "-messages.json", messages)
    save(PHASE + "-queue.json", queue)
    PHASES.append({"name": PHASE, "completed": True, "requests": len(own_cases),
        "zapHistoryEntries": len(messages["messages"]), "zapHttpResponses": len(real_messages), "alertInstances": len(alerts["alerts"]),
        "passiveQueueDrained": True})


def item_body(number, allowed=True):
    return {"inventoryNumber": number, **update_body(allowed)}


def update_body(allowed=True, condition="S12 inspected condition"):
    return {"name": "S12 test inventory", "conditionDescription": condition, "issueAllowed": allowed}


def loan_body(item, borrower):
    return {"itemId": item, "borrowerId": borrower,
        "dueAt": (dt.datetime.now(dt.timezone.utc) + dt.timedelta(days=1)).isoformat(),
        "issuedCondition": "S12 issued snapshot"}


RETURN = {"returnedCondition": "S12 returned snapshot", "issueAllowed": True}


def run():
    deadline = time.monotonic() + 180
    while True:
        try:
            version = api("core", "view", "version")
            break
        except (OSError, ValueError):
            if time.monotonic() > deadline:
                raise
            time.sleep(2)
    save("zap-info.json", {"core": version, "addons": api("autoupdate", "view", "installedAddons"),
        "passiveRules": api("pscan", "view", "scanners"),
        "mode": "controlled requests + passive analysis", "activeScan": False, "spider": False})
    start_phase("anon")
    anon = Client("anonymous")
    require(anon.get("/health")["status"] == "UP", "Health reports UP")
    anon.get("/openapi/openapi.yaml", purpose="Public API specification")
    anon.get("/swagger-ui/index.html", purpose="Public Swagger entry page; browser assets not traversed")
    swagger_headers = {name.lower(): value for name, value in CASES[-1]["responseHeaders"]}
    require("content-security-policy" in swagger_headers, "Swagger has enforcing CSP header")
    policy = dict(part.strip().split(None, 1) for part in swagger_headers["content-security-policy"].split(";") if part.strip())
    require(policy.get("default-src") == "'none'" and policy.get("script-src") == "'self'", "CSP denies unspecified sources and limits scripts to this origin")
    style_sources = policy.get("style-src", "").split()
    require(len(style_sources) == 2 and style_sources[0] == "'self'" and re.fullmatch(r"'sha256-[A-Za-z0-9+/]{43}='", style_sources[1]) and policy.get("connect-src") == "'self'", "CSP limits styles to self plus one fixed hash and API connections to self")
    require(all(policy.get(name) == "'none'" for name in ("object-src", "base-uri", "frame-ancestors")), "CSP blocks objects, base URI replacement and embedding")
    require(not any(value in swagger_headers["content-security-policy"] for value in ("unsafe-inline", "unsafe-eval", "*")), "CSP has no inline/eval/wildcard exceptions")
    anon.csrf()
    missing = str(uuid.uuid4())
    for path in ("/auth/me", "/items", "/items/" + missing, "/loans", "/loans/" + missing, "/students"):
        anon.get("/api/v1" + path, 401, "Anonymous access denied")
    anon.request("POST", "/api/v1/items", 401, "Anonymous write denied with valid anonymous CSRF", item_body("S12-ANON"))
    anon.request("POST", "/api/v1/auth/login", 403, "Login requires CSRF", {"login": "s12-user-a", "password": PASSWORD}, csrf=None)
    finish_phase()

    start_phase("auth")
    staff, a, b = Client("STAFF"), Client("USER A"), Client("USER B")
    staff_id, prelogin = staff.login("s12-staff", "STAFF")
    a_id, _ = a.login("s12-user-a", "USER")
    b_id, _ = b.login("s12-user-b", "USER")
    save("actors.json", {"STAFF": staff_id, "USER A": a_id, "USER B": b_id})
    students = staff.get("/api/v1/students", purpose="STAFF can list student accounts")
    require({row["id"] for row in students["content"]} == {a_id, b_id}, "Students include USER accounts only")
    csrf_body = item_body("S12-CSRF-CONTROL")
    for label, token in (("missing", None), ("invalid", "invalid-s12-token"),
                         ("other session", a.token), ("pre-login", prelogin)):
        staff.request("POST", "/api/v1/items", 403, f"Reject {label} CSRF with valid STAFF session/body", csrf_body, csrf=token)
    staff.request("POST", "/api/v1/items", 201, "Fresh valid CSRF succeeds; rejected requests created no duplicate", csrf_body)
    items, loans = {}, {}
    for label in ("A-ACTIVE", "A-RETURNED", "B-ACTIVE", "B-RETURNED", "WORK"):
        created = staff.request("POST", "/api/v1/items", 201, "Create disposable inventory fixture", item_body("S12-" + label))
        items[label] = created["id"]
        uuid.UUID(created["id"])
        if label != "WORK":
            borrower = a_id if label.startswith("A") else b_id
            issued = staff.request("POST", "/api/v1/loans", 201, "Create disposable loan fixture", loan_body(created["id"], borrower))
            require(issued["borrowerId"] == borrower and issued["issuedById"] == staff_id and issued["status"] == "ACTIVE", "Issue uses expected borrower and server actor")
            loans[label] = issued["id"]
            if label.endswith("RETURNED"):
                staff.request("POST", f"/api/v1/loans/{issued['id']}/return", 200, "Prepare returned loan fixture", RETURN)
    save("fixtures.json", {"items": items, "loans": loans})
    for client, prefix in ((a, "A"), (b, "B")):
        client.get("/api/v1/items", purpose="Authenticated catalogue access")
        client.get("/api/v1/items/" + items["WORK"], purpose="Authenticated item detail")
        for state in ("ACTIVE", "RETURNED"):
            own = client.get("/api/v1/loans/" + loans[prefix + "-" + state], purpose="Own loan detail")
            require(own["borrowerId"] == (a_id if prefix == "A" else b_id), "Own borrower only")
    foreign = b.get("/api/v1/loans/" + loans["A-ACTIVE"], 404, "Foreign active loan hidden")
    b.get("/api/v1/loans/" + loans["A-RETURNED"], 404, "Foreign returned loan hidden")
    absent = b.get("/api/v1/loans/" + missing, 404, "Missing loan response equals foreign loan response")
    require(foreign == absent, "Foreign and absent loan bodies indistinguishable")
    b_ids = {loans["B-ACTIVE"], loans["B-RETURNED"]}
    for page in range(3):
        listing = b.get(f"/api/v1/loans?page={page}&size=1", purpose="Ownership applies to pages and totalElements")
        require(listing["totalElements"] == 2 and all(row["id"] in b_ids for row in listing["content"]), "No foreign rows or count leak")
        require(len(listing["content"]) == (1 if page < 2 else 0), "Expected page length")
    for state in ("ACTIVE", "RETURNED"):
        listing = b.get("/api/v1/loans?status=" + state, purpose="Ownership applies to status filter")
        require(listing["totalElements"] == 1 and {row["id"] for row in listing["content"]} == {loans["B-" + state]}, "Filtered list contains own expected loan")
    listing = b.get("/api/v1/loans?borrowerId=" + a_id, purpose="Client query cannot override principal ownership")
    require(listing["totalElements"] == 2 and {row["id"] for row in listing["content"]} == b_ids, "Query did not select another borrower")
    listing = staff.get("/api/v1/loans", purpose="STAFF sees all prepared loans")
    require(listing["totalElements"] == 4 and {row["id"] for row in listing["content"]} == set(loans.values()), "STAFF list has both borrowers")
    staff.get("/api/v1/loans/" + loans["B-ACTIVE"], purpose="STAFF reads another user's loan")
    a.get("/api/v1/students", 403, "USER cannot list students")
    for method, path, body in (
        ("POST", "/items", item_body("S12-ROLE-CONTROL")),
        ("PUT", "/items/" + items["WORK"], update_body(False)),
        ("POST", "/loans", loan_body(items["WORK"], a_id)),
        ("POST", "/loans/" + loans["A-ACTIVE"] + "/return", RETURN)):
        a.request(method, "/api/v1" + path, 403, "USER denied STAFF operation with valid CSRF/body", body)
    staff.request("POST", "/api/v1/items", 201, "Denied USER create left no inventory record", item_body("S12-ROLE-CONTROL"))
    work_path = "/api/v1/items/" + items["WORK"]
    work = staff.get(work_path, purpose="Denied USER update/issue left WORK available")
    require(work["issueAllowed"] and not work["occupied"] and work["available"], "Denied mutations left item available")
    own_active = a.get("/api/v1/loans/" + loans["A-ACTIVE"], purpose="Denied USER return left loan active")
    require(own_active["status"] == "ACTIVE", "Denied return had no effect")
    staff.request("PUT", work_path, 200, "Remove issue admission", update_body(False))
    staff.request("POST", "/api/v1/loans", 409, "Cannot issue inventory without admission", loan_body(items["WORK"], a_id))
    staff.request("PUT", work_path, 200, "Restore admission", update_body())
    changed = {**update_body(), "inventoryNumber": "S12-CHANGED"}
    staff.request("PUT", work_path, 409, "Inventory number immutable", changed)
    for body, label in ((loan_body(items["WORK"], staff_id), "STAFF cannot be borrower"),
                        ({**loan_body(items["WORK"], a_id), "issuedById": a_id}, "Reject client server-owned field"),
                        ({**loan_body(items["WORK"], a_id), "dueAt": "2000-01-01T00:00:00Z"}, "Reject past due date")):
        staff.request("POST", "/api/v1/loans", 400, label, body)
    issued = staff.request("POST", "/api/v1/loans", 201, "Controlled successful issue", loan_body(items["WORK"], a_id))
    require(issued["issuedById"] == staff_id and issued["borrowerId"] == a_id, "Server issue actor and borrower correct")
    work = staff.get(work_path)
    require(work["inventoryNumber"] == "S12-WORK" and work["occupied"] and not work["available"], "Occupied availability and immutable number")
    staff.request("POST", "/api/v1/loans", 409, "Sequential double issue rejected", loan_body(items["WORK"], b_id))
    return_path = "/api/v1/loans/" + issued["id"] + "/return"
    staff.request("POST", return_path, 400, "Return cannot assign server-owned actor", {**RETURN, "returnedById": a_id})
    require(a.get("/api/v1/loans/" + issued["id"])["status"] == "ACTIVE", "Rejected return left loan active")
    returned = staff.request("POST", return_path, 200, "Controlled successful return with admission removed", {**RETURN, "issueAllowed": False})
    require(returned["status"] == "RETURNED" and returned["returnedById"] == staff_id, "Return uses server actor")
    staff.request("POST", return_path, 409, "Repeated return rejected", {"returnedCondition": "attempt overwrite", "issueAllowed": True})
    require(staff.get("/api/v1/loans/" + issued["id"]) == returned, "Repeated return did not overwrite history")
    work = staff.get(work_path)
    require(not work["occupied"] and not work["issueAllowed"] and not work["available"] and work["conditionDescription"] == RETURN["returnedCondition"], "Return updated inventory consistently")
    staff.request("POST", "/api/v1/loans", 409, "Returned inventory without admission cannot be reissued", loan_body(items["WORK"], b_id))
    for path in ("/api/v1/items?size=0", "/api/v1/items/not-a-uuid", "/api/v1/loans?status=INVALID"):
        a.get(path, 400, "Invalid input returns controlled API error")
    old_session = next(cookie.value for cookie in a.jar if cookie.name == "JSESSIONID")
    a.request("POST", "/api/v1/auth/logout", 204, "Logout invalidates session", body=None)
    a.get("/api/v1/auth/me", 401, "Logged out client cannot read identity")
    stale = Client("logged-out USER A old cookie")
    stale.request("GET", "/api/v1/auth/me", 401, "Old JSESSIONID cannot restore logged-out session", headers={"Cookie": "JSESSIONID=" + old_session})
    for client in (b, staff):
        client.request("POST", "/api/v1/auth/logout", 204, "Invalidate remaining test session", body=None)
    finish_phase()


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    result = {"startedUtc": dt.datetime.now(dt.timezone.utc).isoformat(), "completed": False}
    exit_code = 1
    try:
        run()
        result["completed"] = True
        exit_code = 0
    except Exception as error:
        result["error"] = redact(str(error))
        print(redact(traceback.format_exc()), file=sys.stderr)
        if PHASE:
            try:
                save(PHASE + "-partial-alerts.json", api("alert", "view", "alerts", baseurl=BASE, start=0, count=10000))
                save(PHASE + "-partial-messages.json", api("core", "view", "messages", baseurl=BASE, start=0, count=10000))
            except Exception as export_error:
                result["partialExportError"] = redact(str(export_error))
    finally:
        result.update(finishedUtc=dt.datetime.now(dt.timezone.utc).isoformat(), phases=PHASES,
            requests=len(CASES), assertions=len(ASSERTIONS), failedAssertions=sum(not row["passed"] for row in ASSERTIONS), exitCode=exit_code,
            redaction="Passwords, API key, observed session cookies and CSRF tokens replaced; no unredacted session export is published")
        save("http-cases.json", CASES)
        save("assertions.json", ASSERTIONS)
        save("result.json", result)
    sys.exit(exit_code)
