# A left shift of a negative number on DuckDB (3 tests)

**What the rows named.** VP_, VN_ and VF_BitShiftLeft, "the database raises" (finding F78): DuckDB refuses
`-1 << 1`, "Cannot left-shift negative number". Legend-engine fails them too; legend-pure's `-1->bitShiftLeft(1)` is -2.

**What changed.** On DuckDB, a left shift of a value that may be negative is a multiplication by the power of two (by a
count the row holds, the shift of its size with its sign put back). Legend-engine raises there: register
`shift-left-of-a-negative`.

**How the rows moved.** The three are `same`.

**What is left.** The other five tests of the cause, V{F,N,P}_AbsInteger and V{N,P}_PlusInteger (F71): over an INTEGER
column the database adds in 32 bits, so `2147483647 + 1` and `abs(-2147483648)` raise, where a Pure Integer has 64. Lite's
SQL layer reads every whole number's column as a BIGINT, so it cannot say which operand to widen; and a cast on each such
operand makes ordinary statements longer, which the SQL size pins do not allow. The owner's to rule.

**Tests.** `ExtendCheckerTest.BitwiseExtend`.
