CREATE DATABASE shop;
\c shop
CREATE SCHEMA sales;
CREATE TABLE sales.orders (
  id integer PRIMARY KEY,
  ordered_at timestamptz NOT NULL,
  channel text NOT NULL,
  region text NOT NULL,
  product text NOT NULL,
  quantity integer NOT NULL,
  unit_price numeric(10,2) NOT NULL
);
INSERT INTO sales.orders
SELECT g,
       timestamptz '2026-01-01 00:00:00+00' + g * interval '37 minutes',
       (ARRAY['web','store','phone'])[1 + g % 3],
       (ARRAY['north','south','east','west'])[1 + g % 4],
       (ARRAY['widget','gadget','gizmo','doohickey','sprocket'])[1 + g % 5],
       1 + g % 7,
       round((5 + (g % 50) * 1.37)::numeric, 2)
FROM generate_series(1, 5000) AS g;
-- a dataset's history, as lite's loads land it: b1 changed in the second batch
CREATE TABLE public.fill (
  id varchar(8) NOT NULL, owner varchar(20) NOT NULL, qty bigint NOT NULL,
  lake_in_id bigint NOT NULL, lake_out_id bigint NOT NULL, lake_digest varchar(32) NOT NULL
);
INSERT INTO public.fill VALUES
  ('a1', 'alice', 10, 1, 999999999, '1'), ('b1', 'bob', 5, 1, 1, '2'),
  ('b1', 'bob', 50, 2, 999999999, '3'), ('r1', 'reader', 7, 2, 999999999, '4');
-- a data product, as lite's deploy of shop::OnPostgres makes it: the texts are that deploy's own, of the model in verify-app.mjs
-- (without the block around each that puts it in the place of an older one)
CREATE SCHEMA shop__desk;
CREATE OR REPLACE VIEW shop__desk.big (id, owner, qty, lake_digest, lake_in_id, lake_out_id) AS SELECT "t0".id AS "ID", "t0".owner AS "OWNER", "t0".qty AS "QTY", "t0".lake_digest AS "LAKE_DIGEST", "t0".lake_in_id AS "LAKE_IN_ID", "t0".lake_out_id AS "LAKE_OUT_ID"
FROM fill AS "t0"
WHERE "t0".lake_out_id = 999999999 AND "t0".qty > 20;
COMMENT ON VIEW shop__desk.big IS 'The big ones (access point shop::Desk.big, deployed by legend-lite)';
CREATE OR REPLACE VIEW shop__desk.mine (id, owner, qty, lake_digest, lake_in_id, lake_out_id) WITH (security_barrier) AS SELECT "t0".id AS "ID", "t0".owner AS "OWNER", "t0".qty AS "QTY", "t0".lake_digest AS "LAKE_DIGEST", "t0".lake_in_id AS "LAKE_IN_ID", "t0".lake_out_id AS "LAKE_OUT_ID"
FROM fill AS "t0"
WHERE "t0".lake_out_id = 999999999 AND "t0".owner = COALESCE(NULLIF(current_setting('role'), 'none'), session_user);
COMMENT ON VIEW shop__desk.mine IS 'Its reader''s own (access point shop::Desk.mine, deployed by legend-lite)';
CREATE OR REPLACE VIEW shop__desk.closed (id, owner, qty, lake_digest, lake_in_id, lake_out_id) AS SELECT "t0".id AS "ID", "t0".owner AS "OWNER", "t0".qty AS "QTY", "t0".lake_digest AS "LAKE_DIGEST", "t0".lake_in_id AS "LAKE_IN_ID", "t0".lake_out_id AS "LAKE_OUT_ID"
FROM fill AS "t0"
WHERE "t0".lake_out_id = 999999999 AND "t0".qty < 20;
COMMENT ON VIEW shop__desk.closed IS 'Not for this reader (access point shop::Desk.closed, deployed by legend-lite)';
CREATE ROLE reader LOGIN PASSWORD 'secret';
GRANT USAGE ON SCHEMA sales TO reader;
GRANT SELECT ON ALL TABLES IN SCHEMA sales TO reader;
GRANT SELECT ON public.fill TO reader;
GRANT USAGE ON SCHEMA shop__desk TO reader;
GRANT SELECT ON shop__desk.big, shop__desk.mine TO reader;
