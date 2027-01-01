"""FIREFOX, FOR THE ONE TEST THAT SIGNS IN BY KERBEROS FROM A BROWSER (docs/designs/2026-12-24-server-auth-delegation.md).
The Chromium the other tests run (extensions.bzl) sends a person's ticket but hands it on only where a policy file in a
system folder says so, which a test may not write; Firefox takes both as settings of its profile.

Mozilla's own build (its SHA256SUMS) and geckodriver, Mozilla's server that drives it over HTTP, from conda-forge: each
pinned by sha256, both MPL-2.0. 85,495,448 and 1,877,576 bytes. Linux x86-64 only, a test's alone, in no shipped artifact.
"""

_FIREFOX = "153.9.0esr"
_GECKODRIVER = "geckodriver-0.37.1-hbf1d777_0"

def _firefox_impl(rctx):
    rctx.download_and_extract(
        url = "https://archive.mozilla.org/pub/firefox/releases/%s/linux-x86_64/en-US/firefox-%s.tar.xz" % (_FIREFOX, _FIREFOX),
        sha256 = "59d3245692ab4522bac50a8fe06d55e5783f95fe0bae9416bc93b113d3d8bc99",
    )
    rctx.download_and_extract(
        url = "https://conda.anaconda.org/conda-forge/linux-64/" + _GECKODRIVER + ".conda",
        sha256 = "60cf809fd1aedcfe98ca558f032f756a03f0ab176e7960543c2f064645e8025a",
        type = "zip",
        output = "package",
    )
    rctx.extract("package/pkg-" + _GECKODRIVER + ".tar.zst", output = "geckodriver")
    rctx.delete("package")
    rctx.file("BUILD.bazel", """\
filegroup(
    name = "firefox",
    srcs = glob(["firefox/**"], exclude = ["**/* *"]) + ["geckodriver/bin/geckodriver"],
    visibility = ["//visibility:public"],
)

exports_files(["firefox/firefox", "geckodriver/bin/geckodriver"])
""")

_firefox_repository = repository_rule(implementation = _firefox_impl)

def _extension_impl(module_ctx):
    _firefox_repository(name = "firefox_linux64")
    return module_ctx.extension_metadata(reproducible = True)

firefox = module_extension(implementation = _extension_impl)
