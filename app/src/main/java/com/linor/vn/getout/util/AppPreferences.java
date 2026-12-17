package com.linor.vn.getout.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import androidx.annotation.NonNull;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.linor.vn.getout.model.MatchItem;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;

/**
 * Persistent user settings & recently watched history for Getout TV.
 */
public final class AppPreferences {
    private static final String PREF_NAME = "getout_app_prefs_v2";
    private static final String KEY_AUTO_UPDATE = "auto_update_enabled";
    private static final String KEY_MAX_VIDEO_HEIGHT = "max_video_height";
    private static final String KEY_RESIZE_MODE = "player_resize_mode";
    private static final String KEY_CUSTOM_M3U_URL = "custom_m3u_url";
    private static final String KEY_RECENT_MATCHES = "recent_matches_json";
    private static final int MAX_RECENT_ITEMS = 10;

    public static final int RESIZE_FIT = 0;
    public static final int RESIZE_FILL = 1;
    public static final int RESIZE_ZOOM = 2;

    private static AppPreferences instance;
    private final SharedPreferences prefs;
    private final Gson gson = new Gson();
    private List<MatchItem> cachedRecents;

    private AppPreferences(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        loadRecents();
    }

    public static synchronized AppPreferences getInstance(Context context) {
        if (instance == null) {
            instance = new AppPreferences(context);
        }
        return instance;
    }

    public boolean isAutoUpdateEnabled() {
        return prefs.getBoolean(KEY_AUTO_UPDATE, true);
    }

    public void setAutoUpdateEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_AUTO_UPDATE, enabled).apply();
    }

    /**
     * Preferred maximum video height in pixels: 0 = Auto, 1080, 720, 480, 360.
     * Defaults to 720p on Android 4.4 KitKat (API <= 19) for smooth hardware decoding, 0 (Auto) on newer devices.
     */
    public int getPreferredMaxHeight() {
        int defaultHeight = (Build.VERSION.SDK_INT <= Build.VERSION_CODES.KITKAT) ? 720 : 0;
        return prefs.getInt(KEY_MAX_VIDEO_HEIGHT, defaultHeight);
    }

    public void setPreferredMaxHeight(int height) {
        prefs.edit().putInt(KEY_MAX_VIDEO_HEIGHT, Math.max(0, height)).apply();
    }

    @NonNull
    public String getPreferredQualityLabel() {
        int h = getPreferredMaxHeight();
        return (h <= 0) ? "Tự động" : (h + "p");
    }

    public int getResizeMode() {
        int m = prefs.getInt(KEY_RESIZE_MODE, RESIZE_FIT);
        if (m < RESIZE_FIT || m > RESIZE_ZOOM) {
            return RESIZE_FIT;
        }
        return m;
    }

    public void setResizeMode(int mode) {
        if (mode < RESIZE_FIT || mode > RESIZE_ZOOM) {
            mode = RESIZE_FIT;
        }
        prefs.edit().putInt(KEY_RESIZE_MODE, mode).apply();
    }

    public int cycleResizeMode() {
        int next = (getResizeMode() + 1) % 3;
        setResizeMode(next);
        return next;
    }

    @NonNull
    public static String getResizeModeLabel(int mode) {
        if (mode == RESIZE_FILL) return "Tràn viền";
        if (mode == RESIZE_ZOOM) return "Phóng to";
        return "Vừa khung";
    }

    @NonNull
    public static String getResizeModeShortTag(int mode) {
        if (mode == RESIZE_FILL) return "FILL";
        if (mode == RESIZE_ZOOM) return "ZOOM";
        return "FIT";
    }

    @NonNull
    public String getCustomM3uUrl() {
        String s = prefs.getString(KEY_CUSTOM_M3U_URL, "");
        return s != null ? s.trim() : "";
    }

    public void setCustomM3uUrl(String url) {
        String clean = (url != null) ? url.trim() : "";
        prefs.edit().putString(KEY_CUSTOM_M3U_URL, clean).apply();
    }

    private void loadRecents() {
        try {
            String json = prefs.getString(KEY_RECENT_MATCHES, "[]");
            Type listType = new TypeToken<ArrayList<MatchItem>>() {}.getType();
            List<MatchItem> parsed = gson.fromJson(json, listType);
            cachedRecents = (parsed != null) ? parsed : new ArrayList<MatchItem>();
        } catch (Exception e) {
            cachedRecents = new ArrayList<>();
        }
    }

    private void saveRecents() {
        try {
            prefs.edit().putString(KEY_RECENT_MATCHES, gson.toJson(cachedRecents)).apply();
        } catch (Exception ignored) {
        }
    }

    public synchronized List<MatchItem> getRecentMatches() {
        return new ArrayList<>(cachedRecents);
    }

    public synchronized void addRecentMatch(MatchItem item) {
        if (item == null) return;
        String key = item.getUniqueKey();
        for (int i = 0; i < cachedRecents.size(); i++) {
            if (key.equals(cachedRecents.get(i).getUniqueKey())) {
                cachedRecents.remove(i);
                break;
            }
        }
        cachedRecents.add(0, item);
        while (cachedRecents.size() > MAX_RECENT_ITEMS) {
            cachedRecents.remove(cachedRecents.size() - 1);
        }
        saveRecents();
    }

    public synchronized void clearRecentMatches() {
        cachedRecents.clear();
        saveRecents();
    }
}
