package ru.itmo.lawfirm.repository;

import ru.itmo.lawfirm.model.Role;

import java.util.*;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RoleRepository extends JpaRepository<Role, Integer> {
    Optional<Role> findByCode(String code);
}
