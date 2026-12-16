"""The server as the folder it ships in: its deploy jar with DuckDB's C library beside it."""

load("@bazel_lib//lib:copy_file.bzl", "COPY_FILE_TOOLCHAINS", "copy_file_action")

def _server_folder_impl(ctx):
    folder = ctx.label.name

    # Real copies under their own names, in one folder: the server finds DuckDB's library beside the jar its classes
    # were loaded from, under the platform's name (DuckDbConnector.besideTheJar).
    jar = ctx.actions.declare_file(folder + "/" + ctx.file.jar.basename)
    copy_file_action(ctx, ctx.file.jar, jar)
    library = ctx.actions.declare_file(folder + "/" + ctx.file.library.basename)
    copy_file_action(ctx, ctx.file.library, library)
    files = [jar, library]
    return [
        DefaultInfo(files = depset(files), runfiles = ctx.runfiles(files = files)),
        OutputGroupInfo(jar = depset([jar])),
    ]

server_folder = rule(
    implementation = _server_folder_impl,
    attrs = {
        "jar": attr.label(allow_single_file = [".jar"], mandatory = True, doc = "The server's deploy jar."),
        "library": attr.label(allow_single_file = True, mandatory = True, doc = "DuckDB's C library for the platform."),
    },
    # bazel_lib's pinned coreutils: no shell on any platform
    toolchains = COPY_FILE_TOOLCHAINS,
    doc = """The server as one folder to ship, named after the target: its deploy jar, and DuckDB's C library beside it
under the platform's name. `java -jar <folder>/<jar>` reads DuckDB with no `--duckdb-library`: the server looks beside
its jar. The output group `jar` is the jar alone (a test names it to start it).""",
)
