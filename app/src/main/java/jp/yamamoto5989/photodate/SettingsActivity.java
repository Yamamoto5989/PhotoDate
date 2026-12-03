package jp.yamamoto5989.photodate;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;

public class SettingsActivity extends Activity {
    private static final int[] PRESETS = {0xFFFFFFFF, 0xFF000000, 0xFFFF9500, 0xFFFFE000,
            0xFFFF3B30, 0xFF34C759, 0xFF1E90FF};
    private static final int PREVIEW_W = 4000, PREVIEW_H = 3000;

    private Settings s;
    private View preview;
    private boolean updating;
    private EditText hex;
    private final SeekBar[] rgb = new SeekBar[3];

    private interface FloatSetter {
        void set(float v);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        s = Settings.load(this);
        build();
    }

    private void build() {
        LinearLayout root = Ui.column(this);

        // プレビューは常に見えるよう上部に固定
        preview = new View(this) {
            @Override
            protected void onMeasure(int ws, int hs) {
                int w = MeasureSpec.getSize(ws);
                int max = getResources().getDisplayMetrics().heightPixels * 3 / 10;
                int h = Math.min(w * PREVIEW_H / PREVIEW_W, max);
                setMeasuredDimension(w, h);
            }

            @Override
            protected void onDraw(Canvas c) {
                float scale = Math.min(getWidth() / (float) PREVIEW_W, getHeight() / (float) PREVIEW_H);
                int w = (int) (PREVIEW_W * scale), h = (int) (PREVIEW_H * scale);
                c.translate((getWidth() - w) / 2, 0);
                c.clipRect(0, 0, w, h);
                c.drawColor(0xFF6F93B0);
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setColor(0xFF4C6B4A);
                c.drawCircle(w * 0.3f, h * 1.35f, w * 0.5f, p);
                p.setColor(0xFF34503A);
                c.drawCircle(w * 0.85f, h * 1.5f, w * 0.55f, p);
                Stamp.draw(SettingsActivity.this, c, w, h, 1, "2026/01/23 12:34:56", s, scale);
            }
        };
        root.addView(preview, Ui.wide());
        TextView hint = Ui.text(this, "プレビュー: 4000×3000 の写真の場合", 12);
        hint.setGravity(Gravity.CENTER);
        root.addView(hint, Ui.wide());

        LinearLayout form = Ui.column(this);
        int pad = Ui.dp(this, 16);
        form.setPadding(pad, 0, pad, pad);

        heading(form, "文字色");
        LinearLayout swatches = new LinearLayout(this);
        for (final int color : PRESETS) {
            View v = new View(this) {
                @Override
                protected void onDraw(Canvas c) {
                    c.drawColor(0xFF888888);
                    int b = Ui.dp(getContext(), 2);
                    c.clipRect(b, b, getWidth() - b, getHeight() - b);
                    c.drawColor(color);
                }
            };
            v.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) {
                    setColor(color, null);
                }
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1);
            p.setMargins(Ui.dp(this, 3), 0, Ui.dp(this, 3), 0);
            swatches.addView(v, p);
        }
        form.addView(swatches, Ui.wide());

        String[] names = {"赤", "緑", "青"};
        for (int i = 0; i < 3; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(Ui.text(this, names[i], 14));
            rgb[i] = new SeekBar(this);
            rgb[i].setMax(255);
            rgb[i].setPadding(pad, Ui.dp(this, 10), pad, Ui.dp(this, 10));
            rgb[i].setOnSeekBarChangeListener(new Seek() {
                public void onProgressChanged(SeekBar bar, int v, boolean user) {
                    if (user) {
                        setColor(0xFF000000 | rgb[0].getProgress() << 16 | rgb[1].getProgress() << 8
                                | rgb[2].getProgress(), null);
                    }
                }
            });
            row.addView(rgb[i], Ui.weighted());
            form.addView(row, Ui.wide());
        }
        LinearLayout hexRow = new LinearLayout(this);
        hexRow.setGravity(Gravity.CENTER_VERTICAL);
        hexRow.addView(Ui.text(this, "カラーコード #", 14));
        hex = new EditText(this);
        hex.setSingleLine(true);
        hex.setInputType(InputType.TYPE_CLASS_TEXT);
        hex.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        hex.addTextChangedListener(new Watcher() {
            public void afterTextChanged(Editable e) {
                if (updating || e.length() != 6) return;
                try {
                    setColor(0xFF000000 | Integer.parseInt(e.toString(), 16), hex);
                } catch (NumberFormatException ignored) {
                }
            }
        });
        hexRow.addView(hex, Ui.weighted());
        form.addView(hexRow, Ui.wide());
        setColor(s.color, null);

        heading(form, "サイズと距離の単位");
        RadioGroup unit = new RadioGroup(this);
        unit.setOrientation(LinearLayout.HORIZONTAL);
        String[] unitNames = {"ピクセル (px)", "パーセント (%)"};
        for (int i = 0; i < 2; i++) {
            RadioButton b = new RadioButton(this);
            b.setText(unitNames[i]);
            b.setId(200 + i);
            unit.addView(b);
        }
        unit.check(s.percent ? 201 : 200);
        unit.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            public void onCheckedChanged(RadioGroup g, int id) {
                boolean p = id == 201;
                if (p != s.percent) {
                    s.percent = p;
                    s.save(SettingsActivity.this);
                    build();
                }
            }
        });
        form.addView(unit, Ui.wide());
        if (s.percent) {
            TextView note = Ui.text(this, "文字サイズは画像の短辺、距離は横が幅・縦が高さに対する割合です", 12);
            form.addView(note, Ui.wide());
        }

        if (s.percent) {
            number(form, "文字サイズ (%)", s.sizePct, Settings.MIN_SIZE_PCT, Settings.MAX_SIZE_PCT, 20f, 0.1f,
                    new FloatSetter() {
                        public void set(float v) {
                            s.sizePct = v;
                        }
                    });
        } else {
            number(form, "文字サイズ (px)", s.size, Settings.MIN_SIZE, Settings.MAX_SIZE, 600f, 1f,
                    new FloatSetter() {
                        public void set(float v) {
                            s.size = Math.round(v);
                        }
                    });
        }

        heading(form, "位置");
        RadioGroup group = new RadioGroup(this);
        String[] positions = {"右下", "左下", "右上", "左上"};
        for (int i = 0; i < positions.length; i++) {
            RadioButton b = new RadioButton(this);
            b.setText(positions[i]);
            b.setId(100 + i);
            group.addView(b);
        }
        group.check(100 + s.position);
        group.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            public void onCheckedChanged(RadioGroup g, int id) {
                if (id >= 100) {
                    s.position = id - 100;
                    changed();
                }
            }
        });
        form.addView(group, Ui.wide());

        if (s.percent) {
            number(form, "角からの横方向の距離 (%)", s.marginXPct, 0f, Settings.MAX_MARGIN_PCT, 20f, 0.1f,
                    new FloatSetter() {
                        public void set(float v) {
                            s.marginXPct = v;
                        }
                    });
            number(form, "角からの縦方向の距離 (%)", s.marginYPct, 0f, Settings.MAX_MARGIN_PCT, 20f, 0.1f,
                    new FloatSetter() {
                        public void set(float v) {
                            s.marginYPct = v;
                        }
                    });
        } else {
            number(form, "角からの横方向の距離 (px)", s.marginX, 0f, Settings.MAX_MARGIN, 1000f, 1f,
                    new FloatSetter() {
                        public void set(float v) {
                            s.marginX = Math.round(v);
                        }
                    });
            number(form, "角からの縦方向の距離 (px)", s.marginY, 0f, Settings.MAX_MARGIN, 1000f, 1f,
                    new FloatSetter() {
                        public void set(float v) {
                            s.marginY = Math.round(v);
                        }
                    });
        }

        View reset = Ui.button(this, "初期設定に戻す");
        reset.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                s = new Settings();
                s.save(SettingsActivity.this);
                build();
            }
        });
        form.addView(reset, Ui.wide());

        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.FILL_PARENT, 0, 1));
        setContentView(root);
    }

    private void heading(LinearLayout parent, String text) {
        TextView t = Ui.text(this, text, 17);
        t.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 6));
        parent.addView(t, Ui.wide());
    }

    /** 数値入力欄とスライダー。入力欄ではスライダーより大きい値も指定できる */
    private void number(LinearLayout parent, String title, float value, final float min, final float max,
                        final float sliderMax, final float step, final FloatSetter setter) {
        heading(parent, title);
        final boolean whole = step >= 1f;
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final SeekBar bar = new SeekBar(this);
        bar.setMax(Math.round((sliderMax - min) / step));
        bar.setProgress(Math.round((Math.min(value, sliderMax) - min) / step));
        bar.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        final EditText edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setInputType(whole ? InputType.TYPE_CLASS_NUMBER
                : InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        edit.setText(format(value, whole));
        edit.setGravity(Gravity.RIGHT);
        final boolean[] syncing = {false};
        bar.setOnSeekBarChangeListener(new Seek() {
            public void onProgressChanged(SeekBar b, int p, boolean user) {
                if (!user) return;
                float v = whole ? p * step + min : Math.round((p * step + min) * 10f) / 10f;
                syncing[0] = true;
                edit.setText(format(v, whole));
                syncing[0] = false;
                setter.set(v);
                changed();
            }
        });
        edit.addTextChangedListener(new Watcher() {
            public void afterTextChanged(Editable e) {
                if (syncing[0]) return;
                try {
                    float v = Float.parseFloat(e.toString());
                    if (v < min) return;
                    v = Math.min(v, max);
                    bar.setProgress(Math.round((Math.min(v, sliderMax) - min) / step));
                    setter.set(v);
                    changed();
                } catch (NumberFormatException ignored) {
                }
            }
        });
        row.addView(bar, Ui.weighted());
        row.addView(edit, new LinearLayout.LayoutParams(Ui.dp(this, 88), ViewGroup.LayoutParams.WRAP_CONTENT));
        parent.addView(row, Ui.wide());
    }

    private static String format(float v, boolean whole) {
        return whole ? String.valueOf(Math.round(v)) : String.format(Locale.US, "%.1f", v);
    }

    private void setColor(int color, View source) {
        s.color = color;
        updating = true;
        for (int i = 0; i < 3; i++) rgb[i].setProgress(color >> (16 - i * 8) & 255);
        if (source != hex) hex.setText(String.format(Locale.US, "%06X", color & 0xFFFFFF));
        updating = false;
        changed();
    }

    private void changed() {
        s.save(this);
        preview.invalidate();
    }

    private abstract static class Seek implements SeekBar.OnSeekBarChangeListener {
        public void onStartTrackingTouch(SeekBar b) {
        }

        public void onStopTrackingTouch(SeekBar b) {
        }
    }

    private abstract static class Watcher implements TextWatcher {
        public void beforeTextChanged(CharSequence s, int a, int b, int c) {
        }

        public void onTextChanged(CharSequence s, int a, int b, int c) {
        }
    }
}
