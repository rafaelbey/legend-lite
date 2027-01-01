SELECT "t7"."firm" AS "firm", "t7"."city" AS "city", "t7"."headcount" AS "headcount", "t7"."avgAge" AS "avgAge", "t7"."youngest" AS "youngest", "t7"."oldest" AS "oldest", CASE WHEN "t7"."avgAge" >= 32 THEN 'seasoned' ELSE 'young' END AS "band"
FROM (
  SELECT "t3"."p_legalname" AS "firm", "t3"."HQ_p_name" AS "city", COUNT(1) AS "headcount", CAST(AVG(CAST("t0"."P_AGE" AS DECFLOAT)) AS DOUBLE) AS "avgAge", MIN("t0"."P_AGE") AS "youngest", MAX("t0"."P_AGE") AS "oldest"
  FROM "N_PERSON" AS "t0"
  LEFT OUTER JOIN (
    SELECT "t1"."ID" AS "id", "t1"."P_LEGALNAME" AS "p_legalname", "t2"."P_NAME" AS "HQ_p_name"
    FROM "N_FIRM" AS "t1"
    LEFT OUTER JOIN "N_CITY" AS "t2" ON "t1"."R_HQ" = "t2"."ID"
  ) AS "t3" ON "t0"."R_WORKS_AT" = "t3"."id"
  WHERE EXISTS (SELECT 1 FROM "N_FIRM" AS "t4" WHERE "t0"."R_WORKS_AT" = "t4"."ID") AND EXISTS (SELECT 1 FROM "N_FIRM" AS "t5" JOIN "N_CITY" AS "t6" ON "t5"."R_HQ" = "t6"."ID" WHERE "t0"."R_WORKS_AT" = "t5"."ID") AND "t0"."P_AGE" IS NOT NULL AND "t3"."HQ_p_name" IS NOT NULL AND ("t3"."HQ_p_name" IS DISTINCT FROM 'Nowhere')
  GROUP BY "t3"."p_legalname", "t3"."HQ_p_name"
  HAVING COUNT(1) >= 1
) AS "t7"
ORDER BY "t7"."headcount" DESC NULLS FIRST, "t7"."firm" NULLS LAST
