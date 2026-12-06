package ru.itmo.lawfirm.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;

import jakarta.persistence.EntityManager;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.itmo.lawfirm.api.ApiException;
import ru.itmo.lawfirm.api.Requests.*;
import ru.itmo.lawfirm.model.*;
import ru.itmo.lawfirm.repository.*;

@Service
public class WorkflowService {
    private final CaseRepository cases;
    private final LeadRepository leads;
    private final ClientRepository clients;
    private final OpponentRepository opponents;
    private final AgentRepository agents;
    private final ConflictCheckRepository checks;
    private final SqlFunctionRepository sql;
    private final ConflictService conflicts;
    private final RuleService rules;
    private final EntityManager em;

    public WorkflowService(CaseRepository cases, LeadRepository leads, ClientRepository clients, OpponentRepository opponents,
                           AgentRepository agents, ConflictCheckRepository checks, SqlFunctionRepository sql, ConflictService conflicts, RuleService rules, EntityManager em) {
        this.cases = cases;
        this.leads = leads;
        this.clients = clients;
        this.opponents = opponents;
        this.agents = agents;
        this.checks = checks;
        this.sql = sql;
        this.conflicts = conflicts;
        this.rules = rules;
        this.em = em;
    }

    public record CaseView(Case legalCase, List<Lead> leads, List<ConflictCheck> conflictChecks) {
    }

    public record Offer(Lead lead, SqlFunctionRepository.Profit profit, boolean priority) {
    }

    public record Comparison(int caseId, List<Offer> offers, Integer bestLeadId, Integer priorityLeadId) {
    }

    public record SigningResult(boolean signed, CaseView legalCase) {
    }

    @Transactional(readOnly = true)
    public List<Case> list() {
        return cases.findAll();
    }

    @Transactional(readOnly = true)
    public CaseView get(int id) {
        return view(requireCase(id));
    }

    @Transactional(readOnly = true)
    public List<Case> possibleCases(int clientId, int opponentId) {
        return cases.findByClientIdOrOpponentId(clientId, opponentId).stream()
                .filter(c -> !Set.of("closed", "cancelled").contains(c.status)).toList();
    }

    @Transactional
    public CaseView create(CaseInput in, int actor) {
        sql.lockWorkflow();
        if (in.clientId().equals(in.opponentId()))
            throw ApiException.bad("Client and opponent cannot be the same person");
        if (!clients.existsById(in.clientId()) || !opponents.existsById(in.opponentId()))
            throw ApiException.bad("Select existing client and opponent roles");
        var matches = possibleCases(in.clientId(), in.opponentId());
        if (!matches.isEmpty() && !in.confirmNew())
            throw new ApiException(HttpStatus.CONFLICT, "Possible duplicate case; choose an existing case or explicitly confirm", matches);
        Case c = new Case();
        c.clientId = in.clientId();
        c.opponentId = in.opponentId();
        c.description = in.description().trim();
        c.status = "new";
        c.createdBy = actor;
        cases.saveAndFlush(c);
        c.status = "checking";
        c.updatedBy = actor;
        applyCheck(c, conflicts.check(c, actor), actor);
        return viewFresh(c.id);
    }

    @Transactional
    public CaseView recheck(int caseId, int actor) {
        sql.lockWorkflow();
        expireAndTransfer();
        Case c = requireCase(caseId);
        requireNegotiation(c);
        applyCheck(c, conflicts.check(c, actor), actor);
        return viewFresh(caseId);
    }

    @Transactional
    public CaseView manualReview(int caseId, ReviewInput in, int actor) {
        sql.lockWorkflow();
        expireAndTransfer();
        Case c = requireCase(caseId);
        requireNegotiation(c);
        applyCheck(c, conflicts.manual(c, actor, in.conflict(), in.reason().trim()), actor);
        return viewFresh(caseId);
    }

    @Transactional
    public CaseView changeParties(int id, CaseInput in, int actor) {
        sql.lockWorkflow();
        expireAndTransfer();
        Case c = requireCase(id);
        requireNegotiation(c);
        if (in.clientId().equals(in.opponentId()) || !clients.existsById(in.clientId()) || !opponents.existsById(in.opponentId()))
            throw ApiException.bad("Select different existing client and opponent roles");
        var matches = possibleCases(in.clientId(), in.opponentId()).stream().filter(x -> !x.id.equals(id)).toList();
        if (!matches.isEmpty() && !in.confirmNew())
            throw new ApiException(HttpStatus.CONFLICT, "Possible duplicate case", matches);
        c.clientId = in.clientId();
        c.opponentId = in.opponentId();
        c.description = in.description().trim();
        c.updatedBy = actor;
        c.status = "checking";
        applyCheck(c, conflicts.check(c, actor), actor);
        return viewFresh(id);
    }

