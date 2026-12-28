import unittest

from check_nuviodv_release_version import check

PUBLISHED = {"0.1.44-nuviodv.51": 101, "0.1.45-nuviodv.52": 102, "0.1.45-nuviodv.61": 111}


class ReleaseVersionTest(unittest.TestCase):
    def test_accepts(self):
        for name, code in [("0.1.45-nuviodv.62", 112), ("0.1.46-nuviodv.1", 112), ("0.1.46-nuviodv.1", 115)]:
            with self.subTest(name):
                check(name, code, PUBLISHED)

    def test_the_count_may_grow_digits(self):
        for old in (99, 255, 999):
            check(f"0.1.45-nuviodv.{old + 1}", 200, {f"0.1.45-nuviodv.{old}": 199})

    def test_refuses(self):
        for name, code in [
            ("0.1.46-nuviodv.62", 112),  # not restarted
            ("0.1.45-nuviodv.0", 112),
            ("0.1.45-nuviodv.1", 112),  # restarted on the same upstream version
            ("0.1.45-nuviodv.61", 112),
            ("0.1.44-nuviodv.62", 112),
            ("0.1.46-nuviodv.1", 47),  # upstream's code taken over in a merge
            ("0.1.45-nuviodv.62", 111),
            ("0.1.45-nuviodv.62", 65536),
            ("0.1.46-beta", 112),
        ]:
            with self.subTest(f"{name} {code}"), self.assertRaises(ValueError):
                check(name, code, PUBLISHED)


if __name__ == "__main__":
    unittest.main()
