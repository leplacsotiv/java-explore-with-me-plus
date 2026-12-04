package ru.practicum.stats.client;

/** Transport-independent action sink. A false result means publication was not confirmed. */
public interface CollectorClient {
    boolean collect(long userId, long eventId, ActionType action);
}
