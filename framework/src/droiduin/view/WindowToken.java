package droiduin.view;

import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;

import java.io.FileDescriptor;

/**
 * A window token ({@code View.getWindowToken}): a local identity object. There is no binder
 * or system server; the window manager matches sub-windows to their parent by this token.
 */
final class WindowToken implements IBinder {
    @Override
    public String getInterfaceDescriptor() {
        return null;
    }

    @Override
    public boolean pingBinder() {
        return true;
    }

    @Override
    public boolean isBinderAlive() {
        return true;
    }

    @Override
    public IInterface queryLocalInterface(String descriptor) {
        return null;
    }

    @Override
    public void dump(FileDescriptor fd, String[] args) {
    }

    @Override
    public void dumpAsync(FileDescriptor fd, String[] args) {
    }

    @Override
    public boolean transact(int code, Parcel data, Parcel reply, int flags) {
        return false;
    }

    @Override
    public void linkToDeath(DeathRecipient recipient, int flags) {
    }

    @Override
    public boolean unlinkToDeath(DeathRecipient recipient, int flags) {
        return true;
    }
}
