package com.example.chat_client.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

/**
 * INPUT data (table llm_config): one configuration saved on the AI model screen. Linked to the master tables by
 * provider_id and model_id. Empty optional fields are not sent to the provider (the model's default applies).
 * Exactly one row has is_active = true.
 */
@Entity
@Table(name = "llm_config")
public class LlmConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)   // MySQL AUTO_INCREMENT (changeset 016)
    private Long id;

    @Column(name = "config_name", nullable = false, length = 100)
    private String configName;

    @Column(length = 500)
    private String description;

    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "provider_id", nullable = false)
    private LlmProvider provider;

    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "model_id", nullable = false)
    private LlmModel model;

    @Column(name = "max_tokens")         private Integer maxTokens;
    private Double temperature;
    @Column(name = "top_p")              private Double topP;
    @Column(name = "top_k")              private Integer topK;
    @Column(name = "stop_words", length = 500) private String stopWords;
    @Column(name = "presence_penalty")   private Double presencePenalty;
    @Column(name = "frequency_penalty")  private Double frequencyPenalty;
    @Column(name = "thinking_on", nullable = false) private boolean thinkingOn;
    @Column(name = "thinking_budget")    private Integer thinkingBudget;
    @Column(name = "reasoning_effort", length = 10) private String reasoningEffort;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "created_by", length = 100, updatable = false) private String createdBy;
    @Column(name = "updated_by", length = 100) private String updatedBy;

    @CreationTimestamp @Column(name = "created_at", updatable = false) private LocalDateTime createdAt;
    @UpdateTimestamp   @Column(name = "updated_at") private LocalDateTime updatedAt;

    protected LlmConfig() { }

    public static LlmConfig create(String createdBy) {
        LlmConfig c = new LlmConfig();
        c.createdBy = createdBy;
        return c;
    }

    /** Copies the admin's input (already validated). */
    public void apply(String configName, String description, LlmProvider provider, LlmModel model,
                      Integer maxTokens, Double temperature, Double topP, Integer topK, String stopWords,
                      Double presencePenalty, Double frequencyPenalty, boolean thinkingOn, Integer thinkingBudget,
                      String reasoningEffort, String updatedBy) {
        this.configName = configName;
        this.description = description;
        this.provider = provider;
        this.model = model;
        this.maxTokens = maxTokens;
        this.temperature = temperature;
        this.topP = topP;
        this.topK = topK;
        this.stopWords = stopWords;
        this.presencePenalty = presencePenalty;
        this.frequencyPenalty = frequencyPenalty;
        this.thinkingOn = thinkingOn;
        this.thinkingBudget = thinkingBudget;
        this.reasoningEffort = reasoningEffort;
        this.updatedBy = updatedBy;
    }

    public Long getId()                   { return id; }
    public String getConfigName()         { return configName; }
    public String getDescription()        { return description; }
    public LlmProvider getProvider()      { return provider; }
    public LlmModel getModel()            { return model; }
    public Integer getMaxTokens()          { return maxTokens; }
    public Double getTemperature()        { return temperature; }
    public Double getTopP()               { return topP; }
    public Integer getTopK()              { return topK; }
    public String getStopWords()          { return stopWords; }
    public Double getPresencePenalty()    { return presencePenalty; }
    public Double getFrequencyPenalty()   { return frequencyPenalty; }
    public boolean isThinkingOn()         { return thinkingOn; }
    public Integer getThinkingBudget()    { return thinkingBudget; }
    public String getReasoningEffort()    { return reasoningEffort; }
    public boolean isActive()             { return active; }
    public void setActive(boolean a)      { this.active = a; }
    public String getCreatedBy()          { return createdBy; }
    public String getUpdatedBy()          { return updatedBy; }
    public void setUpdatedBy(String u)    { this.updatedBy = u; }
    public LocalDateTime getCreatedAt()   { return createdAt; }
    public LocalDateTime getUpdatedAt()   { return updatedAt; }
}
