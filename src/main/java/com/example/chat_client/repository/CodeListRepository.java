package com.example.chat_client.repository;

import com.example.chat_client.entity.CodeListValue;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface CodeListRepository extends JpaRepository<CodeListValue, Long> {

    List<CodeListValue> findByCodeTypeAndActiveTrueOrderBySortOrderAscLabelAsc(String codeType);

    List<CodeListValue> findByCodeTypeInAndActiveTrueOrderByCodeTypeAscSortOrderAscLabelAsc(Collection<String> codeTypes);

    @Query("select distinct c.codeType from CodeListValue c where c.active = true order by c.codeType")
    List<String> findActiveCodeTypes();

    boolean existsByCodeType(String codeType);
}
