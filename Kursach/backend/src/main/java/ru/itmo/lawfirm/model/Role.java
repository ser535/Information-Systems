package ru.itmo.lawfirm.model;

import jakarta.persistence.*;

@Entity
@Table(name = "roles")
public class Role {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Integer id;
    public String code;
    public String name;
    @Column(columnDefinition = "text")
    public String description;
}
