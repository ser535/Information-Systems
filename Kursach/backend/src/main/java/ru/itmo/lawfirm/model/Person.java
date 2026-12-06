package ru.itmo.lawfirm.model;

import jakarta.persistence.*;

import java.time.*;

@Entity
@Table(name = "persons")
public class Person {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Integer id;
    public String phone;
    public String email;
    @Column(columnDefinition = "text")
    public String address;
    @Column(insertable = false, updatable = false)
    public Instant createdAt;
}
