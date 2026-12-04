package com.example.chat_client.entity;

import jakarta.persistence.*;

/**
 * MASTER data (table llm_model): one row per model and the fixed facts about what it accepts.
 * Seeded by Liquibase, never written by the application. The AI model screen uses the *_allowed and limit
 * columns to show and validate the fields of llm_config.
 */
@Entity
@Table(name = "llm_model")
public class LlmModel {

    @Id
    private Long id;

    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "provider_id", nullable = false)
    private LlmProvider provider;

    @Column(name = "model_code", nullable = false, length = 100)
    private String modelCode;

    @Column(name = "model_name", nullable = false, length = 200)
    private String modelName;

    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    @Column(name = "is_enabled", nullable = false)
    private boolean enabled;

    @Column(name = "max_tokens_param", nullable = false, length = 30)
    private String maxTokensParam;

    @Column(name = "default_max_tokens", nullable = false)
    private int defaultMaxTokens;

    @Column(name = "max_tokens_limit")
    private Integer maxTokensLimit;

    @Column(name = "temperature_allowed", nullable = false)
    private boolean temperatureAllowed;

    @Column(name = "temperature_min")
    private Double temperatureMin;

    @Column(name = "temperature_max")
    private Double temperatureMax;

    @Column(name = "top_p_allowed", nullable = false)
    private boolean topPAllowed;

    @Column(name = "top_k_allowed", nullable = false)
    private boolean topKAllowed;

    @Column(name = "stop_words_allowed", nullable = false)
    private boolean stopWordsAllowed;

    @Column(name = "penalty_allowed", nullable = false)
    private boolean penaltyAllowed;

    @Column(name = "thinking_allowed", nullable = false)
    private boolean thinkingAllowed;

    @Column(name = "thinking_budget_max")
    private Integer thinkingBudgetMax;

    @Column(name = "reasoning_effort_allowed", nullable = false)
    private boolean reasoningEffortAllowed;

    protected LlmModel() { }

    public Long getId()                      { return id; }
    public LlmProvider getProvider()         { return provider; }
    public String getModelCode()             { return modelCode; }
    public String getModelName()             { return modelName; }
    public int getDisplayOrder()             { return displayOrder; }
    public boolean isEnabled()               { return enabled; }
    public String getMaxTokensParam()        { return maxTokensParam; }
    public int getDefaultMaxTokens()         { return defaultMaxTokens; }
    public Integer getMaxTokensLimit()       { return maxTokensLimit; }
    public boolean isTemperatureAllowed()    { return temperatureAllowed; }
    public Double getTemperatureMin()        { return temperatureMin; }
    public Double getTemperatureMax()        { return temperatureMax; }
    public boolean isTopPAllowed()           { return topPAllowed; }
    public boolean isTopKAllowed()           { return topKAllowed; }
    public boolean isStopWordsAllowed()      { return stopWordsAllowed; }
    public boolean isPenaltyAllowed()        { return penaltyAllowed; }
    public boolean isThinkingAllowed()       { return thinkingAllowed; }
    public Integer getThinkingBudgetMax()    { return thinkingBudgetMax; }
    public boolean isReasoningEffortAllowed(){ return reasoningEffortAllowed; }
}
