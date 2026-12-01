package com.example.autofill.provider;

import android.app.AppComponentFactory;
import android.app.Service;
import android.content.Intent;

/**
 * As Bitwarden's: the manifest keeps the service's old class name
 * ({@code .legacy.VaultService}, which users' settings name) and this factory instantiates
 * {@link FixtureService} for it, so the service's own class is not its component.
 */
public class LegacyNames extends AppComponentFactory {
    @Override
    public Service instantiateService(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        if ("com.example.autofill.provider.legacy.VaultService".equals(className)) {
            return new FixtureService();
        }
        return super.instantiateService(cl, className, intent);
    }
}
