package ru.practicum.gateway.exception;

public class RemoteDependencyException extends RuntimeException {
    public RemoteDependencyException(String message, Throwable cause) {
        super(message, cause);
    }
}
