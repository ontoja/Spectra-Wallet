CREATE TABLE names (
  network TEXT NOT NULL,
  nick TEXT NOT NULL,
  owner TEXT NOT NULL,
  serial INTEGER NOT NULL,
  record TEXT,
  PRIMARY KEY (network, nick)
) WITHOUT ROWID;

CREATE INDEX names_owner ON names (network, owner);
CREATE UNIQUE INDEX names_active ON names (network, owner) WHERE record IS NOT NULL;
