"""THE CATALOG THE ICEBERG LOADING TESTS RUN ON (docs/designs/2026-12-27-iceberg-tables.md).

A real Apache Polaris -- the project's own server, pinned by version and sha256, downloaded from Apache and
unpacked by Bazel itself: no Docker, no host tool. A test starts it on the test's own Java (//testing EmbeddedPolaris),
all it knows in its memory, its catalogs' tables in folders of the test's. Test-only: nothing lite ships holds it.

Only server/ is kept: the admin tool and the start scripts are deleted at fetch. The jars are Java's, so one repository
serves every platform.
"""

VERSION = "1.10.0"

SHA256 = "b263c87e850f97e94af0d8c39db3462ca0e4f905a6247a214e45a2a8e6c78a8f"

def _embedded_polaris_impl(rctx):
    name = "polaris-bin-" + VERSION
    rctx.download_and_extract(
        url = [
            # Apache's mirrors keep the newest versions, its slower archive every one
            "https://dlcdn.apache.org/polaris/{v}/{n}.tgz".format(v = VERSION, n = name),
            "https://archive.apache.org/dist/polaris/{v}/{n}.tgz".format(v = VERSION, n = name),
        ],
        sha256 = SHA256,
        output = "polaris",
        stripPrefix = name,
    )
    rctx.delete("polaris/admin")
    rctx.delete("polaris/bin")

    # POLARIS_ROOT marks the install's root for the launcher (its server/ is beside it)
    rctx.file("polaris/POLARIS_ROOT", "polaris " + VERSION + "\n")
    rctx.file("BUILD.bazel", """\
# Apache Polaris {v}: the server, and the marker a test finds its root by.
filegroup(
    name = "polaris",
    srcs = glob(["polaris/server/**", "polaris/POLARIS_ROOT"]),
    visibility = ["//visibility:public"],
)

exports_files(["polaris/POLARIS_ROOT"])
""".format(v = VERSION))

embedded_polaris_repository = repository_rule(
    implementation = _embedded_polaris_impl,
    doc = "The pinned Polaris server, unpacked and trimmed to what a test starts.",
)
