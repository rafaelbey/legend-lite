WITH __let0 AS (SELECT t12.ci, t12.k, t12.d, CASE WHEN date_part('isodow', t12.d) <= 5 AND t13."hd" IS NULL THEN 1 ELSE 0 END AS biz, date_part('year', t12.d) * 12 + date_part('month', t12.d) AS ym, t12.ci * 100000 + t12.k AS dk, t12.ci * 100000 + SUM(CASE WHEN date_part('isodow', t12.d) <= 5 AND t13."hd" IS NULL THEN 1 ELSE 0 END) OVER (PARTITION BY t12.ci ORDER BY t12.k NULLS LAST) AS bk
  FROM (
    SELECT t9."cal" AS cal, t9."ci" AS ci, t11.k AS k, CAST(DATE '2026-12-01' + to_days(t11.k) AS DATE) AS d
    FROM cals AS t9
    CROSS JOIN LATERAL (
      SELECT UNNEST(range(0, 9000)) AS k
    ) AS t11
  ) AS t12
  LEFT OUTER JOIN holiday AS t13 ON t12.cal = t13."hcal" AND t12.d = t13."hd"), __let1 AS (SELECT t17.bk AS bkey, t17.d AS bt
  FROM __let0 AS t17
  WHERE t17.biz = 1), __let2 AS (SELECT t24.dk AS akey, t24.biz AS biz, t24.bk AS bk, t24.fol AS fol, t24.pre AS pre, CASE WHEN date_part('month', t24.fol) = date_part('month', t24.d) THEN t24.fol ELSE t24.pre END AS mf, t24.eomb AS eomb, CASE WHEN t24.nf IS NULL THEN 0 WHEN date_part('month', t24.nf) = date_part('month', t24.d) THEN 0 ELSE 1 END AS beom, CAST(floor((CAST(CAST(t24.dk AS DOUBLE) AS DOUBLE) / 100000.0E0)) AS BIGINT) AS ci, t24.dk - CAST(floor((CAST(CAST(t24.dk AS DOUBLE) AS DOUBLE) / 100000.0E0)) AS BIGINT) * 100000 AS k
  FROM (
    SELECT *, LEAD(t19.fol) OVER (PARTITION BY t16.ci ORDER BY t16.k NULLS LAST) AS nf
    FROM (
      SELECT t15.*, MAX(t15.bk) OVER (PARTITION BY t15.ci, t15.ym) AS mbk
      FROM __let0 AS t15
    ) AS t16
    JOIN (
      SELECT t18.bkey AS fkey, t18.bt AS fol
      FROM __let1 AS t18
    ) AS t19 ON t19.fkey = t16.bk + 1 - t16.biz
    JOIN (
      SELECT t20.bkey AS pkey, t20.bt AS pre
      FROM __let1 AS t20
    ) AS t21 ON t21.pkey = t16.bk
    JOIN (
      SELECT t22.bkey AS ekey, t22.bt AS eomb
      FROM __let1 AS t22
    ) AS t23 ON t23.ekey = t16.mbk
  ) AS t24), __let3 AS (SELECT t36."trade" AS trade, t36."kind" AS kind, t36."notional" * CAST(t36."dir" AS DOUBLE) AS nd, t36."rate" AS rate, t36."dc" AS dc, t36."idx" AS idx, t36."lookback" AS lookback, t36."lockout" AS lockout, t36.pci AS pci, t36.bi AS bi, t36."paylag" AS paylag, t36.dcid AS dcid, ((t36.pci * 10 + t36.bi) * 10 + t36."paylag") * 10 + t36.dcid AS rule, t36."months" * 32 AS ms, (t36.ci * 10 + t36.bi) * 12800 + ((date_part('year', t36."end_d") * 12 + date_part('month', t36."end_d") - 24300) * 32 + CASE WHEN t36.ends OR t36."eom" = 1 AND t36.t_beom = 1 THEN 31 ELSE date_part('day', t36."end_d") END) AS mk, (t36.ci * 10 + t36.bi) * 12800 + ((date_part('year', t36."end_d") * 12 + date_part('month', t36."end_d") - 24300) * 32 + date_part('day', t36."end_d")) AS ek, (t36.ci * 10 + t36.bi) * 12800 + ((date_part('year', t36."start_d") * 12 + date_part('month', t36."start_d") - 24300) * 32 + date_part('day', t36."start_d")) AS sk, CASE WHEN t36.km = 0 THEN 1 ELSE t36.km + CASE WHEN (t41.r_a IS DISTINCT FROM t36.s_a) THEN 1 ELSE 0 END END AS np
  FROM (
    SELECT *, (t30.ci * 100000 + date_diff('day', DATE '2026-12-01', t30.rm)) * 10 + t30.bi AS r_key
    FROM (
      SELECT *, (t8.ci * 100000 + date_diff('day', DATE '2026-12-01', t8."end_d")) * 10 + t8.bi AS t_key
      FROM (
        SELECT t7.*, t7.k0 - CASE WHEN CASE WHEN t7.ends THEN CAST(CAST(CAST(date_trunc('month', t7.r0) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) ELSE t7.r0 END < t7."start_d" THEN 1 ELSE 0 END AS km, CAST(t7."end_d" + to_months(0 - (t7.k0 - CASE WHEN CASE WHEN t7.ends THEN CAST(CAST(CAST(date_trunc('month', t7.r0) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) ELSE t7.r0 END < t7."start_d" THEN 1 ELSE 0 END) * t7."months") AS DATE) AS r1, CASE WHEN t7.ends THEN CAST(CAST(CAST(date_trunc('month', CAST(t7."end_d" + to_months(0 - (t7.k0 - CASE WHEN CASE WHEN t7.ends THEN CAST(CAST(CAST(date_trunc('month', t7.r0) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) ELSE t7.r0 END < t7."start_d" THEN 1 ELSE 0 END) * t7."months") AS DATE)) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) ELSE CAST(t7."end_d" + to_months(0 - (t7.k0 - CASE WHEN CASE WHEN t7.ends THEN CAST(CAST(CAST(date_trunc('month', t7.r0) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) ELSE t7.r0 END < t7."start_d" THEN 1 ELSE 0 END) * t7."months") AS DATE) END AS rm, (t7.ci * 100000 + date_diff('day', DATE '2026-12-01', t7."start_d")) * 10 + t7.bi AS s_key
        FROM (
          SELECT *, CASE WHEN t0."bdc" = 'F' THEN 0 WHEN t0."bdc" = 'P' THEN 1 ELSE 2 END AS bi, t0."eom" = 1 AND (date_part('month', CAST(t0."end_d" + to_days(1) AS DATE)) IS DISTINCT FROM date_part('month', t0."end_d")) AS ends, CAST(floor(CASE WHEN CAST(t0."months" AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST((date_part('year', t0."end_d") - date_part('year', t0."start_d")) * 12 + (date_part('month', t0."end_d") - date_part('month', t0."start_d")) AS DOUBLE) AS DOUBLE) / CAST(CAST(t0."months" AS DOUBLE) AS DOUBLE)) END) AS BIGINT) AS k0, CAST(t0."end_d" + to_months(0 - CAST(floor(CASE WHEN CAST(t0."months" AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST((date_part('year', t0."end_d") - date_part('year', t0."start_d")) * 12 + (date_part('month', t0."end_d") - date_part('month', t0."start_d")) AS DOUBLE) AS DOUBLE) / CAST(CAST(t0."months" AS DOUBLE) AS DOUBLE)) END) AS BIGINT) * t0."months") AS DATE) AS r0
          FROM legs AS t0
          JOIN (
            SELECT t1."cal" AS lc1, t1."ci" AS ci
            FROM cals AS t1
          ) AS t2 ON t0."cal" = t2.lc1
          JOIN (
            SELECT t3."cal" AS lc2, t3."ci" AS pci
            FROM cals AS t3
          ) AS t4 ON t0."paycal" = t4.lc2
          JOIN (
            SELECT t5."curve" AS dcn, t5."cid" AS dcid
            FROM curves AS t5
          ) AS t6 ON t6.dcn = CASE WHEN t0."ccy" = 'EUR' THEN 'EUR_D' ELSE 'USD_D' END
        ) AS t7
      ) AS t8
      JOIN (
        SELECT t28.ckey AS s_k, t28.a AS s_a
        FROM (
          SELECT t25.akey * 10 + 0 AS ckey, t25.fol AS a
          FROM __let2 AS t25
          UNION ALL
          SELECT t26.akey * 10 + 1 AS ckey, t26.pre AS a
          FROM __let2 AS t26
          UNION ALL
          SELECT t27.akey * 10 + 2 AS ckey, t27.mf AS a
          FROM __let2 AS t27
        ) AS t28
      ) AS t29 ON t8.s_key = t29.s_k
    ) AS t30
    JOIN (
      SELECT t34.ckey AS t_k, t34.beom AS t_beom
      FROM (
        SELECT t31.akey * 10 + 0 AS ckey, t31.beom AS beom
        FROM __let2 AS t31
        UNION ALL
        SELECT t32.akey * 10 + 1 AS ckey, t32.beom AS beom
        FROM __let2 AS t32
        UNION ALL
        SELECT t33.akey * 10 + 2 AS ckey, t33.beom AS beom
        FROM __let2 AS t33
      ) AS t34
    ) AS t35 ON t30.t_key = t35.t_k
  ) AS t36
  JOIN (
    SELECT t40.ckey AS r_k, t40.a AS r_a
    FROM (
      SELECT t37.akey * 10 + 0 AS ckey, t37.fol AS a
      FROM __let2 AS t37
      UNION ALL
      SELECT t38.akey * 10 + 1 AS ckey, t38.pre AS a
      FROM __let2 AS t38
      UNION ALL
      SELECT t39.akey * 10 + 2 AS ckey, t39.mf AS a
      FROM __let2 AS t39
    ) AS t40
  ) AS t41 ON t36.r_key = t41.r_k), __let4 AS (SELECT (t51.ci * 10 + t51.bi) * 12800 + ((date_part('year', t51.d) * 12 + date_part('month', t51.d) - 24300) * 32 + t53.x) AS mkey, t51.a AS ma, date_diff('day', DATE '2026-12-01', t51.a) AS mk
  FROM (
    SELECT t50.ci AS ci, t50.bi AS bi, t50.a AS a, CAST(DATE '2026-12-01' + to_days(t50.k) AS DATE) AS d, date_part('day', CAST(DATE '2026-12-01' + to_days(t50.k) AS DATE)) AS dd, CASE WHEN date_part('month', CAST(CAST(DATE '2026-12-01' + to_days(t50.k) AS DATE) + to_days(1) AS DATE)) = date_part('month', CAST(DATE '2026-12-01' + to_days(t50.k) AS DATE)) THEN date_part('day', CAST(DATE '2026-12-01' + to_days(t50.k) AS DATE)) + 1 ELSE 32 END AS "to"
    FROM (
      SELECT t47.ci AS ci, 0 AS bi, t47.k AS k, t47.fol AS a
      FROM __let2 AS t47
      UNION ALL
      SELECT t48.ci AS ci, 1 AS bi, t48.k AS k, t48.pre AS a
      FROM __let2 AS t48
      UNION ALL
      SELECT t49.ci AS ci, 2 AS bi, t49.k AS k, t49.mf AS a
      FROM __let2 AS t49
    ) AS t50
  ) AS t51
  CROSS JOIN LATERAL (
    SELECT UNNEST(range(t51.dd, t51."to")) AS x
  ) AS t53), __let5 AS (SELECT CAST(floor((CAST(CAST(t268.sid AS DOUBLE) AS DOUBLE) / 15.0E0)) AS BIGINT) AS sb, t268.scurve, t268.spillar, SUM(CASE WHEN t268.__v0 = 0 THEN t268.dz ELSE 0.0E0 END) AS dz0, SUM(CASE WHEN t268.__v0 = 1 THEN t268.dz ELSE 0.0E0 END) AS dz1, SUM(CASE WHEN t268.__v0 = 2 THEN t268.dz ELSE 0.0E0 END) AS dz2, SUM(CASE WHEN t268.__v0 = 3 THEN t268.dz ELSE 0.0E0 END) AS dz3, SUM(CASE WHEN t268.__v0 = 4 THEN t268.dz ELSE 0.0E0 END) AS dz4, SUM(CASE WHEN t268.__v0 = 5 THEN t268.dz ELSE 0.0E0 END) AS dz5, SUM(CASE WHEN t268.__v0 = 6 THEN t268.dz ELSE 0.0E0 END) AS dz6, SUM(CASE WHEN t268.__v0 = 7 THEN t268.dz ELSE 0.0E0 END) AS dz7, SUM(CASE WHEN t268.__v0 = 8 THEN t268.dz ELSE 0.0E0 END) AS dz8, SUM(CASE WHEN t268.__v0 = 9 THEN t268.dz ELSE 0.0E0 END) AS dz9, SUM(CASE WHEN t268.__v0 = 10 THEN t268.dz ELSE 0.0E0 END) AS dz10, SUM(CASE WHEN t268.__v0 = 11 THEN t268.dz ELSE 0.0E0 END) AS dz11, SUM(CASE WHEN t268.__v0 = 12 THEN t268.dz ELSE 0.0E0 END) AS dz12, SUM(CASE WHEN t268.__v0 = 13 THEN t268.dz ELSE 0.0E0 END) AS dz13, SUM(CASE WHEN t268.__v0 = 14 THEN t268.dz ELSE 0.0E0 END) AS dz14
  FROM (
    SELECT t69."sid" AS sid, t69."scurve" AS scurve, t69."spillar" AS spillar, t69."dz" AS dz, t69."sid" - CAST(floor((CAST(CAST(t69."sid" AS DOUBLE) AS DOUBLE) / 15.0E0)) AS BIGINT) * 15 AS __v0
    FROM scen AS t69
  ) AS t268
  GROUP BY CAST(floor((CAST(CAST(t268.sid AS DOUBLE) AS DOUBLE) / 15.0E0)) AS BIGINT), t268.scurve, t268.spillar), __let6 AS (SELECT DISTINCT t70.sb
  FROM __let5 AS t70), __let7 AS (SELECT t83.cid AS cid, t83.interp AS interp, t83.extrap AS extrap, t83.sb AS sb, t83.t AS t, t83.z0 AS z0, t83.z1 AS z1, t83.z2 AS z2, t83.z3 AS z3, t83.z4 AS z4, t83.z5 AS z5, t83.z6 AS z6, t83.z7 AS z7, t83.z8 AS z8, t83.z9 AS z9, t83.z10 AS z10, t83.z11 AS z11, t83.z12 AS z12, t83.z13 AS z13, t83.z14 AS z14, LAG(t83.t) OVER (PARTITION BY t83.cid, t83.sb ORDER BY t83.t NULLS LAST) AS t0, LEAD(t83.t) OVER (PARTITION BY t83.cid, t83.sb ORDER BY t83.t NULLS LAST) AS tn, LAG(t83.z0) OVER (PARTITION BY t83.cid, t83.sb ORDER BY t83.t NULLS LAST) AS p0, LAG(t83.z1) OVER (PARTITION BY t83.cid, t83.sb ORDER BY t83.t NULLS LAST) AS p1, LAG(t83.z2) OVER (PARTITION BY t83.cid, t83.sb ORDER BY t83.t NULLS LAST) AS p2, LAG(t83.z3) OVER (PARTITION BY t83.cid, t83.sb ORDER BY t83.t NULLS LAST) AS p3, LAG(t83.z4) OVER (PARTITION BY t83.cid, t83.sb ORDER BY t83.t NULLS LAST) AS p4, LAG(t83.z5) OVER (PARTITION BY t83.cid, t83.sb ORDER BY t83.t NULLS LAST) AS p5, LAG(t83.z6) OVER (PARTITION BY t83.cid, t83.sb ORDER BY t83.t NULLS LAST) AS p6, LAG(t83.z7) OVER (PARTITION BY t83.cid, t83.sb ORDER BY t83.t NULLS LAST) AS p7, LAG(t83.z8) OVER (PARTITION BY t83.cid, t83.sb ORDER BY t83.t NULLS LAST) AS p8, LAG(t83.z9) OVER (PARTITION BY t83.cid, t83.sb ORDER BY t83.t NULLS LAST) AS p9, LAG(t83.z10) OVER (PARTITION BY t83.cid, t83.sb ORDER BY t83.t NULLS LAST) AS p10, LAG(t83.z11) OVER (PARTITION BY t83.cid, t83.sb ORDER BY t83.t NULLS LAST) AS p11, LAG(t83.z12) OVER (PARTITION BY t83.cid, t83.sb ORDER BY t83.t NULLS LAST) AS p12, LAG(t83.z13) OVER (PARTITION BY t83.cid, t83.sb ORDER BY t83.t NULLS LAST) AS p13, LAG(t83.z14) OVER (PARTITION BY t83.cid, t83.sb ORDER BY t83.t NULLS LAST) AS p14
  FROM (
    SELECT t81.cid AS cid, t81.interp AS interp, t81.extrap AS extrap, t82.sb AS sb, (CAST(CAST(date_diff('day', DATE '2026-12-21', t79.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) AS t, t79.z + t82.dz0 AS z0, t79.z + t82.dz1 AS z1, t79.z + t82.dz2 AS z2, t79.z + t82.dz3 AS z3, t79.z + t82.dz4 AS z4, t79.z + t82.dz5 AS z5, t79.z + t82.dz6 AS z6, t79.z + t82.dz7 AS z7, t79.z + t82.dz8 AS z8, t79.z + t82.dz9 AS z9, t79.z + t82.dz10 AS z10, t79.z + t82.dz11 AS z11, t79.z + t82.dz12 AS z12, t79.z + t82.dz13 AS z13, t79.z + t82.dz14 AS z14
    FROM (
      SELECT t77."curve" AS curve, t77."pillar" AS pillar, t77."kd" AS kd, t77."z" AS z
      FROM knots AS t77
      UNION ALL
      SELECT t78."curve" AS curve, t78."pillar" AS pillar, DATE '2026-12-21' AS kd, t78."z" AS z
      FROM knots AS t78
      WHERE t78."pillar" = '1W'
    ) AS t79
    JOIN (
      SELECT t80."curve" AS cc, t80."cid" AS cid, t80."interp" AS interp, t80."extrap" AS extrap
      FROM curves AS t80
    ) AS t81 ON t79.curve = t81.cc
    JOIN __let5 AS t82 ON t79.curve = t82.scurve AND t79.pillar = t82.spillar
  ) AS t83), __let8 AS (SELECT (t87.gc * 100000 + t87.gk) * 100 + t87.ssb AS gkey, exp(0.0E0 - CASE WHEN t87.kind = 'E' THEN t87.za0 * t87.a + t87.sl0 * (t87.gt - t87.a) WHEN t87.interp = 'LINEAR_ZERO' THEN (t87.za0 + (t87.zb0 - t87.za0) * t87.w) * t87.gt ELSE t87.za0 * t87.a + (t87.zb0 * t87.b - t87.za0 * t87.a) * t87.w END) AS d0, exp(0.0E0 - CASE WHEN t87.kind = 'E' THEN t87.za1 * t87.a + t87.sl1 * (t87.gt - t87.a) WHEN t87.interp = 'LINEAR_ZERO' THEN (t87.za1 + (t87.zb1 - t87.za1) * t87.w) * t87.gt ELSE t87.za1 * t87.a + (t87.zb1 * t87.b - t87.za1 * t87.a) * t87.w END) AS d1, exp(0.0E0 - CASE WHEN t87.kind = 'E' THEN t87.za2 * t87.a + t87.sl2 * (t87.gt - t87.a) WHEN t87.interp = 'LINEAR_ZERO' THEN (t87.za2 + (t87.zb2 - t87.za2) * t87.w) * t87.gt ELSE t87.za2 * t87.a + (t87.zb2 * t87.b - t87.za2 * t87.a) * t87.w END) AS d2, exp(0.0E0 - CASE WHEN t87.kind = 'E' THEN t87.za3 * t87.a + t87.sl3 * (t87.gt - t87.a) WHEN t87.interp = 'LINEAR_ZERO' THEN (t87.za3 + (t87.zb3 - t87.za3) * t87.w) * t87.gt ELSE t87.za3 * t87.a + (t87.zb3 * t87.b - t87.za3 * t87.a) * t87.w END) AS d3, exp(0.0E0 - CASE WHEN t87.kind = 'E' THEN t87.za4 * t87.a + t87.sl4 * (t87.gt - t87.a) WHEN t87.interp = 'LINEAR_ZERO' THEN (t87.za4 + (t87.zb4 - t87.za4) * t87.w) * t87.gt ELSE t87.za4 * t87.a + (t87.zb4 * t87.b - t87.za4 * t87.a) * t87.w END) AS d4, exp(0.0E0 - CASE WHEN t87.kind = 'E' THEN t87.za5 * t87.a + t87.sl5 * (t87.gt - t87.a) WHEN t87.interp = 'LINEAR_ZERO' THEN (t87.za5 + (t87.zb5 - t87.za5) * t87.w) * t87.gt ELSE t87.za5 * t87.a + (t87.zb5 * t87.b - t87.za5 * t87.a) * t87.w END) AS d5, exp(0.0E0 - CASE WHEN t87.kind = 'E' THEN t87.za6 * t87.a + t87.sl6 * (t87.gt - t87.a) WHEN t87.interp = 'LINEAR_ZERO' THEN (t87.za6 + (t87.zb6 - t87.za6) * t87.w) * t87.gt ELSE t87.za6 * t87.a + (t87.zb6 * t87.b - t87.za6 * t87.a) * t87.w END) AS d6, exp(0.0E0 - CASE WHEN t87.kind = 'E' THEN t87.za7 * t87.a + t87.sl7 * (t87.gt - t87.a) WHEN t87.interp = 'LINEAR_ZERO' THEN (t87.za7 + (t87.zb7 - t87.za7) * t87.w) * t87.gt ELSE t87.za7 * t87.a + (t87.zb7 * t87.b - t87.za7 * t87.a) * t87.w END) AS d7, exp(0.0E0 - CASE WHEN t87.kind = 'E' THEN t87.za8 * t87.a + t87.sl8 * (t87.gt - t87.a) WHEN t87.interp = 'LINEAR_ZERO' THEN (t87.za8 + (t87.zb8 - t87.za8) * t87.w) * t87.gt ELSE t87.za8 * t87.a + (t87.zb8 * t87.b - t87.za8 * t87.a) * t87.w END) AS d8, exp(0.0E0 - CASE WHEN t87.kind = 'E' THEN t87.za9 * t87.a + t87.sl9 * (t87.gt - t87.a) WHEN t87.interp = 'LINEAR_ZERO' THEN (t87.za9 + (t87.zb9 - t87.za9) * t87.w) * t87.gt ELSE t87.za9 * t87.a + (t87.zb9 * t87.b - t87.za9 * t87.a) * t87.w END) AS d9, exp(0.0E0 - CASE WHEN t87.kind = 'E' THEN t87.za10 * t87.a + t87.sl10 * (t87.gt - t87.a) WHEN t87.interp = 'LINEAR_ZERO' THEN (t87.za10 + (t87.zb10 - t87.za10) * t87.w) * t87.gt ELSE t87.za10 * t87.a + (t87.zb10 * t87.b - t87.za10 * t87.a) * t87.w END) AS d10, exp(0.0E0 - CASE WHEN t87.kind = 'E' THEN t87.za11 * t87.a + t87.sl11 * (t87.gt - t87.a) WHEN t87.interp = 'LINEAR_ZERO' THEN (t87.za11 + (t87.zb11 - t87.za11) * t87.w) * t87.gt ELSE t87.za11 * t87.a + (t87.zb11 * t87.b - t87.za11 * t87.a) * t87.w END) AS d11, exp(0.0E0 - CASE WHEN t87.kind = 'E' THEN t87.za12 * t87.a + t87.sl12 * (t87.gt - t87.a) WHEN t87.interp = 'LINEAR_ZERO' THEN (t87.za12 + (t87.zb12 - t87.za12) * t87.w) * t87.gt ELSE t87.za12 * t87.a + (t87.zb12 * t87.b - t87.za12 * t87.a) * t87.w END) AS d12, exp(0.0E0 - CASE WHEN t87.kind = 'E' THEN t87.za13 * t87.a + t87.sl13 * (t87.gt - t87.a) WHEN t87.interp = 'LINEAR_ZERO' THEN (t87.za13 + (t87.zb13 - t87.za13) * t87.w) * t87.gt ELSE t87.za13 * t87.a + (t87.zb13 * t87.b - t87.za13 * t87.a) * t87.w END) AS d13, exp(0.0E0 - CASE WHEN t87.kind = 'E' THEN t87.za14 * t87.a + t87.sl14 * (t87.gt - t87.a) WHEN t87.interp = 'LINEAR_ZERO' THEN (t87.za14 + (t87.zb14 - t87.za14) * t87.w) * t87.gt ELSE t87.za14 * t87.a + (t87.zb14 * t87.b - t87.za14 * t87.a) * t87.w END) AS d14
  FROM (
    SELECT *, CASE WHEN t86.b - t86.a = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t76.gt - t86.a AS DOUBLE) / CAST(t86.b - t86.a AS DOUBLE)) END AS w
    FROM (
      SELECT t73."cid" AS gc, t75.k AS gk, (CAST(CAST(t75.k AS DOUBLE) AS DOUBLE) / 365.0E0) AS gt
      FROM curves AS t73
      CROSS JOIN LATERAL (
        SELECT UNNEST(range(0, 8600)) AS k
      ) AS t75
    ) AS t76
    JOIN (
      SELECT t84.cid AS sc, t84.sb AS ssb, t84.interp AS interp, 'I' AS kind, t84.t0 AS a, t84.t AS b, t84.p0 AS za0, t84.z0 AS zb0, 0.0E0 AS sl0, t84.p1 AS za1, t84.z1 AS zb1, 0.0E0 AS sl1, t84.p2 AS za2, t84.z2 AS zb2, 0.0E0 AS sl2, t84.p3 AS za3, t84.z3 AS zb3, 0.0E0 AS sl3, t84.p4 AS za4, t84.z4 AS zb4, 0.0E0 AS sl4, t84.p5 AS za5, t84.z5 AS zb5, 0.0E0 AS sl5, t84.p6 AS za6, t84.z6 AS zb6, 0.0E0 AS sl6, t84.p7 AS za7, t84.z7 AS zb7, 0.0E0 AS sl7, t84.p8 AS za8, t84.z8 AS zb8, 0.0E0 AS sl8, t84.p9 AS za9, t84.z9 AS zb9, 0.0E0 AS sl9, t84.p10 AS za10, t84.z10 AS zb10, 0.0E0 AS sl10, t84.p11 AS za11, t84.z11 AS zb11, 0.0E0 AS sl11, t84.p12 AS za12, t84.z12 AS zb12, 0.0E0 AS sl12, t84.p13 AS za13, t84.z13 AS zb13, 0.0E0 AS sl13, t84.p14 AS za14, t84.z14 AS zb14, 0.0E0 AS sl14
      FROM __let7 AS t84
      WHERE t84.t0 IS NOT NULL
      UNION ALL
      SELECT t85.cid AS sc, t85.sb AS ssb, t85.interp AS interp, 'E' AS kind, t85.t AS a, 1000000.0E0 AS b, t85.z0 AS za0, t85.z0 AS zb0, CASE WHEN t85.extrap = 'FLAT_ZERO' THEN t85.z0 WHEN t85.interp = 'LINEAR_ZERO' THEN t85.z0 + t85.t * CASE WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z0 - t85.p0 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z0 * t85.t - t85.p0 * t85.t0 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END AS sl0, t85.z1 AS za1, t85.z1 AS zb1, CASE WHEN t85.extrap = 'FLAT_ZERO' THEN t85.z1 WHEN t85.interp = 'LINEAR_ZERO' THEN t85.z1 + t85.t * CASE WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z1 - t85.p1 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z1 * t85.t - t85.p1 * t85.t0 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END AS sl1, t85.z2 AS za2, t85.z2 AS zb2, CASE WHEN t85.extrap = 'FLAT_ZERO' THEN t85.z2 WHEN t85.interp = 'LINEAR_ZERO' THEN t85.z2 + t85.t * CASE WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z2 - t85.p2 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z2 * t85.t - t85.p2 * t85.t0 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END AS sl2, t85.z3 AS za3, t85.z3 AS zb3, CASE WHEN t85.extrap = 'FLAT_ZERO' THEN t85.z3 WHEN t85.interp = 'LINEAR_ZERO' THEN t85.z3 + t85.t * CASE WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z3 - t85.p3 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z3 * t85.t - t85.p3 * t85.t0 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END AS sl3, t85.z4 AS za4, t85.z4 AS zb4, CASE WHEN t85.extrap = 'FLAT_ZERO' THEN t85.z4 WHEN t85.interp = 'LINEAR_ZERO' THEN t85.z4 + t85.t * CASE WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z4 - t85.p4 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z4 * t85.t - t85.p4 * t85.t0 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END AS sl4, t85.z5 AS za5, t85.z5 AS zb5, CASE WHEN t85.extrap = 'FLAT_ZERO' THEN t85.z5 WHEN t85.interp = 'LINEAR_ZERO' THEN t85.z5 + t85.t * CASE WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z5 - t85.p5 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z5 * t85.t - t85.p5 * t85.t0 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END AS sl5, t85.z6 AS za6, t85.z6 AS zb6, CASE WHEN t85.extrap = 'FLAT_ZERO' THEN t85.z6 WHEN t85.interp = 'LINEAR_ZERO' THEN t85.z6 + t85.t * CASE WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z6 - t85.p6 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z6 * t85.t - t85.p6 * t85.t0 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END AS sl6, t85.z7 AS za7, t85.z7 AS zb7, CASE WHEN t85.extrap = 'FLAT_ZERO' THEN t85.z7 WHEN t85.interp = 'LINEAR_ZERO' THEN t85.z7 + t85.t * CASE WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z7 - t85.p7 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z7 * t85.t - t85.p7 * t85.t0 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END AS sl7, t85.z8 AS za8, t85.z8 AS zb8, CASE WHEN t85.extrap = 'FLAT_ZERO' THEN t85.z8 WHEN t85.interp = 'LINEAR_ZERO' THEN t85.z8 + t85.t * CASE WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z8 - t85.p8 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z8 * t85.t - t85.p8 * t85.t0 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END AS sl8, t85.z9 AS za9, t85.z9 AS zb9, CASE WHEN t85.extrap = 'FLAT_ZERO' THEN t85.z9 WHEN t85.interp = 'LINEAR_ZERO' THEN t85.z9 + t85.t * CASE WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z9 - t85.p9 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z9 * t85.t - t85.p9 * t85.t0 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END AS sl9, t85.z10 AS za10, t85.z10 AS zb10, CASE WHEN t85.extrap = 'FLAT_ZERO' THEN t85.z10 WHEN t85.interp = 'LINEAR_ZERO' THEN t85.z10 + t85.t * CASE WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z10 - t85.p10 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z10 * t85.t - t85.p10 * t85.t0 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END AS sl10, t85.z11 AS za11, t85.z11 AS zb11, CASE WHEN t85.extrap = 'FLAT_ZERO' THEN t85.z11 WHEN t85.interp = 'LINEAR_ZERO' THEN t85.z11 + t85.t * CASE WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z11 - t85.p11 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z11 * t85.t - t85.p11 * t85.t0 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END AS sl11, t85.z12 AS za12, t85.z12 AS zb12, CASE WHEN t85.extrap = 'FLAT_ZERO' THEN t85.z12 WHEN t85.interp = 'LINEAR_ZERO' THEN t85.z12 + t85.t * CASE WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z12 - t85.p12 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z12 * t85.t - t85.p12 * t85.t0 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END AS sl12, t85.z13 AS za13, t85.z13 AS zb13, CASE WHEN t85.extrap = 'FLAT_ZERO' THEN t85.z13 WHEN t85.interp = 'LINEAR_ZERO' THEN t85.z13 + t85.t * CASE WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z13 - t85.p13 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z13 * t85.t - t85.p13 * t85.t0 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END AS sl13, t85.z14 AS za14, t85.z14 AS zb14, CASE WHEN t85.extrap = 'FLAT_ZERO' THEN t85.z14 WHEN t85.interp = 'LINEAR_ZERO' THEN t85.z14 + t85.t * CASE WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z14 - t85.p14 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END WHEN t85.t - t85.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t85.z14 * t85.t - t85.p14 * t85.t0 AS DOUBLE) / CAST(t85.t - t85.t0 AS DOUBLE)) END AS sl14
      FROM __let7 AS t85
      WHERE t85.tn IS NULL
    ) AS t86 ON t76.gc = t86.sc AND t76.gt >= t86.a AND t76.gt <= t86.b AND (t76.gt > t86.a OR t86.a = 0.0E0)
  ) AS t87), __let9 AS (SELECT t72.rule * 100000 + t72.k AS pkey, t72.sb AS psb, t89.pd0 AS pd0, t89.pd1 AS pd1, t89.pd2 AS pd2, t89.pd3 AS pd3, t89.pd4 AS pd4, t89.pd5 AS pd5, t89.pd6 AS pd6, t89.pd7 AS pd7, t89.pd8 AS pd8, t89.pd9 AS pd9, t89.pd10 AS pd10, t89.pd11 AS pd11, t89.pd12 AS pd12, t89.pd13 AS pd13, t89.pd14 AS pd14
  FROM (
    SELECT *, (t68.dcid * 100000 + date_diff('day', DATE '2026-12-21', t68.pay)) * 100 + t71.sb AS pd_key
    FROM (
      SELECT *, CASE WHEN t60.paylag = 0 THEN t65.a ELSE t67.lagged END AS pay
      FROM (
        SELECT DISTINCT t59.rule, t59.pci, t59.bi, t59.paylag, t59.dcid
        FROM __let3 AS t59
      ) AS t60
      JOIN (
        SELECT t64.ci AS aci, t64.bi AS abi, t64.k AS k, t64.a AS a, t64.bk AS bk
        FROM (
          SELECT t61.ci AS ci, 0 AS bi, t61.k AS k, t61.fol AS a, t61.bk AS bk
          FROM __let2 AS t61
          UNION ALL
          SELECT t62.ci AS ci, 1 AS bi, t62.k AS k, t62.pre AS a, t62.bk AS bk
          FROM __let2 AS t62
          UNION ALL
          SELECT t63.ci AS ci, 2 AS bi, t63.k AS k, t63.mf AS a, t63.bk AS bk
          FROM __let2 AS t63
        ) AS t64
      ) AS t65 ON t60.pci = t65.aci AND t60.bi = t65.abi
      JOIN (
        SELECT t66.bkey AS lagged_n, t66.bt AS lagged
        FROM __let1 AS t66
      ) AS t67 ON t67.lagged_n = t65.bk + t60.paylag
      WHERE CASE WHEN t60.paylag = 0 THEN t65.a ELSE t67.lagged END > DATE '2026-12-21'
    ) AS t68
    JOIN __let6 AS t71 ON TRUE
  ) AS t72
  JOIN (
    SELECT t88.gkey AS pd_k, t88.d0 AS pd0, t88.d1 AS pd1, t88.d2 AS pd2, t88.d3 AS pd3, t88.d4 AS pd4, t88.d5 AS pd5, t88.d6 AS pd6, t88.d7 AS pd7, t88.d8 AS pd8, t88.d9 AS pd9, t88.d10 AS pd10, t88.d11 AS pd11, t88.d12 AS pd12, t88.d13 AS pd13, t88.d14 AS pd14
    FROM __let8 AS t88
  ) AS t89 ON t72.pd_key = t89.pd_k), __let10 AS (SELECT t94."idx" AS ix, t98.pcid * 10 + t96.ici AS xi, t94."tenor" AS tenor, t94."fixdays" AS fixdays, t96.ici AS ici, CASE WHEN t94."ibdc" = 'F' THEN 0 WHEN t94."ibdc" = 'P' THEN 1 ELSE 2 END AS ibi, t94."ieom" AS ieom, t98.pcid AS pcid
  FROM indices AS t94
  JOIN (
    SELECT t95."cal" AS ixc, t95."ci" AS ici
    FROM cals AS t95
  ) AS t96 ON t94."icl" = t96.ixc
  JOIN (
    SELECT t97."curve" AS ixp, t97."cid" AS pcid
    FROM curves AS t97
  ) AS t98 ON t94."pcurve" = t98.ixp), __let11 AS (SELECT t161.trade AS trade, t162.sb AS sb, t161.s AS s, t161.e AS e, t161.nq AS nq, t161.rate AS rate, t161.pkey AS pkey, t161.lookback AS lookback, t161.lockout AS lockout, t161.n AS n, t161.pcid AS pcid, t161.os_bk AS os, (t161.xi * 10 + t161.lookback) * 10000 + (t161.os_bk - t161.ici * 100000) AS night
  FROM (
    SELECT *, t160.oe_bk + 1 - t160.oe_biz - t155.os_bk AS n
    FROM (
      SELECT *, (t149.ici * 100000 + date_diff('day', DATE '2026-12-01', t149.e)) * 10 + 0 AS oe_key
      FROM (
        SELECT *, t144.nd * CASE WHEN t144.dc = 'ACT_360' THEN (CAST(CAST(date_diff('day', t148.s, t146.e) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t144.dc = 'ACT_365F' THEN (CAST(CAST(date_diff('day', t148.s, t146.e) AS DOUBLE) AS DOUBLE) / 365.0E0) WHEN t144.dc = '30_360' THEN (CAST(CAST(360 * (date_part('year', t146.e) - date_part('year', t148.s)) + 30 * (date_part('month', t146.e) - date_part('month', t148.s)) + (CASE WHEN date_part('day', t146.e) = 31 AND CASE WHEN date_part('day', t148.s) = 31 THEN 30 ELSE date_part('day', t148.s) END = 30 THEN 30 ELSE date_part('day', t146.e) END - CASE WHEN date_part('day', t148.s) = 31 THEN 30 ELSE date_part('day', t148.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t144.dc = '30E_360' THEN (CAST(CAST(360 * (date_part('year', t146.e) - date_part('year', t148.s)) + 30 * (date_part('month', t146.e) - date_part('month', t148.s)) + (CASE WHEN date_part('day', t146.e) = 31 THEN 30 ELSE date_part('day', t146.e) END - CASE WHEN date_part('day', t148.s) = 31 THEN 30 ELSE date_part('day', t148.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) ELSE CAST(date_part('year', t146.e) - date_part('year', t148.s) - 1 AS DOUBLE) + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t148.s), 1, 1), make_date(date_part('year', t148.s) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', t148.s, make_date(date_part('year', t148.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t148.s), 1, 1), make_date(date_part('year', t148.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t146.e), 1, 1), make_date(date_part('year', t146.e) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', make_date(date_part('year', t146.e), 1, 1), t146.e) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t146.e), 1, 1), make_date(date_part('year', t146.e) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END END AS nq, t144.rule * 100000 + t146.e_d AS pkey, (t144.ici * 100000 + date_diff('day', DATE '2026-12-01', t148.s)) * 10 + 0 AS os_key
        FROM (
          SELECT *, t143.x AS j, CASE WHEN t143.x = 0 THEN t140.ek ELSE t140.mk - t143.x * t140.ms END AS ek1, CASE WHEN t143.x = t140.np - 1 THEN t140.sk ELSE t140.mk - (t143.x + 1) * t140.ms END AS sk1
          FROM (
            SELECT *
            FROM __let3 AS t139
            WHERE t139.kind = 'OIS'
          ) AS t140
          JOIN __let10 AS t141 ON t140.idx = t141.ix
          CROSS JOIN LATERAL (
            SELECT UNNEST(range(0, t140.np)) AS x
          ) AS t143
        ) AS t144
        JOIN (
          SELECT t145.mkey AS e_k, t145.ma AS e, t145.mk AS e_d
          FROM __let4 AS t145
        ) AS t146 ON t146.e_k = t144.ek1
        JOIN (
          SELECT t147.mkey AS s_k, t147.ma AS s, t147.mk AS s_d
          FROM __let4 AS t147
        ) AS t148 ON t148.s_k = t144.sk1
      ) AS t149
      JOIN (
        SELECT t153.ckey AS os_k, t153.bk AS os_bk
        FROM (
          SELECT t150.akey * 10 + 0 AS ckey, t150.bk AS bk
          FROM __let2 AS t150
          UNION ALL
          SELECT t151.akey * 10 + 1 AS ckey, t151.bk AS bk
          FROM __let2 AS t151
          UNION ALL
          SELECT t152.akey * 10 + 2 AS ckey, t152.bk AS bk
          FROM __let2 AS t152
        ) AS t153
      ) AS t154 ON t149.os_key = t154.os_k
    ) AS t155
    JOIN (
      SELECT t159.ckey AS oe_k, t159.bk AS oe_bk, t159.biz AS oe_biz
      FROM (
        SELECT t156.akey * 10 + 0 AS ckey, t156.bk AS bk, t156.biz AS biz
        FROM __let2 AS t156
        UNION ALL
        SELECT t157.akey * 10 + 1 AS ckey, t157.bk AS bk, t157.biz AS biz
        FROM __let2 AS t157
        UNION ALL
        SELECT t158.akey * 10 + 2 AS ckey, t158.bk AS bk, t158.biz AS biz
        FROM __let2 AS t158
      ) AS t159
    ) AS t160 ON t155.oe_key = t160.oe_k
  ) AS t161
  JOIN __let6 AS t162 ON TRUE), __let12 AS (SELECT t199.nkey, t199.dv, t199.dn, t199.f0, CASE WHEN CAST(1.0E0 + t199.f0 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f0 * t199.al) END AS g0, SUM(CASE WHEN CAST(1.0E0 + t199.f0 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f0 * t199.al) END) OVER (PARTITION BY t199.xi, t199.lookback, t199.sb ORDER BY t199.bk NULLS LAST) AS t0, t199.f1, CASE WHEN CAST(1.0E0 + t199.f1 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f1 * t199.al) END AS g1, SUM(CASE WHEN CAST(1.0E0 + t199.f1 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f1 * t199.al) END) OVER (PARTITION BY t199.xi, t199.lookback, t199.sb ORDER BY t199.bk NULLS LAST) AS t1, t199.f2, CASE WHEN CAST(1.0E0 + t199.f2 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f2 * t199.al) END AS g2, SUM(CASE WHEN CAST(1.0E0 + t199.f2 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f2 * t199.al) END) OVER (PARTITION BY t199.xi, t199.lookback, t199.sb ORDER BY t199.bk NULLS LAST) AS t2, t199.f3, CASE WHEN CAST(1.0E0 + t199.f3 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f3 * t199.al) END AS g3, SUM(CASE WHEN CAST(1.0E0 + t199.f3 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f3 * t199.al) END) OVER (PARTITION BY t199.xi, t199.lookback, t199.sb ORDER BY t199.bk NULLS LAST) AS t3, t199.f4, CASE WHEN CAST(1.0E0 + t199.f4 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f4 * t199.al) END AS g4, SUM(CASE WHEN CAST(1.0E0 + t199.f4 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f4 * t199.al) END) OVER (PARTITION BY t199.xi, t199.lookback, t199.sb ORDER BY t199.bk NULLS LAST) AS t4, t199.f5, CASE WHEN CAST(1.0E0 + t199.f5 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f5 * t199.al) END AS g5, SUM(CASE WHEN CAST(1.0E0 + t199.f5 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f5 * t199.al) END) OVER (PARTITION BY t199.xi, t199.lookback, t199.sb ORDER BY t199.bk NULLS LAST) AS t5, t199.f6, CASE WHEN CAST(1.0E0 + t199.f6 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f6 * t199.al) END AS g6, SUM(CASE WHEN CAST(1.0E0 + t199.f6 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f6 * t199.al) END) OVER (PARTITION BY t199.xi, t199.lookback, t199.sb ORDER BY t199.bk NULLS LAST) AS t6, t199.f7, CASE WHEN CAST(1.0E0 + t199.f7 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f7 * t199.al) END AS g7, SUM(CASE WHEN CAST(1.0E0 + t199.f7 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f7 * t199.al) END) OVER (PARTITION BY t199.xi, t199.lookback, t199.sb ORDER BY t199.bk NULLS LAST) AS t7, t199.f8, CASE WHEN CAST(1.0E0 + t199.f8 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f8 * t199.al) END AS g8, SUM(CASE WHEN CAST(1.0E0 + t199.f8 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f8 * t199.al) END) OVER (PARTITION BY t199.xi, t199.lookback, t199.sb ORDER BY t199.bk NULLS LAST) AS t8, t199.f9, CASE WHEN CAST(1.0E0 + t199.f9 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f9 * t199.al) END AS g9, SUM(CASE WHEN CAST(1.0E0 + t199.f9 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f9 * t199.al) END) OVER (PARTITION BY t199.xi, t199.lookback, t199.sb ORDER BY t199.bk NULLS LAST) AS t9, t199.f10, CASE WHEN CAST(1.0E0 + t199.f10 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f10 * t199.al) END AS g10, SUM(CASE WHEN CAST(1.0E0 + t199.f10 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f10 * t199.al) END) OVER (PARTITION BY t199.xi, t199.lookback, t199.sb ORDER BY t199.bk NULLS LAST) AS t10, t199.f11, CASE WHEN CAST(1.0E0 + t199.f11 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f11 * t199.al) END AS g11, SUM(CASE WHEN CAST(1.0E0 + t199.f11 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f11 * t199.al) END) OVER (PARTITION BY t199.xi, t199.lookback, t199.sb ORDER BY t199.bk NULLS LAST) AS t11, t199.f12, CASE WHEN CAST(1.0E0 + t199.f12 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f12 * t199.al) END AS g12, SUM(CASE WHEN CAST(1.0E0 + t199.f12 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f12 * t199.al) END) OVER (PARTITION BY t199.xi, t199.lookback, t199.sb ORDER BY t199.bk NULLS LAST) AS t12, t199.f13, CASE WHEN CAST(1.0E0 + t199.f13 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f13 * t199.al) END AS g13, SUM(CASE WHEN CAST(1.0E0 + t199.f13 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f13 * t199.al) END) OVER (PARTITION BY t199.xi, t199.lookback, t199.sb ORDER BY t199.bk NULLS LAST) AS t13, t199.f14, CASE WHEN CAST(1.0E0 + t199.f14 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f14 * t199.al) END AS g14, SUM(CASE WHEN CAST(1.0E0 + t199.f14 * t199.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t199.f14 * t199.al) END) OVER (PARTITION BY t199.xi, t199.lookback, t199.sb ORDER BY t199.bk NULLS LAST) AS t14
  FROM (
    SELECT t198.lookback AS lookback, t198.xi AS xi, t198.bk AS bk, t198.dv AS dv, t198.dn AS dn, t198.sb AS sb, t198.al AS al, CASE WHEN t198.be = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t198.pfn0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t198.pfd0 AS DOUBLE) / CAST(t198.pfn0 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t198.be AS DOUBLE)) END AS f0, CASE WHEN t198.be = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t198.pfn1 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t198.pfd1 AS DOUBLE) / CAST(t198.pfn1 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t198.be AS DOUBLE)) END AS f1, CASE WHEN t198.be = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t198.pfn2 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t198.pfd2 AS DOUBLE) / CAST(t198.pfn2 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t198.be AS DOUBLE)) END AS f2, CASE WHEN t198.be = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t198.pfn3 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t198.pfd3 AS DOUBLE) / CAST(t198.pfn3 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t198.be AS DOUBLE)) END AS f3, CASE WHEN t198.be = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t198.pfn4 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t198.pfd4 AS DOUBLE) / CAST(t198.pfn4 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t198.be AS DOUBLE)) END AS f4, CASE WHEN t198.be = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t198.pfn5 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t198.pfd5 AS DOUBLE) / CAST(t198.pfn5 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t198.be AS DOUBLE)) END AS f5, CASE WHEN t198.be = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t198.pfn6 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t198.pfd6 AS DOUBLE) / CAST(t198.pfn6 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t198.be AS DOUBLE)) END AS f6, CASE WHEN t198.be = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t198.pfn7 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t198.pfd7 AS DOUBLE) / CAST(t198.pfn7 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t198.be AS DOUBLE)) END AS f7, CASE WHEN t198.be = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t198.pfn8 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t198.pfd8 AS DOUBLE) / CAST(t198.pfn8 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t198.be AS DOUBLE)) END AS f8, CASE WHEN t198.be = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t198.pfn9 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t198.pfd9 AS DOUBLE) / CAST(t198.pfn9 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t198.be AS DOUBLE)) END AS f9, CASE WHEN t198.be = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t198.pfn10 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t198.pfd10 AS DOUBLE) / CAST(t198.pfn10 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t198.be AS DOUBLE)) END AS f10, CASE WHEN t198.be = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t198.pfn11 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t198.pfd11 AS DOUBLE) / CAST(t198.pfn11 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t198.be AS DOUBLE)) END AS f11, CASE WHEN t198.be = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t198.pfn12 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t198.pfd12 AS DOUBLE) / CAST(t198.pfn12 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t198.be AS DOUBLE)) END AS f12, CASE WHEN t198.be = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t198.pfn13 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t198.pfd13 AS DOUBLE) / CAST(t198.pfn13 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t198.be AS DOUBLE)) END AS f13, CASE WHEN t198.be = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t198.pfn14 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t198.pfd14 AS DOUBLE) / CAST(t198.pfn14 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t198.be AS DOUBLE)) END AS f14, ((t198.xi * 10 + t198.lookback) * 10000 + (t198.bk - t198.ici * 100000)) * 100 + t198.sb AS nkey
    FROM (
      SELECT *, (CAST(CAST(date_diff('day', t195.fd, t195.fn) AS DOUBLE) AS DOUBLE) / 360.0E0) AS be, (CAST(CAST(date_diff('day', t195.dv, t195.dn) AS DOUBLE) AS DOUBLE) / 360.0E0) AS al
      FROM (
        SELECT *, (t192.pcid * 100000 + date_diff('day', DATE '2026-12-21', t192.fn)) * 100 + t192.sb AS pfn_key
        FROM (
          SELECT *, (t179.pcid * 100000 + date_diff('day', DATE '2026-12-21', t188.fd)) * 100 + t191.sb AS pfd_key
          FROM (
            SELECT DISTINCT t177.idx, t177.lookback
            FROM __let3 AS t177
            WHERE t177.kind = 'OIS'
          ) AS t178
          JOIN __let10 AS t179 ON t178.idx = t179.ix
          JOIN (
            SELECT t183.ci AS aci, t183.bk AS bk, t183.a AS dv
            FROM (
              SELECT t180.ci AS ci, 0 AS bi, t180.fol AS a, t180.bk AS bk, t180.biz AS biz
              FROM __let2 AS t180
              UNION ALL
              SELECT t181.ci AS ci, 1 AS bi, t181.pre AS a, t181.bk AS bk, t181.biz AS biz
              FROM __let2 AS t181
              UNION ALL
              SELECT t182.ci AS ci, 2 AS bi, t182.mf AS a, t182.bk AS bk, t182.biz AS biz
              FROM __let2 AS t182
            ) AS t183
            WHERE t183.bi = 0 AND t183.biz = 1
          ) AS t184 ON t179.ici = t184.aci
          JOIN (
            SELECT t185.bkey AS dn_n, t185.bt AS dn
            FROM __let1 AS t185
          ) AS t186 ON t186.dn_n = t184.bk + 1
          JOIN (
            SELECT t187.bkey AS fd_n, t187.bt AS fd
            FROM __let1 AS t187
          ) AS t188 ON t188.fd_n = t184.bk - t178.lookback
          JOIN (
            SELECT t189.bkey AS fn_n, t189.bt AS fn
            FROM __let1 AS t189
          ) AS t190 ON t190.fn_n = t184.bk - t178.lookback + 1
          JOIN __let6 AS t191 ON TRUE
        ) AS t192
        JOIN (
          SELECT t193.gkey AS pfd_k, t193.d0 AS pfd0, t193.d1 AS pfd1, t193.d2 AS pfd2, t193.d3 AS pfd3, t193.d4 AS pfd4, t193.d5 AS pfd5, t193.d6 AS pfd6, t193.d7 AS pfd7, t193.d8 AS pfd8, t193.d9 AS pfd9, t193.d10 AS pfd10, t193.d11 AS pfd11, t193.d12 AS pfd12, t193.d13 AS pfd13, t193.d14 AS pfd14
          FROM __let8 AS t193
        ) AS t194 ON t192.pfd_key = t194.pfd_k
      ) AS t195
      JOIN (
        SELECT t196.gkey AS pfn_k, t196.d0 AS pfn0, t196.d1 AS pfn1, t196.d2 AS pfn2, t196.d3 AS pfn3, t196.d4 AS pfn4, t196.d5 AS pfn5, t196.d6 AS pfn6, t196.d7 AS pfn7, t196.d8 AS pfn8, t196.d9 AS pfn9, t196.d10 AS pfn10, t196.d11 AS pfn11, t196.d12 AS pfn12, t196.d13 AS pfn13, t196.d14 AS pfn14
        FROM __let8 AS t196
      ) AS t197 ON t195.pfn_key = t197.pfn_k
    ) AS t198
  ) AS t199), __let13 AS (SELECT t249.trade, t249.sb, SUM(t249.v0) AS v0, SUM(t249.v1) AS v1, SUM(t249.v2) AS v2, SUM(t249.v3) AS v3, SUM(t249.v4) AS v4, SUM(t249.v5) AS v5, SUM(t249.v6) AS v6, SUM(t249.v7) AS v7, SUM(t249.v8) AS v8, SUM(t249.v9) AS v9, SUM(t249.v10) AS v10, SUM(t249.v11) AS v11, SUM(t249.v12) AS v12, SUM(t249.v13) AS v13, SUM(t249.v14) AS v14
  FROM (
    SELECT t58.trade AS trade, t91.psb AS sb, t58.nr * t91.pd0 AS v0, t58.nr * t91.pd1 AS v1, t58.nr * t91.pd2 AS v2, t58.nr * t91.pd3 AS v3, t58.nr * t91.pd4 AS v4, t58.nr * t91.pd5 AS v5, t58.nr * t91.pd6 AS v6, t58.nr * t91.pd7 AS v7, t58.nr * t91.pd8 AS v8, t58.nr * t91.pd9 AS v9, t58.nr * t91.pd10 AS v10, t58.nr * t91.pd11 AS v11, t58.nr * t91.pd12 AS v12, t58.nr * t91.pd13 AS v13, t58.nr * t91.pd14 AS v14
    FROM (
      SELECT t46.trade AS trade, t46.rule * 100000 + t55.e_d AS pkey, t46.nd * CASE WHEN t46.dc = 'ACT_360' THEN (CAST(CAST(date_diff('day', t57.s, t55.e) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t46.dc = 'ACT_365F' THEN (CAST(CAST(date_diff('day', t57.s, t55.e) AS DOUBLE) AS DOUBLE) / 365.0E0) WHEN t46.dc = '30_360' THEN (CAST(CAST(360 * (date_part('year', t55.e) - date_part('year', t57.s)) + 30 * (date_part('month', t55.e) - date_part('month', t57.s)) + (CASE WHEN date_part('day', t55.e) = 31 AND CASE WHEN date_part('day', t57.s) = 31 THEN 30 ELSE date_part('day', t57.s) END = 30 THEN 30 ELSE date_part('day', t55.e) END - CASE WHEN date_part('day', t57.s) = 31 THEN 30 ELSE date_part('day', t57.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t46.dc = '30E_360' THEN (CAST(CAST(360 * (date_part('year', t55.e) - date_part('year', t57.s)) + 30 * (date_part('month', t55.e) - date_part('month', t57.s)) + (CASE WHEN date_part('day', t55.e) = 31 THEN 30 ELSE date_part('day', t55.e) END - CASE WHEN date_part('day', t57.s) = 31 THEN 30 ELSE date_part('day', t57.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) ELSE CAST(date_part('year', t55.e) - date_part('year', t57.s) - 1 AS DOUBLE) + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t57.s), 1, 1), make_date(date_part('year', t57.s) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', t57.s, make_date(date_part('year', t57.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t57.s), 1, 1), make_date(date_part('year', t57.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t55.e), 1, 1), make_date(date_part('year', t55.e) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', make_date(date_part('year', t55.e), 1, 1), t55.e) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t55.e), 1, 1), make_date(date_part('year', t55.e) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END END * t46.rate AS nr
      FROM (
        SELECT *, CASE WHEN t45.x = 0 THEN t43.ek ELSE t43.mk - t45.x * t43.ms END AS ek1, CASE WHEN t45.x = t43.np - 1 THEN t43.sk ELSE t43.mk - (t45.x + 1) * t43.ms END AS sk1
        FROM (
          SELECT *
          FROM __let3 AS t42
          WHERE t42.kind = 'FIXED'
        ) AS t43
        CROSS JOIN LATERAL (
          SELECT UNNEST(range(0, t43.np)) AS x
        ) AS t45
      ) AS t46
      JOIN (
        SELECT t54.mkey AS e_k, t54.ma AS e, t54.mk AS e_d
        FROM __let4 AS t54
      ) AS t55 ON t55.e_k = t46.ek1
      JOIN (
        SELECT t56.mkey AS s_k, t56.ma AS s
        FROM __let4 AS t56
      ) AS t57 ON t57.s_k = t46.sk1
    ) AS t58
    JOIN (
      SELECT t90.pkey AS pk, t90.psb AS psb, t90.pd0 AS pd0, t90.pd1 AS pd1, t90.pd2 AS pd2, t90.pd3 AS pd3, t90.pd4 AS pd4, t90.pd5 AS pd5, t90.pd6 AS pd6, t90.pd7 AS pd7, t90.pd8 AS pd8, t90.pd9 AS pd9, t90.pd10 AS pd10, t90.pd11 AS pd11, t90.pd12 AS pd12, t90.pd13 AS pd13, t90.pd14 AS pd14
      FROM __let9 AS t90
    ) AS t91 ON t58.pkey = t91.pk
    UNION ALL
    SELECT t107.trade AS trade, t109.psb AS sb, t107.nq * t109.pd0 * (t138.f0 + t107.rate) AS v0, t107.nq * t109.pd1 * (t138.f1 + t107.rate) AS v1, t107.nq * t109.pd2 * (t138.f2 + t107.rate) AS v2, t107.nq * t109.pd3 * (t138.f3 + t107.rate) AS v3, t107.nq * t109.pd4 * (t138.f4 + t107.rate) AS v4, t107.nq * t109.pd5 * (t138.f5 + t107.rate) AS v5, t107.nq * t109.pd6 * (t138.f6 + t107.rate) AS v6, t107.nq * t109.pd7 * (t138.f7 + t107.rate) AS v7, t107.nq * t109.pd8 * (t138.f8 + t107.rate) AS v8, t107.nq * t109.pd9 * (t138.f9 + t107.rate) AS v9, t107.nq * t109.pd10 * (t138.f10 + t107.rate) AS v10, t107.nq * t109.pd11 * (t138.f11 + t107.rate) AS v11, t107.nq * t109.pd12 * (t138.f12 + t107.rate) AS v12, t107.nq * t109.pd13 * (t138.f13 + t107.rate) AS v13, t107.nq * t109.pd14 * (t138.f14 + t107.rate) AS v14
    FROM (
      SELECT t102.trade AS trade, t102.rule * 100000 + t104.e_d AS pkey, t102.nd * CASE WHEN t102.dc = 'ACT_360' THEN (CAST(CAST(date_diff('day', t106.s, t104.e) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t102.dc = 'ACT_365F' THEN (CAST(CAST(date_diff('day', t106.s, t104.e) AS DOUBLE) AS DOUBLE) / 365.0E0) WHEN t102.dc = '30_360' THEN (CAST(CAST(360 * (date_part('year', t104.e) - date_part('year', t106.s)) + 30 * (date_part('month', t104.e) - date_part('month', t106.s)) + (CASE WHEN date_part('day', t104.e) = 31 AND CASE WHEN date_part('day', t106.s) = 31 THEN 30 ELSE date_part('day', t106.s) END = 30 THEN 30 ELSE date_part('day', t104.e) END - CASE WHEN date_part('day', t106.s) = 31 THEN 30 ELSE date_part('day', t106.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t102.dc = '30E_360' THEN (CAST(CAST(360 * (date_part('year', t104.e) - date_part('year', t106.s)) + 30 * (date_part('month', t104.e) - date_part('month', t106.s)) + (CASE WHEN date_part('day', t104.e) = 31 THEN 30 ELSE date_part('day', t104.e) END - CASE WHEN date_part('day', t106.s) = 31 THEN 30 ELSE date_part('day', t106.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) ELSE CAST(date_part('year', t104.e) - date_part('year', t106.s) - 1 AS DOUBLE) + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t106.s), 1, 1), make_date(date_part('year', t106.s) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', t106.s, make_date(date_part('year', t106.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t106.s), 1, 1), make_date(date_part('year', t106.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t104.e), 1, 1), make_date(date_part('year', t104.e) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', make_date(date_part('year', t104.e), 1, 1), t104.e) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t104.e), 1, 1), make_date(date_part('year', t104.e) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END END AS nq, t102.rate AS rate, t102.xi * 100000 + t106.s_d AS fk
      FROM (
        SELECT *, CASE WHEN t101.x = 0 THEN t93.ek ELSE t93.mk - t101.x * t93.ms END AS ek1, CASE WHEN t101.x = t93.np - 1 THEN t93.sk ELSE t93.mk - (t101.x + 1) * t93.ms END AS sk1
        FROM (
          SELECT *
          FROM __let3 AS t92
          WHERE t92.kind = 'IBOR'
        ) AS t93
        JOIN __let10 AS t99 ON t93.idx = t99.ix
        CROSS JOIN LATERAL (
          SELECT UNNEST(range(0, t93.np)) AS x
        ) AS t101
      ) AS t102
      JOIN (
        SELECT t103.mkey AS e_k, t103.ma AS e, t103.mk AS e_d
        FROM __let4 AS t103
      ) AS t104 ON t104.e_k = t102.ek1
      JOIN (
        SELECT t105.mkey AS s_k, t105.ma AS s, t105.mk AS s_d
        FROM __let4 AS t105
      ) AS t106 ON t106.s_k = t102.sk1
    ) AS t107
    JOIN (
      SELECT t108.pkey AS pk, t108.psb AS psb, t108.pd0 AS pd0, t108.pd1 AS pd1, t108.pd2 AS pd2, t108.pd3 AS pd3, t108.pd4 AS pd4, t108.pd5 AS pd5, t108.pd6 AS pd6, t108.pd7 AS pd7, t108.pd8 AS pd8, t108.pd9 AS pd9, t108.pd10 AS pd10, t108.pd11 AS pd11, t108.pd12 AS pd12, t108.pd13 AS pd13, t108.pd14 AS pd14
      FROM __let9 AS t108
    ) AS t109 ON t107.pkey = t109.pk
    JOIN (
      SELECT (t137.xi * 100000 + t137.k) * 100 + t137.sb AS fkey, CASE WHEN t137.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t137.qm0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t137.qv0 AS DOUBLE) / CAST(t137.qm0 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t137.tau AS DOUBLE)) END AS f0, CASE WHEN t137.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t137.qm1 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t137.qv1 AS DOUBLE) / CAST(t137.qm1 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t137.tau AS DOUBLE)) END AS f1, CASE WHEN t137.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t137.qm2 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t137.qv2 AS DOUBLE) / CAST(t137.qm2 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t137.tau AS DOUBLE)) END AS f2, CASE WHEN t137.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t137.qm3 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t137.qv3 AS DOUBLE) / CAST(t137.qm3 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t137.tau AS DOUBLE)) END AS f3, CASE WHEN t137.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t137.qm4 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t137.qv4 AS DOUBLE) / CAST(t137.qm4 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t137.tau AS DOUBLE)) END AS f4, CASE WHEN t137.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t137.qm5 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t137.qv5 AS DOUBLE) / CAST(t137.qm5 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t137.tau AS DOUBLE)) END AS f5, CASE WHEN t137.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t137.qm6 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t137.qv6 AS DOUBLE) / CAST(t137.qm6 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t137.tau AS DOUBLE)) END AS f6, CASE WHEN t137.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t137.qm7 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t137.qv7 AS DOUBLE) / CAST(t137.qm7 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t137.tau AS DOUBLE)) END AS f7, CASE WHEN t137.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t137.qm8 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t137.qv8 AS DOUBLE) / CAST(t137.qm8 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t137.tau AS DOUBLE)) END AS f8, CASE WHEN t137.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t137.qm9 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t137.qv9 AS DOUBLE) / CAST(t137.qm9 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t137.tau AS DOUBLE)) END AS f9, CASE WHEN t137.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t137.qm10 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t137.qv10 AS DOUBLE) / CAST(t137.qm10 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t137.tau AS DOUBLE)) END AS f10, CASE WHEN t137.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t137.qm11 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t137.qv11 AS DOUBLE) / CAST(t137.qm11 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t137.tau AS DOUBLE)) END AS f11, CASE WHEN t137.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t137.qm12 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t137.qv12 AS DOUBLE) / CAST(t137.qm12 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t137.tau AS DOUBLE)) END AS f12, CASE WHEN t137.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t137.qm13 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t137.qv13 AS DOUBLE) / CAST(t137.qm13 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t137.tau AS DOUBLE)) END AS f13, CASE WHEN t137.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t137.qm14 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t137.qv14 AS DOUBLE) / CAST(t137.qm14 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t137.tau AS DOUBLE)) END AS f14
      FROM (
        SELECT *, (CAST(CAST(date_diff('day', t134.v, t134.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS tau
        FROM (
          SELECT *, (t131.pcid * 100000 + date_diff('day', DATE '2026-12-21', t131.mat)) * 100 + t131.sb AS qm_key
          FROM (
            SELECT *, (t129.pcid * 100000 + date_diff('day', DATE '2026-12-21', t129.v)) * 100 + t130.sb AS qv_key
            FROM (
              SELECT *, CASE WHEN t123.ieom = 1 AND t123.j_beom = 1 THEN t128.m_eomb ELSE t128.m_a END AS mat
              FROM (
                SELECT *, (t117.ici * 100000 + date_diff('day', DATE '2026-12-01', t117.v3)) * 10 + t117.ibi AS m_key
                FROM (
                  SELECT *, CAST(t116.v + to_months(t111.tenor) AS DATE) AS v3, (t111.ici * 100000 + date_diff('day', DATE '2026-12-01', t116.v)) * 10 + 0 AS j_key
                  FROM (
                    SELECT *
                    FROM __let10 AS t110
                    WHERE t110.tenor > 0
                  ) AS t111
                  JOIN (
                    SELECT t115.ci AS aci, t115.k AS k, t115.a AS v
                    FROM (
                      SELECT t112.ci AS ci, 0 AS bi, t112.k AS k, t112.fol AS a
                      FROM __let2 AS t112
                      UNION ALL
                      SELECT t113.ci AS ci, 1 AS bi, t113.k AS k, t113.pre AS a
                      FROM __let2 AS t113
                      UNION ALL
                      SELECT t114.ci AS ci, 2 AS bi, t114.k AS k, t114.mf AS a
                      FROM __let2 AS t114
                    ) AS t115
                    WHERE t115.bi = 0
                  ) AS t116 ON t111.ici = t116.aci
                ) AS t117
                JOIN (
                  SELECT t121.ckey AS j_k, t121.beom AS j_beom
                  FROM (
                    SELECT t118.akey * 10 + 0 AS ckey, t118.beom AS beom
                    FROM __let2 AS t118
                    UNION ALL
                    SELECT t119.akey * 10 + 1 AS ckey, t119.beom AS beom
                    FROM __let2 AS t119
                    UNION ALL
                    SELECT t120.akey * 10 + 2 AS ckey, t120.beom AS beom
                    FROM __let2 AS t120
                  ) AS t121
                ) AS t122 ON t117.j_key = t122.j_k
              ) AS t123
              JOIN (
                SELECT t127.ckey AS m_k, t127.a AS m_a, t127.eomb AS m_eomb
                FROM (
                  SELECT t124.akey * 10 + 0 AS ckey, t124.fol AS a, t124.eomb AS eomb
                  FROM __let2 AS t124
                  UNION ALL
                  SELECT t125.akey * 10 + 1 AS ckey, t125.pre AS a, t125.eomb AS eomb
                  FROM __let2 AS t125
                  UNION ALL
                  SELECT t126.akey * 10 + 2 AS ckey, t126.mf AS a, t126.eomb AS eomb
                  FROM __let2 AS t126
                ) AS t127
              ) AS t128 ON t123.m_key = t128.m_k
            ) AS t129
            JOIN __let6 AS t130 ON TRUE
          ) AS t131
          JOIN (
            SELECT t132.gkey AS qv_k, t132.d0 AS qv0, t132.d1 AS qv1, t132.d2 AS qv2, t132.d3 AS qv3, t132.d4 AS qv4, t132.d5 AS qv5, t132.d6 AS qv6, t132.d7 AS qv7, t132.d8 AS qv8, t132.d9 AS qv9, t132.d10 AS qv10, t132.d11 AS qv11, t132.d12 AS qv12, t132.d13 AS qv13, t132.d14 AS qv14
            FROM __let8 AS t132
          ) AS t133 ON t131.qv_key = t133.qv_k
        ) AS t134
        JOIN (
          SELECT t135.gkey AS qm_k, t135.d0 AS qm0, t135.d1 AS qm1, t135.d2 AS qm2, t135.d3 AS qm3, t135.d4 AS qm4, t135.d5 AS qm5, t135.d6 AS qm6, t135.d7 AS qm7, t135.d8 AS qm8, t135.d9 AS qm9, t135.d10 AS qm10, t135.d11 AS qm11, t135.d12 AS qm12, t135.d13 AS qm13, t135.d14 AS qm14
          FROM __let8 AS t135
        ) AS t136 ON t134.qm_key = t136.qm_k
      ) AS t137
    ) AS t138 ON t138.fkey = t107.fk * 100 + t109.psb
    UNION ALL
    SELECT t220.trade AS trade, t220.sb AS sb, t220.nq * t220.pd0 * (CASE WHEN t220.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(exp(t220.g0 + CASE WHEN t220.l0 IS NULL THEN 0.0E0 ELSE t220.l0 END) - 1.0E0 AS DOUBLE) / CAST(t220.tau AS DOUBLE)) END + t220.rate) AS v0, t220.nq * t220.pd1 * (CASE WHEN t220.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(exp(t220.g1 + CASE WHEN t220.l1 IS NULL THEN 0.0E0 ELSE t220.l1 END) - 1.0E0 AS DOUBLE) / CAST(t220.tau AS DOUBLE)) END + t220.rate) AS v1, t220.nq * t220.pd2 * (CASE WHEN t220.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(exp(t220.g2 + CASE WHEN t220.l2 IS NULL THEN 0.0E0 ELSE t220.l2 END) - 1.0E0 AS DOUBLE) / CAST(t220.tau AS DOUBLE)) END + t220.rate) AS v2, t220.nq * t220.pd3 * (CASE WHEN t220.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(exp(t220.g3 + CASE WHEN t220.l3 IS NULL THEN 0.0E0 ELSE t220.l3 END) - 1.0E0 AS DOUBLE) / CAST(t220.tau AS DOUBLE)) END + t220.rate) AS v3, t220.nq * t220.pd4 * (CASE WHEN t220.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(exp(t220.g4 + CASE WHEN t220.l4 IS NULL THEN 0.0E0 ELSE t220.l4 END) - 1.0E0 AS DOUBLE) / CAST(t220.tau AS DOUBLE)) END + t220.rate) AS v4, t220.nq * t220.pd5 * (CASE WHEN t220.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(exp(t220.g5 + CASE WHEN t220.l5 IS NULL THEN 0.0E0 ELSE t220.l5 END) - 1.0E0 AS DOUBLE) / CAST(t220.tau AS DOUBLE)) END + t220.rate) AS v5, t220.nq * t220.pd6 * (CASE WHEN t220.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(exp(t220.g6 + CASE WHEN t220.l6 IS NULL THEN 0.0E0 ELSE t220.l6 END) - 1.0E0 AS DOUBLE) / CAST(t220.tau AS DOUBLE)) END + t220.rate) AS v6, t220.nq * t220.pd7 * (CASE WHEN t220.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(exp(t220.g7 + CASE WHEN t220.l7 IS NULL THEN 0.0E0 ELSE t220.l7 END) - 1.0E0 AS DOUBLE) / CAST(t220.tau AS DOUBLE)) END + t220.rate) AS v7, t220.nq * t220.pd8 * (CASE WHEN t220.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(exp(t220.g8 + CASE WHEN t220.l8 IS NULL THEN 0.0E0 ELSE t220.l8 END) - 1.0E0 AS DOUBLE) / CAST(t220.tau AS DOUBLE)) END + t220.rate) AS v8, t220.nq * t220.pd9 * (CASE WHEN t220.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(exp(t220.g9 + CASE WHEN t220.l9 IS NULL THEN 0.0E0 ELSE t220.l9 END) - 1.0E0 AS DOUBLE) / CAST(t220.tau AS DOUBLE)) END + t220.rate) AS v9, t220.nq * t220.pd10 * (CASE WHEN t220.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(exp(t220.g10 + CASE WHEN t220.l10 IS NULL THEN 0.0E0 ELSE t220.l10 END) - 1.0E0 AS DOUBLE) / CAST(t220.tau AS DOUBLE)) END + t220.rate) AS v10, t220.nq * t220.pd11 * (CASE WHEN t220.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(exp(t220.g11 + CASE WHEN t220.l11 IS NULL THEN 0.0E0 ELSE t220.l11 END) - 1.0E0 AS DOUBLE) / CAST(t220.tau AS DOUBLE)) END + t220.rate) AS v11, t220.nq * t220.pd12 * (CASE WHEN t220.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(exp(t220.g12 + CASE WHEN t220.l12 IS NULL THEN 0.0E0 ELSE t220.l12 END) - 1.0E0 AS DOUBLE) / CAST(t220.tau AS DOUBLE)) END + t220.rate) AS v12, t220.nq * t220.pd13 * (CASE WHEN t220.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(exp(t220.g13 + CASE WHEN t220.l13 IS NULL THEN 0.0E0 ELSE t220.l13 END) - 1.0E0 AS DOUBLE) / CAST(t220.tau AS DOUBLE)) END + t220.rate) AS v13, t220.nq * t220.pd14 * (CASE WHEN t220.tau = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(exp(t220.g14 + CASE WHEN t220.l14 IS NULL THEN 0.0E0 ELSE t220.l14 END) - 1.0E0 AS DOUBLE) / CAST(t220.tau AS DOUBLE)) END + t220.rate) AS v14
    FROM (
      SELECT *, (CAST(CAST(date_diff('day', t206.s, t206.e) AS DOUBLE) AS DOUBLE) / 360.0E0) AS tau
      FROM (
        SELECT t172.trade AS trade, t172.sb AS sb, t172.s AS s, t172.e AS e, t172.nq AS nq, t172.rate AS rate, t172.pkey AS pkey, CASE WHEN CAST(CASE WHEN t174.pt0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p00 AS DOUBLE) / CAST(t174.pt0 AS DOUBLE)) END AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(CASE WHEN t174.pt0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p00 AS DOUBLE) / CAST(t174.pt0 AS DOUBLE)) END) END AS g0, CASE WHEN CAST(CASE WHEN t174.pt1 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p01 AS DOUBLE) / CAST(t174.pt1 AS DOUBLE)) END AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(CASE WHEN t174.pt1 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p01 AS DOUBLE) / CAST(t174.pt1 AS DOUBLE)) END) END AS g1, CASE WHEN CAST(CASE WHEN t174.pt2 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p02 AS DOUBLE) / CAST(t174.pt2 AS DOUBLE)) END AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(CASE WHEN t174.pt2 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p02 AS DOUBLE) / CAST(t174.pt2 AS DOUBLE)) END) END AS g2, CASE WHEN CAST(CASE WHEN t174.pt3 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p03 AS DOUBLE) / CAST(t174.pt3 AS DOUBLE)) END AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(CASE WHEN t174.pt3 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p03 AS DOUBLE) / CAST(t174.pt3 AS DOUBLE)) END) END AS g3, CASE WHEN CAST(CASE WHEN t174.pt4 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p04 AS DOUBLE) / CAST(t174.pt4 AS DOUBLE)) END AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(CASE WHEN t174.pt4 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p04 AS DOUBLE) / CAST(t174.pt4 AS DOUBLE)) END) END AS g4, CASE WHEN CAST(CASE WHEN t174.pt5 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p05 AS DOUBLE) / CAST(t174.pt5 AS DOUBLE)) END AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(CASE WHEN t174.pt5 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p05 AS DOUBLE) / CAST(t174.pt5 AS DOUBLE)) END) END AS g5, CASE WHEN CAST(CASE WHEN t174.pt6 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p06 AS DOUBLE) / CAST(t174.pt6 AS DOUBLE)) END AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(CASE WHEN t174.pt6 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p06 AS DOUBLE) / CAST(t174.pt6 AS DOUBLE)) END) END AS g6, CASE WHEN CAST(CASE WHEN t174.pt7 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p07 AS DOUBLE) / CAST(t174.pt7 AS DOUBLE)) END AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(CASE WHEN t174.pt7 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p07 AS DOUBLE) / CAST(t174.pt7 AS DOUBLE)) END) END AS g7, CASE WHEN CAST(CASE WHEN t174.pt8 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p08 AS DOUBLE) / CAST(t174.pt8 AS DOUBLE)) END AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(CASE WHEN t174.pt8 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p08 AS DOUBLE) / CAST(t174.pt8 AS DOUBLE)) END) END AS g8, CASE WHEN CAST(CASE WHEN t174.pt9 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p09 AS DOUBLE) / CAST(t174.pt9 AS DOUBLE)) END AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(CASE WHEN t174.pt9 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p09 AS DOUBLE) / CAST(t174.pt9 AS DOUBLE)) END) END AS g9, CASE WHEN CAST(CASE WHEN t174.pt10 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p010 AS DOUBLE) / CAST(t174.pt10 AS DOUBLE)) END AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(CASE WHEN t174.pt10 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p010 AS DOUBLE) / CAST(t174.pt10 AS DOUBLE)) END) END AS g10, CASE WHEN CAST(CASE WHEN t174.pt11 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p011 AS DOUBLE) / CAST(t174.pt11 AS DOUBLE)) END AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(CASE WHEN t174.pt11 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p011 AS DOUBLE) / CAST(t174.pt11 AS DOUBLE)) END) END AS g11, CASE WHEN CAST(CASE WHEN t174.pt12 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p012 AS DOUBLE) / CAST(t174.pt12 AS DOUBLE)) END AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(CASE WHEN t174.pt12 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p012 AS DOUBLE) / CAST(t174.pt12 AS DOUBLE)) END) END AS g12, CASE WHEN CAST(CASE WHEN t174.pt13 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p013 AS DOUBLE) / CAST(t174.pt13 AS DOUBLE)) END AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(CASE WHEN t174.pt13 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p013 AS DOUBLE) / CAST(t174.pt13 AS DOUBLE)) END) END AS g13, CASE WHEN CAST(CASE WHEN t174.pt14 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p014 AS DOUBLE) / CAST(t174.pt14 AS DOUBLE)) END AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(CASE WHEN t174.pt14 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t172.p014 AS DOUBLE) / CAST(t174.pt14 AS DOUBLE)) END) END AS g14
        FROM (
          SELECT *, (t169.pcid * 100000 + date_diff('day', DATE '2026-12-21', t169.vt)) * 100 + t169.sb AS pt_key
          FROM (
            SELECT *, (t164.pcid * 100000 + date_diff('day', DATE '2026-12-21', t166.v0)) * 100 + t164.sb AS p0_key
            FROM (
              SELECT *
              FROM __let11 AS t163
              WHERE t163.lookback = 0
            ) AS t164
            JOIN (
              SELECT t165.bkey AS v0_n, t165.bt AS v0
              FROM __let1 AS t165
            ) AS t166 ON t166.v0_n = t164.os
            JOIN (
              SELECT t167.bkey AS vt_n, t167.bt AS vt
              FROM __let1 AS t167
            ) AS t168 ON t168.vt_n = t164.os + (t164.n - t164.lockout)
          ) AS t169
          JOIN (
            SELECT t170.gkey AS p0_k, t170.d0 AS p00, t170.d1 AS p01, t170.d2 AS p02, t170.d3 AS p03, t170.d4 AS p04, t170.d5 AS p05, t170.d6 AS p06, t170.d7 AS p07, t170.d8 AS p08, t170.d9 AS p09, t170.d10 AS p010, t170.d11 AS p011, t170.d12 AS p012, t170.d13 AS p013, t170.d14 AS p014
            FROM __let8 AS t170
          ) AS t171 ON t169.p0_key = t171.p0_k
        ) AS t172
        JOIN (
          SELECT t173.gkey AS pt_k, t173.d0 AS pt0, t173.d1 AS pt1, t173.d2 AS pt2, t173.d3 AS pt3, t173.d4 AS pt4, t173.d5 AS pt5, t173.d6 AS pt6, t173.d7 AS pt7, t173.d8 AS pt8, t173.d9 AS pt9, t173.d10 AS pt10, t173.d11 AS pt11, t173.d12 AS pt12, t173.d13 AS pt13, t173.d14 AS pt14
          FROM __let8 AS t173
        ) AS t174 ON t172.pt_key = t174.pt_k
        UNION ALL
        SELECT t270.trade AS trade, t270.sb AS sb, t270.s AS s, t270.e AS e, t270.nq AS nq, t270.rate AS rate, t270.pkey AS pkey, CASE WHEN t270.n = 1 THEN CASE WHEN CAST(1.0E0 + t270.a_f0 * t270.__v2 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f0 * t270.__v2) END ELSE t270.z_t0 - t270.a_t0 + t270.a_g0 + CASE WHEN (t270.s IS DISTINCT FROM t270.a_dv) THEN CASE WHEN CAST(1.0E0 + t270.a_f0 * t270.__v3 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f0 * t270.__v3) END - t270.a_g0 ELSE 0.0E0 END + CASE WHEN t270.lockout = 0 AND (t270.e IS DISTINCT FROM t270.z_dn) THEN CASE WHEN CAST(1.0E0 + t270.z_f0 * t270.__v4 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.z_f0 * t270.__v4) END - t270.z_g0 ELSE 0.0E0 END END AS g0, CASE WHEN t270.n = 1 THEN CASE WHEN CAST(1.0E0 + t270.a_f1 * t270.__v2 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f1 * t270.__v2) END ELSE t270.z_t1 - t270.a_t1 + t270.a_g1 + CASE WHEN (t270.s IS DISTINCT FROM t270.a_dv) THEN CASE WHEN CAST(1.0E0 + t270.a_f1 * t270.__v3 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f1 * t270.__v3) END - t270.a_g1 ELSE 0.0E0 END + CASE WHEN t270.lockout = 0 AND (t270.e IS DISTINCT FROM t270.z_dn) THEN CASE WHEN CAST(1.0E0 + t270.z_f1 * t270.__v4 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.z_f1 * t270.__v4) END - t270.z_g1 ELSE 0.0E0 END END AS g1, CASE WHEN t270.n = 1 THEN CASE WHEN CAST(1.0E0 + t270.a_f2 * t270.__v2 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f2 * t270.__v2) END ELSE t270.z_t2 - t270.a_t2 + t270.a_g2 + CASE WHEN (t270.s IS DISTINCT FROM t270.a_dv) THEN CASE WHEN CAST(1.0E0 + t270.a_f2 * t270.__v3 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f2 * t270.__v3) END - t270.a_g2 ELSE 0.0E0 END + CASE WHEN t270.lockout = 0 AND (t270.e IS DISTINCT FROM t270.z_dn) THEN CASE WHEN CAST(1.0E0 + t270.z_f2 * t270.__v4 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.z_f2 * t270.__v4) END - t270.z_g2 ELSE 0.0E0 END END AS g2, CASE WHEN t270.n = 1 THEN CASE WHEN CAST(1.0E0 + t270.a_f3 * t270.__v2 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f3 * t270.__v2) END ELSE t270.z_t3 - t270.a_t3 + t270.a_g3 + CASE WHEN (t270.s IS DISTINCT FROM t270.a_dv) THEN CASE WHEN CAST(1.0E0 + t270.a_f3 * t270.__v3 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f3 * t270.__v3) END - t270.a_g3 ELSE 0.0E0 END + CASE WHEN t270.lockout = 0 AND (t270.e IS DISTINCT FROM t270.z_dn) THEN CASE WHEN CAST(1.0E0 + t270.z_f3 * t270.__v4 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.z_f3 * t270.__v4) END - t270.z_g3 ELSE 0.0E0 END END AS g3, CASE WHEN t270.n = 1 THEN CASE WHEN CAST(1.0E0 + t270.a_f4 * t270.__v2 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f4 * t270.__v2) END ELSE t270.z_t4 - t270.a_t4 + t270.a_g4 + CASE WHEN (t270.s IS DISTINCT FROM t270.a_dv) THEN CASE WHEN CAST(1.0E0 + t270.a_f4 * t270.__v3 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f4 * t270.__v3) END - t270.a_g4 ELSE 0.0E0 END + CASE WHEN t270.lockout = 0 AND (t270.e IS DISTINCT FROM t270.z_dn) THEN CASE WHEN CAST(1.0E0 + t270.z_f4 * t270.__v4 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.z_f4 * t270.__v4) END - t270.z_g4 ELSE 0.0E0 END END AS g4, CASE WHEN t270.n = 1 THEN CASE WHEN CAST(1.0E0 + t270.a_f5 * t270.__v2 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f5 * t270.__v2) END ELSE t270.z_t5 - t270.a_t5 + t270.a_g5 + CASE WHEN (t270.s IS DISTINCT FROM t270.a_dv) THEN CASE WHEN CAST(1.0E0 + t270.a_f5 * t270.__v3 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f5 * t270.__v3) END - t270.a_g5 ELSE 0.0E0 END + CASE WHEN t270.lockout = 0 AND (t270.e IS DISTINCT FROM t270.z_dn) THEN CASE WHEN CAST(1.0E0 + t270.z_f5 * t270.__v4 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.z_f5 * t270.__v4) END - t270.z_g5 ELSE 0.0E0 END END AS g5, CASE WHEN t270.n = 1 THEN CASE WHEN CAST(1.0E0 + t270.a_f6 * t270.__v2 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f6 * t270.__v2) END ELSE t270.z_t6 - t270.a_t6 + t270.a_g6 + CASE WHEN (t270.s IS DISTINCT FROM t270.a_dv) THEN CASE WHEN CAST(1.0E0 + t270.a_f6 * t270.__v3 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f6 * t270.__v3) END - t270.a_g6 ELSE 0.0E0 END + CASE WHEN t270.lockout = 0 AND (t270.e IS DISTINCT FROM t270.z_dn) THEN CASE WHEN CAST(1.0E0 + t270.z_f6 * t270.__v4 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.z_f6 * t270.__v4) END - t270.z_g6 ELSE 0.0E0 END END AS g6, CASE WHEN t270.n = 1 THEN CASE WHEN CAST(1.0E0 + t270.a_f7 * t270.__v2 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f7 * t270.__v2) END ELSE t270.z_t7 - t270.a_t7 + t270.a_g7 + CASE WHEN (t270.s IS DISTINCT FROM t270.a_dv) THEN CASE WHEN CAST(1.0E0 + t270.a_f7 * t270.__v3 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f7 * t270.__v3) END - t270.a_g7 ELSE 0.0E0 END + CASE WHEN t270.lockout = 0 AND (t270.e IS DISTINCT FROM t270.z_dn) THEN CASE WHEN CAST(1.0E0 + t270.z_f7 * t270.__v4 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.z_f7 * t270.__v4) END - t270.z_g7 ELSE 0.0E0 END END AS g7, CASE WHEN t270.n = 1 THEN CASE WHEN CAST(1.0E0 + t270.a_f8 * t270.__v2 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f8 * t270.__v2) END ELSE t270.z_t8 - t270.a_t8 + t270.a_g8 + CASE WHEN (t270.s IS DISTINCT FROM t270.a_dv) THEN CASE WHEN CAST(1.0E0 + t270.a_f8 * t270.__v3 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f8 * t270.__v3) END - t270.a_g8 ELSE 0.0E0 END + CASE WHEN t270.lockout = 0 AND (t270.e IS DISTINCT FROM t270.z_dn) THEN CASE WHEN CAST(1.0E0 + t270.z_f8 * t270.__v4 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.z_f8 * t270.__v4) END - t270.z_g8 ELSE 0.0E0 END END AS g8, CASE WHEN t270.n = 1 THEN CASE WHEN CAST(1.0E0 + t270.a_f9 * t270.__v2 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f9 * t270.__v2) END ELSE t270.z_t9 - t270.a_t9 + t270.a_g9 + CASE WHEN (t270.s IS DISTINCT FROM t270.a_dv) THEN CASE WHEN CAST(1.0E0 + t270.a_f9 * t270.__v3 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f9 * t270.__v3) END - t270.a_g9 ELSE 0.0E0 END + CASE WHEN t270.lockout = 0 AND (t270.e IS DISTINCT FROM t270.z_dn) THEN CASE WHEN CAST(1.0E0 + t270.z_f9 * t270.__v4 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.z_f9 * t270.__v4) END - t270.z_g9 ELSE 0.0E0 END END AS g9, CASE WHEN t270.n = 1 THEN CASE WHEN CAST(1.0E0 + t270.a_f10 * t270.__v2 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f10 * t270.__v2) END ELSE t270.z_t10 - t270.a_t10 + t270.a_g10 + CASE WHEN (t270.s IS DISTINCT FROM t270.a_dv) THEN CASE WHEN CAST(1.0E0 + t270.a_f10 * t270.__v3 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f10 * t270.__v3) END - t270.a_g10 ELSE 0.0E0 END + CASE WHEN t270.lockout = 0 AND (t270.e IS DISTINCT FROM t270.z_dn) THEN CASE WHEN CAST(1.0E0 + t270.z_f10 * t270.__v4 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.z_f10 * t270.__v4) END - t270.z_g10 ELSE 0.0E0 END END AS g10, CASE WHEN t270.n = 1 THEN CASE WHEN CAST(1.0E0 + t270.a_f11 * t270.__v2 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f11 * t270.__v2) END ELSE t270.z_t11 - t270.a_t11 + t270.a_g11 + CASE WHEN (t270.s IS DISTINCT FROM t270.a_dv) THEN CASE WHEN CAST(1.0E0 + t270.a_f11 * t270.__v3 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f11 * t270.__v3) END - t270.a_g11 ELSE 0.0E0 END + CASE WHEN t270.lockout = 0 AND (t270.e IS DISTINCT FROM t270.z_dn) THEN CASE WHEN CAST(1.0E0 + t270.z_f11 * t270.__v4 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.z_f11 * t270.__v4) END - t270.z_g11 ELSE 0.0E0 END END AS g11, CASE WHEN t270.n = 1 THEN CASE WHEN CAST(1.0E0 + t270.a_f12 * t270.__v2 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f12 * t270.__v2) END ELSE t270.z_t12 - t270.a_t12 + t270.a_g12 + CASE WHEN (t270.s IS DISTINCT FROM t270.a_dv) THEN CASE WHEN CAST(1.0E0 + t270.a_f12 * t270.__v3 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f12 * t270.__v3) END - t270.a_g12 ELSE 0.0E0 END + CASE WHEN t270.lockout = 0 AND (t270.e IS DISTINCT FROM t270.z_dn) THEN CASE WHEN CAST(1.0E0 + t270.z_f12 * t270.__v4 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.z_f12 * t270.__v4) END - t270.z_g12 ELSE 0.0E0 END END AS g12, CASE WHEN t270.n = 1 THEN CASE WHEN CAST(1.0E0 + t270.a_f13 * t270.__v2 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f13 * t270.__v2) END ELSE t270.z_t13 - t270.a_t13 + t270.a_g13 + CASE WHEN (t270.s IS DISTINCT FROM t270.a_dv) THEN CASE WHEN CAST(1.0E0 + t270.a_f13 * t270.__v3 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f13 * t270.__v3) END - t270.a_g13 ELSE 0.0E0 END + CASE WHEN t270.lockout = 0 AND (t270.e IS DISTINCT FROM t270.z_dn) THEN CASE WHEN CAST(1.0E0 + t270.z_f13 * t270.__v4 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.z_f13 * t270.__v4) END - t270.z_g13 ELSE 0.0E0 END END AS g13, CASE WHEN t270.n = 1 THEN CASE WHEN CAST(1.0E0 + t270.a_f14 * t270.__v2 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f14 * t270.__v2) END ELSE t270.z_t14 - t270.a_t14 + t270.a_g14 + CASE WHEN (t270.s IS DISTINCT FROM t270.a_dv) THEN CASE WHEN CAST(1.0E0 + t270.a_f14 * t270.__v3 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.a_f14 * t270.__v3) END - t270.a_g14 ELSE 0.0E0 END + CASE WHEN t270.lockout = 0 AND (t270.e IS DISTINCT FROM t270.z_dn) THEN CASE WHEN CAST(1.0E0 + t270.z_f14 * t270.__v4 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t270.z_f14 * t270.__v4) END - t270.z_g14 ELSE 0.0E0 END END AS g14
        FROM (
          SELECT t176.trade AS trade, t176.sb AS sb, t176.s AS s, t176.e AS e, t176.nq AS nq, t176.rate AS rate, t176.pkey AS pkey, t176.n AS n, t203.a_f0 AS a_f0, t205.z_t0 AS z_t0, t203.a_t0 AS a_t0, t203.a_g0 AS a_g0, t203.a_dv AS a_dv, t176.lockout AS lockout, t205.z_dn AS z_dn, t205.z_f0 AS z_f0, t205.z_g0 AS z_g0, t203.a_f1 AS a_f1, t205.z_t1 AS z_t1, t203.a_t1 AS a_t1, t203.a_g1 AS a_g1, t205.z_f1 AS z_f1, t205.z_g1 AS z_g1, t203.a_f2 AS a_f2, t205.z_t2 AS z_t2, t203.a_t2 AS a_t2, t203.a_g2 AS a_g2, t205.z_f2 AS z_f2, t205.z_g2 AS z_g2, t203.a_f3 AS a_f3, t205.z_t3 AS z_t3, t203.a_t3 AS a_t3, t203.a_g3 AS a_g3, t205.z_f3 AS z_f3, t205.z_g3 AS z_g3, t203.a_f4 AS a_f4, t205.z_t4 AS z_t4, t203.a_t4 AS a_t4, t203.a_g4 AS a_g4, t205.z_f4 AS z_f4, t205.z_g4 AS z_g4, t203.a_f5 AS a_f5, t205.z_t5 AS z_t5, t203.a_t5 AS a_t5, t203.a_g5 AS a_g5, t205.z_f5 AS z_f5, t205.z_g5 AS z_g5, t203.a_f6 AS a_f6, t205.z_t6 AS z_t6, t203.a_t6 AS a_t6, t203.a_g6 AS a_g6, t205.z_f6 AS z_f6, t205.z_g6 AS z_g6, t203.a_f7 AS a_f7, t205.z_t7 AS z_t7, t203.a_t7 AS a_t7, t203.a_g7 AS a_g7, t205.z_f7 AS z_f7, t205.z_g7 AS z_g7, t203.a_f8 AS a_f8, t205.z_t8 AS z_t8, t203.a_t8 AS a_t8, t203.a_g8 AS a_g8, t205.z_f8 AS z_f8, t205.z_g8 AS z_g8, t203.a_f9 AS a_f9, t205.z_t9 AS z_t9, t203.a_t9 AS a_t9, t203.a_g9 AS a_g9, t205.z_f9 AS z_f9, t205.z_g9 AS z_g9, t203.a_f10 AS a_f10, t205.z_t10 AS z_t10, t203.a_t10 AS a_t10, t203.a_g10 AS a_g10, t205.z_f10 AS z_f10, t205.z_g10 AS z_g10, t203.a_f11 AS a_f11, t205.z_t11 AS z_t11, t203.a_t11 AS a_t11, t203.a_g11 AS a_g11, t205.z_f11 AS z_f11, t205.z_g11 AS z_g11, t203.a_f12 AS a_f12, t205.z_t12 AS z_t12, t203.a_t12 AS a_t12, t203.a_g12 AS a_g12, t205.z_f12 AS z_f12, t205.z_g12 AS z_g12, t203.a_f13 AS a_f13, t205.z_t13 AS z_t13, t203.a_t13 AS a_t13, t203.a_g13 AS a_g13, t205.z_f13 AS z_f13, t205.z_g13 AS z_g13, t203.a_f14 AS a_f14, t205.z_t14 AS z_t14, t203.a_t14 AS a_t14, t203.a_g14 AS a_g14, t205.z_f14 AS z_f14, t205.z_g14 AS z_g14, CASE WHEN t176.n = 1 THEN (CAST(CAST(date_diff('day', t176.s, t176.e) AS DOUBLE) AS DOUBLE) / 360.0E0) END AS __v2, CASE WHEN t176.n = 1 THEN NULL WHEN (t176.s IS DISTINCT FROM t203.a_dv) THEN (CAST(CAST(date_diff('day', t176.s, t203.a_dn) AS DOUBLE) AS DOUBLE) / 360.0E0) END AS __v3, CASE WHEN t176.n = 1 THEN NULL WHEN t176.lockout = 0 AND (t176.e IS DISTINCT FROM t205.z_dn) THEN (CAST(CAST(date_diff('day', t205.z_dv, t176.e) AS DOUBLE) AS DOUBLE) / 360.0E0) END AS __v4
          FROM (
            SELECT *
            FROM __let11 AS t175
            WHERE t175.lookback > 0
          ) AS t176
          JOIN (
            SELECT t202.nkey AS a_k, t202.dv AS a_dv, t202.dn AS a_dn, t202.f0 AS a_f0, t202.g0 AS a_g0, t202.t0 AS a_t0, t202.f1 AS a_f1, t202.g1 AS a_g1, t202.t1 AS a_t1, t202.f2 AS a_f2, t202.g2 AS a_g2, t202.t2 AS a_t2, t202.f3 AS a_f3, t202.g3 AS a_g3, t202.t3 AS a_t3, t202.f4 AS a_f4, t202.g4 AS a_g4, t202.t4 AS a_t4, t202.f5 AS a_f5, t202.g5 AS a_g5, t202.t5 AS a_t5, t202.f6 AS a_f6, t202.g6 AS a_g6, t202.t6 AS a_t6, t202.f7 AS a_f7, t202.g7 AS a_g7, t202.t7 AS a_t7, t202.f8 AS a_f8, t202.g8 AS a_g8, t202.t8 AS a_t8, t202.f9 AS a_f9, t202.g9 AS a_g9, t202.t9 AS a_t9, t202.f10 AS a_f10, t202.g10 AS a_g10, t202.t10 AS a_t10, t202.f11 AS a_f11, t202.g11 AS a_g11, t202.t11 AS a_t11, t202.f12 AS a_f12, t202.g12 AS a_g12, t202.t12 AS a_t12, t202.f13 AS a_f13, t202.g13 AS a_g13, t202.t13 AS a_t13, t202.f14 AS a_f14, t202.g14 AS a_g14, t202.t14 AS a_t14
            FROM __let12 AS t202
          ) AS t203 ON t203.a_k = t176.night * 100 + t176.sb
          JOIN (
            SELECT t204.nkey AS z_k, t204.dv AS z_dv, t204.dn AS z_dn, t204.f0 AS z_f0, t204.g0 AS z_g0, t204.t0 AS z_t0, t204.f1 AS z_f1, t204.g1 AS z_g1, t204.t1 AS z_t1, t204.f2 AS z_f2, t204.g2 AS z_g2, t204.t2 AS z_t2, t204.f3 AS z_f3, t204.g3 AS z_g3, t204.t3 AS z_t3, t204.f4 AS z_f4, t204.g4 AS z_g4, t204.t4 AS z_t4, t204.f5 AS z_f5, t204.g5 AS z_g5, t204.t5 AS z_t5, t204.f6 AS z_f6, t204.g6 AS z_g6, t204.t6 AS z_t6, t204.f7 AS z_f7, t204.g7 AS z_g7, t204.t7 AS z_t7, t204.f8 AS z_f8, t204.g8 AS z_g8, t204.t8 AS z_t8, t204.f9 AS z_f9, t204.g9 AS z_g9, t204.t9 AS z_t9, t204.f10 AS z_f10, t204.g10 AS z_g10, t204.t10 AS z_t10, t204.f11 AS z_f11, t204.g11 AS z_g11, t204.t11 AS z_t11, t204.f12 AS z_f12, t204.g12 AS z_g12, t204.t12 AS z_t12, t204.f13 AS z_f13, t204.g13 AS z_g13, t204.t13 AS z_t13, t204.f14 AS z_f14, t204.g14 AS z_g14, t204.t14 AS z_t14
            FROM __let12 AS t204
          ) AS t205 ON t205.z_k = (t176.night + (t176.n - 1 - t176.lockout)) * 100 + t176.sb
        ) AS t270
      ) AS t206
      LEFT OUTER JOIN (
        SELECT t271.trade AS lt, t271.s AS ls, t271.sb AS lb, SUM(CASE WHEN CAST(1.0E0 + t271.z_f0 * t271.__v5 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t271.z_f0 * t271.__v5) END) AS l0, SUM(CASE WHEN CAST(1.0E0 + t271.z_f1 * t271.__v5 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t271.z_f1 * t271.__v5) END) AS l1, SUM(CASE WHEN CAST(1.0E0 + t271.z_f2 * t271.__v5 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t271.z_f2 * t271.__v5) END) AS l2, SUM(CASE WHEN CAST(1.0E0 + t271.z_f3 * t271.__v5 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t271.z_f3 * t271.__v5) END) AS l3, SUM(CASE WHEN CAST(1.0E0 + t271.z_f4 * t271.__v5 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t271.z_f4 * t271.__v5) END) AS l4, SUM(CASE WHEN CAST(1.0E0 + t271.z_f5 * t271.__v5 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t271.z_f5 * t271.__v5) END) AS l5, SUM(CASE WHEN CAST(1.0E0 + t271.z_f6 * t271.__v5 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t271.z_f6 * t271.__v5) END) AS l6, SUM(CASE WHEN CAST(1.0E0 + t271.z_f7 * t271.__v5 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t271.z_f7 * t271.__v5) END) AS l7, SUM(CASE WHEN CAST(1.0E0 + t271.z_f8 * t271.__v5 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t271.z_f8 * t271.__v5) END) AS l8, SUM(CASE WHEN CAST(1.0E0 + t271.z_f9 * t271.__v5 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t271.z_f9 * t271.__v5) END) AS l9, SUM(CASE WHEN CAST(1.0E0 + t271.z_f10 * t271.__v5 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t271.z_f10 * t271.__v5) END) AS l10, SUM(CASE WHEN CAST(1.0E0 + t271.z_f11 * t271.__v5 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t271.z_f11 * t271.__v5) END) AS l11, SUM(CASE WHEN CAST(1.0E0 + t271.z_f12 * t271.__v5 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t271.z_f12 * t271.__v5) END) AS l12, SUM(CASE WHEN CAST(1.0E0 + t271.z_f13 * t271.__v5 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t271.z_f13 * t271.__v5) END) AS l13, SUM(CASE WHEN CAST(1.0E0 + t271.z_f14 * t271.__v5 AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t271.z_f14 * t271.__v5) END) AS l14
        FROM (
          SELECT t211.trade AS trade, t211.s AS s, t211.sb AS sb, t215.z_f0 AS z_f0, t215.z_f1 AS z_f1, t215.z_f2 AS z_f2, t215.z_f3 AS z_f3, t215.z_f4 AS z_f4, t215.z_f5 AS z_f5, t215.z_f6 AS z_f6, t215.z_f7 AS z_f7, t215.z_f8 AS z_f8, t215.z_f9 AS z_f9, t215.z_f10 AS z_f10, t215.z_f11 AS z_f11, t215.z_f12 AS z_f12, t215.z_f13 AS z_f13, t215.z_f14 AS z_f14, (CAST(CAST(date_diff('day', t213.d_dv, CASE WHEN t211.i = t211.n - 1 THEN t211.e ELSE t213.d_dn END) AS DOUBLE) AS DOUBLE) / 360.0E0) AS __v5
          FROM (
            SELECT *, t210.x AS i
            FROM (
              SELECT *
              FROM __let11 AS t207
              WHERE t207.lockout > 0
            ) AS t208
            CROSS JOIN LATERAL (
              SELECT UNNEST(range(CAST(floor(CAST(t208.n - t208.lockout AS DOUBLE)) AS BIGINT), CAST(floor(CAST(t208.n AS DOUBLE)) AS BIGINT))) AS x
            ) AS t210
          ) AS t211
          JOIN (
            SELECT t212.nkey AS d_k, t212.dv AS d_dv, t212.dn AS d_dn
            FROM __let12 AS t212
          ) AS t213 ON t213.d_k = (t211.night + t211.i) * 100 + t211.sb
          JOIN (
            SELECT t214.nkey AS z_k, t214.f0 AS z_f0, t214.f1 AS z_f1, t214.f2 AS z_f2, t214.f3 AS z_f3, t214.f4 AS z_f4, t214.f5 AS z_f5, t214.f6 AS z_f6, t214.f7 AS z_f7, t214.f8 AS z_f8, t214.f9 AS z_f9, t214.f10 AS z_f10, t214.f11 AS z_f11, t214.f12 AS z_f12, t214.f13 AS z_f13, t214.f14 AS z_f14
            FROM __let12 AS t214
          ) AS t215 ON t215.z_k = (t211.night + (t211.n - 1 - t211.lockout)) * 100 + t211.sb
        ) AS t271
        GROUP BY t271.trade, t271.s, t271.sb
      ) AS t217 ON t206.trade = t217.lt AND t206.s = t217.ls AND t206.sb = t217.lb
      JOIN (
        SELECT t218.pkey AS pk, t218.psb AS psb, t218.pd0 AS pd0, t218.pd1 AS pd1, t218.pd2 AS pd2, t218.pd3 AS pd3, t218.pd4 AS pd4, t218.pd5 AS pd5, t218.pd6 AS pd6, t218.pd7 AS pd7, t218.pd8 AS pd8, t218.pd9 AS pd9, t218.pd10 AS pd10, t218.pd11 AS pd11, t218.pd12 AS pd12, t218.pd13 AS pd13, t218.pd14 AS pd14
        FROM __let9 AS t218
      ) AS t219 ON t206.pkey = t219.pk AND t206.sb = t219.psb
    ) AS t220
    UNION ALL
    SELECT t239."trade" AS trade, t239.sb AS sb, CASE WHEN CASE WHEN t239.qm0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv0 AS DOUBLE) / CAST(t239.qm0 AS DOUBLE)) END = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239."notional" * CAST(t239."dir" AS DOUBLE) * (CASE WHEN t239.tt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t239.qm0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv0 AS DOUBLE) / CAST(t239.qm0 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t239.tt AS DOUBLE)) END - t239."k") * t239.tt AS DOUBLE) / CAST(CASE WHEN t239.qm0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv0 AS DOUBLE) / CAST(t239.qm0 AS DOUBLE)) END AS DOUBLE)) END * t239.qd0 AS v0, CASE WHEN CASE WHEN t239.qm1 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv1 AS DOUBLE) / CAST(t239.qm1 AS DOUBLE)) END = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239."notional" * CAST(t239."dir" AS DOUBLE) * (CASE WHEN t239.tt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t239.qm1 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv1 AS DOUBLE) / CAST(t239.qm1 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t239.tt AS DOUBLE)) END - t239."k") * t239.tt AS DOUBLE) / CAST(CASE WHEN t239.qm1 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv1 AS DOUBLE) / CAST(t239.qm1 AS DOUBLE)) END AS DOUBLE)) END * t239.qd1 AS v1, CASE WHEN CASE WHEN t239.qm2 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv2 AS DOUBLE) / CAST(t239.qm2 AS DOUBLE)) END = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239."notional" * CAST(t239."dir" AS DOUBLE) * (CASE WHEN t239.tt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t239.qm2 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv2 AS DOUBLE) / CAST(t239.qm2 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t239.tt AS DOUBLE)) END - t239."k") * t239.tt AS DOUBLE) / CAST(CASE WHEN t239.qm2 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv2 AS DOUBLE) / CAST(t239.qm2 AS DOUBLE)) END AS DOUBLE)) END * t239.qd2 AS v2, CASE WHEN CASE WHEN t239.qm3 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv3 AS DOUBLE) / CAST(t239.qm3 AS DOUBLE)) END = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239."notional" * CAST(t239."dir" AS DOUBLE) * (CASE WHEN t239.tt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t239.qm3 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv3 AS DOUBLE) / CAST(t239.qm3 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t239.tt AS DOUBLE)) END - t239."k") * t239.tt AS DOUBLE) / CAST(CASE WHEN t239.qm3 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv3 AS DOUBLE) / CAST(t239.qm3 AS DOUBLE)) END AS DOUBLE)) END * t239.qd3 AS v3, CASE WHEN CASE WHEN t239.qm4 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv4 AS DOUBLE) / CAST(t239.qm4 AS DOUBLE)) END = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239."notional" * CAST(t239."dir" AS DOUBLE) * (CASE WHEN t239.tt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t239.qm4 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv4 AS DOUBLE) / CAST(t239.qm4 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t239.tt AS DOUBLE)) END - t239."k") * t239.tt AS DOUBLE) / CAST(CASE WHEN t239.qm4 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv4 AS DOUBLE) / CAST(t239.qm4 AS DOUBLE)) END AS DOUBLE)) END * t239.qd4 AS v4, CASE WHEN CASE WHEN t239.qm5 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv5 AS DOUBLE) / CAST(t239.qm5 AS DOUBLE)) END = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239."notional" * CAST(t239."dir" AS DOUBLE) * (CASE WHEN t239.tt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t239.qm5 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv5 AS DOUBLE) / CAST(t239.qm5 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t239.tt AS DOUBLE)) END - t239."k") * t239.tt AS DOUBLE) / CAST(CASE WHEN t239.qm5 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv5 AS DOUBLE) / CAST(t239.qm5 AS DOUBLE)) END AS DOUBLE)) END * t239.qd5 AS v5, CASE WHEN CASE WHEN t239.qm6 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv6 AS DOUBLE) / CAST(t239.qm6 AS DOUBLE)) END = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239."notional" * CAST(t239."dir" AS DOUBLE) * (CASE WHEN t239.tt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t239.qm6 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv6 AS DOUBLE) / CAST(t239.qm6 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t239.tt AS DOUBLE)) END - t239."k") * t239.tt AS DOUBLE) / CAST(CASE WHEN t239.qm6 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv6 AS DOUBLE) / CAST(t239.qm6 AS DOUBLE)) END AS DOUBLE)) END * t239.qd6 AS v6, CASE WHEN CASE WHEN t239.qm7 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv7 AS DOUBLE) / CAST(t239.qm7 AS DOUBLE)) END = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239."notional" * CAST(t239."dir" AS DOUBLE) * (CASE WHEN t239.tt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t239.qm7 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv7 AS DOUBLE) / CAST(t239.qm7 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t239.tt AS DOUBLE)) END - t239."k") * t239.tt AS DOUBLE) / CAST(CASE WHEN t239.qm7 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv7 AS DOUBLE) / CAST(t239.qm7 AS DOUBLE)) END AS DOUBLE)) END * t239.qd7 AS v7, CASE WHEN CASE WHEN t239.qm8 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv8 AS DOUBLE) / CAST(t239.qm8 AS DOUBLE)) END = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239."notional" * CAST(t239."dir" AS DOUBLE) * (CASE WHEN t239.tt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t239.qm8 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv8 AS DOUBLE) / CAST(t239.qm8 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t239.tt AS DOUBLE)) END - t239."k") * t239.tt AS DOUBLE) / CAST(CASE WHEN t239.qm8 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv8 AS DOUBLE) / CAST(t239.qm8 AS DOUBLE)) END AS DOUBLE)) END * t239.qd8 AS v8, CASE WHEN CASE WHEN t239.qm9 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv9 AS DOUBLE) / CAST(t239.qm9 AS DOUBLE)) END = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239."notional" * CAST(t239."dir" AS DOUBLE) * (CASE WHEN t239.tt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t239.qm9 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv9 AS DOUBLE) / CAST(t239.qm9 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t239.tt AS DOUBLE)) END - t239."k") * t239.tt AS DOUBLE) / CAST(CASE WHEN t239.qm9 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv9 AS DOUBLE) / CAST(t239.qm9 AS DOUBLE)) END AS DOUBLE)) END * t239.qd9 AS v9, CASE WHEN CASE WHEN t239.qm10 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv10 AS DOUBLE) / CAST(t239.qm10 AS DOUBLE)) END = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239."notional" * CAST(t239."dir" AS DOUBLE) * (CASE WHEN t239.tt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t239.qm10 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv10 AS DOUBLE) / CAST(t239.qm10 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t239.tt AS DOUBLE)) END - t239."k") * t239.tt AS DOUBLE) / CAST(CASE WHEN t239.qm10 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv10 AS DOUBLE) / CAST(t239.qm10 AS DOUBLE)) END AS DOUBLE)) END * t239.qd10 AS v10, CASE WHEN CASE WHEN t239.qm11 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv11 AS DOUBLE) / CAST(t239.qm11 AS DOUBLE)) END = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239."notional" * CAST(t239."dir" AS DOUBLE) * (CASE WHEN t239.tt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t239.qm11 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv11 AS DOUBLE) / CAST(t239.qm11 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t239.tt AS DOUBLE)) END - t239."k") * t239.tt AS DOUBLE) / CAST(CASE WHEN t239.qm11 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv11 AS DOUBLE) / CAST(t239.qm11 AS DOUBLE)) END AS DOUBLE)) END * t239.qd11 AS v11, CASE WHEN CASE WHEN t239.qm12 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv12 AS DOUBLE) / CAST(t239.qm12 AS DOUBLE)) END = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239."notional" * CAST(t239."dir" AS DOUBLE) * (CASE WHEN t239.tt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t239.qm12 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv12 AS DOUBLE) / CAST(t239.qm12 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t239.tt AS DOUBLE)) END - t239."k") * t239.tt AS DOUBLE) / CAST(CASE WHEN t239.qm12 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv12 AS DOUBLE) / CAST(t239.qm12 AS DOUBLE)) END AS DOUBLE)) END * t239.qd12 AS v12, CASE WHEN CASE WHEN t239.qm13 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv13 AS DOUBLE) / CAST(t239.qm13 AS DOUBLE)) END = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239."notional" * CAST(t239."dir" AS DOUBLE) * (CASE WHEN t239.tt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t239.qm13 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv13 AS DOUBLE) / CAST(t239.qm13 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t239.tt AS DOUBLE)) END - t239."k") * t239.tt AS DOUBLE) / CAST(CASE WHEN t239.qm13 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv13 AS DOUBLE) / CAST(t239.qm13 AS DOUBLE)) END AS DOUBLE)) END * t239.qd13 AS v13, CASE WHEN CASE WHEN t239.qm14 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv14 AS DOUBLE) / CAST(t239.qm14 AS DOUBLE)) END = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239."notional" * CAST(t239."dir" AS DOUBLE) * (CASE WHEN t239.tt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t239.qm14 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv14 AS DOUBLE) / CAST(t239.qm14 AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t239.tt AS DOUBLE)) END - t239."k") * t239.tt AS DOUBLE) / CAST(CASE WHEN t239.qm14 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t239.qv14 AS DOUBLE) / CAST(t239.qm14 AS DOUBLE)) END AS DOUBLE)) END * t239.qd14 AS v14
    FROM (
      SELECT *, (CAST(CAST(date_diff('day', t236."fv", t236.m_a) AS DOUBLE) AS DOUBLE) / 360.0E0) AS tt
      FROM (
        SELECT *, (t233.dcid * 100000 + date_diff('day', DATE '2026-12-21', t233."fv")) * 100 + t233.sb AS qd_key
        FROM (
          SELECT *, (t230.pcid * 100000 + date_diff('day', DATE '2026-12-21', t230.m_a)) * 100 + t230.sb AS qm_key
          FROM (
            SELECT *, (t223.pcid * 100000 + date_diff('day', DATE '2026-12-21', t223."fv")) * 100 + t229.sb AS qv_key
            FROM (
              SELECT *, 1 AS dcid, (t222.ici * 100000 + date_diff('day', DATE '2026-12-01', t221."fm")) * 10 + t222.ibi AS m_key
              FROM fras AS t221
              JOIN __let10 AS t222 ON t221."fidx" = t222.ix
            ) AS t223
            JOIN (
              SELECT t227.ckey AS m_k, t227.a AS m_a
              FROM (
                SELECT t224.akey * 10 + 0 AS ckey, t224.fol AS a
                FROM __let2 AS t224
                UNION ALL
                SELECT t225.akey * 10 + 1 AS ckey, t225.pre AS a
                FROM __let2 AS t225
                UNION ALL
                SELECT t226.akey * 10 + 2 AS ckey, t226.mf AS a
                FROM __let2 AS t226
              ) AS t227
            ) AS t228 ON t223.m_key = t228.m_k
            JOIN __let6 AS t229 ON TRUE
          ) AS t230
          JOIN (
            SELECT t231.gkey AS qv_k, t231.d0 AS qv0, t231.d1 AS qv1, t231.d2 AS qv2, t231.d3 AS qv3, t231.d4 AS qv4, t231.d5 AS qv5, t231.d6 AS qv6, t231.d7 AS qv7, t231.d8 AS qv8, t231.d9 AS qv9, t231.d10 AS qv10, t231.d11 AS qv11, t231.d12 AS qv12, t231.d13 AS qv13, t231.d14 AS qv14
            FROM __let8 AS t231
          ) AS t232 ON t230.qv_key = t232.qv_k
        ) AS t233
        JOIN (
          SELECT t234.gkey AS qm_k, t234.d0 AS qm0, t234.d1 AS qm1, t234.d2 AS qm2, t234.d3 AS qm3, t234.d4 AS qm4, t234.d5 AS qm5, t234.d6 AS qm6, t234.d7 AS qm7, t234.d8 AS qm8, t234.d9 AS qm9, t234.d10 AS qm10, t234.d11 AS qm11, t234.d12 AS qm12, t234.d13 AS qm13, t234.d14 AS qm14
          FROM __let8 AS t234
        ) AS t235 ON t233.qm_key = t235.qm_k
      ) AS t236
      JOIN (
        SELECT t237.gkey AS qd_k, t237.d0 AS qd0, t237.d1 AS qd1, t237.d2 AS qd2, t237.d3 AS qd3, t237.d4 AS qd4, t237.d5 AS qd5, t237.d6 AS qd6, t237.d7 AS qd7, t237.d8 AS qd8, t237.d9 AS qd9, t237.d10 AS qd10, t237.d11 AS qd11, t237.d12 AS qd12, t237.d13 AS qd13, t237.d14 AS qd14
        FROM __let8 AS t237
      ) AS t238 ON t236.qd_key = t238.qd_k
    ) AS t239
    UNION ALL
    SELECT t272.trade AS trade, t272.sb AS sb, t272.notional * (t272.__v6 * t272.qe0) - t272.notional * t272.qs0 AS v0, t272.notional * (t272.__v6 * t272.qe1) - t272.notional * t272.qs1 AS v1, t272.notional * (t272.__v6 * t272.qe2) - t272.notional * t272.qs2 AS v2, t272.notional * (t272.__v6 * t272.qe3) - t272.notional * t272.qs3 AS v3, t272.notional * (t272.__v6 * t272.qe4) - t272.notional * t272.qs4 AS v4, t272.notional * (t272.__v6 * t272.qe5) - t272.notional * t272.qs5 AS v5, t272.notional * (t272.__v6 * t272.qe6) - t272.notional * t272.qs6 AS v6, t272.notional * (t272.__v6 * t272.qe7) - t272.notional * t272.qs7 AS v7, t272.notional * (t272.__v6 * t272.qe8) - t272.notional * t272.qs8 AS v8, t272.notional * (t272.__v6 * t272.qe9) - t272.notional * t272.qs9 AS v9, t272.notional * (t272.__v6 * t272.qe10) - t272.notional * t272.qs10 AS v10, t272.notional * (t272.__v6 * t272.qe11) - t272.notional * t272.qs11 AS v11, t272.notional * (t272.__v6 * t272.qe12) - t272.notional * t272.qs12 AS v12, t272.notional * (t272.__v6 * t272.qe13) - t272.notional * t272.qs13 AS v13, t272.notional * (t272.__v6 * t272.qe14) - t272.notional * t272.qs14 AS v14
    FROM (
      SELECT t246."trade" AS trade, t246.sb AS sb, t246."notional" AS notional, t248.qe0 AS qe0, t246.qs0 AS qs0, t248.qe1 AS qe1, t246.qs1 AS qs1, t248.qe2 AS qe2, t246.qs2 AS qs2, t248.qe3 AS qe3, t246.qs3 AS qs3, t248.qe4 AS qe4, t246.qs4 AS qs4, t248.qe5 AS qe5, t246.qs5 AS qs5, t248.qe6 AS qe6, t246.qs6 AS qs6, t248.qe7 AS qe7, t246.qs7 AS qs7, t248.qe8 AS qe8, t246.qs8 AS qs8, t248.qe9 AS qe9, t246.qs9 AS qs9, t248.qe10 AS qe10, t246.qs10 AS qs10, t248.qe11 AS qe11, t246.qs11 AS qs11, t248.qe12 AS qe12, t246.qs12 AS qs12, t248.qe13 AS qe13, t246.qs13 AS qs13, t248.qe14 AS qe14, t246.qs14 AS qs14, 1.0E0 + t246."k" * (CAST(CAST(date_diff('day', t246."ds", t246."de") AS DOUBLE) AS DOUBLE) / 360.0E0) AS __v6
      FROM (
        SELECT *, (t243.dcid * 100000 + date_diff('day', DATE '2026-12-21', t243."de")) * 100 + t243.sb AS qe_key
        FROM (
          SELECT *, (t241.dcid * 100000 + date_diff('day', DATE '2026-12-21', t241."ds")) * 100 + t242.sb AS qs_key
          FROM (
            SELECT t240.*, CASE WHEN t240."ccy" = 'EUR' THEN 1 ELSE 3 END AS dcid
            FROM deposits AS t240
          ) AS t241
          JOIN __let6 AS t242 ON TRUE
        ) AS t243
        JOIN (
          SELECT t244.gkey AS qs_k, t244.d0 AS qs0, t244.d1 AS qs1, t244.d2 AS qs2, t244.d3 AS qs3, t244.d4 AS qs4, t244.d5 AS qs5, t244.d6 AS qs6, t244.d7 AS qs7, t244.d8 AS qs8, t244.d9 AS qs9, t244.d10 AS qs10, t244.d11 AS qs11, t244.d12 AS qs12, t244.d13 AS qs13, t244.d14 AS qs14
          FROM __let8 AS t244
        ) AS t245 ON t243.qs_key = t245.qs_k
      ) AS t246
      JOIN (
        SELECT t247.gkey AS qe_k, t247.d0 AS qe0, t247.d1 AS qe1, t247.d2 AS qe2, t247.d3 AS qe3, t247.d4 AS qe4, t247.d5 AS qe5, t247.d6 AS qe6, t247.d7 AS qe7, t247.d8 AS qe8, t247.d9 AS qe9, t247.d10 AS qe10, t247.d11 AS qe11, t247.d12 AS qe12, t247.d13 AS qe13, t247.d14 AS qe14
        FROM __let8 AS t247
      ) AS t248 ON t246.qe_key = t248.qe_k
    ) AS t272
  ) AS t249
  GROUP BY t249.trade, t249.sb)
