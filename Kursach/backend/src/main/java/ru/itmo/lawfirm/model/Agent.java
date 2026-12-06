package ru.itmo.lawfirm.model;

import jakarta.persistence.*;

import java.time.*;
import java.math.BigDecimal;

@Entity
@Table(name = "agents")
public class Agent {
    @Id
    public Integer personId;
    @Column(precision = 6, scale = 2)
    public BigDecimal commissionDefault;
    public Integer createdBy;
    @Column(insertable = false, updatable = false)
    public Instant createdAt;
}
