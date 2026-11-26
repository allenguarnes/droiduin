package com.example.system;

import android.content.Context;
import android.util.Log;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Members outside the public SDK that apps reach by reflection: the hidden storage members
 * (StorageVolume.getPath/getPathFile/getUserLabel, StorageManager.getVolumeList/getVolumePaths/
 * getVolumeState), AudioManager's system-API volume group callback (API 34+), and the
 * system-API StatsEvent and StatsLog.write that app-packaged Cronet logs its metrics with.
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

        sb = new StringBuilder("volumeGroups");
        try {
            Class<?> callback = Class.forName("android.media.AudioManager$VolumeGroupCallback");
            Method changed = callback.getMethod("onAudioVolumeGroupChanged", int.class, int.class);
            Method register = android.media.AudioManager.class.getMethod(
                    "registerVolumeGroupCallback", java.util.concurrent.Executor.class, callback);
            Method unregister = android.media.AudioManager.class.getMethod(
                    "unregisterVolumeGroupCallback", callback);
            sb.append(" abstract=").append(Modifier.isAbstract(callback.getModifiers()))
                    .append(" changed=").append(changed.getReturnType())
                    .append(" register=").append(register.getReturnType())
                    .append(" unregister=").append(unregister.getReturnType());
        } catch (ReflectiveOperationException e) {
            sb.append(' ').append(e);
        }
        Log.d(MainActivity.TAG, sb.toString());

        sb = new StringBuilder("statsEvent");
        try {
            Class<?> event = Class.forName("android.util.StatsEvent");
            Class<?> builder = Class.forName("android.util.StatsEvent$Builder");
            Object b = event.getMethod("newBuilder").invoke(null);
            builder.getMethod("setAtomId", int.class).invoke(b, 100);
            builder.getMethod("writeInt", int.class).invoke(b, 7);
            builder.getMethod("writeLongArray", long[].class).invoke(b, (Object) new long[] {1});
            builder.getMethod("addBooleanAnnotation", byte.class, boolean.class)
                    .invoke(b, (byte) 1, true);
            builder.getMethod("usePooledBuffer").invoke(b);
            Object e = builder.getMethod("build").invoke(b);
            android.util.StatsLog.class.getMethod("write", event).invoke(null, e);
            sb.append(" atom=").append(event.getMethod("getAtomId").invoke(e))
                    .append(" bytes=").append(event.getMethod("getNumBytes").invoke(e))
                    .append(" logStart=").append(android.util.StatsLog.logStart(1));
        } catch (ReflectiveOperationException e) {
            sb.append(' ').append(e);
        }
        Log.d(MainActivity.TAG, sb.toString());
    }
}