SELECT t265.sid AS sid, t265.trade AS trade, t265.npv AS npv
FROM (
  SELECT t250.sb * 15 + 0 AS sid, t250.trade AS trade, t250.v0 AS npv
  FROM __let13 AS t250
  UNION ALL
  SELECT t251.sb * 15 + 1 AS sid, t251.trade AS trade, t251.v1 AS npv
  FROM __let13 AS t251
  UNION ALL
  SELECT t252.sb * 15 + 2 AS sid, t252.trade AS trade, t252.v2 AS npv
  FROM __let13 AS t252
  UNION ALL
  SELECT t253.sb * 15 + 3 AS sid, t253.trade AS trade, t253.v3 AS npv
  FROM __let13 AS t253
  UNION ALL
  SELECT t254.sb * 15 + 4 AS sid, t254.trade AS trade, t254.v4 AS npv
  FROM __let13 AS t254
  UNION ALL
  SELECT t255.sb * 15 + 5 AS sid, t255.trade AS trade, t255.v5 AS npv
  FROM __let13 AS t255
  UNION ALL
  SELECT t256.sb * 15 + 6 AS sid, t256.trade AS trade, t256.v6 AS npv
  FROM __let13 AS t256
  UNION ALL
  SELECT t257.sb * 15 + 7 AS sid, t257.trade AS trade, t257.v7 AS npv
  FROM __let13 AS t257
  UNION ALL
  SELECT t258.sb * 15 + 8 AS sid, t258.trade AS trade, t258.v8 AS npv
  FROM __let13 AS t258
  UNION ALL
  SELECT t259.sb * 15 + 9 AS sid, t259.trade AS trade, t259.v9 AS npv
  FROM __let13 AS t259
  UNION ALL
  SELECT t260.sb * 15 + 10 AS sid, t260.trade AS trade, t260.v10 AS npv
  FROM __let13 AS t260
  UNION ALL
  SELECT t261.sb * 15 + 11 AS sid, t261.trade AS trade, t261.v11 AS npv
  FROM __let13 AS t261
  UNION ALL
  SELECT t262.sb * 15 + 12 AS sid, t262.trade AS trade, t262.v12 AS npv
  FROM __let13 AS t262
  UNION ALL
  SELECT t263.sb * 15 + 13 AS sid, t263.trade AS trade, t263.v13 AS npv
  FROM __let13 AS t263
  UNION ALL
  SELECT t264.sb * 15 + 14 AS sid, t264.trade AS trade, t264.v14 AS npv
  FROM __let13 AS t264
) AS t265
JOIN (
  SELECT DISTINCT t266."sid" AS s2
  FROM scen AS t266
) AS t267 ON t265.sid = t267.s2
ORDER BY t265.sid NULLS LAST, t265.trade NULLS LAST