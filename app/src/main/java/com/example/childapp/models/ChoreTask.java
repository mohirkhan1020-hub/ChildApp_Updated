package com.example.childapp.models;

public class ChoreTask {
    private String id;
    private String title;
    private int rewardMinutes;
    private String status; // PENDING, SUBMITTED, APPROVED, REJECTED
    private long createdAt;

    public ChoreTask() {}

    public ChoreTask(String id, String title, int rewardMinutes, String status, long createdAt) {
        this.id = id;
        this.title = title;
        this.rewardMinutes = rewardMinutes;
        this.status = status;
        this.createdAt = createdAt;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTitle() { return title != null ? title : ""; }
    public void setTitle(String title) { this.title = title; }
    public int getRewardMinutes() { return rewardMinutes > 0 ? rewardMinutes : 30; }
    public void setRewardMinutes(int rewardMinutes) { this.rewardMinutes = rewardMinutes; }
    public String getStatus() { return status != null ? status : "PENDING"; }
    public void setStatus(String status) { this.status = status; }
    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }
}
