WITH __let0 AS (SELECT t0."sym", t0."d", t0."sym" AS l_2, t0."x" AS v_4, t0."x" AS sv_5, CASE WHEN t0."x" IS NULL THEN NULL ELSE COUNT(t0."x") OVER (PARTITION BY t0."sym" ORDER BY t0."d" NULLS LAST ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) - 1 END AS k_0
  FROM p AS t0)
SELECT t2.sym AS sym, t2.d AS d, t11.wy_8 AS c
FROM __let0 AS t2
LEFT OUTER JOIN (
  WITH RECURSIVE __WALK0 AS (SELECT t3.l_2 AS wl_7, t3.k_0 AS wk_6, CAST(t3.sv_5 AS DOUBLE) AS wy_8
    FROM __let0 AS t3
    WHERE t3.k_0 = 0
    UNION ALL
    SELECT t8.pl_11 AS wl_7, t8.pk_10 AS wk_6, 0.9E0 * t5.wy_8 + (1.0E0 - 0.9E0) * CAST(t8.v_4 AS DOUBLE) AS wy_8
    FROM __WALK0 AS t5
    JOIN (
      SELECT t6.l_2 AS pl_11, t6.k_0 AS pk_10, t6.v_4
      FROM __let0 AS t6
      WHERE t6.k_0 IS NOT NULL
    ) AS t8 ON (t5.wl_7 IS NOT DISTINCT FROM t8.pl_11) AND t8.pk_10 = t5.wk_6 + 1)
  SELECT *
  FROM __WALK0 AS t10
) AS t11 ON (t2.l_2 IS NOT DISTINCT FROM t11.wl_7) AND (t2.k_0 IS NOT DISTINCT FROM t11.wk_6)
