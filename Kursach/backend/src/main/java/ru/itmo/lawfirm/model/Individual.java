package ru.itmo.lawfirm.model;

import jakarta.persistence.*;

import java.time.*;

@Entity
@Table(name = "individuals")
public class Individual {
    @Id
    public Integer personId;
    public String fullName;
    public LocalDate birthDate;
}
