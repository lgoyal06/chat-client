package com.example.chat_client.service;

import com.example.chat_client.dto.LlmModelInfo;
import com.example.chat_client.entity.LlmModel;
import com.example.chat_client.enums.LLMProviders;
import com.example.chat_client.repository.LlmModelRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * Model catalogue. Deliberately NOT cached: it is small, read rarely (settings screen, validation, activation),
 * and reading it live means DB changes take effect immediately on every node without a restart.
 */
@Service
@Transactional(readOnly = true)
public class LlmModelService {

    private final LlmModelRepository repo;

    public LlmModelService(LlmModelRepository repo) { this.repo = repo; }

    public List<LlmModelInfo> activeModels(LLMProviders provider) {
        List<LlmModel> rows = provider == null
                ? repo.findByActiveTrueOrderByProviderAscSortOrderAscLabelAsc()
                : repo.findByProviderAndActiveTrueOrderBySortOrderAscLabelAsc(provider);
        return rows.stream().map(LlmModelInfo::from).toList();
    }

    /** The model row (active or not), e.g. to bind request parameters for an existing configuration. */
    public Optional<LlmModel> find(LLMProviders provider, String modelCode) {
        return repo.findByProviderAndModelCode(provider, modelCode);
    }

    public Optional<LlmModel> findActive(LLMProviders provider, String modelCode) {
        return find(provider, modelCode).filter(LlmModel::isActive);
    }
}
