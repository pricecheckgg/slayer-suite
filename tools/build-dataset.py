#!/usr/bin/env python3
"""Build the Slayer Suite monster dataset from the Old School RuneScape Wiki.

Reads every "Slayer task/<name>" page plus the monster pages they link to,
adds the monsters the wiki files under a task's Slayer category without
listing them on the task page, merges the hand-maintained overrides
(required items, finishing items, protection, style) and writes:

  src/main/resources/com/slayersuite/data/monsters.json
  DATA-ATTRIBUTION.md  (page list with revision ids, licence notice)
  tools/report.txt     (coverage report for the maintainer)

Every string is written as plain text. What could not be made plain, or was
left out on the way, is named in the report.

Only the Python standard library is used. Responses are cached under
tools/cache so a rebuild does not hit the wiki again; pass --refresh to
re-download. The wiki asks clients to send a descriptive User-Agent and to
keep request rates modest, which this script does (one request at a time
with a short pause).

Usage:  python3 tools/build-dataset.py [--refresh] [--limit N]
"""
import argparse
import collections
import datetime
import hashlib
import html
import json
import math
import os
import re
import sys
import time
import urllib.parse
import urllib.request

API = "https://oldschool.runescape.wiki/api.php"
UA = "slayer-suite-dataset-builder/1.0 (RuneLite plugin dataset; see the plugin README for contact)"
MASTERS = ["turael", "spria", "aya", "mazchna", "achtryn", "vannaka", "chaeldar", "konar", "nieve", "steve", "duradel", "kuradal", "krystilia", "mortimer"]

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CACHE = os.path.join(ROOT, "tools", "cache")
OUT_JSON = os.path.join(ROOT, "src", "main", "resources", "com", "slayersuite", "data", "monsters.json")
OUT_ATTR = os.path.join(ROOT, "DATA-ATTRIBUTION.md")
OUT_REPORT = os.path.join(ROOT, "tools", "report.txt")
OUT_BANKS = os.path.join(ROOT, "src", "main", "resources", "com", "slayersuite", "data", "banks.tsv")
OUT_MASTERS = os.path.join(ROOT, "src", "main", "resources", "com", "slayersuite", "data", "masters.tsv")
OUT_FAIRY = os.path.join(ROOT, "src", "main", "resources", "com", "slayersuite", "data", "fairy-codes.tsv")
OVERRIDES = os.path.join(ROOT, "tools", "overrides.json")
CORE_NAMES = os.path.join(ROOT, "tools", "runelite-task-names.txt")
TASK_ICONS = os.path.join(ROOT, "tools", "task-icons.txt")


# ---------------------------------------------------------------- fetching

def fetch(params, refresh=False):
    params = dict(params, format="json", formatversion="2")
    qs = urllib.parse.urlencode(sorted(params.items()))
    os.makedirs(CACHE, exist_ok=True)
    path = os.path.join(CACHE, hashlib.sha1(qs.encode()).hexdigest() + ".json")
    if not refresh and os.path.exists(path):
        with open(path) as f:
            return json.load(f)
    req = urllib.request.Request(API + "?" + qs, headers={"User-Agent": UA})
    data = None
    for attempt in range(4):
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                data = json.load(r)
            break
        except Exception as e:  # network hiccup: back off and retry
            if attempt == 3:
                raise
            time.sleep(2.0 * (attempt + 1))
    with open(path, "w") as f:
        json.dump(data, f)
    time.sleep(0.3)
    return data


def parse_page(title, refresh=False):
    """Return (resolved title, wikitext, revid) following redirects."""
    d = fetch({"action": "parse", "page": title, "prop": "wikitext|revid", "redirects": "1"}, refresh)
    if "error" in d:
        return None, None, None
    p = d["parse"]
    return p["title"], p["wikitext"], p.get("revid")


def list_task_pages(refresh=False):
    d = fetch({"action": "query", "list": "allpages", "apprefix": "Slayer task/", "aplimit": "500", "apfilterredir": "nonredirects"}, refresh)
    real = [p["title"] for p in d["query"]["allpages"] if p["title"] != "Slayer task/"]
    d = fetch({"action": "query", "list": "allpages", "apprefix": "Slayer task/", "aplimit": "500", "apfilterredir": "redirects"}, refresh)
    redirs = [p["title"] for p in d["query"]["allpages"]]
    mapping = {}
    for i in range(0, len(redirs), 50):
        chunk = redirs[i:i + 50]
        q = fetch({"action": "query", "titles": "|".join(chunk), "redirects": "1"}, refresh)
        for r in q["query"].get("redirects", []):
            mapping[r["from"]] = r["to"]
    return real, mapping


BUCKET_ROWS = 5000
STRIP_MARK_RE = re.compile("\x7f?'\"`UNIQ--.*?-QINU`\"'\x7f?")


def slayer_category_pages(refresh, report):
    """Every monster page by Slayer category, from the wiki's monster data (one row for each version of a monster).

    A task page's table lists the common variants only. The monster pages say for themselves which task they
    count for, and the wiki collects that in its data store; this reads it. Returns
    {category as norm(): (category, {page title: [monster names]})}."""
    rows, offset = [], 0
    while True:
        q = ("bucket('infobox_monster').select('page_name','page_name_sub','name','slayer_category')"
             ".where('slayer_category','!=',bucket.Null()).orderBy('page_name_sub','asc').limit(%d).offset(%d).run()" % (BUCKET_ROWS, offset))
        d = fetch({"action": "bucket", "query": q}, refresh)
        got = d.get("bucket") if isinstance(d, dict) else None
        if not isinstance(got, list):
            report.append("no Slayer category list from the wiki: %s" % (d.get("error") if isinstance(d, dict) else d))
            print("WARNING: the wiki gave no Slayer category list; monsters the task pages do not list are missing", file=sys.stderr)
            return {}
        rows.extend(got)
        if len(got) < BUCKET_ROWS:
            break
        offset += BUCKET_ROWS
    out = {}
    for r in rows:
        # the data store keeps a rendered {{sic}} as the text "[sic]"
        page, name = r.get("page_name"), one_line(re.sub(r"\s*\[sic\]", "", r.get("name") or ""))
        if not page:
            continue
        for c in r.get("slayer_category") or []:
            c = one_line(STRIP_MARK_RE.sub("", c))
            if not c or c.lower() in ("no", "none", "bosses"):
                continue
            names = out.setdefault(norm(c), (c, {}))[1].setdefault(page, [])
            if name and name not in names:
                names.append(name)
    return out


# ---------------------------------------------------------------- wikitext helpers

def split_top(text, sep="|"):
    """Split at sep occurring outside {{ }} and [[ ]]."""
    parts, depth, cur, i, n = [], 0, [], 0, len(text)
    while i < n:
        two = text[i:i + 2]
        if two in ("{{", "[["):
            depth += 1
            cur.append(two)
            i += 2
            continue
        if two in ("}}", "]]"):
            depth -= 1
            cur.append(two)
            i += 2
            continue
        if depth <= 0 and text.startswith(sep, i):
            parts.append("".join(cur))
            cur = []
            i += len(sep)
            continue
        cur.append(text[i])
        i += 1
    parts.append("".join(cur))
    return parts


def find_templates(text, name=None, deep=False):
    """Return the full text of each top-level {{...}} template, optionally filtered by name.
    With deep=True, templates nested inside other templates (Multi Infobox, Switch infobox) are returned too."""
    out, i, n = [], 0, len(text)
    while True:
        j = text.find("{{", i)
        if j < 0:
            break
        depth, p = 0, j
        while p < n:
            if text.startswith("{{", p):
                depth += 1
                p += 2
                continue
            if text.startswith("}}", p):
                depth -= 1
                p += 2
                if depth == 0:
                    break
                continue
            p += 1
        tpl = text[j:p]
        tname = split_top(tpl[2:-2])[0].strip().lower()
        if name is None or tname == name.lower():
            out.append(tpl)
        if deep and len(tpl) > 4:
            out.extend(find_templates(tpl[2:-2], name, True))
        i = p if p > j else j + 2
    return out


def template_params(tpl):
    parts = split_top(tpl[2:-2])
    name = parts[0].strip()
    params, positional = {}, []
    for part in parts[1:]:
        kv = split_top(part, "=")
        if len(kv) >= 2:
            params[kv[0].strip().lower()] = "=".join(kv[1:]).strip()
        else:
            positional.append(part.strip())
    return name, params, positional


# Stands in for a value the wiki works out when it shows the page (a live price). It never reaches the output:
# a note that holds one is left out, anywhere else it is dropped.
LIVE = "\ufffc"
# Footnotes, citations and markers: they show as a small superscript on the wiki, never as running text.
SILENT_TEMPLATES = {"refn", "efn", "namedref", "note", "fact", "boostable", "main", "map", "^"}
# Wrappers: the text is their first parameter.
WRAPPER_TEMPLATES = {"nowrap", "sic"}
LIST_TEMPLATES = {"plainlist", "flatlist", "ubl", "unbulleted list", "hlist"}
LINK_TEMPLATES = {"plink", "plinkt", "plinkp", "ilink"}
LIVE_TEMPLATES = {"gep", "geprice"}
ORDINALS = {1: "1st", 2: "2nd", 3: "3rd"}
# Templates met that nothing above renders; they go to the report so a new one is noticed.
UNRENDERED = collections.Counter()
# Notes left out because they hold a live value.
LEFT_OUT = []


