package jp.yamamoto5989.photodate;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;

/** 日時の描画(プレビューと保存で共通) */
final class Stamp {
    private static Typeface font;

    static synchronized Typeface font(Context c) {
        if (font == null) font = Typeface.createFromAsset(c.getAssets(), "NotoSans-Regular.ttf");
        return font;
    }

    /**
     * @param rawW,rawH   描画先の画素サイズ
     * @param orientation Exif の向き (1〜8)
     * @param scale       設定の px 値に掛ける倍率(縮小時・プレビュー用)
     */
    static void draw(Context c, Canvas canvas, int rawW, int rawH, int orientation, String text,
                     Settings s, float scale) {
        int w = orientation >= 5 ? rawH : rawW;
        int h = orientation >= 5 ? rawW : rawH;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        p.setTypeface(font(c));
        p.setColor(s.color);
        // % 指定のときは出力画像そのものの大きさが基準なので、scale は使わない
        float size = s.percent ? Math.min(w, h) * s.sizePct / 100f : s.size * scale;
        size = Math.max(1f, size);
        float mx = Math.min(s.percent ? w * s.marginXPct / 100f : s.marginX * scale, w * 0.45f);
        float my = Math.min(s.percent ? h * s.marginYPct / 100f : s.marginY * scale, h * 0.45f);
        p.setTextSize(size);
        Rect ink = new Rect();
        p.getTextBounds(text, 0, text.length(), ink);
        // 画像からはみ出す場合は収まる大きさまで縮める
        float fit = Math.min((w - mx * 2) / Math.max(1, ink.width()), (h - my * 2) / Math.max(1, ink.height()));
        if (fit < 1f) {
            p.setTextSize(Math.max(1f, size * fit * 0.99f));
            p.getTextBounds(text, 0, text.length(), ink);
        }
        boolean left = s.position == Settings.BOTTOM_LEFT || s.position == Settings.TOP_LEFT;
        boolean top = s.position == Settings.TOP_RIGHT || s.position == Settings.TOP_LEFT;
        // 角から文字の見た目の端までがちょうど指定 px になる位置
        float x = left ? mx - ink.left : w - mx - ink.right;
        float y = top ? my - ink.top : h - my - ink.bottom;
        Matrix m = new Matrix();
        m.setValues(Exif.displayToRaw(orientation, rawW, rawH));
        canvas.save();
        canvas.concat(m);
        canvas.drawText(text, x, y, p);
        canvas.restore();
    }
}
