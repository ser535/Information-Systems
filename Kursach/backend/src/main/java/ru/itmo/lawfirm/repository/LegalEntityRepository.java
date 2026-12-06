package ru.itmo.lawfirm.repository;

import ru.itmo.lawfirm.model.LegalEntity;

import java.util.*;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LegalEntityRepository extends JpaRepository<LegalEntity, Integer> {

}
