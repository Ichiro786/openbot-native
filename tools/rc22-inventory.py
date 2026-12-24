"""Run from the Native root with v0.95.0 and android-v1.4.19 checkouts, including v0.92.0 tag."""
import re
import subprocess
import sys
from collections import Counter
from pathlib import Path

core, android = (Path(arg).resolve() for arg in sys.argv[1:])
groups = [
    ("Automation", "routine|workflow|calendar|proactive|attention|follow-?up|recap|webhook"),
    ("Integrations", "mcp|plugin|marketplace|connector|github|slack|telegram|discord|whatsapp|password-manager|bitwarden|onepassword|protonpass|sign-in-relay|skill|custom-agent|acp-registry|template|extension-sign-in|install-agent"),
    ("Browser", "browser|remote-screen|remote-desktop|viewer|client-computer|computer|takeover"),
    ("Voice", "voice|speech|spoken|meet"),
    ("Platform", "push|notification|shortcut|watch|car-play|wear|widget|live-activity|quick-actions|native-intent|share-files|incoming-share|app-lock|app-icon|composer-paste|content-capture|theme-snapshot"),
    ("Providers", "provider|model|fast-mode|speed|rate-limit|usage|credit|plan-limit|t3-code"),
    ("Memory", "memor"),
    ("Approvals", "vault|approval|prompt|question|section-form|pending-runtime"),
    ("Files", "storage|library|attachment|file|share[d-]|hosted-site|spreadsheet|dashboard|code-preview|image-gallery|workspace-directory"),
    ("Access", "auth|pair|session|login|invite|invitation|join|identity|compatibility|account|sign-in|server(s)?$|add-server|connected|incoming-link|^/v1/me$|team/"),
    ("Chat", "chat|conversation|thread|message|queue|interrupt|reaction|retry|unread|task|wait|turn|context|failure|background-work|channel.*/(commands|read)"),
    ("Workspace", "agent|bot|channel|folder|sidebar|pin|avatar|appearance|color|layout|search"),
]
def group(value):
    return next((key for key, pat in groups if re.search(pat, value, re.I)), "Administration")

def git(root, *args):
    return subprocess.check_output(["git", "-C", root, *args], text=True).splitlines()

for path, tag in [(core, "v0.95.0"), (android, "android-v1.4.19")]:
    if git(path, "rev-parse", "HEAD") != git(path, "rev-parse", tag + "^{}"):
        raise ValueError(f"Expected {tag} at {path}")

rows = []
def add(kind, name, source, extra="", decoder="", literal=""):
    rows.append((kind, group(name), name, str(source), extra or "-", decoder or "-", literal or "-"))

def argument(code, start):
    """Read one balanced TypeScript argument, leaving custom validators as named references."""
    stack = []
    quote = ""
    escape = False
    for i in range(start, len(code)):
        ch = code[i]
        if quote:
            if escape:
                escape = False
            elif ch == "\\":
                escape = True
            elif ch == quote:
                quote = ""
        elif ch in "'\"`":
            quote = ch
        elif ch in "([{":
            stack.append(ch)
        elif ch in ")]}":
            if not stack:
                return None
            stack.pop()
            if not stack and code[start] == "(":
                return code[start:i+1]
        elif ch == "," and not stack:
            return code[start:i].strip()
    return None


def request_decoder(code, offset, key):
    """Follow the named property in this file only. Never infer a schema from the route name."""
    groups = list(re.finditer(r"\bconst\s+(\w+)\s*=\s*\{", code[:offset]))
    if not groups or not key.isidentifier():
        return ""
    ref = groups[-1][1] + "." + key
    found = re.search(r"\[\s*" + re.escape(ref) + r"\s*,\s*adminRoute\(\s*", code)
    if not found:
        return ""
    arg = argument(code, found.end())
    if not arg:
        return ""
    at = code.count("\n", 0, found.start()) + 1
    if arg == "empty":
        arg = "{}"
    elif arg.isidentifier():
        decl = re.search(r"\bconst\s+" + re.escape(arg) + r"(?:\s*:\s*AdminDecoder)?\s*=\s*fields\(", code)
        if decl:
            body = argument(code, decl.end() - 1)
            if body and re.fullmatch(r"\([^;]*\)", body):
                arg += " " + body
    if "=>" in arg or len(arg) > 420:
        arg = "custom decoder"
    return "#" + str(at) + " " + " ".join(arg.split())


