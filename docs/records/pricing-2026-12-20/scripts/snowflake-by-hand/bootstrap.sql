WITH "__let0" AS (SELECT "t12"."ci" AS "ci", "t12"."k" AS "k", "t12"."d" AS "d", CASE WHEN DAYOFWEEKISO("t12"."d") <= 5 AND "t13"."hd" IS NULL THEN 1 ELSE 0 END AS "biz", DATE_PART(YEAR, "t12"."d") * 12 + DATE_PART(MONTH, "t12"."d") AS "ym", "t12"."ci" * 100000 + "t12"."k" AS "dk", "t12"."ci" * 100000 + SUM(CASE WHEN DAYOFWEEKISO("t12"."d") <= 5 AND "t13"."hd" IS NULL THEN 1 ELSE 0 END) OVER (PARTITION BY "t12"."ci" ORDER BY "t12"."k" NULLS LAST) AS "bk"
  FROM (
    SELECT "t9"."cal" AS "cal", "t9"."ci" AS "ci", CAST("t11".VALUE AS BIGINT) AS "k", CAST(CAST(DATEADD(DAY, CAST("t11".VALUE AS BIGINT), DATE '2026-12-01') AS TIMESTAMP_NTZ) AS DATE) AS "d"
    FROM "CALS" AS "t9"
    CROSS JOIN LATERAL FLATTEN(INPUT => ARRAY_GENERATE_RANGE(0, 9000)) AS "t11"
  ) AS "t12"
  LEFT OUTER JOIN "HOLIDAY" AS "t13" ON "t12"."cal" = "t13"."hcal" AND "t12"."d" = "t13"."hd"),
"__let1" AS (SELECT "t17"."bk" AS "bkey", "t17"."d" AS "bt"
  FROM "__let0" AS "t17"
  WHERE "t17"."biz" = 1),
"__let2" AS (SELECT "t24"."dk" AS "akey", "t24"."bk" AS "bk", "t24"."fol" AS "fol", "t24"."pre" AS "pre", CASE WHEN DATE_PART(MONTH, "t24"."fol") = DATE_PART(MONTH, "t24"."d") THEN "t24"."fol" ELSE "t24"."pre" END AS "mf", "t24"."eomb" AS "eomb", CASE WHEN "t24"."nf" IS NULL THEN 0 WHEN DATE_PART(MONTH, "t24"."nf") = DATE_PART(MONTH, "t24"."d") THEN 0 ELSE 1 END AS "beom"
  FROM (
    SELECT "t16"."d", "t16"."dk", "t16"."bk", "t19"."fol", "t21"."pre", "t23"."eomb", LEAD("t19"."fol") OVER (PARTITION BY "t16"."ci" ORDER BY "t16"."k" NULLS LAST) AS "nf"
    FROM (
      SELECT "t15"."ci", "t15"."k", "t15"."d", "t15"."biz", "t15"."dk", "t15"."bk", MAX("t15"."bk") OVER (PARTITION BY "t15"."ci", "t15"."ym") AS "mbk"
      FROM "__let0" AS "t15"
    ) AS "t16"
    JOIN (
      SELECT "t18"."bkey" AS "fkey", "t18"."bt" AS "fol"
      FROM "__let1" AS "t18"
    ) AS "t19" ON "t19"."fkey" = "t16"."bk" + 1 - "t16"."biz"
    JOIN (
      SELECT "t20"."bkey" AS "pkey", "t20"."bt" AS "pre"
      FROM "__let1" AS "t20"
    ) AS "t21" ON "t21"."pkey" = "t16"."bk"
    JOIN (
      SELECT "t22"."bkey" AS "ekey", "t22"."bt" AS "eomb"
      FROM "__let1" AS "t22"
    ) AS "t23" ON "t23"."ekey" = "t16"."mbk"
  ) AS "t24"),
"__let3" AS (SELECT "t27"."trade" AS "trade", "t27"."leg" AS "leg", "t27"."kind" AS "kind", "t27"."start_d" AS "start_d", "t27"."end_d" AS "end_d", "t27"."months" AS "months", "t27"."ci" AS "ci", "t27"."bdc" AS "bdc", "t27"."eom" AS "eom", "t27"."pci" AS "pci", "t27"."paylag" AS "paylag", "t27"."dc" AS "dc", "t27"."idx" AS "idx", CASE WHEN "t27"."bdc" = 'F' THEN "t27"."s_fol" WHEN "t27"."bdc" = 'P' THEN "t27"."s_pre" ELSE "t27"."s_mf" END AS "sa", CASE WHEN "t27"."bdc" = 'F' THEN "t29"."t_fol" WHEN "t27"."bdc" = 'P' THEN "t29"."t_pre" ELSE "t29"."t_mf" END AS "ta", "t29"."t_beom" AS "tbeom", CASE WHEN DATE_PART(MONTH, CAST(CAST(DATEADD(DAY, 1, "t27"."end_d") AS TIMESTAMP_NTZ) AS DATE)) = DATE_PART(MONTH, "t27"."end_d") THEN 0 ELSE 1 END AS "ceom"
  FROM (
    SELECT "t8"."trade", "t8"."leg", "t8"."kind", "t8"."start_d", "t8"."end_d", "t8"."months", "t8"."bdc", "t8"."eom", "t8"."paylag", "t8"."dc", "t8"."idx", "t8"."ci", "t8"."pci", "t26"."s_fol", "t26"."s_pre", "t26"."s_mf", "t8"."ci" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t8"."end_d") AS "t_key"
    FROM (
      SELECT 1 AS "__d8", "t1"."trade", "t1"."leg", "t1"."kind", "t1"."start_d", "t1"."end_d", "t1"."months", "t1"."bdc", "t1"."eom", "t1"."paylag", "t1"."dc", "t1"."idx", "t3"."ci", "t5"."pci", "t3"."ci" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t1"."start_d") AS "s_key"
      FROM (
        SELECT "t0"."trade", "t0"."leg", "t0"."kind", "t0"."ccy", "t0"."start_d", "t0"."end_d", "t0"."months", "t0"."cal", "t0"."bdc", "t0"."eom", "t0"."paycal", "t0"."paylag", "t0"."dc", "t0"."idx"
        FROM "LEGS" AS "t0"
        WHERE "t0"."trade" > 1000
      ) AS "t1"
      JOIN (
        SELECT "t2"."cal" AS "lc1", "t2"."ci" AS "ci"
        FROM "CALS" AS "t2"
      ) AS "t3" ON "t1"."cal" = "t3"."lc1"
      JOIN (
        SELECT "t4"."cal" AS "lc2", "t4"."ci" AS "pci"
        FROM "CALS" AS "t4"
      ) AS "t5" ON "t1"."paycal" = "t5"."lc2"
      JOIN (
        SELECT "t6"."curve" AS "dcn"
        FROM "CURVES" AS "t6"
      ) AS "t7" ON "t7"."dcn" = CASE WHEN "t1"."ccy" = 'EUR' THEN 'EUR_D' ELSE 'USD_D' END
    ) UNPIVOT ("__o8" FOR "__c8" IN ("__d8")) AS "t8"
    JOIN (
      SELECT "t25"."akey" AS "s_k", "t25"."fol" AS "s_fol", "t25"."pre" AS "s_pre", "t25"."mf" AS "s_mf"
      FROM "__let2" AS "t25"
    ) AS "t26" ON "t8"."s_key" = "t26"."s_k"
  ) AS "t27"
  JOIN (
    SELECT "t28"."akey" AS "t_k", "t28"."fol" AS "t_fol", "t28"."pre" AS "t_pre", "t28"."mf" AS "t_mf", "t28"."beom" AS "t_beom"
    FROM "__let2" AS "t28"
  ) AS "t29" ON "t27"."t_key" = "t29"."t_k"),
"__let4" AS (SELECT "t53"."curve" AS "icurve", "t53"."k" AS "ik", "t53"."kind" AS "ikind", "t53"."trade" AS "itrade", "t53"."label" AS "ilabel"
  FROM "CINST" AS "t53"),
