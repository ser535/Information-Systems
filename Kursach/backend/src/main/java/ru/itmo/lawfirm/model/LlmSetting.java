package ru.itmo.lawfirm.model;

import jakarta.persistence.*;

import java.time.*;

import com.fasterxml.jackson.annotation.JsonIgnore;

@Entity
@Table(name = "llm_settings")
public class LlmSetting {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Integer id;
    public String provider;
    public String baseUrl;
    public String model;
    @JsonIgnore
    public byte[] apiTokenEncrypted;
    public Boolean isActive;
    public Integer updatedBy;
    @Column(insertable = false, updatable = false)
    public Instant updatedAt;
}
