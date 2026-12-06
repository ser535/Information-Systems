package ru.itmo.lawfirm.model;

import jakarta.persistence.*;

import java.time.*;

@Entity
@Table(name = "opponents")
public class Opponent {
    @Id
    public Integer personId;
    public Integer createdBy;
    @Column(insertable = false, updatable = false)
    public Instant createdAt;
}
