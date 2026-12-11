#!/usr/bin/env python3
"""Linux end-to-end fixture for the DCISM installer. No production network calls."""
import argparse
import hashlib
from http.client import HTTPConnection
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import shlex
import shutil
import signal
import ssl
import subprocess
import sys
import tempfile
import threading
import time
import urllib.request
import zipfile

REV = "3cb94e780b38073cf87725506910cddb8a3304e6"
REPO = Path(__file__).resolve().parents[2]
SELF = Path(__file__).resolve()
PASSWORD = "Synthetic-Only-Database-2026"
ADMIN_PASSWORD = "Synthetic-Only-Administrator-2026"


def run(*args, **kwargs):
    return subprocess.run(args, check=True, **kwargs)


class FixtureProxy(BaseHTTPRequestHandler):
    """TLS terminates here, as at the production reverse proxy."""
    def log_message(self, *args):
        pass

    def forward(self):
        headers = {name: value for name, value in self.headers.items()
                   if name.lower() not in {"connection", "forwarded"} and not name.lower().startswith("x-forwarded-")}
        headers.update({"X-Forwarded-Proto": "https", "X-Forwarded-Host": self.headers["Host"],
                        "X-Forwarded-Port": str(self.server.server_port)})
        connection = HTTPConnection("127.0.0.1", 20363, timeout=20)
        try:
            size = int(self.headers.get("Content-Length", 0))
            connection.request(self.command, self.path, body=self.rfile.read(size) if size else None, headers=headers)
            response = connection.getresponse()
            body = response.read()
            self.send_response_only(response.status)
            for name, value in response.getheaders():
                if name.lower() not in {"transfer-encoding", "connection", "content-length"}:
                    self.send_header(name, value)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        finally:
            connection.close()

    do_GET = forward
    do_POST = forward


