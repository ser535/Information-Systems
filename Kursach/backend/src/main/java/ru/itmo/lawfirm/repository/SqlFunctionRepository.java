package ru.itmo.lawfirm.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SqlFunctionRepository {
    private final JdbcTemplate jdbc;

    public SqlFunctionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Duplicate(Integer candidateId, String candidateName, float similarityScore, String matchReason) {
    }

    public record Profit(Integer leadId, String clientName, String opponentName, String agentName,
                         BigDecimal grossAmount, BigDecimal commission, BigDecimal netProfit, BigDecimal profitMargin) {
    }

    public List<Duplicate> findPersonDuplicates(String phone, String email, String fullName, LocalDate birthDate,
                                                String inn, String ogrn, String name) {
        return jdbc.query("SELECT * FROM find_person_duplicates(CAST(? AS varchar), CAST(? AS varchar), CAST(? AS varchar), CAST(? AS date), CAST(? AS varchar), CAST(? AS varchar), CAST(? AS varchar))",
                (rs, i) -> new Duplicate(rs.getInt("candidate_id"), rs.getString("candidate_name"),
                        rs.getFloat("similarity_score"), rs.getString("match_reason")), phone, email, fullName, birthDate, inn, ogrn, name);
    }

    public boolean checkConflictOfInterest(int caseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT check_conflict_of_interest(?)", Boolean.class, caseId));
    }

    public Profit calculateNetProfit(int leadId) {
        return jdbc.queryForObject("SELECT * FROM calculate_net_profit(?)", (rs, i) -> new Profit(
                rs.getInt("lead_id"), rs.getString("client_name"), rs.getString("opponent_name"), rs.getString("agent_name"),
                rs.getBigDecimal("gross_amount"), rs.getBigDecimal("commission"), rs.getBigDecimal("net_profit"),
                rs.getBigDecimal("profit_margin")), leadId);
    }

    public void expireStaleLeads() {
        jdbc.execute("CALL expire_stale_leads()");
    }

    // One transaction-scoped lock for case/lead transitions (including the scheduler).
    public void lockWorkflow() {
        jdbc.query("SELECT pg_advisory_xact_lock(61734001)", rs -> {
        });
    }

    public void lockPersonRegistration() {
        jdbc.query("SELECT pg_advisory_xact_lock(61734002)", rs -> {
        });
    }
}
