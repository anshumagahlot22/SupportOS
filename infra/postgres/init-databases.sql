-- One database per service (database-per-service pattern) inside one Postgres instance.
-- Runs once, when the data volume is first created.
CREATE DATABASE auth_db;
CREATE DATABASE ticket_db;
CREATE DATABASE ai_db;
CREATE DATABASE tools_db;

\connect ai_db
CREATE EXTENSION IF NOT EXISTS vector;