    @Transactional
    public CaseView addLead(int caseId, LeadInput in, int actor) {
        sql.lockWorkflow();
        expireAndTransfer();
        Case c = requireCase(caseId);
        requireNegotiation(c);
        Agent agent = agents.findById(in.agentId()).orElseThrow(() -> ApiException.bad("Agent role not found"));
        BigDecimal commission = in.commission();
        if (commission == null && in.amount() != null && agent.commissionDefault != null)
            commission = in.amount().multiply(agent.commissionDefault).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        validateFinance(in.amount(), commission);
        Lead l = new Lead();
        l.caseId = caseId;
        l.agentId = in.agentId();
        l.amount = in.amount();
        l.commission = commission;
        l.createdBy = actor;
        l.status = approved(c) ? "waiting" : "checking";
        leads.saveAndFlush(l);
        if (approved(c)) activateNext(c, false, actor);
        return viewFresh(caseId);
    }

    @Transactional
    public CaseView updateFinance(int leadId, FinanceInput in, int actor) {
        sql.lockWorkflow();
        expireAndTransfer();
        Lead l = requireLead(leadId);
        Case c = requireCase(l.caseId);
        requireNegotiation(c);
        if (!Set.of("new", "checking", "waiting", "active").contains(l.status) || l.contractSignedAt != null)
            throw ApiException.conflict("This offer cannot be edited");
        validateFinance(in.amount(), in.commission());
        l.amount = in.amount();
        l.commission = in.commission();
        l.updatedBy = actor;
        em.flush();
        if (approved(c)) activateNext(c, false, actor);
        return viewFresh(c.id);
    }

    @Transactional(readOnly = true)
    public Comparison compare(int caseId) {
        requireCase(caseId);
        List<Offer> offers = forCase(caseId).stream().map(l -> new Offer(l, complete(l) ? sql.calculateNetProfit(l.id) : null, "active".equals(l.status) && l.contractSignedAt == null)).toList();
        var sorted = offers.stream().sorted(Comparator.comparing((Offer o) -> o.profit() == null ? null : o.profit().netProfit(), Comparator.nullsLast(Comparator.reverseOrder())).thenComparing(o -> o.lead().id)).toList();
        Integer best = sorted.stream().filter(o -> o.profit() != null && eligible(o.lead())).map(o -> o.lead().id).findFirst().orElse(null);
        Integer priority = sorted.stream().filter(Offer::priority).map(o -> o.lead().id).findFirst().orElse(null);
        return new Comparison(caseId, sorted, best, priority);
    }

    @Transactional
    public CaseView selectLead(int leadId, int actor) {
        sql.lockWorkflow();
        expireAndTransfer();
        Lead l = requireLead(leadId);
        Case c = requireCase(l.caseId);
        requireNegotiation(c);
        if (!approved(c)) throw ApiException.conflict("Conflict check is not approved");
        var active = forCase(c.id).stream().filter(x -> x.status.equals("active")).findFirst();
        if (active.isPresent()) {
            if (active.get().id.equals(l.id)) return viewFresh(c.id);
            throw ApiException.conflict("Another agent holds a valid priority");
        }
        if (!l.status.equals("waiting") || !eligible(l))
            throw ApiException.conflict("Offer is not eligible for priority");
        activate(l, actor);
        return viewFresh(c.id);
    }

    @Transactional
    public SigningResult sign(int leadId, int actor) {
        sql.lockWorkflow();
        expireAndTransfer();
        Lead l = requireLead(leadId);
        Case c = requireCase(l.caseId);
        requireNegotiation(c);
        if (!approved(c) || !l.status.equals("active") || l.contractSignedAt != null || !eligible(l))
            throw ApiException.conflict("Only an eligible, conflict-cleared lead holding priority can be signed");
        // Re-run the stage-2 local check before signing; never overwrite a blocking result.
        if (sql.checkConflictOfInterest(c.id)) {
            applyCheck(c, conflicts.manual(c, actor, true, "Direct conflict before signing"), actor);
            return new SigningResult(false, viewFresh(c.id));
        }
        l.contractSignedAt = Instant.now();
        l.updatedBy = actor;
        c.status = "active";
        c.updatedBy = actor;
        for (Lead other : forCase(c.id))
            if (!other.id.equals(l.id) && Set.of("new", "checking", "waiting").contains(other.status)) {
                other.status = "cancelled";
                other.updatedBy = actor;
            }
        return new SigningResult(true, viewFresh(c.id));
    }

    @Transactional
    public CaseView close(int id, int actor) {
        sql.lockWorkflow();
        Case c = requireCase(id);
        if (!c.status.equals("active")) throw ApiException.conflict("Only an accepted case can be closed");
        c.status = "closed";
        c.updatedBy = actor;
        for (Lead l : forCase(id))
            if (l.status.equals("active") && l.contractSignedAt != null) {
                l.status = "closed";
                l.updatedBy = actor;
            }
        return viewFresh(id);
    }

