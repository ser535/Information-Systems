package ru.itmo.lawfirm.model;

import jakarta.persistence.*;

import java.time.*;

import com.fasterxml.jackson.databind.JsonNode;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "business_rules")
public class BusinessRule {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Integer id;
    public String ruleType;
    public String name;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    public JsonNode definition;
    public Boolean isActive;
    public Integer createdBy;
    @Column(insertable = false, updatable = false)
    public Instant createdAt;
    public Integer updatedBy;
    @Column(insertable = false, updatable = false)
    public Instant updatedAt;
}
