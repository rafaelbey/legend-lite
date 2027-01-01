# A Float as a Decimal on DuckDB (2 tests)

`VN_ToDecimal` and `VP_ToDecimal`: `toDecimal()` of the Float 0.07 was 0.070000000000000008 on DuckDB, and Pure's is
0.07. DuckDB casts a double to `DECIMAL(38, 18)` by multiplying it by 10^18, and the digits past the double's are noise.
DuckDB's dialect now casts a double through its shortest text, wherever a double becomes a Decimal: `toDecimal`, and
`round` and `divide` with a scale.

H2 was right. SQLite holds a Decimal as a REAL, so the test's digits are on its floor. The other databases were not
asked.

Test: `FloatToDecimalIntegrationTest`.
