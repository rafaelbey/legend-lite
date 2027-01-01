SELECT t6.trade AS trade, t6.v AS v
FROM (
  WITH RECURSIVE __WALK0 AS (SELECT t7.trade AS trade, t7.k AS k, 1000 AS i, 2 * t7.x AS l, greatest(t7.k - 100.0E0 * exp(CAST(2 * t7.x AS DOUBLE) * (0.3E0 * sqrt((1.0E0 / 1000.0E0)))), 0.0E0) AS v
    FROM (
      SELECT t0."trade" AS trade, t0."k" AS k, t2.x AS x, CASE WHEN 0.3E0 * 0.3E0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(0.0E0 - (0.05E0 - 0.02E0 - 0.5E0 * (0.3E0 * 0.3E0)) - sqrt((0.05E0 - 0.02E0 - 0.5E0 * (0.3E0 * 0.3E0)) * (0.05E0 - 0.02E0 - 0.5E0 * (0.3E0 * 0.3E0)) + 2.0E0 * 0.05E0 * (0.3E0 * 0.3E0)) AS DOUBLE) / CAST(0.3E0 * 0.3E0 AS DOUBLE)) END AS __v0
      FROM trades AS t0
      CROSS JOIN LATERAL (
        SELECT UNNEST(range(-500, 501)) AS x
      ) AS t2
    ) AS t7
    WHERE CAST(2 * t7.x AS DOUBLE) * (0.3E0 * sqrt((1.0E0 / 1000.0E0))) >= CASE WHEN CAST((CAST(t7.k AS DOUBLE) / 100.0E0) AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln((CAST(t7.k AS DOUBLE) / 100.0E0)) END + CASE WHEN CAST(CASE WHEN t7.__v0 - 1.0E0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t7.__v0 AS DOUBLE) / CAST(t7.__v0 - 1.0E0 AS DOUBLE)) END AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(CASE WHEN t7.__v0 - 1.0E0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t7.__v0 AS DOUBLE) / CAST(t7.__v0 - 1.0E0 AS DOUBLE)) END) END AND CAST(2 * t7.x AS DOUBLE) * (0.3E0 * sqrt((1.0E0 / 1000.0E0))) <= CASE WHEN CAST((CAST(t7.k AS DOUBLE) / 100.0E0) AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln((CAST(t7.k AS DOUBLE) / 100.0E0)) END + 5.0E0 * 0.3E0
    UNION ALL
    SELECT t4.trade AS trade, t4.k AS k, t4.i - 2 AS i, t4.l AS l, greatest(t4.k - t4.s, exp(0.0E0 - 0.05E0 * (1.0E0 / 1000.0E0)) * ((0.5E0 + CASE WHEN 0.3E0 * sqrt((1.0E0 / 1000.0E0)) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(0.5E0 * ((0.05E0 - 0.02E0 - 0.5E0 * (0.3E0 * 0.3E0)) * (1.0E0 / 1000.0E0)) AS DOUBLE) / CAST(0.3E0 * sqrt((1.0E0 / 1000.0E0)) AS DOUBLE)) END) * greatest(t4.k - t4.s * exp(0.3E0 * sqrt((1.0E0 / 1000.0E0))), exp(0.0E0 - 0.05E0 * (1.0E0 / 1000.0E0)) * ((0.5E0 + CASE WHEN 0.3E0 * sqrt((1.0E0 / 1000.0E0)) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(0.5E0 * ((0.05E0 - 0.02E0 - 0.5E0 * (0.3E0 * 0.3E0)) * (1.0E0 / 1000.0E0)) AS DOUBLE) / CAST(0.3E0 * sqrt((1.0E0 / 1000.0E0)) AS DOUBLE)) END) * CASE WHEN t4.up IS NULL THEN 0.0E0 ELSE t4.up END + (1.0E0 - (0.5E0 + CASE WHEN 0.3E0 * sqrt((1.0E0 / 1000.0E0)) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(0.5E0 * ((0.05E0 - 0.02E0 - 0.5E0 * (0.3E0 * 0.3E0)) * (1.0E0 / 1000.0E0)) AS DOUBLE) / CAST(0.3E0 * sqrt((1.0E0 / 1000.0E0)) AS DOUBLE)) END)) * t4.v)) + (1.0E0 - (0.5E0 + CASE WHEN 0.3E0 * sqrt((1.0E0 / 1000.0E0)) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(0.5E0 * ((0.05E0 - 0.02E0 - 0.5E0 * (0.3E0 * 0.3E0)) * (1.0E0 / 1000.0E0)) AS DOUBLE) / CAST(0.3E0 * sqrt((1.0E0 / 1000.0E0)) AS DOUBLE)) END)) * greatest(t4.k - t4.s * exp(0.0E0 - 0.3E0 * sqrt((1.0E0 / 1000.0E0))), exp(0.0E0 - 0.05E0 * (1.0E0 / 1000.0E0)) * ((0.5E0 + CASE WHEN 0.3E0 * sqrt((1.0E0 / 1000.0E0)) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(0.5E0 * ((0.05E0 - 0.02E0 - 0.5E0 * (0.3E0 * 0.3E0)) * (1.0E0 / 1000.0E0)) AS DOUBLE) / CAST(0.3E0 * sqrt((1.0E0 / 1000.0E0)) AS DOUBLE)) END) * t4.v + (1.0E0 - (0.5E0 + CASE WHEN 0.3E0 * sqrt((1.0E0 / 1000.0E0)) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(0.5E0 * ((0.05E0 - 0.02E0 - 0.5E0 * (0.3E0 * 0.3E0)) * (1.0E0 / 1000.0E0)) AS DOUBLE) / CAST(0.3E0 * sqrt((1.0E0 / 1000.0E0)) AS DOUBLE)) END)) * CASE WHEN t4.dn IS NULL THEN t4.k - 100.0E0 * exp(CAST(t4.l - 2 AS DOUBLE) * (0.3E0 * sqrt((1.0E0 / 1000.0E0)))) ELSE t4.dn END)))) AS v
    FROM (
      SELECT t3.trade AS trade, t3.k AS k, t3.i AS i, t3.l AS l, t3.v AS v, LAG(t3.v) OVER (PARTITION BY t3.trade ORDER BY t3.l NULLS LAST) AS dn, LEAD(t3.v) OVER (PARTITION BY t3.trade ORDER BY t3.l NULLS LAST) AS up, 100.0E0 * exp(CAST(t3.l AS DOUBLE) * (0.3E0 * sqrt((1.0E0 / 1000.0E0)))) AS s
      FROM __WALK0 AS t3
      WHERE t3.i > 0
    ) AS t4)
  SELECT *
  FROM __WALK0 AS t5
) AS t6
WHERE t6.i = 0 AND t6.l = 0
ORDER BY t6.trade NULLS LAST