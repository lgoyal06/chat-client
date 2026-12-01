package com.example.chat_client.service;

import com.example.chat_client.dto.CodeListItem;
import com.example.chat_client.repository.CodeListRepository;

import org.springframework.cache.annotation.Cacheable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reference data for dropdowns. Values only change through Liquibase deployments, so they are cached
 * in memory on each node (cache "codelists"); a restart/deploy picks up new values.
 */
@Service
@Transactional(readOnly = true)
public class CodeListService {

    public static final String CACHE = "codelists";

    private final CodeListRepository repo;

    public CodeListService(CodeListRepository repo) { this.repo = repo; }

    @Cacheable(cacheNames = CACHE, key = "'types'")
    public List<String> codeTypes() {
        return repo.findActiveCodeTypes();
    }

    /** Active values of one code type, optionally only children of {@code parentCode}. */
    @Cacheable(cacheNames = CACHE, key = "#codeType + ':' + (#parentCode ?: '*')")
    public List<CodeListItem> values(String codeType, String parentCode) {
        if (!repo.existsByCodeType(codeType))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown code list type: " + codeType);
        return repo.findByCodeTypeAndActiveTrueOrderBySortOrderAscLabelAsc(codeType).stream()
                .filter(v -> parentCode == null || parentCode.equals(v.getParentCode()))
                .map(CodeListItem::from)
                .toList();
    }

    /** Several code types in one call (for loading a screen's dropdowns at once). Not cached as a whole. */
    public Map<String, List<CodeListItem>> valuesByType(Collection<String> codeTypes) {
        Map<String, List<CodeListItem>> result = new LinkedHashMap<>();
        codeTypes.forEach(t -> result.put(t, List.of()));   // keep requested order, include empty types
        repo.findByCodeTypeInAndActiveTrueOrderByCodeTypeAscSortOrderAscLabelAsc(codeTypes)
                .forEach(v -> result.merge(v.getCodeType(), List.of(CodeListItem.from(v)),
                        (a, b) -> { var l = new java.util.ArrayList<>(a); l.addAll(b); return l; }));
        return result;
    }
}
