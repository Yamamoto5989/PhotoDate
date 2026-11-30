package jp.yamamoto5989.photodate;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.LinkedHashSet;

/** 日時を入れた状態を 1 枚ずつ確認し、保存する画像を選ぶ */
public class PreviewActivity extends Activity {
    /** 確認する画像 */
    static final String EXTRA_IDS = "ids";
    /** 保存対象としてチェックされている画像(入力・出力) */
    static final String EXTRA_CHECKED = "checked";

    private final Handler handler = new Handler();
    private final LinkedHashSet<Long> checked = new LinkedHashSet<Long>();
    private long[] ids;
    private int index;
    private Settings settings;
    private ImageView image;
    private TextView info;
    private CheckBox check;
    private Button prev, next, all, save;
    private Bitmap shown;

    // 読み込みは 1 スレッドで、最後に要求された 1 枚だけを処理する
    private final Object lock = new Object();
    private int requested = -1;
    private volatile boolean alive = true;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ids = getIntent().getLongArrayExtra(EXTRA_IDS);
        if (ids == null || ids.length == 0) {
            finish();
            return;
        }
        long[] initial = state != null ? state.getLongArray(EXTRA_CHECKED)
                : getIntent().getLongArrayExtra(EXTRA_CHECKED);
        if (initial == null) initial = ids;
        for (long id : initial) checked.add(id);
        if (state != null) index = Math.max(0, Math.min(state.getInt("index"), ids.length - 1));
        settings = Settings.load(this);

        LinearLayout root = Ui.column(this);
        info = Ui.text(this, "", 13);
        info.setGravity(Gravity.CENTER);
        info.setLines(2);
        root.addView(info, Ui.wide());

        image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setBackgroundColor(0xFF222222);
        // 左右のスワイプで前後の画像へ
        image.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY;

            public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    downX = e.getX();
                    downY = e.getY();
                } else if (e.getAction() == MotionEvent.ACTION_UP) {
                    float dx = e.getX() - downX;
                    if (Math.abs(dx) > Ui.dp(PreviewActivity.this, 48) && Math.abs(dx) > Math.abs(e.getY() - downY)) {
                        move(dx < 0 ? 1 : -1);
                    }
                }
                return true;
            }
        });
        root.addView(image, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.FILL_PARENT, 0, 1));

        check = new CheckBox(this);
        check.setText("この画像を保存する");
        check.setTextSize(16);
        check.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (check.isChecked()) checked.add(ids[index]);
                else checked.remove(ids[index]);
                updateButtons();
            }
        });
        LinearLayout.LayoutParams center = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        center.gravity = Gravity.CENTER_HORIZONTAL;
        root.addView(check, center);

        LinearLayout row = new LinearLayout(this);
        prev = Ui.button(this, "◀ 前へ");
        prev.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                move(-1);
            }
        });
        row.addView(prev, Ui.weighted());
        all = Ui.button(this, "");
        all.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (checked.size() == ids.length) checked.clear();
                else for (long id : ids) checked.add(id);
                updateButtons();
            }
        });
        row.addView(all, Ui.weighted());
        next = Ui.button(this, "次へ ▶");
        next.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                move(1);
            }
        });
        row.addView(next, Ui.weighted());
        root.addView(row, Ui.wide());

        save = Ui.button(this, "");
        save.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                setResult(RESULT_OK, new Intent().putExtra(EXTRA_CHECKED, checkedIds()));
                finish();
            }
        });
        root.addView(save, Ui.wide());
        setContentView(root);

        startLoader();
        show();
    }

    /** 一覧の並び順 */
    private long[] checkedIds() {
        long[] result = new long[checked.size()];
        int n = 0;
        for (long id : ids) if (checked.contains(id)) result[n++] = id;
        return result;
    }

    /** 戻るボタン: チェック状態を呼び出し元に返す(onBackPressed は Android 2.0 以降) */
    @Override
    public void onBackPressed() {
        setResult(RESULT_CANCELED, new Intent().putExtra(EXTRA_CHECKED, checkedIds()));
        finish();
    }

    /** onBackPressed がない Android 1.x 用 */
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && Compat.SDK < 5) {
            onBackPressed();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void move(int step) {
        int to = index + step;
        if (to < 0 || to >= ids.length) return;
        index = to;
        show();
    }

    private void show() {
        setTitle("プレビュー  " + (index + 1) + " / " + ids.length);
        info.setText("読み込み中…");
        replace(null);
        updateButtons();
        synchronized (lock) {
            requested = index;
            lock.notifyAll();
        }
    }

    private void updateButtons() {
        check.setChecked(checked.contains(ids[index]));
        prev.setEnabled(index > 0);
        next.setEnabled(index < ids.length - 1);
        all.setText(checked.size() == ids.length ? "全解除" : "全選択");
        save.setText("チェックした画像を保存(" + checked.size() + "枚)");
        save.setEnabled(checked.size() > 0);
    }

    private void replace(Bitmap b) {
        image.setImageBitmap(b);
        if (shown != null && shown != b) shown.recycle();
        shown = b;
    }

    private void startLoader() {
        int w = getResources().getDisplayMetrics().widthPixels;
        int h = getResources().getDisplayMetrics().heightPixels;
        final int maxSide = Math.min(2048, Math.max(w, h));
        new Thread() {
            @Override
            public void run() {
                while (alive) {
                    final int target;
                    synchronized (lock) {
                        if (requested < 0) {
                            try {
                                lock.wait();
                            } catch (InterruptedException e) {
                                return;
                            }
                            continue;
                        }
                        target = requested;
                        requested = -1;
                    }
                    ImageSaver.Preview result = null;
                    String error = null;
                    try {
                        result = ImageSaver.preview(getApplicationContext(), ids[target], settings, maxSide);
                    } catch (OutOfMemoryError e) {
                        error = "メモリが足りません";
                    } catch (Throwable e) {
                        error = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    }
                    final ImageSaver.Preview p = result;
                    final String message = error;
                    handler.post(new Runnable() {
                        public void run() {
                            if (!alive || target != index) {
                                if (p != null) p.bitmap.recycle();
                                return;
                            }
                            if (p == null) {
                                info.setText("プレビューできません: " + message);
                                return;
                            }
                            // 同じ画像の結果が続けて届いた場合も入れ替えるだけでよい
                            info.setText(p.name + "\n" + p.text + (p.fromExif ? "(撮影日時)" : "(撮影日時なし・端末の記録)"));
                            replace(p.bitmap);
                        }
                    });
                }
            }
        }.start();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (ids == null) return;
        out.putLongArray(EXTRA_CHECKED, checkedIds());
        out.putInt("index", index);
    }

    @Override
    protected void onDestroy() {
        alive = false;
        synchronized (lock) {
            lock.notifyAll();
        }
        super.onDestroy();
    }
}
