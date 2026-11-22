package com.example.dexload;

/** Implemented by the plugin: a cross-loader interface. */
public interface Greeter {
    String name();

    String greet(Greeter other);

    /** Called by the plugin with invoke-static on an interface defined by the app. */
    static String tag() {
        return "greeter";
    }
}
