"""Refuse a NuvioDV version that users of a published release would not get as an update.

The version is <upstream version>.<n>, like 0.1.45.64. <n> restarts at 1 with every new upstream version and
has no upper limit. Releases up to 0.1.45-nuviodv.63 wrote it as <upstream version>-nuviodv.<n>. Upstream's own
tags have three numbers and do not count. VERSION_CODE never restarts: the Windows installer version is 1.2.<VERSION_CODE>.
"""

import re
import subprocess
import sys

VERSION_FILE = "composeApp/Configuration/DesktopVersion.properties"
MAX_CODE = 65535  # the largest third number Windows Installer compares


NEW_FORM = re.compile(r"(\d+)\.(\d+)\.(\d+)\.([1-9]\d*)")
OLD_FORM = re.compile(r"(\d+)\.(\d+)\.(\d+)-nuviodv\.([1-9]\d*)")


def parse(name):
    match = NEW_FORM.fullmatch(name) or OLD_FORM.fullmatch(name)
    if match is None:
        raise ValueError(f"Not a NuvioDV version: {name}")
    *upstream, count = map(int, match.groups())
    return tuple(upstream), count


def check(name, code, published):
    """published: {version name: version code} of every published release."""
    upstream, count = parse(name)
    if NEW_FORM.fullmatch(name) is None:
        raise ValueError(f"A new release is named {'.'.join(map(str, upstream))}.{count}, not {name}")
    versions = [parse(other) for other in published]
    newest = max((base for base, _ in versions), default=None)
    if newest is not None and upstream < newest:
        raise ValueError(f"{name} is older than the published releases")
    same_upstream = [n for base, n in versions if base == upstream]
    if not same_upstream and count != 1:
        raise ValueError(f"The first release on this upstream version must end in .1, not {name}")
    if same_upstream and count <= max(same_upstream):
        raise ValueError(f"{name} must be above .{max(same_upstream)}")
    highest = max(published.values(), default=0)
    if not highest < code <= MAX_CODE:
        raise ValueError(f"VERSION_CODE {code} must be above {highest} and at most {MAX_CODE}")


def parse_file(text):
    entries = sorted(re.findall(r"(?m)^\s*(VERSION_NAME|VERSION_CODE)\s*=\s*(\S+)", text))
    if [key for key, _ in entries] != ["VERSION_CODE", "VERSION_NAME"]:
        raise ValueError(f"{VERSION_FILE} must have one VERSION_NAME and one VERSION_CODE")
    return entries[1][1], int(entries[0][1])


def read(ref):
    text = subprocess.run(["git", "show", f"{ref}:{VERSION_FILE}"], check=True, capture_output=True, text=True).stdout
    return parse_file(text)


def published_releases():
    tags = subprocess.run(["git", "tag", "--list"], check=True, capture_output=True, text=True).stdout.split()
    tags = [tag for tag in tags if NEW_FORM.fullmatch(tag) or OLD_FORM.fullmatch(tag)]
    if not tags:
        raise ValueError("No published release tags found; fetch them first")
    return {tag: read(tag)[1] for tag in tags}


if __name__ == "__main__":
    try:
        check(*read(sys.argv[1] if len(sys.argv) > 1 else "HEAD"), published_releases())
    except ValueError as error:
        sys.exit(str(error))
