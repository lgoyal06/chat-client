package com.example.chat_client.controller;

import com.example.chat_client.dto.LLMProviderInfo;
import com.example.chat_client.dto.LLMSettings;
import com.example.chat_client.dto.LlmConfigResponse;
import com.example.chat_client.dto.LlmModelInfo;
import com.example.chat_client.enums.CodeTypes;
import com.example.chat_client.enums.LLMProviders;
import com.example.chat_client.service.CodeListService;
import com.example.chat_client.service.LlmConfigService;
import com.example.chat_client.service.LlmModelService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.List;

/** CRUD for LLM configurations + provider metadata for the UI. */
@Slf4j
@Tag(name = "LLM configuration", description = "Manage LLM providers, models and the active configuration")
@RestController
@RequestMapping("/api/llm")
public class LLMConfigController {

    private final LlmConfigService service;
    private final CodeListService codeLists;
    private final LlmModelService models;

    public LLMConfigController(LlmConfigService service, CodeListService codeLists, LlmModelService models) {
        this.service = service;
        this.codeLists = codeLists;
        this.models = models;
    }

    @Operation(summary = "Providers with their active models and per-model request rules (read live from the DB)")
    @GetMapping("/providers")
    public List<LLMProviderInfo> providers() {
        long start = System.currentTimeMillis();
        log.info("START GET /api/llm/providers");
        // Providers listed in code_list (LLM_PROVIDER) that this application actually supports, in code_list order.
        List<LLMProviderInfo> result = codeLists.values(CodeTypes.LLM_PROVIDER, null).stream()
                .filter(item -> Arrays.stream(LLMProviders.values()).anyMatch(p -> p.name().equals(item.code())))
                .map(item -> {
                    LLMProviders p = LLMProviders.valueOf(item.code());
                    return new LLMProviderInfo(p, item.label(), models.activeModels(p));
                })
                .toList();
        log.info("END GET /api/llm/providers count={} took={}ms", result.size(), System.currentTimeMillis() - start);
        return result;
    }

    @Operation(summary = "Active models with their request rules, optionally for one provider (read live from the DB)")
    @GetMapping("/models")
    public List<LlmModelInfo> models(@RequestParam(required = false) LLMProviders provider) {
        long start = System.currentTimeMillis();
        log.info("START GET /api/llm/models provider={}", provider);
        List<LlmModelInfo> result = models.activeModels(provider);
        log.info("END GET /api/llm/models count={} took={}ms", result.size(), System.currentTimeMillis() - start);
        return result;
    }

    @Operation(summary = "List all LLM configurations")
    @GetMapping("/configs")
    public List<LlmConfigResponse> list() {
        long start = System.currentTimeMillis();
        log.info("START GET /api/llm/configs");
        List<LlmConfigResponse> result = service.findAll().stream().map(LlmConfigResponse::from).toList();
        log.info("END GET /api/llm/configs count={} took={}ms", result.size(), System.currentTimeMillis() - start);
        return result;
    }

    @Operation(summary = "Get the active configuration (used by /api/chat/ask)")
    @GetMapping("/configs/active")
    public LlmConfigResponse active() {
        long start = System.currentTimeMillis();
        log.info("START GET /api/llm/configs/active");
        LlmConfigResponse result = LlmConfigResponse.from(service.getActive());
        log.info("END GET /api/llm/configs/active id={} provider={} model={} took={}ms",
                result.id(), result.provider(), result.modelName(), System.currentTimeMillis() - start);
        return result;
    }

    @Operation(summary = "Get a configuration by id")
    @GetMapping("/configs/{id}")
    public LlmConfigResponse get(@PathVariable Long id) {
        long start = System.currentTimeMillis();
        log.info("START GET /api/llm/configs/{}", id);
        LlmConfigResponse result = LlmConfigResponse.from(service.findById(id));
        log.info("END GET /api/llm/configs/{} took={}ms", id, System.currentTimeMillis() - start);
        return result;
    }

    @Operation(summary = "Create a configuration")
    @PostMapping("/configs")
    @ResponseStatus(HttpStatus.CREATED)
    public LlmConfigResponse create(@Valid @RequestBody LLMSettings settings) {
        long start = System.currentTimeMillis();
        log.info("START POST /api/llm/configs provider={} model={} temperature={} maxTokens={}",
                settings.provider(), settings.modelName(), settings.temperature(), settings.maxTokens());
        LlmConfigResponse result = LlmConfigResponse.from(service.create(settings));
        log.info("END POST /api/llm/configs id={} active={} took={}ms",
                result.id(), result.active(), System.currentTimeMillis() - start);
        return result;
    }

    @Operation(summary = "Update provider, model, temperature or max tokens")
    @PutMapping("/configs/{id}")
    public LlmConfigResponse update(@PathVariable Long id, @Valid @RequestBody LLMSettings settings) {
        long start = System.currentTimeMillis();
        log.info("START PUT /api/llm/configs/{} provider={} model={} temperature={} maxTokens={}",
                id, settings.provider(), settings.modelName(), settings.temperature(), settings.maxTokens());
        LlmConfigResponse result = LlmConfigResponse.from(service.update(id, settings));
        log.info("END PUT /api/llm/configs/{} active={} took={}ms", id, result.active(), System.currentTimeMillis() - start);
        return result;
    }

    @Operation(summary = "Delete a configuration (the active one cannot be deleted)")
    @DeleteMapping("/configs/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        long start = System.currentTimeMillis();
        log.info("START DELETE /api/llm/configs/{}", id);
        service.delete(id);
        log.info("END DELETE /api/llm/configs/{} took={}ms", id, System.currentTimeMillis() - start);
    }

    /** Make this configuration the one used by /api/chat/ask. */
    @Operation(summary = "Activate a configuration; all others become inactive")
    @PutMapping("/configs/{id}/activate")
    public LlmConfigResponse activate(@PathVariable Long id) {
        long start = System.currentTimeMillis();
        log.info("START PUT /api/llm/configs/{}/activate", id);
        LlmConfigResponse result = LlmConfigResponse.from(service.activate(id));
        log.info("END PUT /api/llm/configs/{}/activate provider={} model={} took={}ms",
                id, result.provider(), result.modelName(), System.currentTimeMillis() - start);
        return result;
    }
}
