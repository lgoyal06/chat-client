package com.example.chat_client.entity;

import com.example.chat_client.enums.LLMProviders;
import jakarta.persistence.*;

/**
 * Model catalogue row with its request rules (table llm_model). Read live from the DB, so changes
 * (new model, deactivation, different rules) take effect without a restart.
 */
@Entity
@Table(name = "llm_model")
public class LlmModel {

    /** Id from the table-based sequence llm_model_seq (see LlmConfig). */
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "llm_model_seq_gen")
    @SequenceGenerator(name = "llm_model_seq_gen", sequenceName = "llm_model_seq", allocationSize = 1)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private LLMProviders provider;

    @Column(name = "model_code", nullable = false, length = 100)
    private String modelCode;

    @Column(nullable = false, length = 200)
    private String label;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "supports_temperature", nullable = false)
    private boolean supportsTemperature;

    @Column(name = "min_temperature")
    private Double minTemperature;

    @Column(name = "max_temperature")
    private Double maxTemperature;

    @Column(name = "token_param", nullable = false, length = 40)
    private String tokenParam;

    @Column(name = "default_max_tokens", nullable = false)
    private int defaultMaxTokens;

    @Column(name = "max_tokens_limit")
    private Integer maxTokensLimit;

    protected LlmModel() { }

    public Long getId()                 { return id; }
    public LLMProviders getProvider()   { return provider; }
    public String getModelCode()        { return modelCode; }
    public String getLabel()            { return label; }
    public int getSortOrder()           { return sortOrder; }
    public boolean isActive()           { return active; }
    public boolean isSupportsTemperature() { return supportsTemperature; }
    public Double getMinTemperature()   { return minTemperature; }
    public Double getMaxTemperature()   { return maxTemperature; }
    public String getTokenParam()       { return tokenParam; }
    public int getDefaultMaxTokens()    { return defaultMaxTokens; }
    public Integer getMaxTokensLimit()  { return maxTokensLimit; }
}
