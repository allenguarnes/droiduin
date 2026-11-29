package android.hardware.camera2.impl;

import droiduin.app.Permissions;

/**
 * The cameras this app sees, for Camera2 and the old Camera API: with the camera answer
 * Allow, the PC's cameras through the desktop's camera portal; otherwise, or when the PC has
 * none, one stand-in camera (Android lists cameras without the permission; it opens with a
 * placeholder picture). So there is always a camera, as on every phone.
 *
 * <p>Phones list a back camera (id 0) and a front one (id 1), and many apps open the back one
 * by default, with no fallback when there is none. So the PC's first webcam (or the stand-in)
 * is both: camera 0
 * faces back and camera 1 faces front (mirrored, as selfie previews are). Further webcams are
 * external cameras (ids 2 and up).
 *
 * <p>Android requires a phone's camera to line its long side up with the screen's (CDD 7.5.5),
 * so its sensor is turned against a portrait screen and apps turn the picture back by the
 * camera's orientation. In a portrait window the back camera is therefore turned 90 degrees
 * and the front one 270, as on phones: outputs show a portrait center crop of the webcam,
 * turned as such a sensor's would be. In a landscape window both are upright (0).
 */
@droiduin.Internal
public final class Cameras {
    private Cameras() {
    }

    /** One camera: its sizes (largest first) and each size's frame rates (ascending). */
    @droiduin.Internal
    public static final class Info {
        /** The Android camera id. */
        public final int index;
        /** The webcam behind it: its position in the native camera list. */
        public final int source;
        /** {@code CameraMetadata.LENS_FACING_*}. */
        public final int facing;
        public final String name;
        public final boolean real;
        /** It focuses by itself (a webcam with autofocus, or the stand-in). */
        public final boolean autofocus;
        public final android.util.Size[] sizes;
        public final int[][] fps;

        Info(int index, int source, int facing, String name, boolean real, boolean autofocus,
                android.util.Size[] sizes, int[][] fps) {
            this.index = index;
            this.source = source;
            this.facing = facing;
            this.name = name;
            this.real = real;
            this.autofocus = autofocus;
            this.sizes = sizes;
            this.fps = fps;
        }

        public boolean front() {
            return facing == android.hardware.camera2.CameraMetadata.LENS_FACING_FRONT;
        }

        /**
         * Degrees the picture must turn clockwise to be upright on the screen's natural
         * orientation ({@code CameraInfo.orientation}, {@code SENSOR_ORIENTATION}): 90 for the
         * back camera and 270 for the front one while the app's window is portrait, else 0.
         */
        public int orientation() {
            if (facing == android.hardware.camera2.CameraMetadata.LENS_FACING_EXTERNAL
                    || !portrait()) {
                return 0;
            }
            return front() ? 270 : 90;
        }

        /** The same webcam as another camera id. */
        Info as(int index, int facing) {
            return new Info(index, source, facing, name, real, autofocus, sizes, fps);
        }

        /** The highest rate of any size. */
        public int maxFps() {
            int max = 1;
            for (int[] f : fps) {
                max = Math.max(max, f[f.length - 1]);
            }
            return max;
        }

        /** Every rate any size has, ascending. */
        public int[] allFps() {
            java.util.TreeSet<Integer> all = new java.util.TreeSet<>();
            for (int[] f : fps) {
                for (int r : f) {
                    all.add(r);
                }
            }
            int[] out = new int[all.size()];
            int i = 0;
            for (int r : all) {
                out[i++] = r;
            }
            return out;
        }

        public android.util.Size largest() {
            return sizes[0];
        }
    }

    /** Whether the app's window (its display metrics) is taller than wide. */
    private static boolean portrait() {
        android.content.Context context = droiduin.app.Services.application();
        android.util.DisplayMetrics m = context != null
                ? context.getResources().getDisplayMetrics()
                : android.content.res.Resources.getSystem().getDisplayMetrics();
        return m.heightPixels > m.widthPixels;
    }

