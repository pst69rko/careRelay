package com.carerelay.directory;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SpecialtyRepository extends JpaRepository<Specialty, UUID> {
    List<Specialty> findByClinicIdOrderByName(UUID clinicId);

    Optional<Specialty> findByIdAndClinicId(UUID id, UUID clinicId);
}
