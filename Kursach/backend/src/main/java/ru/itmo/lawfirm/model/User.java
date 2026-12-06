package ru.itmo.lawfirm.model;

import jakarta.persistence.*;

import java.time.*;

import com.fasterxml.jackson.annotation.JsonIgnore;

@Entity(name = "AppUser")
@Table(name = "users")
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Integer id;
    public String email;
    @JsonIgnore
    public byte[] passwordHash;
    public String fullName;
    public Boolean isActive;
    @Column(insertable = false, updatable = false)
    public Instant createdAt;
}