def start_https_fixture(temp, java_home):
    cert, key, trust = [temp / name for name in ("fixture.crt", "fixture.key", "fixture.p12")]
    run("openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1", "-subj", "/CN=localhost",
        "-addext", "subjectAltName=DNS:localhost", "-out", str(cert), "-keyout", str(key),
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    run(str(java_home / "bin/keytool"), "-importcert", "-noprompt", "-alias", "fixture",
        "-file", str(cert), "-keystore", str(trust), "-storetype", "PKCS12", "-storepass", "changeit",
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    server = ThreadingHTTPServer(("127.0.0.1", 0), FixtureProxy)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(cert, key)
    server.socket = context.wrap_socket(server.socket, server_side=True)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server, trust


def fixture_home():
    return Path(os.environ["FIXTURE_HOME"])


def pid_file(home):
    return home / "fixture-pm2.pid"


def java_process(pid):
    try:
        return Path(os.readlink(f"/proc/{pid}/exe")).name == "java"
    except OSError:
        return False


def wait_http(process=None):
    deadline = time.monotonic() + 90
    while time.monotonic() < deadline:
        if process and process.poll() is not None:
            raise RuntimeError("Fixture application exited during startup.")
        try:
            with urllib.request.urlopen("http://127.0.0.1:20363/login", timeout=2) as response:
                if response.status == 200:
                    return
        except OSError:
            pass
        time.sleep(0.5)
    raise RuntimeError("Fixture application failed to start.")


def stop_fixture(home):
    record = pid_file(home)
    if not record.exists():
        return
    pid = int(record.read_text())
    if java_process(pid):
        os.kill(pid, signal.SIGTERM)
        deadline = time.monotonic() + 30
        while java_process(pid):
            if time.monotonic() >= deadline:
                raise RuntimeError("Fixture JVM did not stop.")
            time.sleep(0.2)
    record.unlink(missing_ok=True)


def pm2(args):
    home = fixture_home()
    record = pid_file(home)
    launcher = home / "start-smartstock"
    if args == ["pid", "smartstock"]:
        pid = int(record.read_text()) if record.exists() else 0
        print(pid if java_process(pid) else 0)
    elif args == ["stop", "smartstock"]:
        stop_fixture(home)
    elif args == ["restart", "smartstock"]:
        stop_fixture(home)
        with (home / "fixture-application.log").open("ab") as log:
            proc = subprocess.Popen([str(launcher)], cwd=home, stdout=log, stderr=log, start_new_session=True)
        record.write_text(str(proc.pid))
    elif args == ["jlist"]:
        print(json.dumps([{"name": "smartstock", "pm2_env": {"exec_mode": "fork_mode", "pm_exec_path": str(launcher)}}]))
    else:
        raise RuntimeError(f"Unexpected PM2 fixture command: {args}")


def gh(args):
    cmd = " ".join(args)
    if "branches/frontend-professor-demo" in cmd or "--json headSha" in cmd:
        print(REV)
    elif "/environments/dcism-production" in cmd:
        print("true")
    elif args[:3] == ["api", "--method", "POST"]:
        data = json.load(sys.stdin)
        with (fixture_home() / "dispatches").open("a") as log:
            print(data["inputs"]["deploy"], file=log)
        print(102 if data["inputs"]["deploy"] else 101)
    elif "--json jobs" in cmd:
        print(42)
    elif "--log" in args:
        print(f"Server deployment and public health checks passed for {REV}.")
    elif args[:2] != ["run", "watch"]:
        raise RuntimeError(f"Unexpected GitHub fixture command: {args}")


def ssh(args):
    assert "StrictHostKeyChecking=yes" in args and args[-1] == "/bin/bash -s"
    home = fixture_home()
    payload = sys.stdin.buffer.read()
    (home / "actual-transfer.bash").write_bytes(payload)
    if os.environ["INSTALL_SCENARIO"] == "collision":
        # Restore the reported bug in the actual transferred program. The runtime reader sets this to false.
        payload = payload.replace(b'readonly migration_sql_path="$install_dir/google-link.sql"',
                                  b'readonly migration_sql_path="$install_dir/google-link.sql"\nmigration=$migration_sql_path', 1)
        payload = payload.replace(b'"$migration_tool" migrate "$1" "$2" "$migration_sql_path"',
                                  b'"$migration_tool" migrate "$1" "$2" "$migration"', 1)
    if os.environ["INSTALL_SCENARIO"] == "missing":
        payload = payload.replace(b'set_stage replay-prior-backup\n',
                                  b'set_stage replay-prior-backup\n    rm -- "$migration_sql_path"\n', 1)
    env = dict(os.environ, HOME=str(home), GIT_CONFIG_COUNT="1",
               GIT_CONFIG_KEY_0=f"url.{os.environ['FIXTURE_ORIGIN']}.insteadOf",
               GIT_CONFIG_VALUE_0="https://github.com/Jireh021426/SmartStock.git")
    # Intentionally unrelated cwd. Every remote path must come from the remote HOME.
    result = subprocess.run(["/bin/bash", "-s"], cwd=home / "unrelated working directory", input=payload, env=env)
    sys.exit(result.returncode)


def shim(mode, args):
    if mode == "ssh":
        ssh(args)
    elif mode == "gh":
        gh(args)
    elif mode == "pm2":
        pm2(args)
    elif mode == "curl":
        if "https://smartstock.dcism.org/login" in args:
            print("SmartStock\n200", end="")
        else:
            os.execv("/usr/bin/curl", ["curl", *args])
    elif mode == "timeout":
        if args[:3] == ["25m", "bash", "mvnw"]:
            assert subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip() == REV
            Path("target").mkdir(exist_ok=True)
            shutil.copyfile(os.environ["FIXTURE_CANDIDATE"], "target/smartstock-0.0.1-SNAPSHOT.jar")
        elif args[-2:] == ["auth-https", "https://smartstock.dcism.org"]:
            if os.environ["INSTALL_SCENARIO"] == "insecure-probe":
                args[-2:] = ["auth", "20363"]
            else:
                # Trust the fixture certificate only in the HTTPS client. Do not disable TLS validation.
                args[2:2] = ["-Djavax.net.ssl.trustStore=" + os.environ["FIXTURE_TRUST"],
                             "-Djavax.net.ssl.trustStorePassword=changeit"]
                args[-1] = os.environ["FIXTURE_HTTPS_ORIGIN"]
            os.execv("/usr/bin/timeout", ["timeout", *args])
        else:
            os.execv("/usr/bin/timeout", ["timeout", *args])


def test(prior, candidate):
    if sys.platform != "linux":
        raise RuntimeError("Run this fixture on Linux; it verifies application identities through /proc.")
    java_home = Path(os.environ["JAVA_HOME"]).resolve()
    with tempfile.TemporaryDirectory(prefix="smartstock installer integration ") as temporary:
        temp = Path(temporary)
        home = temp / "remote home"
        state = home / "smartstock-runtime/.deployment"
        libexec = home / ".local/libexec"
        bin_dir = temp / "isolated commands"
        for path in (state, libexec, bin_dir, home / "unrelated working directory", home / "tools"):
            path.mkdir(parents=True)
        state.chmod(0o700)
        (home / "tools/java21").symlink_to(java_home, target_is_directory=True)
        for name in ("ssh", "gh", "pm2", "curl", "timeout"):
            path = bin_dir / name
            path.write_text(f'#!/bin/bash\nexec python3 {shlex.quote(str(SELF))} --shim {name} "$@"\n')
            path.chmod(0o755)
        origin = temp / "fixture-origin.git"
        run("git", "init", "--bare", str(origin), stdout=subprocess.DEVNULL)
        run("git", "push", str(origin), f"{REV}:refs/heads/frontend-professor-demo", cwd=REPO)
        run("git", "clone", "-b", "frontend-professor-demo", str(origin), str(home / "smartstock.dcism.org"))
        live_jar = home / "smartstock-runtime/live.jar"
        live_db = home / "smartstock-runtime/live.mv.db"
        shutil.copyfile(prior, live_jar)
        old_worker = subprocess.check_output(["git", "show", "7d2c0e5:tools/deployment/deploy-dcism.sh"], cwd=REPO)
        for name in ("smartstock-deploy", "smartstock-deploy.backup-20261211-104050"):
            (libexec / name).write_bytes(old_worker)
            (libexec / name).chmod(0o700)
        (state / "paths.sh").write_text(f"LIVE_JAR={shlex.quote(str(live_jar))}\nH2_FILE={shlex.quote(str(live_db))}\n")
        (state / "paths.sh").chmod(0o600)
        baseline = subprocess.check_output(["git", "rev-parse", "a3ea423"], cwd=REPO, text=True).strip()
        (state / "deployed-sha").write_text(baseline + "\n")
        runtime = {
            "SMARTSTOCK_DB_USER": "sa", "SMARTSTOCK_DB_PASSWORD": PASSWORD,
            "SMARTSTOCK_ADMIN_PASSWORD": ADMIN_PASSWORD, "SMARTSTOCK_MIGRATION_ENABLED": "false",
            "SPRING_DATASOURCE_URL": "jdbc:h2:file:" + str(live_db)[:-6],
            "SERVER_SERVLET_SESSION_COOKIE_SECURE": "true", "SERVER_SERVLET_SESSION_COOKIE_SAME_SITE": "lax",
            "SERVER_FORWARD_HEADERS_STRATEGY": "framework",
            "SERVER_ADDRESS": "127.0.0.1", "SERVER_PORT": "20363",
        }
        fixture_config = home / "runtime-safety.properties"
        fixture_config.write_text("spring.jpa.hibernate.ddl-auto=validate\nspring.sql.init.mode=never\n")
        runtime["SPRING_CONFIG_ADDITIONAL_LOCATION"] = fixture_config.as_uri()
        launcher = home / "start-smartstock"
        launcher.write_text("#!/bin/bash\n" + "".join(f"export {key}={shlex.quote(value)}\n" for key,value in runtime.items())
                            + f"exec {shlex.quote(str(java_home / 'bin/java'))} -jar {shlex.quote(str(live_jar))}\n")
        launcher.chmod(0o700)
        env = dict(os.environ, HOME=str(home), FIXTURE_HOME=str(home), FIXTURE_ORIGIN=str(origin),
                   FIXTURE_CANDIDATE=str(candidate), DCISM_LIVE_SHA=baseline, PATH=f"{bin_dir}:{os.environ['PATH']}")
        original = state / "install-backup.r8gtfD"
        original.mkdir(mode=0o700)
        proxy, trust = start_https_fixture(temp, java_home)
        env.update(FIXTURE_TRUST=str(trust), FIXTURE_HTTPS_ORIGIN=f"https://localhost:{proxy.server_port}")
        try:
            with (home / "fixture-seed.log").open("wb") as log:
                seed = subprocess.Popen([str(java_home / "bin/java"), "-jar", str(live_jar)], cwd=home,
                                        env=dict(env, **(runtime | {"SPRING_JPA_HIBERNATE_DDL_AUTO": "create"})),
                                        stdout=log, stderr=log)
                try:
                    wait_http(seed)
                finally:
                    seed.terminate()
                    seed.wait(timeout=30)
            h2 = temp / "h2.jar"
            with zipfile.ZipFile(candidate) as jar:
                h2.write_bytes(jar.read("BOOT-INF/lib/h2-2.2.224.jar"))
            run(str(java_home / "bin/java"), "-cp", str(h2), "org.h2.tools.Shell",
                "-url", runtime["SPRING_DATASOURCE_URL"], "-user", "sa", "-password", PASSWORD, "-sql",
                "INSERT INTO employee (active,created_at,full_name,password_hash,role,username,google_subject) "
                "VALUES(TRUE,CURRENT_TIMESTAMP,'Fixture employee','fixture-hash','MANAGER','fixture-user','fixture-subject')")
            shutil.copyfile(live_db, original / "database.mv.db")
            digest = hashlib.sha256((original / "database.mv.db").read_bytes()).hexdigest()
            (original / "checksums").write_text(f"{digest}  database.mv.db\n")
            run(str(bin_dir / "pm2"), "restart", "smartstock", env=env)
            wait_http()
            for scenario in ("collision", "missing", "insecure-probe", "success", "resume-transition", "resume-ready"):
                if scenario == "resume-transition":
                    migrated = next(path for path in state.glob("install-backup.*")
                                    if (path / "migrated-rehearsal.mv.db").exists())
                    shutil.copytree(migrated, state / "install-backup.wIZ3cD")
                    # Simulate the reported recovered launcher after the migration committed.
                    shutil.copyfile(migrated / "launcher.before", launcher)
                    run(str(bin_dir / "pm2"), "restart", "smartstock", env=env)
                    wait_http()
                pid_before = pid_file(home).read_text()
                options = ["--continue"] if scenario.startswith("resume-") else []
                result = subprocess.run(["bash", "tools/deployment/install-dcism-worker.sh", *options], cwd=REPO,
                                        env=dict(env, INSTALL_SCENARIO=scenario), capture_output=True, text=True,
                                        timeout=300)
                output = result.stdout + result.stderr
                print(output, end="")
                assert ADMIN_PASSWORD not in output and PASSWORD not in output
                if scenario in ("collision", "missing", "insecure-probe"):
                    assert result.returncode != 0 and pid_file(home).read_text() == pid_before
                    assert not (home / "dispatches").exists()
                    assert (libexec / "smartstock-deploy").read_bytes() == old_worker
                    if scenario == "collision":
                        assert "Missing filesystem input: false" in output
                        assert f"Java working directory: {home / 'unrelated working directory'}" in output
                        assert f"Resolved filesystem input: {home / 'unrelated working directory' / 'false'}" in output
                    elif scenario == "missing":
                        assert "cannot open verified input" in output and "google-link.sql" in output
                    else:
                        assert "set-cookie secure=true" in output and "cookies-eligible-for-login=false" in output
                        assert "POST login status=403" in output
                else:
                    assert result.returncode == 0, output
                    assert "Deployment confirmed for" in output
                    assert "set-cookie secure=true" in output and "GET employees status=200" in output
                    if scenario == "success":
                        assert "[stage] replay-prior-backup: migration and candidate contract passed" in output
                    else:
                        assert "[stage] continuation: no live migration required" in output
                        assert "[stage] apply-rehearsed-live-migration" not in output
                        assert (pid_file(home).read_text() == pid_before) == (scenario == "resume-ready")
            assert (home / "dispatches").read_text().splitlines() == ["False", "True"] * 3
            assert hashlib.sha256((original / "database.mv.db").read_bytes()).hexdigest() == digest
            stop_fixture(home)
            rows = subprocess.check_output([str(java_home / "bin/java"), "-cp", str(h2), "org.h2.tools.Shell",
                "-url", runtime["SPRING_DATASOURCE_URL"] + ";IFEXISTS=TRUE;ACCESS_MODE_DATA=r",
                "-user", "sa", "-password", PASSWORD, "-sql",
                "SELECT google_subject, google_link_version FROM employee WHERE username='fixture-user'"], text=True)
            assert "fixture-subject" in rows and "(1 row" in rows
        finally:
            stop_fixture(home)
            proxy.shutdown()
            proxy.server_close()
    print("Linux HTTPS proxy, secure-cookie regression, migration, and both continuation modes passed.")


if __name__ == "__main__":
    if len(sys.argv) > 1 and sys.argv[1] == "--shim":
        shim(sys.argv[2], sys.argv[3:])
    else:
        parser = argparse.ArgumentParser(description=__doc__)
        parser.add_argument("prior_jar", type=Path)
        parser.add_argument("candidate_jar", type=Path)
        opts = parser.parse_args()
        test(opts.prior_jar.resolve(), opts.candidate_jar.resolve())
