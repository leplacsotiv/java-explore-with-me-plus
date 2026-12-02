package ru.practicum.gateway.exception;

import jakarta.validation.ConstraintViolationException;
import feign.FeignException;
import org.springframework.http.ResponseEntity;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final DateTimeFormatter FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @ExceptionHandler(NotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ApiError handleNotFound(NotFoundException exception) {
        return apiError(
                HttpStatus.NOT_FOUND,
                "The required object was not found.",
                exception.getMessage()
        );
    }

    @ExceptionHandler({
            BadRequestException.class,
            IllegalArgumentException.class,
            MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class,
            MethodArgumentNotValidException.class,
            HttpMessageNotReadableException.class,
            HandlerMethodValidationException.class,
            ConstraintViolationException.class
    })
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ApiError handleBadRequest(Exception exception) {
        return apiError(
                HttpStatus.BAD_REQUEST,
                "Incorrectly made request.",
                exception.getMessage()
        );
    }

    @ExceptionHandler({
            ConflictException.class,
            DataIntegrityViolationException.class
    })
    @ResponseStatus(HttpStatus.CONFLICT)
    public ApiError handleConflict(Exception exception) {
        return apiError(
                HttpStatus.CONFLICT,
                "For the requested operation the conditions are not met.",
                exception.getMessage()
        );
    }

    @ExceptionHandler(FeignException.class)
    public ResponseEntity<ApiError> handleUpstreamFailure(FeignException exception) {
        HttpStatus status = exception.status() == 404 ? HttpStatus.NOT_FOUND : HttpStatus.SERVICE_UNAVAILABLE;
        String message = exception.status() == 404 ? "The required remote object was not found."
                : "A required service is temporarily unavailable.";
        return ResponseEntity.status(status).body(apiError(status, message, message));
    }

    private ApiError apiError(HttpStatus status, String reason, String message) {
        return new ApiError(
                status.name(),
                reason,
                message,
                LocalDateTime.now().format(FORMATTER)
        );
    }
}
