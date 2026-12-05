package com.myservers.backend.exceptions;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * Error of an API v2 endpoint: an HTTP status, a stable machine-readable code the frontend translates,
 * and a message for logs and developers. Answered as {@code {code, message}} by {@link ApiErrorAdvice}.
 */
@Getter
public class ApiErrorException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ApiErrorException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static ApiErrorException badRequest(String code, String message) {
        return new ApiErrorException(HttpStatus.BAD_REQUEST, code, message);
    }

    public static ApiErrorException notFound(String code, String message) {
        return new ApiErrorException(HttpStatus.NOT_FOUND, code, message);
    }

    public static ApiErrorException conflict(String code, String message) {
        return new ApiErrorException(HttpStatus.CONFLICT, code, message);
    }
}
