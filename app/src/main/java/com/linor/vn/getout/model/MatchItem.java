package com.linor.vn.getout.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

public class MatchItem implements Serializable {
    public static final String SPORT_FOOTBALL = "football";
    public static final String SPORT_BASKETBALL = "basketball";
    public static final String SPORT_VOLLEYBALL = "volleyball";
    public static final String SPORT_ESPORTS = "esports";
    public static final String SPORT_OTHER = "other";

    private String id;
    private String title;
    private String subtitle;
    private String time;
    private boolean isLive;
    private boolean isUpcomingSoon;
    private boolean isFootball;
    private String sportType = SPORT_FOOTBALL;
    private String team1Name;
    private String team2Name;
    private String team1Logo;
    private String team2Logo;
    private String posterUrl;
    private String streamUrl;
    private String roomNum;
    private String sectionTitle;
    private String sourceProvider = "";
    private String sourceSlug = "";
    private String referer = "";
    private String userAgent = "";
    private long startTimeMillis = 0;
    private List<StreamSource> streamSources = new ArrayList<>();

    public MatchItem() {
    }

    public static MatchItem createMatch(String title, String subtitle, String time, boolean isLive,
                                       String team1Name, String team2Name, String team1Logo, String team2Logo,
                                       String streamUrl, String roomNum, String sectionTitle) {
        MatchItem item = new MatchItem();
        item.title = title != null ? title : "";
        item.subtitle = subtitle != null ? subtitle : "";
        item.time = time != null ? time : "00:00";
        item.isLive = isLive;
        item.isFootball = true;
        item.team1Name = team1Name != null ? team1Name : "";
        item.team2Name = team2Name != null ? team2Name : "";
        item.team1Logo = team1Logo != null ? team1Logo : "";
        item.team2Logo = team2Logo != null ? team2Logo : "";
        item.streamUrl = streamUrl != null ? streamUrl : "";
        item.roomNum = roomNum != null ? roomNum : "";
        item.sectionTitle = sectionTitle != null ? sectionTitle : "Bóng đá";
        return item;
    }

    public static MatchItem createChannel(String name, String category, String logoUrl, String streamUrl, String sectionTitle) {
        MatchItem item = new MatchItem();
        item.title = name != null ? name : "";
        item.subtitle = category != null ? category : "";
        item.time = "LIVE";
        item.isLive = true;
        item.isFootball = false;
        item.posterUrl = logoUrl != null ? logoUrl : "";
        item.streamUrl = streamUrl != null ? streamUrl : "";
        item.sectionTitle = sectionTitle != null ? sectionTitle : category;
        return item;
    }

    // Getters and Setters
    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getSubtitle() {
        return subtitle;
    }

    public void setSubtitle(String subtitle) {
        this.subtitle = subtitle;
    }

    public String getTime() {
        return time;
    }

    public void setTime(String time) {
        this.time = time;
    }

    public boolean isLive() {
        return isLive;
    }

    public void setLive(boolean live) {
        isLive = live;
    }

    public boolean isUpcomingSoon() {
        return isUpcomingSoon;
    }

    public void setUpcomingSoon(boolean upcomingSoon) {
        isUpcomingSoon = upcomingSoon;
    }

    public boolean isFootball() {
        return isFootball;
    }

    public void setFootball(boolean football) {
        isFootball = football;
    }

    public String getSportType() {
        return (sportType != null && !sportType.isEmpty()) ? sportType : SPORT_FOOTBALL;
    }

    public void setSportType(String sportType) {
        this.sportType = (sportType != null && !sportType.isEmpty()) ? sportType : SPORT_FOOTBALL;
    }

    public String getTeam1Name() {
        return team1Name;
    }

    public void setTeam1Name(String team1Name) {
        this.team1Name = team1Name;
    }

    public String getTeam2Name() {
        return team2Name;
    }

    public void setTeam2Name(String team2Name) {
        this.team2Name = team2Name;
    }

    public String getTeam1Logo() {
        return team1Logo;
    }

    public void setTeam1Logo(String team1Logo) {
        this.team1Logo = team1Logo;
    }

    public String getTeam2Logo() {
        return team2Logo;
    }

    public void setTeam2Logo(String team2Logo) {
        this.team2Logo = team2Logo;
    }

    public String getPosterUrl() {
        return posterUrl;
    }

    public void setPosterUrl(String posterUrl) {
        this.posterUrl = posterUrl;
    }

    public String getStreamUrl() {
        return streamUrl;
    }

    public void setStreamUrl(String streamUrl) {
        this.streamUrl = streamUrl;
    }

    public String getRoomNum() {
        return roomNum;
    }

    public void setRoomNum(String roomNum) {
        this.roomNum = roomNum;
    }

    public String getSectionTitle() {
        return sectionTitle;
    }

    public void setSectionTitle(String sectionTitle) {
        this.sectionTitle = sectionTitle;
    }

    public List<StreamSource> getStreamSources() {
        if (streamSources == null) {
            streamSources = new ArrayList<>();
        }
        return streamSources;
    }

    public void setStreamSources(List<StreamSource> streamSources) {
        this.streamSources = (streamSources != null) ? streamSources : new ArrayList<StreamSource>();
    }

    public void addStreamSource(StreamSource source) {
        if (source == null) return;
        if (streamSources == null) {
            streamSources = new ArrayList<>();
        }
        streamSources.add(source);
    }

    public String getSourceProvider() {
        return sourceProvider != null ? sourceProvider : "";
    }

    public void setSourceProvider(String sourceProvider) {
        this.sourceProvider = sourceProvider != null ? sourceProvider : "";
    }

    public String getSourceSlug() {
        return sourceSlug != null ? sourceSlug : "";
    }

    public void setSourceSlug(String sourceSlug) {
        this.sourceSlug = sourceSlug != null ? sourceSlug : "";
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

    public long getStartTimeMillis() {
        return startTimeMillis;
    }

    public void setStartTimeMillis(long startTimeMillis) {
        this.startTimeMillis = startTimeMillis;
    }

    public String getUniqueKey() {
        String prov = getSourceProvider();
        if (roomNum != null && !roomNum.isEmpty()) {
            return prov + ":room:" + roomNum;
        }
        if (sourceSlug != null && !sourceSlug.isEmpty()) {
            return prov + ":slug:" + sourceSlug;
        }
        return prov + ":" + (title != null ? title : "") + "|" + (streamUrl != null ? streamUrl : "");
    }
}
