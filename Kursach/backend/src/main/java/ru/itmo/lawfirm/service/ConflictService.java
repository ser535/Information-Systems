package ru.itmo.lawfirm.service;

import java.time.*;
import java.util.*;

import org.springframework.stereotype.Service;
import jakarta.persistence.EntityManager;
import ru.itmo.lawfirm.model.*;
import ru.itmo.lawfirm.repository.*;
import ru.itmo.lawfirm.integration.AffiliationClient;

@Service
public class ConflictService {
    private final SqlFunctionRepository sql;
    private final ConflictCheckRepository checks;
    private final CaseRepository cases;
    private final LegalEntityRepository organizations;
    private final RuleService rules;
    private final AffiliationClient external;
    private final EntityManager em;

    public ConflictService(SqlFunctionRepository sql, ConflictCheckRepository checks, CaseRepository cases,
                           LegalEntityRepository organizations, RuleService rules, AffiliationClient external, EntityManager em) {
        this.sql = sql;
        this.checks = checks;
        this.cases = cases;
        this.organizations = organizations;
        this.rules = rules;
        this.external = external;
        this.em = em;
    }

    // Called in WorkflowService's transaction, after flushing pending case changes.
    public ConflictCheck check(Case c, int actor) {
        em.flush();
        if (sql.checkConflictOfInterest(c.id))
            return save(c, "blocked", "Direct conflict detected by check_conflict_of_interest", actor);
        var policy = rules.conflictPolicy();
        var cutoff = ZonedDateTime.now(ZoneOffset.UTC).minusYears(policy.archiveYears()).toInstant();
        Set<Integer> ids = new HashSet<>();
        ids.add(c.clientId);
        for (Case old : cases.findByStatusIn(List.of("active", "closed"))) {
            if (old.id.equals(c.id)) continue;
            if (old.status.equals("active") || (policy.scope().equals("current_and_archive") && old.closedAt != null && !old.closedAt.isBefore(cutoff)))
                ids.add(old.clientId);
        }
        var opponent = organizations.findById(c.opponentId).map(this::company).orElse(null);
        var clients = organizations.findAllById(ids).stream().map(this::company).toList();
        var decision = external.check(opponent, clients);
        return save(c, decision.result(), decision.reason(), actor);
    }

    public ConflictCheck manual(Case c, int actor, boolean conflict, String evidence) {
        em.flush();
        if (sql.checkConflictOfInterest(c.id))
            return save(c, "blocked", "Direct conflict detected by check_conflict_of_interest", actor);
        return save(c, conflict ? "blocked" : "ok", "Manual affiliation review: " + evidence, actor);
    }

    private AffiliationClient.Company company(LegalEntity e) {
        return new AffiliationClient.Company(e.personId, e.name, e.inn, e.ogrn);
    }

    private ConflictCheck save(Case c, String result, String reason, int actor) {
        ConflictCheck x = new ConflictCheck();
        x.caseId = c.id;
        x.result = result;
        x.reason = reason;
        x.checkedBy = actor;
        checks.saveAndFlush(x);
        em.refresh(x);
        return x;
    }
}
