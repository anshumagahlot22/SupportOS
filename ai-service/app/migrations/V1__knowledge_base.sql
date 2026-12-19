-- Knowledge base for RAG. {dim} is replaced with EMBEDDING_DIM when the migration runs.
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE kb_documents (
    id           UUID PRIMARY KEY,
    title        VARCHAR(300) NOT NULL,
    source       VARCHAR(500) NOT NULL,
    content_hash CHAR(64)     NOT NULL,
    version      INT          NOT NULL DEFAULT 1,
    chunk_count  INT          NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ  NOT NULL,
    updated_at   TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uq_kb_documents_source UNIQUE (source)
);

CREATE TABLE kb_chunks (
    id          UUID PRIMARY KEY,
    document_id UUID         NOT NULL REFERENCES kb_documents (id) ON DELETE CASCADE,
    chunk_index INT          NOT NULL,
    heading     VARCHAR(300),
    content     TEXT         NOT NULL,
    embedding   vector({dim}) NOT NULL,
    tsv         tsvector GENERATED ALWAYS AS (
                    setweight(to_tsvector('english', coalesce(heading, '')), 'A') ||
                    setweight(to_tsvector('english', content), 'B')) STORED,
    CONSTRAINT uq_kb_chunks_doc_index UNIQUE (document_id, chunk_index)
);

-- HNSW: approximate nearest neighbour index for cosine distance
CREATE INDEX idx_kb_chunks_embedding ON kb_chunks USING hnsw (embedding vector_cosine_ops);
-- GIN: full-text (keyword) search
CREATE INDEX idx_kb_chunks_tsv ON kb_chunks USING gin (tsv);
