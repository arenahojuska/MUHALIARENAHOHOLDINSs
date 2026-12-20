package com.tcm.model;

import java.time.Instant;

/**
 * A screenshot added as evidence in the test runner. The image itself is stored as
 * data/screenshots/&lt;suite id&gt;/&lt;id&gt;.&lt;png|jpg|gif&gt;; this is what the app remembers about it.
 */
public class Screenshot {
    private String id;
    /** "png", "jpg" or "gif". */
    private String format;
    private int width;
    private int height;
    private long size;
    private String addedBy;
    private Instant addedAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getFormat() { return format; }
    public void setFormat(String format) { this.format = format; }
    public int getWidth() { return width; }
    public void setWidth(int width) { this.width = width; }
    public int getHeight() { return height; }
    public void setHeight(int height) { this.height = height; }
    public long getSize() { return size; }
    public void setSize(long size) { this.size = size; }
    public String getAddedBy() { return addedBy; }
    public void setAddedBy(String addedBy) { this.addedBy = addedBy; }
    public Instant getAddedAt() { return addedAt; }
    public void setAddedAt(Instant addedAt) { this.addedAt = addedAt; }

    public String contentType() {
        return switch (format == null ? "" : format) {
            case "jpg" -> "image/jpeg";
            case "gif" -> "image/gif";
            default -> "image/png";
        };
    }

    public String fileName() {
        return id + "." + format;
    }
}
