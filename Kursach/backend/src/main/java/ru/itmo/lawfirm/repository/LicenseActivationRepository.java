package ru.itmo.lawfirm.repository;

import ru.itmo.lawfirm.model.LicenseActivation;

import java.util.*;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LicenseActivationRepository extends JpaRepository<LicenseActivation, Long> {
    List<LicenseActivation> findByLastSuccessfulSyncBetweenOrderByLastSuccessfulSyncDesc(java.time.Instant start,java.time.Instant end);
    Optional<LicenseActivation> findByActivationKey(String activationKey);
}
