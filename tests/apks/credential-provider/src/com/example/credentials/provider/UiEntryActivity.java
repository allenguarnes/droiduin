package com.example.credentials.provider;

/**
 * {@link EntryActivity} declared in the provider's {@code :ui} process (as microG's
 * {@code SignInProxyActivity} is), so picking {@code bob} exercises cross-process
 * {@code PendingIntent.startForCallback}.
 */
public class UiEntryActivity extends EntryActivity {}
