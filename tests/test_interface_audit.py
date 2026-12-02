"""Source/preservation guards, NOT Compose interaction or visual acceptance tests."""
import importlib.util
import json
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location("interface_audit", ROOT / "scripts/audit_interface_source.py")
AUDIT = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(AUDIT)
APP = ROOT / "composeApp/src/commonMain/kotlin/com/nuvio/app"


class InterfaceSourceAuditTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.report = AUDIT.collect()

    def test_every_separated_original_body_matches_published_baseline(self):
        originals = self.report["retained_original_bodies"]
        self.assertGreaterEqual(len(originals), 77)
        for entry in originals:
            with self.subTest(path=entry["path"], name=entry["name"]):
                self.assertEqual("exact_body_match", entry["status"])

    def test_all_declared_app_routes_have_android_registrations(self):
        self.assertGreaterEqual(len(self.report["routes"]), 25)
        for route in self.report["routes"]:
            with self.subTest(route=route["name"]):
                self.assertTrue(route["registered_in_MainAppContent"])

    def test_separated_presentations_do_not_drop_previously_used_callbacks(self):
        # Parameter-reference check only: presence cannot establish correct invocation.
        for source_set in ("commonMain", "fullCommonMain"):
            base = ROOT / "composeApp/src" / source_set / "kotlin/com/nuvio/app"
            for path in base.rglob("*.kt"):
                functions = AUDIT.functions(path.read_text())
                for modern in functions:
                    if not modern["name"].startswith("Modern"):
                        continue
                    original = next((f for f in functions
                        if f["name"] == "Original" + modern["name"][6:]
                        and f["parameters"] == modern["parameters"]), None)
                    if original is None:
                        continue
                    for param in modern["parameters"]:
                        if not re.match(r"on[A-Z]", param):
                            continue
                        used = lambda f: re.search(r"\b" + param + r"\b", f["code"])
                        if used(original):
                            with self.subTest(path=str(path.relative_to(ROOT)), function=modern["name"], callback=param):
                                self.assertTrue(used(modern))

    def test_classic_and_floating_navigation_both_dispatch_on_selected_interface(self):
        code = (APP / "core/ui/NavigationBar.kt").read_text()
        declarations = AUDIT.functions(code)
        for name in ("NuvioNavigationBar", "NuvioClassicNavigationBar"):
            body = next(f["code"] for f in declarations if f["name"] == name)
            self.assertIn("isModernInterface", body)
            self.assertIn("ModernScopedNavigationBar", body)
        self.assertIn("if (isModernInterface)", (APP / "core/ui/FloatingNavigationBar.kt").read_text())

    def test_restore_changes_only_the_interface_preference_in_source(self):
        repository = (APP / "features/settings/InterfaceStyleRepository.kt").read_text()
        select = next(f["code"] for f in AUDIT.functions(repository) if f["name"] == "select")
        self.assertIn("ThemeSettingsStorage.saveInterfaceStyle(style.key)", select)
        self.assertNotRegex(select, r"clear\(|reset\(|navigate\(|Player\w*Repository|Download\w*Repository")
        self.assertIn("fun restoreOriginal() = select(InterfaceStyle.Original)", repository)
        self.assertIn("InterfaceStyleRepository::restoreOriginal", (APP / "features/settings/InterfaceStyleSettings.kt").read_text())
        for path in (APP / "MainAppContent.kt", APP / "AppNavigationSupport.kt"):
            self.assertNotRegex(path.read_text(), r"key\(\s*(?:interfaceStyle|isModernInterface)")

    def test_unfinished_audit_cannot_be_reported_as_runtime_acceptance(self):
        self.assertTrue(self.report["release_gate"].startswith("BLOCKED"))
        self.assertTrue(all(m["runtime_status"] == "not_exercised" for m in self.report["modal_panel_selector_calls"]))
        gate = json.loads((ROOT / "docs/INTERFACE_RELEASE_GATE.json").read_text())
        if gate.get("implementation_status") != "ready_for_build":
            self.assertFalse(gate["apk_packaging_allowed"])
        workflow = (ROOT / ".github/workflows/build-nuvio-enhanced.yml").read_text()
        modern_job = workflow.split("  build-interface-apk:", 1)[1]
        self.assertLess(modern_job.index("Require implementation-ready source"), modern_job.index(":androidApp:assembleFullRelease"))
        self.assertIn('TASKS=":composeApp:compileAndroidMain :composeApp:testAndroidHostTest"', workflow)
        for job in ("build-nuvio-apk", "build-repaired-apk", "build-interface-apk"):
            # Inspect the job prefix independently of its later historical shell scripts.
            prefix = workflow.split("  " + job + ":", 1)[1]
            self.assertLess(prefix.index("Require implementation-ready source"), prefix.index("Set up JDK 17"))

    def test_kotlin_scanner_ignores_comments_and_literal_braces(self):
        source = '@Composable\nfun Example(a: String = "}") { /* { /* } */ } */ val s = "{"; callback() }'
        result = AUDIT.functions(source)
        self.assertEqual(1, len(result))
        self.assertEqual("Example", result[0]["name"])
        self.assertTrue(result[0]["composable"])
        self.assertIn("callback()", result[0]["code"])


if __name__ == "__main__":
    unittest.main()
