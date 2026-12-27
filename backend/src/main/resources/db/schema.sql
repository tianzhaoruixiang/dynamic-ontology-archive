CREATE TABLE IF NOT EXISTS archive_subject (
  iri TEXT PRIMARY KEY,
  subject_type TEXT NOT NULL,
  display_name TEXT NOT NULL,
  created_by BIGINT NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS archive_private_owner (
  iri TEXT NOT NULL,
  owner_user_id BIGINT NOT NULL,
  PRIMARY KEY (iri, owner_user_id)
);

CREATE TABLE IF NOT EXISTS archive_alignment_key (
  subject_type TEXT NOT NULL,
  key_iri TEXT NOT NULL,
  key_value TEXT NOT NULL,
  iri TEXT NOT NULL,
  PRIMARY KEY (subject_type, key_iri, key_value, iri)
);
CREATE INDEX IF NOT EXISTS idx_alignment_lookup
  ON archive_alignment_key (subject_type, key_iri, key_value);

CREATE TABLE IF NOT EXISTS archive_tag (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  owner_user_id BIGINT NOT NULL,
  auto BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE TABLE IF NOT EXISTS archive_tag_grant (
  tag_id TEXT NOT NULL,
  principal_type TEXT NOT NULL,
  principal_id TEXT NOT NULL,
  PRIMARY KEY (tag_id, principal_type, principal_id)
);

CREATE TABLE IF NOT EXISTS archive_tag_assignment (
  archive_iri TEXT NOT NULL,
  tag_id TEXT NOT NULL,
  layer TEXT NOT NULL,
  owner_user_id BIGINT NOT NULL DEFAULT 0,
  assigned_by BIGINT NOT NULL,
  PRIMARY KEY (archive_iri, tag_id, layer, owner_user_id)
);

CREATE TABLE IF NOT EXISTS archive_tag_suppression (
  archive_iri TEXT NOT NULL,
  tag_id TEXT NOT NULL,
  layer TEXT NOT NULL,
  owner_user_id BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (archive_iri, tag_id, layer, owner_user_id)
);

CREATE TABLE IF NOT EXISTS archive_extract_batch (
  id TEXT PRIMARY KEY,
  owner_user_id BIGINT NOT NULL,
  layer TEXT NOT NULL,
  status TEXT NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  payload JSONB
);

CREATE TABLE IF NOT EXISTS archive_extract_task (
  id TEXT PRIMARY KEY,
  batch_id TEXT NOT NULL,
  status TEXT NOT NULL,
  error TEXT,
  payload JSONB
);

CREATE TABLE IF NOT EXISTS archive_extract_item (
  id TEXT PRIMARY KEY,
  batch_id TEXT NOT NULL,
  status TEXT NOT NULL,
  payload JSONB
);

CREATE TABLE IF NOT EXISTS archive_extract_review (
  id TEXT PRIMARY KEY,
  batch_id TEXT NOT NULL,
  owner_user_id BIGINT NOT NULL,
  status TEXT NOT NULL,
  payload JSONB
);

CREATE TABLE IF NOT EXISTS archive_source_document (
  id TEXT PRIMARY KEY,
  batch_id TEXT,
  owner_user_id BIGINT NOT NULL,
  object_key TEXT NOT NULL,
  sha256 TEXT,
  content_type TEXT
);

CREATE TABLE IF NOT EXISTS archive_export_job (
  id TEXT PRIMARY KEY,
  owner_user_id BIGINT NOT NULL,
  status TEXT NOT NULL,
  payload JSONB
);

CREATE TABLE IF NOT EXISTS archive_tagging_run (
  id TEXT PRIMARY KEY,
  status TEXT NOT NULL,
  payload JSONB
);

CREATE TABLE IF NOT EXISTS archive_audit (
  id TEXT PRIMARY KEY,
  kind TEXT NOT NULL,
  operator_user_id BIGINT NOT NULL,
  target_user_id BIGINT,
  subject_iri TEXT,
  created_at TIMESTAMPTZ NOT NULL,
  payload JSONB
);

CREATE TABLE IF NOT EXISTS archive_schema_migration (
  id TEXT PRIMARY KEY,
  applied_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS archive_ontology_proposal (
  iri TEXT PRIMARY KEY,
  subject_type TEXT NOT NULL,
  proposed_name TEXT NOT NULL,
  label TEXT NOT NULL,
  value_type TEXT NOT NULL,
  multi_valued BOOLEAN NOT NULL,
  status TEXT NOT NULL,
  evidence TEXT,
  reject_reason TEXT,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS archive_pending_fact (
  id TEXT PRIMARY KEY,
  subject_iri TEXT NOT NULL,
  property_iri TEXT NOT NULL,
  value_json TEXT NOT NULL,
  confidence DOUBLE PRECISION NOT NULL,
  evidence TEXT,
  layer TEXT NOT NULL,
  owner_user_id BIGINT,
  source_batch_id TEXT,
  status TEXT NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS archive_communication_event (
  id TEXT PRIMARY KEY,
  subject_iri TEXT NOT NULL,
  peer_iri TEXT NOT NULL,
  channel TEXT NOT NULL,
  occurred_at TIMESTAMPTZ NOT NULL,
  direction TEXT NOT NULL,
  duration_seconds INTEGER,
  size INTEGER,
  layer TEXT NOT NULL,
  owner_user_id BIGINT,
  confidence DOUBLE PRECISION NOT NULL,
  source_batch_id TEXT
);
CREATE INDEX IF NOT EXISTS idx_communication_subject
  ON archive_communication_event (subject_iri, occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_communication_peer
  ON archive_communication_event (peer_iri, occurred_at DESC);