"__let5" AS (SELECT "t54"."icurve" AS "curve", "t54"."ik" AS "k", "t54"."ikind" AS "ikind", "t52"."kind" AS "kind", "t52"."s" AS "s", "t52"."e" AS "e", "t52"."pay" AS "pay", "t52"."yf" AS "yf", "t52"."idx" AS "idx"
  FROM (
    SELECT "w49"."st", "w49"."s", "w49"."e", "w49"."kind", "w49"."idx", CASE WHEN "w49"."paylag" = 0 THEN CASE WHEN "w49"."bdc" = 'F' THEN "w49"."p_fol" WHEN "w49"."bdc" = 'P' THEN "w49"."p_pre" ELSE "w49"."p_mf" END ELSE "t51"."pl" END AS "pay", CASE WHEN "w49"."dc" = 'ACT_360' THEN (CAST(CAST(DATEDIFF(DAY, "w49"."s", "w49"."e") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) WHEN "w49"."dc" = 'ACT_365F' THEN (CAST(CAST(DATEDIFF(DAY, "w49"."s", "w49"."e") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) WHEN "w49"."dc" = '30_360' THEN (CAST(CAST(360 * (DATE_PART(YEAR, "w49"."e") - DATE_PART(YEAR, "w49"."s")) + 30 * (DATE_PART(MONTH, "w49"."e") - DATE_PART(MONTH, "w49"."s")) + (CASE WHEN DATE_PART(DAY, "w49"."e") = 31 AND CASE WHEN DATE_PART(DAY, "w49"."s") = 31 THEN 30 ELSE DATE_PART(DAY, "w49"."s") END = 30 THEN 30 ELSE DATE_PART(DAY, "w49"."e") END - CASE WHEN DATE_PART(DAY, "w49"."s") = 31 THEN 30 ELSE DATE_PART(DAY, "w49"."s") END) AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) WHEN "w49"."dc" = '30E_360' THEN (CAST(CAST(360 * (DATE_PART(YEAR, "w49"."e") - DATE_PART(YEAR, "w49"."s")) + 30 * (DATE_PART(MONTH, "w49"."e") - DATE_PART(MONTH, "w49"."s")) + (CASE WHEN DATE_PART(DAY, "w49"."e") = 31 THEN 30 ELSE DATE_PART(DAY, "w49"."e") END - CASE WHEN DATE_PART(DAY, "w49"."s") = 31 THEN 30 ELSE DATE_PART(DAY, "w49"."s") END) AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) ELSE CAST(DATE_PART(YEAR, "w49"."e") - DATE_PART(YEAR, "w49"."s") - 1 AS DOUBLE) + CASE WHEN CAST(DATEDIFF(DAY, date_from_parts(DATE_PART(YEAR, "w49"."s"), 1, 1), date_from_parts(DATE_PART(YEAR, "w49"."s") + 1, 1, 1)) AS DOUBLE) = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST(CAST(DATEDIFF(DAY, "w49"."s", date_from_parts(DATE_PART(YEAR, "w49"."s") + 1, 1, 1)) AS DOUBLE) AS DOUBLE) / CAST(CAST(DATEDIFF(DAY, date_from_parts(DATE_PART(YEAR, "w49"."s"), 1, 1), date_from_parts(DATE_PART(YEAR, "w49"."s") + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END + CASE WHEN CAST(DATEDIFF(DAY, date_from_parts(DATE_PART(YEAR, "w49"."e"), 1, 1), date_from_parts(DATE_PART(YEAR, "w49"."e") + 1, 1, 1)) AS DOUBLE) = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST(CAST(DATEDIFF(DAY, date_from_parts(DATE_PART(YEAR, "w49"."e"), 1, 1), "w49"."e") AS DOUBLE) AS DOUBLE) / CAST(CAST(DATEDIFF(DAY, date_from_parts(DATE_PART(YEAR, "w49"."e"), 1, 1), date_from_parts(DATE_PART(YEAR, "w49"."e") + 1, 1, 1)) AS DOUBLE) AS DOUBLE)) END END AS "yf"
    FROM (SELECT 1 AS "__dw49", "t47".*, "t49".*, "t49"."p_bk" + "t47"."paylag" AS "__kw49" FROM (
      SELECT 1 AS "__d47", "t45"."st", "t45"."s", "t45"."e", "t46"."kind", "t46"."bdc", "t46"."paylag", "t46"."dc", "t46"."idx", "t46"."pci" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t45"."e") AS "p_key"
      FROM (
        SELECT "t44"."trade" AS "st", "t44"."leg" AS "sl", "t44"."sd" AS "s", "t44"."ed" AS "e"
        FROM (
          SELECT "t43"."trade", "t43"."leg", "t43"."sd", LEAD("t43"."sd") OVER (PARTITION BY "t43"."trade", "t43"."leg" ORDER BY "t43"."sd" NULLS LAST) AS "ed"
          FROM (
            SELECT 1 AS "__d", "t43".*
            FROM (
              SELECT "t40"."trade" AS "trade", "t40"."leg" AS "leg", "t40"."sd" AS "sd"
              FROM (
                SELECT "t37"."trade", "t37"."leg", "t37"."sa", "t37"."kk", CASE WHEN "t37"."bdc" = 'F' THEN "t37"."r_fol" WHEN "t37"."bdc" = 'P' THEN "t37"."r_pre" ELSE "t37"."r_mf" END AS "ra", CASE WHEN "t37"."eom" = 1 AND "t37"."tbeom" = 1 THEN CASE WHEN "t37"."bdc" = 'F' THEN "t39"."q_fol" WHEN "t37"."bdc" = 'P' THEN "t39"."q_pre" ELSE "t39"."q_mf" END WHEN "t37"."bdc" = 'F' THEN "t37"."r_fol" WHEN "t37"."bdc" = 'P' THEN "t37"."r_pre" ELSE "t37"."r_mf" END AS "sd", MAX("t37"."kk") OVER (PARTITION BY "t37"."trade", "t37"."leg") AS "km"
                FROM (
                  SELECT "t34"."trade", "t34"."leg", "t34"."bdc", "t34"."eom", "t34"."sa", "t34"."tbeom", "t34"."kk", "t36"."r_fol", "t36"."r_pre", "t36"."r_mf", "t34"."ci" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t34"."re") AS "q_key"
                  FROM (
                    SELECT "t31"."trade", "t31"."leg", "t31"."ci", "t31"."bdc", "t31"."eom", "t31"."sa", "t31"."tbeom", CAST("t33".VALUE AS BIGINT) AS "kk", CAST(CAST(DATEADD(MONTH, 0 - CAST("t33".VALUE AS BIGINT) * "t31"."months", "t31"."end_d") AS TIMESTAMP_NTZ) AS DATE) AS "r0", CASE WHEN "t31"."eom" = 1 AND "t31"."ceom" = 1 THEN CAST(CAST(DATEADD(DAY, -1, CAST(CAST(DATEADD(MONTH, 1, CAST(DATE_TRUNC('month', CAST(CAST(DATEADD(MONTH, 0 - CAST("t33".VALUE AS BIGINT) * "t31"."months", "t31"."end_d") AS TIMESTAMP_NTZ) AS DATE)) AS DATE)) AS TIMESTAMP_NTZ) AS DATE)) AS TIMESTAMP_NTZ) AS DATE) ELSE CAST(CAST(DATEADD(MONTH, 0 - CAST("t33".VALUE AS BIGINT) * "t31"."months", "t31"."end_d") AS TIMESTAMP_NTZ) AS DATE) END AS "rd", CAST(CAST(DATEADD(DAY, -1, CAST(CAST(DATEADD(MONTH, 1, CAST(DATE_TRUNC('month', CASE WHEN "t31"."eom" = 1 AND "t31"."ceom" = 1 THEN CAST(CAST(DATEADD(DAY, -1, CAST(CAST(DATEADD(MONTH, 1, CAST(DATE_TRUNC('month', CAST(CAST(DATEADD(MONTH, 0 - CAST("t33".VALUE AS BIGINT) * "t31"."months", "t31"."end_d") AS TIMESTAMP_NTZ) AS DATE)) AS DATE)) AS TIMESTAMP_NTZ) AS DATE)) AS TIMESTAMP_NTZ) AS DATE) ELSE CAST(CAST(DATEADD(MONTH, 0 - CAST("t33".VALUE AS BIGINT) * "t31"."months", "t31"."end_d") AS TIMESTAMP_NTZ) AS DATE) END) AS DATE)) AS TIMESTAMP_NTZ) AS DATE)) AS TIMESTAMP_NTZ) AS DATE) AS "re", "t31"."ci" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', CASE WHEN "t31"."eom" = 1 AND "t31"."ceom" = 1 THEN CAST(CAST(DATEADD(DAY, -1, CAST(CAST(DATEADD(MONTH, 1, CAST(DATE_TRUNC('month', CAST(CAST(DATEADD(MONTH, 0 - CAST("t33".VALUE AS BIGINT) * "t31"."months", "t31"."end_d") AS TIMESTAMP_NTZ) AS DATE)) AS DATE)) AS TIMESTAMP_NTZ) AS DATE)) AS TIMESTAMP_NTZ) AS DATE) ELSE CAST(CAST(DATEADD(MONTH, 0 - CAST("t33".VALUE AS BIGINT) * "t31"."months", "t31"."end_d") AS TIMESTAMP_NTZ) AS DATE) END) AS "r_key"
                    FROM (
                      SELECT "t30"."trade", "t30"."leg", "t30"."start_d", "t30"."end_d", "t30"."months", "t30"."ci", "t30"."bdc", "t30"."eom", "t30"."sa", "t30"."tbeom", "t30"."ceom", CAST(floor(CASE WHEN CAST("t30"."months" AS DOUBLE) = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST(CAST((DATE_PART(YEAR, "t30"."end_d") - DATE_PART(YEAR, "t30"."start_d")) * 12 + (DATE_PART(MONTH, "t30"."end_d") - DATE_PART(MONTH, "t30"."start_d")) AS DOUBLE) AS DOUBLE) / CAST(CAST("t30"."months" AS DOUBLE) AS DOUBLE)) END) AS BIGINT) + 2 AS "nk"
                      FROM "__let3" AS "t30"
                    ) AS "t31"
                    CROSS JOIN LATERAL FLATTEN(INPUT => ARRAY_GENERATE_RANGE(1, "t31"."nk" + 1)) AS "t33"
                    WHERE CASE WHEN "t31"."eom" = 1 AND "t31"."ceom" = 1 THEN CAST(CAST(DATEADD(DAY, -1, CAST(CAST(DATEADD(MONTH, 1, CAST(DATE_TRUNC('month', CAST(CAST(DATEADD(MONTH, 0 - CAST("t33".VALUE AS BIGINT) * "t31"."months", "t31"."end_d") AS TIMESTAMP_NTZ) AS DATE)) AS DATE)) AS TIMESTAMP_NTZ) AS DATE)) AS TIMESTAMP_NTZ) AS DATE) ELSE CAST(CAST(DATEADD(MONTH, 0 - CAST("t33".VALUE AS BIGINT) * "t31"."months", "t31"."end_d") AS TIMESTAMP_NTZ) AS DATE) END >= "t31"."start_d"
                  ) AS "t34"
                  JOIN (
                    SELECT "t35"."akey" AS "r_k", "t35"."fol" AS "r_fol", "t35"."pre" AS "r_pre", "t35"."mf" AS "r_mf"
                    FROM "__let2" AS "t35"
                  ) AS "t36" ON "t34"."r_key" = "t36"."r_k"
                ) AS "t37"
                JOIN (
                  SELECT "t38"."akey" AS "q_k", "t38"."fol" AS "q_fol", "t38"."pre" AS "q_pre", "t38"."mf" AS "q_mf"
                  FROM "__let2" AS "t38"
                ) AS "t39" ON "t37"."q_key" = "t39"."q_k"
              ) AS "t40"
              WHERE "t40"."kk" < "t40"."km" OR ("t40"."ra" IS DISTINCT FROM "t40"."sa")
              UNION ALL
              SELECT "t41"."trade" AS "trade", "t41"."leg" AS "leg", "t41"."ta" AS "sd"
              FROM "__let3" AS "t41"
              UNION ALL
              SELECT "t42"."trade" AS "trade", "t42"."leg" AS "leg", "t42"."sa" AS "sd"
              FROM "__let3" AS "t42"
            ) AS "t43"
          ) UNPIVOT ("__o" FOR "__c" IN ("__d")) AS "t43"
          QUALIFY LEAD("t43"."sd") OVER (PARTITION BY "t43"."trade", "t43"."leg" ORDER BY "t43"."sd" NULLS LAST) IS NOT NULL
        ) AS "t44"
      ) AS "t45"
      JOIN "__let3" AS "t46" ON "t45"."st" = "t46"."trade" AND "t45"."sl" = "t46"."leg"
    ) UNPIVOT ("__o47" FOR "__c47" IN ("__d47")) AS "t47"
    JOIN (
      SELECT "t48"."akey" AS "p_k", "t48"."bk" AS "p_bk", "t48"."fol" AS "p_fol", "t48"."pre" AS "p_pre", "t48"."mf" AS "p_mf"
      FROM "__let2" AS "t48"
    ) AS "t49" ON "t47"."p_key" = "t49"."p_k") UNPIVOT ("__ow49" FOR "__cw49" IN ("__dw49")) AS "w49"
    JOIN (
      SELECT "t50"."bkey" AS "pl_n", "t50"."bt" AS "pl"
      FROM "__let1" AS "t50"
    ) AS "t51" ON "t51"."pl_n" = "w49"."__kw49"
  ) AS "t52"
  JOIN "__let4" AS "t54" ON "t52"."st" = "t54"."itrade"),
"__let6" AS (SELECT "t73"."curve" AS "curve", "t73"."k" AS "k", "t73"."pay" AS "pay", "t73"."v" AS "v", CASE WHEN "t73"."ieom" = 1 AND "t73"."j_beom" = 1 THEN "t75"."m_eomb" WHEN "t73"."ibdc" = 'F' THEN "t75"."m_fol" WHEN "t73"."ibdc" = 'P' THEN "t75"."m_pre" ELSE "t75"."m_mf" END AS "mat", "t73"."yf" AS "yf"
  FROM (
    SELECT "t70"."curve", "t70"."k", "t70"."pay", "t70"."yf", "t70"."ibdc", "t70"."ieom", "t70"."v", "t72"."j_beom", "t70"."ici" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t70"."v3") AS "m_key"
    FROM (
      SELECT 1 AS "__d70", "t67"."curve", "t67"."k", "t67"."pay", "t67"."yf", "t67"."ici", "t67"."ibdc", "t67"."ieom", "t69"."i_fol" AS "v", CAST(CAST(DATEADD(MONTH, "t67"."tenor", "t69"."i_fol") AS TIMESTAMP_NTZ) AS DATE) AS "v3", "t67"."ici" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t69"."i_fol") AS "j_key"
      FROM (
        SELECT 1 AS "__d67", "t60"."curve", "t60"."k", "t60"."pay", "t60"."yf", "t66"."tenor", "t66"."ici", "t66"."ibdc", "t66"."ieom", "t66"."ici" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t60"."s") AS "i_key"
        FROM (
          SELECT "t59"."curve", "t59"."k", "t59"."s", "t59"."pay", "t59"."yf", "t59"."idx"
          FROM "__let5" AS "t59"
          WHERE "t59"."kind" = 'IBOR'
        ) AS "t60"
        JOIN (
          SELECT "t61"."idx" AS "ix", "t61"."tenor" AS "tenor", "t63"."ici" AS "ici", "t61"."ibdc" AS "ibdc", "t61"."ieom" AS "ieom"
          FROM "INDICES" AS "t61"
          JOIN (
            SELECT "t62"."cal" AS "ixc", "t62"."ci" AS "ici"
            FROM "CALS" AS "t62"
          ) AS "t63" ON "t61"."icl" = "t63"."ixc"
          JOIN (
            SELECT "t64"."curve" AS "ixp"
            FROM "CURVES" AS "t64"
          ) AS "t65" ON "t61"."pcurve" = "t65"."ixp"
        ) AS "t66" ON "t60"."idx" = "t66"."ix"
      ) UNPIVOT ("__o67" FOR "__c67" IN ("__d67")) AS "t67"
      JOIN (
        SELECT "t68"."akey" AS "i_k", "t68"."fol" AS "i_fol"
        FROM "__let2" AS "t68"
      ) AS "t69" ON "t67"."i_key" = "t69"."i_k"
    ) UNPIVOT ("__o70" FOR "__c70" IN ("__d70")) AS "t70"
    JOIN (
      SELECT "t71"."akey" AS "j_k", "t71"."beom" AS "j_beom"
      FROM "__let2" AS "t71"
    ) AS "t72" ON "t70"."j_key" = "t72"."j_k"
  ) AS "t73"
  JOIN (
    SELECT "t74"."akey" AS "m_k", "t74"."fol" AS "m_fol", "t74"."pre" AS "m_pre", "t74"."mf" AS "m_mf", "t74"."eomb" AS "m_eomb"
    FROM "__let2" AS "t74"
  ) AS "t75" ON "t73"."m_key" = "t75"."m_k"),
"__let7" AS (SELECT "t88"."icurve" AS "curve", "t88"."ik" AS "k", "t88"."fy_fol" AS "v", CASE WHEN "t88"."ibdc" = 'F' THEN "t90"."fz_fol" WHEN "t88"."ibdc" = 'P' THEN "t90"."fz_pre" ELSE "t90"."fz_mf" END AS "mat"
  FROM (
    SELECT "t85"."icurve", "t85"."ik", "t85"."ibdc", "t87"."fy_fol", "t85"."ici" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t85"."fm") AS "fz_key"
    FROM (
      SELECT 1 AS "__d85", "t77"."fm", "t78"."icurve", "t78"."ik", "t84"."ici", "t84"."ibdc", "t84"."ici" * 100000 + DATEDIFF(DAY, DATE '2026-12-01', "t77"."fv") AS "fy_key"
      FROM "FRAS" AS "t77"
      JOIN "__let4" AS "t78" ON "t77"."trade" = "t78"."itrade"
      JOIN (
        SELECT "t79"."idx" AS "ix", "t81"."ici" AS "ici", "t79"."ibdc" AS "ibdc"
        FROM "INDICES" AS "t79"
        JOIN (
          SELECT "t80"."cal" AS "ixc", "t80"."ci" AS "ici"
          FROM "CALS" AS "t80"
        ) AS "t81" ON "t79"."icl" = "t81"."ixc"
        JOIN (
          SELECT "t82"."curve" AS "ixp"
          FROM "CURVES" AS "t82"
        ) AS "t83" ON "t79"."pcurve" = "t83"."ixp"
      ) AS "t84" ON "t77"."fidx" = "t84"."ix"
    ) UNPIVOT ("__o85" FOR "__c85" IN ("__d85")) AS "t85"
    JOIN (
      SELECT "t86"."akey" AS "fy_k", "t86"."fol" AS "fy_fol"
      FROM "__let2" AS "t86"
    ) AS "t87" ON "t85"."fy_key" = "t87"."fy_k"
  ) AS "t88"
  JOIN (
    SELECT "t89"."akey" AS "fz_k", "t89"."fol" AS "fz_fol", "t89"."pre" AS "fz_pre", "t89"."mf" AS "fz_mf"
    FROM "__let2" AS "t89"
  ) AS "t90" ON "t88"."fz_key" = "t90"."fz_k"),
"__let8" AS (SELECT "t96"."curve" AS "pc", "t96"."k" AS "pk", "t96"."interp" AS "interp", "t96"."pdate" AS "pdate", "t96"."tk" AS "tk", CASE WHEN "t96"."pp0" IS NULL THEN DATE '2026-12-21' ELSE "t96"."pp0" END AS "pp", CASE WHEN "t96"."tp0" IS NULL THEN 0::DOUBLE ELSE "t96"."tp0" END AS "tp", CASE WHEN "t96"."k" = 1 THEN CAST(-1.0 AS NUMBER(2,1)) WHEN "t96"."tpp0" IS NULL THEN 0::DOUBLE ELSE "t96"."tpp0" END AS "tpp"
  FROM (
    SELECT "t93"."curve" AS "curve", "t93"."k" AS "k", "t95"."interp" AS "interp", "t93"."d" AS "pdate", (CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t93"."d") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) AS "tk", LAG("t93"."d") OVER (PARTITION BY "t93"."curve" ORDER BY "t93"."k" NULLS LAST) AS "pp0", LAG((CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t93"."d") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE))) OVER (PARTITION BY "t93"."curve" ORDER BY "t93"."k" NULLS LAST) AS "tp0", LAG((CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t93"."d") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)), 2) OVER (PARTITION BY "t93"."curve" ORDER BY "t93"."k" NULLS LAST) AS "tpp0"
    FROM (
      SELECT "t92"."curve", "t92"."k", "t92"."d", ROW_NUMBER() OVER (PARTITION BY "t92"."curve", "t92"."k" ORDER BY "t92"."d" DESC NULLS FIRST) AS "rn"
      FROM (
        SELECT "t57"."curve" AS "curve", "t57"."k" AS "k", "t57"."e" AS "d"
        FROM "__let5" AS "t57"
        UNION ALL
        SELECT "t58"."curve" AS "curve", "t58"."k" AS "k", "t58"."pay" AS "d"
        FROM "__let5" AS "t58"
        UNION ALL
        SELECT "t76"."curve" AS "curve", "t76"."k" AS "k", "t76"."mat" AS "d"
        FROM "__let6" AS "t76"
        UNION ALL
        SELECT "t91"."curve" AS "curve", "t91"."k" AS "k", "t91"."mat" AS "d"
        FROM "__let7" AS "t91"
      ) AS "t92"
      QUALIFY ROW_NUMBER() OVER (PARTITION BY "t92"."curve", "t92"."k" ORDER BY "t92"."d" DESC NULLS FIRST) = 1
    ) AS "t93"
    JOIN (
      SELECT "t94"."curve" AS "cname", "t94"."interp" AS "interp"
      FROM "CURVES" AS "t94"
    ) AS "t95" ON "t93"."curve" = "t95"."cname"
  ) AS "t96"),
"__let9" AS (SELECT "t56"."curve", "t56"."k", "t56"."kind", "t56"."s", "t56"."e", "t56"."pay", "t56"."yf", "t97"."pp"
  FROM (
    SELECT "t55"."curve", "t55"."k", "t55"."kind", "t55"."s", "t55"."e", "t55"."pay", "t55"."yf"
    FROM "__let5" AS "t55"
    WHERE "t55"."ikind" = 'OIS'
  ) AS "t56"
  JOIN "__let8" AS "t97" ON "t56"."curve" = "t97"."pc" AND "t56"."k" = "t97"."pk"),
"__let10" AS (SELECT "t100"."curve" AS "curve", "t100"."k" AS "k", "t100"."s" AS "s", "t100"."e" AS "e", ROW_NUMBER() OVER (PARTITION BY "t100"."curve", "t100"."k" ORDER BY "t100"."s" NULLS LAST) AS "ra", ROW_NUMBER() OVER (PARTITION BY "t100"."curve", "t100"."k" ORDER BY "t100"."e" DESC NULLS FIRST) AS "rb"
  FROM "__let9" AS "t100"
  WHERE "t100"."kind" = 'OIS'),
"__let11" AS (SELECT "t108"."curve" AS "curve", "t108"."k" AS "k", "t108"."role" AS "role", "t108"."j" AS "j", "t108"."dp" AS "dp", "t108"."fa" AS "fa", "t108"."t1" AS "t1", CASE WHEN "t108"."d1" >= "t108"."pp" THEN 0::DOUBLE WHEN "t108"."k" = 2 THEN 0::DOUBLE WHEN "t108"."interp" = 'LINEAR_ZERO' THEN (1::DOUBLE - CASE WHEN "t108"."tp" - "t108"."tpp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t108"."t1" - "t108"."tpp" AS DOUBLE) / CAST("t108"."tp" - "t108"."tpp" AS DOUBLE)) END) * "t108"."t1" ELSE (1::DOUBLE - CASE WHEN "t108"."tp" - "t108"."tpp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t108"."t1" - "t108"."tpp" AS DOUBLE) / CAST("t108"."tp" - "t108"."tpp" AS DOUBLE)) END) * "t108"."tpp" END - "t108"."rt" * CASE WHEN "t108"."d2" >= "t108"."pp" THEN 0::DOUBLE WHEN "t108"."k" = 2 THEN 0::DOUBLE WHEN "t108"."interp" = 'LINEAR_ZERO' THEN (1::DOUBLE - CASE WHEN "t108"."tp" - "t108"."tpp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t108"."t2" - "t108"."tpp" AS DOUBLE) / CAST("t108"."tp" - "t108"."tpp" AS DOUBLE)) END) * "t108"."t2" ELSE (1::DOUBLE - CASE WHEN "t108"."tp" - "t108"."tpp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t108"."t2" - "t108"."tpp" AS DOUBLE) / CAST("t108"."tp" - "t108"."tpp" AS DOUBLE)) END) * "t108"."tpp" END AS "ca2", CASE WHEN "t108"."d1" >= "t108"."pp" THEN CASE WHEN "t108"."k" = 1 THEN 0::DOUBLE WHEN "t108"."interp" = 'LINEAR_ZERO' THEN (1::DOUBLE - CASE WHEN "t108"."tk" - "t108"."tp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t108"."t1" - "t108"."tp" AS DOUBLE) / CAST("t108"."tk" - "t108"."tp" AS DOUBLE)) END) * "t108"."t1" ELSE (1::DOUBLE - CASE WHEN "t108"."tk" - "t108"."tp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t108"."t1" - "t108"."tp" AS DOUBLE) / CAST("t108"."tk" - "t108"."tp" AS DOUBLE)) END) * "t108"."tp" END WHEN "t108"."k" = 2 THEN "t108"."t1" WHEN "t108"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t108"."tp" - "t108"."tpp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t108"."t1" - "t108"."tpp" AS DOUBLE) / CAST("t108"."tp" - "t108"."tpp" AS DOUBLE)) END * "t108"."t1" ELSE CASE WHEN "t108"."tp" - "t108"."tpp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t108"."t1" - "t108"."tpp" AS DOUBLE) / CAST("t108"."tp" - "t108"."tpp" AS DOUBLE)) END * "t108"."tp" END - "t108"."rt" * CASE WHEN "t108"."d2" >= "t108"."pp" THEN CASE WHEN "t108"."k" = 1 THEN 0::DOUBLE WHEN "t108"."interp" = 'LINEAR_ZERO' THEN (1::DOUBLE - CASE WHEN "t108"."tk" - "t108"."tp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t108"."t2" - "t108"."tp" AS DOUBLE) / CAST("t108"."tk" - "t108"."tp" AS DOUBLE)) END) * "t108"."t2" ELSE (1::DOUBLE - CASE WHEN "t108"."tk" - "t108"."tp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t108"."t2" - "t108"."tp" AS DOUBLE) / CAST("t108"."tk" - "t108"."tp" AS DOUBLE)) END) * "t108"."tp" END WHEN "t108"."k" = 2 THEN "t108"."t2" WHEN "t108"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t108"."tp" - "t108"."tpp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t108"."t2" - "t108"."tpp" AS DOUBLE) / CAST("t108"."tp" - "t108"."tpp" AS DOUBLE)) END * "t108"."t2" ELSE CASE WHEN "t108"."tp" - "t108"."tpp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t108"."t2" - "t108"."tpp" AS DOUBLE) / CAST("t108"."tp" - "t108"."tpp" AS DOUBLE)) END * "t108"."tp" END AS "ca", CASE WHEN "t108"."d1" >= "t108"."pp" THEN CASE WHEN "t108"."k" = 1 THEN "t108"."t1" WHEN "t108"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t108"."tk" - "t108"."tp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t108"."t1" - "t108"."tp" AS DOUBLE) / CAST("t108"."tk" - "t108"."tp" AS DOUBLE)) END * "t108"."t1" ELSE CASE WHEN "t108"."tk" - "t108"."tp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t108"."t1" - "t108"."tp" AS DOUBLE) / CAST("t108"."tk" - "t108"."tp" AS DOUBLE)) END * "t108"."tk" END ELSE 0::DOUBLE END - "t108"."rt" * CASE WHEN "t108"."d2" >= "t108"."pp" THEN CASE WHEN "t108"."k" = 1 THEN "t108"."t2" WHEN "t108"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t108"."tk" - "t108"."tp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t108"."t2" - "t108"."tp" AS DOUBLE) / CAST("t108"."tk" - "t108"."tp" AS DOUBLE)) END * "t108"."t2" ELSE CASE WHEN "t108"."tk" - "t108"."tp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t108"."t2" - "t108"."tp" AS DOUBLE) / CAST("t108"."tk" - "t108"."tp" AS DOUBLE)) END * "t108"."tk" END ELSE 0::DOUBLE END AS "cb"
  FROM (
    SELECT 1 AS "__d", "t106"."curve", "t106"."k", "t106"."role", "t106"."d1", "t106"."d2", "t106"."dp", "t106"."fa", "t106"."rt", "t107"."interp", "t107"."tk", "t107"."pp", "t107"."tp", "t107"."tpp", (CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t106"."d1") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) AS "t1", (CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t106"."d2") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) AS "t2", ROW_NUMBER() OVER (PARTITION BY "t106"."curve", "t106"."k" ORDER BY "t106"."role" NULLS LAST, "t106"."d1" NULLS LAST, "t106"."d2" NULLS LAST) AS "j"
    FROM (
      SELECT "t98"."curve" AS "curve", "t98"."k" AS "k", 'FIX' AS "role", "t98"."pay" AS "d1", "t98"."pay" AS "d2", "t98"."pay" AS "dp", "t98"."yf" AS "fa", CAST(DATEDIFF(DAY, "t98"."pay", "t98"."pay") AS DOUBLE) AS "rt"
      FROM "__let9" AS "t98"
      WHERE "t98"."kind" = 'FIXED' AND "t98"."pay" > "t98"."pp"
      UNION ALL
      SELECT "t99"."curve" AS "curve", "t99"."k" AS "k", 'PREV' AS "role", "t99"."pp" AS "d1", "t99"."pp" AS "d2", "t99"."pp" AS "dp", CAST(DATEDIFF(DAY, "t99"."pp", "t99"."pp") AS DOUBLE) + 1::DOUBLE AS "fa", CAST(DATEDIFF(DAY, "t99"."pp", "t99"."pp") AS DOUBLE) AS "rt"
      FROM "__let9" AS "t99"
      WHERE "t99"."kind" = 'FIXED' AND "t99"."pay" <= "t99"."pp"
      GROUP BY "t99"."curve", "t99"."k", "t99"."pp"
      UNION ALL
      SELECT "t101"."curve" AS "curve", "t101"."k" AS "k", 'END' AS "role", "t101"."e" AS "d1", "t101"."e" AS "d2", "t101"."e" AS "dp", CAST(DATEDIFF(DAY, "t101"."e", "t101"."e") AS DOUBLE) - 1::DOUBLE AS "fa", CAST(DATEDIFF(DAY, "t101"."e", "t101"."e") AS DOUBLE) AS "rt"
      FROM "__let10" AS "t101"
      WHERE "t101"."rb" = 1
      UNION ALL
      SELECT "t102"."curve" AS "curve", "t102"."k" AS "k", 'PS' AS "role", "t102"."s" AS "d1", "t102"."s" AS "d2", "t102"."s" AS "dp", CAST(DATEDIFF(DAY, "t102"."s", "t102"."s") AS DOUBLE) + 1::DOUBLE AS "fa", CAST(DATEDIFF(DAY, "t102"."s", "t102"."s") AS DOUBLE) AS "rt"
      FROM "__let10" AS "t102"
      WHERE "t102"."ra" = 1 AND "t102"."k" = 1
      UNION ALL
      SELECT "t103"."curve" AS "curve", "t103"."k" AS "k", 'RAT' AS "role", "t103"."v" AS "d1", "t103"."mat" AS "d2", "t103"."v" AS "dp", CAST(DATEDIFF(DAY, "t103"."v", "t103"."v") AS DOUBLE) + 1::DOUBLE AS "fa", CAST(DATEDIFF(DAY, "t103"."v", "t103"."v") AS DOUBLE) + 1::DOUBLE AS "rt"
      FROM "__let7" AS "t103"
      UNION ALL
      SELECT "t104"."curve" AS "curve", "t104"."k" AS "k", 'FLT' AS "role", "t104"."v" AS "d1", "t104"."mat" AS "d2", "t104"."pay" AS "dp", CASE WHEN (CAST(CAST(DATEDIFF(DAY, "t104"."v", "t104"."mat") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST("t104"."yf" AS DOUBLE) / CAST((CAST(CAST(DATEDIFF(DAY, "t104"."v", "t104"."mat") AS DOUBLE) AS DOUBLE) / CAST(CAST(360.0 AS NUMBER(4,1)) AS DOUBLE)) AS DOUBLE)) END AS "fa", CAST(DATEDIFF(DAY, "t104"."v", "t104"."v") AS DOUBLE) + 1::DOUBLE AS "rt"
      FROM "__let6" AS "t104"
      JOIN "__let8" AS "t105" ON "t104"."curve" = "t105"."pc" AND "t104"."k" = "t105"."pk"
      WHERE "t104"."mat" > "t105"."pp"
    ) AS "t106"
    JOIN "__let8" AS "t107" ON "t106"."curve" = "t107"."pc" AND "t106"."k" = "t107"."pk"
  ) UNPIVOT ("__o" FOR "__c" IN ("__d")) AS "t108"),
