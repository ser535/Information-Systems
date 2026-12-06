package ru.itmo.lawfirm.model;

import jakarta.persistence.*;

import java.time.*;

import com.fasterxml.jackson.annotation.JsonIgnore;

@Entity
@Table(name = "license_activations")
public class LicenseActivation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    @JsonIgnore
    public String activationKey;
    @JsonIgnore
    @Column(columnDefinition = "text")
    public String jwtToken;
    public Instant lastSuccessfulSync;
}