    @Transactional
    public CaseView cancel(int id, int actor) {
        sql.lockWorkflow();
        Case c = requireCase(id);
        requireNegotiation(c);
        c.status = "cancelled";
        c.updatedBy = actor;
        for (Lead l : forCase(id))
            if (Set.of("new", "checking", "waiting", "active").contains(l.status)) {
                l.status = "cancelled";
                l.updatedBy = actor;
            }
        return viewFresh(id);
    }

    @Transactional
    public List<Integer> expirePriorities() {
        sql.lockWorkflow();
        return expireAndTransfer();
    }

    private List<Integer> expireAndTransfer() {
        em.flush();
        var old = leads.findAll().stream().filter(l -> l.status.equals("active") && l.contractSignedAt == null).map(l -> l.id).toList();
        sql.expireStaleLeads();
        em.clear();
        List<Integer> expired = new ArrayList<>();
        Set<Integer> affected = new LinkedHashSet<>();
        for (Lead l : leads.findAllById(old))
            if (l.status.equals("expired")) {
                expired.add(l.id);
                affected.add(l.caseId);
            }
        for (Integer caseId : affected) {
            Case c = requireCase(caseId);
            if (approved(c)) activateNext(c, true, null);
        }
        em.flush();
        return expired;
    }

    private void applyCheck(Case c, ConflictCheck check, int actor) {
        boolean ok = check.result.equals("ok");
        c.status = ok ? "waiting" : "checking";
        c.updatedBy = actor;
        for (Lead l : forCase(c.id)) {
            if (!ok && Set.of("new", "checking", "waiting", "active").contains(l.status) && l.contractSignedAt == null) {
                l.status = "checking";
                l.updatedBy = actor;
            }
            if (ok && Set.of("new", "checking").contains(l.status)) {
                l.status = "waiting";
                l.updatedBy = actor;
            }
        }
        em.flush();
        if (ok) activateNext(c, false, actor);
    }

    private void activateNext(Case c, boolean bestProfit, Integer actor) {
        if (!approved(c)) return;
        var all = forCase(c.id);
        if (all.stream().anyMatch(l -> l.status.equals("active") || l.contractSignedAt != null)) return;
        var candidates = all.stream().filter(l -> l.status.equals("waiting") && eligible(l)).toList();
        if (candidates.isEmpty()) return;
        Lead chosen = candidates.getFirst();
        if (bestProfit) {
            em.flush();
            BigDecimal best = null;
            for (Lead l : candidates) {
                BigDecimal net = sql.calculateNetProfit(l.id).netProfit();
                if (best == null || net.compareTo(best) > 0) {
                    chosen = l;
                    best = net;
                }
            }
        }
        activate(chosen, actor);
    }

    private void activate(Lead l, Integer actor) {
        l.status = "active";
        l.updatedBy = actor;
        em.flush();
        em.refresh(l);
    }

    private boolean approved(Case c) {
        return c.status.equals("waiting") && checks.findByCaseIdOrderByCheckedAtDescIdDesc(c.id).stream().findFirst().map(x -> x.result.equals("ok")).orElse(false);
    }

    private boolean complete(Lead l) {
        return l.amount != null && l.commission != null;
    }

    private boolean eligible(Lead l) {
        return Set.of("waiting", "active").contains(l.status) && l.contractSignedAt == null && complete(l)
                && l.commission.compareTo(l.amount.multiply(rules.commissionMaxPercent()).movePointLeft(2)) <= 0;
    }

    private void validateFinance(BigDecimal amount, BigDecimal commission) {
        if (amount == null && commission != null) throw ApiException.bad("Commission requires amount");
        if (amount == null || commission == null) return;
        if (amount.signum() < 0 || commission.signum() < 0 || commission.compareTo(amount) > 0 ||
                commission.compareTo(amount.multiply(rules.commissionMaxPercent()).movePointLeft(2)) > 0)
            throw ApiException.bad("Commission violates amount or configured maximum percent");
    }

    private void requireNegotiation(Case c) {
        if (!Set.of("new", "checking", "waiting").contains(c.status) || forCase(c.id).stream().anyMatch(l -> l.contractSignedAt != null))
            throw ApiException.conflict("Case is not open for new offers");
    }

    private Case requireCase(int id) {
        return cases.findById(id).orElseThrow(() -> ApiException.missing("Case not found"));
    }

    private Lead requireLead(int id) {
        return leads.findById(id).orElseThrow(() -> ApiException.missing("Lead not found"));
    }

    private List<Lead> forCase(int id) {
        return leads.findByCaseIdOrderByCreatedAtAscIdAsc(id);
    }

    private CaseView view(Case c) {
        return new CaseView(c, forCase(c.id), checks.findByCaseIdOrderByCheckedAtDescIdDesc(c.id));
    }

    private CaseView viewFresh(int id) {
        em.flush();
        em.clear();
        return view(requireCase(id));
    }
}
