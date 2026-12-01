package com.example.chat_client.controller;

import com.example.chat_client.dto.CodeListItem;
import com.example.chat_client.service.CodeListService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Read-only reference data (code lists) for UI dropdowns. */
@Slf4j
@Tag(name = "Code lists", description = "Reference data for dropdowns (providers, models, travel modes, ...)")
@RestController
@RequestMapping("/api/codelists")
public class CodeListController {

    private final CodeListService service;
    /** Browsers / proxies may cache reference data briefly (app.codelists.http-cache-max-age). */
    private final CacheControl CACHE;

    public CodeListController(CodeListService service,
                              @Value("${app.codelists.http-cache-max-age}") Duration httpCacheMaxAge) {
        this.service = service;
        this.CACHE = CacheControl.maxAge(httpCacheMaxAge).cachePublic();
    }

    @Operation(summary = "List available code list types, e.g. LLM_PROVIDER, TRAVEL_MODE")
    @GetMapping("/types")
    public ResponseEntity<List<String>> types() {
        long start = System.currentTimeMillis();
        log.info("START GET /api/codelists/types");
        List<String> result = service.codeTypes();
        log.info("END GET /api/codelists/types count={} took={}ms", result.size(), System.currentTimeMillis() - start);
        return ResponseEntity.ok().cacheControl(CACHE).body(result);
    }

    @Operation(summary = "Values of one code list, optionally filtered by parent (e.g. models of a provider)")
    @GetMapping("/{codeType}")
    public ResponseEntity<List<CodeListItem>> values(
            @PathVariable String codeType,
            @Parameter(description = "Only values whose parentCode matches, e.g. ANTHROPIC")
            @RequestParam(required = false) String parent) {
        long start = System.currentTimeMillis();
        log.info("START GET /api/codelists/{} parent={}", codeType, parent);
        List<CodeListItem> result = service.values(codeType, parent);
        log.info("END GET /api/codelists/{} count={} took={}ms", codeType, result.size(), System.currentTimeMillis() - start);
        return ResponseEntity.ok().cacheControl(CACHE).body(result);
    }

    @Operation(summary = "Several code lists in one call, e.g. ?types=LLM_PROVIDER,TRAVEL_MODE")
    @GetMapping
    public ResponseEntity<Map<String, List<CodeListItem>>> byTypes(@RequestParam List<String> types) {
        long start = System.currentTimeMillis();
        log.info("START GET /api/codelists types={}", types);
        Map<String, List<CodeListItem>> result = service.valuesByType(types);
        log.info("END GET /api/codelists types={} took={}ms", result.keySet(), System.currentTimeMillis() - start);
        return ResponseEntity.ok().cacheControl(CACHE).body(result);
    }
}
