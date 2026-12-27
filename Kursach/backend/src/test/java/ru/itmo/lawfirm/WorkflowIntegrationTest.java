package ru.itmo.lawfirm;

import com.fasterxml.jackson.databind.*;

import java.util.UUID;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@org.springframework.test.context.ActiveProfiles("legacy")
@SpringBootTest(properties = {"lawfirm.expire-delay-ms=3600000", "lawfirm.affiliation-url=", "lawfirm.license-required=false"})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "RUN_DB_TESTS", matches = "true")
class WorkflowIntegrationTest {
    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate db;
    private static final String MANAGER = "manager1@lawfirm.ru", ADMIN = "admin@lawfirm.ru";

    private JsonNode request(MockHttpServletRequestBuilder req, String user, int expected) throws Exception {
        var result = mvc.perform(req.with(httpBasic(user, user.equals(ADMIN) ? "admin123" : "manager123")))
                .andExpect(status().is(expected)).andReturn();
        String body = result.getResponse().getContentAsString();
        return body.isBlank() ? com.fasterxml.jackson.databind.node.NullNode.getInstance() : json.readTree(body);
    }

    private MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder req, Object payload) throws Exception {
        return req.contentType("application/json").content(json.writeValueAsString(payload));
    }

    private int person(String role) throws Exception {
        String unique = UUID.randomUUID().toString();
        JsonNode p = request(body(post("/api/persons"), Map.of("fullName", "Integration " + unique, "email", unique + "@example.org", "confirmNew", true)), MANAGER, 200);
        int id = p.path("person").path("id").asInt();
        assertTrue(id > 0);
        request(body(post("/api/persons/{id}/roles", id), Map.of("role", role)), MANAGER, 200);
        return id;
    }

    @Test
    void allBusinessProcessesOnPostgres() throws Exception {
        mvc.perform(get("/api/persons")).andExpect(status().isUnauthorized());
        request(get("/api/admin/rules"), MANAGER, 403);
        var duplicate = Map.of("fullName", "Smirnov Aleksey Petrovich", "email", "smirnov@mail.ru");
        assertFalse(request(body(post("/api/persons/duplicates"), duplicate), MANAGER, 200).isEmpty());
        int before = db.queryForObject("SELECT count(*) FROM persons", Integer.class);
        request(body(post("/api/persons"), duplicate), MANAGER, 409);
        assertEquals(before, db.queryForObject("SELECT count(*) FROM persons", Integer.class));
        int directCase = db.queryForObject("SELECT id FROM cases WHERE description='Debt collection on credit'", Integer.class);
        JsonNode blocked = request(post("/api/cases/{id}/conflict-check", directCase), MANAGER, 200);
        assertEquals("checking", blocked.path("legalCase").path("status").asText());
        assertEquals("blocked", blocked.path("conflictChecks").get(0).path("result").asText());
        int client = person("CLIENT"), opponent = person("OPPONENT"), agent1 = person("AGENT"), agent2 = person("AGENT");
        var newCase = Map.of("clientId", client, "opponentId", opponent, "description", "Integration test");
        var created = request(body(post("/api/cases"), newCase), MANAGER, 200);
        int caseId = created.path("legalCase").path("id").asInt();
        assertEquals("waiting", created.path("legalCase").path("status").asText());
        request(body(post("/api/cases"), newCase), MANAGER, 409);
        request(body(post("/api/cases/{id}/leads", caseId), Map.of("agentId", agent1, "amount", 30000, "commission", 29000)), MANAGER, 400);
        var first = request(body(post("/api/cases/{id}/leads", caseId), Map.of("agentId", agent1, "amount", 30000, "commission", 3000)), MANAGER, 200);
        int lead1 = first.path("leads").get(0).path("id").asInt();
        assertEquals("active", first.path("leads").get(0).path("status").asText());
        assertTrue(first.path("leads").get(0).hasNonNull("activatedAt"));
        var second = request(body(post("/api/cases/{id}/leads", caseId), Map.of("agentId", agent2, "amount", 40000, "commission", 5000)), MANAGER, 200);
        int lead2 = second.path("leads").get(1).path("id").asInt();
        assertEquals("waiting", second.path("leads").get(1).path("status").asText());
        var comparison = request(get("/api/cases/{id}/offers", caseId), MANAGER, 200);
        assertEquals(lead2, comparison.path("bestLeadId").asInt());
        assertEquals(lead1, comparison.path("priorityLeadId").asInt());
        assertEquals(35000, comparison.path("offers").get(0).path("profit").path("netProfit").asInt());
        request(post("/api/leads/{id}/sign", lead2), MANAGER, 409);
        // Test fixture only: move the actual activation timestamp into the past.
        db.update("UPDATE leads SET activated_at=now()-INTERVAL '101 years' WHERE id=?", lead1);
        request(post("/api/admin/expire-priorities"), ADMIN, 200);
        assertEquals("expired", db.queryForObject("SELECT status FROM leads WHERE id=?", String.class, lead1));
        assertEquals(agent1, db.queryForObject("SELECT agent_id FROM leads WHERE id=?", Integer.class, lead1));
        assertEquals("active", db.queryForObject("SELECT status FROM leads WHERE id=?", String.class, lead2));
        var signed = request(post("/api/leads/{id}/sign", lead2), MANAGER, 200);
        assertTrue(signed.path("signed").asBoolean());
        assertEquals("active", signed.path("legalCase").path("legalCase").path("status").asText());
        var closed = request(post("/api/cases/{id}/close", caseId), MANAGER, 200);
        assertEquals("closed", closed.path("legalCase").path("status").asText());
        assertTrue(closed.path("legalCase").hasNonNull("closedAt"));
        request(delete("/api/persons/{id}/roles/client", client), MANAGER, 409);
    }
}
