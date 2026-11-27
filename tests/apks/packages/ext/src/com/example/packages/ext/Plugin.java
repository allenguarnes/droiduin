package com.example.packages.ext;

/**
 * Extends a class only a host app has, so the plugin's install-time translation misses a
 * class (classes.jar.partial), as microG's does.
 */
public class Plugin extends com.example.packages.host.Host {
}
