package com.carerelay.directory;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

/**
 * Doctor profile. schedule_version is owned by the availability module (written with JDBC under a row lock),
 * so it is read-only here.
 */
@Entity
@Table(name = "doctor")
public class Doctor extends Auditable {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "clinic_id", nullable = false, updatable = false)
    private UUID clinicId;

    /** Null until the administrator gives this doctor a sign-in; a hospital can run without one. */
    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "registration_number")
    private String registrationNumber;

    /** Null in a clinic that works without specialties. */
    @Column(name = "specialty_id")
    private UUID specialtyId;

    @Column(name = "default_location_id", nullable = false)
    private UUID defaultLocationId;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    @Column(name = "default_duration_minutes", nullable = false)
    private short defaultDurationMinutes = 30;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "schedule_version", nullable = false, insertable = false, updatable = false)
    private int scheduleVersion;

    protected Doctor() {}

    public Doctor(UUID clinicId, UUID userId, UUID specialtyId, UUID defaultLocationId, String displayName,
                  int defaultDurationMinutes) {
        this.clinicId = clinicId;
        this.userId = userId;
        this.specialtyId = specialtyId;
        this.defaultLocationId = defaultLocationId;
        this.displayName = displayName;
        this.defaultDurationMinutes = (short) defaultDurationMinutes;
    }

    public UUID getId() { return id; }
    public UUID getClinicId() { return clinicId; }
    public UUID getUserId() { return userId; }
    public void setUserId(UUID userId) { this.userId = userId; }
    public String getRegistrationNumber() { return registrationNumber; }
    public void setRegistrationNumber(String number) { this.registrationNumber = number; }
    public UUID getSpecialtyId() { return specialtyId; }
    public void setSpecialtyId(UUID specialtyId) { this.specialtyId = specialtyId; }
    public UUID getDefaultLocationId() { return defaultLocationId; }
    public void setDefaultLocationId(UUID id) { this.defaultLocationId = id; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public int getDefaultDurationMinutes() { return defaultDurationMinutes; }
    public void setDefaultDurationMinutes(int minutes) { this.defaultDurationMinutes = (short) minutes; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public int getScheduleVersion() { return scheduleVersion; }
}
