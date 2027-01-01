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
  ) AS t50 ON t50.pl_n = t48.p_bk + t46.paylag), __let5 AS (SELECT *, (CAST(CAST(date_diff('day', DATE '2026-12-21', t76.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) AS t, t76.z * (CAST(CAST(date_diff('day', DATE '2026-12-21', t76.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) AS y, LAG((CAST(CAST(date_diff('day', DATE '2026-12-21', t76.kd) AS DOUBLE) AS DOUBLE) / 365.0E0)) OVER (PARTITION BY t76.curve ORDER BY (CAST(CAST(date_diff('day', DATE '2026-12-21', t76.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) NULLS LAST) AS t0, LAG(t76.z) OVER (PARTITION BY t76.curve ORDER BY (CAST(CAST(date_diff('day', DATE '2026-12-21', t76.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) NULLS LAST) AS z0, LAG(t76.z * (CAST(CAST(date_diff('day', DATE '2026-12-21', t76.kd) AS DOUBLE) AS DOUBLE) / 365.0E0)) OVER (PARTITION BY t76.curve ORDER BY (CAST(CAST(date_diff('day', DATE '2026-12-21', t76.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) NULLS LAST) AS y0, LEAD((CAST(CAST(date_diff('day', DATE '2026-12-21', t76.kd) AS DOUBLE) AS DOUBLE) / 365.0E0)) OVER (PARTITION BY t76.curve ORDER BY (CAST(CAST(date_diff('day', DATE '2026-12-21', t76.kd) AS DOUBLE) AS DOUBLE) / 365.0E0) NULLS LAST) AS tn
  FROM (
    SELECT t74."curve" AS curve, t74."kd" AS kd, t74."z" AS z
    FROM knots AS t74
    UNION ALL
    SELECT t75."curve" AS curve, DATE '2026-12-21' AS kd, t75."z" AS z
    FROM knots AS t75
    WHERE t75."pillar" = '1W'
  ) AS t76
  JOIN (
    SELECT t77."curve" AS cc, t77."interp" AS interp, t77."extrap" AS extrap
    FROM curves AS t77
  ) AS t78 ON t76.curve = t78.cc), __let6 AS (SELECT t73.gkey AS gkey, exp(0.0E0 - CASE WHEN t81.kind = 'E' THEN t81.ya + t81.sl * (t73.t - t81.a) WHEN t81.interp = 'LINEAR_ZERO' THEN (t81.za + (t81.zb - t81.za) * CASE WHEN t81.b - t81.a = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t73.t - t81.a AS DOUBLE) / CAST(t81.b - t81.a AS DOUBLE)) END) * t73.t ELSE t81.ya + (t81.yb - t81.ya) * CASE WHEN t81.b - t81.a = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t73.t - t81.a AS DOUBLE) / CAST(t81.b - t81.a AS DOUBLE)) END END) AS df
  FROM (
    SELECT t70."curve" AS gc, t70."cid" * 100000 + t72.k AS gkey, (CAST(CAST(t72.k AS DOUBLE) AS DOUBLE) / 365.0E0) AS t
    FROM curves AS t70
    CROSS JOIN LATERAL (
      SELECT UNNEST(range(0, 8600)) AS k
    ) AS t72
  ) AS t73
  JOIN (
    SELECT t79.curve AS sc, t79.interp AS interp, 'I' AS kind, t79.t0 AS a, t79.t AS b, t79.z0 AS za, t79.z AS zb, t79.y0 AS ya, t79.y AS yb, 0.0E0 AS sl
    FROM __let5 AS t79
    WHERE t79.t0 IS NOT NULL
    UNION ALL
    SELECT t80.curve AS sc, t80.interp AS interp, 'E' AS kind, t80.t AS a, 1000000.0E0 AS b, t80.z AS za, t80.z AS zb, t80.y AS ya, t80.y AS yb, CASE WHEN t80.extrap = 'FLAT_ZERO' THEN t80.z WHEN t80.interp = 'LINEAR_ZERO' THEN t80.z + t80.t * CASE WHEN t80.t - t80.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t80.z - t80.z0 AS DOUBLE) / CAST(t80.t - t80.t0 AS DOUBLE)) END WHEN t80.t - t80.t0 = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t80.y - t80.y0 AS DOUBLE) / CAST(t80.t - t80.t0 AS DOUBLE)) END AS sl
    FROM __let5 AS t80
    WHERE t80.tn IS NULL
  ) AS t81 ON t73.gc = t81.sc AND t73.t >= t81.a AND t73.t <= t81.b AND (t73.t > t81.a OR t81.a = 0.0E0)), __let7 AS (SELECT *, CASE WHEN t109.lookback = 0 THEN CASE WHEN t111.pt = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t109.p0 AS DOUBLE) / CAST(t111.pt AS DOUBLE)) END ELSE 1.0E0 END AS tf
  FROM (
    SELECT *, t106.pcid * 100000 + date_diff('day', DATE '2026-12-21', t106.vt) AS pt_key
    FROM (
      SELECT *, t101.pcid * 100000 + date_diff('day', DATE '2026-12-21', t103.v0) AS p0_key
      FROM (
        SELECT *, t100.oe_bk + 1 - t100.oe_biz - t98.os_bk AS n, CASE WHEN t98.lookback = 0 THEN t98.os_bk + (t100.oe_bk + 1 - t100.oe_biz - t98.os_bk - t98.lockout) ELSE t98.os_bk END AS ilo, t98.os_bk + (t100.oe_bk + 1 - t100.oe_biz - t98.os_bk - 1) AS ihi
        FROM (
          SELECT *, t95.ici * 100000 + date_diff('day', DATE '2026-12-01', t95.e) AS oe_key
          FROM (
            SELECT *, t94.ici * 100000 + date_diff('day', DATE '2026-12-01', t88.s) AS os_key
            FROM (
              SELECT *
              FROM __let4 AS t87
              WHERE t87.kind = 'OIS'
            ) AS t88
            JOIN (
              SELECT t89."idx" AS ix, t89."tenor" AS tenor, t91.ici AS ici, t89."ibdc" AS ibdc, t89."ieom" AS ieom, t93.pcid AS pcid
              FROM indices AS t89
              JOIN (
                SELECT t90."cal" AS ixc, t90."ci" AS ici
                FROM cals AS t90
              ) AS t91 ON t89."icl" = t91.ixc
              JOIN (
                SELECT t92."curve" AS ixp, t92."cid" AS pcid
                FROM curves AS t92
              ) AS t93 ON t89."pcurve" = t93.ixp
            ) AS t94 ON t88.idx = t94.ix
          ) AS t95
          JOIN (
            SELECT t96.akey AS os_k, t96.bk AS os_bk
            FROM __let2 AS t96
          ) AS t97 ON t95.os_key = t97.os_k
        ) AS t98
        JOIN (
          SELECT t99.akey AS oe_k, t99.bk AS oe_bk, t99.biz AS oe_biz
          FROM __let2 AS t99
        ) AS t100 ON t98.oe_key = t100.oe_k
      ) AS t101
      JOIN (
        SELECT t102.bkey AS v0_n, t102.bt AS v0
        FROM __let1 AS t102
      ) AS t103 ON t103.v0_n = t101.os_bk
      JOIN (
        SELECT t104.bkey AS vt_n, t104.bt AS vt
        FROM __let1 AS t104
      ) AS t105 ON t105.vt_n = t101.os_bk + (t101.n - t101.lockout)
    ) AS t106
    JOIN (
      SELECT t107.gkey AS p0_k, t107.df AS p0
      FROM __let6 AS t107
    ) AS t108 ON t106.p0_key = t108.p0_k
  ) AS t109
  JOIN (
    SELECT t110.gkey AS pt_k, t110.df AS pt
    FROM __let6 AS t110
  ) AS t111 ON t109.pt_key = t111.pt_k)
SELECT t170.trade AS trade, SUM(t170.pv) AS npv
FROM (
  SELECT t136.trade AS trade, CAST(t136.dir AS DOUBLE) * t136.amount * t138.pd AS pv
  FROM (
    SELECT t135.trade AS trade, t135.dir AS dir, t135.amount AS amount, t135.dcid * 100000 + date_diff('day', DATE '2026-12-21', t135.pay) AS pd_key
    FROM (
      SELECT t51.st AS trade, t51.dir AS dir, t51.pay AS pay, t51.dcid AS dcid, t51.notional * t51.rate * t51.yf AS amount
      FROM __let4 AS t51
      WHERE t51.kind = 'FIXED'
      UNION ALL
      SELECT t84.st AS trade, t84.dir AS dir, t84.pay AS pay, t84.dcid AS dcid, t84.notional * (CASE WHEN (CAST(CAST(date_diff('day', t84.v, t84.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t86.qm = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t84.qv AS DOUBLE) / CAST(t86.qm AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t84.v, t84.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END + t84.rate) * t84.yf AS amount
      FROM (
        SELECT *, t69.pcid * 100000 + date_diff('day', DATE '2026-12-21', t69.mat) AS qm_key
        FROM (
          SELECT *, CASE WHEN t66.ieom = 1 AND t66.j_beom = 1 THEN t68.m_eomb WHEN t66.ibdc = 'F' THEN t68.m_fol WHEN t66.ibdc = 'P' THEN t68.m_pre ELSE t68.m_mf END AS mat, t66.pcid * 100000 + date_diff('day', DATE '2026-12-21', t66.v) AS qv_key
          FROM (
            SELECT *, t63.ici * 100000 + date_diff('day', DATE '2026-12-01', t63.v3) AS m_key
            FROM (
              SELECT *, t62.i_fol AS v, CAST(t62.i_fol + to_months(t60.tenor) AS DATE) AS v3, t60.ici * 100000 + date_diff('day', DATE '2026-12-01', t62.i_fol) AS j_key
              FROM (
                SELECT *, t59.ici * 100000 + date_diff('day', DATE '2026-12-01', t53.s) AS i_key
                FROM (
                  SELECT *
                  FROM __let4 AS t52
                  WHERE t52.kind = 'IBOR'
                ) AS t53
                JOIN (
                  SELECT t54."idx" AS ix, t54."tenor" AS tenor, t56.ici AS ici, t54."ibdc" AS ibdc, t54."ieom" AS ieom, t58.pcid AS pcid
                  FROM indices AS t54
                  JOIN (
                    SELECT t55."cal" AS ixc, t55."ci" AS ici
                    FROM cals AS t55
                  ) AS t56 ON t54."icl" = t56.ixc
                  JOIN (
                    SELECT t57."curve" AS ixp, t57."cid" AS pcid
                    FROM curves AS t57
                  ) AS t58 ON t54."pcurve" = t58.ixp
                ) AS t59 ON t53.idx = t59.ix
              ) AS t60
              JOIN (
                SELECT t61.akey AS i_k, t61.fol AS i_fol
                FROM __let2 AS t61
              ) AS t62 ON t60.i_key = t62.i_k
            ) AS t63
            JOIN (
              SELECT t64.akey AS j_k, t64.beom AS j_beom
              FROM __let2 AS t64
            ) AS t65 ON t63.j_key = t65.j_k
          ) AS t66
          JOIN (
            SELECT t67.akey AS m_k, t67.fol AS m_fol, t67.pre AS m_pre, t67.mf AS m_mf, t67.eomb AS m_eomb
            FROM __let2 AS t67
          ) AS t68 ON t66.m_key = t68.m_k
        ) AS t69
        JOIN (
          SELECT t82.gkey AS qv_k, t82.df AS qv
          FROM __let6 AS t82
        ) AS t83 ON t69.qv_key = t83.qv_k
      ) AS t84
      JOIN (
        SELECT t85.gkey AS qm_k, t85.df AS qm
        FROM __let6 AS t85
      ) AS t86 ON t84.qm_key = t86.qm_k
      UNION ALL
      SELECT t112.st AS trade, t112.dir AS dir, t112.pay AS pay, t112.dcid AS dcid, t112.notional * (CASE WHEN (CAST(CAST(date_diff('day', t112.s, t112.e) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t112.tf * exp(CASE WHEN t134.gs IS NULL THEN 0.0E0 ELSE t134.gs END) - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t112.s, t112.e) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END + t112.rate) * t112.yf AS amount
      FROM __let7 AS t112
      LEFT OUTER JOIN (
        SELECT t130.st AS gt, t130.sl AS gl, t130.s AS gss, SUM(CASE WHEN CAST(1.0E0 + CASE WHEN (CAST(CAST(date_diff('day', t130.fd, t130.fn) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t132.pfn = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t130.pfd AS DOUBLE) / CAST(t132.pfn AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t130.fd, t130.fn) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END * (CAST(CAST(date_diff('day', CASE WHEN t130.i = 0 THEN t130.s ELSE t130.dv END, CASE WHEN t130.i + 1 = t130.n THEN t130.e ELSE t130.dn END) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE) <= 0 THEN error(chr(31) || ('LG#2') || chr(31)) ELSE ln(1.0E0 + CASE WHEN (CAST(CAST(date_diff('day', t130.fd, t130.fn) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t132.pfn = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t130.pfd AS DOUBLE) / CAST(t132.pfn AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t130.fd, t130.fn) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END * (CAST(CAST(date_diff('day', CASE WHEN t130.i = 0 THEN t130.s ELSE t130.dv END, CASE WHEN t130.i + 1 = t130.n THEN t130.e ELSE t130.dn END) AS DOUBLE) AS DOUBLE) / 360.0E0)) END) AS gs
        FROM (
          SELECT *, t127.pcid * 100000 + date_diff('day', DATE '2026-12-21', t127.fn) AS pfn_key
          FROM (
            SELECT *, t122.pcid * 100000 + date_diff('day', DATE '2026-12-21', t124.fd) AS pfd_key
            FROM (
              SELECT *, t119.os_bk + CASE WHEN t119.i < t119.n - 1 - t119.lockout THEN t119.i ELSE t119.n - 1 - t119.lockout END - t119.lookback AS fi
              FROM (
                SELECT *, t116.di - t116.os_bk AS i
                FROM (
                  SELECT *, t115.dd AS di
                  FROM __let7 AS t113
                  CROSS JOIN LATERAL (
                    SELECT UNNEST(range(CAST(floor(CAST(t113.ilo AS DOUBLE)) AS BIGINT), CAST(floor(CAST(t113.ihi AS DOUBLE)) AS BIGINT) + 1)) AS dd
                  ) AS t115
                ) AS t116
                JOIN (
                  SELECT t117.bkey AS dv_n, t117.bt AS dv
                  FROM __let1 AS t117
                ) AS t118 ON t118.dv_n = t116.di
              ) AS t119
              JOIN (
                SELECT t120.bkey AS dn_n, t120.bt AS dn
                FROM __let1 AS t120
              ) AS t121 ON t121.dn_n = t119.di + 1
            ) AS t122
            JOIN (
              SELECT t123.bkey AS fd_n, t123.bt AS fd
              FROM __let1 AS t123
            ) AS t124 ON t124.fd_n = t122.fi
            JOIN (
              SELECT t125.bkey AS fn_n, t125.bt AS fn
              FROM __let1 AS t125
            ) AS t126 ON t126.fn_n = t122.fi + 1
          ) AS t127
          JOIN (
            SELECT t128.gkey AS pfd_k, t128.df AS pfd
            FROM __let6 AS t128
          ) AS t129 ON t127.pfd_key = t129.pfd_k
        ) AS t130
        JOIN (
          SELECT t131.gkey AS pfn_k, t131.df AS pfn
          FROM __let6 AS t131
        ) AS t132 ON t130.pfn_key = t132.pfn_k
        GROUP BY t130.st, t130.sl, t130.s
      ) AS t134 ON t112.st = t134.gt AND t112.sl = t134.gl AND t112.s = t134.gss
    ) AS t135
    WHERE t135.pay > DATE '2026-12-21'
  ) AS t136
  JOIN (
    SELECT t137.gkey AS pd_k, t137.df AS pd
    FROM __let6 AS t137
  ) AS t138 ON t136.pd_key = t138.pd_k
  UNION ALL
  SELECT t158."trade" AS trade, CASE WHEN 1.0E0 + CASE WHEN (CAST(CAST(date_diff('day', t158."fv", t158.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t158.qm = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t158.qv AS DOUBLE) / CAST(t158.qm AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t158."fv", t158.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END * (CAST(CAST(date_diff('day', t158."fv", t158.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t158."notional" * CAST(t158."dir" AS DOUBLE) * (CASE WHEN (CAST(CAST(date_diff('day', t158."fv", t158.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t158.qm = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t158.qv AS DOUBLE) / CAST(t158.qm AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t158."fv", t158.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END - t158."k") * (CAST(CAST(date_diff('day', t158."fv", t158.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE) / CAST(1.0E0 + CASE WHEN (CAST(CAST(date_diff('day', t158."fv", t158.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CASE WHEN t158.qm = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t158.qv AS DOUBLE) / CAST(t158.qm AS DOUBLE)) END - 1.0E0 AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t158."fv", t158.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END * (CAST(CAST(date_diff('day', t158."fv", t158.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END * t160.qd AS pv
  FROM (
    SELECT *, t155.dcid * 100000 + date_diff('day', DATE '2026-12-21', t155."fv") AS qd_key
    FROM (
      SELECT *, t152.pcid * 100000 + date_diff('day', DATE '2026-12-21', t152.mat) AS qm_key
      FROM (
        SELECT *, CASE WHEN t149.ibdc = 'F' THEN t151.fz_fol WHEN t149.ibdc = 'P' THEN t151.fz_pre ELSE t151.fz_mf END AS mat, t149.pcid * 100000 + date_diff('day', DATE '2026-12-21', t149."fv") AS qv_key
        FROM (
          SELECT *, t146.ici * 100000 + date_diff('day', DATE '2026-12-01', t146."fm") AS fz_key
          FROM (
            SELECT *, 'EUR' AS ccy
            FROM fras AS t139
            JOIN (
              SELECT t140."idx" AS ix, t140."tenor" AS tenor, t142.ici AS ici, t140."ibdc" AS ibdc, t140."ieom" AS ieom, t144.pcid AS pcid
              FROM indices AS t140
              JOIN (
                SELECT t141."cal" AS ixc, t141."ci" AS ici
                FROM cals AS t141
              ) AS t142 ON t140."icl" = t142.ixc
              JOIN (
                SELECT t143."curve" AS ixp, t143."cid" AS pcid
                FROM curves AS t143
              ) AS t144 ON t140."pcurve" = t144.ixp
            ) AS t145 ON t139."fidx" = t145.ix
          ) AS t146
          JOIN (
            SELECT t147."curve" AS dcn, t147."cid" AS dcid
            FROM curves AS t147
          ) AS t148 ON t148.dcn = CASE WHEN t146.ccy = 'EUR' THEN 'EUR_D' ELSE 'USD_D' END
        ) AS t149
        JOIN (
          SELECT t150.akey AS fz_k, t150.fol AS fz_fol, t150.pre AS fz_pre, t150.mf AS fz_mf
          FROM __let2 AS t150
        ) AS t151 ON t149.fz_key = t151.fz_k
      ) AS t152
      JOIN (
        SELECT t153.gkey AS qv_k, t153.df AS qv
        FROM __let6 AS t153
      ) AS t154 ON t152.qv_key = t154.qv_k
    ) AS t155
    JOIN (
      SELECT t156.gkey AS qm_k, t156.df AS qm
      FROM __let6 AS t156
    ) AS t157 ON t155.qm_key = t157.qm_k
  ) AS t158
  JOIN (
    SELECT t159.gkey AS qd_k, t159.df AS qd
    FROM __let6 AS t159
  ) AS t160 ON t158.qd_key = t160.qd_k
  UNION ALL
  SELECT t167."trade" AS trade, t167."notional" * ((1.0E0 + t167."k" * (CAST(CAST(date_diff('day', t167."ds", t167."de") AS DOUBLE) AS DOUBLE) / 360.0E0)) * t169.qe) - t167."notional" * t167.qs AS pv
  FROM (
    SELECT *, t164.dcid * 100000 + date_diff('day', DATE '2026-12-21', t164."de") AS qe_key
    FROM (
      SELECT *, t163.dcid * 100000 + date_diff('day', DATE '2026-12-21', t161."ds") AS qs_key
      FROM deposits AS t161
      JOIN (
        SELECT t162."curve" AS dcn, t162."cid" AS dcid
        FROM curves AS t162
      ) AS t163 ON t163.dcn = CASE WHEN t161."ccy" = 'EUR' THEN 'EUR_D' ELSE 'USD_D' END
    ) AS t164
    JOIN (
      SELECT t165.gkey AS qs_k, t165.df AS qs
      FROM __let6 AS t165
    ) AS t166 ON t164.qs_key = t166.qs_k
  ) AS t167
  JOIN (
    SELECT t168.gkey AS qe_k, t168.df AS qe
    FROM __let6 AS t168
  ) AS t169 ON t167.qe_key = t169.qe_k
) AS t170
GROUP BY t170.trade
ORDER BY t170.trade NULLS LAST