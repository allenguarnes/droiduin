package android.hardware.camera2.impl;

import droiduin.app.Permissions;

/**
 * The cameras this app sees, for Camera2 and the old Camera API: with the camera answer
 * Allow, the PC's cameras through the desktop's camera portal; otherwise, when the PC has a
 * camera, one stand-in camera (Android lists cameras without the permission; Allow privately
 * opens it with a placeholder picture). The first camera faces the front, any other is
 * external.
 */
@droiduin.Internal
public final class Cameras {
    private Cameras() {
    }

    /** One camera: its sizes (largest first) and each size's frame rates (ascending). */
    @droiduin.Internal
    public static final class Info {
        public final int index;
        public final String name;
        public final boolean real;
        public final android.util.Size[] sizes;
        public final int[][] fps;

        Info(int index, String name, boolean real, android.util.Size[] sizes, int[][] fps) {
            this.index = index;
            this.name = name;
            this.real = real;
            this.sizes = sizes;
            this.fps = fps;
        }

        /** The first camera faces the user; the others are external. */
        public boolean front() {
            return index == 0;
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

    private static Info[] sList;
    private static boolean sListReal;
    private static Boolean sPresent;

    /** Whether the PC has a camera (the desktop portal says so), asked once. */
    public static synchronized boolean present() {
        if (sPresent == null) {
            boolean present;
            try {
                present = CameraNative.nPresent();
            } catch (UnsatisfiedLinkError e) {
                present = false; // plain JVM
            }
            sPresent = present;
        }
        return sPresent;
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
        String[] described = new String[0];
        if (present()) {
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
            }
        }
        Info[] list = new Info[described.length];
        for (int i = 0; i < described.length; i++) {
            list[i] = parse(i, described[i], real);
        }
        sList = list;
        sListReal = allowed();
        StringBuilder names = new StringBuilder();
        for (Info info : list) {
            names.append(names.length() == 0 ? ": " : ", ").append(info.name).append(" (")
                    .append(info.sizes.length).append(" sizes)");
        }
        android.util.Log.i("CameraManager", list.length + (real ? " real" : " stand-in")
                + " camera(s), present=" + sPresent + names);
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
        android.util.Size[] sizes = new android.util.Size[parts.length - 1];
        int[][] fps = new int[parts.length - 1][];
        for (int i = 1; i < parts.length; i++) {
            String[] sizeRates = parts[i].split(":");
            String[] wh = sizeRates[0].split("x");
            sizes[i - 1] = new android.util.Size(Integer.parseInt(wh[0]), Integer.parseInt(wh[1]));
            String[] rates = sizeRates[1].split(",");
            fps[i - 1] = new int[rates.length];
            for (int j = 0; j < rates.length; j++) {
                fps[i - 1][j] = Integer.parseInt(rates[j]);
            }
        }
        return new Info(index, parts[0], real, sizes, fps);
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
