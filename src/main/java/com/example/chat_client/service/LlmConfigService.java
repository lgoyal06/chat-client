package com.example.chat_client.service;

import com.example.chat_client.dto.ActiveLlmSnapshot;
import com.example.chat_client.dto.LLMSettings;
import com.example.chat_client.entity.LlmConfig;
import com.example.chat_client.entity.LlmModel;
import com.example.chat_client.entity.LlmProvider;
import com.example.chat_client.event.ActiveLlmChangedEvent;
import com.example.chat_client.repository.LlmConfigRepository;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Configurations of the AI model screen (table llm_config, the only table the admin writes).
 * Every value is checked against the master row in llm_model: a field the model does not accept, or a value
 * outside its limits, is rejected with 400. When the active configuration changes, an ActiveLlmChangedEvent is
 * published; after commit ActiveLlmRedisSync writes Redis and notifies every node.
 */
@Slf4j
@Service
@Transactional(readOnly = true)
public class LlmConfigService {

    private static final int MAX_STOP_WORDS = 4;
    private static final int MIN_THINKING_BUDGET = 1024;

    private final LlmConfigRepository repo;
    private final ApplicationEventPublisher events;
    private final LlmModelService masters;

    public LlmConfigService(LlmConfigRepository repo, ApplicationEventPublisher events, LlmModelService masters) {
        this.repo = repo;
        this.events = events;
        this.masters = masters;
    }

    public List<LlmConfig> findAll() { return repo.findAllByOrderByIdAsc(); }

    public LlmConfig findById(Long id) {
        return repo.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Configuration " + id + " not found"));
    }

    public LlmConfig getActive() {
        return repo.findFirstByActiveTrue().orElseThrow(() ->
                new ResponseStatusException(HttpStatus.CONFLICT, "No active configuration. Activate one first."));
    }

    /** Active configuration from MySQL; own read transaction (also called right after a commit). */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<ActiveLlmSnapshot> loadActiveSnapshot() {
        return repo.findFirstByActiveTrue().map(ActiveLlmSnapshot::of);
    }

    @Transactional
    public LlmConfig create(LLMSettings s) {
        Checked v = validate(s);
        if (repo.existsByConfigNameIgnoreCase(v.name)) throw duplicate(v.name);
        LlmConfig c = LlmConfig.create(s.updatedBy());
        copy(c, s, v);
        LlmConfig saved = repo.save(c);
        if (repo.findFirstByActiveTrue().isEmpty()) {            // first configuration: make it active
            saved.setActive(true);
            saved = repo.saveAndFlush(saved);
            publishActiveChanged(saved);
        }
        log.info("Configuration created: id={} name={} model={}", saved.getId(), v.name, v.model.getModelCode());
        return saved;
    }

    @Transactional
    public LlmConfig update(Long id, LLMSettings s) {
        Checked v = validate(s);
        LlmConfig c = findById(id);
        if (repo.existsByConfigNameIgnoreCaseAndIdNot(v.name, id)) throw duplicate(v.name);
        copy(c, s, v);
        LlmConfig saved = repo.saveAndFlush(c);
        if (saved.isActive()) publishActiveChanged(saved);      // the live configuration was edited
        log.info("Configuration updated: id={} name={} model={}", id, v.name, v.model.getModelCode());
        return saved;
    }

    @Transactional
    public void delete(Long id) {
        LlmConfig c = findById(id);
        if (c.isActive())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot delete the active configuration. Activate another one first.");
        repo.delete(c);
        log.info("Configuration deleted: id={}", id);
    }

    @Transactional
    public LlmConfig activate(Long id, String updatedBy) {
        LlmConfig target = findById(id);
        if (!target.getModel().isEnabled() || !target.getProvider().isEnabled())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The model of this configuration is no longer enabled");
        repo.deactivateAll();
        LlmConfig reloaded = findById(target.getId());          // persistence context cleared by the bulk update
        reloaded.setActive(true);
        if (updatedBy != null && !updatedBy.isBlank()) reloaded.setUpdatedBy(updatedBy);
        LlmConfig saved = repo.saveAndFlush(reloaded);
        publishActiveChanged(saved);
        return saved;
    }

    private void publishActiveChanged(LlmConfig active) {
        log.info("Active configuration changed in DB transaction: {} ({}/{}); sync runs after commit",
                active.getConfigName(), active.getProvider().getProviderCode(), active.getModel().getModelCode());
        events.publishEvent(new ActiveLlmChangedEvent(active.getId()));
    }

