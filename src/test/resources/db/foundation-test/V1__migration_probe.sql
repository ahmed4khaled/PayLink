CREATE TABLE foundation_migration_probe (
    id INTEGER PRIMARY KEY,
    marker TEXT NOT NULL
);

INSERT INTO foundation_migration_probe (id, marker)
VALUES (1, 'applied');
