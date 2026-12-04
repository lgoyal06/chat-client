package com.example.chat_client.repository;

import com.example.chat_client.entity.LlmModel;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LlmModelRepository extends JpaRepository<LlmModel, Long> {

    List<LlmModel> findByEnabledTrueOrderByDisplayOrderAsc();

    List<LlmModel> findByProvider_IdAndEnabledTrueOrderByDisplayOrderAsc(Long providerId);
}
