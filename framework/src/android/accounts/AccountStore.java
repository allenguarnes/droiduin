package android.accounts;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The accounts an older Droiduin kept per app in {@code <data dir>/.droiduin_accounts} (a
 * version int, then per account its type, name, password, previous name and three string
 * maps; strings as a length and UTF-8 bytes, -1 for null), read once so
 * {@link AccountManager} can move them to droiduin-system.
 */
final class AccountStore {
    private static final String TAG = "AccountManager";
    private static final int VERSION = 1;
    /** Longer strings mean a damaged file. */
    private static final int MAX_STRING = 16 << 20;

    /** One account's data. */
    static final class Entry {
        String password;
        String previousName;
        final LinkedHashMap<String, String> userData = new LinkedHashMap<>();
        final LinkedHashMap<String, String> authTokens = new LinkedHashMap<>();
        final LinkedHashMap<String, Integer> visibility = new LinkedHashMap<>();
    }

    private final File mFile;
    /** Accounts in the order they were added. */
    private final LinkedHashMap<Account, Entry> mAccounts = new LinkedHashMap<>();
    private long mLoadedModified = -1;
    private long mLoadedLength = -1;

    AccountStore(File file) {
        mFile = file;
    }

    /** The entry of {@code account}, or null when it does not exist. */
    Entry get(Account account) {
        sync();
        return mAccounts.get(account);
    }

    /** Accounts of {@code type} (every account for null), in the order they were added. */
    Account[] accounts(String type) {
        sync();
        ArrayList<Account> out = new ArrayList<>();
        for (Account a : mAccounts.keySet()) {
            if (type == null || type.equals(a.type)) {
                out.add(a);
            }
        }
        return out.toArray(new Account[0]);
    }

    /** Reads the file, once. */
    private void sync() {
        long modified = mFile.lastModified();
        long length = mFile.length();
        if (modified == mLoadedModified && length == mLoadedLength) {
            return;
        }
        mLoadedModified = modified;
        mLoadedLength = length;
        mAccounts.clear();
        if (modified == 0) {
            return;
        }
        try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(
                new java.io.FileInputStream(mFile)))) {
            if (in.readInt() != VERSION) {
                throw new IOException("unknown version");
            }
            for (int n = in.readInt(); n > 0; n--) {
                String type = readString(in);
                String name = readString(in);
                Entry v = new Entry();
                v.password = readString(in);
                v.previousName = readString(in);
                readStrings(in, v.userData);
                readStrings(in, v.authTokens);
                for (int m = in.readInt(); m > 0; m--) {
                    v.visibility.put(readString(in), in.readInt());
                }
                mAccounts.put(new Account(name, type), v);
            }
        } catch (IOException | IllegalArgumentException e) {
            android.util.Log.w(TAG, "Accounts not read from " + mFile + ": " + e);
            mAccounts.clear();
        }
    }

    private static void readStrings(DataInputStream in, Map<String, String> map)
            throws IOException {
        for (int n = in.readInt(); n > 0; n--) {
            map.put(readString(in), readString(in));
        }
    }

    private static String readString(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0) {
            return null;
        }
        if (n > MAX_STRING) {
            throw new IOException("string of " + n + " bytes");
        }
        byte[] b = new byte[n];
        in.readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }
}
