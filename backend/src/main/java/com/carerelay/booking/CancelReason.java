package com.carerelay.booking;

import java.util.Optional;

/**
 * Why a visit is cancelled, with everything that follows from it in one place: the state the visit ends in, whether the
 * freed time may be given to somebody else, and whether the patient is told. A new reason is one more line here.
 */
public enum CancelReason {
    PATIENT_UNWELL(VisitState.CANCELLED_PATIENT, true, true),
    PATIENT_CONFLICT(VisitState.CANCELLED_PATIENT, true, true),
    PATIENT_OTHER(VisitState.CANCELLED_PATIENT, true, true),
    /** Nobody can be seen in this time, so it is closed rather than offered. */
    DOCTOR_UNAVAILABLE(VisitState.CANCELLED_PROVIDER, false, true),
    CLINIC_OTHER(VisitState.CANCELLED_PROVIDER, true, true),
    /** The patient knows they stayed away; no message. */
    DID_NOT_COME(VisitState.NO_SHOW, true, false);

    final VisitState result;
    final boolean refill;
    final boolean tellPatient;

    CancelReason(VisitState result, boolean refill, boolean tellPatient) {
        this.result = result;
        this.refill = refill;
        this.tellPatient = tellPatient;
    }

    /** Reasons a patient may give for their own visit; the rest are the clinic's. */
    boolean patientMayUse() {
        return result == VisitState.CANCELLED_PATIENT;
    }

    static Optional<CancelReason> of(String code) {
        for (CancelReason r : values()) if (r.name().equals(code)) return Optional.of(r);
        return Optional.empty();
    }
}
