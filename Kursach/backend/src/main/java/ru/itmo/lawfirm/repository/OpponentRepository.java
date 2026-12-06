package ru.itmo.lawfirm.repository;

import ru.itmo.lawfirm.model.Opponent;

import java.util.*;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OpponentRepository extends JpaRepository<Opponent, Integer> {

}
