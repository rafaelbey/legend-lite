"""The embedded Polaris repository: one for every platform (the server is Java), lazily fetched."""

load(":polaris.bzl", "embedded_polaris_repository")

def _embedded_polaris_impl(module_ctx):
    embedded_polaris_repository(name = "embedded_polaris")
    return module_ctx.extension_metadata(reproducible = True)

embedded_polaris = module_extension(implementation = _embedded_polaris_impl)
