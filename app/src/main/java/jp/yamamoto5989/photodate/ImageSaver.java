package jp.yamamoto5989.photodate;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 1 枚の画像に日時を入れて保存する */
final class ImageSaver {
    static final String FOLDER = "Pictures/PhotoDate";
    private static final int JPEG = 0, PNG = 1, WEBP = 2, OTHER_PHOTO = 3, OTHER_GRAPHIC = 4;

    static final class Result {
        boolean reduced;
    }

    static final class Info {
        String path, name;
        long taken, modified;
    }

    static Uri uriFor(long id) {
        return Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, String.valueOf(id));
    }

    static synchronized Result process(Context c, long id, boolean overwrite, Settings s) throws Exception {
        Uri uri = uriFor(id);
        Info info = query(c, uri);
        File src = new File(c.getCacheDir(), "src.tmp");
        File raw = new File(c.getCacheDir(), "raw.tmp");
        File out = new File(c.getCacheDir(), "out.tmp");
        boolean keepSrc = false;
        try {
            copy(openOriginal(c, uri), new FileOutputStream(src));
            Format f = detect(src);
            if (overwrite) {
                if (f.animated) throw new IOException("アニメーション画像は上書きできません");
                if (f.type > WEBP || (f.type == WEBP && Compat.SDK < 14)) {
                    throw new IOException("この形式は上書きできません(コピーして保存してください)");
                }
            }
            Meta meta = readMeta(src, f, info);
            Exif exif = meta.exif;
            String text = meta.text;
            long time = meta.time;

            int outType = f.type;
            if (f.type == OTHER_PHOTO) outType = JPEG;
            if (f.type == OTHER_GRAPHIC || (f.type == WEBP && Compat.SDK < 14)) outType = PNG;

            // 上書きでは画質を落とさない。コピーはメモリ不足なら縮小して保存する
            Result result = new Result();
            int sample = 1;
            while (true) {
                try {
                    render(c, src, outType == JPEG ? raw : out, outType, exif.orientation, text, s, sample);
                    break;
                } catch (OutOfMemoryError e) {
                    System.gc();
                    if (overwrite || sample >= 8) throw new IOException("画像が大きすぎてメモリが足りません");
                    sample *= 2;
                    result.reduced = true;
                }
            }
            if (outType == JPEG) {
                boolean hasIcc;
                InputStream in = new BufferedInputStream(new FileInputStream(raw));
                try {
                    hasIcc = !Exif.read(in).icc.isEmpty();
                } finally {
                    in.close();
                }
                int nw = 0, nh = 0;
                if (sample > 1) {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeFile(raw.getPath(), o);
                    nw = o.outWidth;
                    nh = o.outHeight;
                }
                in = new BufferedInputStream(new FileInputStream(raw));
                OutputStream os = new FileOutputStream(out);
                try {
                    exif.writeMerged(in, hasIcc, os, nw, nh);
                } finally {
                    in.close();
                    os.close();
                }
            }

            if (overwrite) {
                try {
                    overwrite(c, uri, info, out);
                } catch (SecurityException e) {
                    throw e; // 書き込み前に拒否された(許可を求める)
                } catch (Exception e) {
                    try {
                        overwrite(c, uri, info, src); // 元に戻す
                    } catch (Exception restore) {
                        keepSrc = true;
                        File backup = new File(c.getFilesDir(), "backup_" + id);
                        src.renameTo(backup);
                        throw new IOException("書き込みと復元に失敗しました。元画像はアプリ内に退避しています: " + e.getMessage());
                    }
                    throw e;
                }
            } else {
                saveCopy(c, info, outType, out, time);
            }
            return result;
        } finally {
            if (!keepSrc) src.delete();
            raw.delete();
            out.delete();
        }
    }

    private static final class Meta {
        Exif exif = new Exif();
        String text;
        long time;
        boolean fromExif;
    }

    /** 入れる日時と画像の向き(保存とプレビューで共通) */
    private static Meta readMeta(File src, Format f, Info info) throws IOException {
        Meta m = new Meta();
        if (f.type == JPEG) {
            InputStream in = new BufferedInputStream(new FileInputStream(src));
            try {
                m.exif = Exif.read(in);
            } finally {
                in.close();
            }
        }
        m.text = m.exif.dateTime;
        m.time = info.taken > 0 ? info.taken : info.modified * 1000L;
        if (m.time <= 0) m.time = System.currentTimeMillis();
        SimpleDateFormat format = new SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.US);
        if (m.text == null) {
            m.text = format.format(new Date(m.time));
        } else {
            m.fromExif = true;
            try {
                m.time = format.parse(m.text).getTime();
            } catch (java.text.ParseException ignored) {
            }
        }
        return m;
    }

    static final class Preview {
        /** 日時を入れ、正しい向きにした表示用画像 */
        Bitmap bitmap;
        String name, text;
        boolean fromExif;
    }

    /** 保存せずに、仕上がりの縮小画像を作る。maxSide は長辺の目安 */
    static synchronized Preview preview(Context c, long id, Settings s, int maxSide) throws Exception {
        Uri uri = uriFor(id);
        Info info = query(c, uri);
        File src = new File(c.getCacheDir(), "preview.tmp");
        try {
            copy(openOriginal(c, uri), new FileOutputStream(src));
            Meta meta = readMeta(src, detect(src), info);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(src.getPath(), o);
            int fullW = o.outWidth, fullH = o.outHeight;
            if (fullW <= 0 || fullH <= 0) throw new IOException("画像を読み込めません");
            int sample = 1;
            while (Math.max(fullW, fullH) / sample > maxSide) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap b = BitmapFactory.decodeFile(src.getPath(), o);
            if (b == null) throw new IOException("画像を読み込めません");
            if (!b.isMutable() || b.getConfig() != Bitmap.Config.ARGB_8888) {
                Bitmap m = b.copy(Bitmap.Config.ARGB_8888, true);
                b.recycle();
                if (m == null) throw new OutOfMemoryError();
                b = m;
            }
            // 原寸と同じ配置で描いてから縮小するので、保存結果と位置・大きさの比率が一致する
            Canvas canvas = new Canvas(b);
            canvas.scale(b.getWidth() / (float) fullW, b.getHeight() / (float) fullH);
            int orientation = meta.exif.orientation;
            Stamp.draw(c, canvas, fullW, fullH, orientation, meta.text, s, 1f);
            if (orientation != 1) {
                Matrix toRaw = new Matrix();
                toRaw.setValues(Exif.displayToRaw(orientation, b.getWidth(), b.getHeight()));
                Matrix toDisplay = new Matrix();
                toRaw.invert(toDisplay);
                Bitmap turned = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), toDisplay, true);
                if (turned != b) b.recycle();
                b = turned;
            }
            Preview p = new Preview();
            p.bitmap = b;
            p.name = info.name;
            p.text = meta.text;
            p.fromExif = meta.fromExif;
            return p;
        } finally {
            src.delete();
        }
    }

    private static void render(Context c, File src, File dst, int type, int orientation, String text,
                               Settings s, int sample) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        if (Compat.SDK >= 11) BitmapFactory.Options.class.getField("inMutable").setBoolean(o, true);
        Bitmap b = BitmapFactory.decodeFile(src.getPath(), o);
        if (b == null) throw new IOException("画像を読み込めません");
        try {
            if (!b.isMutable() || b.getConfig() != Bitmap.Config.ARGB_8888) {
                Bitmap m = b.copy(Bitmap.Config.ARGB_8888, true);
                if (m == null) throw new OutOfMemoryError();
                b.recycle();
                b = m;
            }
            Stamp.draw(c, new Canvas(b), b.getWidth(), b.getHeight(), orientation, text, s, 1f / sample);
            Bitmap.CompressFormat format = type == JPEG ? Bitmap.CompressFormat.JPEG
                    : type == PNG ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.valueOf("WEBP");
            OutputStream os = new FileOutputStream(dst);
            try {
                if (!b.compress(format, 95, os)) throw new IOException("画像の書き出しに失敗しました");
            } finally {
                os.close();
            }
        } finally {
            b.recycle();
        }
    }

    private static Info query(Context c, Uri uri) throws IOException {
        Cursor q = c.getContentResolver().query(uri, new String[]{"_data", "_display_name", "datetaken",
                "date_modified"}, null, null, null);
        try {
            if (q == null || !q.moveToFirst()) throw new IOException("画像が見つかりません");
            Info i = new Info();
            i.path = q.getString(0);
            i.name = q.getString(1);
            if (i.name == null && i.path != null) i.name = new File(i.path).getName();
            if (i.name == null) i.name = "image";
            i.taken = q.getLong(2);
            i.modified = q.getLong(3);
            return i;
        } finally {
            if (q != null) q.close();
        }
    }

    /** Android 10 以降は位置情報を含む元データを要求する */
    private static InputStream openOriginal(Context c, Uri uri) throws Exception {
        if (Compat.SDK >= 29 && Compat.granted(c, "ACCESS_MEDIA_LOCATION")) {
            try {
                Uri original = (Uri) Compat.call(MediaStore.class, null, "setRequireOriginal",
                        new Class<?>[]{Uri.class}, uri);
                return c.getContentResolver().openInputStream(original);
            } catch (Exception ignored) {
                // 通常の読み込みにフォールバック
            }
        }
        return c.getContentResolver().openInputStream(uri);
    }

    private static final class Format {
        int type;
        boolean animated;
    }

    private static Format detect(File file) throws IOException {
        byte[] h = new byte[4096];
        InputStream in = new FileInputStream(file);
        int n = 0;
        try {
            int r;
            while (n < h.length && (r = in.read(h, n, h.length - n)) > 0) n += r;
        } finally {
            in.close();
        }
        String s = new String(h, 0, n, "ISO-8859-1");
        Format f = new Format();
        if (s.startsWith("ÿØ")) f.type = JPEG;
        else if (s.startsWith("\u0089PNG")) {
            f.type = PNG;
            f.animated = s.indexOf("acTL") >= 0;
        } else if (s.startsWith("RIFF") && s.indexOf("WEBP") == 8) {
            f.type = WEBP;
            f.animated = s.indexOf("ANIM") >= 0;
        } else if (s.startsWith("GIF8")) {
            f.type = OTHER_GRAPHIC;
            f.animated = true;
        } else if (s.startsWith("BM")) f.type = OTHER_GRAPHIC;
        else f.type = OTHER_PHOTO;
        return f;
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        if (in == null || out == null) throw new IOException("ファイルを開けません");
        try {
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
        } finally {
            try {
                in.close();
            } finally {
                out.close();
            }
        }
    }

    private static void overwrite(Context c, Uri uri, Info info, File data) throws Exception {
        ContentResolver r = c.getContentResolver();
        OutputStream os;
        if (Compat.SDK >= 29) {
            os = (OutputStream) Compat.call(ContentResolver.class, r, "openOutputStream",
                    new Class<?>[]{Uri.class, String.class}, uri, "wt");
        } else {
            if (info.path == null || !new File(info.path).canWrite()) {
                throw new IOException("このファイルには書き込めません(SDカード等)。コピーして保存してください");
            }
            os = new FileOutputStream(info.path);
        }
        copy(new FileInputStream(data), os);
        if (Compat.SDK < 29) {
            try {
                ContentValues v = new ContentValues();
                v.put("_size", new File(info.path).length());
                v.put("date_modified", System.currentTimeMillis() / 1000);
                r.update(uri, v, null, null);
            } catch (Exception ignored) {
            }
            scan(c, info.path);
        }
    }

    private static void saveCopy(Context c, Info info, int type, File data, long time) throws Exception {
        String ext = type == JPEG ? ".jpg" : type == PNG ? ".png" : ".webp";
        String mime = type == JPEG ? "image/jpeg" : type == PNG ? "image/png" : "image/webp";
        int dot = info.name.lastIndexOf('.');
        String base = (dot > 0 ? info.name.substring(0, dot) : info.name) + "_date";
        ContentResolver r = c.getContentResolver();
        ContentValues v = new ContentValues();
        v.put("mime_type", mime);
        v.put("datetaken", time);
        if (Compat.SDK >= 29) {
            v.put("_display_name", base + ext);
            v.put("relative_path", FOLDER);
            v.put("is_pending", 1);
            Uri dst = r.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            if (dst == null) throw new IOException("保存先を作成できません");
            boolean ok = false;
            try {
                copy(new FileInputStream(data), r.openOutputStream(dst));
                ContentValues done = new ContentValues();
                done.put("is_pending", 0);
                r.update(dst, done, null, null);
                ok = true;
            } finally {
                if (!ok) r.delete(dst, null, null);
            }
        } else {
            if (!Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())) {
                throw new IOException("保存先のストレージが利用できません");
            }
            File dir = new File(Environment.getExternalStorageDirectory(), FOLDER);
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("保存先フォルダを作成できません");
            File dst = new File(dir, base + ext);
            for (int i = 2; dst.exists(); i++) dst = new File(dir, base + "_" + i + ext);
            boolean ok = false;
            try {
                copy(new FileInputStream(data), new FileOutputStream(dst));
                ok = true;
            } finally {
                if (!ok) dst.delete();
            }
            v.put("_data", dst.getAbsolutePath());
            v.put("_display_name", dst.getName());
            v.put("title", base);
            v.put("_size", dst.length());
            v.put("date_modified", System.currentTimeMillis() / 1000);
            try {
                r.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            } catch (Exception ignored) {
                // 登録は下のスキャンに任せる
            }
            scan(c, dst.getAbsolutePath());
        }
    }

    private static void scan(Context c, String path) {
        if (Compat.SDK < 8) return;
        try {
            Class<?> cls = Class.forName("android.media.MediaScannerConnection");
            Class<?> listener = Class.forName("android.media.MediaScannerConnection$OnScanCompletedListener");
            Compat.call(cls, null, "scanFile",
                    new Class<?>[]{Context.class, String[].class, String[].class, listener},
                    c.getApplicationContext(), new String[]{path}, null, null);
        } catch (Exception ignored) {
        }
    }
}
