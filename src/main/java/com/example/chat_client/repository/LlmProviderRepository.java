package com.example.chat_client.repository;

import com.example.chat_client.entity.LlmProvider;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LlmProviderRepository extends JpaRepository<LlmProvider, Long> {

    List<LlmProvider> findByEnabledTrueOrderByDisplayOrderAsc();
}
