#!/usr/bin/env python3
"""Builds firebase/public/privacy.html from PRIVACY.md (the same text as on GitHub) and points the
pages' download links at the newest releases, so they are right even when a visitor's browser
cannot reach GitHub's API. Run from the repository root before `firebase deploy --only hosting`."""
import html, json, re, pathlib, urllib.request

root = pathlib.Path(__file__).resolve().parent.parent
md = (root / "PRIVACY.md").read_text(encoding="utf-8")

def inline(s):
    s = html.escape(s, quote=False)
    s = re.sub(r"`([^`]+)`", r"<code>\1</code>", s)
    s = re.sub(r"\*\*([^*]+)\*\*", r"<strong>\1</strong>", s)
    s = re.sub(r"\*([^*]+)\*", r"<em>\1</em>", s)
    s = re.sub(r"(https?://[^\s<)]+[^\s<).,])", r'<a href="\1">\1</a>', s)
    return s

out, in_list, in_english = [], False, False
for line in md.splitlines():
    if line.startswith("- "):
        if not in_list:
            out.append("<ul>"); in_list = True
        out.append(f"<li>{inline(line[2:])}</li>"); continue
    if in_list:
        out.append("</ul>"); in_list = False
    if line.startswith("# "):
        out.append(f"<h1>{inline(line[2:])}</h1>")
    elif line.startswith("## "):
        name = line[3:].strip().lower()  # "italiano", "english": the anchors the pages link to
        if name == "english":
            out.append('<section lang="en">'); in_english = True
        out.append(f'<h2 id="{html.escape(name)}">{inline(line[3:])}</h2>')
    elif line.strip():
        out.append(f"<p>{inline(line)}</p>")
if in_list:
    out.append("</ul>")
if in_english:
    out.append("</section>")

page = (root / "firebase" / "public" / "privacy.template.html").read_text(encoding="utf-8")
(root / "firebase" / "public" / "privacy.html").write_text(page.replace("{{BODY}}", "\n".join(out)), encoding="utf-8")

# ── Download links ──
PAGES = [root / "firebase" / "public" / p for p in ("index.html", "en/index.html")]
BASE = "https://github.com/Marianusus/LFly/releases/download/"
FILES = {
    "v": ["LFly-v{}-arm64.apk", "LFly-v{}.apk"],
    "desktop-v": ["LFly-{}-windows-x64-setup.exe", "LFly-{}-macos-arm64.dmg", "LFly-{}-x86_64.AppImage"],
}

def number(v):
    return [int(n) for n in v.split(".")]

try:
    with urllib.request.urlopen("https://api.github.com/repos/Marianusus/LFly/releases?per_page=30", timeout=20) as r:
        releases = [x for x in json.load(r) if not x["draft"] and not x["prerelease"]]
except OSError as e:
    releases = []
    print(f"Download links left as they are (GitHub did not answer: {e})")

for prefix, names in FILES.items():
    complete = [v for x in releases if (m := re.fullmatch(prefix + r"(\d+(?:\.\d+)+)", x["tag_name"])) and (v := m[1])
                and {n.format(v) for n in names} <= {a["name"] for a in x["assets"]}]
    if not complete:
        continue
    new = max(complete, key=number)
    for path in PAGES:
        text = path.read_text(encoding="utf-8")
        old = re.search(re.escape(BASE + prefix) + r"([\d.]+)/", text)[1]
        path.write_text(re.sub(rf"(?<![\d.]){re.escape(old)}(?!\.?\d)", new, text), encoding="utf-8")
    print(f"{prefix}{new}")
