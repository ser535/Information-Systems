package ru.itmo.lawfirm.repository;

import ru.itmo.lawfirm.model.LlmSetting;

import java.util.*;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LlmSettingRepository extends JpaRepository<LlmSetting, Integer> {
    Optional<LlmSetting> findFirstByOrderByIdDesc();
    List<LlmSetting> findByIsActiveTrue();
    Optional<LlmSetting> findFirstByIsActiveTrueOrderByIdDesc();
}
