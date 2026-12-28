-- Moves the XIS migration history to MEAK for an existing Kuestenkrieg database.
-- Run once against PostgreSQL BEFORE the first start of a MEAK build:
--   psql -v ON_ERROR_STOP=1 -d seabattle -f postgresql.sql
--
-- MEAK reads its history from __meak_schema_change instead of __xis_schema_change.
-- Without this step it replays every change and fails at
-- sea-battle-schema/004 (constraint uq_accounts_alias not found).
--
-- Change set and change ids did not change between XIS and MEAK; only the
-- class names moved from one.xis.seabattle to de.kuestenkrieg. The script
-- copies the rows and leaves __xis_schema_change in place, so the old XIS jar
-- still starts as a rollback. Running it twice changes nothing.
--
-- Credentials: Kuestenkrieg uses meak-local-credentials without the SQL
-- store (the admin password hash comes from the properties). There is no
-- xis_local_credentials table to move; see the end of this file.

\set ON_ERROR_STOP on

BEGIN;

-- Same table MEAK creates in DDLChangeSetRunner.ensureHistoryTable.
CREATE TABLE IF NOT EXISTS __meak_schema_change (
    change_set_id    varchar(255) NOT NULL,
    change_id        varchar(255) NOT NULL,
    change_set_class varchar(500) NOT NULL,
    change_method    varchar(255) NOT NULL,
    executed_at      timestamp    NOT NULL,
    CONSTRAINT pk___meak_schema_change_change_set_id_change_id PRIMARY KEY (change_set_id, change_id)
);

-- A failed MEAK start may already have written 001-003; those rows are kept.
INSERT INTO __meak_schema_change (change_set_id, change_id, change_set_class, change_method, executed_at)
SELECT change_set_id,
       change_id,
       replace(change_set_class, 'one.xis.seabattle.', 'de.kuestenkrieg.'),
       change_method,
       executed_at
FROM __xis_schema_change
ON CONFLICT (change_set_id, change_id) DO NOTHING;

-- Every XIS row must now be in the MEAK history, otherwise roll back.
DO $$
DECLARE
    missing integer;
BEGIN
    SELECT count(*) INTO missing
    FROM __xis_schema_change x
    WHERE NOT EXISTS (SELECT 1 FROM __meak_schema_change m
                      WHERE m.change_set_id = x.change_set_id AND m.change_id = x.change_id);
    IF missing > 0 THEN
        RAISE EXCEPTION '% XIS history rows are missing in __meak_schema_change', missing;
    END IF;
END $$;

COMMIT;

SELECT change_set_id, count(*) AS changes, max(change_id) AS last_change
FROM __meak_schema_change
GROUP BY change_set_id
ORDER BY change_set_id;

-- Only if a database ever used the SQL credential store (not Kuestenkrieg today):
-- ALTER TABLE xis_local_credentials RENAME TO meak_local_credentials;
-- and insert ('meak-local-credentials', '001-create-local-credentials',
-- 'dev.meak.auth.sql.LocalCredentialsSchema', 'createLocalCredentials', now())
-- into __meak_schema_change.
--
-- Once MEAK runs fine, the old history can go:
-- DROP TABLE __xis_schema_change;
