package com.example.chat_client.service;

import com.example.chat_client.dto.LLMProviderInfo;
import com.example.chat_client.dto.LlmModelInfo;
import com.example.chat_client.entity.LlmModel;
import com.example.chat_client.entity.LlmProvider;
import com.example.chat_client.enums.LLMProviders;
import com.example.chat_client.repository.LlmModelRepository;
import com.example.chat_client.repository.LlmProviderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Read-only access to the master tables llm_provider and llm_model (never written by the application).
 * Not cached: small, read only by the AI model screen and on save / activate.
 */
@Service
@Transactional(readOnly = true)
public class LlmModelService {

    private final LlmProviderRepository providers;
    private final LlmModelRepository models;

    public LlmModelService(LlmProviderRepository providers, LlmModelRepository models) {
        this.providers = providers;
        this.models = models;
    }

    /** Enabled providers that this application has client code for, each with its enabled models. */
    public List<LLMProviderInfo> providers() {
        return providers.findByEnabledTrueOrderByDisplayOrderAsc().stream()
                .filter(LlmModelService::supported)
                .map(p -> new LLMProviderInfo(p.getId(), p.getProviderCode(), p.getProviderName(), models(p.getId())))
                .toList();
    }

    /** Enabled models, optionally of one provider. */
    public List<LlmModelInfo> models(Long providerId) {
        List<LlmModel> rows = providerId == null
                ? models.findByEnabledTrueOrderByDisplayOrderAsc()
                : models.findByProvider_IdAndEnabledTrueOrderByDisplayOrderAsc(providerId);
        return rows.stream().map(LlmModelInfo::from).toList();
    }

    public Optional<LlmProvider> provider(Long id) { return providers.findById(id); }

    public Optional<LlmModel> model(Long id) { return models.findById(id); }

    /** True if LlmRouter has an adapter for this provider code. */
    public static boolean supported(LlmProvider p) {
        return Arrays.stream(LLMProviders.values()).anyMatch(e -> e.name().equals(p.getProviderCode()));
    }
}
