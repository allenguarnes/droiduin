package com.example.packages.ext;

/** Uses the shared library the plugin's manifest names (org.apache.http.legacy). */
public class Http {
    public static String version() {
        return org.apache.http.HttpVersion.HTTP_1_1.toString();
    }
}
