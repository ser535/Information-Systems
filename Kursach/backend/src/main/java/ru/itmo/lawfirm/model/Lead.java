package ru.itmo.lawfirm.model;

import jakarta.persistence.*;

import java.time.*;
import java.math.BigDecimal;

@Entity
@Table(name = "leads")
public class Lead {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Integer id;
    public Integer caseId;
    public Integer agentId;
    @Column(precision = 14, scale = 2)
    public BigDecimal amount;
    @Column(precision = 14, scale = 2)
    public BigDecimal commission;
    public String status;
    public Instant contractSignedAt;
    @Column(insertable = false, updatable = false)
    public Instant activatedAt;
    public Integer createdBy;
    @Column(insertable = false, updatable = false)
    public Instant createdAt;
    public Integer updatedBy;
    @Column(insertable = false, updatable = false)
    public Instant updatedAt;
}
