SELECT t7.trade AS trade, t7.v AS v
FROM (
  WITH RECURSIVE __WALK0 AS (SELECT t3.trade AS trade, t3.k AS k, 1000 AS i, t3.j AS j, greatest(t3.k - 100.0E0 * exp(CAST(2 * t3.j - 1000 AS DOUBLE) * (0.3E0 * sqrt((1.0E0 / 1000.0E0)))), 0.0E0) AS v
    FROM (
      WITH RECURSIVE __WALK0 AS (SELECT t0."trade" AS trade, t0."k" AS k, 0 AS j
        FROM trades AS t0
        UNION ALL
        SELECT t1.trade AS trade, t1.k AS k, t1.j + 1 AS j
        FROM __WALK0 AS t1
        WHERE t1.j < 1000)
      SELECT *
      FROM __WALK0 AS t2
    ) AS t3
    UNION ALL
    SELECT t5.trade AS trade, t5.k AS k, t5.i - 1 AS i, t5.j AS j, greatest(t5.k - 100.0E0 * exp(CAST(2 * t5.j - (t5.i - 1) AS DOUBLE) * (0.3E0 * sqrt((1.0E0 / 1000.0E0)))), exp(0.0E0 - 0.05E0 * (1.0E0 / 1000.0E0)) * ((0.5E0 + CASE WHEN 0.3E0 * sqrt((1.0E0 / 1000.0E0)) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(0.5E0 * ((0.05E0 - 0.02E0 - 0.5E0 * (0.3E0 * 0.3E0)) * (1.0E0 / 1000.0E0)) AS DOUBLE) / CAST(0.3E0 * sqrt((1.0E0 / 1000.0E0)) AS DOUBLE)) END) * t5.vup + (1.0E0 - (0.5E0 + CASE WHEN 0.3E0 * sqrt((1.0E0 / 1000.0E0)) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(0.5E0 * ((0.05E0 - 0.02E0 - 0.5E0 * (0.3E0 * 0.3E0)) * (1.0E0 / 1000.0E0)) AS DOUBLE) / CAST(0.3E0 * sqrt((1.0E0 / 1000.0E0)) AS DOUBLE)) END)) * t5.v)) AS v
    FROM (
      SELECT t4.*, LEAD(t4.v) OVER (PARTITION BY t4.trade ORDER BY t4.j NULLS LAST) AS vup
      FROM __WALK0 AS t4
      WHERE t4.i > 0
      QUALIFY LEAD(t4.v) OVER (PARTITION BY t4.trade ORDER BY t4.j NULLS LAST) IS NOT NULL
    ) AS t5)
  SELECT *
  FROM __WALK0 AS t6
) AS t7
WHERE t7.i = 0
ORDER BY t7.trade NULLS LAST