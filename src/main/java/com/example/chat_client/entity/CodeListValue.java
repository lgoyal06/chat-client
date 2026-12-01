package com.example.chat_client.entity;

import jakarta.persistence.*;

/** One reference-data value, e.g. (LLM_PROVIDER, ANTHROPIC, "Anthropic (Claude)"). Read-only from the app. */
@Entity
@Table(name = "code_list")
public class CodeListValue {

    /** Id from the table-based sequence code_list_seq (see LlmConfig for details). */
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "code_list_seq_gen")
    @SequenceGenerator(name = "code_list_seq_gen", sequenceName = "code_list_seq", allocationSize = 1)
    private Long id;

    @Column(name = "code_type", nullable = false, length = 50)
    private String codeType;

    @Column(nullable = false, length = 100)
    private String code;

    @Column(nullable = false, length = 200)
    private String label;

    @Column(name = "parent_code", length = 100)
    private String parentCode;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(nullable = false)
    private boolean active;

    protected CodeListValue() { }

    public Long getId()           { return id; }
    public String getCodeType()   { return codeType; }
    public String getCode()       { return code; }
    public String getLabel()      { return label; }
    public String getParentCode() { return parentCode; }
    public int getSortOrder()     { return sortOrder; }
    public boolean isActive()     { return active; }
}
