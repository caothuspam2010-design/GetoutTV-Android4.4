package com.linor.vn.getout.model;

public class TabItem {
    public static final int TYPE_SOCCER = 0;
    public static final int TYPE_LIVE_MATCHES = 1;
    public static final int TYPE_TV_SPORTS = 2;
    public static final int TYPE_TV_ALL = 3;
    public static final int TYPE_INTERNATIONAL = 4;
    public static final int TYPE_SETTINGS = 5;
    public static final int TYPE_FAVORITES = 6;
    public static final int TYPE_SEARCH = 7;
    public static final int TYPE_UPDATE = 8;

    private String title;
    private int iconRes;
    private int type;
    private boolean isSelected;

    public TabItem(String title, int iconRes, int type) {
        this.title = title;
        this.iconRes = iconRes;
        this.type = type;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public int getIconRes() {
        return iconRes;
    }

    public int getType() {
        return type;
    }

    public boolean isSelected() {
        return isSelected;
    }

    public void setSelected(boolean selected) {
        isSelected = selected;
    }
}
