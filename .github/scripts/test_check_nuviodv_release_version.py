import unittest
from unittest import mock

import check_nuviodv_release_version
from check_nuviodv_release_version import check, parse_file, published_releases

PUBLISHED = {"0.1.44-nuviodv.51": 101, "0.1.45-nuviodv.52": 102, "0.1.45-nuviodv.61": 111}


class ReleaseVersionTest(unittest.TestCase):
    def test_accepts(self):
        for name, code in [("0.1.45.62", 112), ("0.1.46.1", 112), ("0.1.46.1", 115)]:
            with self.subTest(name):
                check(name, code, PUBLISHED)

    def test_the_count_may_grow_digits(self):
        for old in (99, 255, 999):
            check(f"0.1.45.{old + 1}", 200, {f"0.1.45.{old}": 199})

    def test_counts_on_from_both_forms(self):
        published = PUBLISHED | {"0.1.45.62": 112}
        check("0.1.45.63", 113, published)
        for name in ("0.1.45.61", "0.1.45.62"):
            with self.subTest(name), self.assertRaises(ValueError):
                check(name, 113, published)

    def test_only_our_tags_are_published_releases(self):
        tags = "0.1.44\n0.1.9-alpha\n0.1.45-beta.1\n0.1.45-nuviodv.61\n0.1.45.62\n"
        with mock.patch.object(check_nuviodv_release_version.subprocess, "run", return_value=mock.Mock(stdout=tags)), \
                mock.patch.object(check_nuviodv_release_version, "read", side_effect=lambda tag: (tag, 7)):
            self.assertEqual({"0.1.45-nuviodv.61": 7, "0.1.45.62": 7}, published_releases())

    def test_reads_one_name_and_one_code(self):
        self.assertEqual(("0.1.46.1", 112), parse_file("VERSION_NAME=0.1.46.1\nVERSION_CODE=112\n"))
        for text in ("VERSION_NAME=0.1.46.1\nVERSION_CODE=47\nVERSION_CODE=113\n", "VERSION_CODE=112\n"):
            with self.subTest(text), self.assertRaises(ValueError):
                parse_file(text)

    def test_refuses(self):
        for name, code in [
            ("0.1.46.62", 112),  # not restarted
            ("0.1.45.0", 112),
            ("0.1.45.1", 112),  # restarted on the same upstream version
            ("0.1.45.61", 112),
            ("0.1.44.62", 112),
            ("0.1.46.1", 47),  # upstream's code taken over in a merge
            ("0.1.45.62", 111),
            ("0.1.45.62", 65536),
            ("0.1.46-beta", 112),
            ("0.1.46", 112),
            ("0.1.45-nuviodv.62", 112),  # the old form
        ]:
            with self.subTest(f"{name} {code}"), self.assertRaises(ValueError):
                check(name, code, PUBLISHED)


if __name__ == "__main__":
    unittest.main()
