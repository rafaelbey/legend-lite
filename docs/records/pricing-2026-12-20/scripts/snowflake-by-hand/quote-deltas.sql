WITH "__let0" AS (SELECT "t11"."ci" AS "ci", "t11"."k" AS "k", "t11"."d" AS "d", CASE WHEN DAYOFWEEKISO("t11"."d") <= 5 AND "t12"."hd" IS NULL THEN 1 ELSE 0 END AS "biz", DATE_PART(YEAR, "t11"."d") * 12 + DATE_PART(MONTH, "t11"."d") AS "ym", "t11"."ci" * 100000 + "t11"."k" AS "dk", "t11"."ci" * 100000 + SUM(CASE WHEN DAYOFWEEKISO("t11"."d") <= 5 AND "t12"."hd" IS NULL THEN 1 ELSE 0 END) OVER (PARTITION BY "t11"."ci" ORDER BY "t11"."k" NULLS LAST) AS "bk"
  FROM (
    SELECT "t8"."cal" AS "cal", "t8"."ci" AS "ci", CAST("t10".VALUE AS BIGINT) AS "k", CAST(CAST(DATEADD(DAY, CAST("t10".VALUE AS BIGINT), DATE '2026-12-01') AS TIMESTAMP_NTZ) AS DATE) AS "d"
    FROM "CALS" AS "t8"
    CROSS JOIN LATERAL FLATTEN(INPUT => ARRAY_GENERATE_RANGE(0, 9000)) AS "t10"
  ) AS "t11"
  LEFT OUTER JOIN "HOLIDAY" AS "t12" ON "t11"."cal" = "t12"."hcal" AND "t11"."d" = "t12"."hd"),
"__let1" AS (SELECT "t16"."bk" AS "bkey", "t16"."d" AS "bt"
  FROM "__let0" AS "t16"
  WHERE "t16"."biz" = 1),
"__let2" AS (SELECT "t23"."dk" AS "akey", "t23"."biz" AS "biz", "t23"."bk" AS "bk", "t23"."fol" AS "fol", "t23"."pre" AS "pre", CASE WHEN DATE_PART(MONTH, "t23"."fol") = DATE_PART(MONTH, "t23"."d") THEN "t23"."fol" ELSE "t23"."pre" END AS "mf", "t23"."eomb" AS "eomb", CASE WHEN "t23"."nf" IS NULL THEN 0 WHEN DATE_PART(MONTH, "t23"."nf") = DATE_PART(MONTH, "t23"."d") THEN 0 ELSE 1 END AS "beom"
  FROM (
    SELECT "t15"."d", "t15"."biz", "t15"."dk", "t15"."bk", "t18"."fol", "t20"."pre", "t22"."eomb", LEAD("t18"."fol") OVER (PARTITION BY "t15"."ci" ORDER BY "t15"."k" NULLS LAST) AS "nf"
    FROM (
      SELECT "t14"."ci", "t14"."k", "t14"."d", "t14"."biz", "t14"."dk", "t14"."bk", MAX("t14"."bk") OVER (PARTITION BY "t14"."ci", "t14"."ym") AS "mbk"
      FROM "__let0" AS "t14"
    ) AS "t15"
    JOIN (
      SELECT "t17"."bkey" AS "fkey", "t17"."bt" AS "fol"
      FROM "__let1" AS "t17"
    ) AS "t18" ON "t18"."fkey" = "t15"."bk" + 1 - "t15"."biz"
    JOIN (
      SELECT "t19"."bkey" AS "pkey", "t19"."bt" AS "pre"
      FROM "__let1" AS "t19"
    ) AS "t20" ON "t20"."pkey" = "t15"."bk"
    JOIN (
      SELECT "t21"."bkey" AS "ekey", "t21"."bt" AS "eomb"
      FROM "__let1" AS "t21"
    ) AS "t22" ON "t22"."ekey" = "t15"."mbk"
  ) AS "t23"),
"__let3" AS (SELECT "t26"."trade" AS "trade", "t26"."leg" AS "leg", "t26"."dir" AS "dir", "t26"."kind" AS "kind", "t26"."notional" AS "notional", "t26"."start_d" AS "start_d", "t26"."end_d" AS "end_d", "t26"."months" AS "months", "t26"."ci" AS "ci", "t26"."bdc" AS "bdc", "t26"."eom" AS "eom", "t26"."pci" AS "pci", "t26"."paylag" AS "paylag", "t26"."dc" AS "dc", "t26"."rate" AS "rate", "t26"."idx" AS "idx", "t26"."lookback" AS "lookback", "t26"."lockout" AS "lockout", "t26"."dcid" AS "dcid", CASE WHEN "t26"."bdc" = 'F' THEN "t26"."s_fol" WHEN "t26"."bdc" = 'P' THEN "t26"."s_pre" ELSE "t26"."s_mf" END AS "sa", CASE WHEN "t26"."bdc" = 'F' THEN "t28"."t_fol" WHEN "t26"."bdc" = 'P' THEN "t28"."t_pre" ELSE "t28"."t_mf" END AS "ta", "t28"."t_beom" AS "tbeom", CASE WHEN DATE_PART(MONTH, CAST(CAST(DATEADD(DAY, 1, "t26"."end_d") AS TIMESTAMP_NTZ) AS DATE)) = DATE_PART(MONTH, "t26"."end_d") THEN 0 ELSE 1 END AS "ceom"
  FROM (
    SELECT "t7"."trade", "t7"."leg", "t7"."dir", "t7"."kind", "t7"."notional", "t7"."start_d", "t7"."end_d", "t7"."months", "t7"."bdc", "t7"."eom", "t7"."paylag", "t7"."dc", "t7"."rate", "t7"."idx", "t7"."lookback", "t7"."lockout", "t7"."ci", "t7"."pci", "t7"."dcid", "t25"."s_fol", "t25"."s_pre", "t25"."s_mf", "t7"."ci" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t7"."end_d") AS "t_key"
    FROM (
      SELECT 1 AS "__d7", "t0"."trade", "t0"."leg", "t0"."dir", "t0"."kind", "t0"."notional", "t0"."start_d", "t0"."end_d", "t0"."months", "t0"."bdc", "t0"."eom", "t0"."paylag", "t0"."dc", "t0"."rate", "t0"."idx", "t0"."lookback", "t0"."lockout", "t2"."ci", "t4"."pci", "t6"."dcid", "t2"."ci" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t0"."start_d") AS "s_key"
      FROM "LEGS" AS "t0"
      JOIN (
        SELECT "t1"."cal" AS "lc1", "t1"."ci" AS "ci"
        FROM "CALS" AS "t1"
      ) AS "t2" ON "t0"."cal" = "t2"."lc1"
      JOIN (
        SELECT "t3"."cal" AS "lc2", "t3"."ci" AS "pci"
        FROM "CALS" AS "t3"
      ) AS "t4" ON "t0"."paycal" = "t4"."lc2"
      JOIN (
        SELECT "t5"."curve" AS "dcn", "t5"."cid" AS "dcid"
        FROM "CURVES" AS "t5"
      ) AS "t6" ON "t6"."dcn" = CASE WHEN "t0"."ccy" = 'EUR' THEN 'EUR_D' ELSE 'USD_D' END
    ) UNPIVOT ("__o7" FOR "__c7" IN ("__d7")) AS "t7"
    JOIN (
      SELECT "t24"."akey" AS "s_k", "t24"."fol" AS "s_fol", "t24"."pre" AS "s_pre", "t24"."mf" AS "s_mf"
      FROM "__let2" AS "t24"
    ) AS "t25" ON "t7"."s_key" = "t25"."s_k"
  ) AS "t26"
  JOIN (
    SELECT "t27"."akey" AS "t_k", "t27"."fol" AS "t_fol", "t27"."pre" AS "t_pre", "t27"."mf" AS "t_mf", "t27"."beom" AS "t_beom"
    FROM "__let2" AS "t27"
  ) AS "t28" ON "t26"."t_key" = "t28"."t_k"),
