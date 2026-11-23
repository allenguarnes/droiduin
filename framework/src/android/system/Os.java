package android.system;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/**
 * Linux system calls, through the JDK's file system and process APIs; natives only for what
 * the JDK cannot do ({@link #socketpair}).
 * Android paths ({@code /data}, {@code /storage/emulated/0}) are the prefix's directories
 * ({@code Environment.hostPath}). Files owned by the host user report the app's uid and gid,
 * as an app's own files do on Android; {@code st_blksize} is 4096 and {@code st_blocks} is
 * rounded up from the size (the JDK gives neither). The environment is the process's with
 * {@link #setenv}/{@link #unsetenv} applied on top; native code does not see those changes.
 * Descriptor calls other than {@link #close} and {@link #lseek}, sockets other than
 * {@link #socketpair}, memory maps and process control are not implemented.
 */
public final class Os {
    private static final int PAGE_SIZE = 4096;
    /** Variables set (a value) or unset (null) through this class, over the process's. */
    private static final java.util.HashMap<String, String> ENV = new java.util.HashMap<>();
    /** The host user's uid and gid, reported as the app's. */
    private static int sHostUid = -1;
    private static int sHostGid = -1;
    /** glibc's strerror messages for the common errno values. */
    private static final String[] MESSAGES = new String[41];

    static {
        String[][] messages = {
            {"0", "Success"}, {"1", "Operation not permitted"},
            {"2", "No such file or directory"}, {"3", "No such process"},
            {"4", "Interrupted system call"}, {"5", "I/O error"},
            {"6", "No such device or address"}, {"7", "Argument list too long"},
            {"8", "Exec format error"}, {"9", "Bad file descriptor"},
            {"10", "No child processes"}, {"11", "Try again"}, {"12", "Out of memory"},
            {"13", "Permission denied"}, {"14", "Bad address"},
            {"15", "Block device required"}, {"16", "Device or resource busy"},
            {"17", "File exists"}, {"18", "Cross-device link"}, {"19", "No such device"},
            {"20", "Not a directory"}, {"21", "Is a directory"},
            {"22", "Invalid argument"}, {"23", "File table overflow"},
            {"24", "Too many open files"}, {"25", "Not a typewriter"},
            {"26", "Text file busy"}, {"27", "File too large"},
            {"28", "No space left on device"}, {"29", "Illegal seek"},
            {"30", "Read-only file system"}, {"31", "Too many links"}, {"32", "Broken pipe"},
            {"33", "Math argument out of domain of func"},
            {"34", "Math result not representable"}, {"35", "Resource deadlock would occur"},
            {"36", "File name too long"}, {"37", "No record locks available"},
            {"38", "Function not implemented"}, {"39", "Directory not empty"},
            {"40", "Too many symbolic links encountered"},
        };
        for (String[] m : messages) {
            MESSAGES[Integer.parseInt(m[0])] = m[1];
        }
    }

