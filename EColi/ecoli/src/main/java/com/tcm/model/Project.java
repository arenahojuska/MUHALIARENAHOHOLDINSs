package com.tcm.model;

import java.time.Instant;

/** A project groups test suites; its overview and chart cover all of them. Each project belongs to one user. */
public class Project {
    private String id;
    private String ownerId;
    private String name;
    private Instant createdAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getOwnerId() { return ownerId; }
    public void setOwnerId(String ownerId) { this.ownerId = ownerId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
