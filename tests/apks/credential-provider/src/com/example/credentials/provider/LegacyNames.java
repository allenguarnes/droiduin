package com.example.credentials.provider;

import android.app.AppComponentFactory;
import android.app.Service;
import android.content.Intent;

/**
 * As Bitwarden's: the manifest keeps the provider's old class name
 * ({@code .legacy.PasskeyService}, which users' settings name) and this factory instantiates
 * {@link KeysService} for it, so the service's own class is not its component.
 */
public class LegacyNames extends AppComponentFactory {
    @Override
    public Service instantiateService(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        if ("com.example.credentials.provider.legacy.PasskeyService".equals(className)) {
            return new KeysService();
        }
        return super.instantiateService(cl, className, intent);
    }
}
