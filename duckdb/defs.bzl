"""DuckDB's native library in core's JDBC jar (tools/deps/jars_table.bzl, duckdb_jdbc), by platform: the one table
//duckdb:library extracts by, and every target that loads the library is compatible with (the warehouse's server and
its tests, the DataCube app).

Since 2.0 each library is named by its platform (1.5 had one osx_universal for both Macs), and the jar carries none for
Intel macOS, which is not supported (the user, 2026-12-20: "We don't care about Intel mac").
"""

load("//tools/platforms:defs.bzl", "platform_select")

DUCKDB_LIBRARY, DUCKDB_LIBRARY_COMPATIBLE = platform_select({
    "macos_arm64": "libduckdb_java.so_macos_arm64",
    "linux_x86_64": "libduckdb_java.so_linux_amd64",
    "linux_aarch64": "libduckdb_java.so_linux_arm64",
    "windows_x86_64": "libduckdb_java.so_windows_amd64",
}, "native library in DuckDB's JDBC jar")
