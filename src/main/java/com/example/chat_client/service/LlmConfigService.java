package com.example.chat_client.service;

import lombok.extern.slf4j.Slf4j;
import com.example.chat_client.dto.LLMSettings;
import com.example.chat_client.dto.ActiveLlmSnapshot;
import com.example.chat_client.enums.CodeTypes;
import com.example.chat_client.entity.LlmConfig;
import com.example.chat_client.entity.LlmModel;
import com.example.chat_client.event.ActiveLlmChangedEvent;
import com.example.chat_client.enums.LLMProviders;
import com.example.chat_client.repository.LlmConfigRepository;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

/**
 * CRUD + "which config is active" for llm_config.
 * Whenever the active configuration changes, an {@link ActiveLlmChangedEvent} is published;
 * after commit, ActiveLlmRedisSync reloads this node from the DB, updates the Redis copy and notifies the other nodes.
 */
@Slf4j
@Service
@Transactional(readOnly = true)
public class LlmConfigService {

    private final LlmConfigRepository repo;
    private final ApplicationEventPublisher events;
    private final CodeListService codeLists;
    private final LlmModelService models;

    public LlmConfigService(LlmConfigRepository repo, ApplicationEventPublisher events,
                            CodeListService codeLists, LlmModelService models) {
        this.repo = repo;
        this.events = events;
        this.codeLists = codeLists;
        this.models = models;
    }

    public List<LlmConfig> findAll() { return repo.findAllByOrderByIdAsc(); }

    public LlmConfig findById(Long id) {
        return repo.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "LLM configuration " + id + " not found"));
    }

    public Optional<LlmConfig> findActive() { return repo.findFirstByActiveTrue(); }

    /**
     * Active row from the DB (source of truth) with its model rules.
     * Own read transaction: also called right after another transaction committed (AFTER_COMMIT listener).
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<ActiveLlmSnapshot> loadActiveSnapshot() {
        return repo.findFirstByActiveTrue().map(this::snapshotOf);
    }

    public LlmConfig getActive() {
        return repo.findFirstByActiveTrue().orElseThrow(() ->
                new ResponseStatusException(HttpStatus.CONFLICT,
                        "No active LLM configuration. Activate one via PUT /api/llm/configs/{id}/activate"));
    }

    @Transactional
    public LlmConfig create(LLMSettings s) {
        validate(s);
        if (repo.existsByProviderAndModelNameIgnoreCase(s.provider(), s.modelName().trim()))
            throw duplicate(s);
        LlmConfig saved = repo.save(new LlmConfig(s));
        // First configuration ever? Make it active automatically.
        if (repo.findFirstByActiveTrue().isEmpty()) {
            saved.setActive(true);
            saved = repo.saveAndFlush(saved);
            publishActiveChanged(saved);
        }
        return saved;
    }

    @Transactional
    public LlmConfig update(Long id, LLMSettings s) {
        validate(s);
        LlmConfig existing = findById(id);
        if (repo.existsByProviderAndModelNameIgnoreCaseAndIdNot(s.provider(), s.modelName().trim(), id))
            throw duplicate(s);
        existing.apply(s);
        LlmConfig saved = repo.saveAndFlush(existing);
        if (saved.isActive()) publishActiveChanged(saved);   // e.g. model / max tokens of the active row edited
        return saved;
    }

    @Transactional
    public void delete(Long id) {
        LlmConfig existing = findById(id);
        if (existing.isActive())
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Cannot delete the active configuration. Activate another one first.");
        repo.delete(existing);
    }

    @Transactional
    public LlmConfig activate(Long id) {
        LlmConfig target = findById(id);
        repo.deactivateAll();
        LlmConfig reloaded = findById(target.getId());   // context was cleared by the bulk update
        reloaded.setActive(true);
        LlmConfig saved = repo.saveAndFlush(reloaded);
        publishActiveChanged(saved);
        return saved;
    }

    /** Delivered to listeners only after this transaction commits (see ActiveLlmRedisSync). */
    private void publishActiveChanged(LlmConfig active) {
        log.info("Active LLM changed in DB transaction: {}/{} (configId={}); sync runs after commit",
                active.getProvider(), active.getModelName(), active.getId());
        events.publishEvent(new ActiveLlmChangedEvent(active.getId()));
    }

    /** Configuration + its model's request rules (from llm_model). */
    private ActiveLlmSnapshot snapshotOf(LlmConfig c) {
        Optional<LlmModel> model = models.find(c.getProvider(), c.getModelName());
        if (model.isEmpty())
            log.warn("Model {}/{} of configuration {} is not in the catalogue; using provider defaults",
                    c.getProvider(), c.getModelName(), c.getId());
        return ActiveLlmSnapshot.of(c, model);
    }

    private void validate(LLMSettings s) {
        LLMProviders p = s.provider();
        // Provider from the LLM_PROVIDER code list; model from the llm_model catalogue.
        boolean providerListed = codeLists.values(CodeTypes.LLM_PROVIDER, null).stream()
                .anyMatch(i -> i.code().equals(p.name()));
        if (!providerListed)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provider " + p + " is not available");
        String modelCode = s.modelName().trim();
        LlmModel model = models.findActive(p, modelCode).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Model " + modelCode + " is not supported for provider " + p + "; choose one from the list"));

        // Per-model rules from llm_model (live data, no restart needed when they change).
        Double t = s.temperature();
        if (t != null && !model.isSupportsTemperature())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    p + " / " + modelCode + " does not support temperature; leave it empty");
        if (t != null && ((model.getMinTemperature() != null && t < model.getMinTemperature())
                || (model.getMaxTemperature() != null && t > model.getMaxTemperature())))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    modelCode + " temperature must be between " + model.getMinTemperature()
                            + " and " + model.getMaxTemperature());
        Integer maxTokens = s.maxTokens();
        if (maxTokens != null && model.getMaxTokensLimit() != null && maxTokens > model.getMaxTokensLimit())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    modelCode + " max tokens cannot exceed " + model.getMaxTokensLimit());
    }

    private ResponseStatusException duplicate(LLMSettings s) {
        return new ResponseStatusException(HttpStatus.CONFLICT,
                s.provider() + " / " + s.modelName() + " already exists");
    }
}
