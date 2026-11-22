package com.example.system;

import android.content.Context;
import android.util.Log;

/**
 * Members outside the public SDK that apps reach by reflection: the hidden storage members
 * (StorageVolume.getPath/getPathFile/getUserLabel, StorageManager.getVolumeList/getVolumePaths/
 * getVolumeState).
 */
final class HiddenApis {
    static void log(Context context) {
        StringBuilder sb = new StringBuilder("hiddenStorage");
        try {
            Object sm = context.getSystemService(Context.STORAGE_SERVICE);
            Class<?> smClass = sm.getClass();
            Object[] volumes = (Object[]) smClass.getMethod("getVolumeList").invoke(sm);
            Object[] statics = (Object[]) smClass.getMethod("getVolumeList", int.class, int.class)
                    .invoke(null, 0, 0);
            String[] paths = (String[]) smClass.getMethod("getVolumePaths").invoke(sm);
            Object v = volumes[0];
            Class<?> vClass = v.getClass();
            String path = (String) vClass.getMethod("getPath").invoke(v);
            String ext = android.os.Environment.getExternalStorageDirectory().getPath();
            sb.append(" volumes=").append(volumes.length).append(',').append(statics.length)
                    .append(" path=").append(path.equals(ext))
                    .append(" file=").append(new java.io.File(ext)
                            .equals(vClass.getMethod("getPathFile").invoke(v)))
                    .append(" paths=").append(paths.length == 1 && paths[0].equals(ext))
                    .append(" label=").append(vClass.getMethod("getUserLabel").invoke(v))
                    .append(" id=").append(vClass.getMethod("getId").invoke(v))
                    .append(" state=").append(smClass.getMethod("getVolumeState", String.class)
                            .invoke(sm, ext)).append(',')
                    .append(smClass.getMethod("getVolumeState", String.class).invoke(sm, "/nope"));
        } catch (ReflectiveOperationException e) {
            sb.append(' ').append(e);
        }
        Log.d(MainActivity.TAG, sb.toString());

    }
}
