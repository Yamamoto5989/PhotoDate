package jp.yamamoto5989.photodate;

import android.content.Context;
import android.content.SharedPreferences;

final class Settings {
    static final int BOTTOM_RIGHT = 0, BOTTOM_LEFT = 1, TOP_RIGHT = 2, TOP_LEFT = 3;
    static final int MIN_SIZE = 8, MAX_SIZE = 2000, MAX_MARGIN = 5000;
    static final float MIN_SIZE_PCT = 0.5f, MAX_SIZE_PCT = 50f, MAX_MARGIN_PCT = 45f;

    int color = 0xFFFF9500;
    int size = 120;
    int position = BOTTOM_RIGHT;
    int marginX = 80;
    int marginY = 80;
    /** true: サイズと距離を画像に対する割合(%)で指定する */
    boolean percent = false;
    /** 文字サイズ: 画像の短辺に対する % */
    float sizePct = 4f;
    /** 角からの距離: 横は画像の幅、縦は画像の高さに対する % */
    float marginXPct = 2f;
    float marginYPct = 2f;

    static Settings load(Context c) {
        SharedPreferences p = c.getSharedPreferences("settings", 0);
        Settings s = new Settings();
        s.color = p.getInt("color", s.color);
        s.size = p.getInt("size", s.size);
        s.position = p.getInt("position", s.position);
        s.marginX = p.getInt("marginX", s.marginX);
        s.marginY = p.getInt("marginY", s.marginY);
        s.percent = p.getBoolean("percent", s.percent);
        s.sizePct = p.getFloat("sizePct", s.sizePct);
        s.marginXPct = p.getFloat("marginXPct", s.marginXPct);
        s.marginYPct = p.getFloat("marginYPct", s.marginYPct);
        return s;
    }

    void save(Context c) {
        SharedPreferences.Editor e = c.getSharedPreferences("settings", 0).edit();
        e.putInt("color", color);
        e.putInt("size", size);
        e.putInt("position", position);
        e.putInt("marginX", marginX);
        e.putInt("marginY", marginY);
        e.putBoolean("percent", percent);
        e.putFloat("sizePct", sizePct);
        e.putFloat("marginXPct", marginXPct);
        e.putFloat("marginYPct", marginYPct);
        e.commit();
    }
}
