import http.cookiejar
import json
import os
import pathlib
import time
import urllib.error
import urllib.parse
import urllib.request

APP = "http://app:8080"
ZAP = "http://zap:8090"
OUTPUT = pathlib.Path("/evidence")
PASSWORD = os.environ["S12_ACCOUNT_PASSWORD"]
API_KEY = os.environ["S12_ZAP_API_KEY"]
SECRETS = {PASSWORD, API_KEY}
DIRECT = urllib.request.build_opener(urllib.request.ProxyHandler({}))

for name in ("no_proxy", "NO_PROXY"):
    os.environ.pop(name, None)


def zap(endpoint, **params):
    query = urllib.parse.urlencode({"apikey": API_KEY, **params})
    with DIRECT.open(f"{ZAP}/JSON/{endpoint}/?{query}", timeout=10) as response:
        result = json.load(response)
    if "code" in result:
        raise RuntimeError(f"ZAP did not complete {endpoint}: {result['code']}")
    return result


def start_phase():
    zap("core/action/newSession", name="", overwrite="true")
    zap("core/action/setMode", mode="safe")
    zap("context/action/newContext", contextName="staff-s12")
    zap("context/action/includeInContext", contextName="staff-s12",
        regex=r"http://app:8080/(?:health|api/v1/.*|swagger-ui/.*)")
    zap("context/action/setContextInScope", contextName="staff-s12", booleanInScope="true")
    zap("pscan/action/setScanOnlyInScope", onlyInScope="true")
    zap("pscan/action/setEnabled", enabled="true")


def save_report(phase):
    idle = 0
    for _ in range(60):
        empty = (zap("pscan/view/recordsToScan")["recordsToScan"] == "0"
                 and not zap("pscan/view/currentTasks")["currentTasks"])
        idle = idle + 1 if empty else 0
        if idle == 2:
            break
        time.sleep(2)
    else:
        raise RuntimeError(f"ZAP passive queue did not finish for {phase}")
    alerts = json.dumps(zap("alert/view/alerts", baseurl=APP), indent=2)
    for secret in SECRETS:
        alerts = alerts.replace(secret, "<redacted>")
    (OUTPUT / f"{phase}-alerts.json").write_text(alerts + "\n", encoding="utf-8")


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise RuntimeError("Unexpected redirect from the test app")


class Client:
    def __init__(self, actor, checks):
        self.actor = actor
        self.checks = checks
        self.cookies = http.cookiejar.CookieJar()
        self.http = urllib.request.build_opener(
            urllib.request.ProxyHandler({"http": ZAP}),
            urllib.request.HTTPCookieProcessor(self.cookies),
            NoRedirect(),
        )

    def request(self, path, expected, body=None, csrf=None):
        request = urllib.request.Request(APP + path)
        if body is not None:
            request.data = json.dumps(body).encode()
            request.add_header("Content-Type", "application/json")
            request.add_header("X-CSRF-TOKEN", csrf)
        method = request.get_method()
        try:
            response = self.http.open(request, timeout=30)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            status = response.status
            response_body = response.read()
            response_headers = response.headers
        self.checks.append({"actor": self.actor, "method": method, "path": path, "status": status})
        if status != expected:
            raise RuntimeError(f"{self.actor} {method} {path}: expected {expected}, got {status}")
        SECRETS.update(cookie.value for cookie in self.cookies)
        return response_body, response_headers

    def login(self, login, role):
        body, _ = self.request("/api/v1/auth/csrf", 200)
        csrf = json.loads(body)["token"]
        SECRETS.add(csrf)
        self.request("/api/v1/auth/login", 200, {"login": login, "password": PASSWORD}, csrf)
        body, _ = self.request("/api/v1/auth/me", 200)
        me = json.loads(body)
        if me["login"] != login or me["role"] != role:
            raise RuntimeError(f"Unexpected account for {self.actor}")
        self.checks[-1]["role"] = role


for attempt in range(30):
    try:
        version = zap("core/view/version")["version"]
        break
    except OSError:
        if attempt == 29:
            raise
        time.sleep(2)

checks = []
start_phase()
anon = Client("anonymous", checks)
anon.request("/health", 200)
anon.request("/api/v1/items", 401)
_, swagger_headers = anon.request("/swagger-ui/index.html", 200)
if not swagger_headers.get("Content-Security-Policy"):
    raise RuntimeError("Swagger response lacks Content-Security-Policy")
save_report("anon")

start_phase()
student = Client("student", checks)
student.login("s12-user", "USER")
student.request("/api/v1/items", 200)
student.request("/api/v1/students", 403)
staff = Client("staff", checks)
staff.login("s12-staff", "STAFF")
staff.request("/api/v1/students", 200)
save_report("auth")

result = {"zapVersion": version, "swaggerCsp": swagger_headers["Content-Security-Policy"], "requests": checks}
(OUTPUT / "checks.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