# Exact strings only, including the known /v1/ prefix used by Editors.
# Templates and concatenated path segments require manual review.
native_literals = {}
for module in ("app", "protocol"):
    for file in sorted(Path(module, "src/main/kotlin").rglob("*.kt")):
        for i, line in enumerate(file.read_text().splitlines(), 1):
            for token in re.findall(r'"((?:/v1/)?[a-z][a-z0-9/-]*)"', line):
                if token.startswith("/v1/") or "/" in token:
                    path = token if token.startswith("/") else "/v1/" + token
                    native_literals.setdefault(path, set()).add(file.name + "#" + str(i))

contracts = core / "packages/contracts/src"
paths = {}
for src in [contracts / "team-api-routes.ts", *sorted((contracts / "team-protocol").glob("*.ts"))]:
    if ".test." in src.name:
        continue
    code = src.read_text()
    # Literal paths and the REMOTE_SCREEN constant in the base route object.
    for match in re.finditer(r'["`]((?:/v1/|\$\{REMOTE_SCREEN\})[^"`\n]*)["`]', code):
        path = match[1].replace("${REMOTE_SCREEN}", "/v1/remote-screen")
        path = re.sub(r'\$\{segment\((\w+)\)\}', r'{\1}', path)
        path = path.replace("$" + "{sessionId}", "{sessionId}")
        prop = re.search(r"(\w+)\s*:\s*$", code[:match.start()].splitlines()[-1])
        key = prop[1] if prop else ""
        at = str(src.relative_to(core)) + "#" + str(code.count("\n", 0, match.start()) + 1)
        decoder = request_decoder(code, match.start(), key)
        if path not in paths or decoder and not paths[path][2]:
            paths[path] = (at, key if key.isidentifier() else "-", decoder)

for path, (source, key, decoder) in sorted(paths.items()):
    literals = ", ".join(sorted(native_literals.get(path, ())))
    add("Team", path, source, key, decoder, literals)
for f in sorted((core / "src/main/team-api").glob("route-*.ts")):
    if ".test." not in f.name:
        add("Handler", f.stem, f.relative_to(core))

app = "apps/mobile/src/app/"
def routes(ref):
    return {x[len(app):] for x in git(android, "ls-tree", "-r", "--name-only", ref, app) if x.endswith(".tsx")}
old, new = routes("v0.92.0"), routes("HEAD")
for route in sorted(old | new):
    add("Router" if route in new else "Removed", route, app+route,
        "new since 0.92" if route not in old else "0.92 only" if route not in new else "retained path")
model = "apps/mobile/src/features/workspace/model/workspace-types.ts"
code = (android/model).read_text()
start = code.index("export interface MobileWorkspaceContextValue {")
for field in re.finditer(r"^  (\w+)\??(?:\s*:|\()",code[start:code.index("\n}",start)], re.M):
    index = code.count("\n", 0, start + field.start())
    add("Workspace", field[1], model+"#"+str(index+1), code.splitlines()[index].strip())

modules = "apps/mobile/modules/"
for name in sorted({x[len(modules):].split("/")[0] for x in git(android,"ls-tree","-r","--name-only","HEAD",modules)
                    if "/android/src/main/java/" in x}):
    add("Module", name, modules + name + "/android")
add("Module", "wear", "apps/mobile/wear")
with Path("docs/RC22-INVENTORY.tsv").open("w") as file:
    print("Kind", "Review area", "Surface", "Upstream file#line", "Declaration or change", "Local adminRoute request decoder and line",
          "Native literal candidates incl. /v1/ prefix", sep="\t", file=file)
    for row in rows:
        print(*row, sep="\t", file=file)
print(Counter(row[0] for row in rows), "new", len(new-old), "removed", len(old-new))
