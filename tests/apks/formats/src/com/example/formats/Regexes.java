package com.example.formats;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * java.util.regex as Android's ICU-backed one behaves, in the shapes Kotlin's Regex compiles
 * to. Read You's SVG color pass: {@code Regex.replace} with a lambda over {@code fill="(.+?)"}
 * reads group 1, then destructures {@code value.split(lookarounds)}; "none" has no digit, so
 * the split has one piece and {@code component2} throws IndexOutOfBoundsException, which the
 * app catches (as on Android). Also group counts, {@code group(1)} and {@code $1} references
 * on a pattern without groups, and escaped dollars.
 */
final class Regexes {
    private static final Pattern FILL = Pattern.compile("fill=\"(.+?)\"");
    private static final Pattern SPLIT = Pattern.compile("(?<=\\d)(?=\\D)|(?=\\d)(?<=\\D)");

    static String log() {
        StringBuilder sb = new StringBuilder("regex");
        sb.append(" svg=").append(replaceFills("<a fill=\"none\"/><b fill=\"p50\"/><c fill=\"#fff\"/>"))
                .append(" split=").append(split("p50")).append(split("nv40")).append(split("none"))
                .append(" groups=").append(FILL.matcher("").groupCount()).append(',')
                .append(SPLIT.matcher("").groupCount());
        Matcher m = Pattern.compile("o").matcher("foo");
        m.find();
        sb.append(" group1=");
        try {
            sb.append(m.group(1));
        } catch (IndexOutOfBoundsException e) {
            sb.append(e.getClass().getSimpleName());
        }
        StringBuffer out = new StringBuffer();
        try {
            m.appendReplacement(out, "[$1]");
            sb.append(" ref=").append(out);
        } catch (IndexOutOfBoundsException e) {
            sb.append(" ref=").append(e.getClass().getSimpleName());
        }
        sb.append(" replace=").append(Pattern.compile("(o)").matcher("foo").replaceAll("[$1\\$]"))
                .append(',').append(Pattern.compile("o").matcher("foo").replaceFirst("\\$0"));
        return sb.toString();
    }

    /** Kotlin's {@code Regex.replace(input) { ... }}, as the Read You lambda does it. */
    private static String replaceFills(String input) {
        Matcher m = FILL.matcher(input);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            sb.append(input, last, m.start());
            String value = m.group(1);
            String replaced;
            if (value.startsWith("#")) {
                replaced = m.group();
            } else {
                try {
                    List<String> parts = split(value);
                    replaced = "fill=\"" + parts.get(0) + ":" + parts.get(1) + "\"";
                } catch (IndexOutOfBoundsException e) {
                    replaced = m.group();
                }
            }
            sb.append(replaced);
            last = m.end();
        }
        return sb.append(input, last, input.length()).toString();
    }

    /** Kotlin's {@code CharSequence.split(Regex)} (limit 0): pieces between matches. */
    private static List<String> split(String s) {
        Matcher m = SPLIT.matcher(s);
        if (!m.find()) {
            return java.util.Collections.singletonList(s);
        }
        List<String> parts = new ArrayList<>();
        int last = 0;
        do {
            parts.add(s.substring(last, m.start()));
            last = m.end();
        } while (m.find());
        parts.add(s.substring(last));
        return parts;
    }
}
