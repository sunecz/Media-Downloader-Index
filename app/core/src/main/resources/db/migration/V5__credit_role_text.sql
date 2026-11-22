-- Credit roles are free text: the shared 'actor' and 'director', or a source's own (e.g. 'kamera')
ALTER TABLE program_credit ALTER COLUMN role TYPE text USING role::text;

DROP TYPE credit_role;
