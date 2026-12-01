package com.example.chat_client.entity;

import com.example.chat_client.dto.LLMSettings;
import com.example.chat_client.enums.LLMProviders;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

/** Row of the llm_config table (created by Liquibase). */
@Entity
@Table(name = "llm_config")
public class LlmConfig {

    /**
     * Id from the sequence llm_config_seq. MySQL has no native sequences, so it is a one-row table
     * (next_val); Hibernate uses it automatically on MySQL. Inserts made outside the app (Liquibase seed data,
     * manual SQL) get ids from the same table via the trg_llm_config_id trigger, so ids never conflict.
     */
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "llm_config_seq_gen")
    @SequenceGenerator(name = "llm_config_seq_gen", sequenceName = "llm_config_seq", allocationSize = 1)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private LLMProviders provider;

    @Column(name = "model_name", nullable = false, length = 100)
    private String modelName;

    private Double temperature;

    @Column(name = "max_tokens")
    private Integer maxTokens;

    @Column(nullable = false)
    private boolean active;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    protected LlmConfig() { }

    public LlmConfig(LLMSettings s) { apply(s); }

    public void apply(LLMSettings s) {
        this.provider = s.provider();
        this.modelName = s.modelName().trim();
        this.temperature = s.temperature();
        this.maxTokens = s.maxTokens();
    }

    public Long getId()                 { return id; }
    public LLMProviders getProvider()   { return provider; }
    public String getModelName()        { return modelName; }
    public Double getTemperature()      { return temperature; }
    public Integer getMaxTokens()       { return maxTokens; }
    public boolean isActive()           { return active; }
    public void setActive(boolean a)    { this.active = a; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
