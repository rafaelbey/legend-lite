SELECT t0.p_legalname AS firm, t1.p_name AS city, NOT CASE WHEN NOT EXISTS (SELECT 1 FROM n_city AS t2 WHERE t0.r_hq = t2.id) THEN CAST(NULL AS JSON) ELSE CAST(concat('{"@labels":', '["City"]', CASE WHEN CASE WHEN NOT EXISTS (SELECT 1 FROM n_city AS t3 WHERE t0.r_hq = t3.id) THEN NULL WHEN t1.id IS NOT NULL THEN coalesce(list_aggregate(list_filter(['g::City:', CAST(t1.id AS VARCHAR)], lambda x: x IS NOT NULL), 'string_agg', ''), '') ELSE NULL END IS NULL THEN '' ELSE concat(',"@id":', '"', replace(replace(CASE WHEN NOT EXISTS (SELECT 1 FROM n_city AS t4 WHERE t0.r_hq = t4.id) THEN NULL WHEN t1.id IS NOT NULL THEN coalesce(list_aggregate(list_filter(['g::City:', CAST(t1.id AS VARCHAR)], lambda x: x IS NOT NULL), 'string_agg', ''), '') ELSE NULL END, '\', '\\'), '"', '\"'), '"') END, CASE WHEN t1.p_name IS NULL THEN '' ELSE concat(',"name":', '"', replace(replace(t1.p_name, '\', '\\'), '"', '\"'), '"') END, '}') AS JSON) END IS NOT NULL AS noHq, coalesce(t10.agg, 0) AS headcount, CAST(concat('[', substr(t11.agg, 2), ']') AS JSON) AS seniors, CASE WHEN t0.p_founded < 2000 THEN TRUE WHEN NOT t0.p_founded IS NOT NULL OR t0.p_founded IS NOT NULL AND NOT (t0.p_founded IS NOT NULL AND t0.p_founded < 2000) THEN FALSE ELSE NULL END AS old, CASE WHEN NOT CASE WHEN NOT EXISTS (SELECT 1 FROM n_city AS t7 WHERE t0.r_hq = t7.id) THEN CAST(NULL AS JSON) ELSE CAST(concat('{"@labels":', '["City"]', CASE WHEN CASE WHEN NOT EXISTS (SELECT 1 FROM n_city AS t8 WHERE t0.r_hq = t8.id) THEN NULL WHEN t1.id IS NOT NULL THEN coalesce(list_aggregate(list_filter(['g::City:', CAST(t1.id AS VARCHAR)], lambda x: x IS NOT NULL), 'string_agg', ''), '') ELSE NULL END IS NULL THEN '' ELSE concat(',"@id":', '"', replace(replace(CASE WHEN NOT EXISTS (SELECT 1 FROM n_city AS t9 WHERE t0.r_hq = t9.id) THEN NULL WHEN t1.id IS NOT NULL THEN coalesce(list_aggregate(list_filter(['g::City:', CAST(t1.id AS VARCHAR)], lambda x: x IS NOT NULL), 'string_agg', ''), '') ELSE NULL END, '\', '\\'), '"', '\"'), '"') END, CASE WHEN t1.p_name IS NULL THEN '' ELSE concat(',"name":', '"', replace(replace(t1.p_name, '\', '\\'), '"', '\"'), '"') END, '}') AS JSON) END IS NOT NULL THEN 'no hq' WHEN t1.p_name IS NULL THEN NULL ELSE concat('in ', t1.p_name) END AS "where"
FROM n_firm AS t0
LEFT OUTER JOIN n_city AS t1 ON t0.r_hq = t1.id
LEFT OUTER JOIN (
  SELECT t5.r_works_at, COUNT(1) AS agg
  FROM n_person AS t5
  GROUP BY t5.r_works_at
) AS t10 ON t10.r_works_at = t0.id
LEFT OUTER JOIN (
  SELECT t6.r_works_at, STRING_AGG(concat(',', CASE WHEN t6.p_name IS NULL THEN 'null' ELSE concat('"', replace(replace(t6.p_name, '\', '\\'), '"', '\"'), '"') END), '') AS agg
  FROM n_person AS t6
  WHERE t6.p_age IS NOT NULL AND t6.p_age IS NOT NULL AND t6.p_age > 35
  GROUP BY t6.r_works_at
) AS t11 ON t11.r_works_at = t0.id
ORDER BY t0.p_legalname NULLS LAST
