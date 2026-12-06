package ru.itmo.lawfirm.repository;

import ru.itmo.lawfirm.model.Agent;

import java.util.*;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AgentRepository extends JpaRepository<Agent, Integer> {

}
