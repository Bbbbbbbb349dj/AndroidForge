#!/usr/bin/env python3
"""Inventory interface source without claiming rendered coverage or functional success.

The inventory is intentionally conservative: reaching a themed primitive is NOT a
screen redesign. Original body comparisons are independent of the Modern inventory.
No Gradle, APK packaging, network access, or device interaction is performed here.
"""
import argparse
import hashlib
import json
import re
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BASELINE = "850b366"
SOURCE_SETS = ("commonMain", "fullCommonMain", "androidMain", "androidFull", "androidPlaystore",
               "iosMain", "iosFull", "iosAppStore", "desktopMain")
FUNCTION = re.compile(r"\bfun\s+(\w+)\s*\(")
MODALS = re.compile(r"\b(\w*(?:Dialog|BottomSheet|Modal|Panel|Selector|Picker))\s*\(")
PRIMITIVES = re.compile(r"\b(?:Nuvio\w+|Settings\w+|Modern\w+|DialogOption|MenuItem)\s*\(")


def mask_non_code(text):
    """Mask comments/literals, preserving offsets/newlines; nested Kotlin comments work.

    String templates are masked as part of their literal. This is a source inventory,
    not a Kotlin compiler or call-graph resolver.
    """
    out = list(text)
    i = 0
    while i < len(text):
        end = i
        if text.startswith("//", i):
            end = text.find("\n", i)
            if end < 0:
                end = len(text)
        elif text.startswith("/*", i):
            depth, end = 1, i + 2
            while end < len(text) and depth:
                if text.startswith("/*", end):
                    depth += 1
                    end += 2
                elif text.startswith("*/", end):
                    depth -= 1
                    end += 2
                else:
                    end += 1
        elif text.startswith('"""', i):
            end = text.find('"""', i + 3)
            end = len(text) if end < 0 else end + 3
        elif text[i] in ('"', "'"):
            quote, end = text[i], i + 1
            while end < len(text):
                if text[end] == "\\":
                    end += 2
                elif text[end] == quote:
                    end += 1
                    break
                else:
                    end += 1
        if end > i:
            for j in range(i, min(end, len(text))):
                if out[j] != "\n":
                    out[j] = " "
            i = end
        else:
            i += 1
    return "".join(out)


def close_at(code, start, opening, closing):
    depth = 0
    for i in range(start, len(code)):
        if code[i] == opening:
            depth += 1
        elif code[i] == closing:
            depth -= 1
            if not depth:
                return i
    raise ValueError(f"Unclosed {opening} at {start}")


def functions(text):
    code = mask_non_code(text)
    found = []
    for match in FUNCTION.finditer(code):
        po = code.index("(", match.start())
        pc = close_at(code, po, "(", ")")
        # Only block-bodied declarations. Do not mistake an expression-body lambda
        # or the following function's block for this declaration's body.
        cursor = pc + 1
        while cursor < len(code) and code[cursor] not in "={":
            if code.startswith("fun ", cursor):
                break
            cursor += 1
        if cursor >= len(code) or code[cursor] != "{":
            continue
        end = close_at(code, cursor, "{", "}") + 1
        # Parameter signature ignores defaults so overloads still match the baseline.
        params = re.findall(r"(?:^|[,\n])\s*(\w+)\s*:", code[po + 1:pc])
        prefix = code[max(0, match.start() - 700):match.start()]
        prefix = re.split(r"[{}]", prefix)[-1]
        found.append({"name": match.group(1), "parameters": params,
                      "line": text.count("\n", 0, match.start()) + 1,
                      "composable": "@Composable" in prefix,
                      "body": text[cursor:end], "code": code[cursor:end],
                      "start": match.start(), "end": end})
    return found


def baseline_text(path):
    result = subprocess.run(["git", "show", f"{BASELINE}:{path}"], cwd=ROOT,
                            text=True, capture_output=True)
    return result.stdout if result.returncode == 0 else None


