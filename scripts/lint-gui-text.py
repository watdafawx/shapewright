"""Flags GUI text in screens that would not follow the gui kit theme.

Two checks, over the screen code (common screen/, editor/client/, kit/, and the drone station screen):
  1. text drawn WITH a drop shadow: vanilla's drawString(font, text, x, y, color) and drawCenteredString always shadow, and a shadow
     behind dark text on the light theme is a smear. Pass `false` explicitly (KitUi.drawText / drawCentered do).
  2. text drawn in a fixed hex colour (0xFFFFFF ...): white text is unreadable on the light theme. Use KitUi.Role colours or
     the theme fields (text, muted, rowText ...).

Run: uv run python -I scripts/lint-gui-text.py       (exit 1 when something is flagged)

ALLOW lists files where a fixed colour or shadow is intended: text on a fixed dark surface (a 3D preview, a world overlay, the HUD).
Add a file only with a reason.
"""
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOTS = [
    os.path.join(HERE, "..", "common", "src", "main", "java", "io", "github", "watdafawx", "shapewright"),
    os.path.join(HERE, "..", "neoforge", "src", "main", "java", "io", "github", "watdafawx", "shapewright", "drones", "client"),
]
SCOPE = ("screen/", "editor/client/", "client/", "drones/client/gui/")
ALLOW = {
    # world overlays and the in-world HUD draw over the game view, not on a panel
    "hud/BuildHud.java", "living/client/LivingHud.java", "editor/client/EditorHud.java",
}
HEX = re.compile(r"0x[0-9A-Fa-f]{6,8}")
sys.stdout.reconfigure(encoding="utf-8", errors="replace")


def split_args(s, i):
    depth, args, cur, j, instr, q = 0, [], [], i, False, ""
    while j < len(s):
        c = s[j]
        if instr:
            cur.append(c)
            if c == "\\":
                cur.append(s[j + 1])
                j += 1
            elif c == q:
                instr = False
        elif c in "\"'":
            instr, q = True, c
            cur.append(c)
        elif c in "([{":
            depth += 1
            cur.append(c)
        elif c in ")]}":
            if depth == 0:
                args.append("".join(cur).strip())
                return args
            depth -= 1
            cur.append(c)
        elif c == "," and depth == 0:
            args.append("".join(cur).strip())
            cur = []
        else:
            cur.append(c)
        j += 1
    return args


bad = []
for base in ROOTS:
    for root, _, files in os.walk(base):
        for f in files:
            if not f.endswith(".java"):
                continue
            path = os.path.join(root, f)
            rel = os.path.relpath(path, base).replace("\\", "/")
            if rel in ALLOW or not rel.startswith(SCOPE):
                continue
            text = open(path, encoding="utf-8", errors="replace").read()
            for m in re.finditer(r"\.(drawString|drawCenteredString)\(", text):
                args = split_args(text, m.end())
                line = text.count(chr(10), 0, m.start()) + 1
                shadow = m.group(1) == "drawCenteredString" or len(args) == 5 or (len(args) == 6 and args[5] == "true")
                if shadow:
                    bad.append(f"{rel}:{line}  shadowed {m.group(1)}({', '.join(args)[:70]}...)")
                colour = args[4] if m.group(1) == "drawString" and len(args) >= 5 else None
                if colour and HEX.search(colour):
                    bad.append(f"{rel}:{line}  fixed colour {colour} in {m.group(1)}({', '.join(args)[:60]}...)")

for line in sorted(bad):
    print(line)
print(f"{len(bad)} problem(s)")
sys.exit(1 if bad else 0)
