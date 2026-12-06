package ru.itmo.lawfirm.repository;

import ru.itmo.lawfirm.model.BusinessRule;

import java.util.*;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BusinessRuleRepository extends JpaRepository<BusinessRule, Integer> {
    Optional<BusinessRule> findFirstByRuleTypeAndIsActiveTrueOrderByIdDesc(String ruleType);
}
