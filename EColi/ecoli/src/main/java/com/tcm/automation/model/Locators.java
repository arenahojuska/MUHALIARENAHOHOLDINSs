package com.tcm.automation.model;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Locators kept in an action's fields (a field of kind "locator", like Drag and Drop's "Drop on"). In the saved
 * JSON they are plain objects; these turn them into Locators and back.
 */
public final class Locators {

    private static final ObjectMapper JSON = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private Locators() {}

    /** The locator in a field value, or null when there is none (or it has no value and isn't from the Object Bank). */
    public static AutomationScript.Locator of(Object value) {
        if (value == null) return null;
        AutomationScript.Locator l = value instanceof AutomationScript.Locator x ? x : JSON.convertValue(value, AutomationScript.Locator.class);
        boolean empty = (l.value == null || l.value.isBlank()) && !("object_bank".equals(l.type) && l.bankId != null && !l.bankId.isBlank());
        return empty ? null : l;
    }

    /** As a plain object for the action's fields. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> toField(AutomationScript.Locator l) {
        return JSON.convertValue(l, Map.class);
    }

    /** The keys of an action type's locator fields. */
    public static List<String> fieldKeys(String actionType) {
        List<String> out = new ArrayList<>();
        ActionCatalog.ActionType t = ActionCatalog.type(actionType);
        if (t == null) return out;
        for (ActionCatalog.Field f : t.fields()) if ("locator".equals(f.kind())) out.add(f.key());
        return out;
    }
}
