import unittest
from pathlib import Path

from nuviodv_release_title import title

WORKFLOW = Path(__file__).resolve().parents[1] / "workflows/desktop-release.yml"


class ReleaseTitleTest(unittest.TestCase):
    def test_title_is_exactly_the_old_form_until_the_switch_is_off(self):
        self.assertEqual("1.1.0-nuviodv.54", title("1.1.0.54", old_form=True))
        self.assertEqual("0.1.46-nuviodv.1000", title("0.1.46.1000", old_form=True))
        self.assertEqual("1.1.0.54", title("1.1.0.54", old_form=False))

    def test_refuses_other_versions(self):
        for version in ("1.1.0", "1.1.0-nuviodv.54", "1.1.0.0", "v1.1.0.54", "1.1.0.54.1"):
            with self.subTest(version), self.assertRaises(ValueError):
                title(version)

    def test_the_workflow_publishes_with_this_title(self):
        workflow = WORKFLOW.read_text(encoding="utf-8")
        self.assertIn(".github/scripts/nuviodv_release_title.py", workflow)
        self.assertIn('--title "${RELEASE_TITLE}"', workflow)


if __name__ == "__main__":
    unittest.main()
