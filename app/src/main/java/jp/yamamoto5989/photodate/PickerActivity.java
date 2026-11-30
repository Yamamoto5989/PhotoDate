package jp.yamamoto5989.photodate;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

/** 複数選択できる画像一覧。MediaStore の URI を使うので上書き保存ができる。 */
public class PickerActivity extends Activity {
    static final String EXTRA_IDS = "ids";

    private static final class Item {
        long id;
        int rotation;
    }

    private final List<Item> items = new ArrayList<Item>();
    private final LinkedHashSet<Long> selected = new LinkedHashSet<Long>();
    private final Handler handler = new Handler();
    private final LinkedList<Cell> queue = new LinkedList<Cell>();
    private int cellSize;
    private volatile boolean alive = true;
    private LinkedHashMap<Long, Bitmap> cache;
    private BaseAdapter adapter;
    private Button done, all;
    private TextView empty;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int width = getResources().getDisplayMetrics().widthPixels;
        final int columns = Math.max(3, width / Ui.dp(this, 112));
        cellSize = Math.max(1, width / columns);
        // サムネイルのキャッシュはヒープの 1/8 程度まで
        final int limit = (int) Math.max(24,
                Math.min(300, Runtime.getRuntime().maxMemory() / 8 / (cellSize * cellSize * 2L)));
        cache = new LinkedHashMap<Long, Bitmap>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, Bitmap> e) {
                return size() > limit;
            }
        };

        LinearLayout root = Ui.column(this);
        LinearLayout bar = new LinearLayout(this);
        all = Ui.button(this, "全選択");
        all.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (selected.size() == items.size()) selected.clear();
                else for (Item i : items) selected.add(i.id);
                update();
            }
        });
        bar.addView(all, Ui.weighted());
        if (Compat.partialAccess(this)) {
            Button more = Ui.button(this, "許可する写真を追加");
            more.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Compat.requestStorage(PickerActivity.this, 1);
                }
            });
            bar.addView(more, Ui.weighted());
        }
        root.addView(bar, Ui.wide());

        empty = Ui.text(this, "画像がありません", 16);
        empty.setGravity(Gravity.CENTER);
        empty.setVisibility(View.GONE);
        root.addView(empty, Ui.wide());

        GridView grid = new GridView(this);
        grid.setNumColumns(columns);
        adapter = new BaseAdapter() {
            public int getCount() {
                return items.size();
            }

            public Object getItem(int p) {
                return items.get(p);
            }

            public long getItemId(int p) {
                return items.get(p).id;
            }

            public View getView(int p, View old, ViewGroup parent) {
                Cell cell = old != null ? (Cell) old : new Cell(PickerActivity.this);
                cell.bind(items.get(p));
                return cell;
            }
        };
        grid.setAdapter(adapter);
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View v, int p, long id) {
                if (!selected.remove(id)) selected.add(id);
                update();
            }
        });
        root.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.FILL_PARENT, 0, 1));

        done = Ui.button(this, "");
        done.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                long[] ids = toArray();
                setResult(RESULT_OK, new Intent().putExtra(EXTRA_IDS, ids));
                finish();
            }
        });
        root.addView(done, Ui.wide());
        setContentView(root);

        long[] ids = state != null ? state.getLongArray(EXTRA_IDS) : getIntent().getLongArrayExtra(EXTRA_IDS);
        if (ids != null) for (long id : ids) selected.add(id);
        startLoader();
        load();
    }

    private long[] toArray() {
        long[] ids = new long[selected.size()];
        int n = 0;
        for (Long id : selected) ids[n++] = id;
        return ids;
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putLongArray(EXTRA_IDS, toArray());
    }

    @Override
    protected void onDestroy() {
        alive = false;
        synchronized (queue) {
            queue.notifyAll();
        }
        super.onDestroy();
    }

    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        synchronized (cache) {
            cache.clear();
        }
        load();
    }

    private void update() {
        done.setText("プレビュー(" + selected.size() + "枚)");
        done.setEnabled(selected.size() > 0);
        all.setText(items.size() > 0 && selected.size() == items.size() ? "全解除" : "全選択");
        adapter.notifyDataSetChanged();
    }

    private void load() {
        new Thread() {
            @Override
            public void run() {
                final List<Item> list = new ArrayList<Item>();
                try {
                    Cursor c = getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                            new String[]{"_id", "orientation"}, null, null, "date_modified DESC");
                    if (c != null) {
                        try {
                            while (c.moveToNext()) {
                                Item i = new Item();
                                i.id = c.getLong(0);
                                i.rotation = c.getInt(1);
                                list.add(i);
                            }
                        } finally {
                            c.close();
                        }
                    }
                } catch (RuntimeException ignored) {
                    // ストレージ未接続などは「画像がありません」になる
                }
                handler.post(new Runnable() {
                    public void run() {
                        items.clear();
                        items.addAll(list);
                        LinkedHashSet<Long> existing = new LinkedHashSet<Long>();
                        for (Item i : list) if (selected.contains(i.id)) existing.add(i.id);
                        selected.retainAll(existing);
                        empty.setVisibility(list.size() == 0 ? View.VISIBLE : View.GONE);
                        update();
                    }
                });
            }
        }.start();
    }

    /** 最後に表示されたセルから順に読み込む */
    private void startLoader() {
        Thread t = new Thread() {
            @Override
            public void run() {
                while (alive) {
                    final Cell cell;
                    synchronized (queue) {
                        if (queue.size() == 0) {
                            try {
                                queue.wait();
                            } catch (InterruptedException e) {
                                return;
                            }
                            continue;
                        }
                        cell = queue.removeLast();
                    }
                    final Item item = cell.item;
                    Bitmap b = null;
                    try {
                        b = thumbnail(item);
                    } catch (Throwable ignored) {
                    }
                    if (b == null) continue;
                    synchronized (cache) {
                        cache.put(item.id, b);
                    }
                    final Bitmap shown = b;
                    handler.post(new Runnable() {
                        public void run() {
                            if (cell.item.id == item.id) cell.image.setImageBitmap(shown);
                        }
                    });
                }
            }
        };
        t.setPriority(Thread.NORM_PRIORITY - 1);
        t.start();
    }

    private Bitmap thumbnail(Item item) throws Exception {
        ContentResolver r = getContentResolver();
        Uri uri = ImageSaver.uriFor(item.id);
        if (Compat.SDK >= 29) {
            Class<?> size = Class.forName("android.util.Size");
            Object s = size.getConstructor(int.class, int.class).newInstance(cellSize, cellSize);
            return (Bitmap) Compat.call(ContentResolver.class, r, "loadThumbnail",
                    new Class<?>[]{Uri.class, size, Class.forName("android.os.CancellationSignal")}, uri, s, null);
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        InputStream in = r.openInputStream(uri);
        try {
            BitmapFactory.decodeStream(in, null, o);
        } finally {
            in.close();
        }
        int sample = 1;
        while (Math.min(o.outWidth, o.outHeight) / (sample * 2) >= cellSize) sample *= 2;
        o.inJustDecodeBounds = false;
        o.inSampleSize = sample;
        o.inPreferredConfig = Bitmap.Config.RGB_565;
        in = r.openInputStream(uri);
        Bitmap b;
        try {
            b = BitmapFactory.decodeStream(in, null, o);
        } finally {
            in.close();
        }
        if (b == null || item.rotation % 360 == 0) return b;
        Matrix m = new Matrix();
        m.postRotate(item.rotation);
        return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
    }

    /** 正方形のサムネイルと選択マーク */
    private final class Cell extends ViewGroup {
        final ImageView image;
        private final View mark;
        Item item;

        Cell(Context c) {
            super(c);
            image = new ImageView(c);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackgroundColor(0xFFCCCCCC);
            addView(image);
            mark = new View(c) {
                private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

                @Override
                protected void onDraw(Canvas canvas) {
                    boolean on = item != null && selected.contains(item.id);
                    int w = getWidth(), h = getHeight();
                    if (on) canvas.drawColor(0x66000000);
                    float r = Ui.dp(getContext(), 11), x = w - r * 1.5f, y = r * 1.5f;
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(on ? 0xFF1E5AA8 : 0x55000000);
                    canvas.drawCircle(x, y, r, p);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(Ui.dp(getContext(), 2));
                    p.setColor(0xFFFFFFFF);
                    canvas.drawCircle(x, y, r, p);
                    if (on) {
                        canvas.drawLine(x - r * 0.5f, y, x - r * 0.1f, y + r * 0.4f, p);
                        canvas.drawLine(x - r * 0.1f, y + r * 0.4f, x + r * 0.5f, y - r * 0.35f, p);
                    }
                }
            };
            addView(mark);
        }

        void bind(Item next) {
            mark.invalidate();
            Bitmap b;
            synchronized (cache) {
                b = cache.get(next.id);
            }
            boolean same = item != null && item.id == next.id;
            item = next;
            if (b != null) {
                image.setImageBitmap(b);
                return;
            }
            if (!same) image.setImageBitmap(null);
            synchronized (queue) {
                queue.remove(this);
                queue.add(this);
                queue.notifyAll();
            }
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int w = MeasureSpec.getSize(widthSpec);
            if (w == 0) w = cellSize;
            int exact = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY);
            image.measure(exact, exact);
            mark.measure(exact, exact);
            setMeasuredDimension(w, w);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int gap = Ui.dp(getContext(), 1);
            image.layout(gap, gap, r - l - gap, b - t - gap);
            mark.layout(0, 0, r - l, b - t);
        }
    }
}
