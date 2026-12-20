package com.tcm.automation.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;

/** A named locator kept in a project's Object Bank. Actions point to it by id, so changing it changes them all. */
@JsonIgnoreProperties(ignoreUnknown = true)
public class ObjectBankItem {
    public String id;
    public String ownerId;
    public String projectId;
    public String name;
    public String description;
    public AutomationScript.Locator locator;
    public Instant createdAt;
    public String createdBy;
    public Instant updatedAt;
    public String updatedBy;
}
