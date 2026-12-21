# Parked for the server stage

The Rust port's pieces that live inside main's `native/`, `python/` and `datacube/` trees. Stage O (step O3,
2026-12-20) put those trees back to main's exactly, so the pieces are parked here, not built, until the server stage
makes a `native_rust` image beside main's (the survey's section E):

- `native/native.patch`: the port's whole difference in `native/` against main at `5947f98e7b` -- `RustLibrary.java`
  (the Rust library loaded inside the GraalVM image), its two call sites (`Compiler`, `ModelHome`), `BUILD.bazel`'s
  image flags and the image's foreign-downcall metadata. `git apply` it on main's `native/` to get the port's image.
- `native/reachability-metadata.json`: the port's metadata file whole. `//core_rust:ffi_test` holds its foreign
  downcalls to `com.legend.ffi.Lite`'s descriptors, so the parked file cannot rot while it waits.
- `python/python-datacube.patch`: the wheel that carries the Rust library beside the image, its two tests, and the
  `lite_ffi` data lines of `datacube/BUILD.bazel`.

Nothing here is on a class path or in a lane.
