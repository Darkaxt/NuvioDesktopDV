#!/usr/bin/env python3
"""The player page runs from an exported folder: a file it loads must also be exported."""
from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[2]
PAGE = ROOT / "composeApp/src/desktopMain/resources/player-ui/controls.html"
BRIDGE = ROOT / "composeApp/src/desktopMain/kotlin/com/nuvio/app/features/player/desktop/NativePlayerBridge.kt"


class PlayerPageExportTest(unittest.TestCase):
    def test_every_script_and_stylesheet_is_exported(self):
        page = PAGE.read_text(encoding="utf-8")
        loaded = set(re.findall(r'<script src="([^"]+)"', page) + re.findall(r'<link rel="stylesheet" href="([^"]+)"', page))
        exported = set(re.findall(r'"([^"]+)" to read\w+\(', BRIDGE.read_text(encoding="utf-8")))
        self.assertIn("controls.js", loaded)
        self.assertEqual(set(), loaded - exported)


if __name__ == "__main__":
    unittest.main()
