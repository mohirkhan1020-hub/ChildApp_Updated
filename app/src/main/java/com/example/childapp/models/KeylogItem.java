package com.example.childapp.models;

public class KeylogItem {
    private String id;
    private String appName;
    private String packageName;
    private String text;
    private long timestamp;

    public KeylogItem() {}

    public KeylogItem(String id, String appName, String packageName, String text, long timestamp) {
        this.id = id;
        this.appName = appName;
        this.packageName = packageName;
        this.text = text;
        this.timestamp = timestamp;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getAppName() { return appName != null ? appName : "App"; }
    public void setAppName(String appName) { this.appName = appName; }
    public String getPackageName() { return packageName != null ? packageName : ""; }
    public void setPackageName(String packageName) { this.packageName = packageName; }
    public String getText() { return text != null ? text : ""; }
    public void setText(String text) { this.text = text; }
    public long getTimestamp() { return timestamp; }
    public void setTimestamp(long timestamp) { this.timestamp = timestamp; }
}
