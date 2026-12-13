"""Run the same backend gate locally and in CI (Python 3.9+, JDK 21).

    python3 scripts/test_backend.py h2
    python3 scripts/test_backend.py sqlite --shard 1/3 --offline
    python3 scripts/test_backend.py mysql --shard 2/3 --list

Use every shard 1/N through N/N at the same revision. Run sequentially in
one checkout, or use separate checkouts and databases for parallel jobs.
MySQL requires an already initialized disposable loopback database; the test
suite writes to it. Set SELFBLOG_TEST_MYSQL_{PORT,NAME,USERNAME,PASSWORD}.
This runner never imports schema-fresh-install.sql. Tests use classpath
configuration only; the application dotenv loader is explicitly disabled.
"""
import argparse
import hashlib
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import uuid
import xml.etree.ElementTree as ET


BACKEND = Path(__file__).resolve().parents[1] / "backend"
# Surefire defaults: Test*, *Test, *Tests, *TestCase (not helpers or nested classes).
TEST_NAME = re.compile(r"Test.*|.*Tests?|.*TestCase")


def select_tests(root, shard):
    classes = sorted(".".join(p.relative_to(root).with_suffix("").parts)
                     for p in root.rglob("*.java") if TEST_NAME.fullmatch(p.stem))
    if not classes:
        raise ValueError(f"No Java test classes found under {root}")
    match = re.fullmatch(r"([1-9][0-9]*)/([1-9][0-9]*)", shard)
    if not match:
        raise ValueError("Use a one-based shard such as 1/3")
    index, count = map(int, match.groups())
    if not index <= count <= len(classes):
        raise ValueError(f"Expected 1 <= index <= count <= {len(classes)}")
    # Interleave packages; keep fully qualified selectors even for identical file names.
    return sorted(classes, key=lambda name: name.rsplit(".", 1)[-1])[index - 1::count]


def environment(engine, work):
    # Never inherit the application's DB_TYPE, file path or DB credentials.
    app_keys = ("DB_", "SPRING_", "ADMIN_", "JWT_", "APP_", "UPLOAD_", "SELFBLOG_TEST_MYSQL_")
    env = {k: v for k, v in os.environ.items()
           if not k.upper().replace(".", "_").startswith(app_keys)}
    # JVM system properties have higher precedence than the environment.
    # Keep memory and instrumentation options, but reject connection/config overrides.
    for key in ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "MAVEN_OPTS", "MAVEN_ARGS"):
        if re.search(r"-D(db[._]|spring[._](config|datasource|application|profiles|sql)[._])",
                     env.get(key, ""), re.IGNORECASE):
            raise ValueError(f"Remove database or Spring overrides from {key} before running tests")
    if engine == "sqlite":
        env.update(DB_TYPE="sqlite", DB_URL_SQLITE=f"jdbc:sqlite:{work / 'test.db'}",
                   SPRING_SQL_INIT_MODE="never")
    elif engine == "mysql":
        for key in ("PORT", "NAME", "USERNAME", "PASSWORD"):
            variable = "SELFBLOG_TEST_MYSQL_" + key
            if not os.environ.get(variable):
                raise ValueError(f"Set {variable} for a disposable local MySQL database")
            env["DB_" + key] = os.environ[variable]
        if not re.fullmatch(r"[0-9]{1,5}", env["DB_PORT"]) or not 1 <= int(env["DB_PORT"]) <= 65535:
            raise ValueError("Invalid test MySQL port")
        if not re.fullmatch(r"[A-Za-z0-9_]+", env["DB_NAME"]):
            raise ValueError("Invalid test MySQL database name")
        env.update(DB_TYPE="mysql", DB_HOST="127.0.0.1", SPRING_SQL_INIT_MODE="never")
    return env


def maven(offline):
    if not offline:
        return [str(BACKEND / ("mvnw.cmd" if os.name == "nt" else "mvnw"))]
    # -o alone does not stop mvnw from downloading Maven on a cold machine.
    config = BACKEND / ".mvn/wrapper/maven-wrapper.properties"
    url = next(line.split("=", 1)[1] for line in config.read_text().splitlines()
               if line.startswith("distributionUrl="))
    home = Path(os.environ.get("MAVEN_USER_HOME") or Path.home() / ".m2")
    dist = home / "wrapper/dists" / Path(url).name.removesuffix("-bin.zip")
    # mvnw.cmd hashes the distribution URL; only the POSIX wrapper saves mvnw.url.
    if os.name == "nt":
        binary = dist / hashlib.sha256(url.encode("ascii")).hexdigest() / "bin/mvn.cmd"
        if binary.is_file():
            return [str(binary), "-o"]
    else:
        for marker in sorted(dist.glob("*/mvnw.url")):
            binary = marker.parent / "bin/mvn"
            if binary.is_file() and marker.read_text().strip() == url:
                return [str(binary), "-o"]
    raise ValueError("Warm the pinned Maven wrapper and dependency cache before using --offline")


def verify_reports(directory, suffix, expected):
    # A previous successful build must not mask a missing class on this attempt.
    reports = {}
    for report in directory.glob(f"TEST-*-{suffix}.xml"):
        name = report.name.removeprefix("TEST-").removesuffix(f"-{suffix}.xml")
        suite = ET.parse(report).getroot()
        counts = [int(suite.attrib[k]) for k in ("tests", "failures", "errors", "skipped")]
        if counts[0] < 1 or any(counts[1:]):
            raise ValueError(f"{name}: unexpected tests/failures/errors/skipped: {counts}")
        reports[name] = counts[0]
    missing = set(expected) - reports.keys()
    extra = reports.keys() - set(expected)
    if missing or extra:
        raise ValueError(f"Surefire mismatch: missing={sorted(missing)}, unexpected={sorted(extra)}")
    return sum(reports.values())


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("engine", type=str.lower, choices=("h2", "sqlite", "mysql"))
    parser.add_argument("--shard", default="1/1", help="one-based index/count, e.g. 2/3")
    parser.add_argument("--list", action="store_true", help="print selected classes without running Maven")
    parser.add_argument("--offline", action="store_true", help="require cached Maven and dependencies")
    args = parser.parse_args()
    classes = select_tests(BACKEND / "src/test/java", args.shard)
    if args.list:
        print(*classes, sep="\n")
        return 0

    suffix = args.engine + "-" + uuid.uuid4().hex[:12]
    command = maven(args.offline) + [
        "-B", "-ntp", "test", "-Dskip.npm=true", "-Dskip.installnodenpm=true",
        "-Dspring.config.location=classpath:/", "-Dselfblog.test.skip-dotenv=true",
        "-Dspring.test.context.cache.maxSize=10", f"-Dsurefire.reportNameSuffix={suffix}",
    ]
    if args.shard != "1/1":
        command.append("-Dtest=" + ",".join(classes))
    print(f"{args.engine} {args.shard}: expecting {len(classes)} classes", flush=True)
    with tempfile.TemporaryDirectory(prefix="selfblog-test-") as work:
        subprocess.run(command, cwd=BACKEND, env=environment(args.engine, Path(work)), check=True)
    tests = verify_reports(BACKEND / "target/surefire-reports", suffix, classes)
    print(f"{args.engine} {args.shard}: verified {len(classes)} classes, {tests} tests")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except subprocess.CalledProcessError as error:
        sys.exit(error.returncode)
    except (ValueError, OSError, ET.ParseError, KeyError) as error:
        sys.exit(f"Backend validation failed: {error}")
