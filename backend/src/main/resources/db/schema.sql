CREATE TABLE archive_subject (
  iri TEXT PRIMARY KEY,
  subject_type TEXT NOT NULL,
  display_name TEXT NOT NULL,
  created_by BIGINT NOT NULL
);

CREATE TABLE archive_private_owner (
  iri TEXT NOT NULL,
  owner_user_id BIGINT NOT NULL,
  PRIMARY KEY (iri, owner_user_id)
);
