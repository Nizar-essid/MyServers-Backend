-- Encrypted codes did not fit: the importer accepts codes of up to 2,000 characters, but code_value was
-- VARCHAR(255), so a code longer than about 170 characters was refused by the database (or truncated,
-- and then lost, on a server without strict mode). AES-GCM values (key rotation) are also a few characters
-- longer than the legacy AES-CBC ones. 8192 holds any code the importer accepts.
ALTER TABLE code MODIFY code_value VARCHAR(8192) NULL;
