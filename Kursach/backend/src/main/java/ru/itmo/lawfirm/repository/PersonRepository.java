package ru.itmo.lawfirm.repository;

import ru.itmo.lawfirm.model.Person;

import java.util.*;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PersonRepository extends JpaRepository<Person, Integer> {

}
