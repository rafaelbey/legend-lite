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
  WHERE t17.biz = 1), __let2 AS (SELECT t24.dk AS akey, t24.bk AS bk, t24.fol AS fol, t24.pre AS pre, CASE WHEN date_part('month', t24.fol) = date_part('month', t24.d) THEN t24.fol ELSE t24.pre END AS mf, t24.eomb AS eomb, CASE WHEN t24.nf IS NULL THEN 0 WHEN date_part('month', t24.nf) = date_part('month', t24.d) THEN 0 ELSE 1 END AS beom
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
  ) AS t24), __let3 AS (SELECT t27."trade" AS trade, t27."leg" AS leg, t27."dir" AS dir, t27."kind" AS kind, t27."ccy" AS ccy, t27."notional" AS notional, t27."start_d" AS start_d, t27."end_d" AS end_d, t27."months" AS months, t27.ci AS ci, t27."bdc" AS bdc, t27."eom" AS eom, t27.pci AS pci, t27."paylag" AS paylag, t27."dc" AS dc, t27."rate" AS rate, t27."idx" AS idx, t27."lookback" AS lookback, t27."lockout" AS lockout, t27.dcid AS dcid, CASE WHEN t27."bdc" = 'F' THEN t27.s_fol WHEN t27."bdc" = 'P' THEN t27.s_pre ELSE t27.s_mf END AS sa, CASE WHEN t27."bdc" = 'F' THEN t29.t_fol WHEN t27."bdc" = 'P' THEN t29.t_pre ELSE t29.t_mf END AS ta, t29.t_beom AS tbeom, CASE WHEN date_part('month', CAST(t27."end_d" + to_days(1) AS DATE)) = date_part('month', t27."end_d") THEN 0 ELSE 1 END AS ceom
  FROM (
    SELECT *, t8.ci * 100000 + date_diff('day', DATE '2026-12-01', t8."end_d") AS t_key
    FROM (
      SELECT *, t3.ci * 100000 + date_diff('day', DATE '2026-12-01', t1."start_d") AS s_key
      FROM (
        SELECT *
        FROM legs AS t0
        WHERE t0."trade" > 1000
      ) AS t1
      JOIN (
        SELECT t2."cal" AS lc1, t2."ci" AS ci
        FROM cals AS t2
      ) AS t3 ON t1."cal" = t3.lc1
      JOIN (
        SELECT t4."cal" AS lc2, t4."ci" AS pci
        FROM cals AS t4
      ) AS t5 ON t1."paycal" = t5.lc2
      JOIN (
        SELECT t6."curve" AS dcn, t6."cid" AS dcid
        FROM curves AS t6
      ) AS t7 ON t7.dcn = CASE WHEN t1."ccy" = 'EUR' THEN 'EUR_D' ELSE 'USD_D' END
    ) AS t8
    JOIN (
      SELECT t25.akey AS s_k, t25.fol AS s_fol, t25.pre AS s_pre, t25.mf AS s_mf
      FROM __let2 AS t25
    ) AS t26 ON t8.s_key = t26.s_k
  ) AS t27
  JOIN (
    SELECT t28.akey AS t_k, t28.fol AS t_fol, t28.pre AS t_pre, t28.mf AS t_mf, t28.beom AS t_beom
    FROM __let2 AS t28
  ) AS t29 ON t27.t_key = t29.t_k), __let4 AS (SELECT t53."curve" AS icurve, t53."k" AS ik, t53."kind" AS ikind, t53."trade" AS itrade, t53."label" AS ilabel
  FROM cinst AS t53), __let5 AS (SELECT t54.icurve AS curve, t54.ik AS k, t54.ikind AS ikind, t52.kind AS kind, t52.s AS s, t52.e AS e, t52.pay AS pay, t52.yf AS yf, t52.idx AS idx
  FROM (
    SELECT *, CASE WHEN t47.paylag = 0 THEN CASE WHEN t47.bdc = 'F' THEN t49.p_fol WHEN t47.bdc = 'P' THEN t49.p_pre ELSE t49.p_mf END ELSE t51.pl END AS pay, CASE WHEN t47.dc = 'ACT_360' THEN (CAST(CAST(date_diff('day', t47.s, t47.e) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t47.dc = 'ACT_365F' THEN (CAST(CAST(date_diff('day', t47.s, t47.e) AS DOUBLE) AS DOUBLE) / 365.0E0) WHEN t47.dc = '30_360' THEN (CAST(CAST(360 * (date_part('year', t47.e) - date_part('year', t47.s)) + 30 * (date_part('month', t47.e) - date_part('month', t47.s)) + (CASE WHEN date_part('day', t47.e) = 31 AND CASE WHEN date_part('day', t47.s) = 31 THEN 30 ELSE date_part('day', t47.s) END = 30 THEN 30 ELSE date_part('day', t47.e) END - CASE WHEN date_part('day', t47.s) = 31 THEN 30 ELSE date_part('day', t47.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) WHEN t47.dc = '30E_360' THEN (CAST(CAST(360 * (date_part('year', t47.e) - date_part('year', t47.s)) + 30 * (date_part('month', t47.e) - date_part('month', t47.s)) + (CASE WHEN date_part('day', t47.e) = 31 THEN 30 ELSE date_part('day', t47.e) END - CASE WHEN date_part('day', t47.s) = 31 THEN 30 ELSE date_part('day', t47.s) END) AS DOUBLE) AS DOUBLE) / 360.0E0) ELSE CAST(date_part('year', t47.e) - date_part('year', t47.s) - 1 AS DOUBLE) + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t47.s), 1, 1), make_date(date_part('year', t47.s) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', t47.s, make_date(date_part('year', t47.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t47.s), 1, 1), make_date(date_part('year', t47.s) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END + CASE WHEN CAST(date_diff('day', make_date(date_part('year', t47.e), 1, 1), make_date(date_part('year', t47.e) + 1, 1, 1)) AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST(date_diff('day', make_date(date_part('year', t47.e), 1, 1), t47.e) AS DOUBLE) AS DOUBLE) / CAST(CAST(date_diff('day', make_date(date_part('year', t47.e), 1, 1), make_date(date_part('year', t47.e) + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END END AS yf
    FROM (
      SELECT *, t46.pci * 100000 + date_diff('day', DATE '2026-12-01', t45.e) AS p_key
      FROM (
        SELECT t44.trade AS st, t44.leg AS sl, t44.sd AS s, t44.ed AS e
        FROM (
          SELECT t43.*, LEAD(t43.sd) OVER (PARTITION BY t43.trade, t43.leg ORDER BY t43.sd NULLS LAST) AS ed
          FROM (
            SELECT t40.trade AS trade, t40.leg AS leg, t40.sd AS sd
            FROM (
              SELECT *, CASE WHEN t37.bdc = 'F' THEN t37.r_fol WHEN t37.bdc = 'P' THEN t37.r_pre ELSE t37.r_mf END AS ra, CASE WHEN t37.eom = 1 AND t37.tbeom = 1 THEN CASE WHEN t37.bdc = 'F' THEN t39.q_fol WHEN t37.bdc = 'P' THEN t39.q_pre ELSE t39.q_mf END WHEN t37.bdc = 'F' THEN t37.r_fol WHEN t37.bdc = 'P' THEN t37.r_pre ELSE t37.r_mf END AS sd, MAX(t37.kk) OVER (PARTITION BY t37.trade, t37.leg) AS km
              FROM (
                SELECT *, t34.ci * 100000 + date_diff('day', DATE '2026-12-01', t34.re) AS q_key
                FROM (
                  SELECT *, t33.k AS kk, CAST(t31.end_d + to_months(0 - t33.k * t31.months) AS DATE) AS r0, CASE WHEN t31.eom = 1 AND t31.ceom = 1 THEN CAST(CAST(CAST(date_trunc('month', CAST(t31.end_d + to_months(0 - t33.k * t31.months) AS DATE)) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) ELSE CAST(t31.end_d + to_months(0 - t33.k * t31.months) AS DATE) END AS rd, CAST(CAST(CAST(date_trunc('month', CASE WHEN t31.eom = 1 AND t31.ceom = 1 THEN CAST(CAST(CAST(date_trunc('month', CAST(t31.end_d + to_months(0 - t33.k * t31.months) AS DATE)) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) ELSE CAST(t31.end_d + to_months(0 - t33.k * t31.months) AS DATE) END) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) AS re, t31.ci * 100000 + date_diff('day', DATE '2026-12-01', CASE WHEN t31.eom = 1 AND t31.ceom = 1 THEN CAST(CAST(CAST(date_trunc('month', CAST(t31.end_d + to_months(0 - t33.k * t31.months) AS DATE)) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) ELSE CAST(t31.end_d + to_months(0 - t33.k * t31.months) AS DATE) END) AS r_key
                  FROM (
                    SELECT t30.*, CAST(floor(CASE WHEN CAST(t30.months AS DOUBLE) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(CAST((date_part('year', t30.end_d) - date_part('year', t30.start_d)) * 12 + (date_part('month', t30.end_d) - date_part('month', t30.start_d)) AS DOUBLE) AS DOUBLE) / CAST(CAST(t30.months AS DOUBLE) AS DOUBLE)) END) AS BIGINT) + 2 AS nk
                    FROM __let3 AS t30
                  ) AS t31
                  CROSS JOIN LATERAL (
                    SELECT UNNEST(range(1, t31.nk + 1)) AS k
                  ) AS t33
                  WHERE CASE WHEN t31.eom = 1 AND t31.ceom = 1 THEN CAST(CAST(CAST(date_trunc('month', CAST(t31.end_d + to_months(0 - t33.k * t31.months) AS DATE)) AS DATE) + to_months(1) AS DATE) + to_days(-1) AS DATE) ELSE CAST(t31.end_d + to_months(0 - t33.k * t31.months) AS DATE) END >= t31.start_d
                ) AS t34
                JOIN (
                  SELECT t35.akey AS r_k, t35.fol AS r_fol, t35.pre AS r_pre, t35.mf AS r_mf
                  FROM __let2 AS t35
                ) AS t36 ON t34.r_key = t36.r_k
              ) AS t37
              JOIN (
                SELECT t38.akey AS q_k, t38.fol AS q_fol, t38.pre AS q_pre, t38.mf AS q_mf
                FROM __let2 AS t38
              ) AS t39 ON t37.q_key = t39.q_k
            ) AS t40
            WHERE t40.kk < t40.km OR (t40.ra IS DISTINCT FROM t40.sa)
            UNION ALL
            SELECT t41.trade AS trade, t41.leg AS leg, t41.ta AS sd
            FROM __let3 AS t41
            UNION ALL
            SELECT t42.trade AS trade, t42.leg AS leg, t42.sa AS sd
            FROM __let3 AS t42
          ) AS t43
          QUALIFY LEAD(t43.sd) OVER (PARTITION BY t43.trade, t43.leg ORDER BY t43.sd NULLS LAST) IS NOT NULL
        ) AS t44
      ) AS t45
      JOIN __let3 AS t46 ON t45.st = t46.trade AND t45.sl = t46.leg
    ) AS t47
    JOIN (
      SELECT t48.akey AS p_k, t48.bk AS p_bk, t48.fol AS p_fol, t48.pre AS p_pre, t48.mf AS p_mf
      FROM __let2 AS t48
    ) AS t49 ON t47.p_key = t49.p_k
    JOIN (
      SELECT t50.bkey AS pl_n, t50.bt AS pl
      FROM __let1 AS t50
    ) AS t51 ON t51.pl_n = t49.p_bk + t47.paylag
  ) AS t52
  JOIN __let4 AS t54 ON t52.st = t54.itrade), __let6 AS (SELECT t73.curve AS curve, t73.k AS k, t73.pay AS pay, t73.v AS v, CASE WHEN t73.ieom = 1 AND t73.j_beom = 1 THEN t75.m_eomb WHEN t73.ibdc = 'F' THEN t75.m_fol WHEN t73.ibdc = 'P' THEN t75.m_pre ELSE t75.m_mf END AS mat, t73.yf AS yf
  FROM (
    SELECT *, t70.ici * 100000 + date_diff('day', DATE '2026-12-01', t70.v3) AS m_key
    FROM (
      SELECT *, t69.i_fol AS v, CAST(t69.i_fol + to_months(t67.tenor) AS DATE) AS v3, t67.ici * 100000 + date_diff('day', DATE '2026-12-01', t69.i_fol) AS j_key
      FROM (
        SELECT *, t66.ici * 100000 + date_diff('day', DATE '2026-12-01', t60.s) AS i_key
        FROM (
          SELECT *
          FROM __let5 AS t59
          WHERE t59.kind = 'IBOR'
        ) AS t60
        JOIN (
          SELECT t61."idx" AS ix, t61."tenor" AS tenor, t63.ici AS ici, t61."ibdc" AS ibdc, t61."ieom" AS ieom, t65.pcid AS pcid
          FROM indices AS t61
          JOIN (
            SELECT t62."cal" AS ixc, t62."ci" AS ici
            FROM cals AS t62
          ) AS t63 ON t61."icl" = t63.ixc
          JOIN (
            SELECT t64."curve" AS ixp, t64."cid" AS pcid
            FROM curves AS t64
          ) AS t65 ON t61."pcurve" = t65.ixp
        ) AS t66 ON t60.idx = t66.ix
      ) AS t67
      JOIN (
        SELECT t68.akey AS i_k, t68.fol AS i_fol
        FROM __let2 AS t68
      ) AS t69 ON t67.i_key = t69.i_k
    ) AS t70
    JOIN (
      SELECT t71.akey AS j_k, t71.beom AS j_beom
      FROM __let2 AS t71
    ) AS t72 ON t70.j_key = t72.j_k
  ) AS t73
  JOIN (
    SELECT t74.akey AS m_k, t74.fol AS m_fol, t74.pre AS m_pre, t74.mf AS m_mf, t74.eomb AS m_eomb
    FROM __let2 AS t74
  ) AS t75 ON t73.m_key = t75.m_k), __let7 AS (SELECT t88.icurve AS curve, t88.ik AS k, t88.fy_fol AS v, CASE WHEN t88.ibdc = 'F' THEN t90.fz_fol WHEN t88.ibdc = 'P' THEN t90.fz_pre ELSE t90.fz_mf END AS mat
  FROM (
    SELECT *, t85.ici * 100000 + date_diff('day', DATE '2026-12-01', t85."fm") AS fz_key
    FROM (
      SELECT *, t84.ici * 100000 + date_diff('day', DATE '2026-12-01', t77."fv") AS fy_key
      FROM fras AS t77
      JOIN __let4 AS t78 ON t77."trade" = t78.itrade
      JOIN (
        SELECT t79."idx" AS ix, t79."tenor" AS tenor, t81.ici AS ici, t79."ibdc" AS ibdc, t79."ieom" AS ieom, t83.pcid AS pcid
        FROM indices AS t79
        JOIN (
          SELECT t80."cal" AS ixc, t80."ci" AS ici
          FROM cals AS t80
        ) AS t81 ON t79."icl" = t81.ixc
        JOIN (
          SELECT t82."curve" AS ixp, t82."cid" AS pcid
          FROM curves AS t82
        ) AS t83 ON t79."pcurve" = t83.ixp
      ) AS t84 ON t77."fidx" = t84.ix
    ) AS t85
    JOIN (
      SELECT t86.akey AS fy_k, t86.fol AS fy_fol
      FROM __let2 AS t86
    ) AS t87 ON t85.fy_key = t87.fy_k
  ) AS t88
  JOIN (
    SELECT t89.akey AS fz_k, t89.fol AS fz_fol, t89.pre AS fz_pre, t89.mf AS fz_mf
    FROM __let2 AS t89
  ) AS t90 ON t88.fz_key = t90.fz_k), __let8 AS (SELECT t96.curve AS pc, t96.k AS pk, t96.interp AS interp, t96.pdate AS pdate, t96.tk AS tk, CASE WHEN t96.pp0 IS NULL THEN DATE '2026-12-21' ELSE t96.pp0 END AS pp, CASE WHEN t96.tp0 IS NULL THEN 0.0E0 ELSE t96.tp0 END AS tp, CASE WHEN t96.k = 1 THEN -1.0E0 WHEN t96.tpp0 IS NULL THEN 0.0E0 ELSE t96.tpp0 END AS tpp
  FROM (
    SELECT t93.curve AS curve, t93.k AS k, t95.interp AS interp, t93.d AS pdate, (CAST(CAST(date_diff('day', DATE '2026-12-21', t93.d) AS DOUBLE) AS DOUBLE) / 365.0E0) AS tk, LAG(t93.d) OVER (PARTITION BY t93.curve ORDER BY t93.k NULLS LAST) AS pp0, LAG((CAST(CAST(date_diff('day', DATE '2026-12-21', t93.d) AS DOUBLE) AS DOUBLE) / 365.0E0)) OVER (PARTITION BY t93.curve ORDER BY t93.k NULLS LAST) AS tp0, LAG((CAST(CAST(date_diff('day', DATE '2026-12-21', t93.d) AS DOUBLE) AS DOUBLE) / 365.0E0), 2) OVER (PARTITION BY t93.curve ORDER BY t93.k NULLS LAST) AS tpp0
    FROM (
      SELECT t92.*, ROW_NUMBER() OVER (PARTITION BY t92.curve, t92.k ORDER BY t92.d DESC NULLS FIRST) AS rn
      FROM (
        SELECT t57.curve AS curve, t57.k AS k, t57.e AS d
        FROM __let5 AS t57
        UNION ALL
        SELECT t58.curve AS curve, t58.k AS k, t58.pay AS d
        FROM __let5 AS t58
        UNION ALL
        SELECT t76.curve AS curve, t76.k AS k, t76.mat AS d
        FROM __let6 AS t76
        UNION ALL
        SELECT t91.curve AS curve, t91.k AS k, t91.mat AS d
        FROM __let7 AS t91
      ) AS t92
      QUALIFY ROW_NUMBER() OVER (PARTITION BY t92.curve, t92.k ORDER BY t92.d DESC NULLS FIRST) = 1
    ) AS t93
    JOIN (
      SELECT t94."curve" AS cname, t94."interp" AS interp
      FROM curves AS t94
    ) AS t95 ON t93.curve = t95.cname
  ) AS t96), __let9 AS (SELECT *
  FROM (
    SELECT *
    FROM __let5 AS t55
    WHERE t55.ikind = 'OIS'
  ) AS t56
  JOIN __let8 AS t97 ON t56.curve = t97.pc AND t56.k = t97.pk), __let10 AS (SELECT t100.curve AS curve, t100.k AS k, t100.s AS s, t100.e AS e, ROW_NUMBER() OVER (PARTITION BY t100.curve, t100.k ORDER BY t100.s NULLS LAST) AS ra, ROW_NUMBER() OVER (PARTITION BY t100.curve, t100.k ORDER BY t100.e DESC NULLS FIRST) AS rb
  FROM __let9 AS t100
  WHERE t100.kind = 'OIS'), __let11 AS (SELECT t108.curve AS curve, t108.k AS k, t108.role AS role, t108.j AS j, t108.dp AS dp, t108.fa AS fa, t108.t1 AS t1, CASE WHEN t108.d1 >= t108.pp THEN 0.0E0 WHEN t108.k = 2 THEN 0.0E0 WHEN t108.interp = 'LINEAR_ZERO' THEN (1.0E0 - CASE WHEN t108.tp - t108.tpp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t108.t1 - t108.tpp AS DOUBLE) / CAST(t108.tp - t108.tpp AS DOUBLE)) END) * t108.t1 ELSE (1.0E0 - CASE WHEN t108.tp - t108.tpp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t108.t1 - t108.tpp AS DOUBLE) / CAST(t108.tp - t108.tpp AS DOUBLE)) END) * t108.tpp END - t108.rt * CASE WHEN t108.d2 >= t108.pp THEN 0.0E0 WHEN t108.k = 2 THEN 0.0E0 WHEN t108.interp = 'LINEAR_ZERO' THEN (1.0E0 - CASE WHEN t108.tp - t108.tpp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t108.t2 - t108.tpp AS DOUBLE) / CAST(t108.tp - t108.tpp AS DOUBLE)) END) * t108.t2 ELSE (1.0E0 - CASE WHEN t108.tp - t108.tpp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t108.t2 - t108.tpp AS DOUBLE) / CAST(t108.tp - t108.tpp AS DOUBLE)) END) * t108.tpp END AS ca2, CASE WHEN t108.d1 >= t108.pp THEN CASE WHEN t108.k = 1 THEN 0.0E0 WHEN t108.interp = 'LINEAR_ZERO' THEN (1.0E0 - CASE WHEN t108.tk - t108.tp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t108.t1 - t108.tp AS DOUBLE) / CAST(t108.tk - t108.tp AS DOUBLE)) END) * t108.t1 ELSE (1.0E0 - CASE WHEN t108.tk - t108.tp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t108.t1 - t108.tp AS DOUBLE) / CAST(t108.tk - t108.tp AS DOUBLE)) END) * t108.tp END WHEN t108.k = 2 THEN t108.t1 WHEN t108.interp = 'LINEAR_ZERO' THEN CASE WHEN t108.tp - t108.tpp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t108.t1 - t108.tpp AS DOUBLE) / CAST(t108.tp - t108.tpp AS DOUBLE)) END * t108.t1 ELSE CASE WHEN t108.tp - t108.tpp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t108.t1 - t108.tpp AS DOUBLE) / CAST(t108.tp - t108.tpp AS DOUBLE)) END * t108.tp END - t108.rt * CASE WHEN t108.d2 >= t108.pp THEN CASE WHEN t108.k = 1 THEN 0.0E0 WHEN t108.interp = 'LINEAR_ZERO' THEN (1.0E0 - CASE WHEN t108.tk - t108.tp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t108.t2 - t108.tp AS DOUBLE) / CAST(t108.tk - t108.tp AS DOUBLE)) END) * t108.t2 ELSE (1.0E0 - CASE WHEN t108.tk - t108.tp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t108.t2 - t108.tp AS DOUBLE) / CAST(t108.tk - t108.tp AS DOUBLE)) END) * t108.tp END WHEN t108.k = 2 THEN t108.t2 WHEN t108.interp = 'LINEAR_ZERO' THEN CASE WHEN t108.tp - t108.tpp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t108.t2 - t108.tpp AS DOUBLE) / CAST(t108.tp - t108.tpp AS DOUBLE)) END * t108.t2 ELSE CASE WHEN t108.tp - t108.tpp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t108.t2 - t108.tpp AS DOUBLE) / CAST(t108.tp - t108.tpp AS DOUBLE)) END * t108.tp END AS ca, CASE WHEN t108.d1 >= t108.pp THEN CASE WHEN t108.k = 1 THEN t108.t1 WHEN t108.interp = 'LINEAR_ZERO' THEN CASE WHEN t108.tk - t108.tp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t108.t1 - t108.tp AS DOUBLE) / CAST(t108.tk - t108.tp AS DOUBLE)) END * t108.t1 ELSE CASE WHEN t108.tk - t108.tp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t108.t1 - t108.tp AS DOUBLE) / CAST(t108.tk - t108.tp AS DOUBLE)) END * t108.tk END ELSE 0.0E0 END - t108.rt * CASE WHEN t108.d2 >= t108.pp THEN CASE WHEN t108.k = 1 THEN t108.t2 WHEN t108.interp = 'LINEAR_ZERO' THEN CASE WHEN t108.tk - t108.tp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t108.t2 - t108.tp AS DOUBLE) / CAST(t108.tk - t108.tp AS DOUBLE)) END * t108.t2 ELSE CASE WHEN t108.tk - t108.tp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t108.t2 - t108.tp AS DOUBLE) / CAST(t108.tk - t108.tp AS DOUBLE)) END * t108.tk END ELSE 0.0E0 END AS cb
  FROM (
    SELECT *, (CAST(CAST(date_diff('day', DATE '2026-12-21', t106.d1) AS DOUBLE) AS DOUBLE) / 365.0E0) AS t1, (CAST(CAST(date_diff('day', DATE '2026-12-21', t106.d2) AS DOUBLE) AS DOUBLE) / 365.0E0) AS t2, ROW_NUMBER() OVER (PARTITION BY t106.curve, t106.k ORDER BY t106.role NULLS LAST, t106.d1 NULLS LAST, t106.d2 NULLS LAST) AS j
    FROM (
      SELECT t98.curve AS curve, t98.k AS k, 'FIX' AS role, t98.pay AS d1, t98.pay AS d2, t98.pay AS dp, t98.yf AS fa, CAST(date_diff('day', t98.pay, t98.pay) AS DOUBLE) AS rt
      FROM __let9 AS t98
      WHERE t98.kind = 'FIXED' AND t98.pay > t98.pp
      UNION ALL
      SELECT t99.curve AS curve, t99.k AS k, 'PREV' AS role, t99.pp AS d1, t99.pp AS d2, t99.pp AS dp, CAST(date_diff('day', t99.pp, t99.pp) AS DOUBLE) + 1.0E0 AS fa, CAST(date_diff('day', t99.pp, t99.pp) AS DOUBLE) AS rt
      FROM __let9 AS t99
      WHERE t99.kind = 'FIXED' AND t99.pay <= t99.pp
      GROUP BY t99.curve, t99.k, t99.pp
      UNION ALL
      SELECT t101.curve AS curve, t101.k AS k, 'END' AS role, t101.e AS d1, t101.e AS d2, t101.e AS dp, CAST(date_diff('day', t101.e, t101.e) AS DOUBLE) - 1.0E0 AS fa, CAST(date_diff('day', t101.e, t101.e) AS DOUBLE) AS rt
      FROM __let10 AS t101
      WHERE t101.rb = 1
      UNION ALL
      SELECT t102.curve AS curve, t102.k AS k, 'PS' AS role, t102.s AS d1, t102.s AS d2, t102.s AS dp, CAST(date_diff('day', t102.s, t102.s) AS DOUBLE) + 1.0E0 AS fa, CAST(date_diff('day', t102.s, t102.s) AS DOUBLE) AS rt
      FROM __let10 AS t102
      WHERE t102.ra = 1 AND t102.k = 1
      UNION ALL
      SELECT t103.curve AS curve, t103.k AS k, 'RAT' AS role, t103.v AS d1, t103.mat AS d2, t103.v AS dp, CAST(date_diff('day', t103.v, t103.v) AS DOUBLE) + 1.0E0 AS fa, CAST(date_diff('day', t103.v, t103.v) AS DOUBLE) + 1.0E0 AS rt
      FROM __let7 AS t103
      UNION ALL
      SELECT t104.curve AS curve, t104.k AS k, 'FLT' AS role, t104.v AS d1, t104.mat AS d2, t104.pay AS dp, CASE WHEN (CAST(CAST(date_diff('day', t104.v, t104.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t104.yf AS DOUBLE) / CAST((CAST(CAST(date_diff('day', t104.v, t104.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS DOUBLE)) END AS fa, CAST(date_diff('day', t104.v, t104.v) AS DOUBLE) + 1.0E0 AS rt
      FROM __let6 AS t104
      JOIN __let8 AS t105 ON t104.curve = t105.pc AND t104.k = t105.pk
      WHERE t104.mat > t105.pp
    ) AS t106
    JOIN __let8 AS t107 ON t106.curve = t107.pc AND t106.k = t107.pk
  ) AS t108), __let12 AS (SELECT t112.sid AS sid, t112.qcurve AS qcurve, t112.qk AS qk, t112.q AS q, CASE WHEN t112.qp0 IS NULL THEN t112.q ELSE t112.qp0 END AS qp
  FROM (
    SELECT t111."sid" AS sid, t111."qcurve" AS qcurve, t111."qk" AS qk, t111."q" AS q, LAG(t111."q") OVER (PARTITION BY t111."sid", t111."qcurve" ORDER BY t111."qk" NULLS LAST) AS qp0
    FROM quotes AS t111
  ) AS t112), __let13 AS (SELECT t114.sid AS csid, t114.curve AS ccurve, t114.k AS ck, t114.g AS g, 0.0E0 AS k0, CASE WHEN t114.k = 1 THEN 0.0E0 ELSE 1.0E0 - t114.kp END AS k1, t114.c_1 AS c_1, t114.c_2 AS c_2, t114.c_3 AS c_3, t114.c_4 AS c_4, t114.c_5 AS c_5, t114.c_6 AS c_6, t114.c_7 AS c_7, t114.c_8 AS c_8, t114.c_9 AS c_9, t114.c_10 AS c_10, t114.c_11 AS c_11, t114.c_12 AS c_12, t114.c_13 AS c_13, t114.c_14 AS c_14, t114.c_15 AS c_15, t114.c_16 AS c_16, t114.c_17 AS c_17, t114.c_18 AS c_18, t114.c_19 AS c_19, t114.c_20 AS c_20
  FROM (
    SELECT t113.sid, t110.curve, t110.k, MAX(t113.q) AS g, SUM(CASE WHEN t110.role = 'PREV' THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS kp, SUM(CASE WHEN t110.j = 1 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_1, SUM(CASE WHEN t110.j = 2 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_2, SUM(CASE WHEN t110.j = 3 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_3, SUM(CASE WHEN t110.j = 4 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_4, SUM(CASE WHEN t110.j = 5 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_5, SUM(CASE WHEN t110.j = 6 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_6, SUM(CASE WHEN t110.j = 7 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_7, SUM(CASE WHEN t110.j = 8 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_8, SUM(CASE WHEN t110.j = 9 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_9, SUM(CASE WHEN t110.j = 10 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_10, SUM(CASE WHEN t110.j = 11 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_11, SUM(CASE WHEN t110.j = 12 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_12, SUM(CASE WHEN t110.j = 13 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_13, SUM(CASE WHEN t110.j = 14 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_14, SUM(CASE WHEN t110.j = 15 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_15, SUM(CASE WHEN t110.j = 16 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_16, SUM(CASE WHEN t110.j = 17 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_17, SUM(CASE WHEN t110.j = 18 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_18, SUM(CASE WHEN t110.j = 19 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_19, SUM(CASE WHEN t110.j = 20 THEN CASE WHEN t110.role = 'FIX' THEN 0.0E0 - t113.q * t110.fa WHEN t110.role = 'PREV' THEN CASE WHEN t113.qp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t113.q AS DOUBLE) / CAST(t113.qp AS DOUBLE)) END ELSE t110.fa END ELSE 0.0E0 END) AS c_20
    FROM (
      SELECT t109.curve AS curve, t109.k AS k, t109.role AS role, t109.j AS j, t109.fa AS fa
      FROM __let11 AS t109
      WHERE t109.curve = 'EUR_D'
    ) AS t110
    JOIN __let12 AS t113 ON t110.curve = t113.qcurve AND t110.k = t113.qk
    GROUP BY t113.sid, t110.curve, t110.k
  ) AS t114), __let14 AS (SELECT t118.curve AS sc, t118.k AS sk, SUM(CASE WHEN t118.role = 'PS' THEN t118.t1 ELSE 0.0E0 END) AS pst, SUM(CASE WHEN t118.j = 1 THEN t118.ca2 ELSE 0.0E0 END) AS a2_1, SUM(CASE WHEN t118.j = 2 THEN t118.ca2 ELSE 0.0E0 END) AS a2_2, SUM(CASE WHEN t118.j = 3 THEN t118.ca2 ELSE 0.0E0 END) AS a2_3, SUM(CASE WHEN t118.j = 4 THEN t118.ca2 ELSE 0.0E0 END) AS a2_4, SUM(CASE WHEN t118.j = 5 THEN t118.ca2 ELSE 0.0E0 END) AS a2_5, SUM(CASE WHEN t118.j = 6 THEN t118.ca2 ELSE 0.0E0 END) AS a2_6, SUM(CASE WHEN t118.j = 7 THEN t118.ca2 ELSE 0.0E0 END) AS a2_7, SUM(CASE WHEN t118.j = 8 THEN t118.ca2 ELSE 0.0E0 END) AS a2_8, SUM(CASE WHEN t118.j = 9 THEN t118.ca2 ELSE 0.0E0 END) AS a2_9, SUM(CASE WHEN t118.j = 10 THEN t118.ca2 ELSE 0.0E0 END) AS a2_10, SUM(CASE WHEN t118.j = 11 THEN t118.ca2 ELSE 0.0E0 END) AS a2_11, SUM(CASE WHEN t118.j = 12 THEN t118.ca2 ELSE 0.0E0 END) AS a2_12, SUM(CASE WHEN t118.j = 13 THEN t118.ca2 ELSE 0.0E0 END) AS a2_13, SUM(CASE WHEN t118.j = 14 THEN t118.ca2 ELSE 0.0E0 END) AS a2_14, SUM(CASE WHEN t118.j = 15 THEN t118.ca2 ELSE 0.0E0 END) AS a2_15, SUM(CASE WHEN t118.j = 16 THEN t118.ca2 ELSE 0.0E0 END) AS a2_16, SUM(CASE WHEN t118.j = 17 THEN t118.ca2 ELSE 0.0E0 END) AS a2_17, SUM(CASE WHEN t118.j = 18 THEN t118.ca2 ELSE 0.0E0 END) AS a2_18, SUM(CASE WHEN t118.j = 19 THEN t118.ca2 ELSE 0.0E0 END) AS a2_19, SUM(CASE WHEN t118.j = 20 THEN t118.ca2 ELSE 0.0E0 END) AS a2_20, SUM(CASE WHEN t118.j = 1 THEN t118.ca ELSE 0.0E0 END) AS a_1, SUM(CASE WHEN t118.j = 2 THEN t118.ca ELSE 0.0E0 END) AS a_2, SUM(CASE WHEN t118.j = 3 THEN t118.ca ELSE 0.0E0 END) AS a_3, SUM(CASE WHEN t118.j = 4 THEN t118.ca ELSE 0.0E0 END) AS a_4, SUM(CASE WHEN t118.j = 5 THEN t118.ca ELSE 0.0E0 END) AS a_5, SUM(CASE WHEN t118.j = 6 THEN t118.ca ELSE 0.0E0 END) AS a_6, SUM(CASE WHEN t118.j = 7 THEN t118.ca ELSE 0.0E0 END) AS a_7, SUM(CASE WHEN t118.j = 8 THEN t118.ca ELSE 0.0E0 END) AS a_8, SUM(CASE WHEN t118.j = 9 THEN t118.ca ELSE 0.0E0 END) AS a_9, SUM(CASE WHEN t118.j = 10 THEN t118.ca ELSE 0.0E0 END) AS a_10, SUM(CASE WHEN t118.j = 11 THEN t118.ca ELSE 0.0E0 END) AS a_11, SUM(CASE WHEN t118.j = 12 THEN t118.ca ELSE 0.0E0 END) AS a_12, SUM(CASE WHEN t118.j = 13 THEN t118.ca ELSE 0.0E0 END) AS a_13, SUM(CASE WHEN t118.j = 14 THEN t118.ca ELSE 0.0E0 END) AS a_14, SUM(CASE WHEN t118.j = 15 THEN t118.ca ELSE 0.0E0 END) AS a_15, SUM(CASE WHEN t118.j = 16 THEN t118.ca ELSE 0.0E0 END) AS a_16, SUM(CASE WHEN t118.j = 17 THEN t118.ca ELSE 0.0E0 END) AS a_17, SUM(CASE WHEN t118.j = 18 THEN t118.ca ELSE 0.0E0 END) AS a_18, SUM(CASE WHEN t118.j = 19 THEN t118.ca ELSE 0.0E0 END) AS a_19, SUM(CASE WHEN t118.j = 20 THEN t118.ca ELSE 0.0E0 END) AS a_20, SUM(CASE WHEN t118.j = 1 THEN t118.cb ELSE 0.0E0 END) AS b_1, SUM(CASE WHEN t118.j = 2 THEN t118.cb ELSE 0.0E0 END) AS b_2, SUM(CASE WHEN t118.j = 3 THEN t118.cb ELSE 0.0E0 END) AS b_3, SUM(CASE WHEN t118.j = 4 THEN t118.cb ELSE 0.0E0 END) AS b_4, SUM(CASE WHEN t118.j = 5 THEN t118.cb ELSE 0.0E0 END) AS b_5, SUM(CASE WHEN t118.j = 6 THEN t118.cb ELSE 0.0E0 END) AS b_6, SUM(CASE WHEN t118.j = 7 THEN t118.cb ELSE 0.0E0 END) AS b_7, SUM(CASE WHEN t118.j = 8 THEN t118.cb ELSE 0.0E0 END) AS b_8, SUM(CASE WHEN t118.j = 9 THEN t118.cb ELSE 0.0E0 END) AS b_9, SUM(CASE WHEN t118.j = 10 THEN t118.cb ELSE 0.0E0 END) AS b_10, SUM(CASE WHEN t118.j = 11 THEN t118.cb ELSE 0.0E0 END) AS b_11, SUM(CASE WHEN t118.j = 12 THEN t118.cb ELSE 0.0E0 END) AS b_12, SUM(CASE WHEN t118.j = 13 THEN t118.cb ELSE 0.0E0 END) AS b_13, SUM(CASE WHEN t118.j = 14 THEN t118.cb ELSE 0.0E0 END) AS b_14, SUM(CASE WHEN t118.j = 15 THEN t118.cb ELSE 0.0E0 END) AS b_15, SUM(CASE WHEN t118.j = 16 THEN t118.cb ELSE 0.0E0 END) AS b_16, SUM(CASE WHEN t118.j = 17 THEN t118.cb ELSE 0.0E0 END) AS b_17, SUM(CASE WHEN t118.j = 18 THEN t118.cb ELSE 0.0E0 END) AS b_18, SUM(CASE WHEN t118.j = 19 THEN t118.cb ELSE 0.0E0 END) AS b_19, SUM(CASE WHEN t118.j = 20 THEN t118.cb ELSE 0.0E0 END) AS b_20
  FROM __let11 AS t118
  GROUP BY t118.curve, t118.k), __let15 AS (SELECT *
  FROM (
    WITH RECURSIVE __WALK0 AS (SELECT t115.csid AS sid, t115.ccurve AS curve, 1 AS k, 0 AS it, t115.g AS u, t115.g - t115.g AS dl, t115.g - t115.g AS zp, t115.g - t115.g AS zpp, t115.g - t115.g + 1.0E0 AS ps
      FROM __let13 AS t115
      WHERE t115.ck = 1
      UNION ALL
      SELECT t116.sid AS sid, t116.curve AS curve, CASE WHEN t116.it > 0 AND abs(t116.dl) <= 1.0E-10 THEN t116.k + 1 ELSE t116.k END AS k, CASE WHEN t116.it > 0 AND abs(t116.dl) <= 1.0E-10 THEN 0 ELSE t116.it + 1 END AS it, t116.u - t116.dl AS u, CASE WHEN t116.it > 0 AND abs(t116.dl) <= 1.0E-10 THEN 0.0E0 WHEN 0.0E0 - t120.b_1 * (t117.c_1 * exp(0.0E0 - (t120.a2_1 * t116.zpp + t120.a_1 * t116.zp + t120.b_1 * (t116.u - t116.dl)))) + (0.0E0 - t120.b_2 * (t117.c_2 * exp(0.0E0 - (t120.a2_2 * t116.zpp + t120.a_2 * t116.zp + t120.b_2 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_3 * (t117.c_3 * exp(0.0E0 - (t120.a2_3 * t116.zpp + t120.a_3 * t116.zp + t120.b_3 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_4 * (t117.c_4 * exp(0.0E0 - (t120.a2_4 * t116.zpp + t120.a_4 * t116.zp + t120.b_4 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_5 * (t117.c_5 * exp(0.0E0 - (t120.a2_5 * t116.zpp + t120.a_5 * t116.zp + t120.b_5 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_6 * (t117.c_6 * exp(0.0E0 - (t120.a2_6 * t116.zpp + t120.a_6 * t116.zp + t120.b_6 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_7 * (t117.c_7 * exp(0.0E0 - (t120.a2_7 * t116.zpp + t120.a_7 * t116.zp + t120.b_7 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_8 * (t117.c_8 * exp(0.0E0 - (t120.a2_8 * t116.zpp + t120.a_8 * t116.zp + t120.b_8 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_9 * (t117.c_9 * exp(0.0E0 - (t120.a2_9 * t116.zpp + t120.a_9 * t116.zp + t120.b_9 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_10 * (t117.c_10 * exp(0.0E0 - (t120.a2_10 * t116.zpp + t120.a_10 * t116.zp + t120.b_10 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_11 * (t117.c_11 * exp(0.0E0 - (t120.a2_11 * t116.zpp + t120.a_11 * t116.zp + t120.b_11 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_12 * (t117.c_12 * exp(0.0E0 - (t120.a2_12 * t116.zpp + t120.a_12 * t116.zp + t120.b_12 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_13 * (t117.c_13 * exp(0.0E0 - (t120.a2_13 * t116.zpp + t120.a_13 * t116.zp + t120.b_13 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_14 * (t117.c_14 * exp(0.0E0 - (t120.a2_14 * t116.zpp + t120.a_14 * t116.zp + t120.b_14 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_15 * (t117.c_15 * exp(0.0E0 - (t120.a2_15 * t116.zpp + t120.a_15 * t116.zp + t120.b_15 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_16 * (t117.c_16 * exp(0.0E0 - (t120.a2_16 * t116.zpp + t120.a_16 * t116.zp + t120.b_16 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_17 * (t117.c_17 * exp(0.0E0 - (t120.a2_17 * t116.zpp + t120.a_17 * t116.zp + t120.b_17 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_18 * (t117.c_18 * exp(0.0E0 - (t120.a2_18 * t116.zpp + t120.a_18 * t116.zp + t120.b_18 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_19 * (t117.c_19 * exp(0.0E0 - (t120.a2_19 * t116.zpp + t120.a_19 * t116.zp + t120.b_19 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_20 * (t117.c_20 * exp(0.0E0 - (t120.a2_20 * t116.zpp + t120.a_20 * t116.zp + t120.b_20 * (t116.u - t116.dl))))) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t117.k0 + t117.k1 * t116.ps + t117.c_1 * exp(0.0E0 - (t120.a2_1 * t116.zpp + t120.a_1 * t116.zp + t120.b_1 * (t116.u - t116.dl))) + t117.c_2 * exp(0.0E0 - (t120.a2_2 * t116.zpp + t120.a_2 * t116.zp + t120.b_2 * (t116.u - t116.dl))) + t117.c_3 * exp(0.0E0 - (t120.a2_3 * t116.zpp + t120.a_3 * t116.zp + t120.b_3 * (t116.u - t116.dl))) + t117.c_4 * exp(0.0E0 - (t120.a2_4 * t116.zpp + t120.a_4 * t116.zp + t120.b_4 * (t116.u - t116.dl))) + t117.c_5 * exp(0.0E0 - (t120.a2_5 * t116.zpp + t120.a_5 * t116.zp + t120.b_5 * (t116.u - t116.dl))) + t117.c_6 * exp(0.0E0 - (t120.a2_6 * t116.zpp + t120.a_6 * t116.zp + t120.b_6 * (t116.u - t116.dl))) + t117.c_7 * exp(0.0E0 - (t120.a2_7 * t116.zpp + t120.a_7 * t116.zp + t120.b_7 * (t116.u - t116.dl))) + t117.c_8 * exp(0.0E0 - (t120.a2_8 * t116.zpp + t120.a_8 * t116.zp + t120.b_8 * (t116.u - t116.dl))) + t117.c_9 * exp(0.0E0 - (t120.a2_9 * t116.zpp + t120.a_9 * t116.zp + t120.b_9 * (t116.u - t116.dl))) + t117.c_10 * exp(0.0E0 - (t120.a2_10 * t116.zpp + t120.a_10 * t116.zp + t120.b_10 * (t116.u - t116.dl))) + t117.c_11 * exp(0.0E0 - (t120.a2_11 * t116.zpp + t120.a_11 * t116.zp + t120.b_11 * (t116.u - t116.dl))) + t117.c_12 * exp(0.0E0 - (t120.a2_12 * t116.zpp + t120.a_12 * t116.zp + t120.b_12 * (t116.u - t116.dl))) + t117.c_13 * exp(0.0E0 - (t120.a2_13 * t116.zpp + t120.a_13 * t116.zp + t120.b_13 * (t116.u - t116.dl))) + t117.c_14 * exp(0.0E0 - (t120.a2_14 * t116.zpp + t120.a_14 * t116.zp + t120.b_14 * (t116.u - t116.dl))) + t117.c_15 * exp(0.0E0 - (t120.a2_15 * t116.zpp + t120.a_15 * t116.zp + t120.b_15 * (t116.u - t116.dl))) + t117.c_16 * exp(0.0E0 - (t120.a2_16 * t116.zpp + t120.a_16 * t116.zp + t120.b_16 * (t116.u - t116.dl))) + t117.c_17 * exp(0.0E0 - (t120.a2_17 * t116.zpp + t120.a_17 * t116.zp + t120.b_17 * (t116.u - t116.dl))) + t117.c_18 * exp(0.0E0 - (t120.a2_18 * t116.zpp + t120.a_18 * t116.zp + t120.b_18 * (t116.u - t116.dl))) + t117.c_19 * exp(0.0E0 - (t120.a2_19 * t116.zpp + t120.a_19 * t116.zp + t120.b_19 * (t116.u - t116.dl))) + t117.c_20 * exp(0.0E0 - (t120.a2_20 * t116.zpp + t120.a_20 * t116.zp + t120.b_20 * (t116.u - t116.dl))) AS DOUBLE) / CAST(0.0E0 - t120.b_1 * (t117.c_1 * exp(0.0E0 - (t120.a2_1 * t116.zpp + t120.a_1 * t116.zp + t120.b_1 * (t116.u - t116.dl)))) + (0.0E0 - t120.b_2 * (t117.c_2 * exp(0.0E0 - (t120.a2_2 * t116.zpp + t120.a_2 * t116.zp + t120.b_2 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_3 * (t117.c_3 * exp(0.0E0 - (t120.a2_3 * t116.zpp + t120.a_3 * t116.zp + t120.b_3 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_4 * (t117.c_4 * exp(0.0E0 - (t120.a2_4 * t116.zpp + t120.a_4 * t116.zp + t120.b_4 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_5 * (t117.c_5 * exp(0.0E0 - (t120.a2_5 * t116.zpp + t120.a_5 * t116.zp + t120.b_5 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_6 * (t117.c_6 * exp(0.0E0 - (t120.a2_6 * t116.zpp + t120.a_6 * t116.zp + t120.b_6 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_7 * (t117.c_7 * exp(0.0E0 - (t120.a2_7 * t116.zpp + t120.a_7 * t116.zp + t120.b_7 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_8 * (t117.c_8 * exp(0.0E0 - (t120.a2_8 * t116.zpp + t120.a_8 * t116.zp + t120.b_8 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_9 * (t117.c_9 * exp(0.0E0 - (t120.a2_9 * t116.zpp + t120.a_9 * t116.zp + t120.b_9 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_10 * (t117.c_10 * exp(0.0E0 - (t120.a2_10 * t116.zpp + t120.a_10 * t116.zp + t120.b_10 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_11 * (t117.c_11 * exp(0.0E0 - (t120.a2_11 * t116.zpp + t120.a_11 * t116.zp + t120.b_11 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_12 * (t117.c_12 * exp(0.0E0 - (t120.a2_12 * t116.zpp + t120.a_12 * t116.zp + t120.b_12 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_13 * (t117.c_13 * exp(0.0E0 - (t120.a2_13 * t116.zpp + t120.a_13 * t116.zp + t120.b_13 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_14 * (t117.c_14 * exp(0.0E0 - (t120.a2_14 * t116.zpp + t120.a_14 * t116.zp + t120.b_14 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_15 * (t117.c_15 * exp(0.0E0 - (t120.a2_15 * t116.zpp + t120.a_15 * t116.zp + t120.b_15 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_16 * (t117.c_16 * exp(0.0E0 - (t120.a2_16 * t116.zpp + t120.a_16 * t116.zp + t120.b_16 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_17 * (t117.c_17 * exp(0.0E0 - (t120.a2_17 * t116.zpp + t120.a_17 * t116.zp + t120.b_17 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_18 * (t117.c_18 * exp(0.0E0 - (t120.a2_18 * t116.zpp + t120.a_18 * t116.zp + t120.b_18 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_19 * (t117.c_19 * exp(0.0E0 - (t120.a2_19 * t116.zpp + t120.a_19 * t116.zp + t120.b_19 * (t116.u - t116.dl))))) + (0.0E0 - t120.b_20 * (t117.c_20 * exp(0.0E0 - (t120.a2_20 * t116.zpp + t120.a_20 * t116.zp + t120.b_20 * (t116.u - t116.dl))))) AS DOUBLE)) END AS dl, CASE WHEN t116.it > 0 AND abs(t116.dl) <= 1.0E-10 THEN t116.u - t116.dl ELSE t116.zp END AS zp, CASE WHEN t116.it > 0 AND abs(t116.dl) <= 1.0E-10 THEN t116.zp ELSE t116.zpp END AS zpp, CASE WHEN t116.it > 0 AND abs(t116.dl) <= 1.0E-10 AND t116.k = 1 THEN exp(0.0E0 - t120.pst * (t116.u - t116.dl)) ELSE t116.ps END AS ps
      FROM __WALK0 AS t116
      JOIN __let13 AS t117 ON t116.sid = t117.csid AND t116.curve = t117.ccurve AND t116.k = t117.ck AND t116.it < 30
      JOIN __let14 AS t120 ON t116.curve = t120.sc AND t116.k = t120.sk)
    SELECT *
    FROM __WALK0 AS t121
  ) AS t122), __let16 AS (SELECT t133.dsid AS xsid, t131.dpay AS xpay, exp(0.0E0 - (t131.da * t133.dzq + t131.db * t133.dz)) AS dv
  FROM (
    SELECT t128.dpay AS dpay, t130.pk AS seg, CASE WHEN t128.dpay >= t130.pp THEN CASE WHEN t130.pk = 1 THEN 0.0E0 WHEN t130.interp = 'LINEAR_ZERO' THEN (1.0E0 - CASE WHEN t130.tk - t130.tp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST((CAST(CAST(date_diff('day', DATE '2026-12-21', t128.dpay) AS DOUBLE) AS DOUBLE) / 365.0E0) - t130.tp AS DOUBLE) / CAST(t130.tk - t130.tp AS DOUBLE)) END) * (CAST(CAST(date_diff('day', DATE '2026-12-21', t128.dpay) AS DOUBLE) AS DOUBLE) / 365.0E0) ELSE (1.0E0 - CASE WHEN t130.tk - t130.tp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST((CAST(CAST(date_diff('day', DATE '2026-12-21', t128.dpay) AS DOUBLE) AS DOUBLE) / 365.0E0) - t130.tp AS DOUBLE) / CAST(t130.tk - t130.tp AS DOUBLE)) END) * t130.tp END WHEN t130.pk = 2 THEN (CAST(CAST(date_diff('day', DATE '2026-12-21', t128.dpay) AS DOUBLE) AS DOUBLE) / 365.0E0) WHEN t130.interp = 'LINEAR_ZERO' THEN CASE WHEN t130.tp - t130.tpp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST((CAST(CAST(date_diff('day', DATE '2026-12-21', t128.dpay) AS DOUBLE) AS DOUBLE) / 365.0E0) - t130.tpp AS DOUBLE) / CAST(t130.tp - t130.tpp AS DOUBLE)) END * (CAST(CAST(date_diff('day', DATE '2026-12-21', t128.dpay) AS DOUBLE) AS DOUBLE) / 365.0E0) ELSE CASE WHEN t130.tp - t130.tpp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST((CAST(CAST(date_diff('day', DATE '2026-12-21', t128.dpay) AS DOUBLE) AS DOUBLE) / 365.0E0) - t130.tpp AS DOUBLE) / CAST(t130.tp - t130.tpp AS DOUBLE)) END * t130.tp END AS da, CASE WHEN t128.dpay >= t130.pp THEN CASE WHEN t130.pk = 1 THEN (CAST(CAST(date_diff('day', DATE '2026-12-21', t128.dpay) AS DOUBLE) AS DOUBLE) / 365.0E0) WHEN t130.interp = 'LINEAR_ZERO' THEN CASE WHEN t130.tk - t130.tp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST((CAST(CAST(date_diff('day', DATE '2026-12-21', t128.dpay) AS DOUBLE) AS DOUBLE) / 365.0E0) - t130.tp AS DOUBLE) / CAST(t130.tk - t130.tp AS DOUBLE)) END * (CAST(CAST(date_diff('day', DATE '2026-12-21', t128.dpay) AS DOUBLE) AS DOUBLE) / 365.0E0) ELSE CASE WHEN t130.tk - t130.tp = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST((CAST(CAST(date_diff('day', DATE '2026-12-21', t128.dpay) AS DOUBLE) AS DOUBLE) / 365.0E0) - t130.tp AS DOUBLE) / CAST(t130.tk - t130.tp AS DOUBLE)) END * t130.tk END ELSE 0.0E0 END AS db
    FROM (
      SELECT DISTINCT t127.pay AS dpay
      FROM __let5 AS t127
      WHERE t127.ikind = 'SWAP'
    ) AS t128
    JOIN (
      SELECT *
      FROM __let8 AS t129
      WHERE t129.pc = 'EUR_D'
    ) AS t130 ON t128.dpay > t130.pp AND t128.dpay <= t130.pdate
  ) AS t131
  JOIN (
    SELECT t132.sid AS dsid, t132.k - 1 AS dk, t132.zp AS dz, t132.zpp AS dzq
    FROM __let15 AS t132
    WHERE t132.it = 0 AND t132.k >= 2
  ) AS t133 ON t131.seg = t133.dk), __let17 AS (SELECT t139.sid AS csid, t139.curve AS ccurve, t139.k AS ck, t139.g AS g, t159.k0f - t139.sc AS k0, 0.0E0 AS k1, t139.c_1 AS c_1, t139.c_2 AS c_2, t139.c_3 AS c_3, t139.c_4 AS c_4, t139.c_5 AS c_5, t139.c_6 AS c_6, t139.c_7 AS c_7, t139.c_8 AS c_8, t139.c_9 AS c_9, t139.c_10 AS c_10, t139.c_11 AS c_11, t139.c_12 AS c_12, t139.c_13 AS c_13, t139.c_14 AS c_14, t139.c_15 AS c_15, t139.c_16 AS c_16, t139.c_17 AS c_17, t139.c_18 AS c_18, t139.c_19 AS c_19, t139.c_20 AS c_20
  FROM (
    SELECT t138.sid, t138.curve, t138.k, MAX(t138.q) AS g, SUM(CASE WHEN t138.role = 'FLT' THEN t138.c ELSE 0.0E0 END) AS sc, SUM(CASE WHEN t138.j = 1 THEN t138.c ELSE 0.0E0 END) AS c_1, SUM(CASE WHEN t138.j = 2 THEN t138.c ELSE 0.0E0 END) AS c_2, SUM(CASE WHEN t138.j = 3 THEN t138.c ELSE 0.0E0 END) AS c_3, SUM(CASE WHEN t138.j = 4 THEN t138.c ELSE 0.0E0 END) AS c_4, SUM(CASE WHEN t138.j = 5 THEN t138.c ELSE 0.0E0 END) AS c_5, SUM(CASE WHEN t138.j = 6 THEN t138.c ELSE 0.0E0 END) AS c_6, SUM(CASE WHEN t138.j = 7 THEN t138.c ELSE 0.0E0 END) AS c_7, SUM(CASE WHEN t138.j = 8 THEN t138.c ELSE 0.0E0 END) AS c_8, SUM(CASE WHEN t138.j = 9 THEN t138.c ELSE 0.0E0 END) AS c_9, SUM(CASE WHEN t138.j = 10 THEN t138.c ELSE 0.0E0 END) AS c_10, SUM(CASE WHEN t138.j = 11 THEN t138.c ELSE 0.0E0 END) AS c_11, SUM(CASE WHEN t138.j = 12 THEN t138.c ELSE 0.0E0 END) AS c_12, SUM(CASE WHEN t138.j = 13 THEN t138.c ELSE 0.0E0 END) AS c_13, SUM(CASE WHEN t138.j = 14 THEN t138.c ELSE 0.0E0 END) AS c_14, SUM(CASE WHEN t138.j = 15 THEN t138.c ELSE 0.0E0 END) AS c_15, SUM(CASE WHEN t138.j = 16 THEN t138.c ELSE 0.0E0 END) AS c_16, SUM(CASE WHEN t138.j = 17 THEN t138.c ELSE 0.0E0 END) AS c_17, SUM(CASE WHEN t138.j = 18 THEN t138.c ELSE 0.0E0 END) AS c_18, SUM(CASE WHEN t138.j = 19 THEN t138.c ELSE 0.0E0 END) AS c_19, SUM(CASE WHEN t138.j = 20 THEN t138.c ELSE 0.0E0 END) AS c_20
    FROM (
      SELECT t126.sid AS sid, t125.curve AS curve, t125.k AS k, t125.j AS j, t125.role AS role, t126.q AS q, t125.fa * t134.dv AS c
      FROM (
        SELECT t124.curve AS curve, t124.k AS k, t124.role AS role, t124.j AS j, t124.dp AS dp, t124.fa AS fa
        FROM __let11 AS t124
        WHERE t124.role = 'FLT'
      ) AS t125
      JOIN __let12 AS t126 ON t125.curve = t126.qcurve AND t125.k = t126.qk
      JOIN __let16 AS t134 ON t126.sid = t134.xsid AND t125.dp = t134.xpay
      UNION ALL
      SELECT t137.sid AS sid, t136.curve AS curve, t136.k AS k, t136.j AS j, t136.role AS role, t137.q AS q, t136.fa AS c
      FROM (
        SELECT t135.curve AS curve, t135.k AS k, t135.role AS role, t135.j AS j, t135.fa AS fa
        FROM __let11 AS t135
        WHERE t135.role = 'RAT'
      ) AS t136
      JOIN __let12 AS t137 ON t136.curve = t137.qcurve AND t136.k = t137.qk
    ) AS t138
    GROUP BY t138.sid, t138.curve, t138.k
  ) AS t139
  JOIN (
    SELECT t141.sid AS ksid, t141.qk AS kk, CASE WHEN t143.tau IS NOT NULL THEN 0.0E0 - (1.0E0 + t141.q * t143.tau) ELSE CASE WHEN t149.anp IS NULL THEN t158.f1 ELSE t141.qp * t149.anp END - t141.q * t149.an END AS k0f
    FROM (
      SELECT *
      FROM __let12 AS t140
      WHERE t140.qcurve = 'EUR_3M'
    ) AS t141
    LEFT OUTER JOIN (
      SELECT t142.k AS rk, (CAST(CAST(date_diff('day', t142.v, t142.mat) AS DOUBLE) AS DOUBLE) / 360.0E0) AS tau
      FROM __let7 AS t142
    ) AS t143 ON t141.qk = t143.rk
    LEFT OUTER JOIN (
      SELECT t147.xsid AS asid, t147.k AS ak, t147.an, LAG(t147.an) OVER (PARTITION BY t147.xsid ORDER BY t147.k NULLS LAST) AS anp
      FROM (
        SELECT t146.xsid, t145.k, SUM(t145.yf * t146.dv) AS an
        FROM (
          SELECT *
          FROM __let5 AS t144
          WHERE t144.ikind = 'SWAP' AND t144.kind = 'FIXED'
        ) AS t145
        JOIN __let16 AS t146 ON t145.pay = t146.xpay
        GROUP BY t146.xsid, t145.k
      ) AS t147
    ) AS t149 ON t141.sid = t149.asid AND t141.qk = t149.ak
    LEFT OUTER JOIN (
      SELECT t155.sid AS fsid, t152.k AS fk1, SUM(t152.yf * t155.q * t156.dv) AS f1
      FROM (
        SELECT *
        FROM __let6 AS t150
        JOIN __let8 AS t151 ON t150.curve = t151.pc AND t150.k = t151.pk
        WHERE t150.mat <= t151.pp
      ) AS t152
      JOIN (
        SELECT t153.curve AS fc, t153.k AS fk, t153.v AS fv, t153.mat AS fmat
        FROM __let7 AS t153
      ) AS t154 ON t152.curve = t154.fc AND t152.v = t154.fv AND t152.mat = t154.fmat
      JOIN __let12 AS t155 ON t154.fc = t155.qcurve AND t154.fk = t155.qk
      JOIN __let16 AS t156 ON t155.sid = t156.xsid AND t152.pay = t156.xpay
      GROUP BY t155.sid, t152.k
    ) AS t158 ON t141.sid = t158.fsid AND t141.qk = t158.fk1
  ) AS t159 ON t139.sid = t159.ksid AND t139.k = t159.kk), __let18 AS (SELECT *
  FROM (
    WITH RECURSIVE __WALK0 AS (SELECT t160.csid AS sid, t160.ccurve AS curve, 1 AS k, 0 AS it, t160.g AS u, t160.g - t160.g AS dl, t160.g - t160.g AS zp, t160.g - t160.g AS zpp, t160.g - t160.g + 1.0E0 AS ps
      FROM __let17 AS t160
      WHERE t160.ck = 1
      UNION ALL
      SELECT t161.sid AS sid, t161.curve AS curve, CASE WHEN t161.it > 0 AND abs(t161.dl) <= 1.0E-10 THEN t161.k + 1 ELSE t161.k END AS k, CASE WHEN t161.it > 0 AND abs(t161.dl) <= 1.0E-10 THEN 0 ELSE t161.it + 1 END AS it, t161.u - t161.dl AS u, CASE WHEN t161.it > 0 AND abs(t161.dl) <= 1.0E-10 THEN 0.0E0 WHEN 0.0E0 - t163.b_1 * (t162.c_1 * exp(0.0E0 - (t163.a2_1 * t161.zpp + t163.a_1 * t161.zp + t163.b_1 * (t161.u - t161.dl)))) + (0.0E0 - t163.b_2 * (t162.c_2 * exp(0.0E0 - (t163.a2_2 * t161.zpp + t163.a_2 * t161.zp + t163.b_2 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_3 * (t162.c_3 * exp(0.0E0 - (t163.a2_3 * t161.zpp + t163.a_3 * t161.zp + t163.b_3 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_4 * (t162.c_4 * exp(0.0E0 - (t163.a2_4 * t161.zpp + t163.a_4 * t161.zp + t163.b_4 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_5 * (t162.c_5 * exp(0.0E0 - (t163.a2_5 * t161.zpp + t163.a_5 * t161.zp + t163.b_5 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_6 * (t162.c_6 * exp(0.0E0 - (t163.a2_6 * t161.zpp + t163.a_6 * t161.zp + t163.b_6 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_7 * (t162.c_7 * exp(0.0E0 - (t163.a2_7 * t161.zpp + t163.a_7 * t161.zp + t163.b_7 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_8 * (t162.c_8 * exp(0.0E0 - (t163.a2_8 * t161.zpp + t163.a_8 * t161.zp + t163.b_8 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_9 * (t162.c_9 * exp(0.0E0 - (t163.a2_9 * t161.zpp + t163.a_9 * t161.zp + t163.b_9 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_10 * (t162.c_10 * exp(0.0E0 - (t163.a2_10 * t161.zpp + t163.a_10 * t161.zp + t163.b_10 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_11 * (t162.c_11 * exp(0.0E0 - (t163.a2_11 * t161.zpp + t163.a_11 * t161.zp + t163.b_11 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_12 * (t162.c_12 * exp(0.0E0 - (t163.a2_12 * t161.zpp + t163.a_12 * t161.zp + t163.b_12 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_13 * (t162.c_13 * exp(0.0E0 - (t163.a2_13 * t161.zpp + t163.a_13 * t161.zp + t163.b_13 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_14 * (t162.c_14 * exp(0.0E0 - (t163.a2_14 * t161.zpp + t163.a_14 * t161.zp + t163.b_14 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_15 * (t162.c_15 * exp(0.0E0 - (t163.a2_15 * t161.zpp + t163.a_15 * t161.zp + t163.b_15 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_16 * (t162.c_16 * exp(0.0E0 - (t163.a2_16 * t161.zpp + t163.a_16 * t161.zp + t163.b_16 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_17 * (t162.c_17 * exp(0.0E0 - (t163.a2_17 * t161.zpp + t163.a_17 * t161.zp + t163.b_17 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_18 * (t162.c_18 * exp(0.0E0 - (t163.a2_18 * t161.zpp + t163.a_18 * t161.zp + t163.b_18 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_19 * (t162.c_19 * exp(0.0E0 - (t163.a2_19 * t161.zpp + t163.a_19 * t161.zp + t163.b_19 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_20 * (t162.c_20 * exp(0.0E0 - (t163.a2_20 * t161.zpp + t163.a_20 * t161.zp + t163.b_20 * (t161.u - t161.dl))))) = 0 THEN error(chr(31) || ('LG#1') || chr(31)) ELSE (CAST(t162.k0 + t162.k1 * t161.ps + t162.c_1 * exp(0.0E0 - (t163.a2_1 * t161.zpp + t163.a_1 * t161.zp + t163.b_1 * (t161.u - t161.dl))) + t162.c_2 * exp(0.0E0 - (t163.a2_2 * t161.zpp + t163.a_2 * t161.zp + t163.b_2 * (t161.u - t161.dl))) + t162.c_3 * exp(0.0E0 - (t163.a2_3 * t161.zpp + t163.a_3 * t161.zp + t163.b_3 * (t161.u - t161.dl))) + t162.c_4 * exp(0.0E0 - (t163.a2_4 * t161.zpp + t163.a_4 * t161.zp + t163.b_4 * (t161.u - t161.dl))) + t162.c_5 * exp(0.0E0 - (t163.a2_5 * t161.zpp + t163.a_5 * t161.zp + t163.b_5 * (t161.u - t161.dl))) + t162.c_6 * exp(0.0E0 - (t163.a2_6 * t161.zpp + t163.a_6 * t161.zp + t163.b_6 * (t161.u - t161.dl))) + t162.c_7 * exp(0.0E0 - (t163.a2_7 * t161.zpp + t163.a_7 * t161.zp + t163.b_7 * (t161.u - t161.dl))) + t162.c_8 * exp(0.0E0 - (t163.a2_8 * t161.zpp + t163.a_8 * t161.zp + t163.b_8 * (t161.u - t161.dl))) + t162.c_9 * exp(0.0E0 - (t163.a2_9 * t161.zpp + t163.a_9 * t161.zp + t163.b_9 * (t161.u - t161.dl))) + t162.c_10 * exp(0.0E0 - (t163.a2_10 * t161.zpp + t163.a_10 * t161.zp + t163.b_10 * (t161.u - t161.dl))) + t162.c_11 * exp(0.0E0 - (t163.a2_11 * t161.zpp + t163.a_11 * t161.zp + t163.b_11 * (t161.u - t161.dl))) + t162.c_12 * exp(0.0E0 - (t163.a2_12 * t161.zpp + t163.a_12 * t161.zp + t163.b_12 * (t161.u - t161.dl))) + t162.c_13 * exp(0.0E0 - (t163.a2_13 * t161.zpp + t163.a_13 * t161.zp + t163.b_13 * (t161.u - t161.dl))) + t162.c_14 * exp(0.0E0 - (t163.a2_14 * t161.zpp + t163.a_14 * t161.zp + t163.b_14 * (t161.u - t161.dl))) + t162.c_15 * exp(0.0E0 - (t163.a2_15 * t161.zpp + t163.a_15 * t161.zp + t163.b_15 * (t161.u - t161.dl))) + t162.c_16 * exp(0.0E0 - (t163.a2_16 * t161.zpp + t163.a_16 * t161.zp + t163.b_16 * (t161.u - t161.dl))) + t162.c_17 * exp(0.0E0 - (t163.a2_17 * t161.zpp + t163.a_17 * t161.zp + t163.b_17 * (t161.u - t161.dl))) + t162.c_18 * exp(0.0E0 - (t163.a2_18 * t161.zpp + t163.a_18 * t161.zp + t163.b_18 * (t161.u - t161.dl))) + t162.c_19 * exp(0.0E0 - (t163.a2_19 * t161.zpp + t163.a_19 * t161.zp + t163.b_19 * (t161.u - t161.dl))) + t162.c_20 * exp(0.0E0 - (t163.a2_20 * t161.zpp + t163.a_20 * t161.zp + t163.b_20 * (t161.u - t161.dl))) AS DOUBLE) / CAST(0.0E0 - t163.b_1 * (t162.c_1 * exp(0.0E0 - (t163.a2_1 * t161.zpp + t163.a_1 * t161.zp + t163.b_1 * (t161.u - t161.dl)))) + (0.0E0 - t163.b_2 * (t162.c_2 * exp(0.0E0 - (t163.a2_2 * t161.zpp + t163.a_2 * t161.zp + t163.b_2 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_3 * (t162.c_3 * exp(0.0E0 - (t163.a2_3 * t161.zpp + t163.a_3 * t161.zp + t163.b_3 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_4 * (t162.c_4 * exp(0.0E0 - (t163.a2_4 * t161.zpp + t163.a_4 * t161.zp + t163.b_4 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_5 * (t162.c_5 * exp(0.0E0 - (t163.a2_5 * t161.zpp + t163.a_5 * t161.zp + t163.b_5 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_6 * (t162.c_6 * exp(0.0E0 - (t163.a2_6 * t161.zpp + t163.a_6 * t161.zp + t163.b_6 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_7 * (t162.c_7 * exp(0.0E0 - (t163.a2_7 * t161.zpp + t163.a_7 * t161.zp + t163.b_7 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_8 * (t162.c_8 * exp(0.0E0 - (t163.a2_8 * t161.zpp + t163.a_8 * t161.zp + t163.b_8 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_9 * (t162.c_9 * exp(0.0E0 - (t163.a2_9 * t161.zpp + t163.a_9 * t161.zp + t163.b_9 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_10 * (t162.c_10 * exp(0.0E0 - (t163.a2_10 * t161.zpp + t163.a_10 * t161.zp + t163.b_10 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_11 * (t162.c_11 * exp(0.0E0 - (t163.a2_11 * t161.zpp + t163.a_11 * t161.zp + t163.b_11 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_12 * (t162.c_12 * exp(0.0E0 - (t163.a2_12 * t161.zpp + t163.a_12 * t161.zp + t163.b_12 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_13 * (t162.c_13 * exp(0.0E0 - (t163.a2_13 * t161.zpp + t163.a_13 * t161.zp + t163.b_13 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_14 * (t162.c_14 * exp(0.0E0 - (t163.a2_14 * t161.zpp + t163.a_14 * t161.zp + t163.b_14 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_15 * (t162.c_15 * exp(0.0E0 - (t163.a2_15 * t161.zpp + t163.a_15 * t161.zp + t163.b_15 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_16 * (t162.c_16 * exp(0.0E0 - (t163.a2_16 * t161.zpp + t163.a_16 * t161.zp + t163.b_16 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_17 * (t162.c_17 * exp(0.0E0 - (t163.a2_17 * t161.zpp + t163.a_17 * t161.zp + t163.b_17 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_18 * (t162.c_18 * exp(0.0E0 - (t163.a2_18 * t161.zpp + t163.a_18 * t161.zp + t163.b_18 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_19 * (t162.c_19 * exp(0.0E0 - (t163.a2_19 * t161.zpp + t163.a_19 * t161.zp + t163.b_19 * (t161.u - t161.dl))))) + (0.0E0 - t163.b_20 * (t162.c_20 * exp(0.0E0 - (t163.a2_20 * t161.zpp + t163.a_20 * t161.zp + t163.b_20 * (t161.u - t161.dl))))) AS DOUBLE)) END AS dl, CASE WHEN t161.it > 0 AND abs(t161.dl) <= 1.0E-10 THEN t161.u - t161.dl ELSE t161.zp END AS zp, CASE WHEN t161.it > 0 AND abs(t161.dl) <= 1.0E-10 THEN t161.zp ELSE t161.zpp END AS zpp, CASE WHEN t161.it > 0 AND abs(t161.dl) <= 1.0E-10 AND t161.k = 1 THEN exp(0.0E0 - t163.pst * (t161.u - t161.dl)) ELSE t161.ps END AS ps
      FROM __WALK0 AS t161
      JOIN __let17 AS t162 ON t161.sid = t162.csid AND t161.curve = t162.ccurve AND t161.k = t162.ck AND t161.it < 30
      JOIN __let14 AS t163 ON t161.curve = t163.sc AND t161.k = t163.sk)
    SELECT *
    FROM __WALK0 AS t164
  ) AS t165)
SELECT t175.sid AS sid, t175.curve AS curve, t175.k AS k, t175.label AS label, t175.kd AS kd, t175.z AS z
FROM (
  SELECT t168.sid AS sid, t168.curve AS curve, t168.kk AS k, t169.ilabel AS label, t170.pdate AS kd, t168.z AS z
  FROM (
    SELECT *
    FROM (
      SELECT t123.sid AS sid, t123.curve AS curve, t123.k - 1 AS kk, t123.zp AS z
      FROM __let15 AS t123
      WHERE t123.it = 0 AND t123.k >= 2
      UNION ALL
      SELECT t166.sid AS sid, t166.curve AS curve, t166.k - 1 AS kk, t166.zp AS z
      FROM __let18 AS t166
      WHERE t166.it = 0 AND t166.k >= 2
    ) AS t167
    WHERE t167.sid <= 20 OR coalesce(t167.sid IN (97, 1000, 9999, 99999), FALSE)
  ) AS t168
  JOIN __let4 AS t169 ON t168.curve = t169.icurve AND t168.kk = t169.ik
  JOIN __let8 AS t170 ON t168.curve = t170.pc AND t168.kk = t170.pk
  UNION ALL
  SELECT -1 AS sid, t174.curve AS curve, t174.n AS k, '' AS label, CAST(DATE '2026-12-21' + to_days(0) AS DATE) AS kd, CAST(t174.n AS DOUBLE) - CAST(t174.n AS DOUBLE) AS z
  FROM (
    SELECT t173.curve, COUNT(t173.kk) AS n
    FROM (
      SELECT t171.curve AS curve, t171.k - 1 AS kk
      FROM __let15 AS t171
      WHERE t171.it = 0 AND t171.k >= 2
      UNION ALL
      SELECT t172.curve AS curve, t172.k - 1 AS kk
      FROM __let18 AS t172
      WHERE t172.it = 0 AND t172.k >= 2
    ) AS t173
    GROUP BY t173.curve
  ) AS t174
) AS t175
ORDER BY t175.sid NULLS LAST, t175.curve NULLS LAST, t175.k NULLS LAST