"__let4" AS (SELECT "w48"."st", "w48"."sl", "w48"."s", "w48"."e", "w48"."dir", "w48"."kind", "w48"."notional", "w48"."rate", "w48"."idx", "w48"."lookback", "w48"."lockout", "w48"."dcid", CASE WHEN "w48"."paylag" = 0 THEN CASE WHEN "w48"."bdc" = 'F' THEN "w48"."p_fol" WHEN "w48"."bdc" = 'P' THEN "w48"."p_pre" ELSE "w48"."p_mf" END ELSE "t50"."pl" END AS "pay", CASE WHEN "w48"."dc" = 'ACT_360' THEN (CAST(CAST(DATEDIFF(DAY, "w48"."s", "w48"."e") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) WHEN "w48"."dc" = 'ACT_365F' THEN (CAST(CAST(DATEDIFF(DAY, "w48"."s", "w48"."e") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) WHEN "w48"."dc" = '30_360' THEN (CAST(CAST(360 * (DATE_PART(YEAR, "w48"."e") - DATE_PART(YEAR, "w48"."s")) + 30 * (DATE_PART(MONTH, "w48"."e") - DATE_PART(MONTH, "w48"."s")) + (CASE WHEN DATE_PART(DAY, "w48"."e") = 31 AND CASE WHEN DATE_PART(DAY, "w48"."s") = 31 THEN 30 ELSE DATE_PART(DAY, "w48"."s") END = 30 THEN 30 ELSE DATE_PART(DAY, "w48"."e") END - CASE WHEN DATE_PART(DAY, "w48"."s") = 31 THEN 30 ELSE DATE_PART(DAY, "w48"."s") END) AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) WHEN "w48"."dc" = '30E_360' THEN (CAST(CAST(360 * (DATE_PART(YEAR, "w48"."e") - DATE_PART(YEAR, "w48"."s")) + 30 * (DATE_PART(MONTH, "w48"."e") - DATE_PART(MONTH, "w48"."s")) + (CASE WHEN DATE_PART(DAY, "w48"."e") = 31 THEN 30 ELSE DATE_PART(DAY, "w48"."e") END - CASE WHEN DATE_PART(DAY, "w48"."s") = 31 THEN 30 ELSE DATE_PART(DAY, "w48"."s") END) AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) ELSE CAST(DATE_PART(YEAR, "w48"."e") - DATE_PART(YEAR, "w48"."s") - 1 AS DOUBLE) + CASE WHEN CAST(DATEDIFF(DAY, date_from_parts(DATE_PART(YEAR, "w48"."s"), 1, 1), date_from_parts(DATE_PART(YEAR, "w48"."s") + 1, 1, 1)) AS DOUBLE) = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST(CAST(DATEDIFF(DAY, "w48"."s", date_from_parts(DATE_PART(YEAR, "w48"."s") + 1, 1, 1)) AS DOUBLE) AS DOUBLE) / CAST(CAST(DATEDIFF(DAY, date_from_parts(DATE_PART(YEAR, "w48"."s"), 1, 1), date_from_parts(DATE_PART(YEAR, "w48"."s") + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END + CASE WHEN CAST(DATEDIFF(DAY, date_from_parts(DATE_PART(YEAR, "w48"."e"), 1, 1), date_from_parts(DATE_PART(YEAR, "w48"."e") + 1, 1, 1)) AS DOUBLE) = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST(CAST(DATEDIFF(DAY, date_from_parts(DATE_PART(YEAR, "w48"."e"), 1, 1), "w48"."e") AS DOUBLE) AS DOUBLE) / CAST(CAST(DATEDIFF(DAY, date_from_parts(DATE_PART(YEAR, "w48"."e"), 1, 1), date_from_parts(DATE_PART(YEAR, "w48"."e") + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END END AS "yf"
  FROM (SELECT 1 AS "__dw48", "t46".*, "t48".*, "t48"."p_bk" + "t46"."paylag" AS "__kw48" FROM (
    SELECT 1 AS "__d46", "t44"."st", "t44"."sl", "t44"."s", "t44"."e", "t45"."dir", "t45"."kind", "t45"."notional", "t45"."bdc", "t45"."paylag", "t45"."dc", "t45"."rate", "t45"."idx", "t45"."lookback", "t45"."lockout", "t45"."dcid", "t45"."pci" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t44"."e") AS "p_key"
    FROM (
      SELECT "t43"."trade" AS "st", "t43"."leg" AS "sl", "t43"."sd" AS "s", "t43"."ed" AS "e"
      FROM (
        SELECT "t42"."trade", "t42"."leg", "t42"."sd", LEAD("t42"."sd") OVER (PARTITION BY "t42"."trade", "t42"."leg" ORDER BY "t42"."sd" NULLS LAST) AS "ed"
        FROM (
          SELECT 1 AS "__d", "t42".*
          FROM (
            SELECT "t39"."trade" AS "trade", "t39"."leg" AS "leg", "t39"."sd" AS "sd"
            FROM (
              SELECT "t36"."trade", "t36"."leg", "t36"."sa", "t36"."kk", CASE WHEN "t36"."bdc" = 'F' THEN "t36"."r_fol" WHEN "t36"."bdc" = 'P' THEN "t36"."r_pre" ELSE "t36"."r_mf" END AS "ra", CASE WHEN "t36"."eom" = 1 AND "t36"."tbeom" = 1 THEN CASE WHEN "t36"."bdc" = 'F' THEN "t38"."q_fol" WHEN "t36"."bdc" = 'P' THEN "t38"."q_pre" ELSE "t38"."q_mf" END WHEN "t36"."bdc" = 'F' THEN "t36"."r_fol" WHEN "t36"."bdc" = 'P' THEN "t36"."r_pre" ELSE "t36"."r_mf" END AS "sd", MAX("t36"."kk") OVER (PARTITION BY "t36"."trade", "t36"."leg") AS "km"
              FROM (
                SELECT "t33"."trade", "t33"."leg", "t33"."bdc", "t33"."eom", "t33"."sa", "t33"."tbeom", "t33"."kk", "t35"."r_fol", "t35"."r_pre", "t35"."r_mf", "t33"."ci" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t33"."re") AS "q_key"
                FROM (
                  SELECT "t30"."trade", "t30"."leg", "t30"."ci", "t30"."bdc", "t30"."eom", "t30"."sa", "t30"."tbeom", CAST("t32".VALUE AS BIGINT) AS "kk", CAST(CAST(DATEADD(MONTH, 0 - CAST("t32".VALUE AS BIGINT) * "t30"."months", "t30"."end_d") AS TIMESTAMP_NTZ) AS DATE) AS "r0", CASE WHEN "t30"."eom" = 1 AND "t30"."ceom" = 1 THEN CAST(CAST(DATEADD(DAY, -1, CAST(CAST(DATEADD(MONTH, 1, CAST(DATE_TRUNC('month', CAST(CAST(DATEADD(MONTH, 0 - CAST("t32".VALUE AS BIGINT) * "t30"."months", "t30"."end_d") AS TIMESTAMP_NTZ) AS DATE)) AS DATE)) AS TIMESTAMP_NTZ) AS DATE)) AS TIMESTAMP_NTZ) AS DATE) ELSE CAST(CAST(DATEADD(MONTH, 0 - CAST("t32".VALUE AS BIGINT) * "t30"."months", "t30"."end_d") AS TIMESTAMP_NTZ) AS DATE) END AS "rd", CAST(CAST(DATEADD(DAY, -1, CAST(CAST(DATEADD(MONTH, 1, CAST(DATE_TRUNC('month', CASE WHEN "t30"."eom" = 1 AND "t30"."ceom" = 1 THEN CAST(CAST(DATEADD(DAY, -1, CAST(CAST(DATEADD(MONTH, 1, CAST(DATE_TRUNC('month', CAST(CAST(DATEADD(MONTH, 0 - CAST("t32".VALUE AS BIGINT) * "t30"."months", "t30"."end_d") AS TIMESTAMP_NTZ) AS DATE)) AS DATE)) AS TIMESTAMP_NTZ) AS DATE)) AS TIMESTAMP_NTZ) AS DATE) ELSE CAST(CAST(DATEADD(MONTH, 0 - CAST("t32".VALUE AS BIGINT) * "t30"."months", "t30"."end_d") AS TIMESTAMP_NTZ) AS DATE) END) AS DATE)) AS TIMESTAMP_NTZ) AS DATE)) AS TIMESTAMP_NTZ) AS DATE) AS "re", "t30"."ci" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', CASE WHEN "t30"."eom" = 1 AND "t30"."ceom" = 1 THEN CAST(CAST(DATEADD(DAY, -1, CAST(CAST(DATEADD(MONTH, 1, CAST(DATE_TRUNC('month', CAST(CAST(DATEADD(MONTH, 0 - CAST("t32".VALUE AS BIGINT) * "t30"."months", "t30"."end_d") AS TIMESTAMP_NTZ) AS DATE)) AS DATE)) AS TIMESTAMP_NTZ) AS DATE)) AS TIMESTAMP_NTZ) AS DATE) ELSE CAST(CAST(DATEADD(MONTH, 0 - CAST("t32".VALUE AS BIGINT) * "t30"."months", "t30"."end_d") AS TIMESTAMP_NTZ) AS DATE) END) AS "r_key"
                  FROM (
                    SELECT "t29"."trade", "t29"."leg", "t29"."start_d", "t29"."end_d", "t29"."months", "t29"."ci", "t29"."bdc", "t29"."eom", "t29"."sa", "t29"."tbeom", "t29"."ceom", CAST(floor(CASE WHEN CAST("t29"."months" AS DOUBLE) = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST(CAST((DATE_PART(YEAR, "t29"."end_d") - DATE_PART(YEAR, "t29"."start_d")) * 12 + (DATE_PART(MONTH, "t29"."end_d") - DATE_PART(MONTH, "t29"."start_d")) AS DOUBLE) AS DOUBLE) / CAST(CAST("t29"."months" AS DOUBLE) AS DOUBLE)) END) AS BIGINT) + 2 AS "nk"
                    FROM "__let3" AS "t29"
                  ) AS "t30"
                  CROSS JOIN LATERAL FLATTEN(INPUT => ARRAY_GENERATE_RANGE(1, "t30"."nk" + 1)) AS "t32"
                  WHERE CASE WHEN "t30"."eom" = 1 AND "t30"."ceom" = 1 THEN CAST(CAST(DATEADD(DAY, -1, CAST(CAST(DATEADD(MONTH, 1, CAST(DATE_TRUNC('month', CAST(CAST(DATEADD(MONTH, 0 - CAST("t32".VALUE AS BIGINT) * "t30"."months", "t30"."end_d") AS TIMESTAMP_NTZ) AS DATE)) AS DATE)) AS TIMESTAMP_NTZ) AS DATE)) AS TIMESTAMP_NTZ) AS DATE) ELSE CAST(CAST(DATEADD(MONTH, 0 - CAST("t32".VALUE AS BIGINT) * "t30"."months", "t30"."end_d") AS TIMESTAMP_NTZ) AS DATE) END >= "t30"."start_d"
                ) AS "t33"
                JOIN (
                  SELECT "t34"."akey" AS "r_k", "t34"."fol" AS "r_fol", "t34"."pre" AS "r_pre", "t34"."mf" AS "r_mf"
                  FROM "__let2" AS "t34"
                ) AS "t35" ON "t33"."r_key" = "t35"."r_k"
              ) AS "t36"
              JOIN (
                SELECT "t37"."akey" AS "q_k", "t37"."fol" AS "q_fol", "t37"."pre" AS "q_pre", "t37"."mf" AS "q_mf"
                FROM "__let2" AS "t37"
              ) AS "t38" ON "t36"."q_key" = "t38"."q_k"
            ) AS "t39"
            WHERE "t39"."kk" < "t39"."km" OR ("t39"."ra" IS DISTINCT FROM "t39"."sa")
            UNION ALL
            SELECT "t40"."trade" AS "trade", "t40"."leg" AS "leg", "t40"."ta" AS "sd"
            FROM "__let3" AS "t40"
            UNION ALL
            SELECT "t41"."trade" AS "trade", "t41"."leg" AS "leg", "t41"."sa" AS "sd"
            FROM "__let3" AS "t41"
          ) AS "t42"
        ) UNPIVOT ("__o" FOR "__c" IN ("__d")) AS "t42"
        QUALIFY LEAD("t42"."sd") OVER (PARTITION BY "t42"."trade", "t42"."leg" ORDER BY "t42"."sd" NULLS LAST) IS NOT NULL
      ) AS "t43"
    ) AS "t44"
    JOIN "__let3" AS "t45" ON "t44"."st" = "t45"."trade" AND "t44"."sl" = "t45"."leg"
  ) UNPIVOT ("__o46" FOR "__c46" IN ("__d46")) AS "t46"
  JOIN (
    SELECT "t47"."akey" AS "p_k", "t47"."bk" AS "p_bk", "t47"."fol" AS "p_fol", "t47"."pre" AS "p_pre", "t47"."mf" AS "p_mf"
    FROM "__let2" AS "t47"
  ) AS "t48" ON "t46"."p_key" = "t48"."p_k") UNPIVOT ("__ow48" FOR "__cw48" IN ("__dw48")) AS "w48"
  JOIN (
    SELECT "t49"."bkey" AS "pl_n", "t49"."bt" AS "pl"
    FROM "__let1" AS "t49"
  ) AS "t50" ON "t50"."pl_n" = "w48"."__kw48"),
"__let5" AS (SELECT "t61"."curve", "t61"."pillar", "t63"."interp", "t63"."extrap", "t65"."sid", "t61"."z" + "t65"."dz" AS "zz", (CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t61"."kd") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) AS "t", ("t61"."z" + "t65"."dz") * (CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t61"."kd") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) AS "y", LAG((CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t61"."kd") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE))) OVER (PARTITION BY "t65"."sid", "t61"."curve" ORDER BY (CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t61"."kd") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) NULLS LAST) AS "t0", LAG("t61"."z" + "t65"."dz") OVER (PARTITION BY "t65"."sid", "t61"."curve" ORDER BY (CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t61"."kd") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) NULLS LAST) AS "z0", LAG(("t61"."z" + "t65"."dz") * (CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t61"."kd") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE))) OVER (PARTITION BY "t65"."sid", "t61"."curve" ORDER BY (CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t61"."kd") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) NULLS LAST) AS "y0", LEAD((CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t61"."kd") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE))) OVER (PARTITION BY "t65"."sid", "t61"."curve" ORDER BY (CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t61"."kd") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) NULLS LAST) AS "tn", LAG("t61"."pillar") OVER (PARTITION BY "t65"."sid", "t61"."curve" ORDER BY (CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t61"."kd") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) NULLS LAST) AS "p0"
  FROM (
    SELECT "t59"."curve" AS "curve", "t59"."pillar" AS "pillar", "t59"."kd" AS "kd", "t59"."z" AS "z"
    FROM "KNOTS" AS "t59"
    UNION ALL
    SELECT "t60"."curve" AS "curve", "t60"."pillar" AS "pillar", DATE '2026-12-21' AS "kd", "t60"."z" AS "z"
    FROM "KNOTS" AS "t60"
    WHERE "t60"."pillar" = '1W' OR "t60"."curve" = 'EUR_3M' AND "t60"."pillar" = '3M'
  ) AS "t61"
  JOIN (
    SELECT "t62"."curve" AS "cc", "t62"."interp" AS "interp", "t62"."extrap" AS "extrap"
    FROM "CURVES" AS "t62"
  ) AS "t63" ON "t61"."curve" = "t63"."cc"
  JOIN (
    SELECT "t64"."sid", "t64"."scurve", "t64"."spillar", "t64"."dz"
    FROM "SCEN" AS "t64"
    WHERE "t64"."sid" = 0
  ) AS "t65" ON "t61"."curve" = "t65"."scurve" AND "t61"."pillar" = "t65"."spillar"),
"__let6" AS (SELECT "t58"."gc", "t58"."gkey", "t58"."t", "t68"."interp", "t68"."extrap", "t68"."kind", "t68"."a", "t68"."b", "t68"."za", "t68"."zb", "t68"."ya", "t68"."yb", "t68"."sl", "t68"."pa", "t68"."pb", "t68"."ta"
  FROM (
    SELECT "t55"."sid" AS "gs", "t53"."curve" AS "gc", ("t55"."sid" * 10 + "t53"."cid") * 100000 + CAST("t57".VALUE AS BIGINT) AS "gkey", (CAST(CAST(CAST("t57".VALUE AS BIGINT) AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) AS "t"
    FROM "CURVES" AS "t53"
    JOIN (
      SELECT "t54"."sid" AS "sid"
      FROM "SCEN" AS "t54"
      WHERE "t54"."sid" = 0 AND "t54"."scurve" = 'EUR_D' AND "t54"."spillar" = '1W'
    ) AS "t55" ON TRUE
    CROSS JOIN LATERAL FLATTEN(INPUT => ARRAY_GENERATE_RANGE(0, 8600)) AS "t57"
  ) AS "t58"
  JOIN (
    SELECT "t66"."sid" AS "ss", "t66"."curve" AS "sc", "t66"."interp" AS "interp", "t66"."extrap" AS "extrap", 'I' AS "kind", "t66"."t0" AS "a", "t66"."t" AS "b", "t66"."z0" AS "za", "t66"."zz" AS "zb", "t66"."y0" AS "ya", "t66"."y" AS "yb", CAST(0.0 AS NUMBER(1,1)) AS "sl", "t66"."p0" AS "pa", "t66"."pillar" AS "pb", CAST(0.0 AS NUMBER(1,1)) AS "ta"
    FROM "__let5" AS "t66"
    WHERE "t66"."t0" IS NOT NULL
    UNION ALL
    SELECT "t67"."sid" AS "ss", "t67"."curve" AS "sc", "t67"."interp" AS "interp", "t67"."extrap" AS "extrap", 'E' AS "kind", "t67"."t" AS "a", CAST(1000000.0 AS NUMBER(8,1)) AS "b", "t67"."zz" AS "za", "t67"."zz" AS "zb", "t67"."y" AS "ya", "t67"."y" AS "yb", CASE WHEN "t67"."extrap" = 'FLAT_ZERO' THEN "t67"."zz" WHEN "t67"."interp" = 'LINEAR_ZERO' THEN "t67"."zz" + "t67"."t" * CASE WHEN "t67"."t" - "t67"."t0" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t67"."zz" - "t67"."z0" AS DOUBLE) / CAST("t67"."t" - "t67"."t0" AS DOUBLE)) END WHEN "t67"."t" - "t67"."t0" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t67"."y" - "t67"."y0" AS DOUBLE) / CAST("t67"."t" - "t67"."t0" AS DOUBLE)) END AS "sl", "t67"."p0" AS "pa", "t67"."pillar" AS "pb", "t67"."t0" AS "ta"
    FROM "__let5" AS "t67"
    WHERE "t67"."tn" IS NULL
  ) AS "t68" ON "t58"."gs" = "t68"."ss" AND "t58"."gc" = "t68"."sc" AND "t58"."t" >= "t68"."a" AND "t58"."t" <= "t68"."b" AND ("t58"."t" > "t68"."a" OR "t68"."a" = CAST(0.0 AS NUMBER(1,1)))),
"__let7" AS (SELECT "t69"."gkey" AS "gkey", exp(CAST(0.0 AS NUMBER(1,1)) - CASE WHEN "t69"."kind" = 'E' THEN "t69"."ya" + "t69"."sl" * ("t69"."t" - "t69"."a") WHEN "t69"."interp" = 'LINEAR_ZERO' THEN ("t69"."za" + ("t69"."zb" - "t69"."za") * CASE WHEN "t69"."b" - "t69"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t69"."t" - "t69"."a" AS DOUBLE) / CAST("t69"."b" - "t69"."a" AS DOUBLE)) END) * "t69"."t" ELSE "t69"."ya" + ("t69"."yb" - "t69"."ya") * CASE WHEN "t69"."b" - "t69"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t69"."t" - "t69"."a" AS DOUBLE) / CAST("t69"."b" - "t69"."a" AS DOUBLE)) END END) AS "df"
  FROM "__let6" AS "t69"),
"__let8" AS (SELECT "t100"."trade", "t100"."pay", "t100"."dcid", "t100"."pcid", "t100"."v", "t100"."mat", CAST("t100"."dir" AS DOUBLE) * ("t100"."notional" * (CASE WHEN (CAST(CAST(DATEDIFF(DAY, "t100"."v", "t100"."mat") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST(CASE WHEN "t100"."qm" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t100"."qv" AS DOUBLE) / CAST("t100"."qm" AS DOUBLE)) END - CAST(1.0 AS NUMBER(2,1)) AS DOUBLE) / CAST((CAST(CAST(DATEDIFF(DAY, "t100"."v", "t100"."mat") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) AS DOUBLE)) END + "t100"."rate") * "t100"."yf") * "t102"."pd" AS "pv", CAST("t100"."dir" AS DOUBLE) * "t100"."notional" * "t100"."yf" * "t102"."pd" * CASE WHEN (CAST(CAST(DATEDIFF(DAY, "t100"."v", "t100"."mat") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST(CASE WHEN "t100"."qm" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t100"."qv" AS DOUBLE) / CAST("t100"."qm" AS DOUBLE)) END AS DOUBLE) / CAST((CAST(CAST(DATEDIFF(DAY, "t100"."v", "t100"."mat") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) AS DOUBLE)) END AS "kk"
  FROM (
    SELECT "t97"."trade", "t97"."dir", "t97"."pay", "t97"."dcid", "t97"."pcid", "t97"."v", "t97"."mat", "t97"."notional", "t97"."rate", "t97"."yf", "t97"."qv", "t99"."qm", "t97"."dcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t97"."pay") AS "pd_key"
    FROM (
      SELECT "t94"."trade", "t94"."dir", "t94"."pay", "t94"."dcid", "t94"."pcid", "t94"."v", "t94"."mat", "t94"."notional", "t94"."rate", "t94"."yf", "t96"."qv", "t94"."pcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t94"."mat") AS "qm_key"
      FROM (
        SELECT 1 AS "__d94", "t91"."st" AS "trade", "t91"."dir" AS "dir", "t91"."pay" AS "pay", "t91"."dcid" AS "dcid", "t91"."pcid" AS "pcid", "t91"."v" AS "v", CASE WHEN "t91"."ieom" = 1 AND "t91"."j_beom" = 1 THEN "t93"."m_eomb" WHEN "t91"."ibdc" = 'F' THEN "t93"."m_fol" WHEN "t91"."ibdc" = 'P' THEN "t93"."m_pre" ELSE "t93"."m_mf" END AS "mat", "t91"."notional" AS "notional", "t91"."rate" AS "rate", "t91"."yf" AS "yf", "t91"."pcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t91"."v") AS "qv_key"
        FROM (
          SELECT "t88"."st", "t88"."dir", "t88"."notional", "t88"."rate", "t88"."dcid", "t88"."pay", "t88"."yf", "t88"."ibdc", "t88"."ieom", "t88"."pcid", "t88"."v", "t90"."j_beom", "t88"."ici" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t88"."v3") AS "m_key"
          FROM (
            SELECT 1 AS "__d88", "t85"."st", "t85"."dir", "t85"."notional", "t85"."rate", "t85"."dcid", "t85"."pay", "t85"."yf", "t85"."ici", "t85"."ibdc", "t85"."ieom", "t85"."pcid", "t87"."i_fol" AS "v", CAST(CAST(DATEADD(MONTH, "t85"."tenor", "t87"."i_fol") AS TIMESTAMP_NTZ) AS DATE) AS "v3", "t85"."ici" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t87"."i_fol") AS "j_key"
            FROM (
              SELECT 1 AS "__d85", "t78"."st", "t78"."dir", "t78"."notional", "t78"."rate", "t78"."dcid", "t78"."pay", "t78"."yf", "t84"."tenor", "t84"."ici", "t84"."ibdc", "t84"."ieom", "t84"."pcid", "t84"."ici" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t78"."s") AS "i_key"
              FROM (
                SELECT "t77"."st", "t77"."s", "t77"."dir", "t77"."notional", "t77"."rate", "t77"."idx", "t77"."dcid", "t77"."pay", "t77"."yf"
                FROM "__let4" AS "t77"
                WHERE "t77"."kind" = 'IBOR'
              ) AS "t78"
              JOIN (
                SELECT "t79"."idx" AS "ix", "t79"."tenor" AS "tenor", "t81"."ici" AS "ici", "t79"."ibdc" AS "ibdc", "t79"."ieom" AS "ieom", "t83"."pcid" AS "pcid"
                FROM "INDICES" AS "t79"
                JOIN (
                  SELECT "t80"."cal" AS "ixc", "t80"."ci" AS "ici"
                  FROM "CALS" AS "t80"
                ) AS "t81" ON "t79"."icl" = "t81"."ixc"
                JOIN (
                  SELECT "t82"."curve" AS "ixp", "t82"."cid" AS "pcid"
                  FROM "CURVES" AS "t82"
                ) AS "t83" ON "t79"."pcurve" = "t83"."ixp"
              ) AS "t84" ON "t78"."idx" = "t84"."ix"
            ) UNPIVOT ("__o85" FOR "__c85" IN ("__d85")) AS "t85"
            JOIN (
              SELECT "t86"."akey" AS "i_k", "t86"."fol" AS "i_fol"
              FROM "__let2" AS "t86"
            ) AS "t87" ON "t85"."i_key" = "t87"."i_k"
          ) UNPIVOT ("__o88" FOR "__c88" IN ("__d88")) AS "t88"
          JOIN (
            SELECT "t89"."akey" AS "j_k", "t89"."beom" AS "j_beom"
            FROM "__let2" AS "t89"
          ) AS "t90" ON "t88"."j_key" = "t90"."j_k"
        ) AS "t91"
        JOIN (
          SELECT "t92"."akey" AS "m_k", "t92"."fol" AS "m_fol", "t92"."pre" AS "m_pre", "t92"."mf" AS "m_mf", "t92"."eomb" AS "m_eomb"
          FROM "__let2" AS "t92"
        ) AS "t93" ON "t91"."m_key" = "t93"."m_k"
        WHERE "t91"."pay" > DATE '2026-12-21'
      ) UNPIVOT ("__o94" FOR "__c94" IN ("__d94")) AS "t94"
      JOIN (
        SELECT "t95"."gkey" AS "qv_k", "t95"."df" AS "qv"
        FROM "__let7" AS "t95"
      ) AS "t96" ON "t94"."qv_key" = "t96"."qv_k"
    ) AS "t97"
    JOIN (
      SELECT "t98"."gkey" AS "qm_k", "t98"."df" AS "qm"
      FROM "__let7" AS "t98"
    ) AS "t99" ON "t97"."qm_key" = "t99"."qm_k"
  ) AS "t100"
  JOIN (
    SELECT "t101"."gkey" AS "pd_k", "t101"."df" AS "pd"
    FROM "__let7" AS "t101"
  ) AS "t102" ON "t100"."pd_key" = "t102"."pd_k"),
"__let9" AS (SELECT "t135"."st" AS "st", "t135"."sl" AS "sl", "t135"."s" AS "s", "t135"."e" AS "e", "t135"."dir" AS "dir", "t135"."pay" AS "pay", "t135"."dcid" AS "dcid", "t135"."pcid" AS "pcid", "t135"."notional" AS "notional", "t135"."rate" AS "rate", "t135"."yf" AS "yf", "t135"."lookback" AS "lookback", "t135"."lockout" AS "lockout", "t135"."os_bk" AS "os_bk", "t135"."n" AS "n", "t135"."ilo" AS "ilo", "t135"."ihi" AS "ihi", "t137"."v0" AS "v0", "t139"."vt" AS "vt"
  FROM (
    SELECT 1 AS "__d135", "t132"."st", "t132"."sl", "t132"."s", "t132"."e", "t132"."dir", "t132"."notional", "t132"."rate", "t132"."lookback", "t132"."lockout", "t132"."dcid", "t132"."pay", "t132"."yf", "t132"."pcid", "t132"."os_bk", "t134"."oe_bk" + 1 - "t134"."oe_biz" - "t132"."os_bk" AS "n", CASE WHEN "t132"."lookback" = 0 THEN "t132"."os_bk" + ("t134"."oe_bk" + 1 - "t134"."oe_biz" - "t132"."os_bk" - "t132"."lockout") ELSE "t132"."os_bk" END AS "ilo", "t132"."os_bk" + ("t134"."oe_bk" + 1 - "t134"."oe_biz" - "t132"."os_bk" - 1) AS "ihi"
    FROM (
      SELECT "t129"."st", "t129"."sl", "t129"."s", "t129"."e", "t129"."dir", "t129"."notional", "t129"."rate", "t129"."lookback", "t129"."lockout", "t129"."dcid", "t129"."pay", "t129"."yf", "t129"."pcid", "t131"."os_bk", "t129"."ici" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t129"."e") AS "oe_key"
      FROM (
        SELECT 1 AS "__d129", "t122"."st", "t122"."sl", "t122"."s", "t122"."e", "t122"."dir", "t122"."notional", "t122"."rate", "t122"."lookback", "t122"."lockout", "t122"."dcid", "t122"."pay", "t122"."yf", "t128"."ici", "t128"."pcid", "t128"."ici" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t122"."s") AS "os_key"
        FROM (
          SELECT "t121"."st", "t121"."sl", "t121"."s", "t121"."e", "t121"."dir", "t121"."notional", "t121"."rate", "t121"."idx", "t121"."lookback", "t121"."lockout", "t121"."dcid", "t121"."pay", "t121"."yf"
          FROM "__let4" AS "t121"
          WHERE "t121"."kind" = 'OIS'
        ) AS "t122"
        JOIN (
          SELECT "t123"."idx" AS "ix", "t125"."ici" AS "ici", "t127"."pcid" AS "pcid"
          FROM "INDICES" AS "t123"
          JOIN (
            SELECT "t124"."cal" AS "ixc", "t124"."ci" AS "ici"
            FROM "CALS" AS "t124"
          ) AS "t125" ON "t123"."icl" = "t125"."ixc"
          JOIN (
            SELECT "t126"."curve" AS "ixp", "t126"."cid" AS "pcid"
            FROM "CURVES" AS "t126"
          ) AS "t127" ON "t123"."pcurve" = "t127"."ixp"
        ) AS "t128" ON "t122"."idx" = "t128"."ix"
      ) UNPIVOT ("__o129" FOR "__c129" IN ("__d129")) AS "t129"
      JOIN (
        SELECT "t130"."akey" AS "os_k", "t130"."bk" AS "os_bk"
        FROM "__let2" AS "t130"
      ) AS "t131" ON "t129"."os_key" = "t131"."os_k"
    ) AS "t132"
    JOIN (
      SELECT "t133"."akey" AS "oe_k", "t133"."bk" AS "oe_bk", "t133"."biz" AS "oe_biz"
      FROM "__let2" AS "t133"
    ) AS "t134" ON "t132"."oe_key" = "t134"."oe_k"
  ) UNPIVOT ("__o135" FOR "__c135" IN ("__d135")) AS "t135"
  JOIN (
    SELECT "t136"."bkey" AS "v0_n", "t136"."bt" AS "v0"
    FROM "__let1" AS "t136"
  ) AS "t137" ON "t137"."v0_n" = "t135"."os_bk"
  JOIN (
    SELECT "t138"."bkey" AS "vt_n", "t138"."bt" AS "vt"
    FROM "__let1" AS "t138"
  ) AS "t139" ON "t139"."vt_n" = "t135"."os_bk" + ("t135"."n" - "t135"."lockout")),
"__let10" AS (SELECT "t168"."st", "t168"."sl", "t168"."s", "t168"."pcid", "t168"."fd", "t168"."fn", CASE WHEN "t168"."be" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST(CASE WHEN "t170"."pfn" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t168"."pfd" AS DOUBLE) / CAST("t170"."pfn" AS DOUBLE)) END - CAST(1.0 AS NUMBER(2,1)) AS DOUBLE) / CAST("t168"."be" AS DOUBLE)) END AS "f", CASE WHEN CAST(CAST(1.0 AS NUMBER(2,1)) + CASE WHEN "t168"."be" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST(CASE WHEN "t170"."pfn" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t168"."pfd" AS DOUBLE) / CAST("t170"."pfn" AS DOUBLE)) END - CAST(1.0 AS NUMBER(2,1)) AS DOUBLE) / CAST("t168"."be" AS DOUBLE)) END * "t168"."al" AS DOUBLE) <= 0 THEN CAST(CHR(31) || ('LG#2') || CHR(31) AS DOUBLE) ELSE ln(CAST(1.0 AS NUMBER(2,1)) + CASE WHEN "t168"."be" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST(CASE WHEN "t170"."pfn" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t168"."pfd" AS DOUBLE) / CAST("t170"."pfn" AS DOUBLE)) END - CAST(1.0 AS NUMBER(2,1)) AS DOUBLE) / CAST("t168"."be" AS DOUBLE)) END * "t168"."al") END AS "g", CASE WHEN "t168"."be" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST(CASE WHEN CAST(1.0 AS NUMBER(2,1)) + CASE WHEN "t168"."be" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST(CASE WHEN "t170"."pfn" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t168"."pfd" AS DOUBLE) / CAST("t170"."pfn" AS DOUBLE)) END - CAST(1.0 AS NUMBER(2,1)) AS DOUBLE) / CAST("t168"."be" AS DOUBLE)) END * "t168"."al" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t168"."al" AS DOUBLE) / CAST(CAST(1.0 AS NUMBER(2,1)) + CASE WHEN "t168"."be" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST(CASE WHEN "t170"."pfn" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t168"."pfd" AS DOUBLE) / CAST("t170"."pfn" AS DOUBLE)) END - CAST(1.0 AS NUMBER(2,1)) AS DOUBLE) / CAST("t168"."be" AS DOUBLE)) END * "t168"."al" AS DOUBLE)) END * CASE WHEN "t170"."pfn" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t168"."pfd" AS DOUBLE) / CAST("t170"."pfn" AS DOUBLE)) END AS DOUBLE) / CAST("t168"."be" AS DOUBLE)) END AS "u"
  FROM (
    SELECT 1 AS "__d", "t165"."st", "t165"."sl", "t165"."s", "t165"."pcid", "t165"."fd", "t165"."fn", "t165"."al", "t165"."be", "t167"."pfd", "t165"."pcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t165"."fn") AS "pfn_key"
    FROM (
      SELECT 1 AS "__d165", "t160"."st" AS "st", "t160"."sl" AS "sl", "t160"."s" AS "s", "t160"."pcid" AS "pcid", "t162"."fd" AS "fd", "t164"."fn" AS "fn", (CAST(CAST(DATEDIFF(DAY, CASE WHEN "t160"."i" = 0 THEN "t160"."s" ELSE "t160"."dv" END, CASE WHEN "t160"."i" + 1 = "t160"."n" THEN "t160"."e" ELSE "t160"."dn" END) AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) AS "al", (CAST(CAST(DATEDIFF(DAY, "t162"."fd", "t164"."fn") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) AS "be", "t160"."pcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t162"."fd") AS "pfd_key"
      FROM (
        SELECT "t157"."st", "t157"."sl", "t157"."s", "t157"."e", "t157"."pcid", "t157"."n", "t157"."dv", "t157"."i", "t159"."dn", "t157"."os_bk" + CASE WHEN "t157"."i" < "t157"."n" - 1 - "t157"."lockout" THEN "t157"."i" ELSE "t157"."n" - 1 - "t157"."lockout" END - "t157"."lookback" AS "fi"
        FROM (
          SELECT "t154"."st", "t154"."sl", "t154"."s", "t154"."e", "t154"."pcid", "t154"."lookback", "t154"."lockout", "t154"."os_bk", "t154"."n", "t154"."di", "t156"."dv", "t154"."di" - "t154"."os_bk" AS "i"
          FROM (
            SELECT "t151"."st", "t151"."sl", "t151"."s", "t151"."e", "t151"."pcid", "t151"."lookback", "t151"."lockout", "t151"."os_bk", "t151"."n", CAST("t153".VALUE AS BIGINT) AS "di"
            FROM "__let9" AS "t151"
            CROSS JOIN LATERAL FLATTEN(INPUT => ARRAY_GENERATE_RANGE(CAST(floor(CAST("t151"."ilo" AS DOUBLE)) AS BIGINT), CAST(floor(CAST("t151"."ihi" AS DOUBLE)) AS BIGINT) + 1)) AS "t153"
          ) AS "t154"
          JOIN (
            SELECT "t155"."bkey" AS "dv_n", "t155"."bt" AS "dv"
            FROM "__let1" AS "t155"
          ) AS "t156" ON "t156"."dv_n" = "t154"."di"
        ) AS "t157"
        JOIN (
          SELECT "t158"."bkey" AS "dn_n", "t158"."bt" AS "dn"
          FROM "__let1" AS "t158"
        ) AS "t159" ON "t159"."dn_n" = "t157"."di" + 1
      ) AS "t160"
      JOIN (
        SELECT "t161"."bkey" AS "fd_n", "t161"."bt" AS "fd"
        FROM "__let1" AS "t161"
      ) AS "t162" ON "t162"."fd_n" = "t160"."fi"
      JOIN (
        SELECT "t163"."bkey" AS "fn_n", "t163"."bt" AS "fn"
        FROM "__let1" AS "t163"
      ) AS "t164" ON "t164"."fn_n" = "t160"."fi" + 1
    ) UNPIVOT ("__o165" FOR "__c165" IN ("__d165")) AS "t165"
    JOIN (
      SELECT "t166"."gkey" AS "pfd_k", "t166"."df" AS "pfd"
      FROM "__let7" AS "t166"
    ) AS "t167" ON "t165"."pfd_key" = "t167"."pfd_k"
  ) UNPIVOT ("__o" FOR "__c" IN ("__d")) AS "t168"
  JOIN (
    SELECT "t169"."gkey" AS "pfn_k", "t169"."df" AS "pfn"
    FROM "__let7" AS "t169"
  ) AS "t170" ON "t168"."pfn_key" = "t170"."pfn_k"),
"__let11" AS (SELECT "t150"."st" AS "trade", "t150"."st" AS "st", "t150"."sl" AS "sl", "t150"."s" AS "s", "t150"."lookback" AS "lookback", "t150"."pcid" AS "pcid", "t150"."dcid" AS "dcid", "t150"."v0" AS "v0", "t150"."vt" AS "vt", "t150"."pay" AS "pay", CAST("t150"."dir" AS DOUBLE) * ("t150"."notional" * (CASE WHEN (CAST(CAST(DATEDIFF(DAY, "t150"."s", "t150"."e") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t150"."tf" * exp(CASE WHEN "t173"."gs" IS NULL THEN CAST(0.0 AS NUMBER(1,1)) ELSE "t173"."gs" END) - CAST(1.0 AS NUMBER(2,1)) AS DOUBLE) / CAST((CAST(CAST(DATEDIFF(DAY, "t150"."s", "t150"."e") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) AS DOUBLE)) END + "t150"."rate") * "t150"."yf") * "t150"."pd" AS "pv", CASE WHEN (CAST(CAST(DATEDIFF(DAY, "t150"."s", "t150"."e") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST(CAST("t150"."dir" AS DOUBLE) * "t150"."notional" * "t150"."yf" * "t150"."pd" * ("t150"."tf" * exp(CASE WHEN "t173"."gs" IS NULL THEN CAST(0.0 AS NUMBER(1,1)) ELSE "t173"."gs" END)) AS DOUBLE) / CAST((CAST(CAST(DATEDIFF(DAY, "t150"."s", "t150"."e") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) AS DOUBLE)) END AS "mm"
  FROM (
    SELECT "t147"."st", "t147"."sl", "t147"."s", "t147"."e", "t147"."dir", "t147"."pay", "t147"."dcid", "t147"."pcid", "t147"."notional", "t147"."rate", "t147"."yf", "t147"."lookback", "t147"."v0", "t147"."vt", "t149"."pd", CASE WHEN "t147"."lookback" = 0 THEN CASE WHEN "t147"."pt" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t147"."p0" AS DOUBLE) / CAST("t147"."pt" AS DOUBLE)) END ELSE CAST(1.0 AS NUMBER(2,1)) END AS "tf"
    FROM (
      SELECT "t144"."st", "t144"."sl", "t144"."s", "t144"."e", "t144"."dir", "t144"."pay", "t144"."dcid", "t144"."pcid", "t144"."notional", "t144"."rate", "t144"."yf", "t144"."lookback", "t144"."v0", "t144"."vt", "t144"."p0", "t146"."pt", "t144"."dcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t144"."pay") AS "pd_key"
      FROM (
        SELECT "t141"."st", "t141"."sl", "t141"."s", "t141"."e", "t141"."dir", "t141"."pay", "t141"."dcid", "t141"."pcid", "t141"."notional", "t141"."rate", "t141"."yf", "t141"."lookback", "t141"."v0", "t141"."vt", "t143"."p0", "t141"."pcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t141"."vt") AS "pt_key"
        FROM (
          SELECT "t140"."st", "t140"."sl", "t140"."s", "t140"."e", "t140"."dir", "t140"."pay", "t140"."dcid", "t140"."pcid", "t140"."notional", "t140"."rate", "t140"."yf", "t140"."lookback", "t140"."v0", "t140"."vt", "t140"."pcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t140"."v0") AS "p0_key"
          FROM "__let9" AS "t140"
          WHERE "t140"."pay" > DATE '2026-12-21'
        ) AS "t141"
        JOIN (
          SELECT "t142"."gkey" AS "p0_k", "t142"."df" AS "p0"
          FROM "__let7" AS "t142"
        ) AS "t143" ON "t141"."p0_key" = "t143"."p0_k"
      ) AS "t144"
      JOIN (
        SELECT "t145"."gkey" AS "pt_k", "t145"."df" AS "pt"
        FROM "__let7" AS "t145"
      ) AS "t146" ON "t144"."pt_key" = "t146"."pt_k"
    ) AS "t147"
    JOIN (
      SELECT "t148"."gkey" AS "pd_k", "t148"."df" AS "pd"
      FROM "__let7" AS "t148"
    ) AS "t149" ON "t147"."pd_key" = "t149"."pd_k"
  ) AS "t150"
  LEFT OUTER JOIN (
    SELECT "t171"."st" AS "gt", "t171"."sl" AS "gl", "t171"."s" AS "gss", SUM("t171"."g") AS "gs"
    FROM "__let10" AS "t171"
    GROUP BY "t171"."st", "t171"."sl", "t171"."s"
  ) AS "t173" ON "t150"."st" = "t173"."gt" AND "t150"."sl" = "t173"."gl" AND "t150"."s" = "t173"."gss"),
"__let12" AS (SELECT "t218"."trade" AS "trade", "t218"."fv" AS "fv", CASE WHEN "t218"."ibdc" = 'F' THEN "t220"."fz_fol" WHEN "t218"."ibdc" = 'P' THEN "t220"."fz_pre" ELSE "t220"."fz_mf" END AS "mat", "t218"."k" AS "k", "t218"."notional" AS "notional", "t218"."dir" AS "dir", "t218"."pcid" AS "pcid", "t218"."dcid" AS "dcid"
  FROM (
    SELECT 1 AS "__d218", "t215"."trade", "t215"."fv", "t215"."k", "t215"."notional", "t215"."dir", "t215"."ibdc", "t215"."pcid", "t217"."dcid", "t215"."ici" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t215"."fm") AS "fz_key"
    FROM (
      SELECT "t208"."trade", "t208"."fv", "t208"."fm", "t208"."k", "t208"."notional", "t208"."dir", "t214"."ici", "t214"."ibdc", "t214"."pcid", 'EUR' AS "ccy"
      FROM "FRAS" AS "t208"
      JOIN (
        SELECT "t209"."idx" AS "ix", "t211"."ici" AS "ici", "t209"."ibdc" AS "ibdc", "t213"."pcid" AS "pcid"
        FROM "INDICES" AS "t209"
        JOIN (
          SELECT "t210"."cal" AS "ixc", "t210"."ci" AS "ici"
          FROM "CALS" AS "t210"
        ) AS "t211" ON "t209"."icl" = "t211"."ixc"
        JOIN (
          SELECT "t212"."curve" AS "ixp", "t212"."cid" AS "pcid"
          FROM "CURVES" AS "t212"
        ) AS "t213" ON "t209"."pcurve" = "t213"."ixp"
      ) AS "t214" ON "t208"."fidx" = "t214"."ix"
    ) AS "t215"
    JOIN (
      SELECT "t216"."curve" AS "dcn", "t216"."cid" AS "dcid"
      FROM "CURVES" AS "t216"
    ) AS "t217" ON "t217"."dcn" = CASE WHEN "t215"."ccy" = 'EUR' THEN 'EUR_D' ELSE 'USD_D' END
  ) UNPIVOT ("__o218" FOR "__c218" IN ("__d218")) AS "t218"
  JOIN (
    SELECT "t219"."akey" AS "fz_k", "t219"."fol" AS "fz_fol", "t219"."pre" AS "fz_pre", "t219"."mf" AS "fz_mf"
    FROM "__let2" AS "t219"
  ) AS "t220" ON "t218"."fz_key" = "t220"."fz_k"),
"__let13" AS (SELECT "t231"."trade" AS "trade", "t231"."fv" AS "fv", "t231"."mat" AS "mat", "t231"."pcid" AS "pcid", "t231"."dcid" AS "dcid", CASE WHEN CAST(1.0 AS NUMBER(2,1)) + "t231"."ff" * "t231"."tt" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t231"."notional" * CAST("t231"."dir" AS DOUBLE) * ("t231"."ff" - "t231"."k") * "t231"."tt" AS DOUBLE) / CAST(CAST(1.0 AS NUMBER(2,1)) + "t231"."ff" * "t231"."tt" AS DOUBLE)) END * "t231"."qd" AS "pv", "t231"."notional" * CAST("t231"."dir" AS DOUBLE) * "t231"."qd" * (CAST(1.0 AS NUMBER(2,1)) + "t231"."k" * "t231"."tt") * CASE WHEN "t231"."qv" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t231"."qm" AS DOUBLE) / CAST("t231"."qv" AS DOUBLE)) END AS "kk"
  FROM (
    SELECT "t228"."trade", "t228"."fv", "t228"."mat", "t228"."k", "t228"."notional", "t228"."dir", "t228"."pcid", "t228"."dcid", "t228"."qv", "t228"."qm", "t230"."qd", (CAST(CAST(DATEDIFF(DAY, "t228"."fv", "t228"."mat") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) AS "tt", CASE WHEN (CAST(CAST(DATEDIFF(DAY, "t228"."fv", "t228"."mat") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST(CASE WHEN "t228"."qm" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t228"."qv" AS DOUBLE) / CAST("t228"."qm" AS DOUBLE)) END - CAST(1.0 AS NUMBER(2,1)) AS DOUBLE) / CAST((CAST(CAST(DATEDIFF(DAY, "t228"."fv", "t228"."mat") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) AS DOUBLE)) END AS "ff"
    FROM (
      SELECT "t225"."trade", "t225"."fv", "t225"."mat", "t225"."k", "t225"."notional", "t225"."dir", "t225"."pcid", "t225"."dcid", "t225"."qv", "t227"."qm", "t225"."dcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t225"."fv") AS "qd_key"
      FROM (
        SELECT "t222"."trade", "t222"."fv", "t222"."mat", "t222"."k", "t222"."notional", "t222"."dir", "t222"."pcid", "t222"."dcid", "t224"."qv", "t222"."pcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t222"."mat") AS "qm_key"
        FROM (
          SELECT "t221"."trade", "t221"."fv", "t221"."mat", "t221"."k", "t221"."notional", "t221"."dir", "t221"."pcid", "t221"."dcid", "t221"."pcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t221"."fv") AS "qv_key"
          FROM "__let12" AS "t221"
        ) AS "t222"
        JOIN (
          SELECT "t223"."gkey" AS "qv_k", "t223"."df" AS "qv"
          FROM "__let7" AS "t223"
        ) AS "t224" ON "t222"."qv_key" = "t224"."qv_k"
      ) AS "t225"
      JOIN (
        SELECT "t226"."gkey" AS "qm_k", "t226"."df" AS "qm"
        FROM "__let7" AS "t226"
      ) AS "t227" ON "t225"."qm_key" = "t227"."qm_k"
    ) AS "t228"
    JOIN (
      SELECT "t229"."gkey" AS "qd_k", "t229"."df" AS "qd"
      FROM "__let7" AS "t229"
    ) AS "t230" ON "t228"."qd_key" = "t230"."qd_k"
  ) AS "t231"),
"__let14" AS (SELECT "t256"."trade", "t256"."ds", "t256"."de", "t256"."dcid", "t256"."notional" * (CAST(1.0 AS NUMBER(2,1)) + "t256"."k" * (CAST(CAST(DATEDIFF(DAY, "t256"."ds", "t256"."de") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE))) * "t258"."qe" AS "ae", "t256"."notional" * "t256"."qs" AS "bs"
  FROM (
    SELECT "t253"."trade", "t253"."notional", "t253"."ds", "t253"."de", "t253"."k", "t253"."dcid", "t255"."qs", "t253"."dcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t253"."de") AS "qe_key"
    FROM (
      SELECT 1 AS "__d253", "t250"."trade" AS "trade", "t250"."notional" AS "notional", "t250"."ds" AS "ds", "t250"."de" AS "de", "t250"."k" AS "k", "t252"."dcid" AS "dcid", "t252"."dcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t250"."ds") AS "qs_key"
      FROM "DEPOSITS" AS "t250"
      JOIN (
        SELECT "t251"."curve" AS "dcn", "t251"."cid" AS "dcid"
        FROM "CURVES" AS "t251"
      ) AS "t252" ON "t252"."dcn" = CASE WHEN "t250"."ccy" = 'EUR' THEN 'EUR_D' ELSE 'USD_D' END
    ) UNPIVOT ("__o253" FOR "__c253" IN ("__d253")) AS "t253"
    JOIN (
      SELECT "t254"."gkey" AS "qs_k", "t254"."df" AS "qs"
      FROM "__let7" AS "t254"
    ) AS "t255" ON "t253"."qs_key" = "t255"."qs_k"
  ) AS "t256"
  JOIN (
    SELECT "t257"."gkey" AS "qe_k", "t257"."df" AS "qe"
    FROM "__let7" AS "t257"
  ) AS "t258" ON "t256"."qe_key" = "t258"."qe_k"),
"__let15" AS (SELECT "t272"."trade" AS "trade", "t274"."kp" AS "l", "t272"."delta" AS "d"
  FROM (
    SELECT "t271"."trade" AS "trade", "t271"."cv" AS "cv", "t271"."pl" AS "pl", SUM("t271"."d") AS "delta"
    FROM (
      SELECT "t72"."trade" AS "trade", "t76"."w_cv" AS "cv", "t76"."w_pl" AS "pl", (CAST(0.0 AS NUMBER(1,1)) - CAST("t72"."dir" AS DOUBLE) * "t72"."amount" * "t72"."pd") * "t76"."w_s" AS "d"
      FROM (
        SELECT "t52"."trade", "t52"."dir", "t52"."amount", "t71"."pd", "t52"."dcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t52"."pay") AS "w_key"
        FROM (
          SELECT "t51"."st" AS "trade", "t51"."dir" AS "dir", "t51"."pay" AS "pay", "t51"."dcid" AS "dcid", "t51"."notional" * "t51"."rate" * "t51"."yf" AS "amount", "t51"."dcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t51"."pay") AS "pd_key"
          FROM "__let4" AS "t51"
          WHERE "t51"."kind" = 'FIXED' AND "t51"."pay" > DATE '2026-12-21'
        ) AS "t52"
        JOIN (
          SELECT "t70"."gkey" AS "pd_k", "t70"."df" AS "pd"
          FROM "__let7" AS "t70"
        ) AS "t71" ON "t52"."pd_key" = "t71"."pd_k"
      ) AS "t72"
      JOIN (
        SELECT "t75"."skey" AS "w_k", "t75"."scv" AS "w_cv", "t75"."sp" AS "w_pl", "t75"."s" AS "w_s"
        FROM (
          SELECT 1 AS "__d", "t75".*
          FROM (
            SELECT "t73"."gkey" AS "skey", "t73"."gc" AS "scv", "t73"."pa" AS "sp", CASE WHEN "t73"."kind" = 'E' THEN CASE WHEN "t73"."extrap" = 'FLAT_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) WHEN "t73"."interp" = 'LINEAR_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) - ("t73"."t" - "t73"."a") * CASE WHEN "t73"."a" - "t73"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t73"."a" AS DOUBLE) / CAST("t73"."a" - "t73"."ta" AS DOUBLE)) END ELSE CAST(0.0 AS NUMBER(1,1)) - ("t73"."t" - "t73"."a") * CASE WHEN "t73"."a" - "t73"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t73"."ta" AS DOUBLE) / CAST("t73"."a" - "t73"."ta" AS DOUBLE)) END END WHEN "t73"."interp" = 'LINEAR_ZERO' THEN (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t73"."b" - "t73"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t73"."t" - "t73"."a" AS DOUBLE) / CAST("t73"."b" - "t73"."a" AS DOUBLE)) END) * "t73"."t" ELSE "t73"."a" * (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t73"."b" - "t73"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t73"."t" - "t73"."a" AS DOUBLE) / CAST("t73"."b" - "t73"."a" AS DOUBLE)) END) END AS "s"
            FROM "__let6" AS "t73"
            UNION ALL
            SELECT "t74"."gkey" AS "skey", "t74"."gc" AS "scv", "t74"."pb" AS "sp", CASE WHEN "t74"."kind" = 'E' THEN CASE WHEN "t74"."extrap" = 'FLAT_ZERO' THEN "t74"."t" WHEN "t74"."interp" = 'LINEAR_ZERO' THEN "t74"."a" + ("t74"."t" - "t74"."a") * (CAST(1.0 AS NUMBER(2,1)) + CASE WHEN "t74"."a" - "t74"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t74"."a" AS DOUBLE) / CAST("t74"."a" - "t74"."ta" AS DOUBLE)) END) ELSE "t74"."a" + ("t74"."t" - "t74"."a") * CASE WHEN "t74"."a" - "t74"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t74"."a" AS DOUBLE) / CAST("t74"."a" - "t74"."ta" AS DOUBLE)) END END WHEN "t74"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t74"."b" - "t74"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t74"."t" - "t74"."a" AS DOUBLE) / CAST("t74"."b" - "t74"."a" AS DOUBLE)) END * "t74"."t" ELSE "t74"."b" * CASE WHEN "t74"."b" - "t74"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t74"."t" - "t74"."a" AS DOUBLE) / CAST("t74"."b" - "t74"."a" AS DOUBLE)) END END AS "s"
            FROM "__let6" AS "t74"
          ) AS "t75"
        ) UNPIVOT ("__o" FOR "__c" IN ("__d")) AS "t75"
        WHERE ("t75"."s" IS DISTINCT FROM CAST(0.0 AS NUMBER(1,1)))
      ) AS "t76" ON "t72"."w_key" = "t76"."w_k"
      UNION ALL
      SELECT "t104"."trade" AS "trade", "t108"."w_cv" AS "cv", "t108"."w_pl" AS "pl", (CAST(0.0 AS NUMBER(1,1)) - "t104"."kk") * "t108"."w_s" AS "d"
      FROM (
        SELECT "t103"."trade" AS "trade", "t103"."kk" AS "kk", "t103"."pcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t103"."v") AS "w_key"
        FROM "__let8" AS "t103"
      ) AS "t104"
      JOIN (
        SELECT "t107"."skey" AS "w_k", "t107"."scv" AS "w_cv", "t107"."sp" AS "w_pl", "t107"."s" AS "w_s"
        FROM (
          SELECT 1 AS "__d", "t107".*
          FROM (
            SELECT "t105"."gkey" AS "skey", "t105"."gc" AS "scv", "t105"."pa" AS "sp", CASE WHEN "t105"."kind" = 'E' THEN CASE WHEN "t105"."extrap" = 'FLAT_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) WHEN "t105"."interp" = 'LINEAR_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) - ("t105"."t" - "t105"."a") * CASE WHEN "t105"."a" - "t105"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t105"."a" AS DOUBLE) / CAST("t105"."a" - "t105"."ta" AS DOUBLE)) END ELSE CAST(0.0 AS NUMBER(1,1)) - ("t105"."t" - "t105"."a") * CASE WHEN "t105"."a" - "t105"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t105"."ta" AS DOUBLE) / CAST("t105"."a" - "t105"."ta" AS DOUBLE)) END END WHEN "t105"."interp" = 'LINEAR_ZERO' THEN (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t105"."b" - "t105"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t105"."t" - "t105"."a" AS DOUBLE) / CAST("t105"."b" - "t105"."a" AS DOUBLE)) END) * "t105"."t" ELSE "t105"."a" * (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t105"."b" - "t105"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t105"."t" - "t105"."a" AS DOUBLE) / CAST("t105"."b" - "t105"."a" AS DOUBLE)) END) END AS "s"
            FROM "__let6" AS "t105"
            UNION ALL
            SELECT "t106"."gkey" AS "skey", "t106"."gc" AS "scv", "t106"."pb" AS "sp", CASE WHEN "t106"."kind" = 'E' THEN CASE WHEN "t106"."extrap" = 'FLAT_ZERO' THEN "t106"."t" WHEN "t106"."interp" = 'LINEAR_ZERO' THEN "t106"."a" + ("t106"."t" - "t106"."a") * (CAST(1.0 AS NUMBER(2,1)) + CASE WHEN "t106"."a" - "t106"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t106"."a" AS DOUBLE) / CAST("t106"."a" - "t106"."ta" AS DOUBLE)) END) ELSE "t106"."a" + ("t106"."t" - "t106"."a") * CASE WHEN "t106"."a" - "t106"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t106"."a" AS DOUBLE) / CAST("t106"."a" - "t106"."ta" AS DOUBLE)) END END WHEN "t106"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t106"."b" - "t106"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t106"."t" - "t106"."a" AS DOUBLE) / CAST("t106"."b" - "t106"."a" AS DOUBLE)) END * "t106"."t" ELSE "t106"."b" * CASE WHEN "t106"."b" - "t106"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t106"."t" - "t106"."a" AS DOUBLE) / CAST("t106"."b" - "t106"."a" AS DOUBLE)) END END AS "s"
            FROM "__let6" AS "t106"
          ) AS "t107"
        ) UNPIVOT ("__o" FOR "__c" IN ("__d")) AS "t107"
        WHERE ("t107"."s" IS DISTINCT FROM CAST(0.0 AS NUMBER(1,1)))
      ) AS "t108" ON "t104"."w_key" = "t108"."w_k"
      UNION ALL
      SELECT "t110"."trade" AS "trade", "t114"."w_cv" AS "cv", "t114"."w_pl" AS "pl", "t110"."kk" * "t114"."w_s" AS "d"
      FROM (
        SELECT "t109"."trade" AS "trade", "t109"."kk" AS "kk", "t109"."pcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t109"."mat") AS "w_key"
        FROM "__let8" AS "t109"
      ) AS "t110"
      JOIN (
        SELECT "t113"."skey" AS "w_k", "t113"."scv" AS "w_cv", "t113"."sp" AS "w_pl", "t113"."s" AS "w_s"
        FROM (
          SELECT 1 AS "__d", "t113".*
          FROM (
            SELECT "t111"."gkey" AS "skey", "t111"."gc" AS "scv", "t111"."pa" AS "sp", CASE WHEN "t111"."kind" = 'E' THEN CASE WHEN "t111"."extrap" = 'FLAT_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) WHEN "t111"."interp" = 'LINEAR_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) - ("t111"."t" - "t111"."a") * CASE WHEN "t111"."a" - "t111"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t111"."a" AS DOUBLE) / CAST("t111"."a" - "t111"."ta" AS DOUBLE)) END ELSE CAST(0.0 AS NUMBER(1,1)) - ("t111"."t" - "t111"."a") * CASE WHEN "t111"."a" - "t111"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t111"."ta" AS DOUBLE) / CAST("t111"."a" - "t111"."ta" AS DOUBLE)) END END WHEN "t111"."interp" = 'LINEAR_ZERO' THEN (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t111"."b" - "t111"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t111"."t" - "t111"."a" AS DOUBLE) / CAST("t111"."b" - "t111"."a" AS DOUBLE)) END) * "t111"."t" ELSE "t111"."a" * (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t111"."b" - "t111"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t111"."t" - "t111"."a" AS DOUBLE) / CAST("t111"."b" - "t111"."a" AS DOUBLE)) END) END AS "s"
            FROM "__let6" AS "t111"
            UNION ALL
            SELECT "t112"."gkey" AS "skey", "t112"."gc" AS "scv", "t112"."pb" AS "sp", CASE WHEN "t112"."kind" = 'E' THEN CASE WHEN "t112"."extrap" = 'FLAT_ZERO' THEN "t112"."t" WHEN "t112"."interp" = 'LINEAR_ZERO' THEN "t112"."a" + ("t112"."t" - "t112"."a") * (CAST(1.0 AS NUMBER(2,1)) + CASE WHEN "t112"."a" - "t112"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t112"."a" AS DOUBLE) / CAST("t112"."a" - "t112"."ta" AS DOUBLE)) END) ELSE "t112"."a" + ("t112"."t" - "t112"."a") * CASE WHEN "t112"."a" - "t112"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t112"."a" AS DOUBLE) / CAST("t112"."a" - "t112"."ta" AS DOUBLE)) END END WHEN "t112"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t112"."b" - "t112"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t112"."t" - "t112"."a" AS DOUBLE) / CAST("t112"."b" - "t112"."a" AS DOUBLE)) END * "t112"."t" ELSE "t112"."b" * CASE WHEN "t112"."b" - "t112"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t112"."t" - "t112"."a" AS DOUBLE) / CAST("t112"."b" - "t112"."a" AS DOUBLE)) END END AS "s"
            FROM "__let6" AS "t112"
          ) AS "t113"
        ) UNPIVOT ("__o" FOR "__c" IN ("__d")) AS "t113"
        WHERE ("t113"."s" IS DISTINCT FROM CAST(0.0 AS NUMBER(1,1)))
      ) AS "t114" ON "t110"."w_key" = "t114"."w_k"
      UNION ALL
      SELECT "t116"."trade" AS "trade", "t120"."w_cv" AS "cv", "t120"."w_pl" AS "pl", (CAST(0.0 AS NUMBER(1,1)) - "t116"."pv") * "t120"."w_s" AS "d"
      FROM (
        SELECT "t115"."trade" AS "trade", "t115"."pv" AS "pv", "t115"."dcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t115"."pay") AS "w_key"
        FROM "__let8" AS "t115"
      ) AS "t116"
      JOIN (
        SELECT "t119"."skey" AS "w_k", "t119"."scv" AS "w_cv", "t119"."sp" AS "w_pl", "t119"."s" AS "w_s"
        FROM (
          SELECT 1 AS "__d", "t119".*
          FROM (
            SELECT "t117"."gkey" AS "skey", "t117"."gc" AS "scv", "t117"."pa" AS "sp", CASE WHEN "t117"."kind" = 'E' THEN CASE WHEN "t117"."extrap" = 'FLAT_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) WHEN "t117"."interp" = 'LINEAR_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) - ("t117"."t" - "t117"."a") * CASE WHEN "t117"."a" - "t117"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t117"."a" AS DOUBLE) / CAST("t117"."a" - "t117"."ta" AS DOUBLE)) END ELSE CAST(0.0 AS NUMBER(1,1)) - ("t117"."t" - "t117"."a") * CASE WHEN "t117"."a" - "t117"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t117"."ta" AS DOUBLE) / CAST("t117"."a" - "t117"."ta" AS DOUBLE)) END END WHEN "t117"."interp" = 'LINEAR_ZERO' THEN (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t117"."b" - "t117"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t117"."t" - "t117"."a" AS DOUBLE) / CAST("t117"."b" - "t117"."a" AS DOUBLE)) END) * "t117"."t" ELSE "t117"."a" * (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t117"."b" - "t117"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t117"."t" - "t117"."a" AS DOUBLE) / CAST("t117"."b" - "t117"."a" AS DOUBLE)) END) END AS "s"
            FROM "__let6" AS "t117"
            UNION ALL
            SELECT "t118"."gkey" AS "skey", "t118"."gc" AS "scv", "t118"."pb" AS "sp", CASE WHEN "t118"."kind" = 'E' THEN CASE WHEN "t118"."extrap" = 'FLAT_ZERO' THEN "t118"."t" WHEN "t118"."interp" = 'LINEAR_ZERO' THEN "t118"."a" + ("t118"."t" - "t118"."a") * (CAST(1.0 AS NUMBER(2,1)) + CASE WHEN "t118"."a" - "t118"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t118"."a" AS DOUBLE) / CAST("t118"."a" - "t118"."ta" AS DOUBLE)) END) ELSE "t118"."a" + ("t118"."t" - "t118"."a") * CASE WHEN "t118"."a" - "t118"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t118"."a" AS DOUBLE) / CAST("t118"."a" - "t118"."ta" AS DOUBLE)) END END WHEN "t118"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t118"."b" - "t118"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t118"."t" - "t118"."a" AS DOUBLE) / CAST("t118"."b" - "t118"."a" AS DOUBLE)) END * "t118"."t" ELSE "t118"."b" * CASE WHEN "t118"."b" - "t118"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t118"."t" - "t118"."a" AS DOUBLE) / CAST("t118"."b" - "t118"."a" AS DOUBLE)) END END AS "s"
            FROM "__let6" AS "t118"
          ) AS "t119"
        ) UNPIVOT ("__o" FOR "__c" IN ("__d")) AS "t119"
        WHERE ("t119"."s" IS DISTINCT FROM CAST(0.0 AS NUMBER(1,1)))
      ) AS "t120" ON "t116"."w_key" = "t120"."w_k"
      UNION ALL
      SELECT "t174"."trade" AS "trade", "t189"."h_cv" AS "cv", "t189"."h_pl" AS "pl", "t174"."mm" * "t189"."h_s" AS "d"
      FROM "__let11" AS "t174"
      JOIN (
        SELECT "t187"."st" AS "ht", "t187"."sl" AS "hl", "t187"."s" AS "hs", "t187"."cv" AS "h_cv", "t187"."pl" AS "h_pl", SUM("t187"."gd") AS "h_s"
        FROM (
          SELECT "t176"."st" AS "st", "t176"."sl" AS "sl", "t176"."s" AS "s", "t180"."w_cv" AS "cv", "t180"."w_pl" AS "pl", CAST(0.0 AS NUMBER(1,1)) - "t176"."u" * "t180"."w_s" AS "gd"
          FROM (
            SELECT "t175"."st" AS "st", "t175"."sl" AS "sl", "t175"."s" AS "s", "t175"."u" AS "u", "t175"."pcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t175"."fd") AS "w_key"
            FROM "__let10" AS "t175"
          ) AS "t176"
          JOIN (
            SELECT "t179"."skey" AS "w_k", "t179"."scv" AS "w_cv", "t179"."sp" AS "w_pl", "t179"."s" AS "w_s"
            FROM (
              SELECT 1 AS "__d", "t179".*
              FROM (
                SELECT "t177"."gkey" AS "skey", "t177"."gc" AS "scv", "t177"."pa" AS "sp", CASE WHEN "t177"."kind" = 'E' THEN CASE WHEN "t177"."extrap" = 'FLAT_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) WHEN "t177"."interp" = 'LINEAR_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) - ("t177"."t" - "t177"."a") * CASE WHEN "t177"."a" - "t177"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t177"."a" AS DOUBLE) / CAST("t177"."a" - "t177"."ta" AS DOUBLE)) END ELSE CAST(0.0 AS NUMBER(1,1)) - ("t177"."t" - "t177"."a") * CASE WHEN "t177"."a" - "t177"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t177"."ta" AS DOUBLE) / CAST("t177"."a" - "t177"."ta" AS DOUBLE)) END END WHEN "t177"."interp" = 'LINEAR_ZERO' THEN (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t177"."b" - "t177"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t177"."t" - "t177"."a" AS DOUBLE) / CAST("t177"."b" - "t177"."a" AS DOUBLE)) END) * "t177"."t" ELSE "t177"."a" * (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t177"."b" - "t177"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t177"."t" - "t177"."a" AS DOUBLE) / CAST("t177"."b" - "t177"."a" AS DOUBLE)) END) END AS "s"
                FROM "__let6" AS "t177"
                UNION ALL
                SELECT "t178"."gkey" AS "skey", "t178"."gc" AS "scv", "t178"."pb" AS "sp", CASE WHEN "t178"."kind" = 'E' THEN CASE WHEN "t178"."extrap" = 'FLAT_ZERO' THEN "t178"."t" WHEN "t178"."interp" = 'LINEAR_ZERO' THEN "t178"."a" + ("t178"."t" - "t178"."a") * (CAST(1.0 AS NUMBER(2,1)) + CASE WHEN "t178"."a" - "t178"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t178"."a" AS DOUBLE) / CAST("t178"."a" - "t178"."ta" AS DOUBLE)) END) ELSE "t178"."a" + ("t178"."t" - "t178"."a") * CASE WHEN "t178"."a" - "t178"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t178"."a" AS DOUBLE) / CAST("t178"."a" - "t178"."ta" AS DOUBLE)) END END WHEN "t178"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t178"."b" - "t178"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t178"."t" - "t178"."a" AS DOUBLE) / CAST("t178"."b" - "t178"."a" AS DOUBLE)) END * "t178"."t" ELSE "t178"."b" * CASE WHEN "t178"."b" - "t178"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t178"."t" - "t178"."a" AS DOUBLE) / CAST("t178"."b" - "t178"."a" AS DOUBLE)) END END AS "s"
                FROM "__let6" AS "t178"
              ) AS "t179"
            ) UNPIVOT ("__o" FOR "__c" IN ("__d")) AS "t179"
            WHERE ("t179"."s" IS DISTINCT FROM CAST(0.0 AS NUMBER(1,1)))
          ) AS "t180" ON "t176"."w_key" = "t180"."w_k"
          UNION ALL
          SELECT "t182"."st" AS "st", "t182"."sl" AS "sl", "t182"."s" AS "s", "t186"."w_cv" AS "cv", "t186"."w_pl" AS "pl", "t182"."u" * "t186"."w_s" AS "gd"
          FROM (
            SELECT "t181"."st" AS "st", "t181"."sl" AS "sl", "t181"."s" AS "s", "t181"."u" AS "u", "t181"."pcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t181"."fn") AS "w_key"
            FROM "__let10" AS "t181"
          ) AS "t182"
          JOIN (
            SELECT "t185"."skey" AS "w_k", "t185"."scv" AS "w_cv", "t185"."sp" AS "w_pl", "t185"."s" AS "w_s"
            FROM (
              SELECT 1 AS "__d", "t185".*
              FROM (
                SELECT "t183"."gkey" AS "skey", "t183"."gc" AS "scv", "t183"."pa" AS "sp", CASE WHEN "t183"."kind" = 'E' THEN CASE WHEN "t183"."extrap" = 'FLAT_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) WHEN "t183"."interp" = 'LINEAR_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) - ("t183"."t" - "t183"."a") * CASE WHEN "t183"."a" - "t183"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t183"."a" AS DOUBLE) / CAST("t183"."a" - "t183"."ta" AS DOUBLE)) END ELSE CAST(0.0 AS NUMBER(1,1)) - ("t183"."t" - "t183"."a") * CASE WHEN "t183"."a" - "t183"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t183"."ta" AS DOUBLE) / CAST("t183"."a" - "t183"."ta" AS DOUBLE)) END END WHEN "t183"."interp" = 'LINEAR_ZERO' THEN (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t183"."b" - "t183"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t183"."t" - "t183"."a" AS DOUBLE) / CAST("t183"."b" - "t183"."a" AS DOUBLE)) END) * "t183"."t" ELSE "t183"."a" * (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t183"."b" - "t183"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t183"."t" - "t183"."a" AS DOUBLE) / CAST("t183"."b" - "t183"."a" AS DOUBLE)) END) END AS "s"
                FROM "__let6" AS "t183"
                UNION ALL
                SELECT "t184"."gkey" AS "skey", "t184"."gc" AS "scv", "t184"."pb" AS "sp", CASE WHEN "t184"."kind" = 'E' THEN CASE WHEN "t184"."extrap" = 'FLAT_ZERO' THEN "t184"."t" WHEN "t184"."interp" = 'LINEAR_ZERO' THEN "t184"."a" + ("t184"."t" - "t184"."a") * (CAST(1.0 AS NUMBER(2,1)) + CASE WHEN "t184"."a" - "t184"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t184"."a" AS DOUBLE) / CAST("t184"."a" - "t184"."ta" AS DOUBLE)) END) ELSE "t184"."a" + ("t184"."t" - "t184"."a") * CASE WHEN "t184"."a" - "t184"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t184"."a" AS DOUBLE) / CAST("t184"."a" - "t184"."ta" AS DOUBLE)) END END WHEN "t184"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t184"."b" - "t184"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t184"."t" - "t184"."a" AS DOUBLE) / CAST("t184"."b" - "t184"."a" AS DOUBLE)) END * "t184"."t" ELSE "t184"."b" * CASE WHEN "t184"."b" - "t184"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t184"."t" - "t184"."a" AS DOUBLE) / CAST("t184"."b" - "t184"."a" AS DOUBLE)) END END AS "s"
                FROM "__let6" AS "t184"
              ) AS "t185"
            ) UNPIVOT ("__o" FOR "__c" IN ("__d")) AS "t185"
            WHERE ("t185"."s" IS DISTINCT FROM CAST(0.0 AS NUMBER(1,1)))
          ) AS "t186" ON "t182"."w_key" = "t186"."w_k"
        ) AS "t187"
        GROUP BY "t187"."st", "t187"."sl", "t187"."s", "t187"."cv", "t187"."pl"
      ) AS "t189" ON "t174"."st" = "t189"."ht" AND "t174"."sl" = "t189"."hl" AND "t174"."s" = "t189"."hs"
      UNION ALL
      SELECT "t191"."trade" AS "trade", "t195"."w_cv" AS "cv", "t195"."w_pl" AS "pl", (CAST(0.0 AS NUMBER(1,1)) - "t191"."mm") * "t195"."w_s" AS "d"
      FROM (
        SELECT "t190"."trade" AS "trade", "t190"."mm" AS "mm", "t190"."pcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t190"."v0") AS "w_key"
        FROM "__let11" AS "t190"
        WHERE "t190"."lookback" = 0
      ) AS "t191"
      JOIN (
        SELECT "t194"."skey" AS "w_k", "t194"."scv" AS "w_cv", "t194"."sp" AS "w_pl", "t194"."s" AS "w_s"
        FROM (
          SELECT 1 AS "__d", "t194".*
          FROM (
            SELECT "t192"."gkey" AS "skey", "t192"."gc" AS "scv", "t192"."pa" AS "sp", CASE WHEN "t192"."kind" = 'E' THEN CASE WHEN "t192"."extrap" = 'FLAT_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) WHEN "t192"."interp" = 'LINEAR_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) - ("t192"."t" - "t192"."a") * CASE WHEN "t192"."a" - "t192"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t192"."a" AS DOUBLE) / CAST("t192"."a" - "t192"."ta" AS DOUBLE)) END ELSE CAST(0.0 AS NUMBER(1,1)) - ("t192"."t" - "t192"."a") * CASE WHEN "t192"."a" - "t192"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t192"."ta" AS DOUBLE) / CAST("t192"."a" - "t192"."ta" AS DOUBLE)) END END WHEN "t192"."interp" = 'LINEAR_ZERO' THEN (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t192"."b" - "t192"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t192"."t" - "t192"."a" AS DOUBLE) / CAST("t192"."b" - "t192"."a" AS DOUBLE)) END) * "t192"."t" ELSE "t192"."a" * (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t192"."b" - "t192"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t192"."t" - "t192"."a" AS DOUBLE) / CAST("t192"."b" - "t192"."a" AS DOUBLE)) END) END AS "s"
            FROM "__let6" AS "t192"
            UNION ALL
            SELECT "t193"."gkey" AS "skey", "t193"."gc" AS "scv", "t193"."pb" AS "sp", CASE WHEN "t193"."kind" = 'E' THEN CASE WHEN "t193"."extrap" = 'FLAT_ZERO' THEN "t193"."t" WHEN "t193"."interp" = 'LINEAR_ZERO' THEN "t193"."a" + ("t193"."t" - "t193"."a") * (CAST(1.0 AS NUMBER(2,1)) + CASE WHEN "t193"."a" - "t193"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t193"."a" AS DOUBLE) / CAST("t193"."a" - "t193"."ta" AS DOUBLE)) END) ELSE "t193"."a" + ("t193"."t" - "t193"."a") * CASE WHEN "t193"."a" - "t193"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t193"."a" AS DOUBLE) / CAST("t193"."a" - "t193"."ta" AS DOUBLE)) END END WHEN "t193"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t193"."b" - "t193"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t193"."t" - "t193"."a" AS DOUBLE) / CAST("t193"."b" - "t193"."a" AS DOUBLE)) END * "t193"."t" ELSE "t193"."b" * CASE WHEN "t193"."b" - "t193"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t193"."t" - "t193"."a" AS DOUBLE) / CAST("t193"."b" - "t193"."a" AS DOUBLE)) END END AS "s"
            FROM "__let6" AS "t193"
          ) AS "t194"
        ) UNPIVOT ("__o" FOR "__c" IN ("__d")) AS "t194"
        WHERE ("t194"."s" IS DISTINCT FROM CAST(0.0 AS NUMBER(1,1)))
      ) AS "t195" ON "t191"."w_key" = "t195"."w_k"
      UNION ALL
      SELECT "t197"."trade" AS "trade", "t201"."w_cv" AS "cv", "t201"."w_pl" AS "pl", "t197"."mm" * "t201"."w_s" AS "d"
      FROM (
        SELECT "t196"."trade" AS "trade", "t196"."mm" AS "mm", "t196"."pcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t196"."vt") AS "w_key"
        FROM "__let11" AS "t196"
        WHERE "t196"."lookback" = 0
      ) AS "t197"
      JOIN (
        SELECT "t200"."skey" AS "w_k", "t200"."scv" AS "w_cv", "t200"."sp" AS "w_pl", "t200"."s" AS "w_s"
        FROM (
          SELECT 1 AS "__d", "t200".*
          FROM (
            SELECT "t198"."gkey" AS "skey", "t198"."gc" AS "scv", "t198"."pa" AS "sp", CASE WHEN "t198"."kind" = 'E' THEN CASE WHEN "t198"."extrap" = 'FLAT_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) WHEN "t198"."interp" = 'LINEAR_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) - ("t198"."t" - "t198"."a") * CASE WHEN "t198"."a" - "t198"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t198"."a" AS DOUBLE) / CAST("t198"."a" - "t198"."ta" AS DOUBLE)) END ELSE CAST(0.0 AS NUMBER(1,1)) - ("t198"."t" - "t198"."a") * CASE WHEN "t198"."a" - "t198"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t198"."ta" AS DOUBLE) / CAST("t198"."a" - "t198"."ta" AS DOUBLE)) END END WHEN "t198"."interp" = 'LINEAR_ZERO' THEN (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t198"."b" - "t198"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t198"."t" - "t198"."a" AS DOUBLE) / CAST("t198"."b" - "t198"."a" AS DOUBLE)) END) * "t198"."t" ELSE "t198"."a" * (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t198"."b" - "t198"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t198"."t" - "t198"."a" AS DOUBLE) / CAST("t198"."b" - "t198"."a" AS DOUBLE)) END) END AS "s"
            FROM "__let6" AS "t198"
            UNION ALL
            SELECT "t199"."gkey" AS "skey", "t199"."gc" AS "scv", "t199"."pb" AS "sp", CASE WHEN "t199"."kind" = 'E' THEN CASE WHEN "t199"."extrap" = 'FLAT_ZERO' THEN "t199"."t" WHEN "t199"."interp" = 'LINEAR_ZERO' THEN "t199"."a" + ("t199"."t" - "t199"."a") * (CAST(1.0 AS NUMBER(2,1)) + CASE WHEN "t199"."a" - "t199"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t199"."a" AS DOUBLE) / CAST("t199"."a" - "t199"."ta" AS DOUBLE)) END) ELSE "t199"."a" + ("t199"."t" - "t199"."a") * CASE WHEN "t199"."a" - "t199"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t199"."a" AS DOUBLE) / CAST("t199"."a" - "t199"."ta" AS DOUBLE)) END END WHEN "t199"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t199"."b" - "t199"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t199"."t" - "t199"."a" AS DOUBLE) / CAST("t199"."b" - "t199"."a" AS DOUBLE)) END * "t199"."t" ELSE "t199"."b" * CASE WHEN "t199"."b" - "t199"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t199"."t" - "t199"."a" AS DOUBLE) / CAST("t199"."b" - "t199"."a" AS DOUBLE)) END END AS "s"
            FROM "__let6" AS "t199"
          ) AS "t200"
        ) UNPIVOT ("__o" FOR "__c" IN ("__d")) AS "t200"
        WHERE ("t200"."s" IS DISTINCT FROM CAST(0.0 AS NUMBER(1,1)))
      ) AS "t201" ON "t197"."w_key" = "t201"."w_k"
      UNION ALL
      SELECT "t203"."trade" AS "trade", "t207"."w_cv" AS "cv", "t207"."w_pl" AS "pl", (CAST(0.0 AS NUMBER(1,1)) - "t203"."pv") * "t207"."w_s" AS "d"
      FROM (
        SELECT "t202"."trade" AS "trade", "t202"."pv" AS "pv", "t202"."dcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t202"."pay") AS "w_key"
        FROM "__let11" AS "t202"
      ) AS "t203"
      JOIN (
        SELECT "t206"."skey" AS "w_k", "t206"."scv" AS "w_cv", "t206"."sp" AS "w_pl", "t206"."s" AS "w_s"
        FROM (
          SELECT 1 AS "__d", "t206".*
          FROM (
            SELECT "t204"."gkey" AS "skey", "t204"."gc" AS "scv", "t204"."pa" AS "sp", CASE WHEN "t204"."kind" = 'E' THEN CASE WHEN "t204"."extrap" = 'FLAT_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) WHEN "t204"."interp" = 'LINEAR_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) - ("t204"."t" - "t204"."a") * CASE WHEN "t204"."a" - "t204"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t204"."a" AS DOUBLE) / CAST("t204"."a" - "t204"."ta" AS DOUBLE)) END ELSE CAST(0.0 AS NUMBER(1,1)) - ("t204"."t" - "t204"."a") * CASE WHEN "t204"."a" - "t204"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t204"."ta" AS DOUBLE) / CAST("t204"."a" - "t204"."ta" AS DOUBLE)) END END WHEN "t204"."interp" = 'LINEAR_ZERO' THEN (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t204"."b" - "t204"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t204"."t" - "t204"."a" AS DOUBLE) / CAST("t204"."b" - "t204"."a" AS DOUBLE)) END) * "t204"."t" ELSE "t204"."a" * (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t204"."b" - "t204"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t204"."t" - "t204"."a" AS DOUBLE) / CAST("t204"."b" - "t204"."a" AS DOUBLE)) END) END AS "s"
            FROM "__let6" AS "t204"
            UNION ALL
            SELECT "t205"."gkey" AS "skey", "t205"."gc" AS "scv", "t205"."pb" AS "sp", CASE WHEN "t205"."kind" = 'E' THEN CASE WHEN "t205"."extrap" = 'FLAT_ZERO' THEN "t205"."t" WHEN "t205"."interp" = 'LINEAR_ZERO' THEN "t205"."a" + ("t205"."t" - "t205"."a") * (CAST(1.0 AS NUMBER(2,1)) + CASE WHEN "t205"."a" - "t205"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t205"."a" AS DOUBLE) / CAST("t205"."a" - "t205"."ta" AS DOUBLE)) END) ELSE "t205"."a" + ("t205"."t" - "t205"."a") * CASE WHEN "t205"."a" - "t205"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t205"."a" AS DOUBLE) / CAST("t205"."a" - "t205"."ta" AS DOUBLE)) END END WHEN "t205"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t205"."b" - "t205"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t205"."t" - "t205"."a" AS DOUBLE) / CAST("t205"."b" - "t205"."a" AS DOUBLE)) END * "t205"."t" ELSE "t205"."b" * CASE WHEN "t205"."b" - "t205"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t205"."t" - "t205"."a" AS DOUBLE) / CAST("t205"."b" - "t205"."a" AS DOUBLE)) END END AS "s"
            FROM "__let6" AS "t205"
          ) AS "t206"
        ) UNPIVOT ("__o" FOR "__c" IN ("__d")) AS "t206"
        WHERE ("t206"."s" IS DISTINCT FROM CAST(0.0 AS NUMBER(1,1)))
      ) AS "t207" ON "t203"."w_key" = "t207"."w_k"
      UNION ALL
      SELECT "t233"."trade" AS "trade", "t237"."w_cv" AS "cv", "t237"."w_pl" AS "pl", (CAST(0.0 AS NUMBER(1,1)) - "t233"."kk") * "t237"."w_s" AS "d"
      FROM (
        SELECT "t232"."trade" AS "trade", "t232"."kk" AS "kk", "t232"."pcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t232"."fv") AS "w_key"
        FROM "__let13" AS "t232"
      ) AS "t233"
      JOIN (
        SELECT "t236"."skey" AS "w_k", "t236"."scv" AS "w_cv", "t236"."sp" AS "w_pl", "t236"."s" AS "w_s"
        FROM (
          SELECT 1 AS "__d", "t236".*
          FROM (
            SELECT "t234"."gkey" AS "skey", "t234"."gc" AS "scv", "t234"."pa" AS "sp", CASE WHEN "t234"."kind" = 'E' THEN CASE WHEN "t234"."extrap" = 'FLAT_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) WHEN "t234"."interp" = 'LINEAR_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) - ("t234"."t" - "t234"."a") * CASE WHEN "t234"."a" - "t234"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t234"."a" AS DOUBLE) / CAST("t234"."a" - "t234"."ta" AS DOUBLE)) END ELSE CAST(0.0 AS NUMBER(1,1)) - ("t234"."t" - "t234"."a") * CASE WHEN "t234"."a" - "t234"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t234"."ta" AS DOUBLE) / CAST("t234"."a" - "t234"."ta" AS DOUBLE)) END END WHEN "t234"."interp" = 'LINEAR_ZERO' THEN (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t234"."b" - "t234"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t234"."t" - "t234"."a" AS DOUBLE) / CAST("t234"."b" - "t234"."a" AS DOUBLE)) END) * "t234"."t" ELSE "t234"."a" * (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t234"."b" - "t234"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t234"."t" - "t234"."a" AS DOUBLE) / CAST("t234"."b" - "t234"."a" AS DOUBLE)) END) END AS "s"
            FROM "__let6" AS "t234"
            UNION ALL
            SELECT "t235"."gkey" AS "skey", "t235"."gc" AS "scv", "t235"."pb" AS "sp", CASE WHEN "t235"."kind" = 'E' THEN CASE WHEN "t235"."extrap" = 'FLAT_ZERO' THEN "t235"."t" WHEN "t235"."interp" = 'LINEAR_ZERO' THEN "t235"."a" + ("t235"."t" - "t235"."a") * (CAST(1.0 AS NUMBER(2,1)) + CASE WHEN "t235"."a" - "t235"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t235"."a" AS DOUBLE) / CAST("t235"."a" - "t235"."ta" AS DOUBLE)) END) ELSE "t235"."a" + ("t235"."t" - "t235"."a") * CASE WHEN "t235"."a" - "t235"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t235"."a" AS DOUBLE) / CAST("t235"."a" - "t235"."ta" AS DOUBLE)) END END WHEN "t235"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t235"."b" - "t235"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t235"."t" - "t235"."a" AS DOUBLE) / CAST("t235"."b" - "t235"."a" AS DOUBLE)) END * "t235"."t" ELSE "t235"."b" * CASE WHEN "t235"."b" - "t235"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t235"."t" - "t235"."a" AS DOUBLE) / CAST("t235"."b" - "t235"."a" AS DOUBLE)) END END AS "s"
            FROM "__let6" AS "t235"
          ) AS "t236"
        ) UNPIVOT ("__o" FOR "__c" IN ("__d")) AS "t236"
        WHERE ("t236"."s" IS DISTINCT FROM CAST(0.0 AS NUMBER(1,1)))
      ) AS "t237" ON "t233"."w_key" = "t237"."w_k"
      UNION ALL
      SELECT "t239"."trade" AS "trade", "t243"."w_cv" AS "cv", "t243"."w_pl" AS "pl", "t239"."kk" * "t243"."w_s" AS "d"
      FROM (
        SELECT "t238"."trade" AS "trade", "t238"."kk" AS "kk", "t238"."pcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t238"."mat") AS "w_key"
        FROM "__let13" AS "t238"
      ) AS "t239"
      JOIN (
        SELECT "t242"."skey" AS "w_k", "t242"."scv" AS "w_cv", "t242"."sp" AS "w_pl", "t242"."s" AS "w_s"
        FROM (
          SELECT 1 AS "__d", "t242".*
          FROM (
            SELECT "t240"."gkey" AS "skey", "t240"."gc" AS "scv", "t240"."pa" AS "sp", CASE WHEN "t240"."kind" = 'E' THEN CASE WHEN "t240"."extrap" = 'FLAT_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) WHEN "t240"."interp" = 'LINEAR_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) - ("t240"."t" - "t240"."a") * CASE WHEN "t240"."a" - "t240"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t240"."a" AS DOUBLE) / CAST("t240"."a" - "t240"."ta" AS DOUBLE)) END ELSE CAST(0.0 AS NUMBER(1,1)) - ("t240"."t" - "t240"."a") * CASE WHEN "t240"."a" - "t240"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t240"."ta" AS DOUBLE) / CAST("t240"."a" - "t240"."ta" AS DOUBLE)) END END WHEN "t240"."interp" = 'LINEAR_ZERO' THEN (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t240"."b" - "t240"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t240"."t" - "t240"."a" AS DOUBLE) / CAST("t240"."b" - "t240"."a" AS DOUBLE)) END) * "t240"."t" ELSE "t240"."a" * (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t240"."b" - "t240"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t240"."t" - "t240"."a" AS DOUBLE) / CAST("t240"."b" - "t240"."a" AS DOUBLE)) END) END AS "s"
            FROM "__let6" AS "t240"
            UNION ALL
            SELECT "t241"."gkey" AS "skey", "t241"."gc" AS "scv", "t241"."pb" AS "sp", CASE WHEN "t241"."kind" = 'E' THEN CASE WHEN "t241"."extrap" = 'FLAT_ZERO' THEN "t241"."t" WHEN "t241"."interp" = 'LINEAR_ZERO' THEN "t241"."a" + ("t241"."t" - "t241"."a") * (CAST(1.0 AS NUMBER(2,1)) + CASE WHEN "t241"."a" - "t241"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t241"."a" AS DOUBLE) / CAST("t241"."a" - "t241"."ta" AS DOUBLE)) END) ELSE "t241"."a" + ("t241"."t" - "t241"."a") * CASE WHEN "t241"."a" - "t241"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t241"."a" AS DOUBLE) / CAST("t241"."a" - "t241"."ta" AS DOUBLE)) END END WHEN "t241"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t241"."b" - "t241"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t241"."t" - "t241"."a" AS DOUBLE) / CAST("t241"."b" - "t241"."a" AS DOUBLE)) END * "t241"."t" ELSE "t241"."b" * CASE WHEN "t241"."b" - "t241"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t241"."t" - "t241"."a" AS DOUBLE) / CAST("t241"."b" - "t241"."a" AS DOUBLE)) END END AS "s"
            FROM "__let6" AS "t241"
          ) AS "t242"
        ) UNPIVOT ("__o" FOR "__c" IN ("__d")) AS "t242"
        WHERE ("t242"."s" IS DISTINCT FROM CAST(0.0 AS NUMBER(1,1)))
      ) AS "t243" ON "t239"."w_key" = "t243"."w_k"
      UNION ALL
      SELECT "t245"."trade" AS "trade", "t249"."w_cv" AS "cv", "t249"."w_pl" AS "pl", (CAST(0.0 AS NUMBER(1,1)) - "t245"."pv") * "t249"."w_s" AS "d"
      FROM (
        SELECT "t244"."trade" AS "trade", "t244"."pv" AS "pv", "t244"."dcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t244"."fv") AS "w_key"
        FROM "__let13" AS "t244"
      ) AS "t245"
      JOIN (
        SELECT "t248"."skey" AS "w_k", "t248"."scv" AS "w_cv", "t248"."sp" AS "w_pl", "t248"."s" AS "w_s"
        FROM (
          SELECT 1 AS "__d", "t248".*
          FROM (
            SELECT "t246"."gkey" AS "skey", "t246"."gc" AS "scv", "t246"."pa" AS "sp", CASE WHEN "t246"."kind" = 'E' THEN CASE WHEN "t246"."extrap" = 'FLAT_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) WHEN "t246"."interp" = 'LINEAR_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) - ("t246"."t" - "t246"."a") * CASE WHEN "t246"."a" - "t246"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t246"."a" AS DOUBLE) / CAST("t246"."a" - "t246"."ta" AS DOUBLE)) END ELSE CAST(0.0 AS NUMBER(1,1)) - ("t246"."t" - "t246"."a") * CASE WHEN "t246"."a" - "t246"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t246"."ta" AS DOUBLE) / CAST("t246"."a" - "t246"."ta" AS DOUBLE)) END END WHEN "t246"."interp" = 'LINEAR_ZERO' THEN (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t246"."b" - "t246"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t246"."t" - "t246"."a" AS DOUBLE) / CAST("t246"."b" - "t246"."a" AS DOUBLE)) END) * "t246"."t" ELSE "t246"."a" * (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t246"."b" - "t246"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t246"."t" - "t246"."a" AS DOUBLE) / CAST("t246"."b" - "t246"."a" AS DOUBLE)) END) END AS "s"
            FROM "__let6" AS "t246"
            UNION ALL
            SELECT "t247"."gkey" AS "skey", "t247"."gc" AS "scv", "t247"."pb" AS "sp", CASE WHEN "t247"."kind" = 'E' THEN CASE WHEN "t247"."extrap" = 'FLAT_ZERO' THEN "t247"."t" WHEN "t247"."interp" = 'LINEAR_ZERO' THEN "t247"."a" + ("t247"."t" - "t247"."a") * (CAST(1.0 AS NUMBER(2,1)) + CASE WHEN "t247"."a" - "t247"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t247"."a" AS DOUBLE) / CAST("t247"."a" - "t247"."ta" AS DOUBLE)) END) ELSE "t247"."a" + ("t247"."t" - "t247"."a") * CASE WHEN "t247"."a" - "t247"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t247"."a" AS DOUBLE) / CAST("t247"."a" - "t247"."ta" AS DOUBLE)) END END WHEN "t247"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t247"."b" - "t247"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t247"."t" - "t247"."a" AS DOUBLE) / CAST("t247"."b" - "t247"."a" AS DOUBLE)) END * "t247"."t" ELSE "t247"."b" * CASE WHEN "t247"."b" - "t247"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t247"."t" - "t247"."a" AS DOUBLE) / CAST("t247"."b" - "t247"."a" AS DOUBLE)) END END AS "s"
            FROM "__let6" AS "t247"
          ) AS "t248"
        ) UNPIVOT ("__o" FOR "__c" IN ("__d")) AS "t248"
        WHERE ("t248"."s" IS DISTINCT FROM CAST(0.0 AS NUMBER(1,1)))
      ) AS "t249" ON "t245"."w_key" = "t249"."w_k"
      UNION ALL
      SELECT "t260"."trade" AS "trade", "t264"."w_cv" AS "cv", "t264"."w_pl" AS "pl", (CAST(0.0 AS NUMBER(1,1)) - "t260"."ae") * "t264"."w_s" AS "d"
      FROM (
        SELECT "t259"."trade" AS "trade", "t259"."ae" AS "ae", "t259"."dcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t259"."de") AS "w_key"
        FROM "__let14" AS "t259"
      ) AS "t260"
      JOIN (
        SELECT "t263"."skey" AS "w_k", "t263"."scv" AS "w_cv", "t263"."sp" AS "w_pl", "t263"."s" AS "w_s"
        FROM (
          SELECT 1 AS "__d", "t263".*
          FROM (
            SELECT "t261"."gkey" AS "skey", "t261"."gc" AS "scv", "t261"."pa" AS "sp", CASE WHEN "t261"."kind" = 'E' THEN CASE WHEN "t261"."extrap" = 'FLAT_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) WHEN "t261"."interp" = 'LINEAR_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) - ("t261"."t" - "t261"."a") * CASE WHEN "t261"."a" - "t261"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t261"."a" AS DOUBLE) / CAST("t261"."a" - "t261"."ta" AS DOUBLE)) END ELSE CAST(0.0 AS NUMBER(1,1)) - ("t261"."t" - "t261"."a") * CASE WHEN "t261"."a" - "t261"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t261"."ta" AS DOUBLE) / CAST("t261"."a" - "t261"."ta" AS DOUBLE)) END END WHEN "t261"."interp" = 'LINEAR_ZERO' THEN (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t261"."b" - "t261"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t261"."t" - "t261"."a" AS DOUBLE) / CAST("t261"."b" - "t261"."a" AS DOUBLE)) END) * "t261"."t" ELSE "t261"."a" * (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t261"."b" - "t261"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t261"."t" - "t261"."a" AS DOUBLE) / CAST("t261"."b" - "t261"."a" AS DOUBLE)) END) END AS "s"
            FROM "__let6" AS "t261"
            UNION ALL
            SELECT "t262"."gkey" AS "skey", "t262"."gc" AS "scv", "t262"."pb" AS "sp", CASE WHEN "t262"."kind" = 'E' THEN CASE WHEN "t262"."extrap" = 'FLAT_ZERO' THEN "t262"."t" WHEN "t262"."interp" = 'LINEAR_ZERO' THEN "t262"."a" + ("t262"."t" - "t262"."a") * (CAST(1.0 AS NUMBER(2,1)) + CASE WHEN "t262"."a" - "t262"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t262"."a" AS DOUBLE) / CAST("t262"."a" - "t262"."ta" AS DOUBLE)) END) ELSE "t262"."a" + ("t262"."t" - "t262"."a") * CASE WHEN "t262"."a" - "t262"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t262"."a" AS DOUBLE) / CAST("t262"."a" - "t262"."ta" AS DOUBLE)) END END WHEN "t262"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t262"."b" - "t262"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t262"."t" - "t262"."a" AS DOUBLE) / CAST("t262"."b" - "t262"."a" AS DOUBLE)) END * "t262"."t" ELSE "t262"."b" * CASE WHEN "t262"."b" - "t262"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t262"."t" - "t262"."a" AS DOUBLE) / CAST("t262"."b" - "t262"."a" AS DOUBLE)) END END AS "s"
            FROM "__let6" AS "t262"
          ) AS "t263"
        ) UNPIVOT ("__o" FOR "__c" IN ("__d")) AS "t263"
        WHERE ("t263"."s" IS DISTINCT FROM CAST(0.0 AS NUMBER(1,1)))
      ) AS "t264" ON "t260"."w_key" = "t264"."w_k"
      UNION ALL
      SELECT "t266"."trade" AS "trade", "t270"."w_cv" AS "cv", "t270"."w_pl" AS "pl", "t266"."bs" * "t270"."w_s" AS "d"
      FROM (
        SELECT "t265"."trade" AS "trade", "t265"."bs" AS "bs", "t265"."dcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t265"."ds") AS "w_key"
        FROM "__let14" AS "t265"
      ) AS "t266"
      JOIN (
        SELECT "t269"."skey" AS "w_k", "t269"."scv" AS "w_cv", "t269"."sp" AS "w_pl", "t269"."s" AS "w_s"
        FROM (
          SELECT 1 AS "__d", "t269".*
          FROM (
            SELECT "t267"."gkey" AS "skey", "t267"."gc" AS "scv", "t267"."pa" AS "sp", CASE WHEN "t267"."kind" = 'E' THEN CASE WHEN "t267"."extrap" = 'FLAT_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) WHEN "t267"."interp" = 'LINEAR_ZERO' THEN CAST(0.0 AS NUMBER(1,1)) - ("t267"."t" - "t267"."a") * CASE WHEN "t267"."a" - "t267"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t267"."a" AS DOUBLE) / CAST("t267"."a" - "t267"."ta" AS DOUBLE)) END ELSE CAST(0.0 AS NUMBER(1,1)) - ("t267"."t" - "t267"."a") * CASE WHEN "t267"."a" - "t267"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t267"."ta" AS DOUBLE) / CAST("t267"."a" - "t267"."ta" AS DOUBLE)) END END WHEN "t267"."interp" = 'LINEAR_ZERO' THEN (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t267"."b" - "t267"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t267"."t" - "t267"."a" AS DOUBLE) / CAST("t267"."b" - "t267"."a" AS DOUBLE)) END) * "t267"."t" ELSE "t267"."a" * (CAST(1.0 AS NUMBER(2,1)) - CASE WHEN "t267"."b" - "t267"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t267"."t" - "t267"."a" AS DOUBLE) / CAST("t267"."b" - "t267"."a" AS DOUBLE)) END) END AS "s"
            FROM "__let6" AS "t267"
            UNION ALL
            SELECT "t268"."gkey" AS "skey", "t268"."gc" AS "scv", "t268"."pb" AS "sp", CASE WHEN "t268"."kind" = 'E' THEN CASE WHEN "t268"."extrap" = 'FLAT_ZERO' THEN "t268"."t" WHEN "t268"."interp" = 'LINEAR_ZERO' THEN "t268"."a" + ("t268"."t" - "t268"."a") * (CAST(1.0 AS NUMBER(2,1)) + CASE WHEN "t268"."a" - "t268"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t268"."a" AS DOUBLE) / CAST("t268"."a" - "t268"."ta" AS DOUBLE)) END) ELSE "t268"."a" + ("t268"."t" - "t268"."a") * CASE WHEN "t268"."a" - "t268"."ta" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t268"."a" AS DOUBLE) / CAST("t268"."a" - "t268"."ta" AS DOUBLE)) END END WHEN "t268"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t268"."b" - "t268"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t268"."t" - "t268"."a" AS DOUBLE) / CAST("t268"."b" - "t268"."a" AS DOUBLE)) END * "t268"."t" ELSE "t268"."b" * CASE WHEN "t268"."b" - "t268"."a" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t268"."t" - "t268"."a" AS DOUBLE) / CAST("t268"."b" - "t268"."a" AS DOUBLE)) END END AS "s"
            FROM "__let6" AS "t268"
          ) AS "t269"
        ) UNPIVOT ("__o" FOR "__c" IN ("__d")) AS "t269"
        WHERE ("t269"."s" IS DISTINCT FROM CAST(0.0 AS NUMBER(1,1)))
      ) AS "t270" ON "t266"."w_key" = "t270"."w_k"
    ) AS "t271"
    GROUP BY "t271"."trade", "t271"."cv", "t271"."pl"
  ) AS "t272"
  JOIN (
    SELECT "t273"."curve" AS "kc", "t273"."label" AS "kl", CASE WHEN "t273"."curve" = 'EUR_D' THEN 0 ELSE 100 END + "t273"."k" AS "kp"
    FROM "CINST" AS "t273"
  ) AS "t274" ON "t272"."cv" = "t274"."kc" AND "t272"."pl" = "t274"."kl"),
