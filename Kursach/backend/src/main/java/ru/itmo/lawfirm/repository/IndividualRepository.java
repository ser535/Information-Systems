package ru.itmo.lawfirm.repository;

import ru.itmo.lawfirm.model.Individual;

import java.util.*;

import org.springframework.data.jpa.repository.JpaRepository;

public interface IndividualRepository extends JpaRepository<Individual, Integer> {

}
