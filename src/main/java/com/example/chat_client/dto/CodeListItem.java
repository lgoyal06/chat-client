package com.example.chat_client.dto;

import com.example.chat_client.entity.CodeListValue;

/** A dropdown option: value = code, text = label; parentCode links e.g. a model to its provider. */
public record CodeListItem(String code, String label, String parentCode, int sortOrder) {

    public static CodeListItem from(CodeListValue v) {
        return new CodeListItem(v.getCode(), v.getLabel(), v.getParentCode(), v.getSortOrder());
    }
}
