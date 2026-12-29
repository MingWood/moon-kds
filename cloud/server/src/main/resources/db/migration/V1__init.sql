-- Moon Cloud schema (DESIGN.md §7.4.3). Everything lives in the "kds" schema; Flyway runs this
-- on container start with search_path = kds. Moonbase's own schemas are never touched.

-- The append-only copy of every tablet's log. "body" is the exact wire JSON (so unknown, newer
-- event types round-trip byte for byte); the other columns are extracted for queries.
CREATE TABLE events (
    event_id    text        PRIMARY KEY,
    device      text        NOT NULL,
    seq         bigint      NOT NULL CHECK (seq > 0),
    hlc         text        NOT NULL,
    wall_ms     bigint      NOT NULL,
    type        text        NOT NULL,
    order_key   text,
    number_day  text,
    body        text        NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (device, seq)
);
CREATE INDEX events_order ON events (order_key) WHERE order_key IS NOT NULL;
CREATE INDEX events_number_day ON events (number_day) WHERE number_day IS NOT NULL;
CREATE INDEX events_wall ON events (wall_ms);

-- The cloud's version vector: per device, the highest seq held with no gap below it. This is what
-- the cloud acknowledges to tablets, and the only thing that lets a tablet prune (NFR-REL-07).
CREATE TABLE device_cursors (
    device     text        PRIMARY KEY,
    seq        bigint      NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- Device registry. A row appears the first time a tablet authenticates; setting "revoked"
-- refuses it from then on (a lost or replaced tablet).
CREATE TABLE devices (
    device       text        PRIMARY KEY,
    first_seen   timestamptz NOT NULL DEFAULT now(),
    last_seen    timestamptz NOT NULL DEFAULT now(),
    last_address text,
    cert_serial  text,
    cert_expires timestamptz,
    app_version  text,
    battery_pct  integer,
    revoked      boolean     NOT NULL DEFAULT false,
    note         text
);

-- Read models, folded from "events" by the same core code the tablets run (§7.5.4). They can be
-- dropped and rebuilt at any time; "folded_at" lets the server find orders that need a refold.
CREATE TABLE orders (
    order_key       text        PRIMARY KEY,
    ticket_number   text        NOT NULL,
    display_number  integer,
    business_day    date        NOT NULL,
    customer_name   text,
    fulfillment     text        NOT NULL,
    sources         text[]      NOT NULL,
    square_order_id text,
    first_seen_ms   bigint      NOT NULL,
    first_device    text        NOT NULL,
    line_count      integer     NOT NULL,
    cleared         boolean     NOT NULL,
    cleared_at_ms   bigint,
    folded_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX orders_day ON orders (business_day);

CREATE TABLE order_items (
    order_key   text    NOT NULL REFERENCES orders (order_key) ON DELETE CASCADE,
    line_id     text    NOT NULL,
    position    integer NOT NULL,
    name        text    NOT NULL,
    qty         integer NOT NULL,
    category    text,
    modifiers   text[]  NOT NULL,
    note        text,
    fulfillment text,
    station     text    NOT NULL,
    bumped      boolean NOT NULL,
    checked     boolean NOT NULL,
    PRIMARY KEY (order_key, line_id)
);
CREATE INDEX order_items_name ON order_items (name);

-- One row per order and station it reached: when it arrived and when that station finished it.
-- Stats (FR-STA-03) are computed from here.
CREATE TABLE ticket_timings (
    order_key   text   NOT NULL REFERENCES orders (order_key) ON DELETE CASCADE,
    station     text   NOT NULL,
    received_ms bigint NOT NULL,
    done_ms     bigint,
    PRIMARY KEY (order_key, station)
);

-- Every routing/formatting change, with when and from which device (FR-ADM-03).
CREATE TABLE config_versions (
    event_id text   PRIMARY KEY REFERENCES events (event_id),
    version  bigint NOT NULL,
    device   text   NOT NULL,
    wall_ms  bigint NOT NULL,
    hlc      text   NOT NULL,
    config   jsonb  NOT NULL
);

-- Square's own copy of each order (webhook, fetch, outage back-fill: WS-5). Created now so the
-- schema is complete; nothing writes it until the Square API path lands.
CREATE TABLE square_orders (
    square_order_id text        NOT NULL,
    version         integer     NOT NULL,
    order_key       text,
    location_id     text,
    state           text,
    created_at      timestamptz,
    fetched_at      timestamptz NOT NULL DEFAULT now(),
    only_in_square  boolean     NOT NULL DEFAULT false,
    body            jsonb       NOT NULL,
    PRIMARY KEY (square_order_id, version)
);

-- Read-only views for Moonbase (§7.4.4). Moonbase reads these through a read-only role and never
-- writes to the schema. The role is created by hand (see cloud/README.md); if it exists, grant it.
CREATE VIEW v_orders AS
    SELECT order_key, ticket_number, display_number, business_day, customer_name, fulfillment, sources,
           square_order_id, to_timestamp(first_seen_ms / 1000.0) AS received_at, first_device, line_count,
           cleared, to_timestamp(cleared_at_ms / 1000.0) AS cleared_at
    FROM orders;

CREATE VIEW v_order_items AS
    SELECT order_key, line_id, position, name, qty, category, modifiers, note, fulfillment, station, bumped, checked
    FROM order_items;

CREATE VIEW v_ticket_timings AS
    SELECT t.order_key, o.business_day, t.station, to_timestamp(t.received_ms / 1000.0) AS received_at,
           to_timestamp(t.done_ms / 1000.0) AS done_at,
           CASE WHEN t.done_ms IS NULL THEN NULL ELSE (t.done_ms - t.received_ms) / 1000.0 END AS seconds
    FROM ticket_timings t JOIN orders o USING (order_key);

CREATE VIEW v_devices AS
    SELECT d.device, d.first_seen, d.last_seen, d.app_version, d.battery_pct, d.revoked, d.cert_expires,
           c.seq AS uploaded_seq, c.updated_at AS uploaded_at
    FROM devices d LEFT JOIN device_cursors c USING (device);

DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'kds_reader') THEN
        GRANT USAGE ON SCHEMA kds TO kds_reader;
        GRANT SELECT ON v_orders, v_order_items, v_ticket_timings, v_devices TO kds_reader;
    END IF;
END $$;
