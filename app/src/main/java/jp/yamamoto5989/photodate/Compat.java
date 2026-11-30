package jp.yamamoto5989.photodate;

import android.app.Activity;
import android.content.Context;
import android.os.Build;

import java.lang.reflect.InvocationTargetException;

/** 新しい API はすべてリフレクションで呼ぶ(古い端末でクラス検証に失敗しないように)。 */
final class Compat {
    @SuppressWarnings("deprecation")
    static final int SDK = Integer.parseInt(Build.VERSION.SDK);

    static Object call(Class<?> cls, Object target, String name, Class<?>[] types, Object... args) throws Exception {
        try {
            return cls.getMethod(name, types).invoke(target, args);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception) throw (Exception) e.getCause();
            throw e;
        }
    }

    static boolean granted(Context c, String permission) {
        if (SDK < 23) return true;
        try {
            Object r = call(Context.class, c, "checkSelfPermission", new Class<?>[]{String.class},
                    "android.permission." + permission);
            return ((Integer) r) == 0;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean canReadImages(Context c) {
        if (SDK >= 34 && granted(c, "READ_MEDIA_VISUAL_USER_SELECTED")) return true;
        return granted(c, SDK >= 33 ? "READ_MEDIA_IMAGES" : "READ_EXTERNAL_STORAGE");
    }

    /** Android 14 以降の「選択した写真のみ許可」状態 */
    static boolean partialAccess(Context c) {
        return SDK >= 34 && !granted(c, "READ_MEDIA_IMAGES") && granted(c, "READ_MEDIA_VISUAL_USER_SELECTED");
    }

    static void requestStorage(Activity a, int code) {
        String[] names;
        if (SDK >= 34) {
            names = new String[]{"READ_MEDIA_IMAGES", "READ_MEDIA_VISUAL_USER_SELECTED", "ACCESS_MEDIA_LOCATION"};
        } else if (SDK >= 33) {
            names = new String[]{"READ_MEDIA_IMAGES", "ACCESS_MEDIA_LOCATION"};
        } else if (SDK >= 29) {
            names = new String[]{"READ_EXTERNAL_STORAGE", "ACCESS_MEDIA_LOCATION"};
        } else {
            names = new String[]{"READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE"};
        }
        for (int i = 0; i < names.length; i++) names[i] = "android.permission." + names[i];
        try {
            call(Activity.class, a, "requestPermissions", new Class<?>[]{String[].class, int.class}, names, code);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
