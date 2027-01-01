WITH __let0 AS (SELECT t2.sym AS sym, t2.d AS d, t2.l_7 AS l_7, t2.ok_4 AS ok_4, t2.blk_3 AS blk_3, t2.pos_2 AS pos_2, t2.u_1 AS u_1, SUM(t2.u_1) OVER (PARTITION BY t2.l_7, t2.blk_3 ORDER BY t2.d_8 NULLS LAST ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) AS s_0
  FROM (
    SELECT t1.sym AS sym, t1.d AS d, t1.l_7 AS l_7, t1.d_8 AS d_8, CASE WHEN t1.v_9 IS NULL OR t1.n_6 - 1 < 0 THEN 0 ELSE 1 END AS ok_4, CAST(floor(CASE WHEN CAST(ceil(CASE WHEN ln(0.9E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(-60.0E0 * ln(2.0E0) AS DOUBLE) / CAST(ln(0.9E0) AS DOUBLE)) END) AS BIGINT) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t1.n_6 - 1 AS DOUBLE) / CAST(CAST(ceil(CASE WHEN ln(0.9E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(-60.0E0 * ln(2.0E0) AS DOUBLE) / CAST(ln(0.9E0) AS DOUBLE)) END) AS BIGINT) AS DOUBLE)) END) AS BIGINT) AS blk_3, CASE WHEN CAST(ceil(CASE WHEN ln(0.9E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(-60.0E0 * ln(2.0E0) AS DOUBLE) / CAST(ln(0.9E0) AS DOUBLE)) END) AS BIGINT) = 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE MOD(t1.n_6 - 1, CAST(ceil(CASE WHEN ln(0.9E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(-60.0E0 * ln(2.0E0) AS DOUBLE) / CAST(ln(0.9E0) AS DOUBLE)) END) AS BIGINT)) END AS pos_2, CASE WHEN CASE WHEN t1.v_9 IS NULL OR t1.n_6 - 1 < 0 THEN 0 ELSE 1 END = 0 THEN NULL ELSE CASE WHEN t1.n_6 - 1 = 0 THEN CASE WHEN 1.0E0 - 0.9E0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t1.sv_10 AS DOUBLE) / CAST(1.0E0 - 0.9E0 AS DOUBLE)) END ELSE t1.v_9 END * power(0.9E0, 0 - CASE WHEN CAST(ceil(CASE WHEN ln(0.9E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(-60.0E0 * ln(2.0E0) AS DOUBLE) / CAST(ln(0.9E0) AS DOUBLE)) END) AS BIGINT) = 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE MOD(t1.n_6 - 1, CAST(ceil(CASE WHEN ln(0.9E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(-60.0E0 * ln(2.0E0) AS DOUBLE) / CAST(ln(0.9E0) AS DOUBLE)) END) AS BIGINT)) END) END AS u_1
    FROM (
      SELECT t0."sym" AS sym, t0."d" AS d, t0."sym" AS l_7, t0."d" AS d_8, t0."x" AS v_9, t0."x" AS sv_10, COUNT(t0."x") OVER (PARTITION BY t0."sym" ORDER BY t0."d" NULLS LAST ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) AS n_6
      FROM p AS t0
    ) AS t1
  ) AS t2)
SELECT t3.sym AS sym, t3.d AS d, CASE WHEN t3.ok_4 = 0 THEN NULL ELSE (1.0E0 - 0.9E0) * power(0.9E0, t3.pos_2) * (t3.s_0 + power(0.9E0, CAST(ceil(CASE WHEN ln(0.9E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(-60.0E0 * ln(2.0E0) AS DOUBLE) / CAST(ln(0.9E0) AS DOUBLE)) END) AS BIGINT)) * coalesce(t6.tt_14, 0.0E0)) END AS c
FROM __let0 AS t3
LEFT OUTER JOIN (
  SELECT t4.l_7 AS tl_12, t4.blk_3 + 1 AS nb_13, SUM(t4.u_1) AS tt_14
  FROM __let0 AS t4
  GROUP BY t4.l_7, t4.blk_3
) AS t6 ON (t3.l_7 IS NOT DISTINCT FROM t6.tl_12) AND t3.blk_3 = t6.nb_13
