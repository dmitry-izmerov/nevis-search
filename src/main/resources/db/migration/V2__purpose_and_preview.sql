-- Preserve existing documents and their original embeddings.
ALTER TABLE passages ADD COLUMN purpose_embedding vector(1024);
ALTER TABLE documents DROP CONSTRAINT documents_summary_status_check,
    ADD CONSTRAINT documents_summary_status_check
    CHECK (summary_status IN ('pending', 'ready', 'skipped', 'failed'));
