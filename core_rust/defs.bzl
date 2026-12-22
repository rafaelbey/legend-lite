"""no_overlay: a Java target with no jar, what //core_rust:swap names when no layer is swapped.

Every junit_test and java_run names //core_rust:swap first among its deps (tools/junit/defs.bzl,
tools/java_run/defs.bzl). With the flag unset that is a target of this rule: it provides an empty JavaInfo, so it adds
no jar to any class path and no input to any action -- the build is main's. A layer with nothing to swap yet is one
of these too.
"""

load("@rules_java//java/common:java_common.bzl", "java_common")
load("@rules_java//java/common:java_info.bzl", "JavaInfo")

def _no_overlay_impl(ctx):
    return [java_common.merge([])]

no_overlay = rule(
    implementation = _no_overlay_impl,
    doc = "A Java dependency that carries no jar.",
)

def _swap_name_impl(ctx):
    out = ctx.actions.declare_file(ctx.label.name + ".txt")
    ctx.actions.write(out, ctx.attr._swap.label.name + "\n")
    return [DefaultInfo(files = depset([out]))]

swap_name = rule(
    implementation = _swap_name_impl,
    attrs = {"_swap": attr.label(default = "//core_rust:swap")},
    doc = "A file naming the overlay target the flag //core_rust:swap names in this build: `none` when unset.",
)

def _package_jars_impl(ctx):
    jars = [
        jar
        for dep in ctx.attr.deps
        for jar in dep[JavaInfo].transitive_runtime_jars.to_list()
        if jar.owner != None and jar.owner.package == ctx.attr.package and jar.owner.repo_name == ""
    ]
    out = ctx.actions.declare_file(ctx.label.name + ".txt")
    ctx.actions.write(out, "".join([jar.short_path + "\n" for jar in jars]))
    return [DefaultInfo(files = depset([out]), runfiles = ctx.runfiles(files = [out] + jars))]

package_jars = rule(
    implementation = _package_jars_impl,
    attrs = {
        "deps": attr.label_list(providers = [JavaInfo], mandatory = True),
        "package": attr.string(mandatory = True),
    },
    doc = "A file listing, by runfiles path, the runtime jars of `deps` that the Bazel package `package` builds, " +
          "with those jars as its runfiles: main's own jars as FILES for a test that reads class files " +
          "(under a swap a class loaded by name may be the overlay's shadow).",
)
