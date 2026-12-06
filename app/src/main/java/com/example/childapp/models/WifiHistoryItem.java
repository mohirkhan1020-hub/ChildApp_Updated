package com.example.childapp.models;

public class WifiHistoryItem {
    private String id;
    private String ssid;
    private String bssid;
    private long timestamp;

    public WifiHistoryItem() {}

    public WifiHistoryItem(String id, String ssid, String bssid, long timestamp) {
        this.id = id;
        this.ssid = ssid;
        this.bssid = bssid;
        this.timestamp = timestamp;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getSsid() { return ssid != null ? ssid : "Unknown Wi-Fi"; }
    public void setSsid(String ssid) { this.ssid = ssid; }
    public String getBssid() { return bssid != null ? bssid : ""; }
    public void setBssid(String bssid) { this.bssid = bssid; }
    public long getTimestamp() { return timestamp; }
    public void setTimestamp(long timestamp) { this.timestamp = timestamp; }
}
