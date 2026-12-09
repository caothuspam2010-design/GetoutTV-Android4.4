package com.linor.vn.getout.util;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.linor.vn.getout.model.MatchItem;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;

public class FavoritesManager {
    private static final String PREF_NAME = "getout_favorites_prefs";
    private static final String KEY_FAVORITES = "favorite_items_v1";

    private static FavoritesManager instance;
    private final SharedPreferences prefs;
    private final Gson gson = new Gson();
    private List<MatchItem> cachedFavorites;

    private FavoritesManager(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        loadFromPrefs();
    }

    public static synchronized FavoritesManager getInstance(Context context) {
        if (instance == null) {
            instance = new FavoritesManager(context);
        }
        return instance;
    }

    private void loadFromPrefs() {
        try {
            String json = prefs.getString(KEY_FAVORITES, "[]");
            Type listType = new TypeToken<ArrayList<MatchItem>>() {}.getType();
            List<MatchItem> parsed = gson.fromJson(json, listType);
            cachedFavorites = (parsed != null) ? parsed : new ArrayList<MatchItem>();
        } catch (Exception e) {
            cachedFavorites = new ArrayList<>();
        }
    }

    private void saveToPrefs() {
        try {
            String json = gson.toJson(cachedFavorites);
            prefs.edit().putString(KEY_FAVORITES, json).apply();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public synchronized List<MatchItem> getFavorites() {
        return new ArrayList<>(cachedFavorites);
    }

    public synchronized boolean isFavorite(MatchItem item) {
        if (item == null) return false;
        String key = item.getUniqueKey();
        for (MatchItem fav : cachedFavorites) {
            if (key.equals(fav.getUniqueKey())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Toggles favorite state. Returns true if added, false if removed.
     */
    public synchronized boolean toggleFavorite(MatchItem item) {
        if (item == null) return false;
        String key = item.getUniqueKey();
        for (int i = 0; i < cachedFavorites.size(); i++) {
            if (key.equals(cachedFavorites.get(i).getUniqueKey())) {
                cachedFavorites.remove(i);
                saveToPrefs();
                return false;
            }
        }
        cachedFavorites.add(0, item);
        saveToPrefs();
        return true;
    }
}
