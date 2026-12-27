"""Сверка выпуска с последней публичной версией Android."""
import re
import subprocess
import sys
from pathlib import Path

gradle = "android/app/build.gradle"
pattern = r"(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*)){2}"


def version(source):
    name, = re.findall(r'(?m)^\s*versionName\s+"(' + pattern + r')"\s*$', source)
    code, = re.findall(r'(?m)^\s*versionCode\s*=\s*(\d+)\s*$', source)
    return name, int(code)


def compare(tag, current, previous):
    name, code = current
    old, number = previous
    if tag != "v" + old or code > 2100000000:
        raise ValueError("Некорректный тег или код Android")
    if current == previous:
        return False
    if tuple(map(int, name.split("."))) <= tuple(map(int, old.split("."))) or code <= number:
        raise ValueError("Увеличьте versionName и versionCode")
    return True


if __name__ == "__main__":
    tag = sys.argv[1]
    if not re.fullmatch("v" + pattern, tag):
        raise ValueError("Неподдерживаемый тег выпуска")
    current = version(Path(gradle).read_text(encoding="utf-8"))
    # Первый тег создан до импорта исходников в публичный Git.
    previous = ("0.2.1", 3) if tag == "v0.2.1" else version(subprocess.check_output(
        ["git", "show", f"refs/tags/{tag}:{gradle}"], encoding="utf-8"))
    publish = compare(tag, current, previous)
    print(f"previous={tag}")
    print(f"version={current[0]}")
    print(f"publish={str(publish).lower()}")