def floor_words(params, pos):
    """A {{FloorNumber}} as the wiki words it in British use: ground floor, 1st floor, 2nd floor."""
    v = params.get("uk")
    us = params.get("us")
    if v is None and us is not None and re.fullmatch(r"\s*-?\d+\s*", us):
        v = str(int(us) - 1)
    if v is None and pos:
        v = pos[0]
    if v is None or not re.fullmatch(r"\s*-?\d+\s*", v):
        return ""
    n = int(v)
    if n == 0:
        return "ground floor"
    if n < 0:
        return "basement" if n == -1 else "basement level %d" % -n
    return ORDINALS.get(n, "%dth" % n) + " floor"


def render_template(tpl):
    """A template as the words it shows. One that is not known renders to nothing, so its parameters cannot leak into text."""
    name, params, pos = template_params(tpl)
    n = re.sub(r"\s+", " ", name.replace("_", " ")).strip().lower()
    if n.startswith("template:"):
        n = n[9:].strip()
    if n in ("yes", "no", "partial", "maybe"):
        return name.capitalize()
    if n == "scp":
        # a skill icon with its level; without a level it is the icon alone
        return " ".join(pos[:2]) if len(pos) >= 2 and pos[1] else ""
    if n in LINK_TEMPLATES:
        return params.get("txt", pos[0] if pos else "")
    if n == "floornumber":
        return floor_words(params, pos)
    if n == "fairycode":
        return "fairy ring " + (pos[0] if pos else "")
    if n in SILENT_TEMPLATES or n.startswith("cite"):
        return ""
    if n in WRAPPER_TEMPLATES:
        return pos[0] if pos else ""
    if n in LIST_TEMPLATES:
        return "\n" + "\n".join(p for p in pos if p) + "\n"
    if n == "na":
        return pos[0] if pos else ""
    if n in LIVE_TEMPLATES:
        return LIVE
    if n == "coins":
        return pos[0] if pos else ""
    UNRENDERED[n] += 1
    return ""


# ---------------------------------------------------------------- banks and Slayer masters

# Slayer master NPC pages and the id the game's task tables use for their task list (-1: not in the tables we read).
MASTER_PLACES = {"Vannaka": "Edgeville Dungeon", "Steve": "Tree Gnome Stronghold"}
SLAYER_MASTERS = [
    ("Turael", 1), ("Aya", 1), ("Spria", -1), ("Mazchna", 2), ("Achtryn", 2), ("Vannaka", 3), ("Chaeldar", 4),
    ("Duradel", 5), ("Kuradal", 5), ("Nieve", 6), ("Steve", 6), ("Krystilia", 7), ("Konar quo Maten", 8), ("Mortimer", 10),
]


def map_centre(tpl):
    """(x, y, plane) from a {{Map|...}} template: x=/y= params, "x,y" points (polygon or rectangle: their centre), or x:..,y:.."""
    name, params, pos = template_params(tpl)
    plane = int(params.get("plane", "0") or 0) if params.get("plane", "0").strip().lstrip("-").isdigit() else 0
    if params.get("x", "").strip().isdigit() and params.get("y", "").strip().isdigit():
        return int(params["x"]), int(params["y"]), plane
    pts = []
    for p in pos:
        m = re.fullmatch(r"\s*(\d+)\s*,\s*(\d+)\s*", p)
        if m:
            pts.append((int(m.group(1)), int(m.group(2))))
        m = re.fullmatch(r"\s*x:\s*(\d+)\s*,\s*y:\s*(\d+)\s*", p)
        if m:
            pts.append((int(m.group(1)), int(m.group(2))))
    if not pts:
        return None
    return round(sum(x for x, _ in pts) / len(pts)), round(sum(y for _, y in pts) / len(pts)), plane


def clean_requirement(cell):
    """The requirements cell as plain words: quest names, 'Farming 85' for a skill template, nothing for None."""
    s = one_line(cell)
    return "" if s.lower() in ("", "none", "-") else s


def build_fairy_codes(refresh, sources, report):
    """fairy-codes.tsv: every fairy ring code with the ring's tile and where it is, from the wiki's Fairy ring page."""
    title, text, rev = parse_page("Fairy ring", refresh)
    if not text:
        report.append("no Fairy ring page")
        return
    sources.append((title, rev))
    rows = []
    for m in re.finditer(r'\|-\s*id="([A-Z]{3})"\s*\n(.*?)(?=\n\|-|\n\|\})', text, re.S):
        code, body = m.group(1), m.group(2)
        xy = re.search(r"\{\{Map\|[^}]*?(\d{4}),(\d{4})[^}]*\}\}", body)
        if not xy:
            report.append(f"fairy ring {code} without coordinates")
            continue
        cells = [c.strip() for c in re.split(r"\n\|", "\n" + body) if c.strip()]
        place = cells[2] if len(cells) > 2 else ""
        place = re.sub(r"\[\[([^\]|]+)(?:\|[^\]]*)?\]\]", r"\1", place)
        place = re.sub(r"\{\{[^}]*\}\}", "", place).replace("''", "")
        place = re.sub(r"<[^>]+>", "", place).strip(" .:")
        rows.append((code, int(xy.group(1)), int(xy.group(2)), place))
    with open(OUT_FAIRY, "w") as f:
        f.write("# code\tx\ty\tplace   (Old School RuneScape Wiki, Fairy ring; CC BY-NC-SA 3.0)\n")
        for r in sorted(rows):
            f.write("\t".join(str(v) for v in r) + "\n")
    report.append(f"fairy ring codes: {len(rows)}")


def build_travel_points(refresh, sources, report):
    """banks.tsv from the wiki's list of banks (full banks and chests only) and masters.tsv from each Slayer master's page."""
    title, text, rev = parse_page("List of banks", refresh)
    banks = []
    if text:
        sources.append((title, rev))
        heads = [(m.start(), m.group(2).strip()) for m in re.finditer(r"^(=+)\s*(.+?)\s*\1\s*$", text, re.M)]
        body = ""
        for i, (pos, h) in enumerate(heads):
            if h == "Banks and chests":
                body = text[pos:heads[i + 1][0] if i + 1 < len(heads) else len(text)]
        for row in body.split("|-"):
            maps = find_templates(row, "Map")
            if not maps:
                continue
            centre = map_centre(maps[0])
            if centre is None:
                report.append(f"bank without coordinates: {row.strip()[:60]}")
                continue
            cells = [c.strip() for c in re.split(r"\n\|", "\n" + row) if c.strip()]
            name = one_line(template_params(maps[0])[1].get("name", ""))
            if not name or name == "name":
                name = one_line(cells[0]) if cells else "Bank"
            members = "yes" if re.search(r"\{\{Members\|Yes\}\}", row, re.I) else "no"
            req = clean_requirement(cells[-1]) if len(cells) >= 6 else ""
            if "classification" in req.lower() or not name:
                continue
            banks.append((name, centre[0], centre[1], centre[2], members, req))
    else:
        report.append("no List of banks page")
    masters = []
    for npc, master_id in SLAYER_MASTERS:
        title, text, rev = parse_page(npc, refresh)
        if not text:
            report.append(f"no page for Slayer master {npc}")
            continue
        sources.append((title, rev))
        maps = find_templates(text, "Map", deep=True)
        centre = map_centre(maps[0]) if maps else None
        if centre is None:
            report.append(f"no map coordinates for Slayer master {npc}")
            continue
        loc = re.search(r"\|\s*location\s*=\s*([^\n]+)", text)
        place = first_link(loc.group(1)) or one_line(loc.group(1)) if loc else ""
        place = re.sub(r"\s*\(location\)", "", place).strip()
        place = MASTER_PLACES.get(npc, place) if not place else place
        masters.append((npc, centre[0], centre[1], centre[2], master_id, place))
    with open(OUT_BANKS, "w") as f:
        f.write("# name\tx\ty\tplane\tmembers\trequirement   (Old School RuneScape Wiki, List of banks; CC BY-NC-SA 3.0)\n")
        for b in banks:
            f.write("\t".join(str(v) for v in b) + "\n")
    with open(OUT_MASTERS, "w") as f:
        f.write("# npc\tx\ty\tplane\tmasterId\tplace   (Old School RuneScape Wiki NPC pages; CC BY-NC-SA 3.0)\n")
        for m in masters:
            f.write("\t".join(str(v) for v in m) + "\n")
    report.append(f"travel points: {len(banks)} banks, {len(masters)} Slayer masters")


# ---------------------------------------------------------------- drop tables

def balanced_end(text, j):
    """Index just past the }} closing the template that starts at text[j], or -1."""
    depth, p, n = 0, j, len(text)
    while p < n:
        if text.startswith("{{", p):
            depth += 1
            p += 2
            continue
        if text.startswith("}}", p):
            depth -= 1
            p += 2
            if depth == 0:
                return p
            continue
        p += 1
    return -1


