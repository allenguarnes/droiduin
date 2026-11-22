package android.app;

/**
 * The wallpaper service. Droiduin apps draw in desktop windows and never see or change the
 * desktop's wallpaper: there are no wallpaper colors, and setting one is not allowed.
 */
public class WallpaperManager {
    private static final WallpaperManager INSTANCE = new WallpaperManager();

    public static final String ACTION_CHANGE_LIVE_WALLPAPER = "android.service.wallpaper.CHANGE_LIVE_WALLPAPER";
    public static final String ACTION_CROP_AND_SET_WALLPAPER = "android.service.wallpaper.CROP_AND_SET_WALLPAPER";
    public static final String ACTION_LIVE_WALLPAPER_CHOOSER = "android.service.wallpaper.LIVE_WALLPAPER_CHOOSER";
    public static final String COMMAND_DROP = "android.home.drop";
    public static final String COMMAND_SECONDARY_TAP = "android.wallpaper.secondaryTap";
    public static final String COMMAND_TAP = "android.wallpaper.tap";
    public static final String EXTRA_LIVE_WALLPAPER_COMPONENT = "android.service.wallpaper.extra.LIVE_WALLPAPER_COMPONENT";
    public static final int FLAG_LOCK = 2;
    public static final int FLAG_SYSTEM = 1;
    public static final String WALLPAPER_PREVIEW_META_DATA = "android.wallpaper.preview";
    WallpaperManager() {
    }
    public void addOnColorsChangedListener(android.app.WallpaperManager.OnColorsChangedListener p0, android.os.Handler p1) {
        java.util.Objects.requireNonNull(p0);
    }
    public void clear() throws java.io.IOException {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#clear()");
    }
    public void clear(int p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#clear(int)");
    }
    public void clearWallpaper() {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#clearWallpaper()");
    }
    public void clearWallpaperOffsets(android.os.IBinder p0) {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#clearWallpaperOffsets(android.os.IBinder)");
    }
    public void forgetLoadedWallpaper() {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#forgetLoadedWallpaper()");
    }
    public android.graphics.drawable.Drawable getBuiltInDrawable() {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#getBuiltInDrawable()");
    }
    public android.graphics.drawable.Drawable getBuiltInDrawable(int p0) {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#getBuiltInDrawable(int)");
    }
    public android.graphics.drawable.Drawable getBuiltInDrawable(int p0, int p1, boolean p2, float p3, float p4) {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#getBuiltInDrawable(int,int,boolean,float,float)");
    }
    public android.graphics.drawable.Drawable getBuiltInDrawable(int p0, int p1, boolean p2, float p3, float p4, int p5) {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#getBuiltInDrawable(int,int,boolean,float,float,int)");
    }
    public android.content.Intent getCropAndSetWallpaperIntent(android.net.Uri p0) {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#getCropAndSetWallpaperIntent(android.net.Uri)");
    }
    public int getDesiredMinimumHeight() {
        return 0;
    }
    public int getDesiredMinimumWidth() {
        return 0;
    }
    public android.graphics.drawable.Drawable getDrawable() {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#getDrawable()");
    }
    public android.graphics.drawable.Drawable getDrawable(int p0) {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#getDrawable(int)");
    }
    public android.graphics.drawable.Drawable getFastDrawable() {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#getFastDrawable()");
    }
    public android.graphics.drawable.Drawable getFastDrawable(int p0) {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#getFastDrawable(int)");
    }
    public static android.app.WallpaperManager getInstance(android.content.Context p0) {
        return INSTANCE;
    }
    public android.app.WallpaperColors getWallpaperColors(int p0) {
        return null;
    }
    public android.os.ParcelFileDescriptor getWallpaperFile(int p0) {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#getWallpaperFile(int)");
    }
    public int getWallpaperId(int p0) {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#getWallpaperId(int)");
    }
    public android.app.WallpaperInfo getWallpaperInfo() {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#getWallpaperInfo()");
    }
    public android.app.WallpaperInfo getWallpaperInfo(int p0) {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#getWallpaperInfo(int)");
    }
    public boolean hasResourceWallpaper(int p0) {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#hasResourceWallpaper(int)");
    }
    public boolean isSetWallpaperAllowed() {
        return false;
    }
    public boolean isWallpaperSupported() {
        return false;
    }
    public android.graphics.drawable.Drawable peekDrawable() {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#peekDrawable()");
    }
    public android.graphics.drawable.Drawable peekDrawable(int p0) {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#peekDrawable(int)");
    }
    public android.graphics.drawable.Drawable peekFastDrawable() {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#peekFastDrawable()");
    }
    public android.graphics.drawable.Drawable peekFastDrawable(int p0) {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#peekFastDrawable(int)");
    }
    public void removeOnColorsChangedListener(android.app.WallpaperManager.OnColorsChangedListener p0) {
    }
    public void sendWallpaperCommand(android.os.IBinder p0, String p1, int p2, int p3, int p4, android.os.Bundle p5) {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#sendWallpaperCommand(android.os.IBinder,java.lang.String,int,int,int,android.os.Bundle)");
    }
    public void setBitmap(android.graphics.Bitmap p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#setBitmap(android.graphics.Bitmap)");
    }
    public int setBitmap(android.graphics.Bitmap p0, android.graphics.Rect p1, boolean p2) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#setBitmap(android.graphics.Bitmap,android.graphics.Rect,boolean)");
    }
    public int setBitmap(android.graphics.Bitmap p0, android.graphics.Rect p1, boolean p2, int p3) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#setBitmap(android.graphics.Bitmap,android.graphics.Rect,boolean,int)");
    }
    public void setDisplayPadding(android.graphics.Rect p0) {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#setDisplayPadding(android.graphics.Rect)");
    }
    public void setResource(int p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#setResource(int)");
    }
    public int setResource(int p0, int p1) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#setResource(int,int)");
    }
    public void setStream(java.io.InputStream p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#setStream(java.io.InputStream)");
    }
    public int setStream(java.io.InputStream p0, android.graphics.Rect p1, boolean p2) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#setStream(java.io.InputStream,android.graphics.Rect,boolean)");
    }
    public int setStream(java.io.InputStream p0, android.graphics.Rect p1, boolean p2, int p3) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#setStream(java.io.InputStream,android.graphics.Rect,boolean,int)");
    }
    public void setWallpaperOffsetSteps(float p0, float p1) {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#setWallpaperOffsetSteps(float,float)");
    }
    public void setWallpaperOffsets(android.os.IBinder p0, float p1, float p2) {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#setWallpaperOffsets(android.os.IBinder,float,float)");
    }
    public void suggestDesiredDimensions(int p0, int p1) {
        throw new droiduin.NotImplemented("android.app.WallpaperManager#suggestDesiredDimensions(int,int)");
    }
    public static interface OnColorsChangedListener {
        public void onColorsChanged(android.app.WallpaperColors p0, int p1);
    }
}
