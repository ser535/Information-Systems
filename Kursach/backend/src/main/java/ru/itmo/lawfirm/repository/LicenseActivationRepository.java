package ru.itmo.lawfirm.repository;

import ru.itmo.lawfirm.model.LicenseActivation;

import java.util.*;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LicenseActivationRepository extends JpaRepository<LicenseActivation, Long> {
    Optional<LicenseActivation> findByActivationKey(String activationKey);
}
