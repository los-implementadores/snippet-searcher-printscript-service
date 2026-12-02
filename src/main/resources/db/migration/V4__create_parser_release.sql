-- Every engine version this service ran with, per language (feature/parserrelease, issue #12). The
-- replica that inserts a version publishes parser-released in the same transaction; the primary key
-- makes the others' INSERT do nothing, so the event goes out once even if several start together.
CREATE TABLE parser_release (
    language    VARCHAR(50)              NOT NULL,
    version     VARCHAR(100)             NOT NULL,
    released_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (language, version)
);
