package ru.itmo.lawfirm.repository;

import ru.itmo.lawfirm.model.Lead;

import java.util.*;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LeadRepository extends JpaRepository<Lead, Integer> {
    List<Lead> findByCaseIdOrderByCreatedAtAscIdAsc(Integer caseId);
}
