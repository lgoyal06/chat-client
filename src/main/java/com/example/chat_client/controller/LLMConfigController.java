package com.example.chat_client.controller;

import com.example.chat_client.dto.LLMProviderInfo;
import com.example.chat_client.dto.LLMSettings;
import com.example.chat_client.dto.LlmConfigResponse;
import com.example.chat_client.dto.LlmModelInfo;
import com.example.chat_client.service.LlmConfigService;
import com.example.chat_client.service.LlmModelService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** AI model screen: master data (read-only) and configurations (CRUD + activate). */
@Slf4j
@Tag(name = "LLM configuration", description = "Manage LLM providers, models and the active configuration")
@RestController
@RequestMapping("/api/llm")
public class LLMConfigController {

    private final LlmConfigService service;
    private final LlmModelService masters;

    public LLMConfigController(LlmConfigService service, LlmModelService masters) {
        this.service = service;
        this.masters = masters;
    }

    @Operation(summary = "Providers (master table) with their enabled models and what each model accepts")
    @GetMapping("/providers")
    public List<LLMProviderInfo> providers() {
        long start = System.currentTimeMillis();
        log.info("START GET /api/llm/providers");
        List<LLMProviderInfo> result = masters.providers();
        log.info("END GET /api/llm/providers count={} took={}ms", result.size(), System.currentTimeMillis() - start);
        return result;
    }

    @Operation(summary = "Enabled models (master table), optionally of one provider")
    @GetMapping("/models")
    public List<LlmModelInfo> models(@RequestParam(required = false) Long providerId) {
        long start = System.currentTimeMillis();
        log.info("START GET /api/llm/models providerId={}", providerId);
        List<LlmModelInfo> result = masters.models(providerId);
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
        log.info("END GET /api/llm/configs/active id={} name={} model={} took={}ms",
                result.id(), result.configName(), result.modelCode(), System.currentTimeMillis() - start);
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
        log.info("START POST /api/llm/configs name={} providerId={} modelId={}",
                settings.configName(), settings.providerId(), settings.modelId());
        LlmConfigResponse result = LlmConfigResponse.from(service.create(settings));
        log.info("END POST /api/llm/configs id={} active={} took={}ms",
                result.id(), result.active(), System.currentTimeMillis() - start);
        return result;
    }

    @Operation(summary = "Update a configuration")
    @PutMapping("/configs/{id}")
    public LlmConfigResponse update(@PathVariable Long id, @Valid @RequestBody LLMSettings settings) {
        long start = System.currentTimeMillis();
        log.info("START PUT /api/llm/configs/{} name={} providerId={} modelId={}",
                id, settings.configName(), settings.providerId(), settings.modelId());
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
    public LlmConfigResponse activate(@PathVariable Long id, @RequestParam(required = false) String updatedBy) {
        long start = System.currentTimeMillis();
        log.info("START PUT /api/llm/configs/{}/activate", id);
        LlmConfigResponse result = LlmConfigResponse.from(service.activate(id, updatedBy));
        log.info("END PUT /api/llm/configs/{}/activate name={} model={} took={}ms",
                id, result.configName(), result.modelCode(), System.currentTimeMillis() - start);
        return result;
    }
}
