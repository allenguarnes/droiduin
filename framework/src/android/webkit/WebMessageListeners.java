package android.webkit;

import android.net.Uri;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The web message listeners of one WebView (AndroidX WebKit's
 * {@code WebViewCompat.addWebMessageListener}; its glue is
 * {@code org.chromium.support_lib_glue}): an object in the pages of the origins the app allows,
 * which the page posts strings to and gets the app's replies from. A page gets the objects when
 * it loads; the helper's {@code web_message} module is their page side.
 *
 * <p>The rules are checked twice: for which pages get an object, where the origin is the
 * renderer's word, and again for each message, where the helper's browser process vouches for
 * the sending frame's origin. {@code null} is the origin of pages without one (data: and file:
 * URLs, sandboxed frames), which only the rule {@code *} allows.
 */
@droiduin.Internal
public final class WebMessageListeners {
    /** What the app does with a message (main thread). */
    public interface Listener {
        void onPostMessage(WebView view, String data, Uri origin, boolean mainFrame, Reply reply);
    }

    /** Posts to the document a message came from; does nothing once it is gone. */
    public interface Reply {
        void postMessage(String data);
    }

    private static final class Entry {
        final Rule[] rules;
        final Listener listener;

        Entry(Rule[] rules, Listener listener) {
            this.rules = rules;
            this.listener = listener;
        }

        boolean allows(String origin) {
            for (Rule rule : rules) {
                if (rule.allows(origin)) {
                    return true;
                }
            }
            return false;
        }
    }

    private final Map<String, Entry> mEntries = new LinkedHashMap<>();

    WebMessageListeners() {}

    /** @throws IllegalArgumentException for a name in use or a malformed rule. */
    public synchronized void add(String name, String[] originRules, Listener listener) {
        if (name.isEmpty()) {
            throw new IllegalArgumentException("jsObjectName shouldn't be empty.");
        }
        Rule[] rules = new Rule[originRules.length];
        for (int i = 0; i < rules.length; i++) {
            rules[i] = new Rule(originRules[i]);
        }
        if (mEntries.containsKey(name)) {
            throw new IllegalArgumentException("jsObjectName " + name + " was already added.");
        }
        mEntries.put(name, new Entry(rules, listener));
    }

    public synchronized void remove(String name) {
        mEntries.remove(name);
    }

    /** Appends the names of the listeners for pages of {@code origin}, tab separated. */
    synchronized void describe(StringBuilder out, String origin) {
        String separator = "";
        for (Map.Entry<String, Entry> e : mEntries.entrySet()) {
            if (e.getValue().allows(origin)) {
                out.append(separator).append(e.getKey());
                separator = "\t";
            }
        }
    }

    /** A page's message to {@code name} (main thread). */
    void deliver(WebView view, String name, String data, String origin, boolean mainFrame,
            Reply reply) {
        Entry entry;
        synchronized (this) {
            entry = mEntries.get(name);
        }
        if (entry != null && entry.allows(origin)) {
            entry.listener.onPostMessage(view, data, Uri.parse(origin), mainFrame, reply);
        }
    }

    /**
     * An allowed origin rule: {@code *} for any, or {@code scheme://host[:port]}. Only http and
     * https have hosts; theirs may start with {@code *.} for every subdomain.
     */
    private static final class Rule {
        private static final Pattern WEB = Pattern.compile(
                "(https?)://(\\*\\.)?([a-z0-9_-][a-z0-9_.-]*|\\[[0-9a-f:.]+\\])(?::(\\d{1,5}))?");
        private static final Pattern OTHER = Pattern.compile("[a-z][a-z0-9+.-]*://");

        private final boolean mAny;
        /** Null if no origin is this rule's: other schemes' pages have the origin null. */
        private final String mScheme;
        private final boolean mSubdomains;
        private final String mHost;
        private final int mPort;

        Rule(String rule) {
            String text = rule == null ? "" : rule.toLowerCase(Locale.ROOT);
            Matcher m = WEB.matcher(text);
            mAny = text.equals("*");
            boolean web = m.matches() && !(m.group(2) != null && m.group(3).startsWith("["));
            boolean other = OTHER.matcher(text).matches() && !text.startsWith("http://")
                    && !text.startsWith("https://");
            if (!mAny && !web && !other) {
                throw new IllegalArgumentException("allowedOriginRules " + rule + " is invalid");
            }
            mScheme = web ? m.group(1) : null;
            mSubdomains = web && m.group(2) != null;
            mHost = web ? m.group(3) : null;
            mPort = web ? port(m) : 0;
        }

        boolean allows(String origin) {
            if (mAny) {
                return true;
            }
            Matcher m = WEB.matcher(origin);
            if (mScheme == null || !m.matches() || m.group(2) != null) {
                return false;
            }
            String host = m.group(3);
            return mScheme.equals(m.group(1)) && mPort == port(m)
                    && (mSubdomains ? host.endsWith("." + mHost) : host.equals(mHost));
        }

        private static int port(Matcher m) {
            return m.group(4) != null ? Integer.parseInt(m.group(4))
                    : m.group(1).equals("https") ? 443 : 80;
        }
    }
}
