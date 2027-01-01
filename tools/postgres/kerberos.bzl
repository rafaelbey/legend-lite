"""THE POSTGRES THE KERBEROS TEST RUNS ON (docs/designs/2026-12-24-server-auth-delegation.md): the embedded one
(postgres.bzl) is built without Kerberos. conda-forge's build of the same version and what it loads, each pinned by
sha256: 28,840,363 bytes to download. Linux x86-64 only, a test's alone, in no shipped artifact.

A program of conda-forge's holds the path of its time zones as text, in the place its installer writes the real path;
the test does as the installer does (core's KerberosPostgres)."""

# conda-forge's package -> its sha256, and its licence
PACKAGES = {
    "linux-64/icu-79.1-py314hb486520_0": "9a339bedff62e63bb949383edc656956abef1f23663c879f7fcb66a004a18ef9",  # MIT
    "linux-64/keyutils-1.6.3-hebe6cf0_2": "924dd82710e33c07decb8e767a6ff6c2aaad812c350c8b933def7d90dc5d3e36",  # LGPL-2.1-or-later
    "linux-64/krb5-1.22.5-h60a1d8a_1": "88d3bdc12db7b95dfd5eff2cbe100b46e570633c222b6223e377320c62422a6d",  # MIT
    "linux-64/libiconv-1.18-h0cb94f2_3": "f943117edb9cd4d9c61cc972eee5a34291dc55ea7a6e9e38da104995841cbcb6",  # LGPL-2.1-only
    "linux-64/libpq-16.15-hb2dfd55_0": "95637692228cc40949204eca4128098e72e2bbd07d68342426ea5c42ecac3ab8",  # PostgreSQL
    "linux-64/libxml2-16-2.15.4-h8e18bcb_2": "3b856d9f0aebb61e94c5ad92796f176438f62e14054f2ce98674fabbab37adb3",  # MIT
    "linux-64/libzlib-1.3.2-hc0fcb76_4": "0b0ff174da9faea7d76cbb844cc6bc566a1bb2ab7a03d1d4d2959ea984d247c3",  # Zlib
    "linux-64/openssl-3.6.5-h781a0a9_0": "9c1533f1cf784f0e250919c0c9762d0b0e6bc727a79290ffb7cea1ceca1d038c",  # Apache-2.0
    "linux-64/postgresql-16.15-h23f1c25_0": "3e05e8d36881fd16ba48efc53230a1cb521e0d4af7436209f71c150cd6e0adb5",  # PostgreSQL
    "noarch/tzdata-2026e-h5d301ff_0": "2b7ca858879f183ce2dcc65b300f48a0133d5430550f35b23d80d405a0788dbf",  # LicenseRef-Public-Domain
}

# Python's own way to Kerberos and to the header a web request carries it in, for the test's Python caller: beside the
# library they load. Kerberos's package above holds MIT's kinit, by which a test's person signs in
PYTHON = {
    "linux-64/python-gssapi-1.12.0-py312h5b8417d_1": "5b59b201a9061ada33f127ce4214752afe25d12f72c73b57f12464f8f0b7f907",  # ISC
    "noarch/decorator-5.3.2-pyhd8ed1ab_0": "d8d1bd971c125888113839153f95fd93ce9c3771e97f41d254aa498d8d23505e",  # BSD-2-Clause
    "noarch/requests-gssapi-1.4.0-pyhd8ed1ab_0": "2adb63d27863523535090f39db3144d49a1baac2e8561af739810ec09e4f2c8c",  # ISC
}

def _kerberos_postgres_impl(rctx):
    for package, sha256 in (PACKAGES | PYTHON).items():
        name = package.split("/")[1]
        rctx.download_and_extract(
            url = "https://conda.anaconda.org/conda-forge/" + package + ".conda",
            sha256 = sha256,
            type = "zip",
            output = "package",
        )
        # a Python package for any machine holds site-packages alone, which its installer puts under Python's own
        pure = package in PYTHON and package.startswith("noarch/")
        rctx.extract("package/pkg-" + name + ".tar.zst", output = "pg/lib/python3.12" if pure else "pg")
        rctx.delete("package")
    rctx.file("pg/PG_ROOT", "postgres with Kerberos\n")
    rctx.file("BUILD.bazel", """\
load("@rules_python//python:defs.bzl", "py_library")

py_library(
    name = "python",
    testonly = True,
    srcs = glob(["pg/lib/python3.12/site-packages/**/*.py"]),
    data = glob(["pg/lib/*.so*", "pg/lib/python3.12/site-packages/**/*.so"]),
    imports = ["pg/lib/python3.12/site-packages"],
    visibility = ["//visibility:public"],
)

filegroup(
    name = "postgres",
    srcs = glob(
        ["pg/bin/**", "pg/lib/**", "pg/share/**"],
        exclude = ["pg/share/man/**", "pg/share/doc/**", "pg/share/terminfo/**", "pg/lib/python3.12/**", "**/* *"],
    ),
    visibility = ["//visibility:public"],
)

exports_files(["pg/PG_ROOT"])
""")

kerberos_postgres_repository = repository_rule(implementation = _kerberos_postgres_impl)

def _extension_impl(module_ctx):
    kerberos_postgres_repository(name = "kerberos_postgres")
    return module_ctx.extension_metadata(reproducible = True)

kerberos_postgres = module_extension(implementation = _extension_impl)
