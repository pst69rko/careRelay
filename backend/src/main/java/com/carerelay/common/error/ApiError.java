package com.carerelay.common.error;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** Error body (spec section 15.2). {@code details} carries structured extras such as schedule conflicts. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(String code, String message, String traceId, List<FieldError> fieldErrors, String action,
                       Object details) {
    public record FieldError(String field, String message) {}
}
