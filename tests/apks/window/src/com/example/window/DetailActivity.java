package com.example.window;

/** The detail activity (blue), split beside {@link MainActivity} by its rule. */
public class DetailActivity extends WindowActivity {
    @Override
    String name() {
        return "Detail";
    }

    @Override
    int color() {
        return 0xff3050c0;
    }
}
