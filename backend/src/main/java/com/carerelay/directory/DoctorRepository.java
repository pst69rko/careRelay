package com.carerelay.directory;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DoctorRepository extends JpaRepository<Doctor, UUID> {
    List<Doctor> findByClinicIdOrderByDisplayName(UUID clinicId);

    Optional<Doctor> findByIdAndClinicId(UUID id, UUID clinicId);
}
