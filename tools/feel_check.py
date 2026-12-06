#!/usr/bin/env python3
"""The feel ratchet (3.2): docs/FEEL.md's rules that a machine can see, counted per file.

Each rule counts the places in the app's Kotlin that break it. tools/feel-baseline.json holds
the counts the app had when the rule arrived. A count that rises fails the gate, a count that
falls is progress and `--update` writes it down so it cannot come back. Nothing is ever
"allowed" by raising the baseline by hand: a real exception says why on the line itself with a
`// feel: <reason>` comment (the line above counts too), and then it is not counted.

Usage: feel_check.py            check against the baseline (exit 1 on any rise)
       feel_check.py --update   lower the baseline to today's counts (never raises it)
       feel_check.py --list     print every counted line
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
SRC = REPO / "Hermes-Chat" / "app" / "src" / "main" / "java"
BASELINE = REPO / "tools" / "feel-baseline.json"

# Where the shared building blocks live: these files define the vocabulary, so they may use
# the raw pieces the rest of the app must not.
VOCABULARY = {"KeryxDesign.kt", "KeryxHaptics.kt", "KeryxPress.kt", "KeryxFeel.kt"}

LOOP = re.compile(r"infiniteRepeatable|repeatable\(")


def _timed(lines: list[str], i: int) -> bool:
    """A tween/keyframes that is not a loop. A loop (breathing, blinking) needs a period; a
    move from A to B should be a spring so a second touch redirects it instead of restarting."""
    line = lines[i]
    if not re.search(r"\b(tween|keyframes)\s*[(<{]", line):
        return False
    window = " ".join(lines[max(0, i - 2): i + 1])
    return not LOOP.search(window)


def _adhoc_spring(lines: list[str], i: int) -> bool:
    """A spring tuned on the spot instead of one of KeryxMotion's: motion that feels a little
    different on every screen is how an app stops feeling like one thing."""
    return bool(re.search(r"\bspring\s*(<[^>]*>)?\s*\(\s*\w", lines[i]))


def _raw_haptic(lines: list[str], i: int) -> bool:
    """A buzz outside the three-tick vocabulary (KeryxHaptics), which also ignores the setting."""
    return "performHapticFeedback(" in lines[i]


def _stuck_dialog(lines: list[str], i: int) -> bool:
    """A full-screen Dialog: it pops in from nowhere and cannot be dragged away. Full-screen
    surfaces grow from what was tapped and leave by a drag (FEEL.md rules 2 and 3)."""
    return "usePlatformDefaultWidth = false" in lines[i]


def _leaves_app(lines: list[str], i: int) -> bool:
    """Handing a file or link to another app when Keryx could show it (FEEL.md rule 5)."""
    return bool(re.search(r"Intent\.createChooser\(|Intent\.ACTION_VIEW", lines[i]))


SPACING = re.compile(r"\b(padding|PaddingValues|spacedBy|Spacer)\b")
DP = re.compile(r"(?<![\w.])(\d+(?:\.\d+)?)\.dp\b")


def _off_grid(lines: list[str], i: int) -> bool:
    """A gap that is not on the 4 dp grid (FEEL.md "Ordered"). Hairlines (up to 2 dp) are not
    gaps. Things lined up on one grid read as organised even when nobody can say why."""
    line = lines[i]
    if not SPACING.search(line):
        return False
    return any(float(v) > 2 and float(v) % 4 != 0 for v in DP.findall(line))


def _adhoc_radius(lines: list[str], i: int) -> bool:
    """A corner radius picked on the spot instead of KeryxRadius's four."""
    return bool(re.search(r"RoundedCornerShape\(\s*\d+(\.\d+)?\.dp\s*\)", lines[i]))


RULES = {
    "timed-motion": _timed,
    "adhoc-spring": _adhoc_spring,
    "raw-haptic": _raw_haptic,
    "stuck-dialog": _stuck_dialog,
    "leaves-app": _leaves_app,
    "off-grid": _off_grid,
    "adhoc-radius": _adhoc_radius,
}


def _excused(lines: list[str], i: int) -> bool:
    return "// feel:" in lines[i] or (i > 0 and lines[i - 1].strip().startswith("// feel:"))


def scan() -> tuple[dict[str, dict[str, int]], list[str]]:
    counts: dict[str, dict[str, int]] = {r: {} for r in RULES}
    hits: list[str] = []
    for path in sorted(SRC.rglob("*.kt")):
        if path.name in VOCABULARY:
            continue
        rel = str(path.relative_to(SRC))
        lines = path.read_text(encoding="utf-8").splitlines()
        for i, line in enumerate(lines):
            if line.lstrip().startswith(("//", "*", "/*")) or _excused(lines, i):
                continue
            for rule, test in RULES.items():
                if test(lines, i):
                    counts[rule][rel] = counts[rule].get(rel, 0) + 1
                    hits.append(f"{rule:13} {rel}:{i + 1}: {line.strip()[:110]}")
    return counts, hits


def main(argv: list[str]) -> int:
    counts, hits = scan()
    if "--list" in argv:
        print("\n".join(hits))
        return 0
    base = json.loads(BASELINE.read_text()) if BASELINE.exists() else None
    if base is None or "--init" in argv:
        BASELINE.write_text(json.dumps(counts, indent=1, sort_keys=True) + "\n")
        print(f"feel: baseline written ({sum(sum(v.values()) for v in counts.values())} places)")
        return 0
    rises, falls = [], []
    new_rules = [r for r in RULES if r not in base]
    if new_rules:
        for r in new_rules:
            base[r] = counts[r]
        BASELINE.write_text(json.dumps(base, indent=1, sort_keys=True) + "\n")
        print("feel: new rule(s) start from today's count: " + ", ".join(new_rules))
    for rule in RULES:
        old, new = base.get(rule, {}), counts[rule]
        for f in sorted(set(old) | set(new)):
            a, b = old.get(f, 0), new.get(f, 0)
            if b > a:
                rises.append(f"RISE   {rule}  {f}  {a} -> {b}")
            elif b < a:
                falls.append(f"fell   {rule}  {f}  {a} -> {b}")
    total = {r: sum(counts[r].values()) for r in RULES}
    print("feel: " + "  ".join(f"{r} {n}" for r, n in total.items()))
    for line in rises + falls:
        print("  " + line)
    if "--update" in argv:
        if rises:
            print("feel: not updating — fix the rises first (or excuse a real one with // feel:)")
            return 1
        BASELINE.write_text(json.dumps(counts, indent=1, sort_keys=True) + "\n")
        print("feel: baseline lowered")
        return 0
    if rises:
        print("feel: FAIL — a FEEL.md rule broke in a new place (feel_check.py --list shows where)")
        return 1
    if falls:
        print("feel: better than the baseline — run tools/feel_check.py --update to lock it in")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
