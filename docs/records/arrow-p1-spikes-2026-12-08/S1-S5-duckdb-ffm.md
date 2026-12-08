# Spikes S1 and S5: DuckDB's ADBC driver through FFM, and one database from both routes (2026-12-08)

> Measure only; nothing here lands. Pre-registered before any timing was taken (this section is committed first):
>
> **Which row judges S1's "10M x 5 to IPC bytes in 1.5 s or less".** The ADBC route with the spike-local framer that
> builds each record batch's header from the buffers' lengths and hands DuckDB's buffers to the sink as they are (the
> shape the plan's P2 item 4 adds to `//arrow_ipc`), from `StatementNew` to the end-of-stream marker, every buffer
> released, the bytes into a sink that reads every byte once (a CRC32 and a count, the scorecard's `Counting` sink
> extended to foreign memory), the database and connection already open (as a held one is). The median of at least
> five repetitions after one warm-up. The repository's writer as it is (`ArrowIpc.recordBatch`, which takes heap
> `byte[]` and copies) is measured beside it and reported, but does not judge: if only the as-is writer's row met
> 1.5 s and the judged row did not, the verdict would be PARTIAL with both numbers.

(The results follow in the next commit.)
