package ru.itmo.lawfirm.service;

import java.math.BigDecimal;
import java.util.List;

import jakarta.persistence.EntityManager;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.itmo.lawfirm.api.ApiException;
import ru.itmo.lawfirm.api.Requests.RuleInput;
import ru.itmo.lawfirm.model.BusinessRule;
import ru.itmo.lawfirm.repository.*;

@Service
public class RuleService {
    private final BusinessRuleRepository rules;
    private final SqlFunctionRepository sql;
    private final EntityManager em;

    public RuleService(BusinessRuleRepository rules, SqlFunctionRepository sql, EntityManager em) {
        this.rules = rules;
        this.sql = sql;
        this.em = em;
    }

    public record ConflictPolicy(String scope, int archiveYears) {
    }

    public ConflictPolicy conflictPolicy() {
        return rules.findFirstByRuleTypeAndIsActiveTrueOrderByIdDesc("conflict_of_interest")
                .map(r -> new ConflictPolicy(r.definition.path("scope").asText("current_and_archive"), r.definition.path("archive_years").asInt(5)))
                .orElse(new ConflictPolicy("current_and_archive", 5));
    }

    public BigDecimal commissionMaxPercent() {
        return rules.findFirstByRuleTypeAndIsActiveTrueOrderByIdDesc("commission_max_percent")
                .map(r -> r.definition.path("max_percent").decimalValue()).orElse(BigDecimal.valueOf(100));
    }

    @Transactional(readOnly = true)
    public List<BusinessRule> list() {
        return rules.findAll();
    }

    @Transactional
    public BusinessRule create(RuleInput in, int actor) {
        validate(in.ruleType(), in.definition());
        sql.lockWorkflow();
        BusinessRule r = new BusinessRule();
        r.ruleType = in.ruleType();
        r.name = in.name();
        r.definition = in.definition();
        r.isActive = in.active();
        r.createdBy = actor;
        if (in.active())
            rules.findAll().stream().filter(x -> x.ruleType.equals(in.ruleType()) && x.isActive).forEach(x -> {
                x.isActive = false;
                x.updatedBy = actor;
            });
        rules.saveAndFlush(r);
        em.refresh(r);
        return r;
    }

    @Transactional
    public BusinessRule deactivate(int id, int actor) {
        sql.lockWorkflow();
        BusinessRule r = rules.findById(id).orElseThrow(() -> ApiException.missing("Rule not found"));
        r.isActive = false;
        r.updatedBy = actor;
        em.flush();
        em.refresh(r);
        return r;
    }

    private void validate(String type, JsonNode d) {
        if (!d.isObject()) throw ApiException.bad("definition must be a JSON object");
        switch (type) {
            case "agent_priority_duration_days" -> integer(d, "days", 1, 36500);
            case "conflict_of_interest" -> {
                if (!List.of("current_only", "current_and_archive").contains(d.path("scope").asText()))
                    throw ApiException.bad("Invalid conflict scope");
                integer(d, "archive_years", 0, 100);
            }
            case "commission_max_percent" -> {
                JsonNode p = d.path("max_percent");
                if (!p.isNumber() || p.decimalValue().signum() < 0 || p.decimalValue().compareTo(BigDecimal.valueOf(100)) > 0)
                    throw ApiException.bad("max_percent must be between 0 and 100");
            }
            default -> throw ApiException.bad("Unsupported rule type");
        }
    }

    private void integer(JsonNode d, String key, int min, int max) {
        JsonNode v = d.path(key);
        if (!v.isIntegralNumber() || !v.canConvertToInt() || v.asInt() < min || v.asInt() > max)
            throw ApiException.bad(key + " must be an integer in [" + min + ", " + max + "]");
    }
}
