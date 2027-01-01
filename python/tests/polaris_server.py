"""THE PINNED POLARIS (@embedded_polaris, tools/polaris), a catalog of Iceberg tables, FOR A PYTHON TEST: the server that
Java's tests start (testing's EmbeddedPolaris.java), started by the same program, and new, empty catalogs of its own."""

import contextlib
import json
import os
import subprocess
import urllib.parse
import urllib.request
import uuid
from collections.abc import Iterator
from pathlib import Path
from typing import Any

# who signs in to it: a server of this test's own, gone when it ends
ID, SECRET = "root", "localonly"
# never through a machine's own proxy
_OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


@contextlib.contextmanager
def polaris() -> Iterator[str]:
    """The address of a server of this test's own, stopped at the end."""
    runfiles = os.environ.get("RUNFILES_DIR") or os.environ.get("TEST_SRCDIR", "")
    started = subprocess.Popen(
        [os.environ["LEGEND_LITE_POLARIS"]],
        env={**os.environ, "RUNFILES_DIR": runfiles, "JAVA_RUNFILES": runfiles},
        stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,
        text=True,
    )
    assert started.stdin is not None and started.stdout is not None
    try:
        address = started.stdout.readline().strip()
        if not address:
            raise RuntimeError("Polaris did not start: its log is above")
        yield address
    finally:
        # it stops where its input ends
        started.stdin.close()
        started.wait(timeout=60)
        started.stdout.close()


def warehouse(address: str, folder: Path) -> str:
    """The name of a new, empty catalog, its tables in ``folder``."""
    name = f"w{uuid.uuid4().hex[:8]}"
    asked = {
        "grant_type": "client_credentials",
        "client_id": ID,
        "client_secret": SECRET,
        "scope": "PRINCIPAL_ROLE:ALL",
    }
    token = _sent(address, "POST", "/catalog/v1/oauth/tokens", urllib.parse.urlencode(asked), None)["access_token"]
    root = folder.as_uri()
    catalog = {
        "name": name,
        "type": "INTERNAL",
        "properties": {"default-base-location": root},
        "storageConfigInfo": {"storageType": "FILE", "allowedLocations": [root]},
    }
    _sent(address, "POST", "/management/v1/catalogs", json.dumps({"catalog": catalog}), token)
    grants = f"/management/v1/catalogs/{name}/catalog-roles/catalog_admin/grants"
    grant = {"type": "catalog", "privilege": "CATALOG_MANAGE_CONTENT"}
    _sent(address, "PUT", grants, json.dumps({"grant": grant}), token)
    return name


def _sent(address: str, method: str, path: str, body: str, token: str | None) -> dict[str, Any]:
    kind = "application/x-www-form-urlencoded" if token is None else "application/json"
    signed = {} if token is None else {"Authorization": f"Bearer {token}"}
    asked = urllib.request.Request(
        address + path, data=body.encode(), method=method, headers={"Content-Type": kind, **signed}
    )
    with _OPENER.open(asked) as answered:
        return json.loads(answered.read() or "{}")