"dfp" AS (SELECT "dpay", "seg", "da", "db" FROM (SELECT 1 AS "__d5", "dpay", "seg", "da", "db" FROM (
    SELECT "t128"."dpay" AS "dpay", "t130"."pk" AS "seg", CASE WHEN "t128"."dpay" >= "t130"."pp" THEN CASE WHEN "t130"."pk" = 1 THEN 0::DOUBLE WHEN "t130"."interp" = 'LINEAR_ZERO' THEN (1::DOUBLE - CASE WHEN "t130"."tk" - "t130"."tp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST((CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t128"."dpay") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) - "t130"."tp" AS DOUBLE) / CAST("t130"."tk" - "t130"."tp" AS DOUBLE)) END) * (CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t128"."dpay") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) ELSE (1::DOUBLE - CASE WHEN "t130"."tk" - "t130"."tp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST((CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t128"."dpay") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) - "t130"."tp" AS DOUBLE) / CAST("t130"."tk" - "t130"."tp" AS DOUBLE)) END) * "t130"."tp" END WHEN "t130"."pk" = 2 THEN (CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t128"."dpay") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) WHEN "t130"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t130"."tp" - "t130"."tpp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST((CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t128"."dpay") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) - "t130"."tpp" AS DOUBLE) / CAST("t130"."tp" - "t130"."tpp" AS DOUBLE)) END * (CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t128"."dpay") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) ELSE CASE WHEN "t130"."tp" - "t130"."tpp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST((CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t128"."dpay") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) - "t130"."tpp" AS DOUBLE) / CAST("t130"."tp" - "t130"."tpp" AS DOUBLE)) END * "t130"."tp" END AS "da", CASE WHEN "t128"."dpay" >= "t130"."pp" THEN CASE WHEN "t130"."pk" = 1 THEN (CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t128"."dpay") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) WHEN "t130"."interp" = 'LINEAR_ZERO' THEN CASE WHEN "t130"."tk" - "t130"."tp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST((CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t128"."dpay") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) - "t130"."tp" AS DOUBLE) / CAST("t130"."tk" - "t130"."tp" AS DOUBLE)) END * (CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t128"."dpay") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) ELSE CASE WHEN "t130"."tk" - "t130"."tp" = 0 THEN CAST(CHR(31) || ('LG#1') || CHR(31) AS DOUBLE) ELSE (CAST((CAST(CAST(DATEDIFF(DAY, DATE '2026-12-21', "t128"."dpay") AS DOUBLE) AS DOUBLE) / CAST(CAST(365.0 AS NUMBER(4,1)) AS DOUBLE)) - "t130"."tp" AS DOUBLE) / CAST("t130"."tk" - "t130"."tp" AS DOUBLE)) END * "t130"."tk" END ELSE 0::DOUBLE END AS "db"
    FROM (
      SELECT DISTINCT "t127"."pay" AS "dpay"
      FROM "__let5" AS "t127"
      WHERE "t127"."ikind" = 'SWAP'
    ) AS "t128"
    JOIN (
      SELECT "t129"."pk", "t129"."interp", "t129"."pdate", "t129"."tk", "t129"."pp", "t129"."tp", "t129"."tpp"
      FROM "__let8" AS "t129"
      WHERE "t129"."pc" = 'EUR_D'
    ) AS "t130" ON "t128"."dpay" > "t130"."pp" AND "t128"."dpay" <= "t130"."pdate"
  )) UNPIVOT ("__o5" FOR "__c5" IN ("__d5"))),
