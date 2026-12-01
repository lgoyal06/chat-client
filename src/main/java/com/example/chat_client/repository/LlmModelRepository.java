package com.example.chat_client.repository;

import com.example.chat_client.entity.LlmModel;
import com.example.chat_client.enums.LLMProviders;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface LlmModelRepository extends JpaRepository<LlmModel, Long> {

    List<LlmModel> findByActiveTrueOrderByProviderAscSortOrderAscLabelAsc();

    List<LlmModel> findByProviderAndActiveTrueOrderBySortOrderAscLabelAsc(LLMProviders provider);

    Optional<LlmModel> findByProviderAndModelCode(LLMProviders provider, String modelCode);
}
