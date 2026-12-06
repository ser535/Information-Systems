package ru.itmo.lawfirm.model;

import jakarta.persistence.*;

@Entity
@Table(name = "legal_entities")
public class LegalEntity {
    @Id
    public Integer personId;
    public String name;
    public String shortName;
    public String inn;
    public String ogrn;
}