"trm" AS ((SELECT "curve", "k", "j", "rl", "fa", "ca2", "ca", "cb", "ps1", "seg", "da", "db" FROM (SELECT 1 AS "__d1", "curve", "k", "j", "rl", "fa", "ca2", "ca", "cb", "ps1", "seg", "da", "db" FROM (SELECT "t"."curve", "t"."k", "t"."j", CASE "t"."role" WHEN 'FIX' THEN 1 WHEN 'PREV' THEN 2 WHEN 'FLT' THEN 3 WHEN 'RAT' THEN 4 ELSE 0 END AS "rl", "t"."fa", "t"."ca2", "t"."ca", "t"."cb", CASE WHEN "t"."role" = 'PS' THEN "t"."t1" ELSE 0::DOUBLE END AS "ps1", "d"."seg", "d"."da", "d"."db" FROM "__let11" AS "t" LEFT JOIN "dfp" AS "d" ON "t"."role" = 'FLT' AND "t"."dp" = "d"."dpay")) UNPIVOT ("__o1" FOR "__c1" IN ("__d1")))),
"lng" AS (SELECT 'T' AS "part", "curve", "k", "j", "rl", "fa", "ca2", "ca", "cb", "ps1", "seg", "da", "db", 0 AS "fk", '' AS "label", NULL::DATE AS "pdate", NULL::DOUBLE AS "tau" FROM "trm" UNION ALL SELECT 'A', 'EUR_3M', "f"."k", ROW_NUMBER() OVER (PARTITION BY "f"."k" ORDER BY "f"."pay"), 0, "f"."yf", 0::DOUBLE, 0::DOUBLE, 0::DOUBLE, 0::DOUBLE, "d"."seg", "d"."da", "d"."db", 0, '', NULL::DATE, NULL::DOUBLE FROM "__let5" AS "f" JOIN "dfp" AS "d" ON "f"."pay" = "d"."dpay" WHERE "f"."ikind" = 'SWAP' AND "f"."kind" = 'FIXED' UNION ALL SELECT 'F', 'EUR_3M', "f"."k", ROW_NUMBER() OVER (PARTITION BY "f"."k" ORDER BY "g"."k"), 0, "f"."yf", 0::DOUBLE, 0::DOUBLE, 0::DOUBLE, 0::DOUBLE, "d"."seg", "d"."da", "d"."db", "g"."k", '', NULL::DATE, NULL::DOUBLE FROM "__let6" AS "f" JOIN "__let8" AS "p" ON "f"."curve" = "p"."pc" AND "f"."k" = "p"."pk" AND "f"."mat" <= "p"."pp" JOIN "__let7" AS "g" ON "f"."curve" = "g"."curve" AND "f"."v" = "g"."v" AND "f"."mat" = "g"."mat" JOIN "dfp" AS "d" ON "f"."pay" = "d"."dpay" UNION ALL SELECT 'K', "i"."icurve", "i"."ik", 0, 0, 0::DOUBLE, 0::DOUBLE, 0::DOUBLE, 0::DOUBLE, 0::DOUBLE, 0, 0::DOUBLE, 0::DOUBLE, 0, "i"."ilabel", "p"."pdate", DATEDIFF(DAY, "g"."v", "g"."mat")::DOUBLE / 360::DOUBLE FROM "__let4" AS "i" JOIN "__let8" AS "p" ON "i"."icurve" = "p"."pc" AND "i"."ik" = "p"."pk" LEFT JOIN "__let7" AS "g" ON "i"."icurve" = "g"."curve" AND "i"."ik" = "g"."k"),
"kall" AS (SELECT ARRAY_AGG(CASE WHEN "curve" = 'EUR_D' THEN "ed" END) WITHIN GROUP (ORDER BY "k") AS "kd", ARRAY_AGG(CASE WHEN "curve" = 'EUR_3M' THEN "e3" END) WITHIN GROUP (ORDER BY "k") AS "k3", ARRAY_AGG(CASE WHEN "curve" = 'EUR_D' THEN "lb" END) WITHIN GROUP (ORDER BY "k") AS "ld", ARRAY_AGG(CASE WHEN "curve" = 'EUR_3M' THEN "lb" END) WITHIN GROUP (ORDER BY "k") AS "l3", MAX(CASE WHEN "curve" = 'EUR_D' AND "k" = 1 THEN "ps" END) AS "pst1" FROM (SELECT "curve", "k", SUM("ps1") AS "ps", ARRAY_CONSTRUCT(MAX("label"), TO_CHAR(MAX("pdate"), 'YYYY-MM-DD')) AS "lb", CASE WHEN "curve" = 'EUR_D' THEN ["k", MAX(CASE WHEN "rl" = 2 THEN 1 ELSE 0 END), SUM("ps1"), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 1 THEN "rl" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 1 THEN "fa" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 1 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 1 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 1 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 2 THEN "rl" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 2 THEN "fa" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 2 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 2 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 2 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 3 THEN "rl" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 3 THEN "fa" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 3 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 3 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 3 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 4 THEN "rl" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 4 THEN "fa" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 4 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 4 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 4 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 5 THEN "rl" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 5 THEN "fa" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 5 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 5 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 5 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 6 THEN "rl" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 6 THEN "fa" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 6 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 6 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 6 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 7 THEN "rl" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 7 THEN "fa" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 7 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 7 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 7 THEN "cb" END), 0::DOUBLE)] END AS "ed", CASE WHEN "curve" = 'EUR_3M' THEN ["k", MAX(CASE WHEN "rl" = 4 THEN 1 ELSE 0 END), MAX(CASE WHEN "part" = 'K' THEN "tau" END), SUM("ps1"), COALESCE(ARRAY_AGG(CASE WHEN "part" = 'T' THEN ["rl", "fa", "seg", "da", "db"] END) WITHIN GROUP (ORDER BY "j"), []), COALESCE(ARRAY_AGG(CASE WHEN "part" = 'A' THEN ["fa", "seg", "da", "db"] END) WITHIN GROUP (ORDER BY "j"), []), COALESCE(ARRAY_AGG(CASE WHEN "part" = 'F' THEN ["fk", "fa", "seg", "da", "db"] END) WITHIN GROUP (ORDER BY "j"), []), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 1 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 1 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 1 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 2 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 2 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 2 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 3 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 3 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 3 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 4 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 4 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 4 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 5 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 5 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 5 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 6 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 6 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 6 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 7 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 7 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 7 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 8 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 8 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 8 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 9 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 9 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 9 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 10 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 10 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 10 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 11 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 11 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 11 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 12 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 12 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 12 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 13 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 13 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 13 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 14 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 14 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 14 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 15 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 15 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 15 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 16 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 16 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 16 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 17 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 17 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 17 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 18 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 18 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 18 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 19 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 19 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 19 THEN "cb" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 20 THEN "ca2" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 20 THEN "ca" END), 0::DOUBLE), COALESCE(MAX(CASE WHEN "part" = 'T' AND "j" = 20 THEN "cb" END), 0::DOUBLE)] END AS "e3" FROM "lng" GROUP BY "curve", "k")),
"qs" AS (SELECT "sid", ARRAY_AGG(CASE WHEN "qcurve" = 'EUR_D' THEN "q" END) WITHIN GROUP (ORDER BY "qk") AS "qd", ARRAY_AGG(CASE WHEN "qcurve" = 'EUR_3M' THEN "q" END) WITHIN GROUP (ORDER BY "qk") AS "q3" FROM "QUOTES" GROUP BY "sid"),
"z" AS (SELECT "sid", "q3", "zs", "k3", "ld", "l3" FROM (SELECT 1 AS "__d1", "f1".* FROM (SELECT "sid", "q3", REDUCE("kd", [0::DOUBLE, 0::DOUBLE], (s, e) -> ARRAY_CAT(s, TRANSFORM([[CASE WHEN e[0]::INT = 1 THEN 0::DOUBLE ELSE (1 - CASE WHEN e[1]::INT = 1 THEN "qd"[e[0]::INT - 1]::DOUBLE / "qd"[e[0]::INT - 2]::DOUBLE ELSE 0 END) * EXP(-"pst1" * s[2]::DOUBLE) END, (CASE e[3]::INT WHEN 1 THEN -"qd"[e[0]::INT - 1]::DOUBLE * e[4]::DOUBLE WHEN 2 THEN "qd"[e[0]::INT - 1]::DOUBLE / "qd"[e[0]::INT - 2]::DOUBLE ELSE e[4]::DOUBLE END) * EXP(-(e[5]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[6]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[7]::DOUBLE, (CASE e[8]::INT WHEN 1 THEN -"qd"[e[0]::INT - 1]::DOUBLE * e[9]::DOUBLE WHEN 2 THEN "qd"[e[0]::INT - 1]::DOUBLE / "qd"[e[0]::INT - 2]::DOUBLE ELSE e[9]::DOUBLE END) * EXP(-(e[10]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[11]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[12]::DOUBLE, (CASE e[13]::INT WHEN 1 THEN -"qd"[e[0]::INT - 1]::DOUBLE * e[14]::DOUBLE WHEN 2 THEN "qd"[e[0]::INT - 1]::DOUBLE / "qd"[e[0]::INT - 2]::DOUBLE ELSE e[14]::DOUBLE END) * EXP(-(e[15]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[16]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[17]::DOUBLE, (CASE e[18]::INT WHEN 1 THEN -"qd"[e[0]::INT - 1]::DOUBLE * e[19]::DOUBLE WHEN 2 THEN "qd"[e[0]::INT - 1]::DOUBLE / "qd"[e[0]::INT - 2]::DOUBLE ELSE e[19]::DOUBLE END) * EXP(-(e[20]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[21]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[22]::DOUBLE, (CASE e[23]::INT WHEN 1 THEN -"qd"[e[0]::INT - 1]::DOUBLE * e[24]::DOUBLE WHEN 2 THEN "qd"[e[0]::INT - 1]::DOUBLE / "qd"[e[0]::INT - 2]::DOUBLE ELSE e[24]::DOUBLE END) * EXP(-(e[25]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[26]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[27]::DOUBLE, (CASE e[28]::INT WHEN 1 THEN -"qd"[e[0]::INT - 1]::DOUBLE * e[29]::DOUBLE WHEN 2 THEN "qd"[e[0]::INT - 1]::DOUBLE / "qd"[e[0]::INT - 2]::DOUBLE ELSE e[29]::DOUBLE END) * EXP(-(e[30]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[31]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[32]::DOUBLE, (CASE e[33]::INT WHEN 1 THEN -"qd"[e[0]::INT - 1]::DOUBLE * e[34]::DOUBLE WHEN 2 THEN "qd"[e[0]::INT - 1]::DOUBLE / "qd"[e[0]::INT - 2]::DOUBLE ELSE e[34]::DOUBLE END) * EXP(-(e[35]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[36]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[37]::DOUBLE, CASE WHEN e[0]::INT = 1 THEN "qd"[0]::DOUBLE ELSE s[e[0]::INT]::DOUBLE END]], v -> REDUCE([v, v, v, v, v], v[15]::DOUBLE, (x DOUBLE, w) -> x - (w[0]::DOUBLE + w[1]::DOUBLE * EXP(-w[2]::DOUBLE * x) + w[3]::DOUBLE * EXP(-w[4]::DOUBLE * x) + w[5]::DOUBLE * EXP(-w[6]::DOUBLE * x) + w[7]::DOUBLE * EXP(-w[8]::DOUBLE * x) + w[9]::DOUBLE * EXP(-w[10]::DOUBLE * x) + w[11]::DOUBLE * EXP(-w[12]::DOUBLE * x) + w[13]::DOUBLE * EXP(-w[14]::DOUBLE * x)) / (-w[2]::DOUBLE * w[1]::DOUBLE * EXP(-w[2]::DOUBLE * x) + -w[4]::DOUBLE * w[3]::DOUBLE * EXP(-w[4]::DOUBLE * x) + -w[6]::DOUBLE * w[5]::DOUBLE * EXP(-w[6]::DOUBLE * x) + -w[8]::DOUBLE * w[7]::DOUBLE * EXP(-w[8]::DOUBLE * x) + -w[10]::DOUBLE * w[9]::DOUBLE * EXP(-w[10]::DOUBLE * x) + -w[12]::DOUBLE * w[11]::DOUBLE * EXP(-w[12]::DOUBLE * x) + -w[14]::DOUBLE * w[13]::DOUBLE * EXP(-w[14]::DOUBLE * x)))))) AS "zs", "k3", "ld", "l3" FROM "qs" CROSS JOIN "kall") AS "f1") UNPIVOT ("__o1" FOR "__c1" IN ("__d1"))),
"eq" AS (SELECT "sid", "q3", "zs", "cs", "an", "fr", "k3", "ld", "l3" FROM (SELECT 1 AS "__d2", "f2".* FROM (SELECT "sid", "q3", "zs", "k3", "ld", "l3", TRANSFORM("k3", e -> TRANSFORM(e[4]::ARRAY, t -> CASE t[0]::INT WHEN 3 THEN t[1]::DOUBLE * EXP(-(t[3]::DOUBLE * "zs"[t[2]::INT]::DOUBLE + t[4]::DOUBLE * "zs"[t[2]::INT + 1]::DOUBLE)) ELSE t[1]::DOUBLE END)) AS "cs", TRANSFORM("k3", e -> CASE WHEN ARRAY_SIZE(e[5]) = 0 THEN NULL ELSE REDUCE(e[5]::ARRAY, 0::DOUBLE, (a DOUBLE, t) -> a + CASE WHEN t[1]::INT = 0 THEN 0::DOUBLE ELSE t[0]::DOUBLE * EXP(-(t[2]::DOUBLE * "zs"[t[1]::INT]::DOUBLE + t[3]::DOUBLE * "zs"[t[1]::INT + 1]::DOUBLE)) END) END) AS "an", TRANSFORM("k3", e -> CASE WHEN ARRAY_SIZE(e[6]) = 0 THEN NULL ELSE REDUCE(e[6]::ARRAY, 0::DOUBLE, (a DOUBLE, t) -> a + CASE WHEN t[2]::INT = 0 THEN 0::DOUBLE ELSE t[1]::DOUBLE * "q3"[t[0]::INT - 1]::DOUBLE * EXP(-(t[3]::DOUBLE * "zs"[t[2]::INT]::DOUBLE + t[4]::DOUBLE * "zs"[t[2]::INT + 1]::DOUBLE)) END) END) AS "fr" FROM "z") AS "f2") UNPIVOT ("__o2" FOR "__c2" IN ("__d2"))),
"w" AS (SELECT "sid", "zs", "zt", "ld", "l3" FROM (SELECT 1 AS "__d3", "f3".* FROM (SELECT "sid", "zs", "ld", "l3", REDUCE("k3", [0::DOUBLE, 0::DOUBLE], (s, e) -> ARRAY_CAT(s, TRANSFORM([[CASE WHEN NOT IS_NULL_VALUE(e[2]) THEN -(1::DOUBLE + "q3"[e[0]::INT - 1]::DOUBLE * e[2]::DOUBLE) ELSE CASE WHEN "an"[e[0]::INT - 2]::DOUBLE IS NULL THEN "fr"[e[0]::INT - 1]::DOUBLE ELSE "q3"[e[0]::INT - 2]::DOUBLE * "an"[e[0]::INT - 2]::DOUBLE END - "q3"[e[0]::INT - 1]::DOUBLE * "an"[e[0]::INT - 1]::DOUBLE END - CASE WHEN e[1]::INT = 1 THEN 0::DOUBLE ELSE REDUCE("cs"[e[0]::INT - 1]::ARRAY, 0::DOUBLE, (a DOUBLE, u) -> a + u::DOUBLE) END, COALESCE("cs"[e[0]::INT - 1][0]::DOUBLE, 0) * EXP(-(e[7]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[8]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[9]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][1]::DOUBLE, 0) * EXP(-(e[10]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[11]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[12]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][2]::DOUBLE, 0) * EXP(-(e[13]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[14]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[15]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][3]::DOUBLE, 0) * EXP(-(e[16]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[17]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[18]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][4]::DOUBLE, 0) * EXP(-(e[19]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[20]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[21]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][5]::DOUBLE, 0) * EXP(-(e[22]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[23]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[24]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][6]::DOUBLE, 0) * EXP(-(e[25]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[26]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[27]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][7]::DOUBLE, 0) * EXP(-(e[28]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[29]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[30]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][8]::DOUBLE, 0) * EXP(-(e[31]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[32]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[33]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][9]::DOUBLE, 0) * EXP(-(e[34]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[35]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[36]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][10]::DOUBLE, 0) * EXP(-(e[37]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[38]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[39]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][11]::DOUBLE, 0) * EXP(-(e[40]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[41]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[42]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][12]::DOUBLE, 0) * EXP(-(e[43]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[44]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[45]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][13]::DOUBLE, 0) * EXP(-(e[46]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[47]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[48]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][14]::DOUBLE, 0) * EXP(-(e[49]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[50]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[51]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][15]::DOUBLE, 0) * EXP(-(e[52]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[53]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[54]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][16]::DOUBLE, 0) * EXP(-(e[55]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[56]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[57]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][17]::DOUBLE, 0) * EXP(-(e[58]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[59]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[60]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][18]::DOUBLE, 0) * EXP(-(e[61]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[62]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[63]::DOUBLE, COALESCE("cs"[e[0]::INT - 1][19]::DOUBLE, 0) * EXP(-(e[64]::DOUBLE * s[e[0]::INT - 1]::DOUBLE + e[65]::DOUBLE * s[e[0]::INT]::DOUBLE)), e[66]::DOUBLE, CASE WHEN e[0]::INT = 1 THEN "q3"[0]::DOUBLE ELSE s[e[0]::INT]::DOUBLE END]], v -> REDUCE([v, v, v, v, v], v[41]::DOUBLE, (x DOUBLE, w) -> x - (w[0]::DOUBLE + w[1]::DOUBLE * EXP(-w[2]::DOUBLE * x) + w[3]::DOUBLE * EXP(-w[4]::DOUBLE * x) + w[5]::DOUBLE * EXP(-w[6]::DOUBLE * x) + w[7]::DOUBLE * EXP(-w[8]::DOUBLE * x) + w[9]::DOUBLE * EXP(-w[10]::DOUBLE * x) + w[11]::DOUBLE * EXP(-w[12]::DOUBLE * x) + w[13]::DOUBLE * EXP(-w[14]::DOUBLE * x) + w[15]::DOUBLE * EXP(-w[16]::DOUBLE * x) + w[17]::DOUBLE * EXP(-w[18]::DOUBLE * x) + w[19]::DOUBLE * EXP(-w[20]::DOUBLE * x) + w[21]::DOUBLE * EXP(-w[22]::DOUBLE * x) + w[23]::DOUBLE * EXP(-w[24]::DOUBLE * x) + w[25]::DOUBLE * EXP(-w[26]::DOUBLE * x) + w[27]::DOUBLE * EXP(-w[28]::DOUBLE * x) + w[29]::DOUBLE * EXP(-w[30]::DOUBLE * x) + w[31]::DOUBLE * EXP(-w[32]::DOUBLE * x) + w[33]::DOUBLE * EXP(-w[34]::DOUBLE * x) + w[35]::DOUBLE * EXP(-w[36]::DOUBLE * x) + w[37]::DOUBLE * EXP(-w[38]::DOUBLE * x) + w[39]::DOUBLE * EXP(-w[40]::DOUBLE * x)) / (-w[2]::DOUBLE * w[1]::DOUBLE * EXP(-w[2]::DOUBLE * x) + -w[4]::DOUBLE * w[3]::DOUBLE * EXP(-w[4]::DOUBLE * x) + -w[6]::DOUBLE * w[5]::DOUBLE * EXP(-w[6]::DOUBLE * x) + -w[8]::DOUBLE * w[7]::DOUBLE * EXP(-w[8]::DOUBLE * x) + -w[10]::DOUBLE * w[9]::DOUBLE * EXP(-w[10]::DOUBLE * x) + -w[12]::DOUBLE * w[11]::DOUBLE * EXP(-w[12]::DOUBLE * x) + -w[14]::DOUBLE * w[13]::DOUBLE * EXP(-w[14]::DOUBLE * x) + -w[16]::DOUBLE * w[15]::DOUBLE * EXP(-w[16]::DOUBLE * x) + -w[18]::DOUBLE * w[17]::DOUBLE * EXP(-w[18]::DOUBLE * x) + -w[20]::DOUBLE * w[19]::DOUBLE * EXP(-w[20]::DOUBLE * x) + -w[22]::DOUBLE * w[21]::DOUBLE * EXP(-w[22]::DOUBLE * x) + -w[24]::DOUBLE * w[23]::DOUBLE * EXP(-w[24]::DOUBLE * x) + -w[26]::DOUBLE * w[25]::DOUBLE * EXP(-w[26]::DOUBLE * x) + -w[28]::DOUBLE * w[27]::DOUBLE * EXP(-w[28]::DOUBLE * x) + -w[30]::DOUBLE * w[29]::DOUBLE * EXP(-w[30]::DOUBLE * x) + -w[32]::DOUBLE * w[31]::DOUBLE * EXP(-w[32]::DOUBLE * x) + -w[34]::DOUBLE * w[33]::DOUBLE * EXP(-w[34]::DOUBLE * x) + -w[36]::DOUBLE * w[35]::DOUBLE * EXP(-w[36]::DOUBLE * x) + -w[38]::DOUBLE * w[37]::DOUBLE * EXP(-w[38]::DOUBLE * x) + -w[40]::DOUBLE * w[39]::DOUBLE * EXP(-w[40]::DOUBLE * x)))))) AS "zt" FROM "eq") AS "f3") UNPIVOT ("__o3" FOR "__c3" IN ("__d3"))),
"kn" AS (SELECT "sid", CASE WHEN "h".INDEX = 0 THEN 'EUR_D' ELSE 'EUR_3M' END AS "curve", "f".INDEX - 1 AS "k", CASE WHEN "h".INDEX = 0 THEN "ld" ELSE "l3" END["f".INDEX - 2] AS "lb", "f".VALUE::DOUBLE AS "z" FROM "w", LATERAL FLATTEN([0, 1]) AS "h", LATERAL FLATTEN(CASE WHEN "h".INDEX = 0 THEN "zs" ELSE "zt" END) AS "f" WHERE "f".INDEX >= 2)
SELECT "sid", "curve", "k", "lb"[0]::VARCHAR AS "label", "lb"[1]::VARCHAR::DATE AS "kd", "z" FROM "kn" WHERE "sid" <= 20 OR "sid" IN (97, 1000, 9999, 99999) UNION ALL SELECT -1, "curve", COUNT(*), '', DATE '2026-12-21', 0::DOUBLE FROM "kn" GROUP BY "curve"