package jp.yamamoto5989.photodate;

import android.content.Context;
import android.content.SharedPreferences;

final class Settings {
    static final int BOTTOM_RIGHT = 0, BOTTOM_LEFT = 1, TOP_RIGHT = 2, TOP_LEFT = 3;
    static final int MIN_SIZE = 8, MAX_SIZE = 2000, MAX_MARGIN = 5000;

    int color = 0xFFFF9500;
    int size = 120;
    int position = BOTTOM_RIGHT;
    int marginX = 80;
    int marginY = 80;

    static Settings load(Context c) {
        SharedPreferences p = c.getSharedPreferences("settings", 0);
        Settings s = new Settings();
        s.color = p.getInt("color", s.color);
        s.size = p.getInt("size", s.size);
        s.position = p.getInt("position", s.position);
        s.marginX = p.getInt("marginX", s.marginX);
        s.marginY = p.getInt("marginY", s.marginY);
        return s;
    }

    void save(Context c) {
        SharedPreferences.Editor e = c.getSharedPreferences("settings", 0).edit();
        e.putInt("color", color);
        e.putInt("size", size);
        e.putInt("position", position);
        e.putInt("marginX", marginX);
        e.putInt("marginY", marginY);
        e.commit();
    }
}
