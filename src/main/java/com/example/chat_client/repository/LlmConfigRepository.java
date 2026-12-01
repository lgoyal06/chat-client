package com.example.chat_client.repository;

import com.example.chat_client.entity.LlmConfig;
import com.example.chat_client.enums.LLMProviders;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface LlmConfigRepository extends JpaRepository<LlmConfig, Long> {

    List<LlmConfig> findAllByOrderByIdAsc();

    Optional<LlmConfig> findFirstByActiveTrue();

    boolean existsByProviderAndModelNameIgnoreCase(LLMProviders provider, String modelName);

    boolean existsByProviderAndModelNameIgnoreCaseAndIdNot(LLMProviders provider, String modelName, Long id);


    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update LlmConfig c set c.active = false where c.active = true")
    int deactivateAll();
}
