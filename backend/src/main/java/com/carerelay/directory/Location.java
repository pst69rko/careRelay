package com.carerelay.directory;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

/** A-10: one seeded location "Clinic A"; doctors have a default; slots copy it at generation. */
@Entity
@Table(name = "location")
public class Location extends Auditable {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "clinic_id", nullable = false, updatable = false)
    private UUID clinicId;

    @Column(nullable = false)
    private String name;

    @Column(name = "address_line")
    private String addressLine;

    protected Location() {}

    public Location(UUID clinicId, String name, String addressLine) {
        this.clinicId = clinicId;
        this.name = name;
        this.addressLine = addressLine;
    }

    public UUID getId() { return id; }
    public UUID getClinicId() { return clinicId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getAddressLine() { return addressLine; }
    public void setAddressLine(String addressLine) { this.addressLine = addressLine; }
}
