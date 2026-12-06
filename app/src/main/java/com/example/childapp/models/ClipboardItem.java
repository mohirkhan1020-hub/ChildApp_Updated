package com.example.childapp.models;

public class ClipboardItem {
    private String id;
    private String text;
    private long timestamp;

    public ClipboardItem() {}

    public ClipboardItem(String id, String text, long timestamp) {
        this.id = id;
        this.text = text;
        this.timestamp = timestamp;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getText() { return text != null ? text : ""; }
    public void setText(String text) { this.text = text; }
    public long getTimestamp() { return timestamp; }
    public void setTimestamp(long timestamp) { this.timestamp = timestamp; }
}
