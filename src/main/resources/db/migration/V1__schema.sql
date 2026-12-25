CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE clients (
    id text PRIMARY KEY,
    first_name text NOT NULL,
    last_name text NOT NULL,
    email text NOT NULL,
    description text,
    social_links text[] NOT NULL
);

CREATE TABLE documents (
    id text PRIMARY KEY,
    client_id text NOT NULL REFERENCES clients,
    title text NOT NULL,
    content text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    summary_status text NOT NULL DEFAULT 'pending' CHECK (summary_status IN ('pending','ready','failed')),
    summary text,
    attempts integer NOT NULL DEFAULT 0,
    next_attempt timestamptz NOT NULL DEFAULT now(),
    CHECK ((summary_status = 'ready') = (summary IS NOT NULL))
);
CREATE INDEX pending_summaries ON documents(next_attempt) WHERE summary_status = 'pending';

CREATE TABLE passages (
    document_id text NOT NULL REFERENCES documents,
    seq integer NOT NULL,
    source_text text NOT NULL,
    embedding vector(1024) NOT NULL,
    is_record boolean NOT NULL,
    hint text NOT NULL,
    PRIMARY KEY (document_id, seq)
);
