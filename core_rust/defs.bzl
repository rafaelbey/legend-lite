"""no_overlay: a Java target with no jar, what //core_rust:swap names when no layer is swapped.

Every junit_test and java_run names //core_rust:swap first among its deps (tools/junit/defs.bzl,
tools/java_run/defs.bzl). With the flag unset that is a target of this rule: it provides an empty JavaInfo, so it adds
no jar to any class path and no input to any action -- the build is main's. A layer with nothing to swap yet is one
of these too.
"""

load("@rules_java//java/common:java_common.bzl", "java_common")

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
