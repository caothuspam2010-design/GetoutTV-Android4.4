package com.linor.vn.getout.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

public class Channel implements Serializable {
    private String name;
    private String group;
    private String streamUrl;
    private String logoUrl;
    private String userAgent;
    private String referer = "";
    private List<String> backupUrls = new ArrayList<>();

    public Channel(String name, String group, String streamUrl, String logoUrl, String userAgent) {
        this.name = name != null ? name.trim() : "Kênh truyền hình";
        this.group = (group != null && !group.trim().isEmpty()) ? group.trim() : "Khác";
        this.streamUrl = streamUrl != null ? streamUrl.trim() : "";
        this.logoUrl = logoUrl != null ? logoUrl.trim() : "";
        this.userAgent = userAgent != null ? userAgent.trim() : "Mozilla/5.0 (SMART-TV; LINUX; Tizen 10.0)";
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getGroup() {
        return group;
    }

    public void setGroup(String group) {
        this.group = group;
    }

    public String getStreamUrl() {
        return streamUrl;
    }

    public void setStreamUrl(String streamUrl) {
        this.streamUrl = streamUrl;
    }

    public String getLogoUrl() {
        return logoUrl;
    }

    public void setLogoUrl(String logoUrl) {
        this.logoUrl = logoUrl;
    }

    public String getUserAgent() {
        return userAgent;
    }

    public void setUserAgent(String userAgent) {
        this.userAgent = userAgent;
    }

    public String getReferer() {
        return referer != null ? referer : "";
    }

    public void setReferer(String referer) {
        this.referer = referer != null ? referer.trim() : "";
    }

    public List<String> getBackupUrls() {
        if (backupUrls == null) {
            backupUrls = new ArrayList<>();
        }
        return backupUrls;
    }

    public void addBackupUrl(String url) {
        if (url != null && !url.trim().isEmpty() && !getBackupUrls().contains(url.trim())) {
            getBackupUrls().add(url.trim());
        }
    }
}