    private static Info[] sList;
    private static boolean sListReal;

    /** Whether any camera focuses by itself ({@code FEATURE_CAMERA_AUTOFOCUS}). */
    public static boolean autofocus() {
        for (Info info : list()) {
            if (info.autofocus) {
                return true;
            }
        }
        return false;
    }

    /** Whether the app's stored camera answer is Allow (real cameras). */
    public static boolean allowed() {
        return Permissions.ALLOW.equals(Permissions.stored(Permissions.CAMERA));
    }

    /** The cameras; listed again when the answer changes between Allow and the rest. */
    public static synchronized Info[] list() {
        boolean real = allowed();
        if (sList != null && sListReal == real) {
            return sList;
        }
        String[] described;
        try {
            described = CameraNative.nCameras(real);
        } catch (java.io.IOException e) {
            android.util.Log.w("CameraManager", "No cameras through the portal: " + e.getMessage());
            real = false;
            try {
                described = CameraNative.nCameras(false);
            } catch (java.io.IOException e2) {
                described = new String[0];
            }
        } catch (UnsatisfiedLinkError e) {
            described = new String[0]; // plain JVM
        }
        Info[] list = new Info[described.length == 0 ? 0 : described.length + 1];
        for (int i = 0; i < described.length; i++) {
            Info source = parse(i, described[i], real);
            if (i == 0) {
                list[0] = source.as(0, android.hardware.camera2.CameraMetadata.LENS_FACING_BACK);
                list[1] = source.as(1, android.hardware.camera2.CameraMetadata.LENS_FACING_FRONT);
            } else {
                list[i + 1] = source.as(i + 1,
                        android.hardware.camera2.CameraMetadata.LENS_FACING_EXTERNAL);
            }
        }
        sList = list;
        sListReal = allowed();
        StringBuilder names = new StringBuilder();
        for (Info info : list) {
            names.append(names.length() == 0 ? ": " : ", ").append(info.name).append(" (")
                    .append(info.sizes.length).append(" sizes)");
        }
        if (android.util.Log.DIAGNOSTICS) {
            android.util.Log.i("CameraManager", list.length + (real ? " real" : " stand-in")
                    + " camera(s)" + names);
        }
        return list;
    }

    /** The camera with id {@code id} (its index), or null. */
    public static Info get(String id) {
        Info[] list = list();
        for (Info info : list) {
            if (Integer.toString(info.index).equals(id)) {
                return info;
            }
        }
        return null;
    }

    private static Info parse(int index, String described, boolean real) {
        String[] parts = described.split("\t");
        android.util.Size[] sizes = new android.util.Size[parts.length - 2];
        int[][] fps = new int[parts.length - 2][];
        for (int i = 2; i < parts.length; i++) {
            String[] sizeRates = parts[i].split(":");
            String[] wh = sizeRates[0].split("x");
            sizes[i - 2] = new android.util.Size(Integer.parseInt(wh[0]), Integer.parseInt(wh[1]));
            String[] rates = sizeRates[1].split(",");
            fps[i - 2] = new int[rates.length];
            for (int j = 0; j < rates.length; j++) {
                fps[i - 2][j] = Integer.parseInt(rates[j]);
            }
        }
        return new Info(index, index, android.hardware.camera2.CameraMetadata.LENS_FACING_EXTERNAL,
                parts[0], real, "af".equals(parts[1]), sizes, fps);
    }

    /**
     * The app's camera answer for opening one: {@code allow} (the real camera), {@code private}
     * (the stand-in), or null when the CAMERA permission is not granted.
     */
    public static String openAnswer() {
        android.content.Context context = droiduin.app.Services.application();
        if (context == null) {
            return Permissions.PRIVATE;
        }
        if (context.checkSelfPermission(android.Manifest.permission.CAMERA)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return null;
        }
        return Permissions.isPrivate(context, Permissions.CAMERA) ? Permissions.PRIVATE
                : Permissions.ALLOW;
    }
}
