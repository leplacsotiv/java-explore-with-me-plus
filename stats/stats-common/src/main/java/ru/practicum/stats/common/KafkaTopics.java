package ru.practicum.stats.common;

public final class KafkaTopics {
    public static final String USER_ACTIONS = "stats.user-actions.v1";
    public static final String EVENT_SIMILARITY = "stats.events-similarity.v1";
    public static final String SOURCE_OFFSET_HEADER = "source-offset";

    private KafkaTopics() {
    }
}
