CREATE TABLE IF NOT EXISTS user_interactions (
    user_id BIGINT NOT NULL CHECK (user_id > 0),
    event_id BIGINT NOT NULL CHECK (event_id > 0),
    weight DOUBLE PRECISION NOT NULL CHECK (weight > 0 AND weight <= 1),
    last_interaction TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (user_id, event_id)
);
CREATE INDEX IF NOT EXISTS ix_interactions_recent ON user_interactions (user_id, last_interaction DESC, event_id);
CREATE INDEX IF NOT EXISTS ix_interactions_event ON user_interactions (event_id);

CREATE TABLE IF NOT EXISTS event_similarities (
    event_a BIGINT NOT NULL CHECK (event_a > 0),
    event_b BIGINT NOT NULL,
    score DOUBLE PRECISION NOT NULL CHECK (score >= 0 AND score <= 1),
    source_offset BIGINT NOT NULL CHECK (source_offset >= 0),
    action_timestamp TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (event_a, event_b),
    CHECK (event_a < event_b)
);
CREATE INDEX IF NOT EXISTS ix_similarities_event_b ON event_similarities (event_b);
