"""THE PINNED POSTGRES (@embedded_postgres, tools/postgres) FOR A PYTHON TEST, started as Java's tests start it
(testing's EmbeddedPostgres.java): its cluster in a folder of the test's own, on a free port of this machine alone, the
C locale, UTF-8 and UTC, and no password. initdb refuses root: tools/postgres/as_unprivileged.sh."""

import contextlib
import os
import socket
import subprocess
import tempfile
import time
from collections.abc import Iterator
from pathlib import Path

USER = "postgres"


@contextlib.contextmanager
def postgres() -> Iterator[int]:
    """The port of a server of this test's own, stopped at the end."""
    tools = Path(os.environ["LEGEND_LITE_POSTGRES_ROOT"]).resolve().parent / "bin"
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as folder:
        cluster, log = Path(folder, "cluster"), Path(folder, "log")
        made = [tools / "initdb", "-D", cluster, "-U", USER, "-A", "trust", "-E", "UTF8", "--no-locale", "--no-sync"]
        subprocess.run(made, check=True, stdout=subprocess.DEVNULL)
        with socket.create_server(("127.0.0.1", 0)) as free:
            port = free.getsockname()[1]
        settings = {
            "listen_addresses": "'127.0.0.1'",
            "unix_socket_directories": "''",
            "fsync": "off",
            "TimeZone": "'UTC'",
            "port": port,
        }
        with open(cluster / "postgresql.conf", "a", encoding="utf-8") as conf:
            conf.writelines(f"{name} = {value}\n" for name, value in settings.items())
        with open(log, "wb") as out:
            server = subprocess.Popen([tools / "postgres", "-D", cluster], stdout=out, stderr=subprocess.STDOUT)
        try:
            _wait(server, cluster / "postmaster.pid", log)
            yield port
        finally:
            server.terminate()
            server.wait(timeout=60)


def _wait(server: subprocess.Popen, pid_file: Path, log: Path) -> None:
    """Until the server says it is ready: the eighth line of its own pid file, whose first is its process."""
    deadline = time.monotonic() + 120
    while time.monotonic() < deadline:
        if server.poll() is not None:
            break
        with contextlib.suppress(FileNotFoundError):
            said = [line.strip() for line in pid_file.read_text(encoding="utf-8").split("\n")]
            if len(said) >= 8 and said[0] == str(server.pid) and said[7] == "ready":
                return
        time.sleep(0.05)
    raise RuntimeError(f"Postgres did not start:\n{log.read_text(encoding='utf-8')}")
