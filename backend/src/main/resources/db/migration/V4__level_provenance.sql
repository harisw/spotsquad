alter table levels
    add column image_sha256 char(64),  -- which picture this level was imported with
    add column manifest     jsonb;     -- the bundle's manifest as imported: provenance you can query
