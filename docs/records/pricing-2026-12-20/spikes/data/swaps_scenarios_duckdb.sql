WITH __let0 AS (SELECT t11.ci, t11.k, t11.d, CASE WHEN date_part('isodow', t11.d) <= 5 AND t12."hd" IS NULL THEN 1 ELSE 0 END AS biz, date_part('year', t11.d) * 12 + date_part('month', t11.d) AS ym, t11.ci * 100000 + t11.k AS dk, t11.ci * 100000 + SUM(CASE WHEN date_part('isodow', t11.d) <= 5 AND t12."hd" IS NULL THEN 1 ELSE 0 END) OVER (PARTITION BY t11.ci ORDER BY t11.k NULLS LAST) AS bk
  FROM (
    SELECT t8."cal" AS cal, t8."ci" AS ci, t10.k AS k, CAST(DATE '2026-12-01' + to_days(t10.k) AS DATE) AS d
    FROM cals AS t8
    CROSS JOIN LATERAL (
      SELECT UNNEST(range(0, 9000)) AS k
    ) AS t10
  ) AS t11
  LEFT OUTER JOIN holiday AS t12 ON t11.cal = t12."hcal" AND t11.d = t12."hd"), __let1 AS (SELECT t16.bk AS bkey, t16.d AS bt
  FROM __let0 AS t16
  WHERE t16.biz = 1), __let2 AS (SELECT t23.dk AS akey, t23.biz AS biz, t23.bk AS bk, t23.fol AS fol, t23.pre AS pre, CASE WHEN date_part('month', t23.fol) = date_part('month', t23.d) THEN t23.fol ELSE t23.pre END AS mf, t23.eomb AS eomb, CASE WHEN t23.nf IS NULL THEN 0 WHEN date_part('month', t23.nf) = date_part('month', t23.d) THEN 0 ELSE 1 END AS beom
  FROM (
    SELECT *, LEAD(t18.fol) OVER (PARTITION BY t15.ci ORDER BY t15.k NULLS LAST) AS nf
    FROM (
      SELECT t14.*, MAX(t14.bk) OVER (PARTITION BY t14.ci, t14.ym) AS mbk
      FROM __let0 AS t14
    ) AS t15
    JOIN (
      SELECT t17.bkey AS fkey, t17.bt AS fol
      FROM __let1 AS t17
    ) AS t18 ON t18.fkey = t15.bk + 1 - t15.biz
    JOIN (
      SELECT t19.bkey AS pkey, t19.bt AS pre
      FROM __let1 AS t19
    ) AS t20 ON t20.pkey = t15.bk
    JOIN (
      SELECT t21.bkey AS ekey, t21.bt AS eomb
      FROM __let1 AS t21
    ) AS t22 ON t22.ekey = t15.mbk
  ) AS t23), __let3 AS (SELECT t26."trade" AS trade, t26."leg" AS leg, t26."dir" AS dir, t26."kind" AS kind, t26."ccy" AS ccy, t26."notional" AS notional, t26."start_d" AS start_d, t26."end_d" AS end_d, t26."months" AS months, t26.ci AS ci, t26."bdc" AS bdc, t26."eom" AS eom, t26.pci AS pci, t26."paylag" AS paylag, t26."dc" AS dc, t26."rate" AS rate, t26."idx" AS idx, t26."lookback" AS lookback, t26."lockout" AS lockout, t26.dcid AS dcid, CASE WHEN t26."bdc" = 'F' THEN t26.s_fol WHEN t26."bdc" = 'P' THEN t26.s_pre ELSE t26.s_mf END AS sa, CASE WHEN t26."bdc" = 'F' THEN t28.t_fol WHEN t26."bdc" = 'P' THEN t28.t_pre ELSE t28.t_mf END AS ta, t28.t_beom AS tbeom, CASE WHEN date_part('month', CAST(t26."end_d" + to_days(1) AS DATE)) = date_part('month', t26."end_d") THEN 0 ELSE 1 END AS ceom
  FROM (
    SELECT *, t7.ci * 100000 + date_diff('day', DATE '2026-12-01', t7."end_d") AS t_key
    FROM (
      SELECT *, t2.ci * 100000 + date_diff('day', DATE '2026-12-01', t0."start_d") AS s_key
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
    JOIN (
      SELECT t24.akey AS s_k, t24.fol AS s_fol, t24.pre AS s_pre, t24.mf AS s_mf
      FROM __let2 AS t24
    ) AS t25 ON t7.s_key = t25.s_k
  ) AS t26
  JOIN (
    SELECT t27.akey AS t_k, t27.fol AS t_fol, t27.pre AS t_pre, t27.mf AS t_mf, t27.beom AS t_beom
    FROM __let2 AS t27
  ) AS t28 ON t26.t_key = t28.t_k), __let4 AS (SELECT *, CASE WHEN t46.paylag = 0 THEN CASE WHEN t46.bdc = 'F' THEN t48.p_fol WHEN t46.bdc = 'P' THEN t48.p_pre ELSE t48.p_mf END ELSE t50.pl END AS pay, CASE WHEN t46.dc = 'ACT_360' THEN (CAST(CAST(date_diff('day', t46.s, t46.e) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t46.dc = 'ACT_365F' THEN (CAST(CAST(date_diff('day', t46.s, t46.e) AS DOUBLE) AS DOUBLE) / 365.0E0) WHEN t46.dc = '30_360' THEN (CAST(CAST(360 * (date_part('year', t46.e) - date_part('year', t46.s)) + 30 * (date_part('month', t46.e) - date_part('month', t46.s)) + (CASE WHEN date_part('day', t46.e) = 31 AND CASE WHEN date_part('day', t46.s) = 31 THEN 30 ELSE date_part('day', t46.s) END = 30 THEN 30 ELSE date_part('day', t46.e) END - CASE WHEN date_part('day', t46.s) = 31 THEN 30 ELSE date_part('day', t46.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t46.dc = '30E_360' THEN (CAST(CAST(360 * (date_part('year', t46.e) - date_part('year', t46.s)) + 30 * (date_part('month', t46.e) - date_part('month', t46.s)) + (CASE WHEN date_part('day', t46.e) = 31 THEN 30 ELSE date_part('day', t46.e) END - CASE WHEN date_part('day', t46.s) = 31 THEN 30 ELSE date_part('day', t46.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) ELSE CAST(date_part('year', t46.e) - date_part('year', t46.s) - 1 AS DOUBLE) + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t46.s), 1, 1), make_date(date_part('year', t46.s) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', t46.s, make_date(date_part('year', t46.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t46.s), 1, 1), make_date(date_part('year', t46.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t46.e), 1, 1), make_date(date_part('year', t46.e) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', make_date(date_part('year', t46.e), 1, 1), t46.e) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t46.e), 1, 1), make_date(date_part('year', t46.e) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END END AS yf
  FROM (
    SELECT *, t45.pci * 100000 + date_diff('day', DATE '2026-12-01', t44.e) AS p_key
    FROM (
      SELECT t43.trade AS st, t43.leg AS sl, t43.sd AS s, t43.ed AS e
      FROM (
        SELECT t42.*, LEAD(t42.sd) OVER (PARTITION BY t42.trade, t42.leg ORDER BY t42.sd NULLS LAST) AS ed
        FROM (
          SELECT t39.trade AS trade, t39.leg AS leg, t39.sd AS sd
          FROM (
            SELECT *, CASE WHEN t36.bdc = 'F' THEN t36.r_fol WHEN t36.bdc = 'P' THEN t36.r_pre ELSE t36.r_mf END AS ra, CASE WHEN t36.eom = 1 AND t36.tbeom = 1 THEN CASE WHEN t36.bdc = 'F' THEN t38.q_fol WHEN t36.bdc = 'P' THEN t38.q_pre ELSE t38.q_mf END WHEN t36.bdc = 'F' THEN t36.r_fol WHEN t36.bdc = 'P' THEN t36.r_pre ELSE t36.r_mf END AS sd, MAX(t36.kk) OVER (PARTITION BY t36.trade, t36.leg) AS km
            FROM (
              SELECT *, t33.ci * 100000 + date_diff('day', DATE '2026-12-01', t33.re) AS q_key
              FROM (
                SELECT *, t32.k AS kk, CAST(t30.end_d + to_months(0 - t32.k * t30.months) AS DATE) AS r0, CASE WHEN t30.eom = 1 AND t30.ceom = 1 THEN CAST(CAST(CAST(date_trunc('month', CAST(t30.end_d + to_months(0 - t32.k * t30.months) AS DATE)) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) ELSE CAST(t30.end_d + to_months(0 - t32.k * t30.months) AS DATE) END AS rd, CAST(CAST(CAST(date_trunc('month', CASE WHEN t30.eom = 1 AND t30.ceom = 1 THEN CAST(CAST(CAST(date_trunc('month', CAST(t30.end_d + to_months(0 - t32.k * t30.months) AS DATE)) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) ELSE CAST(t30.end_d + to_months(0 - t32.k * t30.months) AS DATE) END) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) AS re, t30.ci * 100000 + date_diff('day', DATE '2026-12-01', CASE WHEN t30.eom = 1 AND t30.ceom = 1 THEN CAST(CAST(CAST(date_trunc('month', CAST(t30.end_d + to_months(0 - t32.k * t30.months) AS DATE)) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) ELSE CAST(t30.end_d + to_months(0 - t32.k * t30.months) AS DATE) END) AS r_key
                FROM (
                  SELECT t29.*, CAST(floor(CASE WHEN CAST(t29.months AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST((date_part('year', t29.end_d) - date_part('year', t29.start_d)) * 12 + (date_part('month', t29.end_d) - date_part('month', t29.start_d)) AS DOUBLE) AS DOUBLE) / CAST(CAST(t29.months AS DOUBLE) AS DOUBLE)) END) AS BIGINT) + 2 AS nk
                  FROM __let3 AS t29
                ) AS t30
                CROSS JOIN LATERAL (
                  SELECT UNNEST(range(1, t30.nk + 1)) AS k
                ) AS t32
                WHERE CASE WHEN t30.eom = 1 AND t30.ceom = 1 THEN CAST(CAST(CAST(date_trunc('month', CAST(t30.end_d + to_months(0 - t32.k * t30.months) AS DATE)) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) ELSE CAST(t30.end_d + to_months(0 - t32.k * t30.months) AS DATE) END >= t30.start_d
              ) AS t33
              JOIN (
                SELECT t34.akey AS r_k, t34.fol AS r_fol, t34.pre AS r_pre, t34.mf AS r_mf
                FROM __let2 AS t34
              ) AS t35 ON t33.r_key = t35.r_k
            ) AS t36
            JOIN (
              SELECT t37.akey AS q_k, t37.fol AS q_fol, t37.pre AS q_pre, t37.mf AS q_mf
              FROM __let2 AS t37
            ) AS t38 ON t36.q_key = t38.q_k
          ) AS t39
          WHERE t39.kk < t39.km OR (t39.ra IS DISTINCT FROM t39.sa)
          UNION ALL
          SELECT t40.trade AS trade, t40.leg AS leg, t40.ta AS sd
          FROM __let3 AS t40
          UNION ALL
          SELECT t41.trade AS trade, t41.leg AS leg, t41.sa AS sd
          FROM __let3 AS t41
        ) AS t42
        QUALIFY LEAD(t42.sd) OVER (PARTITION BY t42.trade, t42.leg ORDER BY t42.sd NULLS LAST) IS NOT NULL
      ) AS t43
    ) AS t44
    JOIN __let3 AS t45 ON t44.st = t45.trade AND t44.sl = t45.leg
  ) AS t46
  JOIN (
    SELECT t47.akey AS p_k, t47.bk AS p_bk, t47.fol AS p_fol, t47.pre AS p_pre, t47.mf AS p_mf
    FROM __let2 AS t47
  ) AS t48 ON t46.p_key = t48.p_k
  JOIN (
    SELECT t49.bkey AS pl_n, t49.bt AS pl
    FROM __let1 AS t49
  ) AS t50 ON t50.pl_n = t48.p_bk + t46.paylag), __let5 AS (SELECT t53."sid" AS sid
  FROM scen AS t53
  WHERE t53."scurve" = 'EUR_D' AND t53."spillar" = '1W'), __let6 AS (SELECT *, t82.z + t85."dz" AS zz, (CAST(CAST(date_diff('day', DATE '2026-12-21', t82.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) AS t, (t82.z + t85."dz") * (CAST(CAST(date_diff('day', DATE '2026-12-21', t82.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) AS y, LAG((CAST(CAST(date_diff('day', DATE '2026-12-21', t82.kd) AS DOUBLE) AS DOUBLE) / 365.0E0)) OVER (PARTITION BY t85."sid", t82.curve ORDER BY (CAST(CAST(date_diff('day', DATE '2026-12-21', t82.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) NULLS LAST) AS t0, LAG(t82.z + t85."dz") OVER (PARTITION BY t85."sid", t82.curve ORDER BY (CAST(CAST(date_diff('day', DATE '2026-12-21', t82.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) NULLS LAST) AS z0, LAG((t82.z + t85."dz") * (CAST(CAST(date_diff('day', DATE '2026-12-21', t82.kd) AS DOUBLE) AS DOUBLE) / 365.0E0)) OVER (PARTITION BY t85."sid", t82.curve ORDER BY (CAST(CAST(date_diff('day', DATE '2026-12-21', t82.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) NULLS LAST) AS y0, LEAD((CAST(CAST(date_diff('day', DATE '2026-12-21', t82.kd) AS DOUBLE) AS DOUBLE) / 365.0E0)) OVER (PARTITION BY t85."sid", t82.curve ORDER BY (CAST(CAST(date_diff('day', DATE '2026-12-21', t82.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) NULLS LAST) AS tn
  FROM (
    SELECT t80."curve" AS curve, t80."pillar" AS pillar, t80."kd" AS kd, t80."z" AS z
    FROM knots AS t80
    UNION ALL
    SELECT t81."curve" AS curve, t81."pillar" AS pillar, DATE '2026-12-21' AS kd, t81."z" AS z
    FROM knots AS t81
    WHERE t81."pillar" = '1W'
  ) AS t82
  JOIN (
    SELECT t83."curve" AS cc, t83."interp" AS interp, t83."extrap" AS extrap
    FROM curves AS t83
  ) AS t84 ON t82.curve = t84.cc
  JOIN scen AS t85 ON t82.curve = t85."scurve" AND t82.pillar = t85."spillar"), __let7 AS (SELECT t79.gkey AS gkey, exp(0.0E0 - CASE WHEN t88.kind = 'E' THEN t88.ya + t88.sl * (t79.t - t88.a) WHEN t88.interp = 'LINEAR_ZERO' THEN (t88.za + (t88.zb - t88.za) * CASE WHEN t88.b - t88.a = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t79.t - t88.a AS DOUBLE) / CAST(t88.b - t88.a AS DOUBLE)) END) * t79.t ELSE t88.ya + (t88.yb - t88.ya) * CASE WHEN t88.b - t88.a = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t79.t - t88.a AS DOUBLE) / CAST(t88.b - t88.a AS DOUBLE)) END END) AS df
  FROM (
    SELECT t76.sid AS gs, t75."curve" AS gc, (t76.sid * 10 + t75."cid") * 100000 + t78.k AS gkey, (CAST(CAST(t78.k AS DOUBLE) AS DOUBLE) / 365.0E0) AS t
    FROM curves AS t75
    JOIN __let5 AS t76 ON TRUE
    CROSS JOIN LATERAL (
      SELECT UNNEST(range(0, 8600)) AS k
    ) AS t78
  ) AS t79
  JOIN (
    SELECT t86."sid" AS ss, t86.curve AS sc, t86.interp AS interp, 'I' AS kind, t86.t0 AS a, t86.t AS b, t86.z0 AS za, t86.zz AS zb, t86.y0 AS ya, t86.y AS yb, 0.0E0 AS sl
    FROM __let6 AS t86
    WHERE t86.t0 IS NOT NULL
    UNION ALL
    SELECT t87."sid" AS ss, t87.curve AS sc, t87.interp AS interp, 'E' AS kind, t87.t AS a, 1000000.0E0 AS b, t87.zz AS za, t87.zz AS zb, t87.y AS ya, t87.y AS yb, CASE WHEN t87.extrap = 'FLAT_ZERO' THEN t87.zz WHEN t87.interp = 'LINEAR_ZERO' THEN t87.zz + t87.t * CASE WHEN t87.t - t87.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t87.zz - t87.z0 AS DOUBLE) / CAST(t87.t - t87.t0 AS DOUBLE)) END WHEN t87.t - t87.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t87.y - t87.y0 AS DOUBLE) / CAST(t87.t - t87.t0 AS DOUBLE)) END AS sl
    FROM __let6 AS t87
    WHERE t87.tn IS NULL
  ) AS t88 ON t79.gs = t88.ss AND t79.gc = t88.sc AND t79.t >= t88.a AND t79.t <= t88.b AND (t79.t > t88.a OR t88.a = 0.0E0)), __let8 AS (SELECT t108.st AS st, t108.sl AS sl, t108.s AS s, t108.e AS e, t108.dir AS dir, t108.pay AS pay, t108.dcid AS dcid, t108.pcid AS pcid, t108.notional AS notional, t108.rate AS rate, t108.yf AS yf, t108.lookback AS lookback, t108.lockout AS lockout, t108.os_bk AS os_bk, t108.n AS n, t108.ilo AS ilo, t108.ihi AS ihi, t110.v0 AS v0, t112.vt AS vt
  FROM (
    SELECT *, t107.oe_bk + 1 - t107.oe_biz - t105.os_bk AS n, CASE WHEN t105.lookback = 0 THEN t105.os_bk + (t107.oe_bk + 1 - t107.oe_biz - t105.os_bk - t105.lockout) ELSE t105.os_bk END AS ilo, t105.os_bk + (t107.oe_bk + 1 - t107.oe_biz - t105.os_bk - 1) AS ihi
    FROM (
      SELECT *, t102.ici * 100000 + date_diff('day', DATE '2026-12-01', t102.e) AS oe_key
      FROM (
        SELECT *, t101.ici * 100000 + date_diff('day', DATE '2026-12-01', t95.s) AS os_key
        FROM (
          SELECT *
          FROM __let4 AS t94
          WHERE t94.kind = 'OIS'
        ) AS t95
        JOIN (
          SELECT t96."idx" AS ix, t96."tenor" AS tenor, t98.ici AS ici, t96."ibdc" AS ibdc, t96."ieom" AS ieom, t100.pcid AS pcid
          FROM indices AS t96
          JOIN (
            SELECT t97."cal" AS ixc, t97."ci" AS ici
            FROM cals AS t97
          ) AS t98 ON t96."icl" = t98.ixc
          JOIN (
            SELECT t99."curve" AS ixp, t99."cid" AS pcid
            FROM curves AS t99
          ) AS t100 ON t96."pcurve" = t100.ixp
        ) AS t101 ON t95.idx = t101.ix
      ) AS t102
      JOIN (
        SELECT t103.akey AS os_k, t103.bk AS os_bk
        FROM __let2 AS t103
      ) AS t104 ON t102.os_key = t104.os_k
    ) AS t105
    JOIN (
      SELECT t106.akey AS oe_k, t106.bk AS oe_bk, t106.biz AS oe_biz
      FROM __let2 AS t106
    ) AS t107 ON t105.oe_key = t107.oe_k
  ) AS t108
  JOIN (
    SELECT t109.bkey AS v0_n, t109.bt AS v0
    FROM __let1 AS t109
  ) AS t110 ON t110.v0_n = t108.os_bk
  JOIN (
    SELECT t111.bkey AS vt_n, t111.bt AS vt
    FROM __let1 AS t111
  ) AS t112 ON t112.vt_n = t108.os_bk + (t108.n - t108.lockout))
SELECT t185.sid AS sid, t185.trade AS trade, SUM(t185.pv) AS npv
FROM (
  SELECT t147.sid AS sid, t147.trade AS trade, CAST(t147.dir AS DOUBLE) * t147.amount * t149.pd AS pv
  FROM (
    SELECT t146.sid AS sid, t146.trade AS trade, t146.dir AS dir, t146.amount AS amount, (t146.sid * 10 + t146.dcid) * 100000 + date_diff('day', DATE '2026-12-21', t146.pay) AS pd_key
    FROM (
      SELECT t54.sid AS sid, t52.trade AS trade, t52.dir AS dir, t52.pay AS pay, t52.dcid AS dcid, t52.amount AS amount
      FROM (
        SELECT t51.st AS trade, t51.dir AS dir, t51.pay AS pay, t51.dcid AS dcid, t51.notional * t51.rate * t51.yf AS amount
        FROM __let4 AS t51
        WHERE t51.kind = 'FIXED'
      ) AS t52
      JOIN __let5 AS t54 ON TRUE
      UNION ALL
      SELECT t91.sid AS sid, t91.trade AS trade, t91.dir AS dir, t91.pay AS pay, t91.dcid AS dcid, t91.notional * (CASE WHEN (CAST(CAST(date_diff('day', t91.v, t91.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t93.qm = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t91.qv AS DOUBLE) / CAST(t93.qm AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t91.v, t91.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END + t91.rate) * t91.yf AS amount
      FROM (
        SELECT *, (t74.sid * 10 + t74.pcid) * 100000 + date_diff('day', DATE '2026-12-21', t74.mat) AS qm_key
        FROM (
          SELECT *, (t73.sid * 10 + t72.pcid) * 100000 + date_diff('day', DATE '2026-12-21', t72.v) AS qv_key
          FROM (
            SELECT t69.st AS trade, t69.dir AS dir, t69.s AS s, t69.pay AS pay, t69.dcid AS dcid, t69.pcid AS pcid, t69.v AS v, CASE WHEN t69.ieom = 1 AND t69.j_beom = 1 THEN t71.m_eomb WHEN t69.ibdc = 'F' THEN t71.m_fol WHEN t69.ibdc = 'P' THEN t71.m_pre ELSE t71.m_mf END AS mat, t69.notional AS notional, t69.rate AS rate, t69.yf AS yf
            FROM (
              SELECT *, t66.ici * 100000 + date_diff('day', DATE '2026-12-01', t66.v3) AS m_key
              FROM (
                SELECT *, t65.i_fol AS v, CAST(t65.i_fol + to_months(t63.tenor) AS DATE) AS v3, t63.ici * 100000 + date_diff('day', DATE '2026-12-01', t65.i_fol) AS j_key
                FROM (
                  SELECT *, t62.ici * 100000 + date_diff('day', DATE '2026-12-01', t56.s) AS i_key
                  FROM (
                    SELECT *
                    FROM __let4 AS t55
                    WHERE t55.kind = 'IBOR'
                  ) AS t56
                  JOIN (
                    SELECT t57."idx" AS ix, t57."tenor" AS tenor, t59.ici AS ici, t57."ibdc" AS ibdc, t57."ieom" AS ieom, t61.pcid AS pcid
                    FROM indices AS t57
                    JOIN (
                      SELECT t58."cal" AS ixc, t58."ci" AS ici
                      FROM cals AS t58
                    ) AS t59 ON t57."icl" = t59.ixc
                    JOIN (
                      SELECT t60."curve" AS ixp, t60."cid" AS pcid
                      FROM curves AS t60
                    ) AS t61 ON t57."pcurve" = t61.ixp
                  ) AS t62 ON t56.idx = t62.ix
                ) AS t63
                JOIN (
                  SELECT t64.akey AS i_k, t64.fol AS i_fol
                  FROM __let2 AS t64
                ) AS t65 ON t63.i_key = t65.i_k
              ) AS t66
              JOIN (
                SELECT t67.akey AS j_k, t67.beom AS j_beom
                FROM __let2 AS t67
              ) AS t68 ON t66.j_key = t68.j_k
            ) AS t69
            JOIN (
              SELECT t70.akey AS m_k, t70.fol AS m_fol, t70.pre AS m_pre, t70.mf AS m_mf, t70.eomb AS m_eomb
              FROM __let2 AS t70
            ) AS t71 ON t69.m_key = t71.m_k
          ) AS t72
          JOIN __let5 AS t73 ON TRUE
        ) AS t74
        JOIN (
          SELECT t89.gkey AS qv_k, t89.df AS qv
          FROM __let7 AS t89
        ) AS t90 ON t74.qv_key = t90.qv_k
      ) AS t91
      JOIN (
        SELECT t92.gkey AS qm_k, t92.df AS qm
        FROM __let7 AS t92
      ) AS t93 ON t91.qm_key = t93.qm_k
      UNION ALL
      SELECT t121.sid AS sid, t121.st AS trade, t121.dir AS dir, t121.pay AS pay, t121.dcid AS dcid, t121.notional * (CASE WHEN (CAST(CAST(date_diff('day', t121.s, t121.e) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t121.tf * exp(CASE WHEN t145.gs IS NULL THEN 0.0E0 ELSE t145.gs END) - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t121.s, t121.e) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END + t121.rate) * t121.yf AS amount
      FROM (
        SELECT *, CASE WHEN t118.lookback = 0 THEN CASE WHEN t120.pt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t118.p0 AS DOUBLE) / CAST(t120.pt AS DOUBLE)) END ELSE 1.0E0 END AS tf
        FROM (
          SELECT *, (t115.sid * 10 + t115.pcid) * 100000 + date_diff('day', DATE '2026-12-21', t115.vt) AS pt_key
          FROM (
            SELECT *, (t114.sid * 10 + t113.pcid) * 100000 + date_diff('day', DATE '2026-12-21', t113.v0) AS p0_key
            FROM __let8 AS t113
            JOIN __let5 AS t114 ON TRUE
          ) AS t115
          JOIN (
            SELECT t116.gkey AS p0_k, t116.df AS p0
            FROM __let7 AS t116
          ) AS t117 ON t115.p0_key = t117.p0_k
        ) AS t118
        JOIN (
          SELECT t119.gkey AS pt_k, t119.df AS pt
          FROM __let7 AS t119
        ) AS t120 ON t118.pt_key = t120.pt_k
      ) AS t121
      LEFT OUTER JOIN (
        SELECT t141.sid AS gsid, t141.st AS gt, t141.sl AS gl, t141.s AS gss, SUM(CASE WHEN CAST(1.0E0 + CASE WHEN t141.be = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t143.pfn = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t141.pfd AS DOUBLE) / CAST(t143.pfn AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t141.be AS DOUBLE)) END * t141.al AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + CASE WHEN t141.be = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t143.pfn = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t141.pfd AS DOUBLE) / CAST(t143.pfn AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST(t141.be AS DOUBLE)) END * t141.al) END) AS gs
        FROM (
          SELECT *, (t138.sid * 10 + t138.pcid) * 100000 + date_diff('day', DATE '2026-12-21', t138.fn) AS pfn_key
          FROM (
            SELECT *, (t137.sid * 10 + t136.pcid) * 100000 + date_diff('day', DATE '2026-12-21', t136.fd) AS pfd_key
            FROM (
              SELECT t131.st AS st, t131.sl AS sl, t131.s AS s, t131.pcid AS pcid, t133.fd AS fd, t135.fn AS fn, (CAST(CAST(date_diff('day', CASE WHEN t131.i = 0 THEN t131.s ELSE t131.dv END, CASE WHEN t131.i + 1 = t131.n THEN t131.e ELSE t131.dn END) AS DOUBLE) AS DOUBLE) / 360.0E0) AS al, (CAST(CAST(date_diff('day', t133.fd, t135.fn) AS DOUBLE) AS DOUBLE) / 360.0E0) AS be
              FROM (
                SELECT *, t128.os_bk + CASE WHEN t128.i < t128.n - 1 - t128.lockout THEN t128.i ELSE t128.n - 1 - t128.lockout END - t128.lookback AS fi
                FROM (
                  SELECT *, t125.di - t125.os_bk AS i
                  FROM (
                    SELECT *, t124.dd AS di
                    FROM __let8 AS t122
                    CROSS JOIN LATERAL (
                      SELECT UNNEST(range(CAST(floor(CAST(t122.ilo AS DOUBLE)) AS BIGINT), CAST(floor(CAST(t122.ihi AS DOUBLE)) AS BIGINT) + 1)) AS dd
                    ) AS t124
                  ) AS t125
                  JOIN (
                    SELECT t126.bkey AS dv_n, t126.bt AS dv
                    FROM __let1 AS t126
                  ) AS t127 ON t127.dv_n = t125.di
                ) AS t128
                JOIN (
                  SELECT t129.bkey AS dn_n, t129.bt AS dn
                  FROM __let1 AS t129
                ) AS t130 ON t130.dn_n = t128.di + 1
              ) AS t131
              JOIN (
                SELECT t132.bkey AS fd_n, t132.bt AS fd
                FROM __let1 AS t132
              ) AS t133 ON t133.fd_n = t131.fi
              JOIN (
                SELECT t134.bkey AS fn_n, t134.bt AS fn
                FROM __let1 AS t134
              ) AS t135 ON t135.fn_n = t131.fi + 1
            ) AS t136
            JOIN __let5 AS t137 ON TRUE
          ) AS t138
          JOIN (
            SELECT t139.gkey AS pfd_k, t139.df AS pfd
            FROM __let7 AS t139
          ) AS t140 ON t138.pfd_key = t140.pfd_k
        ) AS t141
        JOIN (
          SELECT t142.gkey AS pfn_k, t142.df AS pfn
          FROM __let7 AS t142
        ) AS t143 ON t141.pfn_key = t143.pfn_k
        GROUP BY t141.sid, t141.st, t141.sl, t141.s
      ) AS t145 ON t121.sid = t145.gsid AND t121.st = t145.gt AND t121.sl = t145.gl AND t121.s = t145.gss
    ) AS t146
    WHERE t146.pay > DATE '2026-12-21'
  ) AS t147
  JOIN (
    SELECT t148.gkey AS pd_k, t148.df AS pd
    FROM __let7 AS t148
  ) AS t149 ON t147.pd_key = t149.pd_k
  UNION ALL
  SELECT t171.sid AS sid, t171.trade AS trade, CASE WHEN 1.0E0 + CASE WHEN (CAST(CAST(date_diff('day', t171.fv, t171.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t171.qm = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t171.qv AS DOUBLE) / CAST(t171.qm AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t171.fv, t171.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END * (CAST(CAST(date_diff('day', t171.fv, t171.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t171.notional * CAST(t171.dir AS DOUBLE) * (CASE WHEN (CAST(CAST(date_diff('day', t171.fv, t171.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t171.qm = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t171.qv AS DOUBLE) / CAST(t171.qm AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t171.fv, t171.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END - t171.k) * (CAST(CAST(date_diff('day', t171.fv, t171.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE) / CAST(1.0E0 + CASE WHEN (CAST(CAST(date_diff('day', t171.fv, t171.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t171.qm = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t171.qv AS DOUBLE) / CAST(t171.qm AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t171.fv, t171.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END * (CAST(CAST(date_diff('day', t171.fv, t171.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END * t173.qd AS pv
  FROM (
    SELECT *, (t168.sid * 10 + t168.dcid) * 100000 + date_diff('day', DATE '2026-12-21', t168.fv) AS qd_key
    FROM (
      SELECT *, (t165.sid * 10 + t165.pcid) * 100000 + date_diff('day', DATE '2026-12-21', t165.mat) AS qm_key
      FROM (
        SELECT *, (t164.sid * 10 + t163.pcid) * 100000 + date_diff('day', DATE '2026-12-21', t163.fv) AS qv_key
        FROM (
          SELECT t160."trade" AS trade, t160."fv" AS fv, CASE WHEN t160.ibdc = 'F' THEN t162.fz_fol WHEN t160.ibdc = 'P' THEN t162.fz_pre ELSE t162.fz_mf END AS mat, t160."k" AS k, t160."notional" AS notional, t160."dir" AS dir, t160.pcid AS pcid, t160.dcid AS dcid
          FROM (
            SELECT *, t157.ici * 100000 + date_diff('day', DATE '2026-12-01', t157."fm") AS fz_key
            FROM (
              SELECT *, 'EUR' AS ccy
              FROM fras AS t150
              JOIN (
                SELECT t151."idx" AS ix, t151."tenor" AS tenor, t153.ici AS ici, t151."ibdc" AS ibdc, t151."ieom" AS ieom, t155.pcid AS pcid
                FROM indices AS t151
                JOIN (
                  SELECT t152."cal" AS ixc, t152."ci" AS ici
                  FROM cals AS t152
                ) AS t153 ON t151."icl" = t153.ixc
                JOIN (
                  SELECT t154."curve" AS ixp, t154."cid" AS pcid
                  FROM curves AS t154
                ) AS t155 ON t151."pcurve" = t155.ixp
              ) AS t156 ON t150."fidx" = t156.ix
            ) AS t157
            JOIN (
              SELECT t158."curve" AS dcn, t158."cid" AS dcid
              FROM curves AS t158
            ) AS t159 ON t159.dcn = CASE WHEN t157.ccy = 'EUR' THEN 'EUR_D' ELSE 'USD_D' END
          ) AS t160
          JOIN (
            SELECT t161.akey AS fz_k, t161.fol AS fz_fol, t161.pre AS fz_pre, t161.mf AS fz_mf
            FROM __let2 AS t161
          ) AS t162 ON t160.fz_key = t162.fz_k
        ) AS t163
        JOIN __let5 AS t164 ON TRUE
      ) AS t165
      JOIN (
        SELECT t166.gkey AS qv_k, t166.df AS qv
        FROM __let7 AS t166
      ) AS t167 ON t165.qv_key = t167.qv_k
    ) AS t168
    JOIN (
      SELECT t169.gkey AS qm_k, t169.df AS qm
      FROM __let7 AS t169
    ) AS t170 ON t168.qm_key = t170.qm_k
  ) AS t171
  JOIN (
    SELECT t172.gkey AS qd_k, t172.df AS qd
    FROM __let7 AS t172
  ) AS t173 ON t171.qd_key = t173.qd_k
  UNION ALL
  SELECT t182.sid AS sid, t182.trade AS trade, t182.notional * ((1.0E0 + t182.k * (CAST(CAST(date_diff('day', t182.ds, t182.de) AS DOUBLE) AS DOUBLE) / 360.0E0)) * t184.qe) - t182.notional * t182.qs AS pv
  FROM (
    SELECT *, (t179.sid * 10 + t179.dcid) * 100000 + date_diff('day', DATE '2026-12-21', t179.de) AS qe_key
    FROM (
      SELECT *, (t178.sid * 10 + t177.dcid) * 100000 + date_diff('day', DATE '2026-12-21', t177.ds) AS qs_key
      FROM (
        SELECT t174."trade" AS trade, t174."notional" AS notional, t174."ds" AS ds, t174."de" AS de, t174."k" AS k, t176.dcid AS dcid
        FROM deposits AS t174
        JOIN (
          SELECT t175."curve" AS dcn, t175."cid" AS dcid
          FROM curves AS t175
        ) AS t176 ON t176.dcn = CASE WHEN t174."ccy" = 'EUR' THEN 'EUR_D' ELSE 'USD_D' END
      ) AS t177
      JOIN __let5 AS t178 ON TRUE
    ) AS t179
    JOIN (
      SELECT t180.gkey AS qs_k, t180.df AS qs
      FROM __let7 AS t180
    ) AS t181 ON t179.qs_key = t181.qs_k
  ) AS t182
  JOIN (
    SELECT t183.gkey AS qe_k, t183.df AS qe
    FROM __let7 AS t183
  ) AS t184 ON t182.qe_key = t184.qe_k
) AS t185
GROUP BY t185.sid, t185.trade
ORDER BY t185.sid NULLS LAST, t185.trade NULLS LAST