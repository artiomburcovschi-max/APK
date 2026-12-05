#!/usr/bin/env python3
"""
Делает latest.json для проверки обновлений в приложении.

Пример:
  python tools/make_latest_json.py app-release.apk \
      --version-code 200 --version-name 0.2.0 \
      --base-url https://github.com/ИМЯ/agenda-site/releases/download/v0.2.0/ \
      --notes "Аналитика и даты оценок" > latest.json

Описание можно не писать руками, а взять из коммитов с последнего тега:
  python tools/make_latest_json.py app-release.apk \
      --version-code 1300 --version-name 0.13.0 \
      --base-url https://github.com/ИМЯ/APK/releases/download/v0.13.0/ \
      --notes-from-git > latest.json

Что попадёт в notes: темы коммитов (git log --no-merges) от последнего тега до HEAD, по одной на строку.
Если HEAD сам стоит на последнем теге (релиз уже помечен), берутся коммиты от предыдущего тега.
Пропускаются служебные: merge, fixup!/squash!, WIP и типы chore/test/ci/docs/build/style/refactor.
Ничего не обрезается: ни длинные темы, ни длинный список (окно «Что нового» прокручивается); --max-notes N ограничивает число пунктов.
У feat:/fix:/perf: префикс убирается. Эти строки читают люди в окне «Что нового», поэтому тему
коммита лучше писать понятно для пользователя. Что именно вошло, скрипт пишет в stderr (JSON идёт в stdout).
--notes "..." главнее: если он задан, git не читается. --since-tag v0.12.0 задаёт начало вручную.

versionCode и versionName должны совпадать с теми, что собраны в APK (см. build.gradle.kts).
"""
import argparse
import hashlib
import json
import os
import re
import subprocess
import sys


def sha256_of(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


# ---------- описание из git ----------

# Темы коммитов с этими типами про внутреннюю кухню, пользователю они ни к чему
INTERNAL_TYPES = {"chore", "test", "tests", "ci", "docs", "build", "style", "refactor", "revert"}
USER_TYPES = {"feat", "feature", "fix", "perf"}
_TYPE_PREFIX = re.compile(r"^([a-zA-Z]+)(\([^)]*\))?!?:\s*(.*)$")
_SKIP_START = ("merge ", "merge:", "fixup!", "squash!", "wip", "revert ", "initial commit")


def clean_subject(subject):
    """Тема коммита -> строка для пользователя или None, если коммит служебный."""
    text = subject.strip()
    if not text or text.lower().startswith(_SKIP_START):
        return None
    m = _TYPE_PREFIX.match(text)
    if m:
        kind, rest = m.group(1).lower(), m.group(3).strip()
        if kind in INTERNAL_TYPES:
            return None
        if kind in USER_TYPES:
            text = rest
    text = text.rstrip(". ").strip()
    if not text:
        return None
    return text[0].upper() + text[1:]  # тему не обрезаем: окно «Что нового» в приложении прокручивается


def notes_from_subjects(subjects, max_items=0):
    """Список тем коммитов -> notes: по строке на пункт, без повторов. max_items=0: все, иначе не больше max_items."""
    seen = set()
    lines = []
    for subject in subjects:
        line = clean_subject(subject)
        if line is None or line.lower() in seen:
            continue
        seen.add(line.lower())
        lines.append(line)
        if max_items and len(lines) >= max_items:
            break
    return "\n".join(lines)


def run_git(args):
    """Запускает git и возвращает вывод; None, если git вернул ошибку (нет тегов, не репозиторий)."""
    try:
        done = subprocess.run(["git"] + args, capture_output=True, text=True, encoding="utf-8")
    except FileNotFoundError:
        raise SystemExit("git не найден: поставь git или передай --notes вручную")
    return done.stdout.strip() if done.returncode == 0 else None


def last_tag(git=run_git):
    """Последний тег; если HEAD уже стоит на нём, предыдущий (релиз помечают до сборки). None: тегов нет."""
    tag = git(["describe", "--tags", "--abbrev=0"])
    if not tag:
        return None
    if git(["describe", "--tags", "--exact-match", "HEAD"]) == tag:
        return git(["describe", "--tags", "--abbrev=0", tag + "^"]) or None
    return tag


NO_TAG_LIMIT = 30  # тегов нет: берём столько последних коммитов


def git_subjects(since_tag, limit=NO_TAG_LIMIT, git=run_git):
    """Темы коммитов (без merge) от тега до HEAD (все); без тега последние limit штук."""
    args = ["log", "--no-merges", "--pretty=format:%s"]
    args += [since_tag + "..HEAD"] if since_tag else ["-n", str(limit)]
    out = git(args)
    return out.splitlines() if out else []


def collect_git_notes(since_tag=None, max_items=0, git=run_git, log=None):
    """notes из git. since_tag не задан: берётся последний тег. max_items=0: все пункты.
    log(text) получает пояснения для автора релиза."""
    log = log or (lambda text: None)
    tag = since_tag or last_tag(git)
    if tag:
        log(f"notes из коммитов с {tag}")
    else:
        log("тегов нет: беру последние коммиты")
    subjects = git_subjects(tag, NO_TAG_LIMIT, git)
    notes = notes_from_subjects(subjects, max_items)
    if not notes:
        log("подходящих коммитов не нашлось, notes будет пустым")
    return notes


def build_manifest(apk_path, version_code, version_name, base_url, notes):
    if not os.path.isfile(apk_path):
        raise SystemExit(f"Файл не найден: {apk_path}")
    if not base_url.startswith("https://") or not base_url.endswith("/"):
        raise SystemExit("--base-url должен начинаться с https:// и заканчиваться на /")
    if version_code <= 0:
        raise SystemExit("--version-code должен быть положительным числом")
    return {
        "versionCode": version_code,
        "versionName": version_name,
        "apkUrl": base_url + os.path.basename(apk_path),
        "sha256": sha256_of(apk_path),
        "sizeBytes": os.path.getsize(apk_path),
        "notes": notes,
    }


def main():
    p = argparse.ArgumentParser(description="Генератор latest.json")
    p.add_argument("apk")
    p.add_argument("--version-code", type=int, required=True)
    p.add_argument("--version-name", required=True)
    p.add_argument("--base-url", required=True)
    p.add_argument("--notes", default="")
    p.add_argument("--notes-from-git", action="store_true",
                   help="собрать notes из коммитов с последнего тега (если --notes не задан)")
    p.add_argument("--since-tag", default=None, help="с какого тега брать коммиты (по умолчанию последний)")
    p.add_argument("--max-notes", type=int, default=0,
                   help="сколько пунктов максимум (по умолчанию 0: все; окно в приложении прокручивается)")
    a = p.parse_args()
    notes = a.notes
    if not notes and a.notes_from_git:
        notes = collect_git_notes(a.since_tag, a.max_notes, log=lambda t: print(t, file=sys.stderr))
        if notes:
            print("--- notes ---\n" + notes + "\n-------------", file=sys.stderr)
    data = build_manifest(a.apk, a.version_code, a.version_name, a.base_url, notes)
    json.dump(data, sys.stdout, ensure_ascii=False, indent=2)
    print()


if __name__ == "__main__":
    main()