"__let16" AS (SELECT "t277"."trade" AS "it2", CASE WHEN "t277"."curve" = 'EUR_D' THEN 0 ELSE 100 END + "t277"."k" AS "ii"
  FROM "CINST" AS "t277"),
"ii" AS (SELECT "trade" AS "it", "curve", "k", CASE WHEN "curve" = 'EUR_D' THEN 0 ELSE 100 END + "k" AS "c", ROW_NUMBER() OVER (ORDER BY CASE WHEN "curve" = 'EUR_D' THEN 0 ELSE 100 END + "k" DESC) - 1 AS "p" FROM "CINST"),
"st" AS (SELECT ARRAY_AGG(ARRAY_CONSTRUCT("c", "r")) WITHIN GROUP (ORDER BY "p", "r" DESC) AS "st" FROM (SELECT "a"."c", "a"."p", "b"."p" AS "r" FROM "ii" AS "a" JOIN "ii" AS "b" ON "b"."p" < "a"."p" UNION ALL SELECT "c", "p", -1 FROM "ii") AS "x"),
"tr" AS (SELECT "x".*, ARRAY_AGG(CASE WHEN "x"."c" IS NOT NULL THEN ARRAY_CONSTRUCT("x"."c", GET("x"."dd", "x"."c"::VARCHAR), "x"."dd") END) WITHIN GROUP (ORDER BY "x"."c" DESC) OVER () AS "inst" FROM (SELECT "d"."trade", "i"."c", OBJECT_AGG("d"."l"::VARCHAR, "d"."d"::VARIANT) AS "dd" FROM "__let15" AS "d" LEFT JOIN "ii" AS "i" ON "d"."trade" = "i"."it" GROUP BY "d"."trade", "i"."c") AS "x"),
"w" AS (SELECT "trade", "inst", "w" FROM (SELECT 1 AS "__d7", "f7".* FROM (SELECT "trade", "inst", REDUCE("st", ARRAY_CONSTRUCT(NULL, ARRAY_CONSTRUCT()), (s, e) -> CASE WHEN e[1]::INT >= 0 THEN ARRAY_CONSTRUCT(CASE WHEN s[1][e[1]::INT]::DOUBLE IS NULL OR "inst"[e[1]::INT][2][e[0]::VARCHAR]::DOUBLE IS NULL THEN s[0]::DOUBLE ELSE COALESCE(s[0]::DOUBLE, 0) - "inst"[e[1]::INT][2][e[0]::VARCHAR]::DOUBLE / "inst"[e[1]::INT][1]::DOUBLE * s[1][e[1]::INT]::DOUBLE END, s[1]) ELSE ARRAY_CONSTRUCT(NULL, ARRAY_APPEND(s[1], CASE WHEN "dd"[e[0]::VARCHAR]::DOUBLE IS NULL THEN s[0]::DOUBLE ELSE "dd"[e[0]::VARCHAR]::DOUBLE + COALESCE(s[0]::DOUBLE, 0) END)) END)[1] AS "w" FROM "tr" CROSS JOIN "st") AS "f7") UNPIVOT ("__o7" FOR "__c7" IN ("__d7"))),
"g" AS (  SELECT "t336"."ii" AS "ii", SUM(CAST("t336"."dir" AS DOUBLE) * "t336"."notional" * "t336"."yf" * "t338"."pd") AS "g"
  FROM (
    SELECT "t334"."dir", "t334"."notional", "t334"."yf", "t335"."ii", "t334"."dcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t334"."pay") AS "pd_key"
    FROM (
      SELECT "t333"."st", "t333"."dir", "t333"."notional", "t333"."dcid", "t333"."pay", "t333"."yf"
      FROM "__let4" AS "t333"
      WHERE "t333"."kind" = 'FIXED' AND "t333"."pay" > DATE '2026-12-21'
    ) AS "t334"
    JOIN "__let16" AS "t335" ON "t334"."st" = "t335"."it2"
  ) AS "t336"
  JOIN (
    SELECT "t337"."gkey" AS "pd_k", "t337"."df" AS "pd"
    FROM "__let7" AS "t337"
  ) AS "t338" ON "t336"."pd_key" = "t338"."pd_k"
  GROUP BY "t336"."ii"
  UNION ALL
  SELECT "t347"."ii" AS "ii", CAST(0.0 AS NUMBER(1,1)) - CASE WHEN CAST(1.0 AS NUMBER(2,1)) + CASE WHEN (CAST(CAST(DATEDIFF(DAY, "t347"."fv", "t347"."mat") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST(CASE WHEN "t347"."qm" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t347"."qv" AS DOUBLE) / CAST("t347"."qm" AS DOUBLE)) END - CAST(1.0 AS NUMBER(2,1)) AS DOUBLE) / CAST((CAST(CAST(DATEDIFF(DAY, "t347"."fv", "t347"."mat") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) AS DOUBLE)) END * (CAST(CAST(DATEDIFF(DAY, "t347"."fv", "t347"."mat") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t347"."notional" * CAST("t347"."dir" AS DOUBLE) * (CAST(CAST(DATEDIFF(DAY, "t347"."fv", "t347"."mat") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) * "t349"."qd" AS DOUBLE) / CAST(CAST(1.0 AS NUMBER(2,1)) + CASE WHEN (CAST(CAST(DATEDIFF(DAY, "t347"."fv", "t347"."mat") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST(CASE WHEN "t347"."qm" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t347"."qv" AS DOUBLE) / CAST("t347"."qm" AS DOUBLE)) END - CAST(1.0 AS NUMBER(2,1)) AS DOUBLE) / CAST((CAST(CAST(DATEDIFF(DAY, "t347"."fv", "t347"."mat") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) AS DOUBLE)) END * (CAST(CAST(DATEDIFF(DAY, "t347"."fv", "t347"."mat") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) AS DOUBLE)) END AS "g"
  FROM (
    SELECT "t344"."fv", "t344"."mat", "t344"."notional", "t344"."dir", "t344"."ii", "t344"."qv", "t346"."qm", "t344"."dcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t344"."fv") AS "qd_key"
    FROM (
      SELECT "t341"."fv", "t341"."mat", "t341"."notional", "t341"."dir", "t341"."dcid", "t341"."ii", "t343"."qv", "t341"."pcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t341"."mat") AS "qm_key"
      FROM (
        SELECT "t339"."fv", "t339"."mat", "t339"."notional", "t339"."dir", "t339"."pcid", "t339"."dcid", "t340"."ii", "t339"."pcid" * 100000 + DATEDIFF(DAY, DATE '2026-12-21', "t339"."fv") AS "qv_key"
        FROM "__let12" AS "t339"
        JOIN "__let16" AS "t340" ON "t339"."trade" = "t340"."it2"
      ) AS "t341"
      JOIN (
        SELECT "t342"."gkey" AS "qv_k", "t342"."df" AS "qv"
        FROM "__let7" AS "t342"
      ) AS "t343" ON "t341"."qv_key" = "t343"."qv_k"
    ) AS "t344"
    JOIN (
      SELECT "t345"."gkey" AS "qm_k", "t345"."df" AS "qm"
      FROM "__let7" AS "t345"
    ) AS "t346" ON "t344"."qm_key" = "t346"."qm_k"
  ) AS "t347"
  JOIN (
    SELECT "t348"."gkey" AS "qd_k", "t348"."df" AS "qd"
    FROM "__let7" AS "t348"
  ) AS "t349" ON "t347"."qd_key" = "t349"."qd_k"
)
SELECT "w"."trade", "i"."curve", "i"."k", 0::DOUBLE - "f".VALUE::DOUBLE / "w"."inst"["f".INDEX][1]::DOUBLE * "g"."g" AS "delta" FROM "w", LATERAL FLATTEN("w"."w") AS "f" JOIN "ii" AS "i" ON "i"."p" = "f".INDEX JOIN "g" ON "g"."ii" = "i"."c" WHERE "f".VALUE::DOUBLE IS NOT NULL ORDER BY 1, 2, 3