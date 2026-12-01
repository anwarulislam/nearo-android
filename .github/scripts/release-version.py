"""Print the release tag for a checkout, or nothing for a non-version tag push."""
import re
import subprocess
import sys

number = r"(?:0|[1-9][0-9]*)"
version_tag = re.compile(
    rf"v?({number})\.({number})(?:\.({number}))?"
    r"(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?"
    r"(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?"
)


def git(*args):
    return subprocess.check_output(["git", *args], text=True).splitlines()


def release_tag(ref):
    if ref.startswith("refs/tags/"):
        tag = ref.removeprefix("refs/tags/")
        return tag if version_tag.fullmatch(tag) else ""

    # Walk the release branch itself so a tag on a merged feature branch
    # doesn't change the version line. Git peels annotated tags for decoration.
    history = git("log", "--first-parent", "--decorate=full", "--decorate-refs=refs/tags/*", "--format=%D")
    major, minor, patch = 1, 0, -1
    for distance, decorations in enumerate(history):
        versions = []
        for decoration in decorations.split(", "):
            tag = decoration.removeprefix("tag: refs/tags/")
            match = version_tag.fullmatch(tag)
            if match:
                numbers = tuple(int(n or 0) for n in match.groups()[:3])
                versions.append((numbers, match[4] is None, tag))
        if versions:
            (major, minor, patch), _, tag = max(versions)
            if distance == 0:
                return tag
            break

    used = {tag.removeprefix("v") for tag in git("tag", "--list")}
    patch += 1
    while f"{major}.{minor}.{patch}" in used:
        patch += 1
    return f"v{major}.{minor}.{patch}"


if __name__ == "__main__":
    print(release_tag(sys.argv[1]))
