package com.carerelay.onboarding;

import com.carerelay.common.error.ApiException;
import com.carerelay.common.error.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * State pattern: each state of a clinic request answers for itself what may happen next. A move that a state does not
 * override is refused, so a new state is safe by default and no service needs a chain of ifs.
 *
 * <pre>
 *   PENDING ──ask──> NEEDS_INFO ──resubmit──> PENDING
 *      ├── approve ──> APPROVED
 *      └── reject ───> REJECTED      (approve and reject also work from NEEDS_INFO)
 * </pre>
 */
enum RequestState {
    PENDING {
        @Override RequestState resubmit() { return PENDING; }
        @Override RequestState ask() { return NEEDS_INFO; }
        @Override RequestState approve() { return APPROVED; }
        @Override RequestState reject() { return REJECTED; }
    },
    NEEDS_INFO {
        @Override RequestState resubmit() { return PENDING; }
        @Override RequestState approve() { return APPROVED; }
        @Override RequestState reject() { return REJECTED; }
    },
    APPROVED,
    REJECTED;

    RequestState resubmit() { throw refused(); }
    RequestState ask() { throw refused(); }
    RequestState approve() { throw refused(); }
    RequestState reject() { throw refused(); }

    private ApiException refused() {
        return new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_TRANSITION,
                "This request is already " + name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ') + ".",
                null, "REFRESH", null);
    }
}
