package com.example.chat_client.entity;

import jakarta.persistence.*;

/** MASTER data (table llm_provider): seeded by Liquibase, never written by the application. */
@Entity
@Table(name = "llm_provider")
public class LlmProvider {

    @Id
    private Long id;

    @Column(name = "provider_code", nullable = false, length = 20)
    private String providerCode;

    @Column(name = "provider_name", nullable = false, length = 100)
    private String providerName;

    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    @Column(name = "is_enabled", nullable = false)
    private boolean enabled;

    protected LlmProvider() { }

    public Long getId()              { return id; }
    public String getProviderCode()  { return providerCode; }
    public String getProviderName()  { return providerName; }
    public int getDisplayOrder()     { return displayOrder; }
    public boolean isEnabled()       { return enabled; }
}
