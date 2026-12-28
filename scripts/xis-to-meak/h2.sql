-- Moves the XIS migration history to MEAK for an existing Kuestenkrieg H2 database.
-- Stop the server first; H2 file databases allow only one process. Then run
-- once BEFORE the first start of a MEAK build, with the H2 classes of the jar:
--   java -cp seabattle.jar org.h2.tools.RunScript \
--        -url jdbc:h2:file:./data/sea-battle -user "" -password "" -script h2.sql
--
-- See postgresql.sql for the background. Running it twice changes nothing,
-- and __xis_schema_change stays in place for a rollback to the XIS jar.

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
SELECT x.change_set_id,
       x.change_id,
       replace(x.change_set_class, 'one.xis.seabattle.', 'de.kuestenkrieg.'),
       x.change_method,
       x.executed_at
FROM __xis_schema_change x
WHERE NOT EXISTS (SELECT 1 FROM __meak_schema_change m
                  WHERE m.change_set_id = x.change_set_id AND m.change_id = x.change_id);

-- Must print 0 missing rows.
SELECT count(*) AS missing_in_meak_history
FROM __xis_schema_change x
WHERE NOT EXISTS (SELECT 1 FROM __meak_schema_change m
                  WHERE m.change_set_id = x.change_set_id AND m.change_id = x.change_id);

-- Once MEAK runs fine, the old history can go:
-- DROP TABLE __xis_schema_change;
