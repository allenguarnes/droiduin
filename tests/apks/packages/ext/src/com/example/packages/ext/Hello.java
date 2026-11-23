package com.example.packages.ext;

/** The plugin's one class, which the app loads by the name its meta-data gives. */
public class Hello {
    public String greet(String who) {
        return "hello " + who + " from the extension";
    }
}