def num_text(v):
    """A number as plain decimal text (no exponent), so it can go back into an expression."""
    if v is None:
        return ""
    if float(v).is_integer():
        return str(int(v))
    return ("%.15f" % v).rstrip("0").rstrip(".")


def to_number(s):
    try:
        return float(s.strip().replace(",", ""))
    except (ValueError, AttributeError):
        return None


def eval_expr(s):
    """A MediaWiki #expr body: + - * / ^, brackets, floor() and ceil(), and a trailing 'round N'."""
    s = s.strip()
    digits = None
    m = re.match(r"^(.*?)\s+round\s+(-?\d+)\s*$", s, re.S)
    if m:
        s, digits = m.group(1), int(m.group(2))
    s = s.replace("^", "**")
    if not re.fullmatch(r"[\d\s.+\-*/()]*", re.sub(r"\b(floor|ceil)\b", "", s)):
        return None
    try:
        v = eval(s, {"__builtins__": {}}, {"floor": math.floor, "ceil": math.ceil})
    except Exception:
        return None
    if not isinstance(v, (int, float)):
        return None
    return float(round(v, digits)) if digits is not None else float(v)


def expand(s, variables):
    """Replaces {{#var:x}} with the page's value and evaluates {{#expr:...}} innermost first."""
    for _ in range(20):
        before = s
        s = re.sub(r"\{\{#var:\s*([^{}|]+?)\s*\}\}", lambda m: num_text(variables.get(m.group(1).strip().lower())) if m.group(1).strip().lower() in variables else m.group(0), s)
        s = re.sub(r"\{\{#expr:([^{}]*)\}\}", lambda m: num_text(eval_expr(m.group(1))) if eval_expr(m.group(1)) is not None else m.group(0), s)
        if s == before:
            break
    return s


def page_vars(text):
    """{{#vardefine:name|value}} on a page, evaluated in order; drop tables use them for herb and seed rates."""
    variables = {}
    for m in re.finditer(r"\{\{#vardefine:\s*([^|{}]+?)\s*\|", text):
        end = balanced_end(text, m.start())
        if end < 0:
            continue
        v = to_number(expand(text[m.end():end - 2], variables))
        if v is not None:
            variables[m.group(1).strip().lower()] = v
    return variables


def brimstone_rate(level, bonus):
    """Template:Brimstone rarity: the key's rate from the monster's combat level (0.8x denominator with the diary bonus)."""
    if level >= 350:
        base = 50
    elif level >= 100:
        base = 120 - math.floor(0.2 * level)
    else:
        base = 100 + math.floor(0.2 * (level - 100) ** 2)
    d = math.floor(base * (0.8 if bonus else 1))
    return 1.0 / d if d > 0 else None


def fmt_ratio(a, b):
    def f(x):
        return str(int(x)) if float(x).is_integer() else ("%.1f" % x).rstrip("0").rstrip(".")
    return f(a) + "/" + f(b)


def parse_rarity(raw, variables):
    """(display text, probability or None) for a DropsLine rarity cell."""
    r = raw.strip()
    if not r:
        return "", None
    if r.lower() == "always":
        return "Always", 1.0
    if re.match(r"^\{\{\s*brimstone rarity\s*\|", r, re.I):
        name, params, pos = template_params(r)
        lvl = to_number(expand(pos[0], variables)) if pos else None
        if lvl is None:
            return "", None
        p = brimstone_rate(lvl, params.get("bonus", "").strip().lower() == "yes")
        return (fmt_ratio(1, round(1 / p)), p) if p else ("", None)
    s = expand(r, variables).replace(",", "").replace("~", "").strip()
    m = re.fullmatch(r"(\d+(?:\.\d+)?)\s*/\s*(\d+(?:\.\d+)?)", s)
    if m:
        a, b = float(m.group(1)), float(m.group(2))
        if a <= 0 or b <= 0:
            return s, None
        return fmt_ratio(a, b), min(1.0, a / b)
    if re.fullmatch(r"[A-Za-z ]+", s):
        return s.strip().capitalize(), None
    return "", None


DROP_MAX_P = 1.0 / 16
HEADING_RE = re.compile(r"^(=+)\s*(.+?)\s*\1\s*$", re.M)


def parse_drops(text):
    """The rare drops a monster page lists: name, quantity, rarity as shown, probability per kill, and where it applies.

    Rows under a rare or gem drop table heading are left out (those items are not what a player waits on at this
    monster), and only rates of 1/16 or rarer are kept, so the record stays small. Rows that apply on some tasks
    only are tagged: Brimstone keys (Konar), Wilderness Slayer tertiaries (Krystilia), Catacombs tertiaries."""
    if not text or "DropsLine" not in text:
        return []
    variables = page_vars(text)
    headings = [(m.start(), m.group(2).lower()) for m in HEADING_RE.finditer(text)]
    out, seen = [], set()
    for m in re.finditer(r"\{\{\s*DropsLine\s*\|", text):
        end = balanced_end(text, m.start())
        if end < 0:
            continue
        name, params, pos = template_params(text[m.start():end])
        item = one_line(params.get("name", ""))
        if not item or item.lower() in ("nothing", "coins"):
            continue
        heading = ""
        for pos_h, h in headings:
            if pos_h < m.start():
                heading = h
        if "rare drop table" in heading or "gem drop table" in heading or "rare and gem" in heading:
            continue
        where = None
        if "wilderness" in heading and "tertiary" in heading:
            where = "wilderness"
        elif "catacombs" in heading:
            where = "catacombs"
        elif "superior" in heading:
            where = "superior"
        if item.lower() == "brimstone key":
            where = "konar"
        shown, p = parse_rarity(params.get("rarity", ""), variables)
        if p is None or p > DROP_MAX_P:
            continue
        rolls = to_number(params.get("rolls", "")) if params.get("rolls") else None
        if rolls and rolls > 1 and p < 1:
            p = 1 - (1 - p) ** rolls
            shown += " x%d" % int(rolls)
        key = (norm(item), where)
        if key in seen:
            continue
        seen.add(key)
        row = {"name": item, "rarity": shown, "p": round(p, 9)}
        qty = one_line(params.get("quantity", ""))
        if qty and qty != "1":
            row["qty"] = qty
        if where:
            row["where"] = where
        out.append(row)
    out.sort(key=lambda r: r["p"])
    return out


REF_RE = re.compile(r"<ref\b[^>]*/>|<ref\b[^>]*>.*?</ref\s*>", re.S | re.I)
# Tags whose content is not text of the page: galleries, maps, code.
HIDDEN_RE = re.compile(r"<(gallery|imagemap|mapframe|maplink|math|score|syntaxhighlight|timeline)\b[^>]*>.*?</\1\s*>", re.S | re.I)
BREAK_RE = re.compile(r"</?\s*(?:br|li|p|div|tr)\b[^>]*>", re.I)
TAG_RE = re.compile(r"</?[A-Za-z][^<>]*>")
INNER_LINK_RE = re.compile(r"\[\[([^\[\]]*)\]\]")
# The client's fonts have no en dash, no curly quotes and no thin space. They show as a blank box, so the plain ones go out.
PLAIN_CHARS = {
    0x2010: "-", 0x2011: "-", 0x2012: "-", 0x2013: "-", 0x2212: "-",
    0x2018: "'", 0x2019: "'", 0x201C: '"', 0x201D: '"',
    0x00A0: " ", 0x2002: " ", 0x2003: " ", 0x2007: " ", 0x2009: " ", 0x200A: " ", 0x202F: " ",
    0x200B: None, 0x200C: None, 0x200D: None, 0x2060: None, 0xFEFF: None, 0x00AD: None,
}


def link_text(m):
    inner = m.group(1)
    target = inner.split("|", 1)[0].strip()
    if re.match(r"(File|Image|Category)\s*:", target, re.I):
        return ""
    return inner.split("|", 1)[1] if "|" in inner else inner.lstrip(":")


def plain(s):
    """Wikitext as the words a reader sees, lines kept. May hold the LIVE mark."""
    if s is None:
        return ""
    s = re.sub(r"<!--.*?-->", "", s, flags=re.S)
    s = REF_RE.sub("", s)
    s = HIDDEN_RE.sub("", s)
    for _ in range(10):
        tpls = find_templates(s)
        if not tpls:
            break
        for tpl in tpls:
            if balanced_end(tpl, 0) != len(tpl):
                # never closed: keep the words, lose the braces
                s = s.replace(tpl, tpl[2:], 1)
            else:
                s = s.replace(tpl, render_template(tpl), 1)
    s = s.replace("{{", "").replace("}}", "")
    # innermost links first, so a file link with links in its caption goes as a whole
    for _ in range(6):
        t = INNER_LINK_RE.sub(link_text, s)
        if t == s:
            break
        s = t
    s = s.replace("[[", "").replace("]]", "")
    s = re.sub(r"\[https?://[^\s\]]+\s+([^\]]*)\]", r"\1", s)
    s = re.sub(r"\[https?://[^\s\]]+\]", "", s)
    s = re.sub(r"'{2,}", "", s)
    s = BREAK_RE.sub("\n", s)
    s = TAG_RE.sub("", s)
    s = html.unescape(s).translate(PLAIN_CHARS)
    s = re.sub(r"[ \t\r\f\v]+", " ", s)
    return "\n".join(ln.strip() for ln in s.split("\n")).strip()