    private void copy(LlmConfig c, LLMSettings s, Checked v) {
        c.apply(v.name, blankToNull(s.description()), v.provider, v.model, s.maxTokens(), s.temperature(), s.topP(),
                s.topK(), v.stopWords, s.presencePenalty(), s.frequencyPenalty(), v.thinkingOn,
                v.thinkingOn ? s.thinkingBudget() : null, blankToNull(s.reasoningEffort()), s.updatedBy());
    }

    /** Validated input plus the resolved master rows. */
    private record Checked(String name, LlmProvider provider, LlmModel model, String stopWords, boolean thinkingOn) { }

    private Checked validate(LLMSettings s) {
        String name = s.configName().strip();
        LlmProvider p = masters.provider(s.providerId()).filter(LlmProvider::isEnabled)
                .filter(LlmModelService::supported)
                .orElseThrow(() -> bad("Provider " + s.providerId() + " is not available"));
        LlmModel m = masters.model(s.modelId()).filter(LlmModel::isEnabled)
                .orElseThrow(() -> bad("Model " + s.modelId() + " is not available"));
        if (!m.getProvider().getId().equals(p.getId()))
            throw bad(m.getModelName() + " is not a " + p.getProviderName() + " model");
        String model = m.getModelName();

        Integer maxTokens = s.maxTokens();
        if (maxTokens != null && m.getMaxTokensLimit() != null && maxTokens > m.getMaxTokensLimit())
            throw bad(model + ": max tokens cannot exceed " + m.getMaxTokensLimit());

        if (s.temperature() != null) {
            if (!m.isTemperatureAllowed()) throw notAllowed(model, "temperature");
            if ((m.getTemperatureMin() != null && s.temperature() < m.getTemperatureMin())
                    || (m.getTemperatureMax() != null && s.temperature() > m.getTemperatureMax()))
                throw bad(model + ": temperature must be between " + m.getTemperatureMin() + " and " + m.getTemperatureMax());
        }
        if (s.topP() != null) {
            if (!m.isTopPAllowed()) throw notAllowed(model, "top P");
            if (s.topP() <= 0 || s.topP() > 1) throw bad("Top P must be greater than 0 and at most 1");
        }
        if (s.topK() != null && !m.isTopKAllowed()) throw notAllowed(model, "top K");

        String stopWords = null;
        if (s.stopWords() != null && !s.stopWords().isBlank()) {
            if (!m.isStopWordsAllowed()) throw notAllowed(model, "stop words");
            List<String> words = Arrays.stream(s.stopWords().split(",")).map(String::strip).filter(w -> !w.isEmpty()).toList();
            if (words.size() > MAX_STOP_WORDS) throw bad("At most " + MAX_STOP_WORDS + " stop words");
            stopWords = words.stream().collect(Collectors.joining(","));
        }
        for (Double penalty : new Double[] { s.presencePenalty(), s.frequencyPenalty() }) {
            if (penalty == null) continue;
            if (!m.isPenaltyAllowed()) throw notAllowed(model, "penalties");
            if (penalty < -2 || penalty > 2) throw bad("Penalties must be between -2 and 2");
        }

        boolean thinkingOn = Boolean.TRUE.equals(s.thinkingOn());
        if (thinkingOn) {
            if (!m.isThinkingAllowed()) throw notAllowed(model, "thinking");
            Integer budget = s.thinkingBudget();
            int effectiveMax = maxTokens != null ? maxTokens : m.getDefaultMaxTokens();
            if (budget == null || budget < MIN_THINKING_BUDGET)
                throw bad("Thinking budget is required when thinking is on (at least " + MIN_THINKING_BUDGET + ")");
            if (m.getThinkingBudgetMax() != null && budget > m.getThinkingBudgetMax())
                throw bad(model + ": thinking budget cannot exceed " + m.getThinkingBudgetMax());
            if (budget >= effectiveMax)
                throw bad("Thinking budget must be lower than max tokens (" + effectiveMax + ")");
            if (s.temperature() != null) throw bad("Leave temperature empty when thinking is on");
        }
        if (s.reasoningEffort() != null && !s.reasoningEffort().isBlank() && !m.isReasoningEffortAllowed())
            throw notAllowed(model, "reasoning effort");

        return new Checked(name, p, m, stopWords, thinkingOn);
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.strip(); }

    private static ResponseStatusException bad(String msg) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg); }

    private static ResponseStatusException notAllowed(String model, String field) {
        return bad(model + " does not accept " + field + "; leave it empty");
    }

    private static ResponseStatusException duplicate(String name) {
        return new ResponseStatusException(HttpStatus.CONFLICT, "A configuration named \"" + name + "\" already exists");
    }
}
