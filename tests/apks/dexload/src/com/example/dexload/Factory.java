package com.example.dexload;

import android.app.Activity;
import android.app.AppComponentFactory;
import android.app.Application;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import java.util.ArrayList;
import java.util.List;

/**
 * The app's android:appComponentFactory, in the shape of Meta's apps: the launcher activity
 * (EntryActivity) is in a dex the application loads at startup (DexApp), not in the APK,
 * and the factory creates it from there. Records what it is asked, in order.
 */
public class Factory extends AppComponentFactory {
    static final List<String> calls = new ArrayList<>();
    static ClassLoader loader;

    @Override
    public ClassLoader instantiateClassLoader(ClassLoader cl, ApplicationInfo aInfo) {
        calls.add("classLoader " + aInfo.packageName);
        loader = cl;
        return cl;
    }

    @Override
    public Application instantiateApplication(ClassLoader cl, String className)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        calls.add("application " + className + " " + (cl == loader));
        return super.instantiateApplication(cl, className);
    }

    @Override
    public Activity instantiateActivity(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        calls.add("activity " + className + " " + (cl == loader) + " "
                + intent.getComponent().getClassName());
        if (className.equals("com.example.dexload.EntryActivity")) {
            cl = DexApp.entry;
        }
        return super.instantiateActivity(cl, className, intent);
    }
}