def tidy(s):
    """Repairs what a dropped template or footnote leaves behind: empty brackets, a space before a comma."""
    s = re.sub(r"\(\s+", "(", s)
    s = re.sub(r"\s+\)", ")", s)
    s = re.sub(r"\(\)", "", s)
    s = re.sub(r" +([,;.!?])(?=\s|$)", r"\1", s)
    s = re.sub(r",(?:\s*,)+", ",", s)
    s = re.sub(r"  +", " ", s)
    return s.strip(" ,;")


def strip_markup(s):
    """Wikitext as plain text. Line breaks of the source are kept, each line tidied."""
    return "\n".join(tidy(ln) for ln in plain(s).replace(LIVE, "").split("\n")).strip()


def join_lines(text):
    """Lines and list items as one line: a comma between them, unless the line before already ends a clause."""
    out = ""
    for ln in text.split("\n"):
        ln = tidy(ln.strip().lstrip("*#:;").strip())
        if not ln:
            continue
        if not out:
            out = ln
        elif out[-1] in ",;:.!?":
            out += " " + ln
        else:
            out += ", " + ln
    return tidy(out)


def one_line(s):
    """Wikitext as one line of plain text, for a name, an amount or any other single value."""
    return join_lines(plain(s).replace(LIVE, ""))


def place_name(s):
    """A place as named on the wiki, without the floor: the floor is kept as a number, and a name must not change with it."""
    s = s or ""
    for tpl in find_templates(s, "FloorNumber"):
        s = s.replace(tpl, "")
    return one_line(s)


def page_links(s):
    """(page title, shown text) of every link in the text; files, images and categories left out."""
    out = []
    for m in re.finditer(r"\[\[([^\]|]*)(?:\|([^\]]*))?\]\]", s or ""):
        t = m.group(1).strip().lstrip(":")
        if not t or re.match(r"(File|Image|Category)\s*:", t, re.I):
            continue
        page = t.split("#")[0].strip()
        if page:
            out.append((page, one_line(m.group(2)) if m.group(2) else page))
    return out


def first_link(s):
    links = page_links(s)
    return links[0][0] if links else None


def first_number(s):
    m = re.search(r"\d[\d,]*(?:\.\d+)?", s or "")
    if not m:
        return None
    try:
        v = float(m.group(0).replace(",", ""))
    except ValueError:
        return None
    return int(v) if v.is_integer() else v


def top_lines(text):
    """The lines of a cell, split only outside templates, so a list template or a map stays whole."""
    out, depth, start, i, n = [], 0, 0, 0, len(text)
    while i < n:
        two = text[i:i + 2]
        if two == "{{":
            depth += 1
            i += 2
            continue
        if two == "}}":
            depth -= 1
            i += 2
            continue
        if text[i] == "\n" and depth <= 0:
            out.append(text[start:i])
            start = i + 1
        i += 1
    out.append(text[start:])
    return out


def bullet_lines(cell, clean=None):
    """One plain line per list item or line of a table cell. A line that holds a live value is left out and reported."""
    text = REF_RE.sub("", re.sub(r"<!--.*?-->", "", cell or "", flags=re.S))
    out = []
    for line in top_lines(text):
        t = line.strip().lstrip("*#").strip()
        if not t:
            continue
        if clean is not None:
            t = clean(t)
        else:
            p = plain(t)
            if LIVE in p:
                LEFT_OUT.append(join_lines(p.replace(LIVE, "...")))
                continue
            t = join_lines(p)
        if t:
            out.append(t)
    return out


def yesno(cell):
    low = (cell or "").lower()
    if "{{yes" in low:
        return True
    if "{{no" in low:
        return False
    return None


# ---------------------------------------------------------------- tables

def table_lines(tbl):
    """Split a wikitable into logical lines starting with |, ! or {| at depth 0."""
    lines, depth, start, i, n = [], 0, 0, 0, len(tbl)
    while i < n:
        if tbl.startswith("{{", i) or tbl.startswith("[[", i):
            depth += 1
            i += 2
            continue
        if tbl.startswith("}}", i) or tbl.startswith("]]", i):
            depth -= 1
            i += 2
            continue
        if tbl[i] == "\n" and depth <= 0 and i + 1 < n and tbl[i + 1] in "|!":
            lines.append(tbl[start:i])
            start = i + 1
        i += 1
    lines.append(tbl[start:])
    return lines


def clean_header(h):
    h = h.strip()
    if "|" in h and "[[" not in h.split("|")[0] and "{{" not in h.split("|")[0]:
        h = h.split("|", 1)[1]
    return re.sub(r"\s+", " ", strip_markup(h)).strip().lower()


def cell_content(c):
    """A table cell without its attributes. As the wiki reads it: on the cell's first line, what stands before
    the first single pipe is attributes (style, a sort value, or junk it drops), unless a link is in it."""
    first, nl, rest = c.partition("\n")
    parts = split_top(first, "|")
    if len(parts) > 1 and "[[" not in parts[0]:
        first = "|".join(parts[1:])
    return first + nl + rest


def parse_table(tbl):
    header, rows, cur = [], [], []
    for ln in table_lines(tbl):
        if ln.startswith("{|") or ln.startswith("|}") or ln.startswith("|+"):
            continue
        if ln.startswith("|-"):
            if cur:
                rows.append(cur)
            cur = []
            continue
        if ln.startswith("!"):
            for h in split_top(ln[1:], "!!"):
                header.append(clean_header(h))
            continue
        if ln.startswith("|"):
            body = ln[1:]
            for c in split_top(body, "||"):
                cur.append(cell_content(c))
    if cur:
        rows.append(cur)
    return header, rows


def all_tables(text):
    out = []
    for m in re.finditer(r"^\{\|", text, re.M):
        end = text.find("\n|}", m.start())
        if end < 0:
            continue
        out.append(parse_table(text[m.start():end + 3]))
    return out


def col(header, *names):
    for i, h in enumerate(header):
        for nm in names:
            if h == nm or h.startswith(nm):
                return i
    return None


def region_id(x, y):
    return ((x >> 6) << 8) | (y >> 6)


COORD = r"(\d+(?:\.\d+)?)"
PLAIN_PIN_RE = re.compile(r"\s*" + COORD + r"\s*,\s*" + COORD)
XY_PIN_RE = re.compile(r"x\s*[:=]\s*" + COORD + r"\s*,\s*y\s*[:=]\s*" + COORD)


def map_points(params, pos):
    """The pins of a {{Map}} or a {{LocLine}}, in the order written. The wiki writes a pin two ways, "3421,10153" and
    "x:3421,y:10153", often both in one template, and a lone pin as x= and y=. Reading one way only loses the rest."""
    pts = []
    for item in pos:
        m = PLAIN_PIN_RE.match(item)
        if m:
            pts.append((int(float(m.group(1))), int(float(m.group(2)))))
            continue
        for m in XY_PIN_RE.finditer(item):
            pts.append((int(float(m.group(1))), int(float(m.group(2)))))
    for v in params.values():
        for m in XY_PIN_RE.finditer(v):
            pts.append((int(float(m.group(1))), int(float(m.group(2)))))
    if not pts and re.fullmatch(r"\s*" + COORD + r"\s*", params.get("x", "")) and re.fullmatch(r"\s*" + COORD + r"\s*", params.get("y", "")):
        pts.append((int(float(params["x"])), int(float(params["y"]))))
    return pts


# ---------------------------------------------------------------- page parsers

def parse_slayer_infobox(text):
    tpls = find_templates(text, "Infobox Slayer", deep=True)
    if not tpls:
        return {}
    _, p, _ = template_params(tpls[0])
    rec = {
        "name": one_line(p.get("name", "")),
        "slayerLevel": None,
        "combatLevel": None,
        "otherRequirements": None,
        "taskId": None,
        "masters": {},
    }
    sk = one_line(p.get("skillreq", ""))
    m = re.search(r"Slayer\s+(\d+)", sk)
    rec["slayerLevel"] = int(m.group(1)) if m else 1
    cb = one_line(p.get("combatreq", ""))
    m = re.search(r"(\d+)", cb)
    rec["combatLevel"] = int(m.group(1)) if m else None
    other = one_line(p.get("otherreq", ""))
    rec["otherRequirements"] = None if other.lower() in ("", "none", "no") else other
    tid = one_line(p.get("id", ""))
    rec["taskId"] = int(tid) if tid.isdigit() else None
    for master in MASTERS:
        raw = p.get(master)
        if not raw:
            continue
        txt = one_line(raw)
        ranges = []
        for mm in re.finditer(r"(\d+)\s*[-–]\s*(\d+)(?:\s*\((\d+)\s*[-–]\s*(\d+)\))?", txt):
            r = {"min": int(mm.group(1)), "max": int(mm.group(2))}
            if mm.group(3):
                r["extendedMin"] = int(mm.group(3))
                r["extendedMax"] = int(mm.group(4))
            ranges.append(r)
        if ranges:
            entry = dict(ranges[0])
            if len(ranges) > 1:
                entry["alternatives"] = ranges[1:]
            entry["raw"] = txt
            rec["masters"][master] = entry
    return rec


