package com.myservers.backend.exceptions;

import com.myservers.backend.servers.api.CustomerDtos;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Turns an {@link ApiErrorException} into its HTTP status and a {@code {code, message}} body. */
@RestControllerAdvice
public class ApiErrorAdvice {

    @ExceptionHandler(ApiErrorException.class)
    public ResponseEntity<CustomerDtos.ApiError> handle(ApiErrorException e) {
        return ResponseEntity.status(e.getStatus()).body(new CustomerDtos.ApiError(e.getCode(), e.getMessage()));
    }

    /** A request above spring.servlet.multipart limits never reaches the controller. */
    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ResponseEntity<CustomerDtos.ApiError> tooLarge(org.springframework.web.multipart.MaxUploadSizeExceededException e) {
        return ResponseEntity.status(org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE)
                .body(new CustomerDtos.ApiError("TOO_LARGE", "The file is larger than 5 MB"));
    }
}
