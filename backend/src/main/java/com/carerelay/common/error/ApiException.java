package com.carerelay.common.error;

import java.util.List;
import org.springframework.http.HttpStatus;

public class ApiException extends RuntimeException {
    private final HttpStatus status;
    private final ErrorCode code;
    private final List<ApiError.FieldError> fieldErrors;
    private final String action;
    private final Object details;

    public ApiException(HttpStatus status, ErrorCode code, String message) {
        this(status, code, message, null, null, null);
    }

    public ApiException(HttpStatus status, ErrorCode code, String message, List<ApiError.FieldError> fieldErrors,
                        String action, Object details) {
        super(message);
        this.status = status;
        this.code = code;
        this.fieldErrors = fieldErrors;
        this.action = action;
        this.details = details;
    }

    /** Missing, foreign-clinic or other-patient records all look the same: never reveal they exist. */
    public static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Not found.");
    }

    public static ApiException forbidden() {
        return new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN, "You do not have access to this action.");
    }

    public static ApiException invalid(List<ApiError.FieldError> errors) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, ErrorCode.VALIDATION_FAILED,
                "Some fields are not valid.", errors, null, null);
    }

    public static ApiException invalid(String field, String message) {
        return invalid(List.of(new ApiError.FieldError(field, message)));
    }

    public HttpStatus status() { return status; }
    public ErrorCode code() { return code; }
    public List<ApiError.FieldError> fieldErrors() { return fieldErrors; }
    public String action() { return action; }
    public Object details() { return details; }
}
