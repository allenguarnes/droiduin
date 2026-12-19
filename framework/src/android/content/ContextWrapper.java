package android.content;

/** Proxies every {@link Context} call to a base context set at construction or by {@link #attachBaseContext}. */
public class ContextWrapper extends android.content.Context {
    public ContextWrapper(android.content.Context base) {
        mBase = base;
    }
    protected void attachBaseContext(android.content.Context base) {
        if (mBase != null) {
            throw new IllegalStateException("Base context already set");
        }
        mBase = base;
    }
    public boolean bindService(android.content.Intent p0, android.content.ServiceConnection p1, int p2) {
        return mBase.bindService(p0, p1, p2);
    }
    @Override
    public boolean bindService(android.content.Intent p0, int p1, java.util.concurrent.Executor p2, android.content.ServiceConnection p3) {
        return mBase.bindService(p0, p1, p2, p3);
    }
    @Override
    public boolean bindIsolatedService(android.content.Intent p0, int p1, String p2, java.util.concurrent.Executor p3, android.content.ServiceConnection p4) {
        return mBase.bindIsolatedService(p0, p1, p2, p3, p4);
    }
    @Override
    public void updateServiceGroup(android.content.ServiceConnection p0, int p1, int p2) {
        mBase.updateServiceGroup(p0, p1, p2);
    }
    @Override
    public boolean bindServiceAsUser(android.content.Intent p0, android.content.ServiceConnection p1, int p2, android.os.UserHandle p3) {
        return mBase.bindServiceAsUser(p0, p1, p2, p3);
    }
    @Override
    public boolean bindServiceAsUser(android.content.Intent p0, android.content.ServiceConnection p1, android.content.Context.BindServiceFlags p2, android.os.UserHandle p3) {
        return mBase.bindServiceAsUser(p0, p1, p2, p3);
    }
    public int checkCallingOrSelfPermission(String p0) {
        return mBase.checkCallingOrSelfPermission(p0);
    }
    public int checkCallingOrSelfUriPermission(android.net.Uri p0, int p1) {
        return mBase.checkCallingOrSelfUriPermission(p0, p1);
    }
    public int checkCallingPermission(String p0) {
        return mBase.checkCallingPermission(p0);
    }
    public int checkCallingUriPermission(android.net.Uri p0, int p1) {
        return mBase.checkCallingUriPermission(p0, p1);
    }
    public int checkPermission(String p0, int p1, int p2) {
        return mBase.checkPermission(p0, p1, p2);
    }
    public int checkSelfPermission(String p0) {
        return mBase.checkSelfPermission(p0);
    }
    public int checkUriPermission(android.net.Uri p0, int p1, int p2, int p3) {
        return mBase.checkUriPermission(p0, p1, p2, p3);
    }
    public int checkUriPermission(android.net.Uri p0, String p1, String p2, int p3, int p4, int p5) {
        return mBase.checkUriPermission(p0, p1, p2, p3, p4, p5);
    }
    @Deprecated public void clearWallpaper() throws java.io.IOException {
        mBase.clearWallpaper();
    }
    @Override
    public android.content.Context createAttributionContext(String p0) {
        return mBase.createAttributionContext(p0);
    }
    @Override
    public android.content.Context createDeviceContext(int p0) {
        return mBase.createDeviceContext(p0);
    }
    public android.content.Context createConfigurationContext(android.content.res.Configuration p0) {
        return mBase.createConfigurationContext(p0);
    }
    public android.content.Context createContextForSplit(String p0) throws android.content.pm.PackageManager.NameNotFoundException {
        return mBase.createContextForSplit(p0);
    }
    public android.content.Context createDeviceProtectedStorageContext() {
        return mBase.createDeviceProtectedStorageContext();
    }
    public android.content.Context createDisplayContext(android.view.Display p0) {
        return mBase.createDisplayContext(p0);
    }
    public android.content.Context createWindowContext(int p0, android.os.Bundle p1) {
        return mBase.createWindowContext(p0, p1);
    }
    public android.content.Context createWindowContext(android.view.Display p0, int p1, android.os.Bundle p2) {
        return mBase.createWindowContext(p0, p1, p2);
    }
    public android.content.Context createPackageContext(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        return mBase.createPackageContext(p0, p1);
    }
    public String[] databaseList() {
        return mBase.databaseList();
    }
    public boolean deleteDatabase(String p0) {
        return mBase.deleteDatabase(p0);
    }
    public boolean deleteFile(String p0) {
        return mBase.deleteFile(p0);
    }
    public boolean deleteSharedPreferences(String p0) {
        return mBase.deleteSharedPreferences(p0);
    }
    public void enforceCallingOrSelfPermission(String p0, String p1) {
        mBase.enforceCallingOrSelfPermission(p0, p1);
    }
    public void enforceCallingOrSelfUriPermission(android.net.Uri p0, int p1, String p2) {
        mBase.enforceCallingOrSelfUriPermission(p0, p1, p2);
    }
    public void enforceCallingPermission(String p0, String p1) {
        mBase.enforceCallingPermission(p0, p1);
    }
    public void enforceCallingUriPermission(android.net.Uri p0, int p1, String p2) {
        mBase.enforceCallingUriPermission(p0, p1, p2);
    }
    public void enforcePermission(String p0, int p1, int p2, String p3) {
        mBase.enforcePermission(p0, p1, p2, p3);
    }
    public void enforceUriPermission(android.net.Uri p0, int p1, int p2, int p3, String p4) {
        mBase.enforceUriPermission(p0, p1, p2, p3, p4);
    }
    public void enforceUriPermission(android.net.Uri p0, String p1, String p2, int p3, int p4, int p5, String p6) {
        mBase.enforceUriPermission(p0, p1, p2, p3, p4, p5, p6);
    }
    public String[] fileList() {
        return mBase.fileList();
    }
    public android.content.Context getApplicationContext() {
        return mBase.getApplicationContext();
    }
    public android.content.pm.ApplicationInfo getApplicationInfo() {
        return mBase.getApplicationInfo();
    }
    public android.content.res.AssetManager getAssets() {
        return mBase.getAssets();
    }
    @Override
    public String getAttributionTag() {
        return mBase.getAttributionTag();
    }
    @Override
    public android.content.AttributionSource getAttributionSource() {
        return mBase.getAttributionSource();
    }
    public android.view.Display getDisplay() {
        return mBase.getDisplay();
    }
    public android.content.Context getBaseContext() {
        return mBase;
    }
    public java.io.File getCacheDir() {
        return mBase.getCacheDir();
    }
    public ClassLoader getClassLoader() {
        return mBase.getClassLoader();
    }
    public java.io.File getCodeCacheDir() {
        return mBase.getCodeCacheDir();
    }
    public android.content.ContentResolver getContentResolver() {
        return mBase.getContentResolver();
    }
    public java.io.File getDataDir() {
        return mBase.getDataDir();
    }
    public java.io.File getDatabasePath(String p0) {
        return mBase.getDatabasePath(p0);
    }
    public java.io.File getDir(String p0, int p1) {
        return mBase.getDir(p0, p1);
    }
    public java.io.File getExternalCacheDir() {
        return mBase.getExternalCacheDir();
    }
    public java.io.File[] getExternalCacheDirs() {
        return mBase.getExternalCacheDirs();
    }
    public java.io.File getExternalFilesDir(String p0) {
        return mBase.getExternalFilesDir(p0);
    }
    public java.io.File[] getExternalFilesDirs(String p0) {
        return mBase.getExternalFilesDirs(p0);
    }
    public java.io.File[] getExternalMediaDirs() {
        return mBase.getExternalMediaDirs();
    }
    public java.io.File getFileStreamPath(String p0) {
        return mBase.getFileStreamPath(p0);
    }
    public java.io.File getFilesDir() {
        return mBase.getFilesDir();
    }
    public android.os.Looper getMainLooper() {
        return mBase.getMainLooper();
    }
    public java.io.File getNoBackupFilesDir() {
        return mBase.getNoBackupFilesDir();
    }
    public java.io.File getObbDir() {
        return mBase.getObbDir();
    }
    public java.io.File[] getObbDirs() {
        return mBase.getObbDirs();
    }
    public String getPackageCodePath() {
        return mBase.getPackageCodePath();
    }
    public android.content.pm.PackageManager getPackageManager() {
        return mBase.getPackageManager();
    }
    public String getPackageName() {
        return mBase.getPackageName();
    }
    @Override
    public String getOpPackageName() {
        return mBase.getOpPackageName();
    }
    public String getPackageResourcePath() {
        return mBase.getPackageResourcePath();
    }
    public android.content.res.Resources getResources() {
        return mBase.getResources();
    }
    public android.content.SharedPreferences getSharedPreferences(String p0, int p1) {
        return mBase.getSharedPreferences(p0, p1);
    }
    public Object getSystemService(String p0) {
        return mBase.getSystemService(p0);
    }
    public String getSystemServiceName(Class<?> p0) {
        return mBase.getSystemServiceName(p0);
    }
    public android.content.res.Resources.Theme getTheme() {
        return mBase.getTheme();
    }
    @droiduin.Internal
    @Override
    public int getThemeResId() {
        return mBase.getThemeResId();
    }
    @Deprecated public android.graphics.drawable.Drawable getWallpaper() {
        return mBase.getWallpaper();
    }
    @Deprecated public int getWallpaperDesiredMinimumHeight() {
        return mBase.getWallpaperDesiredMinimumHeight();
    }
    @Deprecated public int getWallpaperDesiredMinimumWidth() {
        return mBase.getWallpaperDesiredMinimumWidth();
    }
    public void grantUriPermission(String p0, android.net.Uri p1, int p2) {
        mBase.grantUriPermission(p0, p1, p2);
    }
    public boolean isDeviceProtectedStorage() {
        return mBase.isDeviceProtectedStorage();
    }
    public int getDeviceId() {
        return mBase.getDeviceId();
    }
    public void registerDeviceIdChangeListener(java.util.concurrent.Executor p0, java.util.function.IntConsumer p1) {
        mBase.registerDeviceIdChangeListener(p0, p1);
    }
    public void unregisterDeviceIdChangeListener(java.util.function.IntConsumer p0) {
        mBase.unregisterDeviceIdChangeListener(p0);
    }
    public boolean isUiContext() {
        return mBase != null && mBase.isUiContext();
    }
    public boolean moveDatabaseFrom(android.content.Context p0, String p1) {
        return mBase.moveDatabaseFrom(p0, p1);
    }
    public boolean moveSharedPreferencesFrom(android.content.Context p0, String p1) {
        return mBase.moveSharedPreferencesFrom(p0, p1);
    }
    public java.io.FileInputStream openFileInput(String p0) throws java.io.FileNotFoundException {
        return mBase.openFileInput(p0);
    }
    public java.io.FileOutputStream openFileOutput(String p0, int p1) throws java.io.FileNotFoundException {
        return mBase.openFileOutput(p0, p1);
    }
    public android.database.sqlite.SQLiteDatabase openOrCreateDatabase(String p0, int p1, android.database.sqlite.SQLiteDatabase.CursorFactory p2) {
        return mBase.openOrCreateDatabase(p0, p1, p2);
    }
    public android.database.sqlite.SQLiteDatabase openOrCreateDatabase(String p0, int p1, android.database.sqlite.SQLiteDatabase.CursorFactory p2, android.database.DatabaseErrorHandler p3) {
        return mBase.openOrCreateDatabase(p0, p1, p2, p3);
    }
    @Deprecated public android.graphics.drawable.Drawable peekWallpaper() {
        return mBase.peekWallpaper();
    }
    public android.content.Intent registerReceiver(android.content.BroadcastReceiver p0, android.content.IntentFilter p1) {
        return mBase.registerReceiver(p0, p1);
    }
    public android.content.Intent registerReceiver(android.content.BroadcastReceiver p0, android.content.IntentFilter p1, int p2) {
        return mBase.registerReceiver(p0, p1, p2);
    }
    public android.content.Intent registerReceiver(android.content.BroadcastReceiver p0, android.content.IntentFilter p1, String p2, android.os.Handler p3) {
        return mBase.registerReceiver(p0, p1, p2, p3);
    }
    public android.content.Intent registerReceiver(android.content.BroadcastReceiver p0, android.content.IntentFilter p1, String p2, android.os.Handler p3, int p4) {
        return mBase.registerReceiver(p0, p1, p2, p3, p4);
    }
    @Deprecated public void removeStickyBroadcast(android.content.Intent p0) {
        mBase.removeStickyBroadcast(p0);
    }
    @Deprecated public void removeStickyBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1) {
        mBase.removeStickyBroadcastAsUser(p0, p1);
    }
    public void revokeUriPermission(android.net.Uri p0, int p1) {
        mBase.revokeUriPermission(p0, p1);
    }
    public void revokeUriPermission(String p0, android.net.Uri p1, int p2) {
        mBase.revokeUriPermission(p0, p1, p2);
    }
    public void sendBroadcast(android.content.Intent p0) {
        mBase.sendBroadcast(p0);
    }
    public void sendBroadcast(android.content.Intent p0, String p1) {
        mBase.sendBroadcast(p0, p1);
    }
    /** AOSP overrides it to forward too (Context's own throws). */
    @Override
    public void sendBroadcast(android.content.Intent p0, String p1, android.os.Bundle p2) {
        mBase.sendBroadcast(p0, p1, p2);
    }
    public void sendBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1) {
        mBase.sendBroadcastAsUser(p0, p1);
    }
    public void sendBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1, String p2) {
        mBase.sendBroadcastAsUser(p0, p1, p2);
    }
    public void sendOrderedBroadcast(android.content.Intent p0, String p1) {
        mBase.sendOrderedBroadcast(p0, p1);
    }
    public void sendOrderedBroadcast(android.content.Intent p0, String p1, android.content.BroadcastReceiver p2, android.os.Handler p3, int p4, String p5, android.os.Bundle p6) {
        mBase.sendOrderedBroadcast(p0, p1, p2, p3, p4, p5, p6);
    }
    @Override
    public void sendOrderedBroadcast(android.content.Intent p0, String p1, android.os.Bundle p2) {
        mBase.sendOrderedBroadcast(p0, p1, p2);
    }
    @Override
    public void sendOrderedBroadcast(android.content.Intent p0, String p1, android.os.Bundle p2, android.content.BroadcastReceiver p3, android.os.Handler p4, int p5, String p6, android.os.Bundle p7) {
        mBase.sendOrderedBroadcast(p0, p1, p2, p3, p4, p5, p6, p7);
    }
    @Override
    public void sendOrderedBroadcast(android.content.Intent p0, String p1, String p2, android.content.BroadcastReceiver p3, android.os.Handler p4, int p5, String p6, android.os.Bundle p7) {
        mBase.sendOrderedBroadcast(p0, p1, p2, p3, p4, p5, p6, p7);
    }
    public void sendOrderedBroadcast(android.content.Intent p0, int p1, String p2, String p3, android.content.BroadcastReceiver p4, android.os.Handler p5, String p6, android.os.Bundle p7, android.os.Bundle p8) {
        // Context has no such overload in the public API (it is hidden there).
        throw new droiduin.NotImplemented("android.content.ContextWrapper#sendOrderedBroadcast(android.content.Intent,int,java.lang.String,java.lang.String,android.content.BroadcastReceiver,android.os.Handler,java.lang.String,android.os.Bundle,android.os.Bundle)");
    }
    public void sendOrderedBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1, String p2, android.content.BroadcastReceiver p3, android.os.Handler p4, int p5, String p6, android.os.Bundle p7) {
        mBase.sendOrderedBroadcastAsUser(p0, p1, p2, p3, p4, p5, p6, p7);
    }
    @Deprecated public void sendStickyBroadcast(android.content.Intent p0) {
        mBase.sendStickyBroadcast(p0);
    }
    @Deprecated public void sendStickyBroadcast(android.content.Intent p0, android.os.Bundle p1) {
        mBase.sendStickyBroadcast(p0, p1);
    }
    @Deprecated public void sendStickyBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1) {
        mBase.sendStickyBroadcastAsUser(p0, p1);
    }
    @Deprecated public void sendStickyOrderedBroadcast(android.content.Intent p0, android.content.BroadcastReceiver p1, android.os.Handler p2, int p3, String p4, android.os.Bundle p5) {
        mBase.sendStickyOrderedBroadcast(p0, p1, p2, p3, p4, p5);
    }
    @Deprecated public void sendStickyOrderedBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1, android.content.BroadcastReceiver p2, android.os.Handler p3, int p4, String p5, android.os.Bundle p6) {
        mBase.sendStickyOrderedBroadcastAsUser(p0, p1, p2, p3, p4, p5, p6);
    }
    public void setTheme(int p0) {
        mBase.setTheme(p0);
    }
    @Deprecated public void setWallpaper(android.graphics.Bitmap p0) throws java.io.IOException {
        mBase.setWallpaper(p0);
    }
    @Deprecated public void setWallpaper(java.io.InputStream p0) throws java.io.IOException {
        mBase.setWallpaper(p0);
    }
    public void startActivities(android.content.Intent[] p0) {
        mBase.startActivities(p0);
    }
    public void startActivities(android.content.Intent[] p0, android.os.Bundle p1) {
        mBase.startActivities(p0, p1);
    }
    public void startActivity(android.content.Intent p0) {
        mBase.startActivity(p0);
    }
    public void startActivity(android.content.Intent p0, android.os.Bundle p1) {
        mBase.startActivity(p0, p1);
    }
    public android.content.ComponentName startForegroundService(android.content.Intent p0) {
        return mBase.startForegroundService(p0);
    }
    public boolean startInstrumentation(android.content.ComponentName p0, String p1, android.os.Bundle p2) {
        return mBase.startInstrumentation(p0, p1, p2);
    }
    public void startIntentSender(android.content.IntentSender p0, android.content.Intent p1, int p2, int p3, int p4) throws android.content.IntentSender.SendIntentException {
        mBase.startIntentSender(p0, p1, p2, p3, p4);
    }
    public void startIntentSender(android.content.IntentSender p0, android.content.Intent p1, int p2, int p3, int p4, android.os.Bundle p5) throws android.content.IntentSender.SendIntentException {
        mBase.startIntentSender(p0, p1, p2, p3, p4, p5);
    }
    public android.content.ComponentName startService(android.content.Intent p0) {
        return mBase.startService(p0);
    }
    public boolean stopService(android.content.Intent p0) {
        return mBase.stopService(p0);
    }
    public void unbindService(android.content.ServiceConnection p0) {
        mBase.unbindService(p0);
    }
    public void unregisterReceiver(android.content.BroadcastReceiver p0) {
        mBase.unregisterReceiver(p0);
    }
    android.content.Context mBase;
}
