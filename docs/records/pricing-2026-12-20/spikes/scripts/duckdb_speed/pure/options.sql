WITH __let0 AS (SELECT *, (CAST(CAST(date_diff('day', DATE '2026-12-21', t14.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) AS t, t14.z * (CAST(CAST(date_diff('day', DATE '2026-12-21', t14.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) AS y, LAG((CAST(CAST(date_diff('day', DATE '2026-12-21', t14.kd) AS DOUBLE) AS DOUBLE) / 365.0E0)) OVER (PARTITION BY t14.curve ORDER BY (CAST(CAST(date_diff('day', DATE '2026-12-21', t14.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) NULLS LAST) AS t0, LAG(t14.z) OVER (PARTITION BY t14.curve ORDER BY (CAST(CAST(date_diff('day', DATE '2026-12-21', t14.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) NULLS LAST) AS z0, LAG(t14.z * (CAST(CAST(date_diff('day', DATE '2026-12-21', t14.kd) AS DOUBLE) AS DOUBLE) / 365.0E0)) OVER (PARTITION BY t14.curve ORDER BY (CAST(CAST(date_diff('day', DATE '2026-12-21', t14.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) NULLS LAST) AS y0, LEAD((CAST(CAST(date_diff('day', DATE '2026-12-21', t14.kd) AS DOUBLE) AS DOUBLE) / 365.0E0)) OVER (PARTITION BY t14.curve ORDER BY (CAST(CAST(date_diff('day', DATE '2026-12-21', t14.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) NULLS LAST) AS tn
  FROM (
    SELECT t12."curve" AS curve, t12."kd" AS kd, t12."z" AS z
    FROM knots AS t12
    UNION ALL
    SELECT t13."curve" AS curve, DATE '2026-12-21' AS kd, t13."z" AS z
    FROM knots AS t13
    WHERE t13."pillar" = '1W'
  ) AS t14
  JOIN (
    SELECT t15."curve" AS cc, t15."interp" AS interp, t15."extrap" AS extrap
    FROM curves AS t15
  ) AS t16 ON t14.curve = t16.cc), __let1 AS (SELECT t11.gkey AS gkey, exp(0.0E0 - CASE WHEN t19.kind = 'E' THEN t19.ya + t19.sl * (t11.t - t19.a) WHEN t19.interp = 'LINEAR_ZERO' THEN (t19.za + (t19.zb - t19.za) * CASE WHEN t19.b - t19.a = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t11.t - t19.a AS DOUBLE) / CAST(t19.b - t19.a AS DOUBLE)) END) * t11.t ELSE t19.ya + (t19.yb - t19.ya) * CASE WHEN t19.b - t19.a = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t11.t - t19.a AS DOUBLE) / CAST(t19.b - t19.a AS DOUBLE)) END END) AS df
  FROM (
    SELECT t8."curve" AS gc, t8."cid" * 100000 + t10.k AS gkey, (CAST(CAST(t10.k AS DOUBLE) AS DOUBLE) / 365.0E0) AS t
    FROM curves AS t8
    CROSS JOIN LATERAL (
      SELECT UNNEST(range(0, 8600)) AS k
    ) AS t10
  ) AS t11
  JOIN (
    SELECT t17.curve AS sc, t17.interp AS interp, 'I' AS kind, t17.t0 AS a, t17.t AS b, t17.z0 AS za, t17.z AS zb, t17.y0 AS ya, t17.y AS yb, 0.0E0 AS sl
    FROM __let0 AS t17
    WHERE t17.t0 IS NOT NULL
    UNION ALL
    SELECT t18.curve AS sc, t18.interp AS interp, 'E' AS kind, t18.t AS a, 1000000.0E0 AS b, t18.z AS za, t18.z AS zb, t18.y AS ya, t18.y AS yb, CASE WHEN t18.extrap = 'FLAT_ZERO' THEN t18.z WHEN t18.interp = 'LINEAR_ZERO' THEN t18.z + t18.t * CASE WHEN t18.t - t18.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t18.z - t18.z0 AS DOUBLE) / CAST(t18.t - t18.t0 AS DOUBLE)) END WHEN t18.t - t18.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t18.y - t18.y0 AS DOUBLE) / CAST(t18.t - t18.t0 AS DOUBLE)) END AS sl
    FROM __let0 AS t18
    WHERE t18.tn IS NULL
  ) AS t19 ON t11.gc = t19.sc AND t11.t >= t19.a AND t11.t <= t19.b AND (t11.t > t19.a OR t19.a = 0.0E0)), __let2 AS (SELECT t37.ci, t37.k, t37.d, CASE WHEN date_part('isodow', t37.d) <= 5 AND t38."hd" IS NULL THEN 1 ELSE 0 END AS biz, date_part('year', t37.d) * 12 + date_part('month', t37.d) AS ym, t37.ci * 100000 + t37.k AS dk, t37.ci * 100000 + SUM(CASE WHEN date_part('isodow', t37.d) <= 5 AND t38."hd" IS NULL THEN 1 ELSE 0 END) OVER (PARTITION BY t37.ci ORDER BY t37.k NULLS LAST) AS bk
  FROM (
    SELECT t34."cal" AS cal, t34."ci" AS ci, t36.k AS k, CAST(DATE '2026-12-01' + to_days(t36.k) AS DATE) AS d
    FROM cals AS t34
    CROSS JOIN LATERAL (
      SELECT UNNEST(range(0, 9000)) AS k
    ) AS t36
  ) AS t37
  LEFT OUTER JOIN holiday AS t38 ON t37.cal = t38."hcal" AND t37.d = t38."hd"), __let3 AS (SELECT t42.bk AS bkey, t42.d AS bt
  FROM __let2 AS t42
  WHERE t42.biz = 1), __let4 AS (SELECT t49.dk AS akey, t49.biz AS biz, t49.bk AS bk, t49.fol AS fol, t49.pre AS pre, CASE WHEN date_part('month', t49.fol) = date_part('month', t49.d) THEN t49.fol ELSE t49.pre END AS mf, t49.eomb AS eomb, CASE WHEN t49.nf IS NULL THEN 0 WHEN date_part('month', t49.nf) = date_part('month', t49.d) THEN 0 ELSE 1 END AS beom, CAST(floor((CAST(CAST(t49.dk AS DOUBLE) AS DOUBLE) / 100000.0E0)) AS BIGINT) AS ci, t49.dk - CAST(floor((CAST(CAST(t49.dk AS DOUBLE) AS DOUBLE) / 100000.0E0)) AS BIGINT) * 100000 AS k
  FROM (
    SELECT *, LEAD(t44.fol) OVER (PARTITION BY t41.ci ORDER BY t41.k NULLS LAST) AS nf
    FROM (
      SELECT t40.*, MAX(t40.bk) OVER (PARTITION BY t40.ci, t40.ym) AS mbk
      FROM __let2 AS t40
    ) AS t41
    JOIN (
      SELECT t43.bkey AS fkey, t43.bt AS fol
      FROM __let3 AS t43
    ) AS t44 ON t44.fkey = t41.bk + 1 - t41.biz
    JOIN (
      SELECT t45.bkey AS pkey, t45.bt AS pre
      FROM __let3 AS t45
    ) AS t46 ON t46.pkey = t41.bk
    JOIN (
      SELECT t47.bkey AS ekey, t47.bt AS eomb
      FROM __let3 AS t47
    ) AS t48 ON t48.ekey = t41.mbk
  ) AS t49), __let5 AS (SELECT t61."trade" AS trade, t61."kind" AS kind, t61."notional" * CAST(t61."dir" AS DOUBLE) AS nd, t61."rate" AS rate, t61."dc" AS dc, t61."idx" AS idx, t61."lookback" AS lookback, t61."lockout" AS lockout, t61.pci AS pci, t61.bi AS bi, t61."paylag" AS paylag, t61.dcid AS dcid, ((t61.pci * 10 + t61.bi) * 10 + t61."paylag") * 10 + t61.dcid AS rule, t61."months" * 32 AS ms, (t61.ci * 10 + t61.bi) * 12800 + ((date_part('year', t61."end_d") * 12 + date_part('month', t61."end_d") - 24300) * 32 + CASE WHEN t61.ends OR t61."eom" = 1 AND t61.t_beom = 1 THEN 31 ELSE date_part('day', t61."end_d") END) AS mk, (t61.ci * 10 + t61.bi) * 12800 + ((date_part('year', t61."end_d") * 12 + date_part('month', t61."end_d") - 24300) * 32 + date_part('day', t61."end_d")) AS ek, (t61.ci * 10 + t61.bi) * 12800 + ((date_part('year', t61."start_d") * 12 + date_part('month', t61."start_d") - 24300) * 32 + date_part('day', t61."start_d")) AS sk, CASE WHEN t61.km = 0 THEN 1 ELSE t61.km + CASE WHEN (t66.r_a IS DISTINCT FROM t61.s_a) THEN 1 ELSE 0 END END AS np
  FROM (
    SELECT *, (t55.ci * 100000 + date_diff('day', DATE '2026-12-01', t55.rm)) * 10 + t55.bi AS r_key
    FROM (
      SELECT *, (t33.ci * 100000 + date_diff('day', DATE '2026-12-01', t33."end_d")) * 10 + t33.bi AS t_key
      FROM (
        SELECT t32.*, t32.k0 - CASE WHEN CASE WHEN t32.ends THEN CAST(CAST(CAST(date_trunc('month', t32.r0) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) ELSE t32.r0 END < t32."start_d" THEN 1 ELSE 0 END AS km, CAST(t32."end_d" + to_months(0 - (t32.k0 - CASE WHEN CASE WHEN t32.ends THEN CAST(CAST(CAST(date_trunc('month', t32.r0) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) ELSE t32.r0 END < t32."start_d" THEN 1 ELSE 0 END) * t32."months") AS DATE) AS r1, CASE WHEN t32.ends THEN CAST(CAST(CAST(date_trunc('month', CAST(t32."end_d" + to_months(0 - (t32.k0 - CASE WHEN CASE WHEN t32.ends THEN CAST(CAST(CAST(date_trunc('month', t32.r0) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) ELSE t32.r0 END < t32."start_d" THEN 1 ELSE 0 END) * t32."months") AS DATE)) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) ELSE CAST(t32."end_d" + to_months(0 - (t32.k0 - CASE WHEN CASE WHEN t32.ends THEN CAST(CAST(CAST(date_trunc('month', t32.r0) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) ELSE t32.r0 END < t32."start_d" THEN 1 ELSE 0 END) * t32."months") AS DATE) END AS rm, (t32.ci * 100000 + date_diff('day', DATE '2026-12-01', t32."start_d")) * 10 + t32.bi AS s_key
        FROM (
          SELECT *, CASE WHEN t25."bdc" = 'F' THEN 0 WHEN t25."bdc" = 'P' THEN 1 ELSE 2 END AS bi, t25."eom" = 1 AND (date_part('month', CAST(t25."end_d" + to_days(1) AS DATE)) IS DISTINCT FROM date_part('month', t25."end_d")) AS ends, CAST(floor(CASE WHEN CAST(t25."months" AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST((date_part('year', t25."end_d") - date_part('year', t25."start_d")) * 12 + (date_part('month', t25."end_d") - date_part('month', t25."start_d")) AS DOUBLE) AS DOUBLE) / CAST(CAST(t25."months" AS DOUBLE) AS DOUBLE)) END) AS BIGINT) AS k0, CAST(t25."end_d" + to_months(0 - CAST(floor(CASE WHEN CAST(t25."months" AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST((date_part('year', t25."end_d") - date_part('year', t25."start_d")) * 12 + (date_part('month', t25."end_d") - date_part('month', t25."start_d")) AS DOUBLE) AS DOUBLE) / CAST(CAST(t25."months" AS DOUBLE) AS DOUBLE)) END) AS BIGINT) * t25."months") AS DATE) AS r0
          FROM legs AS t25
          JOIN (
            SELECT t26."cal" AS lc1, t26."ci" AS ci
            FROM cals AS t26
          ) AS t27 ON t25."cal" = t27.lc1
          JOIN (
            SELECT t28."cal" AS lc2, t28."ci" AS pci
            FROM cals AS t28
          ) AS t29 ON t25."paycal" = t29.lc2
          JOIN (
            SELECT t30."curve" AS dcn, t30."cid" AS dcid
            FROM curves AS t30
          ) AS t31 ON t31.dcn = CASE WHEN t25."ccy" = 'EUR' THEN 'EUR_D' ELSE 'USD_D' END
        ) AS t32
      ) AS t33
      JOIN (
        SELECT t53.ckey AS s_k, t53.a AS s_a
        FROM (
          SELECT t50.akey * 10 + 0 AS ckey, t50.fol AS a
          FROM __let4 AS t50
          UNION ALL
          SELECT t51.akey * 10 + 1 AS ckey, t51.pre AS a
          FROM __let4 AS t51
          UNION ALL
          SELECT t52.akey * 10 + 2 AS ckey, t52.mf AS a
          FROM __let4 AS t52
        ) AS t53
      ) AS t54 ON t33.s_key = t54.s_k
    ) AS t55
    JOIN (
      SELECT t59.ckey AS t_k, t59.beom AS t_beom
      FROM (
        SELECT t56.akey * 10 + 0 AS ckey, t56.beom AS beom
        FROM __let4 AS t56
        UNION ALL
        SELECT t57.akey * 10 + 1 AS ckey, t57.beom AS beom
        FROM __let4 AS t57
        UNION ALL
        SELECT t58.akey * 10 + 2 AS ckey, t58.beom AS beom
        FROM __let4 AS t58
      ) AS t59
    ) AS t60 ON t55.t_key = t60.t_k
  ) AS t61
  JOIN (
    SELECT t65.ckey AS r_k, t65.a AS r_a
    FROM (
      SELECT t62.akey * 10 + 0 AS ckey, t62.fol AS a
      FROM __let4 AS t62
      UNION ALL
      SELECT t63.akey * 10 + 1 AS ckey, t63.pre AS a
      FROM __let4 AS t63
      UNION ALL
      SELECT t64.akey * 10 + 2 AS ckey, t64.mf AS a
      FROM __let4 AS t64
    ) AS t65
  ) AS t66 ON t61.r_key = t66.r_k), __let6 AS (SELECT t71."idx" AS ix, t75.pcid * 10 + t73.ici AS xi, t71."tenor" AS tenor, t71."fixdays" AS fixdays, t73.ici AS ici, CASE WHEN t71."ibdc" = 'F' THEN 0 WHEN t71."ibdc" = 'P' THEN 1 ELSE 2 END AS ibi, t71."ieom" AS ieom, t75.pcid AS pcid
  FROM indices AS t71
  JOIN (
    SELECT t72."cal" AS ixc, t72."ci" AS ici
    FROM cals AS t72
  ) AS t73 ON t71."icl" = t73.ixc
  JOIN (
    SELECT t74."curve" AS ixp, t74."cid" AS pcid
    FROM curves AS t74
  ) AS t75 ON t71."pcurve" = t75.ixp), __let7 AS (SELECT (t84.ci * 10 + t84.bi) * 12800 + ((date_part('year', t84.d) * 12 + date_part('month', t84.d) - 24300) * 32 + t86.x) AS mkey, t84.a AS ma, date_diff('day', DATE '2026-12-01', t84.a) AS mk
  FROM (
    SELECT t83.ci AS ci, t83.bi AS bi, t83.a AS a, CAST(DATE '2026-12-01' + to_days(t83.k) AS DATE) AS d, date_part('day', CAST(DATE '2026-12-01' + to_days(t83.k) AS DATE)) AS dd, CASE WHEN date_part('month', CAST(CAST(DATE '2026-12-01' + to_days(t83.k) AS DATE) + to_days(1) AS DATE)) = date_part('month', CAST(DATE '2026-12-01' + to_days(t83.k) AS DATE)) THEN date_part('day', CAST(DATE '2026-12-01' + to_days(t83.k) AS DATE)) + 1 ELSE 32 END AS "to"
    FROM (
      SELECT t80.ci AS ci, 0 AS bi, t80.k AS k, t80.fol AS a
      FROM __let4 AS t80
      UNION ALL
      SELECT t81.ci AS ci, 1 AS bi, t81.k AS k, t81.pre AS a
      FROM __let4 AS t81
      UNION ALL
      SELECT t82.ci AS ci, 2 AS bi, t82.k AS k, t82.mf AS a
      FROM __let4 AS t82
    ) AS t83
  ) AS t84
  CROSS JOIN LATERAL (
    SELECT UNNEST(range(t84.dd, t84."to")) AS x
  ) AS t86), __let8 AS (SELECT t100.rule * 100000 + t100.k AS pkey, t102.pd AS pd
  FROM (
    SELECT *, t92.dcid * 100000 + date_diff('day', DATE '2026-12-21', CASE WHEN t92.paylag = 0 THEN t97.a ELSE t99.lagged END) AS pd_key
    FROM (
      SELECT DISTINCT t91.rule, t91.pci, t91.bi, t91.paylag, t91.dcid
      FROM __let5 AS t91
    ) AS t92
    JOIN (
      SELECT t96.ci AS aci, t96.bi AS abi, t96.k AS k, t96.a AS a, t96.bk AS bk
      FROM (
        SELECT t93.ci AS ci, 0 AS bi, t93.k AS k, t93.fol AS a, t93.bk AS bk
        FROM __let4 AS t93
        UNION ALL
        SELECT t94.ci AS ci, 1 AS bi, t94.k AS k, t94.pre AS a, t94.bk AS bk
        FROM __let4 AS t94
        UNION ALL
        SELECT t95.ci AS ci, 2 AS bi, t95.k AS k, t95.mf AS a, t95.bk AS bk
        FROM __let4 AS t95
      ) AS t96
    ) AS t97 ON t92.pci = t97.aci AND t92.bi = t97.abi
    JOIN (
      SELECT t98.bkey AS lagged_n, t98.bt AS lagged
      FROM __let3 AS t98
    ) AS t99 ON t99.lagged_n = t97.bk + t92.paylag
    WHERE CASE WHEN t92.paylag = 0 THEN t97.a ELSE t99.lagged END > DATE '2026-12-21'
  ) AS t100
  JOIN (
    SELECT t101.gkey AS pd_k, t101.df AS pd
    FROM __let1 AS t101
  ) AS t102 ON t100.pd_key = t102.pd_k), __let9 AS (SELECT t129.xi * 100000 + t129.k AS fkey, t129.fixd AS fixd, CASE WHEN (CAST(CAST(date_diff('day', t129.v, t129.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t131.qm = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t129.qv AS DOUBLE) / CAST(t131.qm AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t129.v, t129.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END AS fwd
  FROM (
    SELECT *, t126.pcid * 100000 + date_diff('day', DATE '2026-12-21', t126.mat) AS qm_key
    FROM (
      SELECT *, CASE WHEN t120.ieom = 1 AND t120.j_beom = 1 THEN t125.m_eomb ELSE t125.m_a END AS mat, t120.pcid * 100000 + date_diff('day', DATE '2026-12-21', t120.v) AS qv_key
      FROM (
        SELECT *, (t114.ici * 100000 + date_diff('day', DATE '2026-12-01', t114.v3)) * 10 + t114.ibi AS m_key
        FROM (
          SELECT *, CAST(t111.v + to_months(t106.tenor) AS DATE) AS v3, (t106.ici * 100000 + date_diff('day', DATE '2026-12-01', t111.v)) * 10 + 0 AS j_key
          FROM (
            SELECT *
            FROM __let6 AS t105
            WHERE t105.tenor > 0
          ) AS t106
          JOIN (
            SELECT t110.ci AS aci, t110.k AS k, t110.a AS v, t110.bk AS bk, t110.biz AS biz
            FROM (
              SELECT t107.ci AS ci, 0 AS bi, t107.k AS k, t107.fol AS a, t107.bk AS bk, t107.biz AS biz
              FROM __let4 AS t107
              UNION ALL
              SELECT t108.ci AS ci, 1 AS bi, t108.k AS k, t108.pre AS a, t108.bk AS bk, t108.biz AS biz
              FROM __let4 AS t108
              UNION ALL
              SELECT t109.ci AS ci, 2 AS bi, t109.k AS k, t109.mf AS a, t109.bk AS bk, t109.biz AS biz
              FROM __let4 AS t109
            ) AS t110
            WHERE t110.bi = 0
          ) AS t111 ON t106.ici = t111.aci
          JOIN (
            SELECT t112.bkey AS fixd_n, t112.bt AS fixd
            FROM __let3 AS t112
          ) AS t113 ON t113.fixd_n = t111.bk - t106.fixdays + 1 - t111.biz
        ) AS t114
        JOIN (
          SELECT t118.ckey AS j_k, t118.beom AS j_beom
          FROM (
            SELECT t115.akey * 10 + 0 AS ckey, t115.beom AS beom
            FROM __let4 AS t115
            UNION ALL
            SELECT t116.akey * 10 + 1 AS ckey, t116.beom AS beom
            FROM __let4 AS t116
            UNION ALL
            SELECT t117.akey * 10 + 2 AS ckey, t117.beom AS beom
            FROM __let4 AS t117
          ) AS t118
        ) AS t119 ON t114.j_key = t119.j_k
      ) AS t120
      JOIN (
        SELECT t124.ckey AS m_k, t124.a AS m_a, t124.eomb AS m_eomb
        FROM (
          SELECT t121.akey * 10 + 0 AS ckey, t121.fol AS a, t121.eomb AS eomb
          FROM __let4 AS t121
          UNION ALL
          SELECT t122.akey * 10 + 1 AS ckey, t122.pre AS a, t122.eomb AS eomb
          FROM __let4 AS t122
          UNION ALL
          SELECT t123.akey * 10 + 2 AS ckey, t123.mf AS a, t123.eomb AS eomb
          FROM __let4 AS t123
        ) AS t124
      ) AS t125 ON t120.m_key = t125.m_k
    ) AS t126
    JOIN (
      SELECT t127.gkey AS qv_k, t127.df AS qv
      FROM __let1 AS t127
    ) AS t128 ON t126.qv_key = t128.qv_k
  ) AS t129
  JOIN (
    SELECT t130.gkey AS qm_k, t130.df AS qm
    FROM __let1 AS t130
  ) AS t131 ON t129.qm_key = t131.qm_k)
SELECT t164.trade AS trade, SUM(CASE WHEN t164.model = 'LN' THEN t164.sc * t164.w * (t164.f * (0.5E0 * (1.0E0 + CASE WHEN CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) IS NULL THEN NULL WHEN CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) <> CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) OR CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) > 0.0E0 AND -CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) > 0.0E0 THEN CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) WHEN abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)) <= 0.84375E0 THEN CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) + CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) * (CAST((((-2.3763016656650163E-5 * least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + -0.005770270296489442E0) * least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + -0.02848174957559851E0) * least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + -0.3250421072470015E0) * least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + 0.12837916709551256E0 AS DOUBLE) / CAST(((((-3.960228278775368E-6 * least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + 1.3249473800432164E-4) * least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + 0.005081306281875766E0) * least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + 0.0650222499887673E0) * least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + 0.39791722395915535E0) * least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + 1.0E0 AS DOUBLE)) WHEN abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)) <= 4.0E0 THEN CASE WHEN CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) >= 0.0E0 THEN 1.0E0 ELSE -1.0E0 END * (1.0E0 - exp(-least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 700.0E0)) * (CAST((((((((2.1531153547440383E-8 * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 0.5641884969886701E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 8.883149794388377E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 66.11919063714163E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 298.6351381974001E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 881.952221241769E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 1712.0476126340707E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 2051.0783778260716E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 1230.3393547979972E0 AS DOUBLE) / CAST((((((((1.0E0 * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 15.744926110709835E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 117.6939508913125E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 537.1811018620099E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 1621.3895745666903E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 3290.7992357334597E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 4362.619090143247E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 3439.3676741437216E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 1230.3393548037495E0 AS DOUBLE))) WHEN abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)) < 27.0E0 THEN CASE WHEN CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) >= 0.0E0 THEN 1.0E0 ELSE -1.0E0 END * (1.0E0 - (CAST(exp(-least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 700.0E0)) * (0.5641895835477563E0 - (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) * (CAST(((((0.016315387137302097E0 * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.30532663496123236E0) * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.36034489994980445E0) * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.12578172611122926E0) * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.016083785148742275E0) * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 6.587491615298378E-4 AS DOUBLE) / CAST(((((1.0E0 * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 2.568520192289822E0) * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 1.8729528499234604E0) * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.5279051029514285E0) * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.06051834131244132E0) * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.0023352049762686918E0 AS DOUBLE))) AS DOUBLE) / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE))) WHEN abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)) >= 27.0E0 THEN CASE WHEN CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) >= 0.0E0 THEN 1.0E0 ELSE -1.0E0 END ELSE CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) END)) - t164.k * (0.5E0 * (1.0E0 + CASE WHEN CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE) IS NULL THEN NULL WHEN CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE) <> CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE) OR CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE) > 0.0E0 AND -CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE) > 0.0E0 THEN CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE) WHEN abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)) <= 0.84375E0 THEN CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE) + CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE) * (CAST((((-2.3763016656650163E-5 * least(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + -0.005770270296489442E0) * least(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + -0.02848174957559851E0) * least(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + -0.3250421072470015E0) * least(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + 0.12837916709551256E0 AS DOUBLE) / CAST(((((-3.960228278775368E-6 * least(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + 1.3249473800432164E-4) * least(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + 0.005081306281875766E0) * least(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + 0.0650222499887673E0) * least(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + 0.39791722395915535E0) * least(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + 1.0E0 AS DOUBLE)) WHEN abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)) <= 4.0E0 THEN CASE WHEN CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE) >= 0.0E0 THEN 1.0E0 ELSE -1.0E0 END * (1.0E0 - exp(-least(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 700.0E0)) * (CAST((((((((2.1531153547440383E-8 * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 0.5641884969886701E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 8.883149794388377E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 66.11919063714163E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 298.6351381974001E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 881.952221241769E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 1712.0476126340707E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 2051.0783778260716E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 1230.3393547979972E0 AS DOUBLE) / CAST((((((((1.0E0 * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 15.744926110709835E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 117.6939508913125E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 537.1811018620099E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 1621.3895745666903E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 3290.7992357334597E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 4362.619090143247E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 3439.3676741437216E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 1230.3393548037495E0 AS DOUBLE))) WHEN abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)) < 27.0E0 THEN CASE WHEN CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE) >= 0.0E0 THEN 1.0E0 ELSE -1.0E0 END * (1.0E0 - (CAST(exp(-least(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 700.0E0)) * (0.5641895835477563E0 - (1.0E0 / CAST(greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) * (CAST(((((0.016315387137302097E0 * (1.0E0 / CAST(greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.30532663496123236E0) * (1.0E0 / CAST(greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.36034489994980445E0) * (1.0E0 / CAST(greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.12578172611122926E0) * (1.0E0 / CAST(greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.016083785148742275E0) * (1.0E0 / CAST(greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 6.587491615298378E-4 AS DOUBLE) / CAST(((((1.0E0 * (1.0E0 / CAST(greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 2.568520192289822E0) * (1.0E0 / CAST(greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 1.8729528499234604E0) * (1.0E0 / CAST(greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.5279051029514285E0) * (1.0E0 / CAST(greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.06051834131244132E0) * (1.0E0 / CAST(greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.0023352049762686918E0 AS DOUBLE))) AS DOUBLE) / CAST(greatest(least(abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE))) WHEN abs(CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE)) >= 27.0E0 THEN CASE WHEN CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE) >= 0.0E0 THEN 1.0E0 ELSE -1.0E0 END ELSE CAST(CASE WHEN t164.model = 'LN' THEN t164.a1 - t164.w * t164.sd ELSE t164.a1 END * 0.7071067811865476E0 AS DOUBLE) END))) ELSE t164.sc * (t164.w * (t164.f - t164.k) * (0.5E0 * (1.0E0 + CASE WHEN CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) IS NULL THEN NULL WHEN CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) <> CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) OR CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) > 0.0E0 AND -CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) > 0.0E0 THEN CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) WHEN abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)) <= 0.84375E0 THEN CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) + CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) * (CAST((((-2.3763016656650163E-5 * least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + -0.005770270296489442E0) * least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + -0.02848174957559851E0) * least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + -0.3250421072470015E0) * least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + 0.12837916709551256E0 AS DOUBLE) / CAST(((((-3.960228278775368E-6 * least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + 1.3249473800432164E-4) * least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + 0.005081306281875766E0) * least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + 0.0650222499887673E0) * least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + 0.39791722395915535E0) * least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 0.7119140625E0) + 1.0E0 AS DOUBLE)) WHEN abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)) <= 4.0E0 THEN CASE WHEN CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) >= 0.0E0 THEN 1.0E0 ELSE -1.0E0 END * (1.0E0 - exp(-least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 700.0E0)) * (CAST((((((((2.1531153547440383E-8 * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 0.5641884969886701E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 8.883149794388377E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 66.11919063714163E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 298.6351381974001E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 881.952221241769E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 1712.0476126340707E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 2051.0783778260716E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 1230.3393547979972E0 AS DOUBLE) / CAST((((((((1.0E0 * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 15.744926110709835E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 117.6939508913125E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 537.1811018620099E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 1621.3895745666903E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 3290.7992357334597E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 4362.619090143247E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 3439.3676741437216E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) + 1230.3393548037495E0 AS DOUBLE))) WHEN abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)) < 27.0E0 THEN CASE WHEN CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) >= 0.0E0 THEN 1.0E0 ELSE -1.0E0 END * (1.0E0 - (CAST(exp(-least(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0) * least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 700.0E0)) * (0.5641895835477563E0 - (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) * (CAST(((((0.016315387137302097E0 * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.30532663496123236E0) * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.36034489994980445E0) * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.12578172611122926E0) * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.016083785148742275E0) * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 6.587491615298378E-4 AS DOUBLE) / CAST(((((1.0E0 * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 2.568520192289822E0) * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 1.8729528499234604E0) * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.5279051029514285E0) * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.06051834131244132E0) * (1.0E0 / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) * greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE)) + 0.0023352049762686918E0 AS DOUBLE))) AS DOUBLE) / CAST(greatest(least(abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)), 27.0E0), 4.0E0) AS DOUBLE))) WHEN abs(CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE)) >= 27.0E0 THEN CASE WHEN CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) >= 0.0E0 THEN 1.0E0 ELSE -1.0E0 END ELSE CAST(t164.a1 * 0.7071067811865476E0 AS DOUBLE) END)) + t164.sd * (exp((0.0E0 - 0.5E0) * (t164.a1 * t164.a1)) * 0.3989422804014327E0)) END) AS npv
FROM (
  SELECT t163.trade AS trade, t163.f AS f, t163.k AS k, t163.w AS w, t163.sd AS sd, t163.sc AS sc, t163.model AS model, CASE WHEN t163.model = 'LN' THEN CASE WHEN t163.sd = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t163.w * (CASE WHEN CAST(CASE WHEN t163.k = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t163.f AS DOUBLE) / CAST(t163.k AS DOUBLE)) END AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(CASE WHEN t163.k = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t163.f AS DOUBLE) / CAST(t163.k AS DOUBLE)) END) END + 0.5E0 * t163.sd * t163.sd) AS DOUBLE) / CAST(t163.sd AS DOUBLE)) END WHEN t163.sd = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t163.w * (t163.f - t163.k) AS DOUBLE) / CAST(t163.sd AS DOUBLE)) END AS a1
  FROM (
    SELECT t22."trade" AS trade, CASE WHEN t24.qd = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t22.spot * t22.qf AS DOUBLE) / CAST(t24.qd AS DOUBLE)) END AS f, t22."k" AS k, CAST(t22."w" AS DOUBLE) AS w, t22."vol" * CASE WHEN CAST((CAST(CAST(date_diff('day', DATE '2026-12-21', t22."expiry") AS DOUBLE) AS DOUBLE) / 365.0E0) AS DOUBLE) < 0 THEN error(chr(31) || ('LG#3') || chr(31)) ELSE sqrt((CAST(CAST(date_diff('day', DATE '2026-12-21', t22."expiry") AS DOUBLE) AS DOUBLE) / 365.0E0)) END AS sd, t22."notional" * t24.qd AS sc, 'LN' AS model
    FROM (
      SELECT *, t7.dcid * 100000 + date_diff('day', DATE '2026-12-21', t7."expiry") AS qd_key
      FROM (
        SELECT *, t4.fcid * 100000 + date_diff('day', DATE '2026-12-21', t0."expiry") AS qf_key
        FROM fxo AS t0
        JOIN (
          SELECT t1."pair" AS sp, t1."spot" AS spot
          FROM spots AS t1
        ) AS t2 ON t0."pair" = t2.sp
        JOIN (
          SELECT t3."curve" AS fcn, t3."cid" AS fcid
          FROM curves AS t3
        ) AS t4 ON t0."fcurve" = t4.fcn
        JOIN (
          SELECT t5."curve" AS dcn, t5."cid" AS dcid
          FROM curves AS t5
        ) AS t6 ON t0."dcurve" = t6.dcn
      ) AS t7
      JOIN (
        SELECT t20.gkey AS qf_k, t20.df AS qf
        FROM __let1 AS t20
      ) AS t21 ON t7.qf_key = t21.qf_k
    ) AS t22
    JOIN (
      SELECT t23.gkey AS qd_k, t23.df AS qd
      FROM __let1 AS t23
    ) AS t24 ON t22.qd_key = t24.qd_k
    UNION ALL
    SELECT t104.trade AS trade, t132.fwd AS f, t104.ck AS k, CAST(t104.cw AS DOUBLE) AS w, t104.cvol * CASE WHEN CAST((CAST(CAST(date_diff('day', DATE '2026-12-21', t132.fixd) AS DOUBLE) AS DOUBLE) / 365.0E0) AS DOUBLE) < 0 THEN error(chr(31) || ('LG#4') || chr(31)) ELSE sqrt((CAST(CAST(date_diff('day', DATE '2026-12-21', t132.fixd) AS DOUBLE) AS DOUBLE) / 365.0E0)) END AS sd, t104.nq AS sc, t104.cm AS model
    FROM (
      SELECT *, t79.nd * CASE WHEN t79.dc = 'ACT_360' THEN (CAST(CAST(date_diff('day', t90.s, t88.e) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t79.dc = 'ACT_365F' THEN (CAST(CAST(date_diff('day', t90.s, t88.e) AS DOUBLE) AS DOUBLE) / 365.0E0) WHEN t79.dc = '30_360' THEN (CAST(CAST(360 * (date_part('year', t88.e) - date_part('year', t90.s)) + 30 * (date_part('month', t88.e) - date_part('month', t90.s)) + (CASE WHEN date_part('day', t88.e) = 31 AND CASE WHEN date_part('day', t90.s) = 31 THEN 30 ELSE date_part('day', t90.s) END = 30 THEN 30 ELSE date_part('day', t88.e) END - CASE WHEN date_part('day', t90.s) = 31 THEN 30 ELSE date_part('day', t90.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t79.dc = '30E_360' THEN (CAST(CAST(360 * (date_part('year', t88.e) - date_part('year', t90.s)) + 30 * (date_part('month', t88.e) - date_part('month', t90.s)) + (CASE WHEN date_part('day', t88.e) = 31 THEN 30 ELSE date_part('day', t88.e) END - CASE WHEN date_part('day', t90.s) = 31 THEN 30 ELSE date_part('day', t90.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) ELSE CAST(date_part('year', t88.e) - date_part('year', t90.s) - 1 AS DOUBLE) + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t90.s), 1, 1), make_date(date_part('year', t90.s) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', t90.s, make_date(date_part('year', t90.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t90.s), 1, 1), make_date(date_part('year', t90.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t88.e), 1, 1), make_date(date_part('year', t88.e) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', make_date(date_part('year', t88.e), 1, 1), t88.e) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t88.e), 1, 1), make_date(date_part('year', t88.e) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END END * t103.pd AS nq
      FROM (
        SELECT *, t78.x AS j, CASE WHEN t78.x = 0 THEN t68.ek ELSE t68.mk - t78.x * t68.ms END AS ek1, CASE WHEN t78.x = t68.np - 1 THEN t68.sk ELSE t68.mk - (t78.x + 1) * t68.ms END AS sk1
        FROM (
          SELECT *
          FROM __let5 AS t67
          WHERE t67.kind = 'IBOR'
        ) AS t68
        JOIN (
          SELECT t69."trade" AS ct, t69."k" AS ck, t69."w" AS cw, t69."vol" AS cvol, t69."model" AS cm
          FROM caps AS t69
        ) AS t70 ON t68.trade = t70.ct
        JOIN __let6 AS t76 ON t68.idx = t76.ix
        CROSS JOIN LATERAL (
          SELECT UNNEST(range(0, t68.np)) AS x
        ) AS t78
      ) AS t79
      JOIN (
        SELECT t87.mkey AS e_k, t87.ma AS e, t87.mk AS e_d
        FROM __let7 AS t87
      ) AS t88 ON t88.e_k = t79.ek1
      JOIN (
        SELECT t89.mkey AS s_k, t89.ma AS s, t89.mk AS s_d
        FROM __let7 AS t89
      ) AS t90 ON t90.s_k = t79.sk1
      JOIN __let8 AS t103 ON t103.pkey = t79.rule * 100000 + t88.e_d
    ) AS t104
    JOIN __let9 AS t132 ON t132.fkey = t104.xi * 100000 + t104.s_d
    UNION ALL
    SELECT t133."trade" AS trade, CASE WHEN t145.ann = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t162.fpv AS DOUBLE) / CAST(t145.ann AS DOUBLE)) END AS f, t133."k" AS k, CAST(t133."w" AS DOUBLE) AS w, t133."vol" * CASE WHEN CAST((CAST(CAST(date_diff('day', DATE '2026-12-21', t133."expiry") AS DOUBLE) AS DOUBLE) / 365.0E0) AS DOUBLE) < 0 THEN error(chr(31) || ('LG#5') || chr(31)) ELSE sqrt((CAST(CAST(date_diff('day', DATE '2026-12-21', t133."expiry") AS DOUBLE) AS DOUBLE) / 365.0E0)) END AS sd, t145.ann AS sc, t133."model" AS model
    FROM swaptions AS t133
    JOIN (
      SELECT t138.trade AS "at", SUM(0.0E0 - t138.nd * CASE WHEN t138.dc = 'ACT_360' THEN (CAST(CAST(date_diff('day', t142.s, t140.e) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t138.dc = 'ACT_365F' THEN (CAST(CAST(date_diff('day', t142.s, t140.e) AS DOUBLE) AS DOUBLE) / 365.0E0) WHEN t138.dc = '30_360' THEN (CAST(CAST(360 * (date_part('year', t140.e) - date_part('year', t142.s)) + 30 * (date_part('month', t140.e) - date_part('month', t142.s)) + (CASE WHEN date_part('day', t140.e) = 31 AND CASE WHEN date_part('day', t142.s) = 31 THEN 30 ELSE date_part('day', t142.s) END = 30 THEN 30 ELSE date_part('day', t140.e) END - CASE WHEN date_part('day', t142.s) = 31 THEN 30 ELSE date_part('day', t142.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t138.dc = '30E_360' THEN (CAST(CAST(360 * (date_part('year', t140.e) - date_part('year', t142.s)) + 30 * (date_part('month', t140.e) - date_part('month', t142.s)) + (CASE WHEN date_part('day', t140.e) = 31 THEN 30 ELSE date_part('day', t140.e) END - CASE WHEN date_part('day', t142.s) = 31 THEN 30 ELSE date_part('day', t142.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) ELSE CAST(date_part('year', t140.e) - date_part('year', t142.s) - 1 AS DOUBLE) + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t142.s), 1, 1), make_date(date_part('year', t142.s) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', t142.s, make_date(date_part('year', t142.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t142.s), 1, 1), make_date(date_part('year', t142.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t140.e), 1, 1), make_date(date_part('year', t140.e) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', make_date(date_part('year', t140.e), 1, 1), t140.e) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t140.e), 1, 1), make_date(date_part('year', t140.e) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END END * t143.pd) AS ann
      FROM (
        SELECT *, CASE WHEN t137.x = 0 THEN t135.ek ELSE t135.mk - t137.x * t135.ms END AS ek1, CASE WHEN t137.x = t135.np - 1 THEN t135.sk ELSE t135.mk - (t137.x + 1) * t135.ms END AS sk1
        FROM (
          SELECT *
          FROM __let5 AS t134
          WHERE t134.kind = 'FIXED'
        ) AS t135
        CROSS JOIN LATERAL (
          SELECT UNNEST(range(0, t135.np)) AS x
        ) AS t137
      ) AS t138
      JOIN (
        SELECT t139.mkey AS e_k, t139.ma AS e, t139.mk AS e_d
        FROM __let7 AS t139
      ) AS t140 ON t140.e_k = t138.ek1
      JOIN (
        SELECT t141.mkey AS s_k, t141.ma AS s
        FROM __let7 AS t141
      ) AS t142 ON t142.s_k = t138.sk1
      JOIN __let8 AS t143 ON t143.pkey = t138.rule * 100000 + t140.e_d
      GROUP BY t138.trade
    ) AS t145 ON t133."trade" = t145."at"
    JOIN (
      SELECT t159.trade AS ft, SUM(t159.nq * t160.fwd) AS fpv
      FROM (
        SELECT *, t153.nd * CASE WHEN t153.dc = 'ACT_360' THEN (CAST(CAST(date_diff('day', t157.s, t155.e) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t153.dc = 'ACT_365F' THEN (CAST(CAST(date_diff('day', t157.s, t155.e) AS DOUBLE) AS DOUBLE) / 365.0E0) WHEN t153.dc = '30_360' THEN (CAST(CAST(360 * (date_part('year', t155.e) - date_part('year', t157.s)) + 30 * (date_part('month', t155.e) - date_part('month', t157.s)) + (CASE WHEN date_part('day', t155.e) = 31 AND CASE WHEN date_part('day', t157.s) = 31 THEN 30 ELSE date_part('day', t157.s) END = 30 THEN 30 ELSE date_part('day', t155.e) END - CASE WHEN date_part('day', t157.s) = 31 THEN 30 ELSE date_part('day', t157.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t153.dc = '30E_360' THEN (CAST(CAST(360 * (date_part('year', t155.e) - date_part('year', t157.s)) + 30 * (date_part('month', t155.e) - date_part('month', t157.s)) + (CASE WHEN date_part('day', t155.e) = 31 THEN 30 ELSE date_part('day', t155.e) END - CASE WHEN date_part('day', t157.s) = 31 THEN 30 ELSE date_part('day', t157.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) ELSE CAST(date_part('year', t155.e) - date_part('year', t157.s) - 1 AS DOUBLE) + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t157.s), 1, 1), make_date(date_part('year', t157.s) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', t157.s, make_date(date_part('year', t157.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t157.s), 1, 1), make_date(date_part('year', t157.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t155.e), 1, 1), make_date(date_part('year', t155.e) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', make_date(date_part('year', t155.e), 1, 1), t155.e) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t155.e), 1, 1), make_date(date_part('year', t155.e) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END END * t158.pd AS nq
        FROM (
          SELECT *, t152.x AS j, CASE WHEN t152.x = 0 THEN t147.ek ELSE t147.mk - t152.x * t147.ms END AS ek1, CASE WHEN t152.x = t147.np - 1 THEN t147.sk ELSE t147.mk - (t152.x + 1) * t147.ms END AS sk1
          FROM (
            SELECT *
            FROM __let5 AS t146
            WHERE t146.kind = 'IBOR'
          ) AS t147
          JOIN (
            SELECT t148."trade" AS st
            FROM swaptions AS t148
          ) AS t149 ON t147.trade = t149.st
          JOIN __let6 AS t150 ON t147.idx = t150.ix
          CROSS JOIN LATERAL (
            SELECT UNNEST(range(0, t147.np)) AS x
          ) AS t152
        ) AS t153
        JOIN (
          SELECT t154.mkey AS e_k, t154.ma AS e, t154.mk AS e_d
          FROM __let7 AS t154
        ) AS t155 ON t155.e_k = t153.ek1
        JOIN (
          SELECT t156.mkey AS s_k, t156.ma AS s, t156.mk AS s_d
          FROM __let7 AS t156
        ) AS t157 ON t157.s_k = t153.sk1
        JOIN __let8 AS t158 ON t158.pkey = t153.rule * 100000 + t155.e_d
      ) AS t159
      JOIN __let9 AS t160 ON t160.fkey = t159.xi * 100000 + t159.s_d
      GROUP BY t159.trade
    ) AS t162 ON t133."trade" = t162.ft
  ) AS t163
) AS t164
GROUP BY t164.trade
ORDER BY t164.trade NULLS LAST