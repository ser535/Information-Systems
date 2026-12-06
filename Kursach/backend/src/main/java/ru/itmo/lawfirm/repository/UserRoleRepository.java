package ru.itmo.lawfirm.repository;

import ru.itmo.lawfirm.model.UserRole;

import java.util.*;

import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRoleRepository extends JpaRepository<UserRole, UserRole.Key> {
    List<UserRole> findByUserId(Integer userId);
}
