package com.example.chat_client.controller;

import com.example.chat_client.admin.RefundRuleAdminService;
import com.example.chat_client.dto.RefundRuleDto;
import com.example.chat_client.redis.ReferenceDataSync;
import com.example.chat_client.refund.RefundRules;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Admin CRUD for refund rules. After every change all nodes reload the rules (Redis pub/sub). */
@Slf4j
@Tag(name = "Refund rules", description = "Manage the refund policy used by the rule engine and the LLM")
@RestController
@RequestMapping("/api/refund-rules")
public class RefundRuleController {

    /** Policy as the agent currently uses it on this node (text inserted into the system prompt). */
    public record PolicyView(String version, String policyText) { }

    private final RefundRuleAdminService service;
    private final ReferenceDataSync sync;
    private final RefundRules rules;

    public RefundRuleController(RefundRuleAdminService service, ReferenceDataSync sync, RefundRules rules) {
        this.service = service;
        this.sync = sync;
        this.rules = rules;
    }

    @Operation(summary = "All refund rules, active and inactive")
    @GetMapping
    public List<RefundRuleDto> list() {
        return service.list();
    }

    @Operation(summary = "The policy text and version currently used by this node")
    @GetMapping("/policy")
    public PolicyView policy() {
        RefundRules.Snapshot s = rules.current();
        return new PolicyView(s.version(), s.policyText());
    }

    @Operation(summary = "Create a refund rule; all nodes reload")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RefundRuleDto create(@RequestBody RefundRuleDto rule) {
        RefundRuleDto saved = service.create(rule);
        sync.reloadEverywhere();
        return saved;
    }

    @Operation(summary = "Update a refund rule; all nodes reload")
    @PutMapping("/{id}")
    public RefundRuleDto update(@PathVariable long id, @RequestBody RefundRuleDto rule) {
        RefundRuleDto saved = service.update(id, rule);
        sync.reloadEverywhere();
        return saved;
    }

    @Operation(summary = "Delete a refund rule; all nodes reload")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id, @RequestParam(required = false) String deletedBy) {
        service.delete(id, deletedBy);
        sync.reloadEverywhere();
    }
}
