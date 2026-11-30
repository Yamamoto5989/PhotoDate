package jp.yamamoto5989.photodate;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.ProgressDialog;
import android.content.ContentResolver;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentSender;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public class MainActivity extends Activity {
    private static final int REQ_PERMISSION = 1, REQ_PICK = 2, REQ_WRITE_ALL = 3, REQ_WRITE_ONE = 4, REQ_PREVIEW = 5;

    /** 保存処理の進行状況 */
    private static final class Job {
        long[] ids;
        boolean overwrite;
        Settings settings;
        int index, saved, reduced, failed;
        final StringBuilder errors = new StringBuilder();
        volatile boolean cancelled;
    }

    private final Handler handler = new Handler();
    /** 一覧で選んだ画像 */
    private long[] picked;
    /** プレビューでチェックした、保存する画像 */
    private long[] selected;
    private Job job;
    private ProgressDialog progress;
    private boolean destroyed;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = Ui.column(this);
        root.setGravity(Gravity.CENTER);
        int pad = Ui.dp(this, 32);
        root.setPadding(pad, pad, pad, pad);

        Button pick = Ui.button(this, "画像を選択");
        pick.setTextSize(20);
        pick.setMinimumHeight(Ui.dp(this, 72));
        pick.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (job != null) {
                    // 中止直後は処理中の 1 枚が終わるまで待つ
                    Toast.makeText(MainActivity.this, "保存処理の終了を待っています", Toast.LENGTH_SHORT).show();
                    return;
                }
                picked = null;
                if (Compat.canReadImages(MainActivity.this)) openPicker();
                else Compat.requestStorage(MainActivity.this, REQ_PERMISSION);
            }
        });
        root.addView(pick, Ui.wide());

        Button settings = Ui.button(this, "設定");
        settings.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        });
        root.addView(settings, Ui.wide());

        TextView note = Ui.text(this, "選んだ画像に撮影日時を入れて保存します。\n撮影日時がない画像は、端末に記録された日時を使います。", 13);
        note.setPadding(0, pad / 2, 0, 0);
        note.setGravity(Gravity.CENTER);
        root.addView(note, Ui.wide());
        setContentView(root);

        if (state != null) {
            picked = state.getLongArray("picked");
            selected = state.getLongArray("selected");
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putLongArray("picked", picked);
        out.putLongArray("selected", selected);
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (job != null) job.cancelled = true;
        dismissProgress();
        super.onDestroy();
    }

    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (code != REQ_PERMISSION || permissions.length == 0) return;
        if (Compat.canReadImages(this)) openPicker();
        else message("権限が必要です", "画像を読み込む権限がありません。端末の設定でこのアプリの写真(ストレージ)の権限を許可してください。");
    }

    private void openPicker() {
        Intent i = new Intent(this, PickerActivity.class);
        if (picked != null) i.putExtra(PickerActivity.EXTRA_IDS, picked);
        startActivityForResult(i, REQ_PICK);
    }

    private void openPreview(long[] checked) {
        Intent i = new Intent(this, PreviewActivity.class);
        i.putExtra(PreviewActivity.EXTRA_IDS, picked);
        if (checked != null) i.putExtra(PreviewActivity.EXTRA_CHECKED, checked);
        startActivityForResult(i, REQ_PREVIEW);
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (code == REQ_PICK) {
            if (result == RESULT_OK && data != null) {
                picked = data.getLongArrayExtra(PickerActivity.EXTRA_IDS);
                if (picked != null && picked.length > 0) openPreview(null);
            }
        } else if (code == REQ_PREVIEW) {
            if (result == RESULT_OK && data != null) {
                selected = data.getLongArrayExtra(PreviewActivity.EXTRA_CHECKED);
                if (selected != null && selected.length > 0) askSaveMode();
            } else {
                openPicker(); // プレビューから戻ったら選び直せる
            }
        } else if (code == REQ_WRITE_ALL) {
            if (result == RESULT_OK && selected != null) start(selected, true);
            else message("上書き保存", "上書きが許可されなかったため、何も変更していません。");
        } else if (code == REQ_WRITE_ONE && job != null) {
            if (result != RESULT_OK) {
                fail(job, "上書きが許可されませんでした");
                job.index++;
            }
            runJob(job);
        }
    }

    private void askSaveMode() {
        new AlertDialog.Builder(this)
                .setTitle(selected.length + "枚の保存方法")
                .setMessage("コピーして保存: 元画像を残し、" + ImageSaver.FOLDER + " に保存します。\n\n"
                        + "上書き保存: 元画像を置き換えます。元に戻せません。")
                .setPositiveButton("コピーして保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        start(selected, false);
                    }
                })
                .setNeutralButton("上書き保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        requestOverwrite();
                    }
                })
                .setNegativeButton("戻る", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        openPreview(selected);
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    public void onCancel(DialogInterface d) {
                        openPreview(selected);
                    }
                })
                .show();
    }

    /** Android 11 以降はまとめて書き込み許可をもらう */
    private void requestOverwrite() {
        if (Compat.SDK < 30) {
            start(selected, true);
            return;
        }
        if (selected.length > 2000) {
            message("上書き保存", "上書き保存は一度に2000枚までです。");
            return;
        }
        try {
            List<Uri> uris = new ArrayList<Uri>();
            for (long id : selected) uris.add(ImageSaver.uriFor(id));
            PendingIntent pi = (PendingIntent) Compat.call(Class.forName("android.provider.MediaStore"), null,
                    "createWriteRequest", new Class<?>[]{ContentResolver.class, Collection.class},
                    getContentResolver(), uris);
            Object sender = Compat.call(PendingIntent.class, pi, "getIntentSender", new Class<?>[0]);
            startSender((IntentSender) sender, REQ_WRITE_ALL);
        } catch (Exception e) {
            message("上書き保存", "許可の要求に失敗しました: " + e.getMessage());
        }
    }

    private void startSender(IntentSender sender, int code) throws Exception {
        Compat.call(Activity.class, this, "startIntentSenderForResult",
                new Class<?>[]{IntentSender.class, int.class, Intent.class, int.class, int.class, int.class},
                sender, code, null, 0, 0, 0);
    }

    private void start(long[] ids, boolean overwrite) {
        Job j = new Job();
        j.ids = ids;
        j.overwrite = overwrite;
        j.settings = Settings.load(this);
        job = j;
        runJob(j);
    }

    private void runJob(final Job j) {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        dismissProgress();
        progress = new ProgressDialog(this);
        progress.setTitle("保存しています");
        progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progress.setMax(j.ids.length);
        progress.setProgress(j.index);
        progress.setCancelable(false);
        progress.setButton("中止", new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) {
                j.cancelled = true;
            }
        });
        progress.show();

        new Thread() {
            @Override
            public void run() {
                while (j.index < j.ids.length && !j.cancelled) {
                    try {
                        ImageSaver.Result r = ImageSaver.process(getApplicationContext(), j.ids[j.index],
                                j.overwrite, j.settings);
                        j.saved++;
                        if (r.reduced) j.reduced++;
                    } catch (final SecurityException e) {
                        if (Compat.SDK == 29 && j.overwrite
                                && "android.app.RecoverableSecurityException".equals(e.getClass().getName())) {
                            handler.post(new Runnable() {
                                public void run() {
                                    askOne(j, e);
                                }
                            });
                            return;
                        }
                        fail(j, "書き込み権限がありません");
                    } catch (Throwable e) {
                        fail(j, e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
                    }
                    j.index++;
                    handler.post(new Runnable() {
                        public void run() {
                            if (progress != null) progress.setProgress(j.index);
                        }
                    });
                }
                handler.post(new Runnable() {
                    public void run() {
                        finishJob(j);
                    }
                });
            }
        }.start();
    }

    /** Android 10: 画像ごとに上書き許可を求める */
    private void askOne(Job j, SecurityException e) {
        if (destroyed || isFinishing()) return;
        dismissProgress();
        try {
            Object action = Compat.call(e.getClass(), e, "getUserAction", new Class<?>[0]);
            Object pi = Compat.call(action.getClass(), action, "getActionIntent", new Class<?>[0]);
            Object sender = Compat.call(PendingIntent.class, pi, "getIntentSender", new Class<?>[0]);
            startSender((IntentSender) sender, REQ_WRITE_ONE);
        } catch (Exception x) {
            fail(j, "許可の要求に失敗しました");
            j.index++;
            runJob(j);
        }
    }

    private static void fail(Job j, String reason) {
        j.failed++;
        if (j.failed <= 5) j.errors.append("\n・").append(j.index + 1).append("枚目: ").append(reason);
    }

    private void finishJob(Job j) {
        if (destroyed || isFinishing()) return;
        dismissProgress();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        job = null;
        StringBuilder m = new StringBuilder();
        m.append(j.saved).append("枚を").append(j.overwrite ? "上書き保存しました。" : "保存しました。");
        if (!j.overwrite && j.saved > 0) m.append("\n保存先: ").append(ImageSaver.FOLDER);
        if (j.cancelled) m.append("\n途中で中止しました。");
        if (j.reduced > 0) m.append("\nメモリ不足のため").append(j.reduced).append("枚は縮小して保存しました。");
        if (Compat.SDK >= 29 && j.saved > 0 && !Compat.granted(this, "ACCESS_MEDIA_LOCATION")) {
            m.append("\n位置情報の権限がないため、保存した画像に位置情報は引き継がれません。");
        }
        if (j.failed > 0) m.append("\n\n失敗: ").append(j.failed).append("枚").append(j.errors);
        message("完了", m.toString());
    }

    private void dismissProgress() {
        if (progress != null) {
            try {
                progress.dismiss();
            } catch (RuntimeException ignored) {
            }
            progress = null;
        }
    }

    private void message(String title, String text) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(text).setPositiveButton("OK", null).show();
    }
}
