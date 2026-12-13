"""Fast offline contract tests for the backend validation entrypoint."""
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from test_backend import BACKEND, environment, main, select_tests, verify_reports


class RunnerTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)

    def test_three_shards_match_the_full_inventory_exactly_once(self):
        source = BACKEND / "src/test/java"
        full = select_tests(source, "1/1")
        shards = [select_tests(source, f"{i}/3") for i in (1, 2, 3)]
        self.assertCountEqual(full, [name for shard in shards for name in shard])
        self.assertLessEqual(max(map(len, shards)) - min(map(len, shards)), 1)

    def test_surefire_names_and_identical_basenames(self):
        names = ["TestAlpha", "AlphaTest", "AlphaTests", "AlphaTestCase", "Helper"]
        for package in ("a", "b"):
            (self.root / package).mkdir()
            for name in reversed(names):
                (self.root / package / f"{name}.java").touch()
        self.assertEqual(select_tests(self.root, "1/2"), ["a." + n for n in sorted(names[:-1])])
        self.assertEqual(select_tests(self.root, "2/2"), ["b." + n for n in sorted(names[:-1])])
        for shard in ("0/3", "1/0", "4/3", "1/9", "2"):
            with self.subTest(shard=shard), self.assertRaises(ValueError):
                select_tests(self.root, shard)

    def test_only_current_complete_successful_reports_count(self):
        def write(name, suffix="now", tests=3, failures=0, errors=0, skipped=0):
            (self.root / f"TEST-{name}-{suffix}.xml").write_text(
                f'<testsuite tests="{tests}" failures="{failures}" errors="{errors}" skipped="{skipped}"/>')

        expected = ["a.XTest", "b.XTest"]
        write("a.XTest")
        write("b.XTest", "stale")
        with self.assertRaises(ValueError):
            verify_reports(self.root, "now", expected)
        for counts in (dict(tests=0), dict(failures=1), dict(errors=1), dict(skipped=1)):
            write("b.XTest", **counts)
            with self.subTest(counts=counts), self.assertRaises(ValueError):
                verify_reports(self.root, "now", expected)
        write("b.XTest", tests=7)
        self.assertEqual(verify_reports(self.root, "now", expected), 10)
        with self.assertRaises(ValueError):
            verify_reports(self.root, "now", ["b.XTest"])

    @patch.dict(os.environ, {"SPRING_APPLICATION_JSON": "app", "spring.config.location": "file:app",
                            "DB_TYPE": "mysql", "DB_HOST": "app", "DB_URL_SQLITE": "app.db",
                            "SPRING_DATASOURCE_URL": "app", "SPRING_SQL_INIT_MODE": "always"}, clear=True)
    def test_never_reuse_application_connections(self):
        self.assertEqual(environment("h2", self.root), {})
        sqlite = environment("sqlite", self.root)
        self.assertEqual(sqlite["DB_URL_SQLITE"], f"jdbc:sqlite:{self.root / 'test.db'}")
        self.assertEqual(sqlite["SPRING_SQL_INIT_MODE"], "never")
        with self.assertRaises(ValueError):
            environment("mysql", self.root)

    @patch.dict(os.environ, {"JAVA_TOOL_OPTIONS": "-Xmx512m -DDB_TYPE=mysql"}, clear=True)
    def test_rejects_database_overrides_in_jvm_options(self):
        with self.assertRaisesRegex(ValueError, "JAVA_TOOL_OPTIONS"):
            environment("sqlite", self.root)

    @patch("sys.argv", ["test_backend.py", "mysql"])
    @patch.dict(os.environ, {"SELFBLOG_TEST_MYSQL_PORT": "3306", "SELFBLOG_TEST_MYSQL_NAME": "temp",
                            "SELFBLOG_TEST_MYSQL_USERNAME": "tester", "SELFBLOG_TEST_MYSQL_PASSWORD": "fixture"},
                clear=True)
    @patch("test_backend.verify_reports", return_value=1)
    @patch("test_backend.subprocess.run")
    def test_runner_disables_external_configuration_and_keeps_password_off_command(self, run, verify):
        with patch("builtins.print"):
            self.assertEqual(main(), 0)
        command = run.call_args.args[0]
        self.assertIn("-Dspring.config.location=classpath:/", command)
        self.assertIn("-Dselfblog.test.skip-dotenv=true", command)
        self.assertNotIn("fixture", " ".join(command))
        self.assertEqual(run.call_args.kwargs["env"]["DB_HOST"], "127.0.0.1")
        self.assertEqual(run.call_args.kwargs["env"]["DB_PASSWORD"], "fixture")
        verify.assert_called_once()


if __name__ == "__main__":
    unittest.main()
