package ru.itmo.lawfirm.model;

import jakarta.persistence.*;

import java.time.*;

@Entity
@Table(name = "conflict_checks")
public class ConflictCheck {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Integer id;
    public Integer caseId;
    public String result;
    @Column(columnDefinition = "text")
    public String reason;
    public Integer checkedBy;
    @Column(insertable = false, updatable = false)
    public Instant checkedAt;
}
