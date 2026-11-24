package android.accounts;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The accounts of the app's own authenticator types, as AOSP's AccountManagerService database
 * keeps them per account: password, previous name, user data, cached auth tokens and package
 * visibility. Stored in {@code <data dir>/.droiduin_accounts} (a version int, then per account
 * its type, name, password, previous name and three string maps; strings as a length and
 * UTF-8 bytes, -1 for null), written whole through a temporary file on every change. A file
 * changed by another process of the app is read again on the next call. Callers lock the
 * store.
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

    /** Adds {@code account} with {@code entry}; false if it already exists. */
    boolean add(Account account, Entry entry) {
        sync();
        if (mAccounts.containsKey(account)) {
            return false;
        }
        mAccounts.put(account, entry);
        save();
        return true;
    }

    /** Removes {@code account}; false if it did not exist. */
    boolean remove(Account account) {
        sync();
        if (mAccounts.remove(account) == null) {
            return false;
        }
        save();
        return true;
    }

    /** Gives {@code from}'s data to {@code to}, keeping its place in the order. */
    void rename(Account from, Account to) {
        sync();
        LinkedHashMap<Account, Entry> copy = new LinkedHashMap<>(mAccounts);
        mAccounts.clear();
        for (Map.Entry<Account, Entry> e : copy.entrySet()) {
            if (e.getKey().equals(from)) {
                e.getValue().previousName = from.name;
                mAccounts.put(to, e.getValue());
            } else {
                mAccounts.put(e.getKey(), e.getValue());
            }
        }
        save();
    }

    /** Writes the store after a change to an entry. */
    void save() {
        File tmp = new File(mFile.getPath() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new java.io.BufferedOutputStream(
                new java.io.FileOutputStream(tmp)))) {
            out.writeInt(VERSION);
            out.writeInt(mAccounts.size());
            for (Map.Entry<Account, Entry> e : mAccounts.entrySet()) {
                Entry v = e.getValue();
                writeString(out, e.getKey().type);
                writeString(out, e.getKey().name);
                writeString(out, v.password);
                writeString(out, v.previousName);
                writeStrings(out, v.userData);
                writeStrings(out, v.authTokens);
                out.writeInt(v.visibility.size());
                for (Map.Entry<String, Integer> p : v.visibility.entrySet()) {
                    writeString(out, p.getKey());
                    out.writeInt(p.getValue());
                }
            }
        } catch (IOException e) {
            android.util.Log.w(TAG, "Accounts not stored: " + e);
            return;
        }
        try {
            java.nio.file.Files.move(tmp.toPath(), mFile.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            android.util.Log.w(TAG, "Accounts not stored: " + e);
            return;
        }
        mLoadedModified = mFile.lastModified();
        mLoadedLength = mFile.length();
    }

    /** Reads the file again if it changed since it was last read or written here. */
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

    private static void writeStrings(DataOutputStream out, Map<String, String> map)
            throws IOException {
        out.writeInt(map.size());
        for (Map.Entry<String, String> e : map.entrySet()) {
            writeString(out, e.getKey());
            writeString(out, e.getValue());
        }
    }

    private static void readStrings(DataInputStream in, Map<String, String> map)
            throws IOException {
        for (int n = in.readInt(); n > 0; n--) {
            map.put(readString(in), readString(in));
        }
    }

    private static void writeString(DataOutputStream out, String s) throws IOException {
        if (s == null) {
            out.writeInt(-1);
            return;
        }
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        out.writeInt(b.length);
        out.write(b);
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
