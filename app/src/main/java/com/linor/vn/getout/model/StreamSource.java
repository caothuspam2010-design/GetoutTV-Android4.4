package com.linor.vn.getout.model;

import java.io.Serializable;

public class StreamSource implements Serializable {
    private String label;
    private String url;
    private String roomNum;
    private String referer = "";
    private String userAgent = "";

    public StreamSource() {
    }

    public StreamSource(String label, String url, String roomNum) {
        this(label, url, roomNum, "", "");
    }

    public StreamSource(String label, String url, String roomNum, String referer) {
        this(label, url, roomNum, referer, "");
    }

    public StreamSource(String label, String url, String roomNum, String referer, String userAgent) {
        this.label = label != null ? label : "Server";
        this.url = url != null ? url : "";
        this.roomNum = roomNum != null ? roomNum : "";
        this.referer = referer != null ? referer : "";
        this.userAgent = userAgent != null ? userAgent : "";
    }

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public String getRoomNum() {
        return roomNum;
    }

    public void setRoomNum(String roomNum) {
        this.roomNum = roomNum;
    }

    public String getReferer() {
        return referer != null ? referer : "";
    }

    public void setReferer(String referer) {
        this.referer = referer != null ? referer : "";
    }

    public String getUserAgent() {
        return userAgent != null ? userAgent : "";
    }

    public void setUserAgent(String userAgent) {
        this.userAgent = userAgent != null ? userAgent : "";
    }
}
