
package com.example.Credit.management.SecConfig;

import com.example.Credit.management.services.AuthService;

import jakarta.validation.ConstraintViolationException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log =
            LoggerFactory.getLogger(GlobalExceptionHandler.class);

    // =========================================================
    // STANDARD API ERROR RESPONSE
    // =========================================================

    public record ApiErrorResponse(
            LocalDateTime timestamp,
            int status,
            String error,
            String message,
            Map<String, String> fieldErrors
    ) {}

    private ResponseEntity<ApiErrorResponse> buildResponse(
            HttpStatus status,
            String message,
            Map<String, String> fieldErrors
    ) {

        ApiErrorResponse response = new ApiErrorResponse(
                LocalDateTime.now(),
                status.value(),
                status.getReasonPhrase(),
                message,
                fieldErrors == null ? Map.of() : fieldErrors
        );

        return ResponseEntity.status(status).body(response);
    }

    // =========================================================
    // INVALID LOGIN CREDENTIALS
    // HTTP 401 - UNAUTHORIZED
    //
    // Handles incorrect email/password combinations.
    // Does not reveal whether an email exists.
    // =========================================================

    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<ApiErrorResponse> handleBadCredentials(
            BadCredentialsException ex
    ) {

        log.warn("Login attempt rejected due to invalid credentials.");

        return buildResponse(
                HttpStatus.UNAUTHORIZED,
                "We can't recognise your login credentials. Please check your email and password, then try again. If you continue experiencing difficulties, please contact the administrator for technical support.",
                Map.of()
        );
    }

    // =========================================================
    // ACCOUNT NOT APPROVED
    // =========================================================

    @ExceptionHandler(AuthService.AccountNotApprovedException.class)
    public ResponseEntity<ApiErrorResponse> handleAccountNotApproved(
            AuthService.AccountNotApprovedException ex
    ) {

        return buildResponse(
                HttpStatus.UNAUTHORIZED,
                ex.getMessage(),
                Map.of()
        );
    }

    // =========================================================
    // DTO VALIDATION ERRORS (@Valid)
    // =========================================================

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidationErrors(
            MethodArgumentNotValidException ex
    ) {

        Map<String, String> fieldErrors = new LinkedHashMap<>();

        for (FieldError error :
                ex.getBindingResult().getFieldErrors()) {

            fieldErrors.putIfAbsent(
                    error.getField(),
                    error.getDefaultMessage() != null
                            ? error.getDefaultMessage()
                            : "Invalid value."
            );
        }

        return buildResponse(
                HttpStatus.BAD_REQUEST,
                "Please correct the highlighted fields and try again.",
                fieldErrors
        );
    }

    // =========================================================
    // PARAMETER VALIDATION ERRORS
    // =========================================================

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleConstraintViolation(
            ConstraintViolationException ex
    ) {

        Map<String, String> fieldErrors = new LinkedHashMap<>();

        ex.getConstraintViolations().forEach(violation ->
                fieldErrors.put(
                        violation.getPropertyPath().toString(),
                        violation.getMessage()
                )
        );

        return buildResponse(
                HttpStatus.BAD_REQUEST,
                "One or more request parameters are invalid.",
                fieldErrors
        );
    }

    // =========================================================
    // INVALID JSON / ENUM / REQUEST BODY
    // =========================================================

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidRequestBody(
            HttpMessageNotReadableException ex
    ) {

        log.warn("Invalid request body: {}", ex.getMessage());

        return buildResponse(
                HttpStatus.BAD_REQUEST,
                "The submitted information is invalid or incorrectly formatted. Please review your entries.",
                Map.of()
        );
    }

    // =========================================================
    // FILE UPLOAD SIZE EXCEEDED
    // =========================================================

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiErrorResponse> handleFileSizeExceeded(
            MaxUploadSizeExceededException ex
    ) {

        return buildResponse(
                HttpStatus.PAYLOAD_TOO_LARGE,
                "The uploaded file exceeds the maximum permitted size.",
                Map.of(
                        "image",
                        "Please select a smaller photograph."
                )
        );
    }

    // =========================================================
    // DATABASE CONSTRAINT VIOLATIONS
    // =========================================================

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleDataIntegrityViolation(
            DataIntegrityViolationException ex
    ) {

        log.warn("Database constraint violation", ex);

        return buildResponse(
                HttpStatus.CONFLICT,
                "The request could not be completed because some information conflicts with an existing record.",
                Map.of()
        );
    }

    // =========================================================
    // INTENTIONAL HTTP STATUS EXCEPTIONS
    // =========================================================

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiErrorResponse> handleResponseStatusException(
            ResponseStatusException ex
    ) {

        HttpStatus status = HttpStatus.resolve(
                ex.getStatusCode().value()
        );

        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }

        String message = ex.getReason() != null
                ? ex.getReason()
                : "The request could not be completed.";

        return buildResponse(
                status,
                message,
                Map.of()
        );
    }

    // =========================================================
    // OTHER RUNTIME EXCEPTIONS
    //
    // Unexpected runtime failures must not become HTTP 400.
    // =========================================================

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<ApiErrorResponse> handleRuntimeException(
            RuntimeException ex
    ) {

        log.error("Unexpected runtime exception", ex);

        return buildResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "An unexpected server error occurred. Please try again later.",
                Map.of()
        );
    }

    // =========================================================
    // ALL OTHER UNEXPECTED EXCEPTIONS
    // =========================================================

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleOtherExceptions(
            Exception ex
    ) {

        log.error("Unexpected application exception", ex);

        return buildResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "An unexpected server error occurred. Please try again later.",
                Map.of()
        );
    }
}
