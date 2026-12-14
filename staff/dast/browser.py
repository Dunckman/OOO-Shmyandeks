"""Firefox/WebDriver smoke test. Uses only Python stdlib and binaries in the pinned ZAP image."""
import base64
import hashlib
import json
import os
import pathlib
import platform
import re
import subprocess
import tempfile
import time
import traceback
import urllib.error
import urllib.request
import uuid
import zipfile

BASE = "http://staff.test:8080"
OUT = pathlib.Path("/evidence")
PASSWORD = os.environ["S12_ACCOUNT_PASSWORD"]
HTTP = urllib.request.build_opener(urllib.request.ProxyHandler({}))
CHECKS, STEPS = [], []
SESSION = None
REPORT = {"completed": False, "target": BASE, "CspEnforcementDisabled": False}

BACKGROUND = r'''
const entries = new Map();
function allowed(url) { return new URL(url).origin === "http://staff.test:8080"; }
browser.webRequest.onSendHeaders.addListener(d => {
  if (!allowed(d.url)) return;
  const headers = d.requestHeaders || [];
  entries.set(d.requestId, {id: d.requestId, url: d.url, method: d.method, time: d.timeStamp,
    hasCsrfHeader: headers.some(h => h.name.toLowerCase() === "x-csrf-token"),
    hasSessionCookie: headers.some(h => h.name.toLowerCase() === "cookie" && /JSESSIONID=/.test(h.value || ""))});
}, {urls: ["http://staff.test/*"]}, ["requestHeaders"]);
browser.webRequest.onHeadersReceived.addListener(d => {
  if (!allowed(d.url)) return;
  const row = entries.get(d.requestId) || {id: d.requestId, url: d.url, method: d.method, time: d.timeStamp};
  row.status = d.statusCode;
  const csp = (d.responseHeaders || []).find(h => h.name.toLowerCase() === "content-security-policy");
  if (csp) row.csp = csp.value;
  entries.set(d.requestId, row);
}, {urls: ["http://staff.test/*"]}, ["responseHeaders"]);
browser.webRequest.onErrorOccurred.addListener(d => {
  if (!allowed(d.url)) return;
  const row = entries.get(d.requestId) || {id: d.requestId, url: d.url, method: d.method, time: d.timeStamp};
  row.error = d.error;
  entries.set(d.requestId, row);
}, {urls: ["http://staff.test/*"]});
browser.runtime.onMessage.addListener(message => {
  if (message === "s12-network") return Promise.resolve([...entries.values()]);
});
'''
CONTENT = r'''
const violations = [], errors = [];
function publish() {
  if (!document.documentElement) return;
  document.documentElement.dataset.s12Audit = JSON.stringify({ready:true, violations, errors});
}
document.addEventListener("securitypolicyviolation", event => {
  violations.push({effectiveDirective:event.effectiveDirective, blockedURI:event.blockedURI,
    disposition:event.disposition, isTrusted:event.isTrusted, sourceFile:event.sourceFile, lineNumber:event.lineNumber});
  publish();
});
window.addEventListener("error", event => {
  if (event.message) errors.push({message:event.message, sourceFile:event.filename, lineNumber:event.lineno});
  publish();
});
window.addEventListener("unhandledrejection", () => { errors.push({message:"unhandledrejection"}); publish(); });
document.addEventListener("s12-read-network", () => {
  browser.runtime.sendMessage("s12-network").then(rows => {
    document.documentElement.dataset.s12Network = JSON.stringify(rows);
  });
});
new MutationObserver(publish).observe(document, {childList:true, subtree:true});
publish();
'''


def command(method, path, body=None):
    request = urllib.request.Request("http://127.0.0.1:4444" + path,
        data=None if body is None else json.dumps(body).encode(),
        headers={"Content-Type": "application/json"}, method=method)
    try:
        response = HTTP.open(request, timeout=60)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        data = json.load(response)
    value = data.get("value")
    if isinstance(value, dict) and "error" in value:
        raise RuntimeError(f"WebDriver {path}: {value['error']}: {value.get('message', '')}".replace(PASSWORD, "<redacted>"))
    return value