def parse_variants(text):
    out = []
    for header, rows in all_tables(text):
        ci = col(header, "slayer xp")
        if ci is None:
            continue
        cm = col(header, "monster")
        cc = col(header, "combat level", "combat")
        cl = col(header, "locations", "location")
        cn = col(header, "notes")
        for cells in rows:
            if cm is None or cm >= len(cells):
                continue
            links = page_links(cells[cm])
            label = one_line(cells[cm])
            if not links and not label:
                continue
            notes = bullet_lines(cells[cn]) if cn is not None and cn < len(cells) else []
            ntxt = " ".join(notes).lower()
            row = {
                "combatText": one_line(cells[cc]) if cc is not None and cc < len(cells) else "",
                "slayerXpText": one_line(cells[ci]) if ci < len(cells) else "",
                "locations": bullet_lines(cells[cl], place_name) if cl is not None and cl < len(cells) else [],
                "notes": notes,
                "superior": ("superior slayer monster" in ntxt) or ("superior variant" in ntxt) or ("superior version" in ntxt),
            }
            if len(links) > 1:
                # one row for several monsters (the three Dagannoth Kings): a variant each, named as linked
                for i, (target, shown) in enumerate(links):
                    out.append(dict(row, page=target, label=shown, shared=i > 0, locations=list(row["locations"]), notes=list(notes)))
            else:
                target = links[0][0] if links else None
                out.append(dict(row, page=target or label, label=label or target, shared=False))
    return out


