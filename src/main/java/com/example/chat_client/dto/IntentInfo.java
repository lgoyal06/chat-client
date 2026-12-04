package com.example.chat_client.dto;

/** One row of the intent master table, for screens: code used in code and APIs, name and help text for people. */
public record IntentInfo(String code, String name, String description) { }
