package ru.itmo.lawfirm.repository;

import ru.itmo.lawfirm.model.Client;

import java.util.*;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ClientRepository extends JpaRepository<Client, Integer> {

}
