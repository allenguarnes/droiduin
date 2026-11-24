package android.net;

/** A network: Droiduin reports at most one, the host's default route ({@link ConnectivityManager}). */
public class Network implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.net.Network> CREATOR = null;
    Network(long handle) {
        mHandle = handle;
    }
    public void bindSocket(java.net.DatagramSocket p0) throws java.io.IOException {
    }
    public void bindSocket(java.net.Socket p0) throws java.io.IOException {
    }
    public void bindSocket(java.io.FileDescriptor p0) throws java.io.IOException {
    }
    public int describeContents() {
        return 0;
    }
    public static android.net.Network fromNetworkHandle(long p0) {
        return new Network(p0);
    }
    public java.net.InetAddress[] getAllByName(String p0) throws java.net.UnknownHostException {
        return java.net.InetAddress.getAllByName(p0);
    }
    public java.net.InetAddress getByName(String p0) throws java.net.UnknownHostException {
        return java.net.InetAddress.getByName(p0);
    }
    public long getNetworkHandle() {
        return mHandle;
    }
    public javax.net.SocketFactory getSocketFactory() {
        return javax.net.SocketFactory.getDefault();
    }
    public java.net.URLConnection openConnection(java.net.URL p0) throws java.io.IOException {
        return p0.openConnection();
    }
    public java.net.URLConnection openConnection(java.net.URL p0, java.net.Proxy p1) throws java.io.IOException {
        return p0.openConnection(p1);
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.net.Network#writeToParcel(android.os.Parcel,int)");
    }

    private final long mHandle;

    @Override
    public boolean equals(Object o) {
        return o instanceof Network n && n.mHandle == mHandle;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(mHandle);
    }

    @Override
    public String toString() {
        return Long.toString(mHandle);
    }
}
