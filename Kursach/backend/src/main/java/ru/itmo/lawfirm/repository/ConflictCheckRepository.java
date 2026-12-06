package ru.itmo.lawfirm.repository;

import ru.itmo.lawfirm.model.ConflictCheck;

import java.util.*;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ConflictCheckRepository extends JpaRepository<ConflictCheck, Integer> {
    List<ConflictCheck> findByCaseIdOrderByCheckedAtDescIdDesc(Integer caseId);
}
