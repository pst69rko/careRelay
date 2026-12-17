package com.carerelay.waitlist.engine;

/** Why a wait entry is not eligible for a vacancy (spec 8.3, the eleven checks, in order). */
public enum Exclusion {
    ENTRY_INACTIVE, OPTED_OUT, DOCTOR_MISMATCH, DURATION_MISMATCH, OUTSIDE_DATE_RANGE, OUTSIDE_WINDOWS, NOT_EARLIER,
    VISIT_CONFLICT, LIVE_RESERVATION, ALREADY_OFFERED, DAILY_LIMIT;

    /** Checks 8 to 11 depend on live state and are re-read under lock before an offer is created. */
    public boolean isLive() {
        return ordinal() >= VISIT_CONFLICT.ordinal();
    }
}
