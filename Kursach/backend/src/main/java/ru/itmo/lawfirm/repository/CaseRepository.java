package ru.itmo.lawfirm.repository;

import ru.itmo.lawfirm.model.Case;

import java.util.*;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CaseRepository extends JpaRepository<Case, Integer> {
    List<Case> findByStatus(String status);

    List<Case> findByStatusIn(Collection<String> statuses);

    List<Case> findByClientIdOrOpponentId(Integer clientId, Integer opponentId);
}