def collect():
    files, originals, modals = [], [], []
    for source_set in SOURCE_SETS:
        base = ROOT / "composeApp/src" / source_set / "kotlin/com/nuvio/app"
        for path in sorted(base.rglob("*.kt")):
            text = path.read_text()
            rel = str(path.relative_to(ROOT))
            declarations = functions(text)
            composables = [f for f in declarations if f["composable"]]
            if not composables:
                continue
            entries = []
            for f in composables:
                code = f["code"]
                dispatch = "isModernInterface" in code or "LocalInterfaceStyle" in code
                entries.append({"name": f["name"], "line": f["line"],
                    "presentation_evidence": "retained_original" if f["name"].startswith("Original") else
                    "modern_implementation" if f["name"].startswith("Modern") else
                    "explicit_mode_branch" if dispatch else "shared_or_unreviewed",
                    "shared_primitive_calls": sorted(set(PRIMITIVES.findall(code)))})
            original_functions = [f for f in declarations if f["name"].startswith("Original")]
            if original_functions:
                old = baseline_text(rel)
                old_functions = functions(old) if old is not None else []
                for f in original_functions:
                    name = f["name"][8:]
                    matches = [o for o in old_functions if o["name"] == name and o["parameters"] == f["parameters"]]
                    old_body = matches[0]["body"] if len(matches) == 1 else None
                    originals.append({"path": rel, "name": f["name"], "line": f["line"],
                        "parameters": f["parameters"],
                        "baseline_body_sha256": hashlib.sha256(old_body.encode()).hexdigest() if old_body else None,
                        "current_body_sha256": hashlib.sha256(f["body"].encode()).hexdigest(),
                        "status": "exact_body_match" if old_body == f["body"] else
                        "body_changed_review_required" if old_body else "baseline_match_unresolved"})
            code = mask_non_code(text)
            for m in MODALS.finditer(code):
                if re.search(r"fun\s+$", code[max(0, m.start() - 6):m.start()]):
                    continue
                owners = [f for f in declarations if f["start"] <= m.start() < f["end"]]
                owner = min(owners, key=lambda f: f["end"] - f["start"]) if owners else None
                modals.append({"path": rel, "line": text.count("\n", 0, m.start()) + 1,
                    "call": m.group(1), "owner": owner["name"] if owner else None,
                    "runtime_status": "not_exercised"})
            files.append({"path": rel, "composables": entries})
    routes_text = (ROOT / "composeApp/src/commonMain/kotlin/com/nuvio/app/navigation/Routes.kt").read_text()
    main = (ROOT / "composeApp/src/commonMain/kotlin/com/nuvio/app/MainAppContent.kt").read_text()
    registrations = set(re.findall(r"entry<(\w+)>", main))
    routes = [{"name": name, "registered_in_MainAppContent": name in registrations,
               "both_mode_navigation_test": "not_exercised"}
              for name in re.findall(r"data (?:class|object) (\w+Route)\b", routes_text)]
    settings = (ROOT / "composeApp/src/commonMain/kotlin/com/nuvio/app/features/settings/SettingsModels.kt").read_text()
    settings = settings.split("internal enum class SettingsPage(", 1)[1].split(") {", 1)[1]
    settings_pages = re.findall(r"^    (\w+)\(\s*$", settings, re.M)
    return {"baseline": BASELINE, "source_sets": list(SOURCE_SETS), "scope": "static_source_inventory_not_runtime_acceptance",
        "release_gate": "BLOCKED: redesign and dual-mode runtime audit incomplete; do not package APK",
        "routes": routes, "settings_pages": settings_pages, "files": files,
        "retained_original_bodies": originals, "modal_panel_selector_calls": modals,
        "limitations": ["Lexical inventory, not a Kotlin-resolved call graph.",
            "Shared primitives do not establish a complete screen redesign.",
            "Native XML/SwiftUI, embedded third-party views and OS-owned prompts need separate runtime review; this inventory covers app-package Kotlin composables only.",
            "Exact original body matches do not establish original rendering: callees/theme can differ.",
            "Callback invocation, hit testing, state restoration, persistence across process death and A/V require runtime tests."]}


def markdown(report):
    lines = ["# Dual-interface source audit", "", "> **BLOCKED — not a completed visual or functional audit. No APK may be packaged on this evidence.**", "",
        "This report inventories every detected block-bodied composable in the listed source sets, every declared navigation route, settings-page entry, and dialog/sheet/panel/selector call site. A source reference is not a runtime pass.", "",
        "## Navigation routes", "", "| Route | Android registration found | Both-mode navigation |", "|---|---|---|"]
    for r in report["routes"]:
        lines.append(f"| {r['name']} | {'Yes' if r['registered_in_MainAppContent'] else 'NOT FOUND'} | Not exercised |")
    lines += ["", "## Settings destinations", "", ", ".join(report["settings_pages"]), "",
        "Each destination still needs phone/tablet, Modern/Original, back navigation, selected/disabled/error states and persistence checks.", "",
        "## Screen / UI-file source inventory", "", "**Unreviewed/shared is a gap, not a pass.** Even explicit branches still need visual and interaction acceptance.", "",
        "| File | Explicit mode branches | Modern bodies | Retained Original bodies | Shared/unreviewed composables |", "|---|---:|---:|---:|---:|"]
    for f in report["files"]:
        counts = {key: sum(c["presentation_evidence"] == key for c in f["composables"])
                  for key in ("explicit_mode_branch", "modern_implementation", "retained_original", "shared_or_unreviewed")}
        lines.append("| `" + f["path"].replace("composeApp/src/", "") + "` | " + " | ".join(str(v) for v in counts.values()) + " |")
    originals = report["retained_original_bodies"]
    lines += ["", "## Retained Original bodies", "",
        f"Compared {len(originals)} separated function bodies with `{BASELINE}` (overloads matched by parameter names).",
        "Exact-body matches: " + str(sum(o["status"] == "exact_body_match" for o in originals)) + ".",
        "", "Body differences / unresolved matches must be reviewed; they are not silently accepted:", ""]
    for o in originals:
        if o["status"] != "exact_body_match":
            lines.append(f"- `{o['path']}:{o['line']}` `{o['name']}` — {o['status']}")
    lines += ["", "## Modal / panel / selector inventory", "",
        f"{len(report['modal_panel_selector_calls'])} lexical call sites recorded with file/line/owner in `INTERFACE_SOURCE_AUDIT.json`. Every site is **not exercised** until a runtime scenario is recorded.", "",
        "## Limits", ""] + ["- " + x for x in report["limitations"]]
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output-dir", default="docs")
    args = parser.parse_args()
    report = collect()
    output = ROOT / args.output_dir
    output.mkdir(parents=True, exist_ok=True)
    (output / "INTERFACE_SOURCE_AUDIT.json").write_text(json.dumps(report, indent=2) + "\n")
    (output / "INTERFACE_SOURCE_AUDIT.md").write_text(markdown(report))
    print(json.dumps({"ui_files": len(report["files"]), "routes": len(report["routes"]),
        "settings_pages": len(report["settings_pages"]), "modal_calls": len(report["modal_panel_selector_calls"]),
        "original_bodies": len(report["retained_original_bodies"]),
        "original_body_differences": sum(o["status"] != "exact_body_match" for o in report["retained_original_bodies"])}))