    Os() {
    }
    public static java.io.FileDescriptor accept(java.io.FileDescriptor p0, java.net.InetSocketAddress p1) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#accept(java.io.FileDescriptor,java.net.InetSocketAddress)");
    }
    public static boolean access(String p0, int p1) throws android.system.ErrnoException {
        Path path = path(p0);
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !Files.exists(path)) {
            throw new ErrnoException("access", OsConstants.ENOENT);
        }
        if (((p1 & OsConstants.R_OK) != 0 && !Files.isReadable(path))
                || ((p1 & OsConstants.W_OK) != 0 && !Files.isWritable(path))
                || ((p1 & OsConstants.X_OK) != 0 && !Files.isExecutable(path))) {
            throw new ErrnoException("access", OsConstants.EACCES);
        }
        return true;
    }
    public static void bind(java.io.FileDescriptor p0, java.net.InetAddress p1, int p2) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#bind(java.io.FileDescriptor,java.net.InetAddress,int)");
    }
    public static void bind(java.io.FileDescriptor p0, java.net.SocketAddress p1) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#bind(java.io.FileDescriptor,java.net.SocketAddress)");
    }
    public static void chmod(String p0, int p1) throws android.system.ErrnoException {
        try {
            Files.setPosixFilePermissions(path(p0), permissions(p1));
        } catch (IOException e) {
            throw errno("chmod", e);
        }
    }
    public static void chown(String p0, int p1, int p2) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#chown(java.lang.String,int,int)");
    }
    public static void close(java.io.FileDescriptor p0) throws android.system.ErrnoException {
        if (!p0.valid()) {
            throw new ErrnoException("close", OsConstants.EBADF);
        }
        try {
            // The JDK's stream closes the descriptor itself and marks it invalid.
            new java.io.FileInputStream(p0).close();
        } catch (IOException e) {
            throw errno("close", e);
        }
    }
    public static void connect(java.io.FileDescriptor p0, java.net.InetAddress p1, int p2) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#connect(java.io.FileDescriptor,java.net.InetAddress,int)");
    }
    public static void connect(java.io.FileDescriptor p0, java.net.SocketAddress p1) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#connect(java.io.FileDescriptor,java.net.SocketAddress)");
    }
    public static java.io.FileDescriptor dup(java.io.FileDescriptor p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#dup(java.io.FileDescriptor)");
    }
    public static java.io.FileDescriptor dup2(java.io.FileDescriptor p0, int p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#dup2(java.io.FileDescriptor,int)");
    }
    public static String[] environ() {
        java.util.Map<String, String> env = environment();
        String[] out = new String[env.size()];
        int i = 0;
        for (java.util.Map.Entry<String, String> e : env.entrySet()) {
            out[i++] = e.getKey() + "=" + e.getValue();
        }
        return out;
    }
    public static void execv(String p0, String[] p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#execv(java.lang.String,java.lang.String[])");
    }
    public static void execve(String p0, String[] p1, String[] p2) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#execve(java.lang.String,java.lang.String[],java.lang.String[])");
    }
    public static void fchmod(java.io.FileDescriptor p0, int p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#fchmod(java.io.FileDescriptor,int)");
    }
    public static void fchown(java.io.FileDescriptor p0, int p1, int p2) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#fchown(java.io.FileDescriptor,int,int)");
    }
    public static int fcntlInt(java.io.FileDescriptor p0, int p1, int p2) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#fcntlInt(java.io.FileDescriptor,int,int)");
    }
    public static void fdatasync(java.io.FileDescriptor p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#fdatasync(java.io.FileDescriptor)");
    }
    public static android.system.StructStat fstat(java.io.FileDescriptor p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#fstat(java.io.FileDescriptor)");
    }
    public static android.system.StructStatVfs fstatvfs(java.io.FileDescriptor p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#fstatvfs(java.io.FileDescriptor)");
    }
    public static void fsync(java.io.FileDescriptor p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#fsync(java.io.FileDescriptor)");
    }
    public static void ftruncate(java.io.FileDescriptor p0, long p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#ftruncate(java.io.FileDescriptor,long)");
    }
    public static String gai_strerror(int p0) {
        String name = OsConstants.gaiName(p0);
        return name != null ? name : "Unknown error " + p0;
    }
    public static int getegid() {
        return getgid();
    }
    public static String getenv(String p0) {
        return environment().get(p0);
    }
    public static int geteuid() {
        return getuid();
    }
    public static int getgid() {
        return android.os.Process.myUid();
    }
    public static java.net.SocketAddress getpeername(java.io.FileDescriptor p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#getpeername(java.io.FileDescriptor)");
    }
    public static int getpid() {
        return android.os.Process.myPid();
    }
    public static int getppid() {
        return (int) ProcessHandle.current().parent().map(ProcessHandle::pid).orElse(0L).longValue();
    }
    public static java.net.SocketAddress getsockname(java.io.FileDescriptor p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#getsockname(java.io.FileDescriptor)");
    }
    public static android.system.StructTimeval getsockoptTimeval(java.io.FileDescriptor p0, int p1, int p2) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#getsockoptTimeval(java.io.FileDescriptor,int,int)");
    }
    public static int gettid() {
        return android.os.Process.myTid();
    }
    public static int getuid() {
        return android.os.Process.myUid();
    }
    public static byte[] getxattr(String p0, String p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#getxattr(java.lang.String,java.lang.String)");
    }
    public static String if_indextoname(int p0) {
        throw new droiduin.NotImplemented("android.system.Os#if_indextoname(int)");
    }
    public static int if_nametoindex(String p0) {
        throw new droiduin.NotImplemented("android.system.Os#if_nametoindex(java.lang.String)");
    }
    public static java.net.InetAddress inet_pton(int p0, String p1) {
        throw new droiduin.NotImplemented("android.system.Os#inet_pton(int,java.lang.String)");
    }
    public static boolean isatty(java.io.FileDescriptor p0) {
        throw new droiduin.NotImplemented("android.system.Os#isatty(java.io.FileDescriptor)");
    }
    public static void kill(int p0, int p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#kill(int,int)");
    }
    public static void lchown(String p0, int p1, int p2) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#lchown(java.lang.String,int,int)");
    }
    public static void link(String p0, String p1) throws android.system.ErrnoException {
        try {
            Files.createLink(path(p1), path(p0));
        } catch (IOException e) {
            throw errno("link", e);
        }
    }
    public static void listen(java.io.FileDescriptor p0, int p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#listen(java.io.FileDescriptor,int)");
    }
    public static String[] listxattr(String p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#listxattr(java.lang.String)");
    }
    public static long lseek(java.io.FileDescriptor p0, long p1, int p2) throws android.system.ErrnoException {
        if (!p0.valid()) {
            throw new ErrnoException("lseek", OsConstants.EBADF);
        }
        try {
            // The JDK's channel seeks the shared descriptor; dropping it leaves the descriptor open.
            java.nio.channels.FileChannel channel = new java.io.FileInputStream(p0).getChannel();
            long base = p2 == OsConstants.SEEK_SET ? 0
                    : p2 == OsConstants.SEEK_CUR ? channel.position()
                    : p2 == OsConstants.SEEK_END ? channel.size() : -1;
            if (base < 0 || base + p1 < 0) {
                throw new ErrnoException("lseek", OsConstants.EINVAL);
            }
            channel.position(base + p1);
            return base + p1;
        } catch (IOException e) {
            throw errno("lseek", e);
        }
    }
    public static android.system.StructStat lstat(String p0) throws android.system.ErrnoException {
        return stat("lstat", p0, LinkOption.NOFOLLOW_LINKS);
    }
    public static java.io.FileDescriptor memfd_create(String p0, int p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#memfd_create(java.lang.String,int)");
    }
    public static void mincore(long p0, long p1, byte[] p2) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#mincore(long,long,byte[])");
    }
    public static void mkdir(String p0, int p1) throws android.system.ErrnoException {
        try {
            Files.createDirectory(path(p0),
                    java.nio.file.attribute.PosixFilePermissions.asFileAttribute(permissions(p1)));
        } catch (IOException e) {
            throw errno("mkdir", e);
        }
    }
    public static void mkfifo(String p0, int p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#mkfifo(java.lang.String,int)");
    }
    public static void mlock(long p0, long p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#mlock(long,long)");
    }
    public static long mmap(long p0, long p1, int p2, int p3, java.io.FileDescriptor p4, long p5) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#mmap(long,long,int,int,java.io.FileDescriptor,long)");
    }
    public static void msync(long p0, long p1, int p2) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#msync(long,long,int)");
    }
    public static void munlock(long p0, long p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#munlock(long,long)");
    }
    public static void munmap(long p0, long p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#munmap(long,long)");
    }
    public static java.io.FileDescriptor open(String p0, int p1, int p2) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#open(java.lang.String,int,int)");
    }
    public static java.io.FileDescriptor[] pipe() throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#pipe()");
    }
    public static int poll(android.system.StructPollfd[] p0, int p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#poll(android.system.StructPollfd[],int)");
    }
    public static void posix_fallocate(java.io.FileDescriptor p0, long p1, long p2) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#posix_fallocate(java.io.FileDescriptor,long,long)");
    }
    public static int prctl(int p0, long p1, long p2, long p3, long p4) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#prctl(int,long,long,long,long)");
    }
    public static int pread(java.io.FileDescriptor p0, java.nio.ByteBuffer p1, long p2) throws android.system.ErrnoException, java.io.InterruptedIOException {
        throw new droiduin.NotImplemented("android.system.Os#pread(java.io.FileDescriptor,java.nio.ByteBuffer,long)");
    }
    public static int pread(java.io.FileDescriptor p0, byte[] p1, int p2, int p3, long p4) throws android.system.ErrnoException, java.io.InterruptedIOException {
        throw new droiduin.NotImplemented("android.system.Os#pread(java.io.FileDescriptor,byte[],int,int,long)");
    }
    public static int pwrite(java.io.FileDescriptor p0, java.nio.ByteBuffer p1, long p2) throws android.system.ErrnoException, java.io.InterruptedIOException {
        throw new droiduin.NotImplemented("android.system.Os#pwrite(java.io.FileDescriptor,java.nio.ByteBuffer,long)");
    }
    public static int pwrite(java.io.FileDescriptor p0, byte[] p1, int p2, int p3, long p4) throws android.system.ErrnoException, java.io.InterruptedIOException {
        throw new droiduin.NotImplemented("android.system.Os#pwrite(java.io.FileDescriptor,byte[],int,int,long)");
    }
    public static int read(java.io.FileDescriptor p0, java.nio.ByteBuffer p1) throws android.system.ErrnoException, java.io.InterruptedIOException {
        throw new droiduin.NotImplemented("android.system.Os#read(java.io.FileDescriptor,java.nio.ByteBuffer)");
    }
    public static int read(java.io.FileDescriptor p0, byte[] p1, int p2, int p3) throws android.system.ErrnoException, java.io.InterruptedIOException {
        throw new droiduin.NotImplemented("android.system.Os#read(java.io.FileDescriptor,byte[],int,int)");
    }
    public static String readlink(String p0) throws android.system.ErrnoException {
        try {
            return Files.readSymbolicLink(path(p0)).toString();
        } catch (IOException e) {
            throw errno("readlink", e);
        }
    }
    public static int readv(java.io.FileDescriptor p0, Object[] p1, int[] p2, int[] p3) throws android.system.ErrnoException, java.io.InterruptedIOException {
        throw new droiduin.NotImplemented("android.system.Os#readv(java.io.FileDescriptor,java.lang.Object[],int[],int[])");
    }
    public static int recvfrom(java.io.FileDescriptor p0, java.nio.ByteBuffer p1, int p2, java.net.InetSocketAddress p3) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#recvfrom(java.io.FileDescriptor,java.nio.ByteBuffer,int,java.net.InetSocketAddress)");
    }
    public static int recvfrom(java.io.FileDescriptor p0, byte[] p1, int p2, int p3, int p4, java.net.InetSocketAddress p5) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#recvfrom(java.io.FileDescriptor,byte[],int,int,int,java.net.InetSocketAddress)");
    }
    public static int recvmsg(java.io.FileDescriptor p0, android.system.StructMsghdr p1, int p2) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#recvmsg(java.io.FileDescriptor,android.system.StructMsghdr,int)");
    }
    public static void remove(String p0) throws android.system.ErrnoException {
        try {
            Files.delete(path(p0));
        } catch (IOException e) {
            throw errno("remove", e);
        }
    }
    public static void removexattr(String p0, String p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#removexattr(java.lang.String,java.lang.String)");
    }
    public static void rename(String p0, String p1) throws android.system.ErrnoException {
        try {
            Files.move(path(p0), path(p1), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw errno("rename", e);
        }
    }
    public static long sendfile(java.io.FileDescriptor p0, java.io.FileDescriptor p1, android.system.Int64Ref p2, long p3) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#sendfile(java.io.FileDescriptor,java.io.FileDescriptor,android.system.Int64Ref,long)");
    }
    public static int sendmsg(java.io.FileDescriptor p0, android.system.StructMsghdr p1, int p2) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#sendmsg(java.io.FileDescriptor,android.system.StructMsghdr,int)");
    }
    public static int sendto(java.io.FileDescriptor p0, java.nio.ByteBuffer p1, int p2, java.net.InetAddress p3, int p4) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#sendto(java.io.FileDescriptor,java.nio.ByteBuffer,int,java.net.InetAddress,int)");
    }
    public static int sendto(java.io.FileDescriptor p0, byte[] p1, int p2, int p3, int p4, java.net.InetAddress p5, int p6) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#sendto(java.io.FileDescriptor,byte[],int,int,int,java.net.InetAddress,int)");
    }
    public static int sendto(java.io.FileDescriptor p0, byte[] p1, int p2, int p3, int p4, java.net.SocketAddress p5) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#sendto(java.io.FileDescriptor,byte[],int,int,int,java.net.SocketAddress)");
    }
    @Deprecated public static void setegid(int p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#setegid(int)");
    }
    public static void setenv(String p0, String p1, boolean p2) throws android.system.ErrnoException {
        if (p0 == null || p0.isEmpty() || p0.indexOf('=') >= 0) {
            throw new ErrnoException("setenv", OsConstants.EINVAL);
        }
        synchronized (ENV) {
            if (p2 || getenv(p0) == null) {
                ENV.put(p0, p1);
            }
        }
    }
    @Deprecated public static void seteuid(int p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#seteuid(int)");
    }
    @Deprecated public static void setgid(int p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#setgid(int)");
    }
    public static int setsid() throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#setsid()");
    }
    public static void setsockoptInt(java.io.FileDescriptor p0, int p1, int p2, int p3) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#setsockoptInt(java.io.FileDescriptor,int,int,int)");
    }
    public static void setsockoptTimeval(java.io.FileDescriptor p0, int p1, int p2, android.system.StructTimeval p3) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#setsockoptTimeval(java.io.FileDescriptor,int,int,android.system.StructTimeval)");
    }
    @Deprecated public static void setuid(int p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#setuid(int)");
    }
    public static void setxattr(String p0, String p1, byte[] p2, int p3) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#setxattr(java.lang.String,java.lang.String,byte[],int)");
    }
    public static void shutdown(java.io.FileDescriptor p0, int p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#shutdown(java.io.FileDescriptor,int)");
    }
    public static java.io.FileDescriptor socket(int p0, int p1, int p2) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#socket(int,int,int)");
    }
    /** socketpair(2), natively: the JDK makes no socket pairs. */
    public static void socketpair(int p0, int p1, int p2, java.io.FileDescriptor p3, java.io.FileDescriptor p4) throws android.system.ErrnoException {
        java.util.Objects.requireNonNull(p3, "fd1");
        java.util.Objects.requireNonNull(p4, "fd2");
        final int errno = nSocketpair(p0, p1, p2, p3, p4);
        if (errno != 0) {
            throw new ErrnoException("socketpair", errno);
        }
    }

    private static native int nSocketpair(int domain, int type, int protocol,
            java.io.FileDescriptor fd1, java.io.FileDescriptor fd2);
    public static android.system.StructStat stat(String p0) throws android.system.ErrnoException {
        return stat("stat", p0);
    }
    public static android.system.StructStatVfs statvfs(String p0) throws android.system.ErrnoException {
        try {
            java.nio.file.FileStore store = Files.getFileStore(path(p0));
            long size = Math.max(store.getBlockSize(), 1);
            return new StructStatVfs(size, size, store.getTotalSpace() / size,
                    store.getUnallocatedSpace() / size, store.getUsableSpace() / size, 0, 0, 0, 0,
                    store.isReadOnly() ? OsConstants.ST_RDONLY : 0, 255);
        } catch (IOException e) {
            throw errno("statvfs", e);
        }
    }
    public static String strerror(int p0) {
        String message = p0 >= 0 && p0 < MESSAGES.length ? MESSAGES[p0] : null;
        return message != null ? message : "Unknown error " + p0;
    }
    public static String strsignal(int p0) {
        throw new droiduin.NotImplemented("android.system.Os#strsignal(int)");
    }
    public static void symlink(String p0, String p1) throws android.system.ErrnoException {
        try {
            Files.createSymbolicLink(path(p1), Path.of(p0));
        } catch (IOException e) {
            throw errno("symlink", e);
        }
    }
    public static long sysconf(int p0) {
        return switch (p0) {
            case OsConstants._SC_PAGESIZE -> PAGE_SIZE;
            case OsConstants._SC_NPROCESSORS_CONF, OsConstants._SC_NPROCESSORS_ONLN ->
                    Runtime.getRuntime().availableProcessors();
            case OsConstants._SC_CLK_TCK -> 100;
            case OsConstants._SC_PHYS_PAGES -> memPages("MemTotal:");
            case OsConstants._SC_AVPHYS_PAGES -> memPages("MemAvailable:");
            case OsConstants._SC_OPEN_MAX -> 32768;
            case OsConstants._SC_ARG_MAX -> 131072;
            default -> -1; // as libc for an unknown name (EINVAL)
        };
    }
    public static void tcdrain(java.io.FileDescriptor p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#tcdrain(java.io.FileDescriptor)");
    }
    public static void tcsendbreak(java.io.FileDescriptor p0, int p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#tcsendbreak(java.io.FileDescriptor,int)");
    }
    public static int umask(int p0) {
        throw new droiduin.NotImplemented("android.system.Os#umask(int)");
    }
    public static android.system.StructUtsname uname() {
        return new StructUtsname("Linux", "localhost", proc("/proc/sys/kernel/osrelease"),
                proc("/proc/sys/kernel/version"), android.os.Build.SUPPORTED_ABIS[0]);
    }
    public static void unsetenv(String p0) throws android.system.ErrnoException {
        if (p0 == null || p0.isEmpty() || p0.indexOf('=') >= 0) {
            throw new ErrnoException("unsetenv", OsConstants.EINVAL);
        }
        synchronized (ENV) {
            ENV.put(p0, null);
        }
    }
    public static int write(java.io.FileDescriptor p0, java.nio.ByteBuffer p1) throws android.system.ErrnoException, java.io.InterruptedIOException {
        throw new droiduin.NotImplemented("android.system.Os#write(java.io.FileDescriptor,java.nio.ByteBuffer)");
    }
    public static int write(java.io.FileDescriptor p0, byte[] p1, int p2, int p3) throws android.system.ErrnoException, java.io.InterruptedIOException {
        throw new droiduin.NotImplemented("android.system.Os#write(java.io.FileDescriptor,byte[],int,int)");
    }
    public static int writev(java.io.FileDescriptor p0, Object[] p1, int[] p2, int[] p3) throws android.system.ErrnoException, java.io.InterruptedIOException {
        throw new droiduin.NotImplemented("android.system.Os#writev(java.io.FileDescriptor,java.lang.Object[],int[],int[])");
    }

    /** The process's environment with this class's changes. */
    private static java.util.Map<String, String> environment() {
        java.util.TreeMap<String, String> env = new java.util.TreeMap<>(System.getenv());
        synchronized (ENV) {
            ENV.forEach((name, value) -> {
                if (value != null) {
                    env.put(name, value);
                } else {
                    env.remove(name);
                }
            });
        }
        return env;
    }

    private static Path path(String path) {
        return android.os.Environment.hostPath(path).toPath();
    }

    private static java.util.Set<java.nio.file.attribute.PosixFilePermission> permissions(
            int mode) {
        java.util.EnumSet<java.nio.file.attribute.PosixFilePermission> out =
                java.util.EnumSet.noneOf(java.nio.file.attribute.PosixFilePermission.class);
        java.nio.file.attribute.PosixFilePermission[] all =
                java.nio.file.attribute.PosixFilePermission.values();
        // OWNER_READ .. OTHERS_EXECUTE map to bits 0400 .. 0001.
        for (int i = 0; i < all.length; i++) {
            if ((mode & (0400 >> i)) != 0) {
                out.add(all[i]);
            }
        }
        return out;
    }

    /** The errno a failed JDK file call stands for. */
    private static ErrnoException errno(String function, IOException e) {
        int errno;
        if (e instanceof java.nio.file.NoSuchFileException) {
            errno = OsConstants.ENOENT;
        } else if (e instanceof java.nio.file.FileAlreadyExistsException) {
            errno = OsConstants.EEXIST;
        } else if (e instanceof java.nio.file.AccessDeniedException) {
            errno = OsConstants.EACCES;
        } else if (e instanceof java.nio.file.NotDirectoryException) {
            errno = OsConstants.ENOTDIR;
        } else if (e instanceof java.nio.file.DirectoryNotEmptyException) {
            errno = OsConstants.ENOTEMPTY;
        } else if (e instanceof java.nio.file.NotLinkException) {
            errno = OsConstants.EINVAL;
        } else if (e instanceof java.nio.file.FileSystemLoopException) {
            errno = OsConstants.ELOOP;
        } else if (e instanceof java.nio.file.AtomicMoveNotSupportedException) {
            errno = OsConstants.EXDEV;
        } else {
            errno = OsConstants.EIO;
        }
        return new ErrnoException(function, errno, e);
    }

    private static StructStat stat(String function, String path, LinkOption... options)
            throws ErrnoException {
        try {
            java.util.Map<String, Object> a = Files.readAttributes(path(path),
                    "unix:dev,ino,mode,nlink,uid,gid,rdev,size,lastAccessTime,"
                            + "lastModifiedTime,ctime", options);
            long size = (Long) a.get("size");
            return new StructStat((Long) a.get("dev"), (Long) a.get("ino"),
                    (Integer) a.get("mode"), (Integer) a.get("nlink"),
                    appId((Integer) a.get("uid"), true), appId((Integer) a.get("gid"), false),
                    (Long) a.get("rdev"), size,
                    timespec(a.get("lastAccessTime")), timespec(a.get("lastModifiedTime")),
                    timespec(a.get("ctime")), PAGE_SIZE, (size + PAGE_SIZE - 1) / PAGE_SIZE * 8);
        } catch (IOException e) {
            throw errno(function, e);
        }
    }

    /** The app's uid or gid for the host user's, else {@code id}. */
    private static synchronized int appId(int id, boolean uid) throws IOException {
        if (sHostUid < 0) {
            sHostUid = (Integer) Files.getAttribute(Path.of("/proc/self"), "unix:uid");
            sHostGid = (Integer) Files.getAttribute(Path.of("/proc/self"), "unix:gid");
        }
        return id == (uid ? sHostUid : sHostGid) ? android.os.Process.myUid() : id;
    }

    private static StructTimespec timespec(Object time) {
        java.time.Instant t = ((java.nio.file.attribute.FileTime) time).toInstant();
        return new StructTimespec(t.getEpochSecond(), t.getNano());
    }

    /** A {@code /proc/meminfo} field in pages, or -1. */
    private static long memPages(String field) {
        try {
            for (String line : Files.readAllLines(Path.of("/proc/meminfo"))) {
                if (line.startsWith(field)) {
                    return Long.parseLong(line.substring(field.length()).trim().split(" ")[0])
                            * 1024 / PAGE_SIZE;
                }
            }
        } catch (IOException | RuntimeException e) {
            // Unreadable: as for a missing field.
        }
        return -1;
    }

    private static String proc(String file) {
        try {
            return Files.readString(Path.of(file)).trim();
        } catch (IOException e) {
            return "";
        }
    }
}