def execute(script, *args):
    return command("POST", f"/session/{SESSION}/execute/sync", {"script": script, "args": list(args)})


def wait(script, *args):
    deadline = time.monotonic() + 40
    while time.monotonic() < deadline:
        result = execute(script, *args)
        if result:
            return result
        time.sleep(0.2)
    raise TimeoutError("Browser condition timed out: " + script[:120])


def require(condition, label):
    CHECKS.append({"check": label, "passed": bool(condition)})
    if not condition:
        raise AssertionError(label)


def element(selector):
    return command("POST", f"/session/{SESSION}/element", {"using": "css selector", "value": selector})["element-6066-11e4-a52e-4f735466cecf"]


def click(selector):
    command("POST", f"/session/{SESSION}/element/{element(selector)}/click", {})


def fill(selector, value):
    target = element(selector)
    command("POST", f"/session/{SESSION}/element/{target}/clear", {})
    command("POST", f"/session/{SESSION}/element/{target}/value", {"text": value})


def operation(tag, name, status, body=None, params=None):
    selector = f"#operations-{tag}-{name}"
    if not execute("return document.querySelector(arguments[0]).classList.contains('is-open')", selector):
        click(selector + " .opblock-summary")
    wait("return document.querySelector(arguments[0] + ' .try-out__btn')", selector)
    if execute("return document.querySelector(arguments[0] + ' .try-out__btn').textContent.trim()", selector) == "Cancel":
        click(selector + " .try-out__btn")
        wait("return document.querySelector(arguments[0] + ' .try-out__btn').textContent.trim()==='Try it out'", selector)
    click(selector + " .try-out__btn")
    wait("const el=document.querySelector(arguments[0] + ' button.execute'); return el && !el.disabled && el.getBoundingClientRect().height>0;", selector)
    if body is not None:
        fill(selector + " textarea.body-param__text", json.dumps(body))
    for key, value in (params or {}).items():
        fill(selector + f' tr[data-param-name="{key}"] input', value)
    click(selector + " button.execute")
    wait("const el=document.querySelector(arguments[0] + ' .live-responses-table tbody .response-col_status'); return el && el.textContent.trim()===String(arguments[1]);", selector, status)
    STEPS.append({"operationId": name, "expectedStatus": status, "actualStatus": status, "input": "Swagger Try it out / Execute"})
    print(f"Swagger {name} -> {status}", flush=True)
    require(True, f"Swagger {name}: HTTP {status}")
    if status == 204:
        return None
    text = execute("const el=document.querySelector(arguments[0] + ' .live-responses-table .response-col_description pre'); return el ? el.textContent : '';", selector)
    return json.loads(text)


def audit():
    raw = execute("return document.documentElement.dataset.s12Audit || null")
    require(raw is not None, "Document-start CSP observer is present")
    return json.loads(raw)


