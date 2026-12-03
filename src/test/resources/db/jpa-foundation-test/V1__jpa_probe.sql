CREATE TABLE foundation_jpa_probe (
    id INTEGER PRIMARY KEY,
    marker VARCHAR(64) NOT NULL
);

INSERT INTO foundation_jpa_probe (id, marker)
VALUES (1, 'migrated');
