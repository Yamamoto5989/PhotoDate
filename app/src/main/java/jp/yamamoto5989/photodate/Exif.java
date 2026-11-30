package jp.yamamoto5989.photodate;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** JPEG の Exif 読み取りと引き継ぎ(純 Java なので全 Android バージョンで同じ動作)。 */
final class Exif {
    int orientation = 1;
    /** "yyyy/MM/dd HH:mm:ss"。撮影日時がなければ null */
    String dateTime;
    /** APP1 Exif セグメントの中身("Exif\0\0" から) */
    byte[] app1;
    final List<byte[]> icc = new ArrayList<byte[]>();

    static Exif read(InputStream raw) throws IOException {
        Exif e = new Exif();
        DataInputStream in = new DataInputStream(raw);
        try {
            if (in.readUnsignedShort() != 0xFFD8) return e;
            while (true) {
                int b = in.readUnsignedByte();
                if (b != 0xFF) break;
                int marker = in.readUnsignedByte();
                while (marker == 0xFF) marker = in.readUnsignedByte();
                if (marker == 0xDA || marker == 0xD9) break;
                if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) continue;
                int len = in.readUnsignedShort() - 2;
                if (len < 0) break;
                byte[] data = new byte[len];
                in.readFully(data);
                if (marker == 0xE1 && e.app1 == null && startsWith(data, "Exif\0\0")) {
                    e.app1 = data;
                    e.parse();
                } else if (marker == 0xE2 && startsWith(data, "ICC_PROFILE\0")) {
                    e.icc.add(data);
                }
            }
        } catch (EOFException ignored) {
            // 壊れた末尾は無視して読めた分を使う
        }
        return e;
    }

    static boolean startsWith(byte[] d, String s) {
        if (d.length < s.length()) return false;
        for (int i = 0; i < s.length(); i++) if (d[i] != (byte) s.charAt(i)) return false;
        return true;
    }

    // ---- TIFF 構造 (オフセットは app1 の 6 バイト目が基点) ----
    private static final int T = 6;
    private boolean le;

    private int u16(int p) {
        int a = app1[p] & 255, b = app1[p + 1] & 255;
        return le ? a | b << 8 : a << 8 | b;
    }

    private int u32(int p) {
        int a = u16(p), b = u16(p + 2);
        return le ? a | b << 16 : a << 16 | b;
    }

    private void put16(int p, int v) {
        app1[p] = (byte) (le ? v : v >> 8);
        app1[p + 1] = (byte) (le ? v >> 8 : v);
    }

    private void put32(int p, int v) {
        put16(p, le ? v : v >>> 16);
        put16(p + 2, le ? v >>> 16 : v);
    }

    /** IFD 内のタグのエントリ位置。なければ -1 */
    private int find(int ifd, int tag) {
        if (ifd < T + 8 || ifd + 2 > app1.length) return -1;
        int n = u16(ifd);
        for (int i = 0; i < n; i++) {
            int p = ifd + 2 + i * 12;
            if (p + 12 > app1.length) break;
            if (u16(p) == tag) return p;
        }
        return -1;
    }

    private int ifd0() {
        return T + u32(T + 4);
    }

    private int exifIfd() {
        int p = find(ifd0(), 0x8769);
        return p < 0 ? -1 : T + u32(p + 8);
    }

    private String date(int ifd, int tag) {
        int p = find(ifd, tag);
        if (p < 0 || u32(p + 4) < 19) return null;
        int off = T + u32(p + 8);
        if (off < T || off > app1.length - 19) return null;
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 19; i++) s.append((char) (app1[off + i] & 255));
        return normalize(s.toString());
    }

    static String normalize(String s) {
        String pattern = "dddd?dd?dd?dd?dd?dd";
        for (int i = 0; i < 19; i++) {
            if (pattern.charAt(i) == 'd' && (s.charAt(i) < '0' || s.charAt(i) > '9')) return null;
        }
        if (s.startsWith("0000")) return null;
        return s.substring(0, 4) + "/" + s.substring(5, 7) + "/" + s.substring(8, 10) + " "
                + s.substring(11, 13) + ":" + s.substring(14, 16) + ":" + s.substring(17, 19);
    }

    private void parse() {
        try {
            le = app1[T] == 'I';
            int o = find(ifd0(), 0x0112);
            if (o >= 0) {
                int v = u16(o + 8);
                if (v >= 1 && v <= 8) orientation = v;
            }
            int sub = exifIfd();
            dateTime = date(sub, 0x9003);
            if (dateTime == null) dateTime = date(sub, 0x9004);
            if (dateTime == null) dateTime = date(ifd0(), 0x0132);
        } catch (RuntimeException ignored) {
            // 不正な Exif は読める範囲で
        }
    }

    /** 古いサムネイル(日時なし)への参照を外し、縮小した場合は画像サイズも直す */
    private void patch(int newW, int newH) {
        try {
            le = app1[T] == 'I';
            int i0 = ifd0();
            int next = i0 + 2 + u16(i0) * 12;
            if (next + 4 <= app1.length) put32(next, 0);
            int sub = exifIfd();
            int[] tags = {0xA002, 0xA003};
            int[] values = {newW, newH};
            for (int i = 0; i < 2; i++) {
                int p = find(sub, tags[i]);
                if (p < 0 || newW <= 0) continue;
                put16(p + 2, 4); // LONG
                put32(p + 4, 1);
                put32(p + 8, values[i]);
            }
        } catch (RuntimeException ignored) {
        }
    }

    /**
     * 再圧縮した JPEG に元の Exif(と必要なら ICC プロファイル)を付けて書き出す。
     * newW/newH は縮小した場合のみ指定(それ以外は 0)。
     */
    void writeMerged(InputStream jpeg, boolean jpegHasIcc, OutputStream out, int newW, int newH) throws IOException {
        if (jpeg.read() != 0xFF || jpeg.read() != 0xD8) throw new IOException("JPEGの生成に失敗しました");
        out.write(0xFF);
        out.write(0xD8);
        if (app1 != null) {
            patch(newW, newH);
            segment(out, 0xE1, app1);
        }
        // CMYK などのプロファイルは RGB 出力に付けない
        boolean rgb = !icc.isEmpty() && icc.get(0).length >= 34 && icc.get(0)[30] == 'R'
                && icc.get(0)[31] == 'G' && icc.get(0)[32] == 'B';
        if (!jpegHasIcc && rgb) for (byte[] d : icc) segment(out, 0xE2, d);
        byte[] buf = new byte[16384];
        int n;
        while ((n = jpeg.read(buf)) > 0) out.write(buf, 0, n);
    }

    private static void segment(OutputStream out, int marker, byte[] data) throws IOException {
        int len = data.length + 2;
        out.write(0xFF);
        out.write(marker);
        out.write(len >> 8);
        out.write(len & 255);
        out.write(data);
    }

    /**
     * 「正しい向きで見たときの座標」を「保存されている画素の座標」へ変換する 3x3 行列。
     * w, h は保存されている画素のサイズ。
     */
    static float[] displayToRaw(int o, int w, int h) {
        float[][] m = {
                {1, 0, 0, 0, 1, 0},
                {-1, 0, w, 0, 1, 0},
                {-1, 0, w, 0, -1, h},
                {1, 0, 0, 0, -1, h},
                {0, 1, 0, 1, 0, 0},
                {0, 1, 0, -1, 0, h},
                {0, -1, w, -1, 0, h},
                {0, -1, w, 1, 0, 0},
        };
        float[] r = m[(o >= 1 && o <= 8 ? o : 1) - 1];
        return new float[]{r[0], r[1], r[2], r[3], r[4], r[5], 0, 0, 1};
    }
}