def run():
    global SESSION
    with tempfile.TemporaryDirectory(prefix="s12-browser-") as temporary:
        work = pathlib.Path(temporary)
        archives = list(pathlib.Path("/zap/plugin").glob("webdriverlinux-release-*.zap"))
        addon = max(archives, key=lambda path: int(re.search(r"release-(\d+)", path.name)[1]))
        architecture = "arm64" if platform.machine() in ("aarch64", "arm64") else "64"
        driver_path = work / "geckodriver"
        with zipfile.ZipFile(addon) as bundle:
            driver_path.write_bytes(bundle.read(f"webdriver/linux/{architecture}/geckodriver"))
        driver_path.chmod(0o755)
        REPORT["driverVersion"] = subprocess.check_output([str(driver_path), "--version"], text=True).splitlines()[0]
        REPORT["driverSha256"] = hashlib.sha256(driver_path.read_bytes()).hexdigest()
        manifest = {"manifest_version": 2, "name": "S12 passive CSP observer", "version": "1.0",
            "browser_specific_settings": {"gecko": {"id": "s12-observer@example.invalid"}},
            "permissions": ["webRequest", "http://staff.test/*"], "background": {"scripts": ["background.js"]},
            "content_scripts": [{"matches": ["http://staff.test/*"], "js": ["content.js"], "run_at": "document_start"}]}
        extension = work / "observer.xpi"
        with zipfile.ZipFile(extension, "w") as package:
            for name, value in (("manifest.json", json.dumps(manifest)), ("background.js", BACKGROUND), ("content.js", CONTENT)):
                package.writestr(name, value)
                REPORT.setdefault("observerSourceSha256", {})[name] = hashlib.sha256(value.encode()).hexdigest()
        log_path = work / "geckodriver.txt"
        with log_path.open("w") as log:
            driver = subprocess.Popen([str(driver_path), "--host", "127.0.0.1", "--port", "4444", "--log", "error"], stdout=log, stderr=subprocess.STDOUT)
            try:
                deadline = time.monotonic() + 30
                while True:
                    try:
                        if command("GET", "/status")["ready"]:
                            break
                    except OSError:
                        if time.monotonic() > deadline:
                            raise
                    time.sleep(0.2)
                session = command("POST", "/session", {"capabilities": {"alwaysMatch": {"browserName": "firefox", "moz:firefoxOptions": {"args": ["-headless"], "prefs": {"network.proxy.type": 0}}}}})
                SESSION = session["sessionId"]
                REPORT["browserVersion"] = session["capabilities"]["browserVersion"]
                command("POST", f"/session/{SESSION}/timeouts", {"script": 30000, "pageLoad": 45000})
                command("POST", f"/session/{SESSION}/moz/addon/install", {"path": str(extension), "temporary": True})
                command("POST", f"/session/{SESSION}/url", {"url": BASE + "/swagger-ui/index.html"})
                wait("return window.ui && document.querySelectorAll('.opblock').length===14 && document.documentElement.dataset.s12Audit")
                REPORT["operations"] = execute("return [...document.querySelectorAll('.opblock')].map(el=>({method:el.querySelector('.opblock-summary-method').textContent,path:el.querySelector('.opblock-summary-path').textContent.trim()}))")
                require(len(REPORT["operations"]) == 14, "All 14 OpenAPI operations rendered")
                REPORT["appCss"] = execute("return {margin:getComputedStyle(document.body).margin,background:getComputedStyle(document.body).backgroundColor,helpPadding:getComputedStyle(document.querySelector('.staff-help')).paddingTop}")
                require(REPORT["appCss"] == {"margin": "0px", "background": "rgb(250, 250, 250)", "helpPadding": "18px"}, "External application stylesheet applied")
                OUT.joinpath("swagger-before-login.png").write_bytes(base64.b64decode(command("GET", f"/session/{SESSION}/screenshot")))
                operation("Auth", "login", 200, {"login": "s12-staff", "password": PASSWORD})
                me = operation("Auth", "getCurrentUser", 200)
                require(me["login"] == "s12-staff" and me["role"] == "STAFF", "Browser has real STAFF session")
                operation("Items", "listItems", 200)
                users = operation("Students", "listStudents", 200)
                borrower = next(row["id"] for row in users["content"] if row["login"] == "s12-user-a")
                item = operation("Items", "createItem", 201, {"inventoryNumber": "S12-BROWSER-" + uuid.uuid4().hex,
                    "name": "Browser CSP check", "conditionDescription": "Browser initial condition", "issueAllowed": True})
                loan = operation("Loans", "createLoan", 201, {"itemId": item["id"], "borrowerId": borrower,
                    "dueAt": "2099-01-01T00:00:00Z", "issuedCondition": "Browser issued snapshot"})
                require(loan["issuedById"] == me["id"], "Browser issue uses real server actor")
                returned = operation("Loans", "returnLoan", 200,
                    {"returnedCondition": "Browser return snapshot", "issueAllowed": False}, {"loanId": loan["id"]})
                require(returned["status"] == "RETURNED", "Swagger return completed")
                operation("Auth", "logout", 204)
                operation("Auth", "getCurrentUser", 401)
                baseline = audit()
                REPORT["normalUseAudit"] = baseline
                REPORT["styleElements"] = execute("return [...document.querySelectorAll('style')].map(el=>el.textContent)")
                require(baseline["ready"] and not baseline["violations"] and not baseline["errors"], "Normal Swagger use has no observed CSP or JavaScript errors")
                execute("document.dispatchEvent(new Event('s12-read-network')); return true")
                REPORT["network"] = json.loads(wait("return document.documentElement.dataset.s12Network || null"))
                writes = [row for row in REPORT["network"] if row["method"] == "POST"]
                require(len(writes) == 5 and all(row.get("hasCsrfHeader") and row.get("hasSessionCookie") for row in writes), "All five UI mutations sent session cookie and CSRF header")
                previous = 0
                for row in sorted(writes, key=lambda item: item["time"]):
                    require(any(entry["method"] == "GET" and entry["url"] == BASE + "/api/v1/auth/csrf" and previous < entry["time"] < row["time"] and entry.get("status") == 200 for entry in REPORT["network"]), "Original interceptor refreshed CSRF before " + row["url"].split("/api/v1/")[1])
                    previous = row["time"]
                page = next(row for row in REPORT["network"] if row["url"] == BASE + "/swagger-ui/index.html")
                require("default-src 'none'" in page.get("csp", "") and page.get("status") == 200, "Browser received enforcing CSP on Swagger document")
                REPORT["observedStyleHashes"] = ["sha256-" + base64.b64encode(hashlib.sha256(value.encode()).digest()).decode() for value in REPORT["styleElements"]]
                require(len(REPORT["observedStyleHashes"]) == 1 and "'" + REPORT["observedStyleHashes"][0] + "'" in page["csp"], "Only the measured Swagger logo CSS hash is allowed")
                execute("window.__s12InlineExecuted=false; const a=document.createElement('script'); a.textContent='window.__s12InlineExecuted=true'; document.body.append(a); const b=document.createElement('script'); b.src='http://s12-csp-probe.invalid/blocked.js'; document.body.append(b); const c=document.createElement('style'); c.textContent='body {background-color:rgb(1,2,3) !important}'; document.head.append(c); return true;")
                wait("const row=JSON.parse(document.documentElement.dataset.s12Audit); return row.violations.length>=3")
                probes = audit()["violations"]
                REPORT["intentionalProbeViolations"] = probes
                require(len(probes) == 3 and all(row["disposition"] == "enforce" and row["isTrusted"] for row in probes), "Three intentional probes blocked by browser enforcement")
                require(any(row["effectiveDirective"] == "style-src-elem" and row["blockedURI"] == "inline" for row in probes), "Inline style element was blocked")
                require(sum(row["effectiveDirective"] == "script-src-elem" for row in probes) == 2, "Inline and foreign script elements were blocked")
                require(any(row["effectiveDirective"] == "script-src-elem" and row["blockedURI"].startswith("http://s12-csp-probe.invalid") for row in probes), "Foreign script source was blocked")
                require(execute("return window.__s12InlineExecuted===false && getComputedStyle(document.body).backgroundColor !== 'rgb(1, 2, 3)'"), "Blocked script/style probes had no effect")
                REPORT["completed"] = True
            finally:
                if SESSION:
                    try:
                        command("DELETE", f"/session/{SESSION}")
                    except Exception:
                        pass
                driver.terminate()
                driver.wait(timeout=15)
                if not REPORT["completed"]:
                    print(log_path.read_text(encoding="utf-8", errors="replace")[-4000:].replace(PASSWORD, "<redacted>"))


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    try:
        run()
    except Exception as error:
        REPORT["error"] = str(error).replace(PASSWORD, "<redacted>")
        print(traceback.format_exc().replace(PASSWORD, "<redacted>"))
    REPORT.update(checks=CHECKS, steps=STEPS)
    OUT.joinpath("browser-result.json").write_text(json.dumps(REPORT, ensure_ascii=False, indent=2).replace(PASSWORD, "<redacted>") + "\n", encoding="utf-8")
    raise SystemExit(0 if REPORT["completed"] else 1)
