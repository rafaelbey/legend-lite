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
  ) AS t53), __let5 AS (SELECT *, (CAST(CAST(date_diff('day', DATE '2026-12-21', t74.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) AS t, t74.z * (CAST(CAST(date_diff('day', DATE '2026-12-21', t74.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) AS y, LAG((CAST(CAST(date_diff('day', DATE '2026-12-21', t74.kd) AS DOUBLE) AS DOUBLE) / 365.0E0)) OVER (PARTITION BY t74.curve ORDER BY (CAST(CAST(date_diff('day', DATE '2026-12-21', t74.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) NULLS LAST) AS t0, LAG(t74.z) OVER (PARTITION BY t74.curve ORDER BY (CAST(CAST(date_diff('day', DATE '2026-12-21', t74.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) NULLS LAST) AS z0, LAG(t74.z * (CAST(CAST(date_diff('day', DATE '2026-12-21', t74.kd) AS DOUBLE) AS DOUBLE) / 365.0E0)) OVER (PARTITION BY t74.curve ORDER BY (CAST(CAST(date_diff('day', DATE '2026-12-21', t74.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) NULLS LAST) AS y0, LEAD((CAST(CAST(date_diff('day', DATE '2026-12-21', t74.kd) AS DOUBLE) AS DOUBLE) / 365.0E0)) OVER (PARTITION BY t74.curve ORDER BY (CAST(CAST(date_diff('day', DATE '2026-12-21', t74.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) NULLS LAST) AS tn
  FROM (
    SELECT t72."curve" AS curve, t72."kd" AS kd, t72."z" AS z
    FROM knots AS t72
    UNION ALL
    SELECT t73."curve" AS curve, DATE '2026-12-21' AS kd, t73."z" AS z
    FROM knots AS t73
    WHERE t73."pillar" = '1W'
  ) AS t74
  JOIN (
    SELECT t75."curve" AS cc, t75."interp" AS interp, t75."extrap" AS extrap
    FROM curves AS t75
  ) AS t76 ON t74.curve = t76.cc), __let6 AS (SELECT t71.gkey AS gkey, exp(0.0E0 - CASE WHEN t79.kind = 'E' THEN t79.ya + t79.sl * (t71.t - t79.a) WHEN t79.interp = 'LINEAR_ZERO' THEN (t79.za + (t79.zb - t79.za) * CASE WHEN t79.b - t79.a = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t71.t - t79.a AS DOUBLE) / CAST(t79.b - t79.a AS DOUBLE)) END) * t71.t ELSE t79.ya + (t79.yb - t79.ya) * CASE WHEN t79.b - t79.a = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t71.t - t79.a AS DOUBLE) / CAST(t79.b - t79.a AS DOUBLE)) END END) AS df
  FROM (
    SELECT t68."curve" AS gc, t68."cid" * 100000 + t70.k AS gkey, (CAST(CAST(t70.k AS DOUBLE) AS DOUBLE) / 365.0E0) AS t
    FROM curves AS t68
    CROSS JOIN LATERAL (
      SELECT UNNEST(range(0, 8600)) AS k
    ) AS t70
  ) AS t71
  JOIN (
    SELECT t77.curve AS sc, t77.interp AS interp, 'I' AS kind, t77.t0 AS a, t77.t AS b, t77.z0 AS za, t77.z AS zb, t77.y0 AS ya, t77.y AS yb, 0.0E0 AS sl
    FROM __let5 AS t77
    WHERE t77.t0 IS NOT NULL
    UNION ALL
    SELECT t78.curve AS sc, t78.interp AS interp, 'E' AS kind, t78.t AS a, 1000000.0E0 AS b, t78.z AS za, t78.z AS zb, t78.y AS ya, t78.y AS yb, CASE WHEN t78.extrap = 'FLAT_ZERO' THEN t78.z WHEN t78.interp = 'LINEAR_ZERO' THEN t78.z + t78.t * CASE WHEN t78.t - t78.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t78.z - t78.z0 AS DOUBLE) / CAST(t78.t - t78.t0 AS DOUBLE)) END WHEN t78.t - t78.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t78.y - t78.y0 AS DOUBLE) / CAST(t78.t - t78.t0 AS DOUBLE)) END AS sl
    FROM __let5 AS t78
    WHERE t78.tn IS NULL
  ) AS t79 ON t71.gc = t79.sc AND t71.t >= t79.a AND t71.t <= t79.b AND (t71.t > t79.a OR t79.a = 0.0E0)), __let7 AS (SELECT t67.rule * 100000 + t67.k AS pkey, t81.pd AS pd
  FROM (
    SELECT *, t59.dcid * 100000 + date_diff('day', DATE '2026-12-21', CASE WHEN t59.paylag = 0 THEN t64.a ELSE t66.lagged END) AS pd_key
    FROM (
      SELECT DISTINCT t58.rule, t58.pci, t58.bi, t58.paylag, t58.dcid
      FROM __let3 AS t58
    ) AS t59
    JOIN (
      SELECT t63.ci AS aci, t63.bi AS abi, t63.k AS k, t63.a AS a, t63.bk AS bk
      FROM (
        SELECT t60.ci AS ci, 0 AS bi, t60.k AS k, t60.fol AS a, t60.bk AS bk
        FROM __let2 AS t60
        UNION ALL
        SELECT t61.ci AS ci, 1 AS bi, t61.k AS k, t61.pre AS a, t61.bk AS bk
        FROM __let2 AS t61
        UNION ALL
        SELECT t62.ci AS ci, 2 AS bi, t62.k AS k, t62.mf AS a, t62.bk AS bk
        FROM __let2 AS t62
      ) AS t63
    ) AS t64 ON t59.pci = t64.aci AND t59.bi = t64.abi
    JOIN (
      SELECT t65.bkey AS lagged_n, t65.bt AS lagged
      FROM __let1 AS t65
    ) AS t66 ON t66.lagged_n = t64.bk + t59.paylag
    WHERE CASE WHEN t59.paylag = 0 THEN t64.a ELSE t66.lagged END > DATE '2026-12-21'
  ) AS t67
  JOIN (
    SELECT t80.gkey AS pd_k, t80.df AS pd
    FROM __let6 AS t80
  ) AS t81 ON t67.pd_key = t81.pd_k), __let8 AS (SELECT t85."idx" AS ix, t89.pcid * 10 + t87.ici AS xi, t85."tenor" AS tenor, t85."fixdays" AS fixdays, t87.ici AS ici, CASE WHEN t85."ibdc" = 'F' THEN 0 WHEN t85."ibdc" = 'P' THEN 1 ELSE 2 END AS ibi, t85."ieom" AS ieom, t89.pcid AS pcid
  FROM indices AS t85
  JOIN (
    SELECT t86."cal" AS ixc, t86."ci" AS ici
    FROM cals AS t86
  ) AS t87 ON t85."icl" = t87.ixc
  JOIN (
    SELECT t88."curve" AS ixp, t88."cid" AS pcid
    FROM curves AS t88
  ) AS t89 ON t85."pcurve" = t89.ixp), __let9 AS (SELECT t143.trade AS trade, t143.s AS s, t143.e AS e, t143.nq AS nq, t143.rate AS rate, t143.lookback AS lookback, t143.lockout AS lockout, t148.oe_bk + 1 - t148.oe_biz - t143.os_bk AS n, t143.pcid AS pcid, t143.os_bk AS os, (t143.xi * 10 + t143.lookback) * 1000000 + t143.os_bk AS night
  FROM (
    SELECT *, (t137.ici * 100000 + date_diff('day', DATE '2026-12-01', t137.e)) * 10 + 0 AS oe_key
    FROM (
      SELECT *, t131.nd * CASE WHEN t131.dc = 'ACT_360' THEN (CAST(CAST(date_diff('day', t135.s, t133.e) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t131.dc = 'ACT_365F' THEN (CAST(CAST(date_diff('day', t135.s, t133.e) AS DOUBLE) AS DOUBLE) / 365.0E0) WHEN t131.dc = '30_360' THEN (CAST(CAST(360 * (date_part('year', t133.e) - date_part('year', t135.s)) + 30 * (date_part('month', t133.e) - date_part('month', t135.s)) + (CASE WHEN date_part('day', t133.e) = 31 AND CASE WHEN date_part('day', t135.s) = 31 THEN 30 ELSE date_part('day', t135.s) END = 30 THEN 30 ELSE date_part('day', t133.e) END - CASE WHEN date_part('day', t135.s) = 31 THEN 30 ELSE date_part('day', t135.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t131.dc = '30E_360' THEN (CAST(CAST(360 * (date_part('year', t133.e) - date_part('year', t135.s)) + 30 * (date_part('month', t133.e) - date_part('month', t135.s)) + (CASE WHEN date_part('day', t133.e) = 31 THEN 30 ELSE date_part('day', t133.e) END - CASE WHEN date_part('day', t135.s) = 31 THEN 30 ELSE date_part('day', t135.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) ELSE CAST(date_part('year', t133.e) - date_part('year', t135.s) - 1 AS DOUBLE) + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t135.s), 1, 1), make_date(date_part('year', t135.s) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', t135.s, make_date(date_part('year', t135.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t135.s), 1, 1), make_date(date_part('year', t135.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t133.e), 1, 1), make_date(date_part('year', t133.e) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', make_date(date_part('year', t133.e), 1, 1), t133.e) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t133.e), 1, 1), make_date(date_part('year', t133.e) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END END * t136.pd AS nq, (t131.ici * 100000 + date_diff('day', DATE '2026-12-01', t135.s)) * 10 + 0 AS os_key
      FROM (
        SELECT *, t130.x AS j, CASE WHEN t130.x = 0 THEN t127.ek ELSE t127.mk - t130.x * t127.ms END AS ek1, CASE WHEN t130.x = t127.np - 1 THEN t127.sk ELSE t127.mk - (t130.x + 1) * t127.ms END AS sk1
        FROM (
          SELECT *
          FROM __let3 AS t126
          WHERE t126.kind = 'OIS'
        ) AS t127
        JOIN __let8 AS t128 ON t127.idx = t128.ix
        CROSS JOIN LATERAL (
          SELECT UNNEST(range(0, t127.np)) AS x
        ) AS t130
      ) AS t131
      JOIN (
        SELECT t132.mkey AS e_k, t132.ma AS e, t132.mk AS e_d
        FROM __let4 AS t132
      ) AS t133 ON t133.e_k = t131.ek1
      JOIN (
        SELECT t134.mkey AS s_k, t134.ma AS s, t134.mk AS s_d
        FROM __let4 AS t134
      ) AS t135 ON t135.s_k = t131.sk1
      JOIN __let7 AS t136 ON t136.pkey = t131.rule * 100000 + t133.e_d
    ) AS t137
    JOIN (
      SELECT t141.ckey AS os_k, t141.bk AS os_bk
      FROM (
        SELECT t138.akey * 10 + 0 AS ckey, t138.bk AS bk
        FROM __let2 AS t138
        UNION ALL
        SELECT t139.akey * 10 + 1 AS ckey, t139.bk AS bk
        FROM __let2 AS t139
        UNION ALL
        SELECT t140.akey * 10 + 2 AS ckey, t140.bk AS bk
        FROM __let2 AS t140
      ) AS t141
    ) AS t142 ON t137.os_key = t142.os_k
  ) AS t143
  JOIN (
    SELECT t147.ckey AS oe_k, t147.bk AS oe_bk, t147.biz AS oe_biz
    FROM (
      SELECT t144.akey * 10 + 0 AS ckey, t144.bk AS bk, t144.biz AS biz
      FROM __let2 AS t144
      UNION ALL
      SELECT t145.akey * 10 + 1 AS ckey, t145.bk AS bk, t145.biz AS biz
      FROM __let2 AS t145
      UNION ALL
      SELECT t146.akey * 10 + 2 AS ckey, t146.bk AS bk, t146.biz AS biz
      FROM __let2 AS t146
    ) AS t147
  ) AS t148 ON t143.oe_key = t148.oe_k), __let10 AS (SELECT (t183.xi * 10 + t183.lookback) * 1000000 + t183.bk AS nkey, t183.dv AS dv, t183.dn AS dn, t183.f AS f, t183.g AS g, t183.total AS total
  FROM (
    SELECT *, CASE WHEN (CAST(CAST(date_diff('day', t180.fd, t180.fn) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t182.pfn = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t180.pfd AS DOUBLE) / CAST(t182.pfn AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t180.fd, t180.fn) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END AS f, CASE WHEN CAST(1.0E0 + CASE WHEN (CAST(CAST(date_diff('day', t180.fd, t180.fn) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t182.pfn = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t180.pfd AS DOUBLE) / CAST(t182.pfn AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t180.fd, t180.fn) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END * (CAST(CAST(date_diff('day', t180.dv, t180.dn) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + CASE WHEN (CAST(CAST(date_diff('day', t180.fd, t180.fn) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t182.pfn = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t180.pfd AS DOUBLE) / CAST(t182.pfn AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t180.fd, t180.fn) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END * (CAST(CAST(date_diff('day', t180.dv, t180.dn) AS DOUBLE) AS DOUBLE) / 360.0E0)) END AS g, SUM(CASE WHEN CAST(1.0E0 + CASE WHEN (CAST(CAST(date_diff('day', t180.fd, t180.fn) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t182.pfn = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t180.pfd AS DOUBLE) / CAST(t182.pfn AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t180.fd, t180.fn) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END * (CAST(CAST(date_diff('day', t180.dv, t180.dn) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + CASE WHEN (CAST(CAST(date_diff('day', t180.fd, t180.fn) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t182.pfn = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t180.pfd AS DOUBLE) / CAST(t182.pfn AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t180.fd, t180.fn) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END * (CAST(CAST(date_diff('day', t180.dv, t180.dn) AS DOUBLE) AS DOUBLE) / 360.0E0)) END) OVER (PARTITION BY t180.xi, t180.lookback ORDER BY t180.bk NULLS LAST) AS total
    FROM (
      SELECT *, t177.pcid * 100000 + date_diff('day', DATE '2026-12-21', t177.fn) AS pfn_key
      FROM (
        SELECT *, t165.pcid * 100000 + date_diff('day', DATE '2026-12-21', t174.fd) AS pfd_key
        FROM (
          SELECT DISTINCT t163.idx, t163.lookback
          FROM __let3 AS t163
          WHERE t163.kind = 'OIS'
        ) AS t164
        JOIN __let8 AS t165 ON t164.idx = t165.ix
        JOIN (
          SELECT t169.ci AS aci, t169.bk AS bk, t169.a AS dv
          FROM (
            SELECT t166.ci AS ci, 0 AS bi, t166.fol AS a, t166.bk AS bk, t166.biz AS biz
            FROM __let2 AS t166
            UNION ALL
            SELECT t167.ci AS ci, 1 AS bi, t167.pre AS a, t167.bk AS bk, t167.biz AS biz
            FROM __let2 AS t167
            UNION ALL
            SELECT t168.ci AS ci, 2 AS bi, t168.mf AS a, t168.bk AS bk, t168.biz AS biz
            FROM __let2 AS t168
          ) AS t169
          WHERE t169.bi = 0 AND t169.biz = 1
        ) AS t170 ON t165.ici = t170.aci
        JOIN (
          SELECT t171.bkey AS dn_n, t171.bt AS dn
          FROM __let1 AS t171
        ) AS t172 ON t172.dn_n = t170.bk + 1
        JOIN (
          SELECT t173.bkey AS fd_n, t173.bt AS fd
          FROM __let1 AS t173
        ) AS t174 ON t174.fd_n = t170.bk - t164.lookback
        JOIN (
          SELECT t175.bkey AS fn_n, t175.bt AS fn
          FROM __let1 AS t175
        ) AS t176 ON t176.fn_n = t170.bk - t164.lookback + 1
      ) AS t177
      JOIN (
        SELECT t178.gkey AS pfd_k, t178.df AS pfd
        FROM __let6 AS t178
      ) AS t179 ON t177.pfd_key = t179.pfd_k
    ) AS t180
    JOIN (
      SELECT t181.gkey AS pfn_k, t181.df AS pfn
      FROM __let6 AS t181
    ) AS t182 ON t180.pfn_key = t182.pfn_k
  ) AS t183)
SELECT t224.trade AS trade, SUM(t224.pv) AS npv
FROM (
  SELECT t46.trade AS trade, t46.nd * CASE WHEN t46.dc = 'ACT_360' THEN (CAST(CAST(date_diff('day', t57.s, t55.e) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t46.dc = 'ACT_365F' THEN (CAST(CAST(date_diff('day', t57.s, t55.e) AS DOUBLE) AS DOUBLE) / 365.0E0) WHEN t46.dc = '30_360' THEN (CAST(CAST(360 * (date_part('year', t55.e) - date_part('year', t57.s)) + 30 * (date_part('month', t55.e) - date_part('month', t57.s)) + (CASE WHEN date_part('day', t55.e) = 31 AND CASE WHEN date_part('day', t57.s) = 31 THEN 30 ELSE date_part('day', t57.s) END = 30 THEN 30 ELSE date_part('day', t55.e) END - CASE WHEN date_part('day', t57.s) = 31 THEN 30 ELSE date_part('day', t57.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t46.dc = '30E_360' THEN (CAST(CAST(360 * (date_part('year', t55.e) - date_part('year', t57.s)) + 30 * (date_part('month', t55.e) - date_part('month', t57.s)) + (CASE WHEN date_part('day', t55.e) = 31 THEN 30 ELSE date_part('day', t55.e) END - CASE WHEN date_part('day', t57.s) = 31 THEN 30 ELSE date_part('day', t57.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) ELSE CAST(date_part('year', t55.e) - date_part('year', t57.s) - 1 AS DOUBLE) + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t57.s), 1, 1), make_date(date_part('year', t57.s) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', t57.s, make_date(date_part('year', t57.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t57.s), 1, 1), make_date(date_part('year', t57.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t55.e), 1, 1), make_date(date_part('year', t55.e) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', make_date(date_part('year', t55.e), 1, 1), t55.e) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t55.e), 1, 1), make_date(date_part('year', t55.e) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END END * t82.pd * t46.rate AS pv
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
  JOIN __let7 AS t82 ON t82.pkey = t46.rule * 100000 + t55.e_d
  UNION ALL
  SELECT t99.trade AS trade, t99.nq * (t125.fwd + t99.rate) AS pv
  FROM (
    SELECT *, t93.nd * CASE WHEN t93.dc = 'ACT_360' THEN (CAST(CAST(date_diff('day', t97.s, t95.e) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t93.dc = 'ACT_365F' THEN (CAST(CAST(date_diff('day', t97.s, t95.e) AS DOUBLE) AS DOUBLE) / 365.0E0) WHEN t93.dc = '30_360' THEN (CAST(CAST(360 * (date_part('year', t95.e) - date_part('year', t97.s)) + 30 * (date_part('month', t95.e) - date_part('month', t97.s)) + (CASE WHEN date_part('day', t95.e) = 31 AND CASE WHEN date_part('day', t97.s) = 31 THEN 30 ELSE date_part('day', t97.s) END = 30 THEN 30 ELSE date_part('day', t95.e) END - CASE WHEN date_part('day', t97.s) = 31 THEN 30 ELSE date_part('day', t97.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t93.dc = '30E_360' THEN (CAST(CAST(360 * (date_part('year', t95.e) - date_part('year', t97.s)) + 30 * (date_part('month', t95.e) - date_part('month', t97.s)) + (CASE WHEN date_part('day', t95.e) = 31 THEN 30 ELSE date_part('day', t95.e) END - CASE WHEN date_part('day', t97.s) = 31 THEN 30 ELSE date_part('day', t97.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) ELSE CAST(date_part('year', t95.e) - date_part('year', t97.s) - 1 AS DOUBLE) + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t97.s), 1, 1), make_date(date_part('year', t97.s) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', t97.s, make_date(date_part('year', t97.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t97.s), 1, 1), make_date(date_part('year', t97.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t95.e), 1, 1), make_date(date_part('year', t95.e) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', make_date(date_part('year', t95.e), 1, 1), t95.e) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t95.e), 1, 1), make_date(date_part('year', t95.e) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END END * t98.pd AS nq
    FROM (
      SELECT *, t92.x AS j, CASE WHEN t92.x = 0 THEN t84.ek ELSE t84.mk - t92.x * t84.ms END AS ek1, CASE WHEN t92.x = t84.np - 1 THEN t84.sk ELSE t84.mk - (t92.x + 1) * t84.ms END AS sk1
      FROM (
        SELECT *
        FROM __let3 AS t83
        WHERE t83.kind = 'IBOR'
      ) AS t84
      JOIN __let8 AS t90 ON t84.idx = t90.ix
      CROSS JOIN LATERAL (
        SELECT UNNEST(range(0, t84.np)) AS x
      ) AS t92
    ) AS t93
    JOIN (
      SELECT t94.mkey AS e_k, t94.ma AS e, t94.mk AS e_d
      FROM __let4 AS t94
    ) AS t95 ON t95.e_k = t93.ek1
    JOIN (
      SELECT t96.mkey AS s_k, t96.ma AS s, t96.mk AS s_d
      FROM __let4 AS t96
    ) AS t97 ON t97.s_k = t93.sk1
    JOIN __let7 AS t98 ON t98.pkey = t93.rule * 100000 + t95.e_d
  ) AS t99
  JOIN (
    SELECT t122.xi * 100000 + t122.k AS fkey, CASE WHEN (CAST(CAST(date_diff('day', t122.v, t122.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t124.qm = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t122.qv AS DOUBLE) / CAST(t124.qm AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t122.v, t122.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END AS fwd
    FROM (
      SELECT *, t119.pcid * 100000 + date_diff('day', DATE '2026-12-21', t119.mat) AS qm_key
      FROM (
        SELECT *, CASE WHEN t113.ieom = 1 AND t113.j_beom = 1 THEN t118.m_eomb ELSE t118.m_a END AS mat, t113.pcid * 100000 + date_diff('day', DATE '2026-12-21', t113.v) AS qv_key
        FROM (
          SELECT *, (t107.ici * 100000 + date_diff('day', DATE '2026-12-01', t107.v3)) * 10 + t107.ibi AS m_key
          FROM (
            SELECT *, CAST(t106.v + to_months(t101.tenor) AS DATE) AS v3, (t101.ici * 100000 + date_diff('day', DATE '2026-12-01', t106.v)) * 10 + 0 AS j_key
            FROM (
              SELECT *
              FROM __let8 AS t100
              WHERE t100.tenor > 0
            ) AS t101
            JOIN (
              SELECT t105.ci AS aci, t105.k AS k, t105.a AS v
              FROM (
                SELECT t102.ci AS ci, 0 AS bi, t102.k AS k, t102.fol AS a
                FROM __let2 AS t102
                UNION ALL
                SELECT t103.ci AS ci, 1 AS bi, t103.k AS k, t103.pre AS a
                FROM __let2 AS t103
                UNION ALL
                SELECT t104.ci AS ci, 2 AS bi, t104.k AS k, t104.mf AS a
                FROM __let2 AS t104
              ) AS t105
              WHERE t105.bi = 0
            ) AS t106 ON t101.ici = t106.aci
          ) AS t107
          JOIN (
            SELECT t111.ckey AS j_k, t111.beom AS j_beom
            FROM (
              SELECT t108.akey * 10 + 0 AS ckey, t108.beom AS beom
              FROM __let2 AS t108
              UNION ALL
              SELECT t109.akey * 10 + 1 AS ckey, t109.beom AS beom
              FROM __let2 AS t109
              UNION ALL
              SELECT t110.akey * 10 + 2 AS ckey, t110.beom AS beom
              FROM __let2 AS t110
            ) AS t111
          ) AS t112 ON t107.j_key = t112.j_k
        ) AS t113
        JOIN (
          SELECT t117.ckey AS m_k, t117.a AS m_a, t117.eomb AS m_eomb
          FROM (
            SELECT t114.akey * 10 + 0 AS ckey, t114.fol AS a, t114.eomb AS eomb
            FROM __let2 AS t114
            UNION ALL
            SELECT t115.akey * 10 + 1 AS ckey, t115.pre AS a, t115.eomb AS eomb
            FROM __let2 AS t115
            UNION ALL
            SELECT t116.akey * 10 + 2 AS ckey, t116.mf AS a, t116.eomb AS eomb
            FROM __let2 AS t116
          ) AS t117
        ) AS t118 ON t113.m_key = t118.m_k
      ) AS t119
      JOIN (
        SELECT t120.gkey AS qv_k, t120.df AS qv
        FROM __let6 AS t120
      ) AS t121 ON t119.qv_key = t121.qv_k
    ) AS t122
    JOIN (
      SELECT t123.gkey AS qm_k, t123.df AS qm
      FROM __let6 AS t123
    ) AS t124 ON t122.qm_key = t124.qm_k
  ) AS t125 ON t125.fkey = t99.xi * 100000 + t99.s_d
  UNION ALL
  SELECT t188.trade AS trade, t188.nq * (CASE WHEN (CAST(CAST(date_diff('day', t188.s, t188.e) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(exp(t188.g + CASE WHEN t199.lg IS NULL THEN 0.0E0 ELSE t199.lg END) - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t188.s, t188.e) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END + t188.rate) AS pv
  FROM (
    SELECT t158.trade AS trade, t158.s AS s, t158.e AS e, t158.nq AS nq, t158.rate AS rate, CASE WHEN CAST(CASE WHEN t160.pt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t158.p0 AS DOUBLE) / CAST(t160.pt AS DOUBLE)) END AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(CASE WHEN t160.pt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t158.p0 AS DOUBLE) / CAST(t160.pt AS DOUBLE)) END) END AS g
    FROM (
      SELECT *, t155.pcid * 100000 + date_diff('day', DATE '2026-12-21', t155.vt) AS pt_key
      FROM (
        SELECT *, t150.pcid * 100000 + date_diff('day', DATE '2026-12-21', t152.v0) AS p0_key
        FROM (
          SELECT *
          FROM __let9 AS t149
          WHERE t149.lookback = 0
        ) AS t150
        JOIN (
          SELECT t151.bkey AS v0_n, t151.bt AS v0
          FROM __let1 AS t151
        ) AS t152 ON t152.v0_n = t150.os
        JOIN (
          SELECT t153.bkey AS vt_n, t153.bt AS vt
          FROM __let1 AS t153
        ) AS t154 ON t154.vt_n = t150.os + (t150.n - t150.lockout)
      ) AS t155
      JOIN (
        SELECT t156.gkey AS p0_k, t156.df AS p0
        FROM __let6 AS t156
      ) AS t157 ON t155.p0_key = t157.p0_k
    ) AS t158
    JOIN (
      SELECT t159.gkey AS pt_k, t159.df AS pt
      FROM __let6 AS t159
    ) AS t160 ON t158.pt_key = t160.pt_k
    UNION ALL
    SELECT t162.trade AS trade, t162.s AS s, t162.e AS e, t162.nq AS nq, t162.rate AS rate, CASE WHEN t162.n = 1 THEN CASE WHEN CAST(1.0E0 + t185.a_f * (CAST(CAST(date_diff('day', t162.s, t162.e) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t185.a_f * (CAST(CAST(date_diff('day', t162.s, t162.e) AS DOUBLE) AS DOUBLE) / 360.0E0)) END ELSE t187.z_t - t185.a_t + t185.a_g + CASE WHEN (t162.s IS DISTINCT FROM t185.a_dv) THEN CASE WHEN CAST(1.0E0 + t185.a_f * (CAST(CAST(date_diff('day', t162.s, t185.a_dn) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t185.a_f * (CAST(CAST(date_diff('day', t162.s, t185.a_dn) AS DOUBLE) AS DOUBLE) / 360.0E0)) END - t185.a_g ELSE 0.0E0 END + CASE WHEN t162.lockout = 0 AND (t162.e IS DISTINCT FROM t187.z_dn) THEN CASE WHEN CAST(1.0E0 + t187.z_f * (CAST(CAST(date_diff('day', t187.z_dv, t162.e) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t187.z_f * (CAST(CAST(date_diff('day', t187.z_dv, t162.e) AS DOUBLE) AS DOUBLE) / 360.0E0)) END - t187.z_g ELSE 0.0E0 END END AS g
    FROM (
      SELECT *
      FROM __let9 AS t161
      WHERE t161.lookback > 0
    ) AS t162
    JOIN (
      SELECT t184.nkey AS a_k, t184.dv AS a_dv, t184.dn AS a_dn, t184.f AS a_f, t184.g AS a_g, t184.total AS a_t
      FROM __let10 AS t184
    ) AS t185 ON t185.a_k = t162.night
    JOIN (
      SELECT t186.nkey AS z_k, t186.dv AS z_dv, t186.dn AS z_dn, t186.f AS z_f, t186.g AS z_g, t186.total AS z_t
      FROM __let10 AS t186
    ) AS t187 ON t187.z_k = t162.night + (t162.n - 1 - t162.lockout)
  ) AS t188
  LEFT OUTER JOIN (
    SELECT t193.trade AS lt, t193.s AS ls, SUM(CASE WHEN CAST(1.0E0 + t197.z_f * (CAST(CAST(date_diff('day', t195.d_dv, CASE WHEN t193.i = t193.n - 1 THEN t193.e ELSE t195.d_dn END) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + t197.z_f * (CAST(CAST(date_diff('day', t195.d_dv, CASE WHEN t193.i = t193.n - 1 THEN t193.e ELSE t195.d_dn END) AS DOUBLE) AS DOUBLE) / 360.0E0)) END) AS lg
    FROM (
      SELECT *, t192.x AS i
      FROM (
        SELECT *
        FROM __let9 AS t189
        WHERE t189.lockout > 0
      ) AS t190
      CROSS JOIN LATERAL (
        SELECT UNNEST(range(CAST(floor(CAST(t190.n - t190.lockout AS DOUBLE)) AS BIGINT), CAST(floor(CAST(t190.n AS DOUBLE)) AS BIGINT))) AS x
      ) AS t192
    ) AS t193
    JOIN (
      SELECT t194.nkey AS d_k, t194.dv AS d_dv, t194.dn AS d_dn
      FROM __let10 AS t194
    ) AS t195 ON t195.d_k = t193.night + t193.i
    JOIN (
      SELECT t196.nkey AS z_k, t196.f AS z_f
      FROM __let10 AS t196
    ) AS t197 ON t197.z_k = t193.night + (t193.n - 1 - t193.lockout)
    GROUP BY t193.trade, t193.s
  ) AS t199 ON t188.trade = t199.lt AND t188.s = t199.ls
  UNION ALL
  SELECT t214."trade" AS trade, CASE WHEN 1.0E0 + CASE WHEN (CAST(CAST(date_diff('day', t214."fv", t214.m_a) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t214.qm = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t214.qv AS DOUBLE) / CAST(t214.qm AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t214."fv", t214.m_a) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END * (CAST(CAST(date_diff('day', t214."fv", t214.m_a) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t214."notional" * CAST(t214."dir" AS DOUBLE) * (CASE WHEN (CAST(CAST(date_diff('day', t214."fv", t214.m_a) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t214.qm = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t214.qv AS DOUBLE) / CAST(t214.qm AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t214."fv", t214.m_a) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END - t214."k") * (CAST(CAST(date_diff('day', t214."fv", t214.m_a) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE) / CAST(1.0E0 + CASE WHEN (CAST(CAST(date_diff('day', t214."fv", t214.m_a) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t214.qm = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t214.qv AS DOUBLE) / CAST(t214.qm AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t214."fv", t214.m_a) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END * (CAST(CAST(date_diff('day', t214."fv", t214.m_a) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END * t216.qd AS pv
  FROM (
    SELECT *, t211.dcid * 100000 + date_diff('day', DATE '2026-12-21', t211."fv") AS qd_key
    FROM (
      SELECT *, t208.pcid * 100000 + date_diff('day', DATE '2026-12-21', t208.m_a) AS qm_key
      FROM (
        SELECT *, t202.pcid * 100000 + date_diff('day', DATE '2026-12-21', t202."fv") AS qv_key
        FROM (
          SELECT *, 1 AS dcid, (t201.ici * 100000 + date_diff('day', DATE '2026-12-01', t200."fm")) * 10 + t201.ibi AS m_key
          FROM fras AS t200
          JOIN __let8 AS t201 ON t200."fidx" = t201.ix
        ) AS t202
        JOIN (
          SELECT t206.ckey AS m_k, t206.a AS m_a
          FROM (
            SELECT t203.akey * 10 + 0 AS ckey, t203.fol AS a
            FROM __let2 AS t203
            UNION ALL
            SELECT t204.akey * 10 + 1 AS ckey, t204.pre AS a
            FROM __let2 AS t204
            UNION ALL
            SELECT t205.akey * 10 + 2 AS ckey, t205.mf AS a
            FROM __let2 AS t205
          ) AS t206
        ) AS t207 ON t202.m_key = t207.m_k
      ) AS t208
      JOIN (
        SELECT t209.gkey AS qv_k, t209.df AS qv
        FROM __let6 AS t209
      ) AS t210 ON t208.qv_key = t210.qv_k
    ) AS t211
    JOIN (
      SELECT t212.gkey AS qm_k, t212.df AS qm
      FROM __let6 AS t212
    ) AS t213 ON t211.qm_key = t213.qm_k
  ) AS t214
  JOIN (
    SELECT t215.gkey AS qd_k, t215.df AS qd
    FROM __let6 AS t215
  ) AS t216 ON t214.qd_key = t216.qd_k
  UNION ALL
  SELECT t221."trade" AS trade, t221."notional" * ((1.0E0 + t221."k" * (CAST(CAST(date_diff('day', t221."ds", t221."de") AS DOUBLE) AS DOUBLE) / 360.0E0)) * t223.qe) - t221."notional" * t221.qs AS pv
  FROM (
    SELECT *, t218.dcid * 100000 + date_diff('day', DATE '2026-12-21', t218."de") AS qe_key
    FROM (
      SELECT t217.*, CASE WHEN t217."ccy" = 'EUR' THEN 1 ELSE 3 END AS dcid, CASE WHEN t217."ccy" = 'EUR' THEN 1 ELSE 3 END * 100000 + date_diff('day', DATE '2026-12-21', t217."ds") AS qs_key
      FROM deposits AS t217
    ) AS t218
    JOIN (
      SELECT t219.gkey AS qs_k, t219.df AS qs
      FROM __let6 AS t219
    ) AS t220 ON t218.qs_key = t220.qs_k
  ) AS t221
  JOIN (
    SELECT t222.gkey AS qe_k, t222.df AS qe
    FROM __let6 AS t222
  ) AS t223 ON t221.qe_key = t223.qe_k
) AS t224
GROUP BY t224.trade
ORDER BY t224.trade NULLS LAST