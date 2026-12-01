package com.example.chat_client.enums;

/**
 * Code list types used by the code. These are identifiers that must match rows in the code_list table
 * (loaded by Liquibase), not environment configuration, so they are constants kept in one place.
 */
public final class CodeTypes {
    private CodeTypes() { }

    public static final String LLM_PROVIDER = "LLM_PROVIDER";
}
