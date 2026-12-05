import hashlib
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(__file__))
from make_latest_json import (
    build_manifest, clean_subject, collect_git_notes, git_subjects, last_tag, notes_from_subjects,
)


class MakeLatestJsonTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.apk = os.path.join(self.dir.name, "app-release.apk")
        with open(self.apk, "wb") as f:
            f.write(b"fake apk bytes")

    def tearDown(self):
        self.dir.cleanup()

    def test_builds_manifest_with_hash_and_url(self):
        m = build_manifest(self.apk, 200, "0.2.0", "https://example.com/dl/", "заметки")
        self.assertEqual(m["versionCode"], 200)
        self.assertEqual(m["apkUrl"], "https://example.com/dl/app-release.apk")
        self.assertEqual(m["sha256"], hashlib.sha256(b"fake apk bytes").hexdigest())
        self.assertEqual(m["sizeBytes"], len(b"fake apk bytes"))

    def test_rejects_non_https_or_missing_slash(self):
        with self.assertRaises(SystemExit):
            build_manifest(self.apk, 1, "x", "http://example.com/dl/", "")
        with self.assertRaises(SystemExit):
            build_manifest(self.apk, 1, "x", "https://example.com/dl", "")

    def test_rejects_missing_file_and_bad_code(self):
        with self.assertRaises(SystemExit):
            build_manifest("/no/such.apk", 1, "x", "https://e.com/", "")
        with self.assertRaises(SystemExit):
            build_manifest(self.apk, 0, "x", "https://e.com/", "")


class FakeGit:
    """Подмена run_git: отвечает по заранее заданным ответам на команды."""

    def __init__(self, answers):
        self.answers = answers
        self.calls = []

    def __call__(self, args):
        self.calls.append(args)
        return self.answers.get(tuple(args))


class CleanSubjectTest(unittest.TestCase):
    def test_user_facing_types_lose_their_prefix(self):
        self.assertEqual(clean_subject("feat: уведомления об оценках"), "Уведомления об оценках")
        self.assertEqual(clean_subject("fix(parser): пропуски не читались."), "Пропуски не читались")
        self.assertEqual(clean_subject("perf!: быстрее старт"), "Быстрее старт")

    def test_plain_subjects_stay_and_get_a_capital(self):
        self.assertEqual(clean_subject("добавил теза в цели"), "Добавил теза в цели")

    def test_internal_and_noise_commits_are_skipped(self):
        for s in ["chore: bump", "test: добавил тест", "ci: yml", "docs: readme", "refactor: имена",
                  "Merge branch 'main'", "fixup! что-то", "squash! что-то", "WIP", "wip: потом", "", "  ", "feat:"]:
            self.assertIsNone(clean_subject(s), s)

    def test_long_subject_is_kept_whole(self):
        long = "слово " * 100
        self.assertEqual(clean_subject(long), long.strip()[0].upper() + long.strip()[1:])
        self.assertGreater(len(clean_subject("a" * 300)), 250)

    def test_unknown_prefix_like_a_sentence_is_kept(self):
        self.assertEqual(clean_subject("Важно: перешли на новый адрес"), "Важно: перешли на новый адрес")


class NotesFromSubjectsTest(unittest.TestCase):
    def test_one_line_per_item_without_repeats(self):
        subjects = ["feat: А", "chore: мусор", "fix: Б", "feat: а", "В"]
        self.assertEqual(notes_from_subjects(subjects), "А\nБ\nВ")

    def test_no_cap_by_default(self):
        subjects = [f"feat: пункт {i}" for i in range(40)]
        self.assertEqual(len(notes_from_subjects(subjects).splitlines()), 40)

    def test_explicit_cap(self):
        subjects = [f"feat: пункт {i}" for i in range(20)]
        self.assertEqual(len(notes_from_subjects(subjects, 5).splitlines()), 5)

    def test_nothing_useful_gives_empty(self):
        self.assertEqual(notes_from_subjects(["chore: a", "Merge x"]), "")
        self.assertEqual(notes_from_subjects([]), "")