def parse_locations(text):
    out = []
    for header, rows in all_tables(text):
        cc = col(header, "cannonable", "cannon")
        if cc is None:
            continue
        cl = col(header, "location")
        cmap = col(header, "maplink", "map")
        ca = col(header, "amount", "spawns")
        cmu = col(header, "multicombat", "multi")
        cs = col(header, "safespottable", "safespot")
        cn = col(header, "notes")
        for cells in rows:
            if cl is None or cl >= len(cells):
                continue
            raw = cells[cl]
            floor = None
            for tpl in find_templates(raw, "FloorNumber"):
                _, fp, fpos = template_params(tpl)
                v = fp.get("uk") or fp.get("us") or (fpos[0] if fpos else None)
                if v and re.match(r"-?\d+", v):
                    floor = int(re.match(r"-?\d+", v).group(0))
            name = place_name(raw)
            coords, plane, map_id = [], None, None
            if cmap is not None and cmap < len(cells):
                for tpl in find_templates(cells[cmap], "Map"):
                    _, mp, mpos = template_params(tpl)
                    if mp.get("plane", "").strip().isdigit():
                        plane = int(mp["plane"])
                    if mp.get("mapid", "").strip().lstrip("-").isdigit():
                        map_id = int(mp["mapid"])
                    coords.extend(map_points(mp, mpos))
            regions = sorted({region_id(x, y) for x, y in coords})
            cx = cy = None
            if coords:
                xs = sorted(x for x, _ in coords)
                ys = sorted(y for _, y in coords)
                cx, cy = xs[len(xs) // 2], ys[len(ys) // 2]
            out.append({
                "name": name,
                "page": first_link(raw),
                "floor": floor,
                "plane": plane,
                "mapId": map_id,
                "regions": regions,
                "x": cx,
                "y": cy,
                "pins": [[x, y] for x, y in coords[:80]],
                "spawnCount": len(coords),
                "amount": one_line(cells[ca]) if ca is not None and ca < len(cells) else "",
                "multicombat": yesno(cells[cmu]) if cmu is not None and cmu < len(cells) else None,
                "cannon": yesno(cells[cc]) if cc < len(cells) else None,
                "safespot": yesno(cells[cs]) if cs is not None and cs < len(cells) else None,
                "notes": bullet_lines(cells[cn]) if cn is not None and cn < len(cells) else [],
            })
    return out


FAIRY_SUFFIX = r"\s*\((?:fairy ring )?[A-Z]{3}\)\s*$"


def parse_locline_locations(text):
    """Locations from a monster page's {{LocLine}} rows (newer pages carry x:N,y:N pins)."""
    out = {}
    for tpl in find_templates(text, "LocLine", deep=True):
        _, params, pos = template_params(tpl)
        raw = params.get("location", "")
        name = place_name(raw)
        if not name:
            continue
        coords = map_points(params, pos)
        plane = None
        if params.get("plane", "").strip().isdigit():
            plane = int(params["plane"])
        # "Place (1st floor)" rows are one place, apart from a plain "Place" row: their pins are on other planes
        upstairs = bool(re.search(r"\(\s*\{\{\s*FloorNumber[^{}]*\}\}\s*\)", raw, re.I))
        rec = out.setdefault((name, upstairs), {"name": name, "upstairs": upstairs, "page": first_link(raw), "floor": None, "plane": plane, "mapId": None,
                                                "regions": [], "x": None, "y": None, "spawnCount": 0, "amount": "", "multicombat": None, "cannon": None, "safespot": None, "notes": [], "coords": []})
        rec["coords"].extend(coords)
    result = []
    for rec in out.values():
        coords = rec.pop("coords")
        if coords:
            xs = sorted(x for x, _ in coords)
            ys = sorted(y for _, y in coords)
            rec["x"], rec["y"] = xs[len(xs) // 2], ys[len(ys) // 2]
            rec["pins"] = [[x, y] for x, y in coords[:80]]
            rec["regions"] = sorted({region_id(x, y) for x, y in coords})
            rec["spawnCount"] = len(coords)
            rec["amount"] = str(len(coords))
        result.append(rec)
    return result


def parse_monster_infobox(text):
    tpls = find_templates(text, "Infobox Monster", deep=True)
    if not tpls:
        return None
    plist = [template_params(t)[1] for t in tpls]
    p = plist[0]

    def vals(base):
        out = []
        for params in plist:
            if base in params:
                out.append(params[base])
            for k, v in params.items():
                if re.fullmatch(re.escape(base) + r"\d+", k):
                    out.append(v)
        return out

    def nums(base):
        res = []
        for v in vals(base):
            n = first_number(one_line(v))
            if n is not None:
                res.append(n)
        return res

    ids = sorted({int(x) for v in vals("id") for x in re.findall(r"\d+", one_line(v))})
    xp = nums("slayxp")
    cb = nums("combat")
    hp = nums("hitpoints")
    styles = []
    for v in vals("attack style"):
        for part in re.split(r",|/| and ", one_line(v)):
            t = part.strip().strip(".").lower()
            if t and t not in styles and t != "none":
                styles.append(t)
    attrs = []
    for v in vals("attributes"):
        for part in one_line(v).split(","):
            t = part.strip().lower()
            if t and t not in attrs and t != "none":
                attrs.append(t)
    poison = " ".join(one_line(v).lower() for v in vals("poisonous"))
    maxhit = [one_line(v) for v in vals("max hit")]
    weak = [one_line(v) for v in vals("elementalweaknesstype")]
    # A page with versions numbers its fields (cat1, cat2): the Slayer categories of all versions together, and
    # immune to a cannon only when every version is.
    if "cat" in p:
        category = one_line(p["cat"]) or None
    else:
        cats = []
        for v in vals("cat"):
            for part in one_line(v).split(","):
                t = part.strip()
                if t and t.lower() not in ("none", "no") and t not in cats:
                    cats.append(t)
        category = ", ".join(cats) or None
    immune = [("yes" in one_line(v).lower()) for v in vals("immunecannon")]
    gone = [bool(one_line(v)) for v in vals("removal")]
    rec = {
        "name": one_line(p.get("name", "")),
        "npcIds": ids,
        "versions": [one_line(v) for v in vals("version")],
        "slayerLevel": (nums("slaylvl") or [None])[0],
        "slayerXp": xp[0] if xp else None,
        "slayerXpMax": max(xp) if len(set(xp)) > 1 else None,
        "combat": cb[0] if cb else None,
        "combatMax": max(cb) if len(set(cb)) > 1 else None,
        "hitpoints": hp[0] if hp else None,
        "hitpointsMax": max(hp) if len(set(hp)) > 1 else None,
        "maxHit": maxhit[0] if maxhit else None,
        "attackStyles": styles,
        "attributes": attrs,
        "poisonous": ("yes" in poison or "poison" in poison) and "venom" not in poison,
        "venomous": "venom" in poison,
        "category": category,
        "cannonImmune": immune[0] if "immunecannon" in p else bool(immune) and all(immune),
        "elementalWeakness": (weak[0].lower() if weak and weak[0] else None),
        # taken out of the game (a past League's monster): the page says when, for the whole page or for each version
        "removed": bool(gone) and all(gone) and ("removal" in p or len(gone) >= len(vals("version"))),
    }
    return rec


# ---------------------------------------------------------------- build

def singular(s):
    if s.endswith("ies"):
        return s[:-3] + "y"
    if s.endswith("ves"):
        return s[:-3] + "f"
    if s.endswith("es") and not s.endswith("ees"):
        return s[:-2]
    if s.endswith("s") and not s.endswith("ss"):
        return s[:-1]
    return s


def slug(s):
    return re.sub(r"-+", "-", re.sub(r"[^a-z0-9]+", "-", s.lower())).strip("-")


def norm(s):
    return re.sub(r"[^a-z0-9]+", "", (s or "").lower())


def plural_forms(n):
    forms = {n}
    if n.endswith("ies"):
        forms.add(n[:-3] + "y")
    if n.endswith("es"):
        forms.add(n[:-2])
    if n.endswith("s"):
        forms.add(n[:-1])
    else:
        forms.add(n + "s")
        forms.add(n + "es")
    return forms


def load_json(path, default):
    if not os.path.exists(path):
        return default
    with open(path) as f:
        return json.load(f)


# Wiki markup that must never reach a string of the dataset: an HTML entity, a tag, link or template brackets,
# quote marks for bold and italics, a pipe, a line break, a character the client's fonts cannot draw.
# DatasetTest holds the built file to the same list.
MARKUP_RE = re.compile(r"&#?[A-Za-z0-9]+;|</?[A-Za-z!][^<>]*>|\[\[|\]\]|\{\{|\}\}|''|\||[\x00-\x1f\x7f]|[\u2010-\u2013\u2018\u2019\u201c\u201d\u2212\ufffc]"
                       r"|[\u00a0\u2002\u2003\u2007\u2009\u200a-\u200d\u202f\u2060\ufeff]|^\s|\s$|  |\(\s*\)")


def markup_left(tasks):
    """(where, text) for every string of the tasks that still holds wiki markup."""
    out = []

    def walk(node, where):
        if isinstance(node, dict):
            for k, v in node.items():
                walk(v, f"{where}.{k}")
        elif isinstance(node, list):
            for v in node:
                walk(v, where)
        elif isinstance(node, str) and MARKUP_RE.search(node):
            out.append((where, node))

    for t in tasks:
        walk(t, t["key"])
    return out


def load_core_names():
    """tools/runelite-task-names.txt: ENUM|Display name|npc name|npc name..."""
    out = []
    if not os.path.exists(CORE_NAMES):
        return out
    with open(CORE_NAMES) as f:
        for line in f:
            if line.startswith("#"):
                continue
            parts = [p.strip() for p in line.rstrip("\n").split("|") if p.strip()]
            if len(parts) >= 2:
                out.append({"enum": parts[0], "name": parts[1], "targets": parts[2:]})
    return out


def load_icons():
    out = {}
    if os.path.exists(TASK_ICONS):
        with open(TASK_ICONS) as f:
            for line in f:
                if line.startswith("#") or "|" not in line:
                    continue
                name, item = line.rstrip("\n").split("|", 1)
                if item.strip().isdigit():
                    out[norm(name)] = int(item)
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--refresh", action="store_true", help="ignore the cache and re-download")
    ap.add_argument("--limit", type=int, default=0, help="only process the first N task pages (debugging)")
    args = ap.parse_args()

    overrides = load_json(OVERRIDES, {})
    core = load_core_names()
    icons = load_icons()
    today = datetime.date.today().isoformat()

    task_pages, redirect_map = list_task_pages(args.refresh)
    if args.limit:
        task_pages = task_pages[:args.limit]
    print(f"{len(task_pages)} task pages, {len(redirect_map)} redirects", file=sys.stderr)

    aliases_by_target = {}
    for frm, to in redirect_map.items():
        aliases_by_target.setdefault(to, set()).add(frm.split("/", 1)[1].strip())

    sources = []          # (title, revid)
    unused = set()        # pages read but not used: nothing of theirs is in the dataset, so they are not attributed
    monster_cache = {}    # page title -> record
    tasks = []
    report = []

    def monster(page_title):
        if page_title in monster_cache:
            return monster_cache[page_title]
        title, text, revid = parse_page(page_title, args.refresh)
        rec = parse_monster_infobox(text) if text else None
        if rec:
            rec["page"] = title
            rec["drops"] = parse_drops(text)
            sources.append((title, revid))
        else:
            report.append(f"no monster infobox: {page_title}")
        monster_cache[page_title] = rec
        return rec

    for title in task_pages:
        short = title.split("/", 1)[1]
        rtitle, text, revid = parse_page(title, args.refresh)
        if not text:
            report.append(f"could not fetch {title}")
            continue
        sources.append((rtitle, revid))
        info = parse_slayer_infobox(text)
        variants = parse_variants(text)
        locations = parse_locations(text)
        key = slug(short)
        name = info.get("name") or short
        # a further link in a Monster cell is a variant only when it leads to a monster
        variants = [v for v in variants if not v.get("shared") or monster(v["page"])]
        if not variants:
            for cand in dict.fromkeys([name, short, singular(name), singular(short)]):
                mtitle, mtext, mrev = parse_page(cand, args.refresh)
                if mtext and parse_monster_infobox(mtext):
                    variants = [{"page": mtitle, "label": mtitle, "combatText": "", "slayerXpText": "", "locations": [], "notes": [], "superior": False}]
                    report.append(f"variants from monster page: {title} <- {mtitle}")
                    break
        rec = {
            "key": key,
            "name": short,
            "displayName": name,
            "wikiPage": rtitle,
            "aliases": sorted(aliases_by_target.get(title, set())),
            "slayerLevel": info.get("slayerLevel"),
            "combatLevel": info.get("combatLevel"),
            "otherRequirements": info.get("otherRequirements"),
            "taskId": info.get("taskId"),
            "masters": info.get("masters", {}),
            "monsters": [],
            "superiors": [],
            "locations": locations,
            "requiredItems": [],
            "finishingItem": None,
            "protection": [],
            "style": None,
            "notes": [],
            "coreTargetNames": [],
        }
        seen = set()
        for v in variants:
            mon = monster(v["page"]) or {}
            mname = mon.get("name") or v["label"]
            if mname in seen:
                continue
            seen.add(mname)
            entry = {
                "name": mname,
                "label": v["label"],
                "wikiPage": mon.get("page", v["page"]),
                "npcIds": mon.get("npcIds", []),
                "combat": mon.get("combat") or first_number(v["combatText"]),
                "combatMax": mon.get("combatMax"),
                "slayerXp": mon.get("slayerXp") if mon.get("slayerXp") is not None else first_number(v["slayerXpText"]),
                "slayerXpMax": mon.get("slayerXpMax"),
                "hitpoints": mon.get("hitpoints"),
                "hitpointsMax": mon.get("hitpointsMax"),
                "maxHit": mon.get("maxHit"),
                "attackStyles": mon.get("attackStyles", []),
                "attributes": mon.get("attributes", []),
                "poisonous": mon.get("poisonous", False),
                "venomous": mon.get("venomous", False),
                "cannonImmune": mon.get("cannonImmune", False),
                "elementalWeakness": mon.get("elementalWeakness"),
                "category": mon.get("category"),
                "superior": v["superior"],
                "locations": v["locations"],
                "notes": v["notes"],
                "drops": mon.get("drops", []),
            }
            rec["monsters"].append(entry)
            if v["superior"]:
                rec["superiors"].append(mname)
        if not variants:
            report.append(f"no variants table: {title}")
        # Monster pages carry the map pins in their LocLine rows. Task-page tables often name a place
        # without pins, so merge: pins onto matching table rows, pin-only places added, and when the
        # table has nothing the pins are the locations.
        pinned = {}
        for v in variants:
            if v["superior"]:
                continue
            mtitle, mtext, _ = parse_page(v["page"], args.refresh)
            if not mtext:
                continue
            for loc in parse_locline_locations(mtext):
                loc["name"] = re.sub(FAIRY_SUFFIX, "", loc["name"])
                pinned.setdefault((loc["name"], loc.pop("upstairs")), loc)
        def same_place(a, b):
            na, nb = norm(a), norm(b)
            if na == nb or (len(na) > 6 and (na in nb or nb in na)):
                return True
            wa, wb = na.split(), nb.split()
            return len(wa) >= 2 and len(wb) >= 2 and wa[:2] == wb[:2]
        filled = 0
        for loc in locations:
            if loc.get("spawnCount") == 1:
                # one pin in the table only marks the place; where the monster page of the very same place has the spawns, those are the pins
                for ploc in pinned.values():
                    if norm(loc["name"]) == norm(ploc["name"]) and ploc.get("spawnCount", 0) > 1:
                        for k in ("x", "y", "regions", "pins", "spawnCount"):
                            loc[k] = ploc[k]
                        filled += 1
                        break
            if loc.get("regions"):
                if loc.get("plane") is None:
                    # a table map without a plane shows the ground floor; the monster page of the very same place, in the same map square, may put the spawns upstairs
                    for ploc in pinned.values():
                        if norm(loc["name"]) == norm(ploc["name"]) and (ploc.get("plane") or 0) > 0 and set(ploc.get("regions") or []) & set(loc["regions"]):
                            loc["plane"] = ploc["plane"]
                            break
                continue
            ploc = next((p for p in pinned.values() if same_place(loc["name"], p["name"])), None)
            exact = next((p for p in pinned.values() if norm(loc["name"]) == norm(p["name"])), None)
            # the place of the very same name comes before a merely similar one ("Harmony Island ship" before "Harmony Island"),
            # unless it is the smaller of the two and the table's own count is not its count
            if exact is not None and exact is not ploc and (exact.get("spawnCount", 0) >= ploc.get("spawnCount", 0) or first_number(loc.get("amount")) == exact.get("spawnCount")):
                ploc = exact
            if ploc is not None:
                for k in ("x", "y", "regions", "pins", "spawnCount", "plane", "mapId"):
                    if ploc.get(k) not in (None, [], 0, "") and loc.get(k) in (None, [], 0, ""):
                        loc[k] = ploc[k]
                if not loc.get("amount"):
                    loc["amount"] = ploc.get("amount", "")
                filled += 1
        added = 0
        for ploc in pinned.values():
            if not any(same_place(loc["name"], ploc["name"]) for loc in locations):
                locations.append(ploc)
                added += 1
        rec["locations"] = locations
        if filled or added:
            report.append(f"monster pins merged: {title} (filled {filled}, added {added})")
        if not locations:
            report.append(f"no location table: {title}")

        # core RuneLite task names -> aliases + NPC target names
        cands = plural_forms(norm(short)) | plural_forms(norm(name))
        for a in rec["aliases"]:
            cands |= plural_forms(norm(a))
        for c in core:
            if norm(c["name"]) in cands or plural_forms(norm(c["name"])) & cands:
                rec["coreTargetNames"] = [c["name"]] + c["targets"]
                if c["name"] not in rec["aliases"] and norm(c["name"]) != norm(short):
                    rec["aliases"].append(c["name"])
                c["matched"] = True
                rec["iconItemId"] = icons.get(norm(c["name"]))
                break
        if rec.get("iconItemId") is None and icons.get(norm(rec["name"])) is not None:
            # no task of the core plugin, or one it has no icon for: the icons file may still name one
            rec["iconItemId"] = icons[norm(rec["name"])]

        # overrides
        ov = overrides.get(key)
        if ov:
            if ov.get("skip"):
                report.append(f"skipped by override: {key}")
                continue
            for fld in ("requiredItems", "finishingItem", "protection", "style"):
                if fld in ov:
                    rec[fld] = ov[fld]
            for fld in ("aliases", "superiors", "notes"):
                for x in ov.get(fld, []):
                    if x not in rec[fld]:
                        rec[fld].append(x)
            if "coreTargetNames" in ov:
                for x in ov["coreTargetNames"]:
                    if x not in rec["coreTargetNames"]:
                        rec["coreTargetNames"].append(x)
            for lov in ov.get("locations", []):
                hit = False
                for loc in rec["locations"]:
                    if norm(loc["name"]) == norm(lov.get("name", "")):
                        loc.update({k: v for k, v in lov.items() if k != "name"})
                        hit = True
                if not hit:
                    report.append(f"override for a location that is not there: {key}: {lov.get('name')}")
            for extra in ov.get("extraLocations", []):
                rec["locations"].append(extra)
            rec["reviewed"] = bool(ov.get("reviewed", False))
        else:
            report.append(f"no overrides: {key}")
            rec["reviewed"] = False
        tasks.append(rec)

    # Core tasks without a "Slayer task/" page: build a minimal record from the monster page.
    for c in core:
        if c.get("matched"):
            continue
        cname = c["name"]
        found = None
        for cand in dict.fromkeys([f"Slayer task/{cname}", cname, singular(cname), cname.replace("The ", ""), singular(cname.replace("The ", ""))]):
            rtitle, text, revid = parse_page(cand, args.refresh)
            if not text:
                continue
            mon = parse_monster_infobox(text)
            if mon:
                mon["page"] = rtitle
                mon["text"] = text
                sources.append((rtitle, revid))
                found = mon
                break
        if not found:
            report.append(f"core task without a wiki record: {cname}")
            continue
        key = slug(cname)
        ov = overrides.get(key, {})
        # The monster page's own location rows carry the map pins; without them the GPS has nothing to aim at.
        page_locs = parse_locline_locations(found["text"])
        for loc in page_locs:
            loc["name"] = re.sub(FAIRY_SUFFIX, "", loc["name"])
            del loc["upstairs"]
        for lov in ov.get("locations", []):
            hit = False
            for loc in page_locs:
                if norm(loc["name"]) == norm(lov.get("name", "")):
                    loc.update({k: v for k, v in lov.items() if k != "name"})
                    hit = True
            if not hit:
                report.append(f"override for a location that is not there: {key}: {lov.get('name')}")
        rec = {
            "key": key, "name": cname, "displayName": cname, "wikiPage": found["page"], "aliases": [],
            "slayerLevel": found.get("slayerLevel") or 1, "combatLevel": None, "otherRequirements": None, "taskId": None,
            "masters": {},
            "monsters": [{
                "name": found["name"], "label": found["name"], "wikiPage": found["page"], "npcIds": found["npcIds"],
                "combat": found.get("combat"), "combatMax": found.get("combatMax"), "slayerXp": found.get("slayerXp"), "slayerXpMax": found.get("slayerXpMax"),
                "hitpoints": found.get("hitpoints"), "hitpointsMax": found.get("hitpointsMax"), "maxHit": found.get("maxHit"),
                "attackStyles": found.get("attackStyles", []), "attributes": found.get("attributes", []), "poisonous": found.get("poisonous", False),
                "venomous": found.get("venomous", False), "cannonImmune": found.get("cannonImmune", False), "elementalWeakness": found.get("elementalWeakness"),
                "category": found.get("category"), "superior": False, "locations": list(dict.fromkeys(l["name"] for l in page_locs)), "notes": [],
                "drops": parse_drops(found["text"])}],
            "superiors": list(ov.get("superiors", [])), "locations": page_locs + list(ov.get("extraLocations", [])),
            "requiredItems": ov.get("requiredItems", []), "finishingItem": ov.get("finishingItem"), "protection": ov.get("protection", []),
            "style": ov.get("style"), "notes": list(ov.get("notes", [])),
            "coreTargetNames": [cname] + c["targets"], "reviewed": bool(ov.get("reviewed", False)), "fallback": True,
            "iconItemId": icons.get(norm(cname)),
        }
        for a in ov.get("aliases", []):
            rec["aliases"].append(a)
        tasks.append(rec)
        report.append(f"fallback record from monster page: {cname} <- {found['page']}")

    # Monsters that count for a task but are not in its page's table (a quest boss, a monster added to the game
    # after the table was written). The wiki's monster data names the task for every monster; whatever a task
    # does not have yet is added by name, after its listed variants and marked "extra". A name that another
    # task lists stays with that task alone, and a monster taken out of the game is left out.
    categories = slayer_category_pages(args.refresh, report)
    listed = {}
    for t in tasks:
        for m in t["monsters"]:
            for n in (m["name"], m["label"]):
                listed.setdefault(norm(n), t["key"])
    claimed, extra_count = {}, 0
    for t in tasks:
        forms = set()
        for n in [t["name"], t.get("displayName") or ""] + t["aliases"]:
            forms |= plural_forms(norm(n))
        pages = {}
        for ckey, (_, cpages) in categories.items():
            if ckey in claimed or not (plural_forms(ckey) & forms):
                continue
            claimed[ckey] = t["key"]
            for page, names in cpages.items():
                for n in names:
                    if n not in pages.setdefault(page, []):
                        pages[page].append(n)
        have = {m["wikiPage"] for m in t["monsters"]}
        seen = {norm(m["name"]) for m in t["monsters"]} | {norm(m["label"]) for m in t["monsters"]}
        by_name = {}
        for page in sorted(pages):
            if page in have:
                continue
            for n in pages[page]:
                if norm(n) not in seen:
                    by_name.setdefault(norm(n), {})[page] = n
        added, elsewhere, removed = [], [], []
        for nkey in sorted(by_name):
            if listed.get(nkey, t["key"]) != t["key"]:
                elsewhere.append(f"{sorted(by_name[nkey].values())[0]} ({listed[nkey]})")
                continue
            # the page named like the monster first, then the others by title
            for page in sorted(by_name[nkey], key=lambda p: (norm(p) != nkey, p)):
                mname = by_name[nkey][page]
                mon = monster(page)
                if not mon:
                    continue
                if mon["page"] in have:
                    break
                if mon["removed"]:
                    removed.append(mname)
                    unused.add(mon["page"])
                    continue
                _, mtext, _ = parse_page(page, args.refresh)
                places = [re.sub(FAIRY_SUFFIX, "", loc["name"]) for loc in parse_locline_locations(mtext or "")]
                t["monsters"].append({
                    "name": mname, "label": mname, "wikiPage": mon["page"], "npcIds": mon["npcIds"],
                    "combat": mon.get("combat"), "combatMax": mon.get("combatMax"), "slayerXp": mon.get("slayerXp"), "slayerXpMax": mon.get("slayerXpMax"),
                    "hitpoints": mon.get("hitpoints"), "hitpointsMax": mon.get("hitpointsMax"), "maxHit": mon.get("maxHit"),
                    "attackStyles": mon.get("attackStyles", []), "attributes": mon.get("attributes", []), "poisonous": mon.get("poisonous", False),
                    "venomous": mon.get("venomous", False), "cannonImmune": mon.get("cannonImmune", False), "elementalWeakness": mon.get("elementalWeakness"),
                    "category": mon.get("category"), "superior": False, "locations": list(dict.fromkeys(places)), "notes": [],
                    "drops": mon.get("drops", []), "extra": True,
                })
                have.add(mon["page"])
                added.append(mname)
                break
        extra_count += len(added)
        if added:
            report.append(f"counts by Slayer category: {t['key']} <- {', '.join(added)}")
        if elsewhere:
            report.append(f"in the category but listed under another task: {t['key']}: {', '.join(elsewhere)}")
        if removed:
            report.append(f"in the category but taken out of the game: {t['key']}: {', '.join(sorted(set(removed)))}")
    unclaimed = sorted(shown for ckey, (shown, _) in categories.items() if ckey not in claimed)
    if categories:
        report.append(f"Slayer categories: {len(categories)} on the wiki, {len(claimed)} matched to a task, {extra_count} monsters added from them")
    if unclaimed:
        report.append(f"Slayer categories without a task: {', '.join(unclaimed)}")

    # The wiki's table of superior slayer monsters names every superior against its normal
    # variant; records built from monster pages have no other way to learn theirs.
    sup_title, sup_text, sup_rev = parse_page("Superior slayer monster", args.refresh)
    if sup_text:
        sources.append((sup_title, sup_rev))
        superiors_by_base = {}
        for row in sup_text.split("|-"):
            cells = [c.strip() for c in re.split(r"\n\|", "\n" + row) if c.strip()]
            links = []
            for c in cells:
                c = re.sub(r'^rowspan="\d+"\s*\|', "", c).strip()
                m = re.match(r"\[\[([^\]|]+)(?:\|[^\]]*)?\]\]", c)
                if m:
                    links.append(m.group(1).strip())
            if len(links) >= 2:
                superiors_by_base.setdefault(norm(links[0]), []).append(links[1])
        normal_variants = set(superiors_by_base)
        added = 0
        for t in tasks:
            names = {norm(t["name"]), norm(t.get("displayName", ""))} | {norm(m["name"]) for m in t["monsters"] if not m.get("extra")} | {norm(a) for a in t["aliases"]}
            for base, sups in superiors_by_base.items():
                if base in names or singular(base) in names or any(n and (n == singular(base) or singular(n) == base) for n in names):
                    for sp in sups:
                        if norm(sp) not in {norm(x) for x in t["superiors"]}:
                            t["superiors"].append(sp)
                            added += 1
        # A superior is never the task's own monster; the variant heuristics can list the base name.
        dropped = 0
        for t in tasks:
            own = {norm(t["name"]), norm(t.get("displayName", "")), norm(singular(t["name"]))} | {norm(a) for a in t["aliases"]}
            own |= {norm(m["name"]) for m in t["monsters"] if not m.get("superior") and not m.get("extra")}
            own |= normal_variants
            keep = [sp for sp in t["superiors"] if norm(sp) not in own]
            dropped += len(t["superiors"]) - len(keep)
            t["superiors"] = keep
            sups = {norm(sp) for sp in keep}
            for m in t["monsters"]:
                m["superior"] = norm(m["name"]) in sups
        report.append(f"superiors from the wiki table: {added} added, {dropped} base names dropped")

    tasks.sort(key=lambda t: t["name"].lower())
    # Notes that would amount to prayer guidance are dropped: third-party client rules forbid indicating which prayer to use.
    guidance = re.compile(r"protection prayer|prays? against|prayer blocks|what the player prays|pray(ing)? (melee|magic|ranged|missiles)", re.I)
    for t in tasks:
        t["notes"] = [n for n in t.get("notes", []) if not guidance.search(n)]
        for m in t.get("monsters", []):
            m["notes"] = [n for n in m.get("notes", []) if not guidance.search(n)]
        for l in t.get("locations", []):
            if l.get("notes"):
                l["notes"] = [n for n in l["notes"] if not guidance.search(n)]
    # Every task needs at least one location with map regions, or the card cannot place you and the pin cannot be set.
    build_travel_points(args.refresh, sources, report)
    build_fairy_codes(args.refresh, sources, report)
    with_drops = sum(1 for t in tasks if any(m.get("drops") for m in t["monsters"]))
    drop_rows = sum(len(m.get("drops", [])) for t in tasks for m in t["monsters"])
    report.append(f"drop tables: {with_drops} of {len(tasks)} tasks carry rare drops ({drop_rows} rows at 1/16 or rarer)")
    no_loc = [t["name"] for t in tasks if not t["locations"]]
    no_regions = [t["name"] for t in tasks if t["locations"] and not any(l.get("regions") for l in t["locations"])]
    report.append("")
    report.append(f"GAP CHECK: {len(no_loc)} tasks with no locations, {len(no_regions)} with locations but no map regions")
    for n in no_loc:
        report.append(f"  no locations: {n}")
    for n in no_regions:
        report.append(f"  no regions: {n}")
    if no_loc or no_regions:
        print(f"WARNING: {len(no_loc)} tasks have no locations and {len(no_regions)} have none with map regions; see tools/report.txt", file=sys.stderr)
    # An override whose task is gone does nothing; say so, or it goes stale unseen.
    task_keys = {t["key"] for t in tasks}
    for okey, ov in overrides.items():
        if not okey.startswith("_") and okey not in task_keys and not ov.get("skip"):
            report.append(f"override for a task that is not there: {okey}")
    # What the cleaning could not do is said here, so nothing is lost or leaked in silence.
    report.append("")
    for line in LEFT_OUT:
        report.append(f"note left out, it holds a live price: {line}")
    for tname, n in sorted(UNRENDERED.items()):
        report.append(f"template not rendered, shown as nothing: {tname} ({n} uses)")
    leaks = markup_left(tasks)
    report.append(f"MARKUP CHECK: {len(leaks)} strings with wiki markup left in them")
    for where, text in leaks:
        report.append(f"  {where}: {text[:120]!r}")
    if leaks:
        print(f"WARNING: {len(leaks)} strings still hold wiki markup; see tools/report.txt", file=sys.stderr)
    out = {
        "schemaVersion": 1,
        "generated": today,
        "source": "Old School RuneScape Wiki (https://oldschool.runescape.wiki), CC BY-NC-SA 3.0. See DATA-ATTRIBUTION.md.",
        "tasks": tasks,
    }
    os.makedirs(os.path.dirname(OUT_JSON), exist_ok=True)
    with open(OUT_JSON, "w") as f:
        json.dump(out, f, indent=1, ensure_ascii=False, sort_keys=False)
        f.write("\n")

    uniq = {}
    for t, r in sources:
        if t and t not in uniq and t not in unused:
            uniq[t] = r
    with open(OUT_ATTR, "w") as f:
        f.write("# Data attribution\n\n")
        f.write("The monster dataset in `src/main/resources/com/slayersuite/data/monsters.json` is built by `tools/build-dataset.py` from the following pages of the [Old School RuneScape Wiki](https://oldschool.runescape.wiki), retrieved on " + today + ". Which monsters count for a task beyond those a task page lists is read from the Slayer category the same monster pages state, as the wiki collects it.\n\n")
        f.write("The wiki's text is available under the [Creative Commons Attribution-NonCommercial-ShareAlike 3.0 Unported licence](https://creativecommons.org/licenses/by-nc-sa/3.0/). The dataset is a reformatted and condensed derivative of those pages and is distributed under the same licence. RuneScape and Old School RuneScape are trademarks of Jagex Ltd; the wiki is not affiliated with Jagex.\n\n")
        f.write("Hand-maintained corrections and additions live in `tools/overrides.json` and `src/main/resources/com/slayersuite/data/items.json`.\n\n")
        f.write("| Page | Revision |\n|---|---|\n")
        for t in sorted(uniq):
            f.write(f"| [{t}](https://oldschool.runescape.wiki/w/{urllib.parse.quote(t.replace(' ', '_'))}) | {uniq[t]} |\n")

    with open(OUT_REPORT, "w") as f:
        f.write(f"generated {today}\n{len(tasks)} tasks, {sum(len(t['monsters']) for t in tasks)} monsters, {len(uniq)} wiki pages\n\n")
        for line in report:
            f.write(line + "\n")
    print(f"wrote {OUT_JSON} ({len(tasks)} tasks), {OUT_ATTR}, {OUT_REPORT}", file=sys.stderr)
    for line in report:
        print("  " + line, file=sys.stderr)


if __name__ == "__main__":
    main()
