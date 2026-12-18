-- Catalog definitions use optimistic versions so competing administration edits cannot silently overwrite.
ALTER TABLE billers
    ADD COLUMN version bigint NOT NULL DEFAULT 0;

ALTER TABLE biller_services
    ADD COLUMN version bigint NOT NULL DEFAULT 0;
