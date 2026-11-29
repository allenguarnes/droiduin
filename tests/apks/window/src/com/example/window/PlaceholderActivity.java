package com.example.window;

/** The placeholder (green) a SplitPlaceholderRule shows beside {@link MainActivity}. */
public class PlaceholderActivity extends WindowActivity {
    @Override
    String name() {
        return "Placeholder";
    }

    @Override
    int color() {
        return 0xff30a050;
    }
}