class GitNotesTest(unittest.TestCase):
    def test_last_tag_is_used_when_head_is_ahead_of_it(self):
        git = FakeGit({("describe", "--tags", "--abbrev=0"): "v0.12.0"})
        self.assertEqual(last_tag(git), "v0.12.0")

    def test_when_head_sits_on_the_tag_the_previous_one_is_used(self):
        git = FakeGit({
            ("describe", "--tags", "--abbrev=0"): "v0.13.0",
            ("describe", "--tags", "--exact-match", "HEAD"): "v0.13.0",
            ("describe", "--tags", "--abbrev=0", "v0.13.0^"): "v0.12.0",
        })
        self.assertEqual(last_tag(git), "v0.12.0")

    def test_no_tags(self):
        self.assertIsNone(last_tag(FakeGit({})))

    def test_head_on_the_only_tag_means_no_previous(self):
        git = FakeGit({
            ("describe", "--tags", "--abbrev=0"): "v0.1.0",
            ("describe", "--tags", "--exact-match", "HEAD"): "v0.1.0",
        })
        self.assertIsNone(last_tag(git))

    def test_subjects_since_a_tag_skip_merges_in_git_itself(self):
        git = FakeGit({("log", "--no-merges", "--pretty=format:%s", "v0.12.0..HEAD"): "feat: А\nchore: Б"})
        self.assertEqual(git_subjects("v0.12.0", 30, git), ["feat: А", "chore: Б"])
        self.assertEqual(git_subjects("v0.99", 30, FakeGit({})), [])

    def test_without_a_tag_the_last_commits_are_used(self):
        git = FakeGit({("log", "--no-merges", "--pretty=format:%s", "-n", "30"): "fix: Раз"})
        self.assertEqual(git_subjects(None, 30, git), ["fix: Раз"])

    def test_collect_end_to_end_and_logging(self):
        git = FakeGit({
            ("describe", "--tags", "--abbrev=0"): "v0.12.0",
            ("describe", "--tags", "--exact-match", "HEAD"): None,
            ("log", "--no-merges", "--pretty=format:%s", "v0.12.0..HEAD"): "feat: Тезы в целях\ntest: тесты\nfix: Пропуски",
        })
        messages = []
        notes = collect_git_notes(None, 8, git, log=messages.append)
        self.assertEqual(notes, "Тезы в целях\nПропуски")
        self.assertIn("v0.12.0", messages[0])

    def test_explicit_since_tag_skips_the_tag_lookup(self):
        git = FakeGit({("log", "--no-merges", "--pretty=format:%s", "v0.1.0..HEAD"): "feat: Раз"})
        self.assertEqual(collect_git_notes("v0.1.0", 8, git), "Раз")
        self.assertFalse(any(c[0] == "describe" for c in git.calls))

    def test_empty_result_is_logged(self):
        messages = []
        self.assertEqual(collect_git_notes("v1", 8, FakeGit({}), log=messages.append), "")
        self.assertTrue(any("пустым" in m for m in messages))


class RealGitTest(unittest.TestCase):
    """Один сквозной прогон на настоящем git-репозитории (пропускается, если git нет)."""

    def test_real_repository(self):
        import shutil
        import subprocess
        if shutil.which("git") is None:
            self.skipTest("git не установлен")
        with tempfile.TemporaryDirectory() as d:
            def git(*args):
                subprocess.run(["git", "-C", d] + list(args), check=True, capture_output=True, text=True, encoding="utf-8")

            git("init", "-q")
            git("config", "user.email", "t@example.com")
            git("config", "user.name", "T")
            git("config", "commit.gpgsign", "false")
            for subject in ["feat: старое", "chore: тег"]:
                git("commit", "--allow-empty", "-q", "-m", subject)
            git("tag", "v0.1.0")
            for subject in ["feat: новая функция", "chore: уборка", "fix: исправлена ошибка", "WIP"]:
                git("commit", "--allow-empty", "-q", "-m", subject)

            def runner(args):
                done = subprocess.run(["git", "-C", d] + args, capture_output=True, text=True, encoding="utf-8")
                return done.stdout.strip() if done.returncode == 0 else None

            self.assertEqual(collect_git_notes(None, 8, runner), "Исправлена ошибка\nНовая функция")
            git("tag", "v0.2.0")  # HEAD теперь на теге: берутся коммиты с предыдущего
            self.assertEqual(collect_git_notes(None, 8, runner), "Исправлена ошибка\nНовая функция")


if __name__ == "__main__":
    unittest.main()
