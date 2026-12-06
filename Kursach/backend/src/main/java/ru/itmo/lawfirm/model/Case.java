package ru.itmo.lawfirm.model;

import jakarta.persistence.*;

import java.time.*;

@Entity(name = "LegalCase")
@Table(name = "cases")
public class Case {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Integer id;
    public Integer clientId;
    public Integer opponentId;
    @Column(columnDefinition = "text")
    public String description;
    public String status;
    @Column(insertable = false, updatable = false)
    public Instant closedAt;
    public Integer createdBy;
    @Column(insertable = false, updatable = false)
    public Instant createdAt;
    public Integer updatedBy;
    @Column(insertable = false, updatable = false)
    public Instant updatedAt;
}
