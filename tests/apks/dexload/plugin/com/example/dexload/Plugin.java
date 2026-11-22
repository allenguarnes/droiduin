package com.example.dexload;

public class Plugin implements Greeter {
    @Override
    public String name() {
        return "plugin";
    }

    @Override
    public String greet(Greeter other) {
        return name() + " greets " + other.name() + " (" + Shared.who() + ", " + Greeter.tag()
                + ")";
    }
}
