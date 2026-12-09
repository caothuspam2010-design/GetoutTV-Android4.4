package com.linor.vn.getout.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

public class SectionItem implements Serializable {
    private String title;
    private List<MatchItem> items = new ArrayList<>();

    public SectionItem(String title, List<MatchItem> items) {
        this.title = title != null ? title : "";
        if (items != null) {
            this.items = items;
        }
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public List<MatchItem> getItems() {
        return items;
    }

    public void setItems(List<MatchItem> items) {
        this.items = items;
    }
}
